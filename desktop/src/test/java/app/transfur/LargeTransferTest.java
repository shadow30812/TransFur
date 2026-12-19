package app.transfur;

import java.io.*;
import java.net.InetAddress;
import java.nio.file.*;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

/** Uses a sparse source and a real, separate 4 GiB destination on the test volume. */
public class LargeTransferTest {
    @Rule public TemporaryFolder temp=new TemporaryFolder();

    @Test(timeout=480000) public void transferBeyondUnsigned32BitBoundary() throws Exception {
        long boundary=1L<<32;
        Path root=temp.newFolder().toPath();
        assertTrue("Need 6 GiB free for boundary test",root.toFile().getUsableSpace()>6L<<30);
        Path source=root.resolve("original");
        try (var file=new RandomAccessFile(source.toFile(),"rw")) {
            file.writeUTF("first");
            file.seek(boundary-3);
            file.writeLong(0x1726354453627180L);
        }
        AtomicLong saved=new AtomicLong();
        try(Host host=new Host(root,InetAddress.getByName("127.0.0.1"),0)) {
            String token=host.pairings.add("Boundary test");
            host.start((n,s)->s==boundary+5,Transfer.SILENT,System.err::println);
            try(var socket=Link.dial("127.0.0.1",host.listener.getLocalPort(),host.fingerprint);
                Link l=new Link(socket)) {
                l.login(token,"send");
                l.send(source,"copy",(n,s,z)->saved.set(s));
            }
            assertEquals(boundary+5,saved.get());
            assertEquals(-1,Files.mismatch(source,host.inbox.resolve("copy")));
        }
    }
}
