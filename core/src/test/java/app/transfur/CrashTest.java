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
                    if(saved==Transfer.BLOCK) {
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
    static String location(Class<?> c) throws Exception {
        return Path.of(c.getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
    }
}
