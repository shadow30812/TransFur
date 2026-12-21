package app.transfur;
import org.junit.Test;
import java.io.IOException;
import static org.junit.Assert.*;

public class SpaceTest {
    @Test public void benchmarkCleansScratchOnly() throws Exception {
        var root=java.nio.file.Files.createTempDirectory("bench");
        var original=java.nio.file.Files.writeString(root.resolve("original"),"unchanged");
        String result=Benchmark.measure(root);
        assertTrue(result.contains("AES-GCM"));
        assertEquals("unchanged",java.nio.file.Files.readString(original));
        try(var paths=java.nio.file.Files.list(root)) { assertEquals(1,paths.count()); }
    }
    @Test public void concurrentWritersCannotDoubleSpendSpace() throws Exception {
        Transfer.reserve(100,80);
        try {
            assertThrows(IOException.class,()->Transfer.reserve(100,21));
            assertThrows(IOException.class,()->Transfer.reserve(0,1));
            Transfer.reserve(0,0);
        } finally { Transfer.release(80); }
        Transfer.reserve(100,100);
        Transfer.release(100);
    }
}
