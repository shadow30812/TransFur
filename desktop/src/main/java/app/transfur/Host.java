package app.transfur;

import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.security.*;
import java.security.cert.X509Certificate;
import java.util.*;
import java.util.concurrent.*;
import javax.net.ssl.*;

final class Host implements Closeable {
    volatile SSLServerSocket listener;
    private final SSLContext context;
    private volatile Thread connector;
    private volatile InetAddress phone;
    private Transfer.Approval approval;
    private Transfer.Progress progressSink;
    private java.util.function.Consumer<String> statusSink;
    final String fingerprint;
    final Pairings pairings;
    volatile Catalog.Picker picker=names->new int[0];
    volatile String clipboard = "";
    volatile java.util.function.Consumer<String> acceptText = t -> {};
    private volatile javax.jmdns.JmDNS discovery;
    final Path inbox;
    final Path sync;
    volatile boolean syncEnabled;
    volatile boolean acceptBackups;
    final Map<String,Path> offers = new ConcurrentSkipListMap<>();
    final Set<Socket> clients = ConcurrentHashMap.newKeySet();
    volatile Transfer.Resolve conflict=name->Transfer.Conflict.STOP;
    volatile boolean paused;
    volatile long speedLimit;
    volatile java.util.function.Consumer<String> history=s->{};
    final ExecutorService workers = Executors.newFixedThreadPool(4);

    Host(Path home, InetAddress address, int port) throws Exception {
        inbox = home.resolve("Inbox");
        Files.createDirectories(inbox);
        sync = home.resolve("Sync");
        Files.createDirectories(sync);
        Path id = home.resolve("identity.p12");
        char[] password = "TransFur-local".toCharArray();
        if (!Files.exists(id, LinkOption.NOFOLLOW_LINKS)) {
            Process p = new ProcessBuilder(System.getProperty("java.home") + "/bin/keytool",
                    "-genkeypair", "-alias","host", "-storetype","PKCS12", "-keystore",id.toString(),
                    "-storepass",new String(password),"-keyalg","EC","-groupname","secp256r1",
                    "-validity","3650","-dname","CN=TransFur").inheritIO().start();
            if (p.waitFor()!=0) throw new IOException("Could not create device identity");
        }
        KeyStore ks = KeyStore.getInstance(id.toFile(),password);
        fingerprint = Link.pin((X509Certificate)ks.getCertificate("host"));
        KeyManagerFactory km = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        km.init(ks,password);
        SSLContext ctx = SSLContext.getInstance("TLS");
        ctx.init(km.getKeyManagers(),null,null);
        context=ctx;
        pairings=new Pairings(home);
        listener = (SSLServerSocket)ctx.getServerSocketFactory().createServerSocket(port,8,address);
    }

    void revoke() throws IOException { revoke(null); }
    void revoke(String id) throws IOException {
        pause();
        pairings.remove(id);
        paused=false;
    }

    void advertise(java.util.function.Consumer<String> status) {
        var bound=listener;
        Thread t = new Thread(()->{
            try {
                var dns = javax.jmdns.JmDNS.create(bound.getInetAddress());
                synchronized(this) {
                    if (!bound.isClosed() && bound==listener) discovery=dns;
                }
                if (bound.isClosed() || bound!=listener) { dns.close(); return; }
                dns.registerService(javax.jmdns.ServiceInfo.create("_transfur._tcp.local.",
                    "TransFur " + fingerprint.substring(0,8),bound.getLocalPort(),"version=1"));
            } catch (IOException e) { status.accept("Discovery unavailable · use QR pairing"); }
        });
        t.setDaemon(true);
        t.start();
    }

    void start(Transfer.Approval approve, Transfer.Progress progress, java.util.function.Consumer<String> status) {
        approval=approve;
        progressSink=progress;
        statusSink=status;
        var bound=listener;
        Thread loop = new Thread(()->{
            while (!bound.isClosed()) try {
                SSLSocket s = (SSLSocket)bound.accept();
                synchronized(this) {
                    if (bound!=listener) s.close();
                    else serve(s);
                }
            } catch (IOException ex) { if (!bound.isClosed()) status.accept(ex.getMessage()); }
        },"TransFur listener");
        loop.setDaemon(true);
        loop.start();
    }

    synchronized void rebind(InetAddress local) throws IOException {
        Transfer.require(clients.isEmpty() && !listener.isClosed(),"Finish active transfers before switching networks");
        if (listener.getInetAddress().equals(local)) return;
        var previous=listener;
        var next=(SSLServerSocket)context.getServerSocketFactory().createServerSocket(
                previous.getLocalPort(),8,local);
        connectTo(null,0);
        pairings.clearInvite();
        listener=next;
        previous.close();
        var dns=discovery;
        discovery=null;
        if (dns!=null) {
            Thread clean=new Thread(()->{ try { dns.close(); } catch(IOException ignored) {} });
            clean.setDaemon(true);
            clean.start();
        }
        start(approval,progressSink,statusSink);
    }

    private synchronized void serve(SSLSocket s) throws IOException {
        if (paused || listener.isClosed() || clients.size()>=4) { s.close(); return; }
        clients.add(s);
        try {
            workers.execute(()->{
                try (s; Link link = new Link(s,speedLimit)) {
                    if (!paused) handle(link,approval,progressSink);
                } catch (IOException ex) { statusSink.accept("Stopped · " + ex.getMessage()); }
                finally { clients.remove(s); }
            });
        } catch (RejectedExecutionException e) { clients.remove(s); s.close(); }
    }

    InetAddress phone() { return phone; }

    synchronized void connectTo(InetAddress target,int port) throws IOException {
        if (target!=null) {
            InetAddress local=listener.getInetAddress();
            Transfer.require(target instanceof Inet4Address &&
                (local.isLoopbackAddress() ? target.isLoopbackAddress() :
                 target.isSiteLocalAddress() && !target.equals(local) && onNetwork(local,target)),
                "Choose a phone on the selected local network");
        }
        if (connector!=null) connector.interrupt();
        phone=target;
        connector=null;
        if (target==null) return;
        connector=new Thread(()->{
            int delay=200;
            while (!listener.isClosed() && Thread.currentThread()==connector) {
                if (!paused && clients.size()<4) {
                    try {
                        dialPhone(target,port);
                        delay=200;
                        continue;
                    } catch (IOException ignored) {
                        // Android only listens when it has a request ready.
                        delay=Math.min(2000,delay*2);
                    }
                }
                try { Thread.sleep(delay); }
                catch (InterruptedException stop) { return; }
            }
        },"TransFur phone connection");
        connector.setDaemon(true);
        connector.start();
    }

    static boolean onNetwork(InetAddress local,InetAddress target) throws SocketException {
        NetworkInterface net=NetworkInterface.getByInetAddress(local);
        if (net==null) return false;
        for (InterfaceAddress entry:net.getInterfaceAddresses()) {
            if (!entry.getAddress().equals(local) || target.equals(entry.getBroadcast())) continue;
            int prefix=entry.getNetworkPrefixLength();
            if (prefix<1 || prefix>32) continue;
            byte[] a=local.getAddress(), b=target.getAddress();
            if (a.length!=4 || b.length!=4) return false;
            for (int i=0;i<prefix;i++)
                if (((a[i/8]^b[i/8]) & (128 >> (i%8)))!=0) return false;
            return true;
        }
        return false;
    }

    private void dialPhone(InetAddress target,int port) throws IOException {
        Socket raw=new Socket();
        try {
            InetAddress local=listener.getInetAddress();
            Transfer.require(local.isLoopbackAddress() || onNetwork(local,target),"Network changed");
            raw.bind(new InetSocketAddress(local,0));
            raw.connect(new InetSocketAddress(target,port),1500);
            raw.setSoTimeout(2000);
            Transfer.require(raw.getInputStream().read()==Link.READY,"Phone unavailable");
            SSLSocket secure=(SSLSocket)context.getSocketFactory().createSocket(
                    raw,target.getHostAddress(),port,true);
            secure.setUseClientMode(false);
            synchronized (this) {
                if (Thread.currentThread()!=connector) { secure.close(); return; }
                serve(secure);
            }
        } catch (IOException | RuntimeException e) { raw.close(); throw e; }
    }

    void handle(Link link, Transfer.Approval approve, Transfer.Progress progress) throws IOException {
        String action = link.authenticate(pairings::authenticate);
        long started=System.nanoTime();
        long[] length={0};
        String[] item={null};
        Transfer.Progress tracked=(name,bytes,size)->{
            length[0]=size;
            item[0]=name;
            progress.update(name,bytes,size);
        };
        switch (action) {
            case "pair" -> {
                String model=link.in.readUTF();
                if(paused) throw new IOException("Paused");
                link.out.writeUTF(pairings.add(model));
                link.out.flush();
            }
            case "manifest", "syncPush", "syncPull" -> {
                if (!syncEnabled) throw new IOException("Enable sync on the PC first");
                if (action.equals("manifest")) Sync.write(Sync.scan(sync),link.out);
                else if (action.equals("syncPush")) link.receive(sync,(name,size)->
                    (acceptBackups && name.startsWith("Backups/") && size<=sync.toFile().getUsableSpace()/2)
                    || approve.accept(name,size),tracked);
                else {
                    String name = Transfer.safe(link.in.readUTF());
                    Path path = sync.resolve(name);
                    if (!path.toRealPath().equals(path)) throw new IOException("Unsafe sync path");
                    link.send(path,name,tracked);
                }
            }
            case "mkdir" -> {
                String name=Transfer.safe(link.in.readUTF());
                if(!approve.accept(name+"/",0)) throw new IOException("Folder declined");
                Transfer.directory(inbox,name);
                link.out.writeBoolean(true);
                link.out.flush();
            }
            case "send" -> Transfer.receive(inbox,link.in,link.out,approve,tracked,conflict);
            case "speed" -> {
                int blocks=link.in.readInt();
                link.probe(true,blocks);
                link.probe(false,blocks);
            }
            case "readText" -> {
                link.out.writeUTF(clipboard);
                link.out.flush();
            }
            case "writeText" -> {
                acceptText.accept(link.in.readUTF());
                link.out.writeBoolean(true);
                link.out.flush();
            }
            case "catalog" -> Catalog.browse(link,picker);
            case "list" -> {
                var snapshot = new TreeMap<>(offers);
                link.out.writeInt(snapshot.size());
                for (var entry:snapshot.entrySet()) {
                    link.out.writeUTF(entry.getKey());
                    link.out.writeBoolean(Files.isDirectory(entry.getValue(),LinkOption.NOFOLLOW_LINKS));
                }
                link.out.flush();
            }
            case "get" -> {
                String name = Transfer.safe(link.in.readUTF());
                Path file = offers.get(name);
                if (file == null || !file.toRealPath().equals(file)) throw new IOException("Offer unavailable");
                link.send(file,name,tracked);
            }
            default -> throw new IOException("Unknown request");
        }
        if(item[0]!=null) {
            double elapsed=(System.nanoTime()-started)/1e9;
            String direction=action.equals("get") || action.equals("syncPull") ? "Sent" : "Received";
            history.accept(String.format(Locale.ROOT,"%s   %s   %s   %,d bytes   %.2f s   %.2f MB/s",
                java.time.LocalDateTime.now().withNano(0),direction,item[0],length[0],elapsed,length[0]/1e6/elapsed));
        }
    }

    void pause() {
        paused = true;
        for (Socket client : clients) try { client.close(); } catch (IOException ignored) {}
    }
    public void close() throws IOException {
        connectTo(null,0);
        pause();
        listener.close();
        workers.shutdownNow();
        if (discovery!=null) discovery.close();
    }
}
