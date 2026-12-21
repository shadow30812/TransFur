package app.transfur;

import com.formdev.flatlaf.*;
import com.google.zxing.*;
import com.google.zxing.qrcode.QRCodeWriter;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.datatransfer.DataFlavor;
import java.awt.image.BufferedImage;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.nio.file.attribute.*;
import java.util.*;
import java.util.concurrent.FutureTask;

public class Desktop {
    final JFrame window = new JFrame("TransFur");
    final DefaultListModel<String> names = new DefaultListModel<>();
    final JLabel status = new JLabel("Ready");
    final JProgressBar bar = new JProgressBar(0,1000);
    final Path home;
    Desktop(Path home) { this.home=home; }
    final Image icon = new ImageIcon(Desktop.class.getResource("/transfur.png")).getImage();
    Host host;
    Process bluetooth;
    void toggleBluetooth(JCheckBoxMenuItem item) {
        if (!item.isSelected()) {
            if(bluetooth!=null) bluetooth.destroy();
            report("Bluetooth off");
            return;
        }
        try {
            String script;
            try (InputStream stream=Desktop.class.getResourceAsStream("/bluetooth.py")) {
                script=new String(stream.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);
            }
            Process child=new ProcessBuilder("/usr/bin/python3","-I","-c",script,
                host.listener.getInetAddress().getHostAddress(),String.valueOf(Link.PORT))
                .redirectError(ProcessBuilder.Redirect.INHERIT).start();
            bluetooth=child;
            new Thread(()->{
                try {
                    if(child.inputReader().readLine()!=null) report("Bluetooth ready · pair in system settings");
                    if(child.waitFor()!=0) report("Bluetooth unavailable · check BlueZ, python3-dbus and PyGObject");
                } catch (Exception e) { report(e.getMessage()); }
                SwingUtilities.invokeLater(()->{ if (bluetooth==child) item.setSelected(false); });
            }).start();
        } catch(Exception e) { item.setSelected(false); report(e.getMessage()); }
    }

    static ListCellRenderer<Object> plainRenderer() {
        DefaultListCellRenderer renderer=new DefaultListCellRenderer();
        renderer.putClientProperty("html.disable",true);
        return renderer;
    }
    JButton button(String label, Runnable action) {
        JButton b = new JButton(label);
        b.addActionListener(e -> action.run());
        return b;
    }
    void report(String text) { SwingUtilities.invokeLater(()->status.setText(text)); }
    boolean approve(String name, long size) throws IOException {
        FutureTask<Boolean> dialog = new FutureTask<>(()->JOptionPane.showConfirmDialog(window,
            "Receive " + name + " (" + size + " bytes) into your inbox?",
            "Incoming file",JOptionPane.YES_NO_OPTION)==JOptionPane.YES_OPTION);
        SwingUtilities.invokeLater(dialog);
        try { return dialog.get(); } catch (Exception e) { throw new IOException(e); }
    }
    Transfer.Conflict remembered;
    Transfer.Conflict conflict(String name) throws IOException {
        FutureTask<Transfer.Conflict> choice=new FutureTask<>(()->{
            if (remembered!=null) return remembered;
            JCheckBox apply=new JCheckBox("Apply to all conflicts this session");
            int answer=JOptionPane.showOptionDialog(window,new Object[]{"Already in inbox: "+name,apply},
                "Name conflict",JOptionPane.DEFAULT_OPTION,JOptionPane.QUESTION_MESSAGE,null,
                new Object[]{"Keep both","Skip","Back up and replace"},"Keep both");
            Transfer.Conflict result=switch(answer) {
                case 0 -> Transfer.Conflict.KEEP_BOTH;
                case 1 -> Transfer.Conflict.SKIP;
                case 2 -> Transfer.Conflict.BACKUP;
                default -> Transfer.Conflict.STOP;
            };
            if(apply.isSelected() && answer>=0) remembered=result;
            return result;
        });
        SwingUtilities.invokeLater(choice);
        try { return choice.get(); } catch(Exception e) { throw new IOException(e); }
    }
    void share(File[] files) {
        new Thread(()->{
            for (File f : files) try {
                Path base = f.toPath().toAbsolutePath().normalize();
                if (!base.toRealPath().equals(base) || base.getFileName()==null)
                    throw new IOException("Select a real file or folder");
                try (var paths = Files.walk(base)) {
                    for (Path path : (Iterable<Path>)paths::iterator) {
                        if (path.startsWith(home)) continue;
                        if (Files.isDirectory(path,LinkOption.NOFOLLOW_LINKS)) {
                            try (var contents=Files.list(path)) { if (contents.findAny().isPresent()) continue; }
                        } else if (!Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)) continue;
                        String key = Transfer.safe(base.getParent().relativize(path).toString());
                        if (host.offers.putIfAbsent(key,path)==null)
                            SwingUtilities.invokeLater(()->names.addElement(key));
                        else report("Already sharing a file named " + key);
                    }
                }
            } catch (Exception e) { report(e.getMessage()); }
        }).start();
    }
    void select() {
        JFileChooser chooser = new JFileChooser();
        chooser.setFileSelectionMode(JFileChooser.FILES_AND_DIRECTORIES);
        chooser.setMultiSelectionEnabled(true);
        if (chooser.showOpenDialog(window)==JFileChooser.APPROVE_OPTION) share(chooser.getSelectedFiles());
    }
    final JLabel networkLabel=new JLabel();

    static InetAddress phoneAddress(String input) throws IOException {
        if(!input.matches("[0-9]{1,3}(\\.[0-9]{1,3}){3}")) throw new IOException("Enter the phone’s local IPv4 address");
        InetAddress address=InetAddress.getByName(input);
        if(!address.getHostAddress().equals(input) || !address.isSiteLocalAddress())
            throw new IOException("Enter a private IPv4 address");
        return address;
    }

    static boolean directAddress(InetAddress ip) {
        return ip.getHostAddress().startsWith("192.168.49.") && !ip.getHostAddress().endsWith(".1");
    }

    private void updateNetworkLabel() {
        InetAddress phone=host.phone();
        networkLabel.setText(host.listener.getInetAddress().getHostAddress()+
                (phone==null?" · Local network":" → "+phone.getHostAddress()));
    }

    private Path phoneSetting() { return home.resolve("outbound-phone"); }

    private void restorePhone() {
        updateNetworkLabel();
        if (!Files.isRegularFile(phoneSetting(),LinkOption.NOFOLLOW_LINKS) || host.pairings.snapshot().isEmpty()) return;
        try {
            String[] saved=Files.readString(phoneSetting()).split(" ");
            InetAddress local=host.listener.getInetAddress();
            if (saved.length!=2 || !saved[0].equals(local.getHostAddress()) &&
                    !(directAddress(local) && saved[1].equals("192.168.49.1"))) return;
            host.connectTo(phoneAddress(saved[1]),Link.PHONE_PORT);
            updateNetworkLabel();
        } catch (IOException e) { report("Choose PC connects to update your phone address"); }
    }

    void configurePhone() {
        InetAddress local=host.listener.getInetAddress();
        if(local.isLoopbackAddress()) { report("Join the phone network and reopen TransFur"); return; }
        JTextField ip=new JTextField(host.phone()!=null ? host.phone().getHostAddress() :
                directAddress(local) ? "192.168.49.1" : "",22);
        JCheckBox remember=new JCheckBox("Reconnect on this network when TransFur opens",true);
        Object[] fields={"Linux opens the connection. No incoming PC firewall rule is needed.",
            "On Android, open Devices → Show phone addresses.", "Phone address on "+local.getHostAddress(),ip,remember,
            "For an existing pairing, choose PC connects under Connection method on Android."};
        int choice=JOptionPane.showOptionDialog(window,fields,"PC connects",JOptionPane.DEFAULT_OPTION,
            JOptionPane.PLAIN_MESSAGE,null,new String[]{"Connect and pair","Connect","Turn off","Cancel"},"Connect");
        if(choice<0 || choice==3) return;
        try {
            InetAddress target=choice==2 ? null : phoneAddress(ip.getText().trim());
            host.connectTo(target,Link.PHONE_PORT);
            updateNetworkLabel();
            if(target==null || !remember.isSelected()) Files.deleteIfExists(phoneSetting());
            else {
                Path tmp=Files.createTempFile(home,"phone",".tmp");
                try {
                    Files.writeString(tmp,local.getHostAddress()+" "+target.getHostAddress());
                    Files.move(tmp,phoneSetting(),StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE);
                } finally { Files.deleteIfExists(tmp); }
            }
            report(target==null?"PC connects off":"Waiting for a request from "+target.getHostAddress());
            if(choice==0) pair();
        } catch(IOException e) { JOptionPane.showMessageDialog(window,e.getMessage()); }
    }

    private volatile WifiDirect wifi;
    private InetAddress previousAddress;
    private final JButton directButton=button("Wi-Fi Direct",this::manageWifi);

    private void wifiFailure(Exception e) {
        Throwable cause=e.getCause()==null?e:e.getCause();
        directButton.setEnabled(true);
        report("Check Wi-Fi settings");
        JOptionPane.showMessageDialog(window,cause.getMessage()+
                "\nYou can also join the group in Linux Wi-Fi settings and reopen TransFur.");
    }

    private void manageWifi() {
        if (bluetooth!=null && bluetooth.isAlive()) { report("Turn off the Bluetooth receiver first"); return; }
        if (!host.clients.isEmpty()) { report("Finish active transfers before switching networks"); return; }
        directButton.setEnabled(false);
        if(wifi!=null) { switchWifi(wifi,null,null,null); return; }
        report("Looking for Wi-Fi Direct groups…");
        new SwingWorker<String[],Void>() {
            WifiDirect adapter;
            protected String[] doInBackground() throws IOException {
                adapter=WifiDirect.adapter(WifiDirect::nmcli);
                return adapter.groups();
            }
            protected void done() {
                try {
                    String[] names=get();
                    JComboBox<String> networks=new JComboBox<>(names);
                    networks.setEditable(true);
                    JPasswordField password=new JPasswordField(22);
                    JTextField phone=new JTextField(18);
                    Object[] fields={"On Android, open Devices → Connection method → Create a Wi-Fi Direct group.",
                        "Joining may interrupt internet access on this PC.","Phone network",networks,
                        "Group password",password,"Phone address (leave blank to detect automatically)",phone};
                    int result=JOptionPane.showConfirmDialog(window,fields,"Join Wi-Fi Direct",
                            JOptionPane.OK_CANCEL_OPTION,JOptionPane.PLAIN_MESSAGE);
                    if(result!=JOptionPane.OK_OPTION) {
                        directButton.setEnabled(true);
                        report("Ready");
                        return;
                    }
                    InetAddress target=phone.getText().isBlank()?null:phoneAddress(phone.getText().trim());
                    char[] secret=password.getPassword();
                    password.setText("");
                    switchWifi(adapter,String.valueOf(networks.getSelectedItem()),secret,target);
                } catch(Exception e) { wifiFailure(e); }
            }
        }.execute();
    }

    private void switchWifi(WifiDirect adapter,String ssid,char[] secret,InetAddress target) {
        boolean join=ssid!=null;
        if(!host.clients.isEmpty()) {
            if(secret!=null) Arrays.fill(secret,'\0');
            directButton.setEnabled(true);
            report("Finish active transfers first");
            return;
        }
        boolean wasPaused=host.paused;
        host.paused=true;
        report(join?"Joining the phone network…":"Leaving Wi-Fi Direct…");
        new SwingWorker<Void,Void>() {
            protected Void doInBackground() throws Exception {
                if(join) {
                    previousAddress=host.listener.getInetAddress();
                    wifi=adapter;
                    try {
                        InetAddress local=phoneAddress(adapter.join(ssid,secret));
                        InetAddress owner=target==null?adapter.groupOwner():target;
                        if(local.equals(owner) || !Host.onNetwork(local,owner))
                            throw new IOException("Check the phone address in the group dialog");
                        host.rebind(local);
                        host.connectTo(owner,Link.PHONE_PORT);
                    } catch(Exception failure) {
                        try { adapter.leave(); } catch(IOException cleanup) { failure.addSuppressed(cleanup); }
                        if(!adapter.needsCleanup()) wifi=null;
                        throw failure;
                    }
                } else {
                    host.connectTo(null,0);
                    try { adapter.leave(); }
                    finally {
                        if(!adapter.needsCleanup()) wifi=null;
                        InetAddress address=NetworkInterface.getByInetAddress(previousAddress)!=null ?
                                previousAddress : InetAddress.getByName("127.0.0.1");
                        host.rebind(address);
                    }
                }
                if(host.listener.getInetAddress().isSiteLocalAddress()) host.advertise(Desktop.this::report);
                return null;
            }
            protected void done() {
                host.paused=wasPaused;
                directButton.setEnabled(true);
                directButton.setText(wifi==null?"Wi-Fi Direct":"Leave group");
                updateNetworkLabel();
                try {
                    get();
                    if(!join) { restorePhone(); report("Left Wi-Fi Direct"); }
                    else if(!wasPaused && host.pairings.snapshot().isEmpty()) pair();
                    else report("Wi-Fi Direct joined · use PC connects on Android or scan Pair phone");
                } catch(Exception e) { wifiFailure(e); }
            }
        }.execute();
    }

    void pair() {
        try {
            String code = host.listener.getInetAddress().getHostAddress()+"|"+host.fingerprint+"|"+host.pairings.invite()+(host.phone()==null?"":"|callback");
            var matrix = new QRCodeWriter().encode(code,BarcodeFormat.QR_CODE,320,320);
            BufferedImage qr = new BufferedImage(320,320,BufferedImage.TYPE_INT_RGB);
            for (int x=0;x<320;x++) for(int y=0;y<320;y++) qr.setRGB(x,y,matrix.get(x,y)?0:0xffffff);
            JTextField manual = new JTextField(code,25);
            manual.setEditable(false);
            JOptionPane.showMessageDialog(window,new Object[]{new JLabel(new ImageIcon(qr)),
                "Scan once within 2 minutes. Closing this dialog expires the code.",manual},
                "Pair a device",JOptionPane.PLAIN_MESSAGE);
        } catch (Exception e) { report(e.getMessage()); }
        finally { host.pairings.clearInvite(); }
    }
    void shareClipboard() {
        try {
            Object data = Toolkit.getDefaultToolkit().getSystemClipboard().getData(DataFlavor.stringFlavor);
            String s = (String)data;
            if (s.length()>20000) { report("Clipboard text too long"); return; }
            if (JOptionPane.showConfirmDialog(window,"Share this clipboard snapshot with paired phones until cleared?",
                    "Share text",JOptionPane.YES_NO_OPTION)==JOptionPane.YES_OPTION) {
                host.clipboard=s;
                report("Clipboard snapshot shared");
            }
        } catch(Exception e) { report("Copy text first"); }
    }
    void receiveClipboard(String value) {
        SwingUtilities.invokeLater(()->{
            JTextArea view = new JTextArea(value,6,32);
            view.setEditable(false);
            view.setLineWrap(true);
            if (JOptionPane.showConfirmDialog(window,new JScrollPane(view),
                    "Copy received text to clipboard?",JOptionPane.YES_NO_OPTION)==JOptionPane.YES_OPTION)
                Toolkit.getDefaultToolkit().getSystemClipboard().setContents(
                        new java.awt.datatransfer.StringSelection(value),null);
        });
    }
    synchronized void record(String entry) {
        try {
            if(entry.contains("   Received   ")) try {
                new ProcessBuilder("notify-send","TransFur","Received and verified a file in your inbox").start();
            } catch(IOException ignored) {}
            Files.writeString(home.resolve("history.log"),entry+"\n",StandardOpenOption.CREATE,
                    StandardOpenOption.APPEND,LinkOption.NOFOLLOW_LINKS);
        } catch(IOException e) { report("History unavailable · "+e.getMessage()); }
    }
    void history() {
        Path path=home.resolve("history.log");
        try {
            var rows=Files.exists(path)?Files.readAllLines(path):new ArrayList<String>();
            Collections.reverse(rows);
            JTextArea text=new JTextArea(14,60);
            text.setEditable(false);
            JTextField query=new JTextField();
            query.putClientProperty("JTextField.placeholderText","Search transfers");
            Runnable filter=()->text.setText(rows.stream().filter(s->s.toLowerCase(Locale.ROOT)
                .contains(query.getText().toLowerCase(Locale.ROOT))).collect(java.util.stream.Collectors.joining("\n")));
            query.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
                public void changedUpdate(javax.swing.event.DocumentEvent e) { filter.run(); }
                public void insertUpdate(javax.swing.event.DocumentEvent e) { filter.run(); }
                public void removeUpdate(javax.swing.event.DocumentEvent e) { filter.run(); }
            });
            filter.run();
            JOptionPane.showMessageDialog(window,new Object[]{query,new JScrollPane(text)},"Completed transfers",JOptionPane.PLAIN_MESSAGE);
        } catch(IOException e) { report(e.getMessage()); }
    }
    void open(boolean preview) throws Exception {
        if (!Files.exists(home, LinkOption.NOFOLLOW_LINKS))
            Files.createDirectory(home, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        if (!Files.isDirectory(home,LinkOption.NOFOLLOW_LINKS) ||
            !Files.getPosixFilePermissions(home).equals(PosixFilePermissions.fromString("rwx------")))
            throw new IOException("Expected a private directory (0700) at "+home);
        ArrayList<InetAddress> ips = new ArrayList<>();
        if (preview) ips.add(InetAddress.getLoopbackAddress());
        else for (var net : Collections.list(NetworkInterface.getNetworkInterfaces()))
            for (var ip : Collections.list(net.getInetAddresses()))
                if (ip instanceof Inet4Address && ip.isSiteLocalAddress()) ips.add(ip);
        if (ips.isEmpty()) ips.add(InetAddress.getByName("127.0.0.1"));
        InetAddress direct=ips.stream().filter(Desktop::directAddress).findFirst().orElse(null);
        InetAddress address = ips.size()==1 ? ips.get(0) : (InetAddress)JOptionPane.showInputDialog(
            window,"Choose your local interface","TransFur",JOptionPane.QUESTION_MESSAGE,null,ips.toArray(),direct!=null?direct:ips.get(0));
        if (address==null) return;
        host = new Host(home,address,preview ? 0 : Link.PORT);
        window.setIconImage(icon);
        window.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        JPanel main = new JPanel(new BorderLayout(12,18));
        main.setBorder(new EmptyBorder(22,24,22,24));
        JPanel title = new JPanel(new BorderLayout(12,0));
        title.add(new JLabel(new ImageIcon(icon.getScaledInstance(56,56,Image.SCALE_SMOOTH))),BorderLayout.WEST);
        JPanel identity=new JPanel(new GridLayout(2,1));
        JLabel brand=new JLabel("TransFur  "+version());
        brand.setFont(brand.getFont().deriveFont(Font.BOLD,21f));
        brand.setForeground(UIManager.getColor("TransFur.brand"));
        identity.add(brand);
        networkLabel.setForeground(UIManager.getColor("TransFur.highlight"));
        identity.add(networkLabel);
        updateNetworkLabel();
        title.add(identity);
        JPanel pairing=new JPanel(new FlowLayout(FlowLayout.RIGHT));
        pairing.add(directButton);
        pairing.add(button("PC connects",this::configurePhone));
        JButton pairPhone=button("Pair phone",this::pair);
        pairPhone.putClientProperty("FlatLaf.styleClass","pair");
        pairing.add(pairPhone);
        title.add(pairing,BorderLayout.EAST);
        main.add(title,BorderLayout.NORTH);
        JPanel files = new JPanel(new BorderLayout(0,10));
        files.add(new JLabel("Shared with paired phones   ·   Drop files or folders here"),BorderLayout.NORTH);
        JList<String> list = new JList<>(names);
        list.setCellRenderer(plainRenderer());
        list.setFixedCellHeight(32);
        list.setTransferHandler(new TransferHandler() {
            public boolean canImport(TransferSupport s) { return s.isDataFlavorSupported(DataFlavor.javaFileListFlavor); }
            public boolean importData(TransferSupport s) {
                try {
                    var values = (java.util.List<?>)s.getTransferable().getTransferData(DataFlavor.javaFileListFlavor);
                    share(values.toArray(File[]::new));
                    return true;
                } catch(Exception e) { report(e.getMessage()); return false; }
            }
        });
        files.add(new JScrollPane(list));
        JPanel actions = new JPanel(new FlowLayout(FlowLayout.LEFT));
        JButton shareFiles=button("Share files",this::select);
        shareFiles.putClientProperty("FlatLaf.styleClass","share");
        actions.add(shareFiles);
        actions.add(button("Stop sharing",()->{
            for (String n : list.getSelectedValuesList()) { host.offers.remove(n); names.removeElement(n); }
        }));
        JButton openInbox=button("Open inbox",()->{
            try { new ProcessBuilder("xdg-open",host.inbox.toString()).start(); }
            catch(IOException e) { report(host.inbox.toString()); }
        });
        actions.add(openInbox);
        JButton pause = new JButton("Pause");
        pause.addActionListener(e->{
            if (host.paused) { host.paused=false; pause.setText("Pause"); report("Ready to resume"); }
            else { host.pause(); pause.setText("Resume"); report("Paused · saved blocks kept"); }
        });
        actions.add(pause);
        files.add(actions,BorderLayout.SOUTH);

        JPanel footer = new JPanel(new GridLayout(2,1,0,8));
        status.putClientProperty("html.disable",true);
        status.setForeground(UIManager.getColor("TransFur.highlight"));
        footer.add(status);
        footer.add(bar);
        main.add(footer,BorderLayout.SOUTH);
        JMenuBar menus = new JMenuBar();
        JMenu options = new JMenu("Devices and clipboard");
        JCheckBoxMenuItem bt = new JCheckBoxMenuItem("Accept paired Bluetooth connections");
        bt.addActionListener(e->toggleBluetooth(bt));
        options.add(bt);
        options.add("Ask about name conflicts again").addActionListener(e->remembered=null);
        options.add("Speed limit per connection").addActionListener(e->{
            JSpinner mb = new JSpinner(new SpinnerNumberModel((int)(host.speedLimit/1000000),0,10000,1));
            if (JOptionPane.showConfirmDialog(window,new Object[]{"MB/s for new transfers · 0 is unlimited",mb},
                "Speed limit",JOptionPane.OK_CANCEL_OPTION)==JOptionPane.OK_OPTION)
                host.speedLimit = ((Integer)mb.getValue())*1000000L;
        });
        options.add("Share clipboard snapshot").addActionListener(e->shareClipboard());
        options.add("Clear shared text").addActionListener(e->{ host.clipboard=""; report("Shared text cleared"); });
        options.add("Paired phones").addActionListener(e->{
            var entries=host.pairings.snapshot();
            if(entries.isEmpty()) { report("No paired phones"); return; }
            Object name=JOptionPane.showInputDialog(window,"Select a phone to disconnect and forget",
                "Paired phones",JOptionPane.PLAIN_MESSAGE,null,entries.values().toArray(),null);
            if(name!=null) for (var entry:entries.entrySet()) if(entry.getValue().equals(name)) try {
                host.revoke(entry.getKey());
                if(host.pairings.snapshot().isEmpty()) { host.connectTo(null,0); updateNetworkLabel(); Files.deleteIfExists(phoneSetting()); }
                pause.setText("Pause");
                report("Device forgotten · other phones can resume");
            } catch(IOException ex) { report(ex.getMessage()); }
        });
        options.add("Forget all phones").addActionListener(e->{
            if (JOptionPane.showConfirmDialog(window,"Disconnect and revoke access for all phones?",
                    "Forget devices",JOptionPane.YES_NO_OPTION)==JOptionPane.YES_OPTION) try {
                host.revoke();
                host.connectTo(null,0); updateNetworkLabel(); Files.deleteIfExists(phoneSetting());
                host.clipboard="";
                pause.setText("Pause");
                report("Access revoked · scan a new code to pair");
            } catch(IOException ex) { report(ex.getMessage()); }
        });
        menus.add(options);
        JMenu activity=new JMenu("Activity");
        activity.add("Transfer history").addActionListener(e->history());
        activity.add("Benchmark storage and encryption").addActionListener(e->new Thread(()->{
            try {
                String result=Benchmark.measure(home);
                SwingUtilities.invokeLater(()->JOptionPane.showMessageDialog(window,result));
            } catch(Exception ex) { report(ex.getMessage()); }
        }).start());
        menus.add(activity);
        JMenu sync = new JMenu("Folder sync");
        JCheckBoxMenuItem enable = new JCheckBoxMenuItem("Share the Sync folder with paired phones");
        enable.addActionListener(e->host.syncEnabled=enable.isSelected());
        sync.add(enable);
        sync.add("Open Sync folder").addActionListener(e->{
            try { new ProcessBuilder("xdg-open",host.sync.toString()).start(); }
            catch(IOException ex) { report(host.sync.toString()); }
        });
        JCheckBoxMenuItem backups=new JCheckBoxMenuItem("Accept new files in Sync/Backups from paired phones this session");
        backups.addActionListener(e->host.acceptBackups=backups.isSelected());
        sync.add(backups);
        menus.add(sync);
        Dashboard dashboard=new Dashboard(this,files,options,sync,activity);
        main.add(dashboard);
        window.setJMenuBar(menus);
        window.setContentPane(main);
        window.setSize(920,680);
        window.setMinimumSize(new java.awt.Dimension(750,610));
        window.setLocationRelativeTo(null);
        if (preview) { window.addNotify(); window.validate(); return; }
        window.setVisible(true);
        Requests.listen(this);
        host.picker=items->{
            FutureTask<int[]> select=new FutureTask<>(()->{
                JList<String> choices=new JList<>(items);
                choices.setCellRenderer(new DefaultListCellRenderer() {
                    public Component getListCellRendererComponent(JList<?> list,Object value,int i,boolean selected,boolean focus) {
                        putClientProperty("html.disable",true);
                        return super.getListCellRendererComponent(list,value,i,selected,focus);
                    }
                });
                JScrollPane view=new JScrollPane(choices);
                view.setPreferredSize(new java.awt.Dimension(540,360));
                return JOptionPane.showConfirmDialog(window,new Object[]{"Select files to request. Confirm on the phone within two minutes.",view},
                    "Browse phone folder",JOptionPane.OK_CANCEL_OPTION)==JOptionPane.OK_OPTION?
                    choices.getSelectedIndices():new int[0];
            });
            SwingUtilities.invokeLater(select);
            try { return select.get(120,java.util.concurrent.TimeUnit.SECONDS); }
            catch(Exception ex) { throw new IOException("Folder request expired",ex); }
        };
        host.history=this::record;
        host.conflict=this::conflict;
        host.acceptText=this::receiveClipboard;
        host.advertise(this::report);
        host.start(this::approve,(name,saved,size)->SwingUtilities.invokeLater(()->{
            bar.setValue(size==0 ? 1000 : (int)(1000.0*saved/size));
            dashboard.progress(name,saved,size);
        }),this::report);
        restorePhone();
        Runtime.getRuntime().addShutdownHook(new Thread(()->{
            WifiDirect active=wifi;
            if(active!=null) try { active.leave(); } catch(IOException ignored) {}
        },"Restore Wi-Fi"));
        if (SystemTray.isSupported()) {
            TrayIcon tray = new TrayIcon(icon,"TransFur");
            tray.setImageAutoSize(true);
            Runnable show=()->{window.setVisible(true); window.setState(Frame.NORMAL); window.toFront();};
            tray.addActionListener(e->show.run());
            tray.setPopupMenu(trayMenu(show,pause,openInbox,dashboard));
            try {
                SystemTray.getSystemTray().add(tray);
                window.setDefaultCloseOperation(JFrame.HIDE_ON_CLOSE);
            } catch (AWTException ignored) {}
        }
    }
    private static void shortcut(PopupMenu menu,String name,Runnable action) {
        menu.add(new MenuItem(name)).addActionListener(e->action.run());
    }
    PopupMenu trayMenu(Runnable show,JButton pause,JButton inbox,Dashboard dashboard) {
        PopupMenu menu=new PopupMenu();
        shortcut(menu,"Open TransFur",show);
        menu.addSeparator();
        shortcut(menu,"Share files",()->{ show.run(); select(); });
        shortcut(menu,"Open inbox",()->inbox.doClick(0));
        MenuItem toggle=menu.add(new MenuItem(pause.getText()));
        toggle.addActionListener(e->pause.doClick(0));
        pause.addPropertyChangeListener("text",e->toggle.setLabel(pause.getText()));
        menu.addSeparator();
        shortcut(menu,"Pair phone",()->{ show.run(); pair(); });
        shortcut(menu,"Help",()->{ show.run(); dashboard.openHelp(); });
        menu.addSeparator();
        shortcut(menu,"Quit",()->System.exit(0));
        return menu;
    }
    static String version() {
        try(var in=Desktop.class.getResourceAsStream("/VERSION")) {
            return in==null?"local":new String(in.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8).trim();
        } catch(IOException e) { return "local"; }
    }
    public static void main(String[] args) {
        if(args.length==1 && args[0].equals("--version")) {
            System.out.println("TransFur "+version());
            return;
        }
        Path home=Path.of(System.getProperty("user.home"),".transfur");
        if(args.length>0 && args[0].equals("--send")) {
            try {
                if(!Files.exists(home,LinkOption.NOFOLLOW_LINKS))
                    Files.createDirectory(home,PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
                if(!Files.getPosixFilePermissions(home,LinkOption.NOFOLLOW_LINKS).equals(PosixFilePermissions.fromString("rwx------")))
                    throw new IOException("Expected private TransFur directory");
                Requests.enqueue(home,args);
            } catch(IOException ex) { System.err.println(ex.getMessage()); System.exit(1); }
            return;
        }
        boolean dark="dark".equals(System.getenv("TRANSFUR_THEME"));
        if (System.getenv("TRANSFUR_THEME")==null) try {
            Process theme=new ProcessBuilder("gsettings","get","org.gnome.desktop.interface","color-scheme").start();
            if(theme.waitFor(750,java.util.concurrent.TimeUnit.MILLISECONDS))
                dark=theme.inputReader().lines().anyMatch(s->s.contains("prefer-dark"));
            else theme.destroy();
        } catch(Exception ignored) {}
        FlatLaf.registerCustomDefaultsSource("app.transfur.theme");
        if (dark) FlatDarkLaf.setup();
        else FlatLightLaf.setup();
        SwingUtilities.invokeLater(()->{
            try { new Desktop(Path.of(System.getProperty("user.home"),".transfur")).open(false); }
            catch(Exception e) { JOptionPane.showMessageDialog(null,e.toString(),"TransFur",JOptionPane.ERROR_MESSAGE); }
        });
    }
}
