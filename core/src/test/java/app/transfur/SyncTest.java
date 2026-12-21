package app.transfur;

import org.junit.*;
import org.junit.rules.TemporaryFolder;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import static org.junit.Assert.*;

public class SyncTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();
    @Test public void independentFoldersAndDirectionalRules() throws Exception {
        for(var direction:Sync.Direction.values()) {
            Sync sync=new Sync(Map.of("Photos/a","a","Photos/tmp.TMP","tmp","Photos2/b","b"),
                Map.of("Photos/c","c","Docs/x","x"));
            sync.filter("Photos",direction,".tmp, .cache");
            assertEquals(direction==Sync.Direction.TO_PHONE?List.of():List.of("Photos/a"),sync.push);
            assertEquals(direction==Sync.Direction.TO_PC?List.of():List.of("Photos/c"),sync.pull);
            assertThrows(IOException.class,()->sync.filter("../escape",direction,""));
        }
    }
    @Test public void copyOnlyReconciliation() throws Exception {
        Path pc=temp.newFolder().toPath(), phone=temp.newFolder().toPath();
        Files.writeString(pc.resolve("keep"),"one");
        Files.writeString(phone.resolve("keep"),"two");
        Files.writeString(pc.resolve("photo"),"image");
        Files.createDirectories(phone.resolve("notes"));
        Files.writeString(phone.resolve("notes/text"),"text");
        for(Path root:List.of(pc,phone)) Files.writeString(root.resolve("same"),"same");
        Files.writeString(phone.resolve(".transfur-temp"),"unfinished");
        Files.createSymbolicLink(pc.resolve("escape"),phone.resolve("notes/text"));
        ByteArrayOutputStream buffer=new ByteArrayOutputStream();
        Sync.write(Sync.scan(pc),new DataOutputStream(buffer));
        Sync diff=new Sync(Sync.scan(phone),Sync.read(new DataInputStream(new ByteArrayInputStream(buffer.toByteArray()))));
        assertEquals(List.of("photo"),diff.pull);
        assertEquals(List.of("notes/text"),diff.push);
        assertEquals(List.of("keep"),diff.conflicts);
        assertEquals("one",Files.readString(pc.resolve("keep")));
        assertEquals("two",Files.readString(phone.resolve("keep")));
    }
    @Test public void missingPeerFileNeverMeansDelete() {
        Sync plan=new Sync(Map.of("only-copy","hash"),Map.of());
        assertEquals(List.of("only-copy"),plan.push);
        assertTrue(plan.pull.isEmpty());
    }
    @Test public void rejectMaliciousManifest() throws Exception {
        ByteArrayOutputStream buffer=new ByteArrayOutputStream();
        Sync.write(Map.of("../escape","0".repeat(64)),new DataOutputStream(buffer));
        assertThrows(IOException.class,()->Sync.read(new DataInputStream(new ByteArrayInputStream(buffer.toByteArray()))));
    }
}
