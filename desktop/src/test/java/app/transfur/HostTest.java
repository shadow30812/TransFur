package app.transfur;

import org.junit.*;
import org.junit.rules.TemporaryFolder;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;
import javax.net.ssl.*;
import static org.junit.Assert.*;

public class HostTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();
    Host server;
    int port;
    String token;
    @Before public void start() throws Exception {
        server = new Host(temp.newFolder().toPath(),InetAddress.getByName("127.0.0.1"),0);
        port = server.listener.getLocalPort();
        token=server.pairings.add("test");
        server.start((n,s)->true,Transfer.SILENT, s->{});
    }
    @After public void stop() throws Exception { if(server!=null) server.close(); }
    Link open() throws Exception { return new Link(Link.dial("127.0.0.1",port,server.fingerprint)); }
    @Test public void readOnlyPhoneCatalogueUsesOnlyOfferedIndexes() throws Exception {
        String[] names={"photos/猫.png","documents/note.txt"};
        server.picker=items->Arrays.equals(items,names)?new int[]{1}:new int[0];
        try(Link link=open()) {
            link.login(token,"catalog");
            assertArrayEquals(new int[]{1},Catalog.offer(link,names));
        }
        server.picker=items->new int[]{2};
        try(Link link=open()) {
            link.login(token,"catalog");
            assertThrows(IOException.class,()->Catalog.offer(link,names));
        }
        assertTrue(server.offers.isEmpty());
    }
    @Test(timeout=30000) public void slowLocalRelayDoesNotExhaustReceiptTimeout() throws Exception {
        // Simulate a bridge draining one block over four seconds. The receipt
        // deadline is shorter, so the writer must not queue the entire block.
        server.listener.setReceiveBufferSize(65536);
        server.speedLimit=1024*1024;
        byte[] data=new byte[Transfer.BLOCK+123];
        new Random(9).nextBytes(data);
        Path source=Files.write(temp.newFile().toPath(),data);
        try (Link link=open()) {
            link.login(token,"send");
            link.socket.setSoTimeout(1800);
            link.send(source,"slow",Transfer.SILENT);
        }
        assertEquals(-1,Files.mismatch(source,server.inbox.resolve("slow")));
    }
    @Test(timeout=15000) public void rebindRetainsTrustAndStopsOldListener() throws Exception {
        String pin=server.fingerprint;
        String invitation=server.pairings.invite();
        server.rebind(InetAddress.getByName("127.0.0.2"));
        assertThrows(IOException.class,()->open());
        assertFalse(server.pairings.authenticate(invitation,"pair"));
        try (Link l=new Link(Link.dial("127.0.0.2",port,pin))) {
            l.login(token,"get");
            assertThrows(IOException.class,()->server.rebind(InetAddress.getByName("127.0.0.1")));
        }
    }
    @Test(timeout=30000) public void outboundPairTransferAndRevoke() throws Exception {
        InetAddress local=InetAddress.getByName("127.0.0.1");
        int port;
        try (ServerSocket tempPort=new ServerSocket(0,1,local)) { port=tempPort.getLocalPort(); }
        int callback=port;
        String invite=server.pairings.invite();
        server.connectTo(local,callback);
        String paired;
        try (Link link=new Link(Link.awaitPC(local,local,callback,server.fingerprint,6000))) {
            link.login(invite,"pair");
            link.out.writeUTF("Phone");
            link.out.flush();
            paired=link.in.readUTF();
        }
        Path file=Files.writeString(temp.newFile().toPath(),"verified callback");
        try (Link link=new Link(Link.awaitPC(local,local,callback,server.fingerprint,6000))) {
            link.login(paired,"send");
            link.send(file,"outbound",Transfer.SILENT);
        }
        assertEquals(-1,Files.mismatch(file,server.inbox.resolve("outbound")));
        server.offers.put("return",file.toRealPath());
        try (Link link=new Link(Link.awaitPC(local,local,callback,server.fingerprint,6000))) {
            link.login(paired,"get");
            link.out.writeUTF("return");
            link.out.flush();
            Path copy=link.receive(temp.newFolder().toPath(),(n,s)->true,Transfer.SILENT);
            assertEquals(-1,Files.mismatch(file,copy));
        }
        try (SSLSocket bad=Link.awaitPC(local,local,callback,"wrong",6000)) {
            assertThrows(SSLHandshakeException.class,()->new Link(bad));
        }
        server.revoke();
        try (Link link=new Link(Link.awaitPC(local,local,callback,server.fingerprint,6000))) {
            assertThrows(IOException.class,()->link.login(paired,"list"));
        }
        server.connectTo(null,0);
        assertThrows(SocketTimeoutException.class,()->Link.awaitPC(local,local,callback,server.fingerprint,200));
        assertThrows(IOException.class,()->server.connectTo(InetAddress.getByName("192.168.1.1"),callback));
    }
    @Test(timeout=180000) public void transferMatrix() throws Exception {
        TransferMatrix.cases().keySet().forEach(name -> server.offers.put(name,server.inbox.resolve(name)));
        TransferMatrix.run(temp.newFolder().toPath(),port,server.fingerprint,token);
    }
    @Test(timeout=30000) public void bothDirectionsAndReconnect() throws Exception {
        Path source = temp.newFile().toPath();
        byte[] bytes = new byte[Transfer.BLOCK*2+17];
        new Random(2).nextBytes(bytes);
        Files.write(source,bytes);
        try (Link l = open()) {
            l.login(token,"send");
            assertThrows(InterruptedIOException.class,()->l.send(source,"one",(n,s,z)->{
                if(s>0) throw new InterruptedIOException();
            }));
        }
        try (Link l = open()) {
            l.login(token,"send");
            l.send(source,"one",(n,s,z)->assertTrue(s>=Transfer.BLOCK));
        }
        assertArrayEquals(bytes,Files.readAllBytes(server.inbox.resolve("one")));
        server.offers.put("copy",source.toRealPath());
        try (Link l = open()) {
            l.login(token,"get");
            l.out.writeUTF("copy");
            l.out.flush();
            Path dest = l.receive(temp.newFolder().toPath(),(n,s)->true,Transfer.SILENT);
            assertArrayEquals(bytes,Files.readAllBytes(dest));
        }
        assertArrayEquals(bytes,Files.readAllBytes(source));
    }
    @Test public void oneTimeInvitesAndIndividualRevocation() throws Exception {
        String invite=server.pairings.invite();
        String second;
        try(Link l=open()) {
            l.login(invite,"pair");
            l.out.writeUTF("Phone");
            l.out.flush();
            second=l.in.readUTF();
        }
        try(Link l=open()) { assertThrows(IOException.class,()->l.login(invite,"pair")); }
        var persisted=new Pairings(server.inbox.getParent());
        assertTrue(persisted.authenticate(second,"get"));
        assertFalse(persisted.authenticate(invite,"list"));
        String id=persisted.snapshot().entrySet().stream().filter(x->x.getValue().startsWith("Phone"))
                .findFirst().orElseThrow().getKey();
        server.revoke(id);
        try(Link l=open()) { assertThrows(IOException.class,()->l.login(second,"list")); }
        try(Link l=open()) { l.login(token,"list"); assertEquals(0,l.in.readInt()); }
    }
    @Test public void revokeOldKeys() throws Exception {
        String old=token;
        server.revoke();
        token=server.pairings.add("other");
        try (Link l=open()) { assertThrows(IOException.class,()->l.login(old,"list")); }
        try (Link l=open()) { l.login(token,"list"); assertEquals(0,l.in.readInt()); }
    }
    @Test public void disabledSyncIsPrivate() throws Exception {
        Files.writeString(server.sync.resolve("secret"),"secret");
        try (Link l=open()) { l.login(token,"manifest"); assertEquals(-1,l.in.read()); }
        server.syncEnabled=true;
        try (Link l=open()) { l.login(token,"manifest"); assertTrue(Sync.read(l.in).containsKey("secret")); }
    }
    @Test public void clipboardOnlyExposesSharedSnapshot() throws Exception {
        try (Link l=open()) { l.login(token,"readText"); assertEquals("",l.in.readUTF()); }
        server.clipboard="selected text";
        try (Link l=open()) { l.login(token,"readText"); assertEquals("selected text",l.in.readUTF()); }
    }
    @Test public void rejectWrongFingerprint() throws Exception {
        try (var socket = Link.dial("127.0.0.1",port,"wrong")) {
            assertThrows(SSLException.class,()->new Link(socket));
        }
    }
    @Test public void rejectWrongSecret() throws Exception {
        try (Link l = open()) { assertThrows(IOException.class,()->l.login("wrong","list")); }
    }
    @Test public void boundedNetworkMeasurement() throws Exception {
        try(Link l=open()) {
            l.login(token,"speed");
            for(double value:l.measure(false)) assertTrue(value>0 && Double.isFinite(value));
        }
    }
    @Test public void noArbitraryReads() throws Exception {
        try (Link l = open()) {
            l.login(token,"get");
            l.out.writeUTF("identity.p12");
            l.out.flush();
            assertEquals(-1,l.in.read());
        }
    }
}
