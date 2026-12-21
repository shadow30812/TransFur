package app.transfur;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public class ReliabilityTest {
    @Rule public TemporaryFolder tmp=new TemporaryFolder();

    @Test(timeout=120000) public void manySmallFilesAndRepeatedManifestScans() throws Exception {
        Path dir=tmp.newFolder().toPath();
        TransferTest sender=new TransferTest();
        for(int i=0;i<2000;i++) {
            byte[] payload=("entry-"+i).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            byte[] packet=sender.packet("small/"+i,payload,0,payload.length);
            Transfer.receive(dir,new DataInputStream(new ByteArrayInputStream(packet)),
                new DataOutputStream(OutputStream.nullOutputStream()),(n,s)->true,Transfer.SILENT);
        }
        var first=Sync.scan(dir);
        assertEquals(2000,first.size());
        for(int i=0;i<3;i++) assertEquals(first,Sync.scan(dir));
    }

    @Test public void seededInterruptionsNeverReplaceOriginals() throws Exception {
        Random random=new Random(9177);
        Path root=tmp.newFolder().toPath();
        TransferTest sender=new TransferTest();
        for(int i=0;i<80;i++) {
            byte[] bytes=new byte[1+random.nextInt(8192)];
            random.nextBytes(bytes);
            String name="item-"+i;
            Path dest=Files.writeString(root.resolve(name),"keep");
            byte[] wire=sender.packet(name,bytes,0,bytes.length);
            int end=random.nextInt(wire.length);
            assertThrows(IOException.class,()->Transfer.receive(root,
                new DataInputStream(new ByteArrayInputStream(wire,0,end)),
                new DataOutputStream(OutputStream.nullOutputStream()),(n,s)->true,
                Transfer.SILENT,n->Transfer.Conflict.BACKUP));
            assertEquals("keep",Files.readString(dest));
            Path copy=Transfer.receive(root,new DataInputStream(new ByteArrayInputStream(wire)),
                new DataOutputStream(OutputStream.nullOutputStream()),(n,s)->true,
                Transfer.SILENT,n->Transfer.Conflict.KEEP_BOTH);
            assertArrayEquals(bytes,Files.readAllBytes(copy));
            assertEquals("keep",Files.readString(dest));
        }
    }
}
