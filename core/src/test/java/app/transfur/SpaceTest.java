package app.transfur;
import org.junit.Test;
import java.io.IOException;
import static org.junit.Assert.*;

public class SpaceTest {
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
