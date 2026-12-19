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
    final SSLServerSocket listener;
    final String fingerprint;
    final Pairings pairings;
    volatile String clipboard = "";
    volatile java.util.function.Consumer<String> acceptText = t -> {};
    private volatile javax.jmdns.JmDNS discovery;
    final Path inbox;
    final Path sync;
    volatile boolean syncEnabled;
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
        Thread t = new Thread(()->{
            try {
                var dns = javax.jmdns.JmDNS.create(listener.getInetAddress());
                discovery = dns;
                if (listener.isClosed()) { dns.close(); return; }
                dns.registerService(javax.jmdns.ServiceInfo.create("_transfur._tcp.local.",
                    "TransFur " + fingerprint.substring(0,8),listener.getLocalPort(),"version=1"));
            } catch (IOException e) { status.accept("Discovery unavailable · use QR pairing"); }
        });
        t.setDaemon(true);
        t.start();
    }

    void start(Transfer.Approval approve, Transfer.Progress progress, java.util.function.Consumer<String> status) {
        Thread loop = new Thread(()->{
            while (!listener.isClosed()) try {
                SSLSocket s = (SSLSocket)listener.accept();
                if (paused || clients.size()>=4) { s.close(); continue; }
                clients.add(s);
                workers.execute(()->{
                    try (s; Link link = new Link(s,speedLimit)) {
                        if (paused) return;
                        handle(link,approve,progress);
                    } catch (IOException ex) { status.accept("Stopped · " + ex.getMessage()); }
                    finally { clients.remove(s); }
                });
            } catch (IOException ex) { if (!listener.isClosed()) status.accept(ex.getMessage()); }
        },"TransFur listener");
        loop.setDaemon(true);
        loop.start();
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
                else if (action.equals("syncPush")) link.receive(sync,approve,tracked);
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
        pause();
        listener.close();
        workers.shutdownNow();
        if (discovery!=null) discovery.close();
    }
}
