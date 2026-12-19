package app.transfur;

import org.junit.*;
import org.junit.rules.TemporaryFolder;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import static org.junit.Assert.*;
import static app.transfur.Transfer.*;

public class TransferTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();
    Path root;
    @Before public void setup() throws Exception { root = temp.newFolder().toPath(); }

    byte[] packet(String name, byte[] data, int from, int end) throws Exception {
        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(raw);
        out.writeUTF(name);
        out.writeLong(data.length);
        for (int i = 0; i < data.length; i += BLOCK)
            out.write(sha().digest(Arrays.copyOfRange(data,i,Math.min(i+BLOCK,data.length))));
        out.write(sha().digest(data));
        for(int pos=from;pos<end;pos+=BLOCK) {
            out.writeInt(0);
            out.write(data,pos,Math.min(BLOCK,end-pos));
        }
        return raw.toByteArray();
    }
    byte[] deliver(byte[] bytes, Progress progress) throws Exception {
        ByteArrayOutputStream reply = new ByteArrayOutputStream();
        receive(root,new DataInputStream(new ByteArrayInputStream(bytes)),new DataOutputStream(reply),
                (n,s)->true,progress);
        return reply.toByteArray();
    }
    byte[] data() {
        byte[] data = new byte[BLOCK+12345];
        new Random(31).nextBytes(data);
        return data;
    }
    @Test public void connectionLostMidBlock() throws Exception {
        byte[] d = data();
        assertThrows(EOFException.class,()->deliver(packet("a/b",d,0,BLOCK+50),SILENT));
        assertFalse(Files.exists(root.resolve("a/b")));
        assertEquals(2,deliver(packet("a/b",d,BLOCK,d.length),SILENT)[1]);
        assertArrayEquals(d,Files.readAllBytes(root.resolve("a/b")));
    }
    @Test public void pauseAfterDurableWrite() throws Exception {
        byte[] d = data();
        assertThrows(InterruptedIOException.class,()->deliver(packet("a",d,0,d.length),
                (n,s,l)->{ if (s>0) throw new InterruptedIOException(); }));
        assertEquals(2,deliver(packet("a",d,BLOCK,d.length),SILENT)[1]);
    }
    @Test public void retryAfterLostReceipt() throws Exception {
        byte[] d = data();
        deliver(packet("a",d,0,d.length),SILENT);
        assertEquals(0,deliver(packet("a",d,0,0),SILENT)[1]);
        assertEquals(1,root.toFile().list().length);
    }
    @Test public void repairOnlyCorruptRange() throws Exception {
        byte[] d = data();
        assertThrows(IOException.class,()->deliver(packet("a",d,0,d.length),
                (n,s,l)->{ if (s==l) throw new IOException(); }));
        try (RandomAccessFile f = new RandomAccessFile(root.toFile().listFiles()[0],"rw")) {
            f.write(d[0]^1);
        }
        assertEquals(1,deliver(packet("a",d,0,BLOCK),SILENT)[1]);
        assertArrayEquals(d,Files.readAllBytes(root.resolve("a")));
    }
    @Test public void rejectDamagedWireData() throws Exception {
        byte[] wire = packet("a",new byte[16],0,16);
        wire[wire.length-1]++;
        assertThrows(IOException.class,()->deliver(wire,SILENT));
        assertFalse(Files.exists(root.resolve("a")));
    }
    @Test public void rejectWrongFinalDigest() throws Exception {
        byte[] wire = packet("a",new byte[16],0,16);
        wire[wire.length-21]++;
        assertThrows(IOException.class,()->deliver(wire,SILENT));
        assertFalse(Files.exists(root.resolve("a")));
    }
    @Test public void zeroAndUnicode() throws Exception {
        deliver(packet("🐾/空",new byte[0],0,0),SILENT);
        assertEquals(0,Files.size(root.resolve("🐾/空")));
    }
    @Test public void neverClobber() throws Exception {
        Path p = root.resolve("a");
        Files.writeString(p,"original");
        assertThrows(IOException.class,()->deliver(packet("a",new byte[3],0,3),SILENT));
        assertEquals("original",Files.readString(p));
    }
    Path resolve(Conflict choice,byte[] content) throws Exception {
        return receive(root,new DataInputStream(new ByteArrayInputStream(packet("a.txt",content,0,content.length))),
                new DataOutputStream(OutputStream.nullOutputStream()),(n,s)->true,SILENT,n->choice);
    }
    @Test public void preserveBothAndIdempotentRetry() throws Exception {
        Path original=Files.writeString(root.resolve("a.txt"),"old");
        Path copy=resolve(Conflict.KEEP_BOTH,new byte[]{1});
        assertEquals(copy,resolve(Conflict.KEEP_BOTH,new byte[]{1}));
        assertEquals("old",Files.readString(original));
        assertArrayEquals(new byte[]{1},Files.readAllBytes(copy));
        assertEquals(2,root.toFile().list().length);
    }
    @Test public void skipKeepsOriginal() throws Exception {
        Path original=Files.writeString(root.resolve("a.txt"),"old");
        assertNull(resolve(Conflict.SKIP,new byte[]{1}));
        assertEquals("old",Files.readString(original));
    }
    @Test public void replacementMakesRecoverableBackup() throws Exception {
        Path original=Files.writeString(root.resolve("a.txt"),"old");
        assertEquals(original,resolve(Conflict.BACKUP,new byte[]{1}));
        assertArrayEquals(new byte[]{1},Files.readAllBytes(original));
        try(var files=Files.list(root)) {
            assertEquals("old",Files.readString(files.filter(f->!f.equals(original)).findFirst().orElseThrow()));
        }
    }
    @Test public void concurrentCreation() throws Exception {
        Path p = root.resolve("a");
        assertThrows(FileAlreadyExistsException.class,()->deliver(packet("a",new byte[3],0,3),
                (name,s,l)->{ if (s==l) Files.writeString(p,"winner"); }));
        assertEquals("winner",Files.readString(p));
    }
    @Test public void emptyDirectoryAndFileConflicts() throws Exception {
        directory(root,"one/two");
        directory(root,"one/two");
        assertTrue(Files.isDirectory(root.resolve("one/two")));
        Path existing=Files.writeString(root.resolve("existing"),"important");
        assertThrows(IOException.class,()->directory(root,"existing"));
        assertThrows(IOException.class,()->directory(root,"existing/child"));
        assertEquals("important",Files.readString(existing));
    }
    @Test public void rejectTraversal() {
        for (String path : new String[]{"..","/abs","dir/../a","a//b","a/./b","a\\b","a\n",".transfur-x",""})
            assertThrows(IOException.class,()->safe(path));
    }
    @Test public void rejectSymlinks() throws Exception {
        Path outside = temp.newFolder().toPath();
        Files.createSymbolicLink(root.resolve("link"),outside);
        assertThrows(IOException.class,()->deliver(packet("link/x",new byte[0],0,0),SILENT));
        assertFalse(Files.exists(outside.resolve("x")));
    }
    @Test public void declinedCreatesNothing() throws Exception {
        assertThrows(IOException.class,()->receive(root,new DataInputStream(new ByteArrayInputStream(
                packet("abc",new byte[0],0,0))),new DataOutputStream(OutputStream.nullOutputStream()),
                (n,s)->false,SILENT));
        assertEquals(0,root.toFile().list().length);
    }
    @Test public void sizes() throws Exception {
        assertEquals(1025,count((1L<<32)+1));
        assertThrows(IOException.class,()->count(-1));
        assertThrows(IOException.class,()->count(Long.MAX_VALUE));
    }
}
