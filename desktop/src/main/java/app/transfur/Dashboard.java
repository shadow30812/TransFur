package app.transfur;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.nio.file.*;
import java.util.*;

final class Dashboard extends JPanel {
    private final CardLayout layout=new CardLayout();
    private final JPanel pages=new JPanel(layout);
    private final JPanel rail=new JPanel(new GridLayout(0,1,0,6));
    private final ButtonGroup group=new ButtonGroup();
    private final JPanel transfers=new JPanel();
    private final Map<String,Row> rows=new LinkedHashMap<>();
    private final DefaultListModel<String> received=new DefaultListModel<>();
    private final Desktop app;
    final HelpPanel help=new HelpPanel();
    final JToggleButton helpButton;
    void openHelp() { helpButton.doClick(0); }
    private final JLabel title=new JLabel();
    Dashboard(Desktop app,JPanel files,JMenu options,JMenu sync,JMenu activity) {
        super(new BorderLayout(20,10));
        this.app=app;
        JPanel side=new JPanel(new BorderLayout());
        JPanel contents=new JPanel(new BorderLayout());
        contents.add(rail,BorderLayout.NORTH);
        JScrollPane navigation=new JScrollPane(contents,JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED,JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        navigation.setBorder(null);
        navigation.setPreferredSize(new Dimension(155,360));
        side.add(navigation);
        add(side,BorderLayout.WEST);
        JPanel body=new JPanel(new BorderLayout(8,12));
        title.setFont(title.getFont().deriveFont(Font.BOLD,20f));
        body.add(title,BorderLayout.NORTH);
        body.add(pages);
        add(body);
        page("Overview",files,null).doClick(0);
        transfers.setLayout(new BoxLayout(transfers,BoxLayout.Y_AXIS));
        page("Transfers",new JScrollPane(transfers),null);
        page("Devices",actions(options,0,5,6),null);
        JList<String> inbox=new JList<>(received);
        inbox.setCellRenderer(Desktop.plainRenderer());
        inbox.setFixedCellHeight(30);
        JPanel browse=new JPanel(new BorderLayout());
        browse.add(new JScrollPane(inbox));
        browse.add(app.button("Open inbox",()->{
            try { new ProcessBuilder("xdg-open",app.host.inbox.toString()).start(); }
            catch(Exception e) { app.report(app.host.inbox.toString()); }
        }),BorderLayout.SOUTH);
        page("Inbox",browse,this::refresh);
        page("Folder sync",actions(sync,0,1,2),null);
        page("Clipboard",actions(options,3,4),null);
        page("History",actions(activity,0),null);
        page("Settings",actions(options,1,2),null);
        helpButton=page("Help",help,()->SwingUtilities.invokeLater(()->help.search.requestFocusInWindow()));
        registerKeyboardAction(e->openHelp(),KeyStroke.getKeyStroke("F1"),WHEN_IN_FOCUSED_WINDOW);
    }
    private JPanel actions(JMenu menu,int... indexes) {
        JPanel col=new JPanel(new GridLayout(0,1,0,10));
        for(int i:indexes) {
            JMenuItem item=menu.getItem(i);
            if(item instanceof JCheckBoxMenuItem) {
                JCheckBox box=new JCheckBox(item.getText());
                box.setModel(item.getModel());
                col.add(box);
            } else col.add(app.button(item.getText(),item::doClick));
        }
        JPanel panel=new JPanel(new BorderLayout());
        panel.add(col,BorderLayout.NORTH);
        return panel;
    }
    private JToggleButton page(String label,JComponent content,Runnable enter) {
        JToggleButton nav=new JToggleButton(label);
        nav.setHorizontalAlignment(SwingConstants.LEFT);
        nav.setMargin(new Insets(10,15,10,22));
        nav.putClientProperty("FlatLaf.style","selectedBackground: #17665f; selectedForeground: #ffffff");
        group.add(nav);
        rail.add(nav);
        pages.add(content,label);
        nav.addActionListener(e->{
            title.setText(label);
            layout.show(pages,label);
            if(enter!=null) enter.run();
        });
        return nav;
    }
    private void refresh() {
        new SwingWorker<String[],Void>() {
            protected String[] doInBackground() throws Exception {
                try(var files=Files.walk(app.host.inbox)) {
                    return files.filter(p->Files.isRegularFile(p,LinkOption.NOFOLLOW_LINKS))
                        .map(p->app.host.inbox.relativize(p).toString())
                        .map(s->s.startsWith(".transfur-")?"Partial · "+s.substring(10):s)
                        .limit(2000).sorted().toArray(String[]::new);
                }
            }
            protected void done() {
                try { var result=get(); received.clear(); for(String name:result) received.addElement(name); }
                catch(Exception e) { app.report("Inbox unavailable"); }
            }
        }.execute();
    }
    private static final class Row extends JPanel {
        final JProgressBar bar=new JProgressBar(0,1000);
        final JLabel label=new JLabel();
        long start=System.nanoTime(),initial;
        Row(long saved) {
            super(new BorderLayout(0,6));
            initial=saved;
            label.putClientProperty("html.disable",true);
            setBorder(new EmptyBorder(10,8,10,8));
            add(label,BorderLayout.NORTH);
            add(bar);
            setMaximumSize(new Dimension(Integer.MAX_VALUE,70));
        }
    }
    void progress(String name,long saved,long size) {
        Row row=rows.get(name);
        if(row==null || row.bar.getValue()==1000 || saved<row.initial) {
            if(row!=null) transfers.remove(row);
            if(rows.size()>=100) transfers.remove(rows.remove(rows.keySet().iterator().next()));
            row=new Row(saved);
            rows.put(name,row);
            transfers.add(row,0);
            transfers.revalidate();
            transfers.repaint();
        }
        double speed=(saved-row.initial)*1000.0/Math.max(1,System.nanoTime()-row.start);
        int percent=size==0?1000:(int)(saved*1000.0/size);
        row.bar.setValue(percent);
        String caption=String.format(Locale.ROOT,"%s   ·   %.1f%%",name,percent/10.0);
        if(speed>0) caption+=String.format(Locale.ROOT,"   ·   %.1f MB/s   ·   %.0f s left",speed,(size-saved)/1e6/speed);
        row.label.setText(caption);
        app.status.setText(caption);
    }
}
