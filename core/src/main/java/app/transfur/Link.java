package app.transfur;

import javax.net.ssl.*;
import java.io.*;
import java.net.*;
import java.nio.file.Path;
import java.security.*;
import java.security.cert.*;
import java.util.*;

public final class Link implements Closeable {
    public static final int PORT = 49494;
    public static final String MAGIC = "TransFur/1";
    public final SSLSocket socket;
    public final DataInputStream in;
    public final DataOutputStream out;

    public Link(SSLSocket socket) throws IOException {
        this(socket,0);
    }

    public Link(SSLSocket socket,long bytesPerSecond) throws IOException {
        this.socket = socket;
        socket.setEnabledProtocols(new String[]{"TLSv1.3"});
        // A local Bluetooth bridge can queue an entire block before the radio
        // drains it. Keep writes under backpressure until the peer is nearly
        // caught up, so the receipt timeout doesn't include minutes of queued data.
        if (socket.getInetAddress().equals(socket.getLocalAddress())) {
            socket.setSendBufferSize(65536);
        }
        socket.setSoTimeout(120000);
        socket.setTcpNoDelay(true);
        socket.startHandshake();
        RateLimit download = new RateLimit(bytesPerSecond), upload = new RateLimit(bytesPerSecond);
        in = new DataInputStream(new BufferedInputStream(new FilterInputStream(socket.getInputStream()) {
            public int read(byte[] bytes,int offset,int length) throws IOException {
                int n = in.read(bytes,offset,Math.min(65536,length));
                download.pace(n);
                return n;
            }
        },65536));
        out = new DataOutputStream(new BufferedOutputStream(new FilterOutputStream(socket.getOutputStream()) {
            public void write(byte[] bytes,int offset,int length) throws IOException {
                while (length>0) {
                    int n = Math.min(65536,length);
                    upload.pace(n);
                    out.write(bytes,offset,n);
                    offset+=n;
                    length-=n;
                }
            }
        },65536));
    }

    public static String pin(X509Certificate certificate) throws CertificateEncodingException {
        return Transfer.hex(Transfer.sha().digest(certificate.getEncoded()));
    }

    public static SSLSocket dial(String host, int port, String fingerprint) throws Exception {
        InetAddress address = InetAddress.getByName(host);
        Transfer.require(address.isSiteLocalAddress() || address.isLinkLocalAddress()
                || address.isLoopbackAddress(), "Use a local network address");
        SSLSocket socket = (SSLSocket)pinned(fingerprint).createSocket();
        try {
            socket.connect(new InetSocketAddress(address, port), 6000);
            return socket;
        } catch (IOException e) { socket.close(); throw e; }
    }

    private static SSLSocketFactory pinned(String fingerprint) throws Exception {
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(null, new TrustManager[]{new X509TrustManager() {
            public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
            public void checkClientTrusted(X509Certificate[] chain, String type) throws CertificateException {
                throw new CertificateException("Clients unsupported");
            }
            public void checkServerTrusted(X509Certificate[] chain, String type) throws CertificateException {
                if (chain.length == 0 || !pin(chain[0]).equals(fingerprint))
                    throw new CertificateException("PC identity mismatch. Scan the pairing code again.");
                chain[0].checkValidity();
            }
        }}, null);
        return context.getSocketFactory();
    }

    public static final int PHONE_PORT=49496;

    // Only the TCP direction changes. Android still verifies the PC certificate
    // before Link.login can send a pairing token. No persistent phone listener.
    public static SSLSocket awaitPC(String host,String fingerprint) throws Exception {
        InetAddress pc=InetAddress.getByName(host);
        Transfer.require(pc.isSiteLocalAddress() || pc.isLinkLocalAddress() || pc.isLoopbackAddress(),
                "Use a local PC address");
        InetAddress local;
        try (DatagramSocket route=new DatagramSocket()) {
            route.connect(pc,PHONE_PORT);
            local=route.getLocalAddress();
        }
        Transfer.require(!local.isAnyLocalAddress(),"Join the PC network first");
        return awaitPC(local,pc,PHONE_PORT,fingerprint,12000);
    }

    static SSLSocket awaitPC(InetAddress local, InetAddress pc, int port, String fingerprint,
                             int timeout) throws Exception {
        SSLSocketFactory factory=pinned(fingerprint);
        long deadline=System.nanoTime()+timeout*1000000L;
        // Parallel files serialize only the accept, never TLS or file I/O.
        Socket raw;
        synchronized (acceptLock) {
            try (ServerSocket listener=new ServerSocket()) {
                listener.setReuseAddress(true);
                listener.bind(new InetSocketAddress(local,port),1);
                for (;;) {
                    long left=(deadline-System.nanoTime())/1000000L;
                    if (left<=0) throw new SocketTimeoutException("Enable PC connects on Linux");
                    listener.setSoTimeout((int)left);
                    raw=listener.accept();
                    if (pc==null ? raw.getInetAddress().isSiteLocalAddress() :
                            pc.equals(raw.getInetAddress())) break;
                    raw.close();
                }
            }
        }
        try {
            raw.getOutputStream().write(READY);
            return (SSLSocket)factory.createSocket(raw,raw.getInetAddress().getHostAddress(),raw.getPort(),true);
        } catch (Exception e) { raw.close(); throw e; }
    }
    private static final Object acceptLock=new Object();
    public static final int READY=0x54;

    public void login(String token, String action) throws IOException {
        out.writeUTF(MAGIC);
        out.writeUTF(token);
        out.writeUTF(action);
        out.flush();
        Transfer.require(in.readBoolean(), "Pairing declined or expired");
    }
    public String authenticate(java.util.function.BiPredicate<String,String> accept) throws IOException {
        Transfer.require(MAGIC.equals(in.readUTF()), "Unknown protocol");
        String token = in.readUTF();
        String action = in.readUTF();
        boolean ok = accept.test(token,action);
        out.writeBoolean(ok);
        out.flush();
        Transfer.require(ok, "Invalid pairing");
        return action;
    }
    public void send(Path path, String name, Transfer.Progress p) throws IOException {
        Transfer.send(path, name, in, out, p);
    }
    public Path receive(Path inbox, Transfer.Approval accept, Transfer.Progress p) throws IOException {
        return Transfer.receive(inbox, in, out, accept, p);
    }
    public void probe(boolean server,int blocks) throws IOException {
        Transfer.require(blocks==4 || blocks==256,"Invalid speed test size");
        byte[] sample=new byte[65536];
        if(server) {
            for(int i=0;i<blocks;i++) in.readFully(sample);
            out.writeBoolean(true);
            out.flush();
        } else {
            for(int i=0;i<blocks;i++) out.write(sample);
            out.flush();
            Transfer.require(in.readBoolean(),"Measurement failed");
        }
    }

    public double[] measure(boolean radio) throws IOException {
        int blocks=radio?4:256;
        out.writeInt(blocks);
        out.flush();
        long start=System.nanoTime();
        probe(false,blocks);
        long mid=System.nanoTime();
        probe(true,blocks);
        long end=System.nanoTime();
        double amount=blocks*65536.0*1000;
        return new double[]{amount/(mid-start),amount/(end-mid)};
    }
    public void close() throws IOException { socket.close(); }
}
