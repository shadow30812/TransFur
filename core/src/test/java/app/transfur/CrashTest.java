package app.transfur;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.*;
import java.nio.file.*;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;
import static org.junit.Assert.*;

public class CrashTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();

    // Spawned in a separate JVM. The parent kills it between the data flush and acknowledgement.
    public static void main(String[] args) throws Exception {
        Path root=Path.of(args[0]);
        try(DataInputStream input=new DataInputStream(Files.newInputStream(root.resolve("initial")))) {
            Transfer.receive(root,input,new DataOutputStream(OutputStream.nullOutputStream()),(n,s)->true,
                (name,saved,size)->{
                    if(args.length==1 && saved==Transfer.BLOCK) {
                        Files.createFile(root.resolve("flushed"));
                        try { Thread.sleep(30000); } catch(InterruptedException e) { throw new InterruptedIOException(); }
                    }
                });
        }
    }
    @Test(timeout=25000) public void killBetweenFlushAndAck() throws Exception {
        Path root=temp.newFolder().toPath();
        byte[] source=new byte[Transfer.BLOCK+77];
        Arrays.fill(source,(byte)7);
        byte[] header=new TransferTest().packet("photo",source,0,0);
        try(OutputStream out=Files.newOutputStream(root.resolve("initial"))) {
            out.write(header);
            out.write(new byte[4]);
            out.write(source,0,Transfer.BLOCK);
            out.write(new byte[4]);
            out.write(source,Transfer.BLOCK,77);
        }
        String cp=String.join(File.pathSeparator, System.getProperty("java.class.path"),
            location(CrashTest.class),location(Transfer.class),location(Test.class));
        Process child=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin","java").toString(),
            "-cp",cp,CrashTest.class.getName(),root.toString()).inheritIO().start();
        try {
            for(int i=0;i<200 && child.isAlive() && !Files.exists(root.resolve("flushed"));i++) Thread.sleep(50);
            assertTrue(Files.exists(root.resolve("flushed")));
        } finally {
            child.destroyForcibly();
            assertTrue(child.waitFor(5,TimeUnit.SECONDS));
        }
        assertFalse(Files.exists(root.resolve("photo")));
        ByteArrayOutputStream response=new ByteArrayOutputStream();
        Transfer.receive(root,new DataInputStream(new SequenceInputStream(new ByteArrayInputStream(header),
                new SequenceInputStream(new ByteArrayInputStream(new byte[4]),new ByteArrayInputStream(source,Transfer.BLOCK,77)))),new DataOutputStream(response),
                (n,s)->true,Transfer.SILENT);
        assertEquals(2,response.toByteArray()[1]);
        assertArrayEquals(source,Files.readAllBytes(root.resolve("photo")));
    }
    @Test(timeout=25000) public void partialWriteDueToFileSizeLimit() throws Exception {
        Path root=temp.newFolder().toPath();
        byte[] bytes=new byte[2*Transfer.BLOCK+7];
        Arrays.fill(bytes,(byte)9);
        TransferTest helper=new TransferTest();
        Files.write(root.resolve("initial"),helper.packet("limited",bytes,0,bytes.length));
        String cp=String.join(File.pathSeparator,System.getProperty("java.class.path"),
                location(CrashTest.class),location(Transfer.class),location(Test.class));
        // Only the child's individual files are capped. No changes to disk quotas or mounts.
        Process child=new ProcessBuilder("/bin/bash","-c","trap '' XFSZ; ulimit -f 5120; exec \"$@\"",
                "limited-writer",Path.of(System.getProperty("java.home"),"bin","java").toString(),
                "-cp",cp,CrashTest.class.getName(),root.toString(),"limited")
                .redirectError(root.resolve("error").toFile()).start();
        try { assertTrue(child.waitFor(15,TimeUnit.SECONDS)); }
        finally { if(child.isAlive()) child.destroyForcibly(); }
        assertNotEquals(0,child.exitValue());
        assertFalse(Files.exists(root.resolve("limited")));
        ByteArrayOutputStream response=new ByteArrayOutputStream();
        Transfer.receive(root,new DataInputStream(new ByteArrayInputStream(
                helper.packet("limited",bytes,Transfer.BLOCK,bytes.length))),
                new DataOutputStream(response),(n,s)->true,Transfer.SILENT);
        assertEquals(6,response.toByteArray()[1]);
        assertArrayEquals(bytes,Files.readAllBytes(root.resolve("limited")));
    }
    @Test public void oversizedManifestRejectedOnSmallHeap() throws Exception {
        Path root=temp.newFolder().toPath();
        try (var out=new DataOutputStream(Files.newOutputStream(root.resolve("initial")))) {
            out.writeUTF("oversized");
            out.writeLong((long)Transfer.MAX_BLOCKS*Transfer.BLOCK);
        }
        String cp=String.join(File.pathSeparator,System.getProperty("java.class.path"),
                location(CrashTest.class),location(Transfer.class),location(Test.class));
        Process child=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin","java").toString(),
                "-Xmx16m","-cp",cp,CrashTest.class.getName(),root.toString(),"small")
                .redirectError(root.resolve("error").toFile()).start();
        try { assertTrue(child.waitFor(15,TimeUnit.SECONDS)); }
        finally { if(child.isAlive()) child.destroyForcibly(); }
        String error=Files.readString(root.resolve("error"));
        assertNotEquals(0,child.exitValue());
        assertTrue(error,error.contains("IOException: File manifest too large"));
        assertFalse(Files.exists(root.resolve("oversized")));
    }
    static String location(Class<?> c) throws Exception {
        return Path.of(c.getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
    }
}
