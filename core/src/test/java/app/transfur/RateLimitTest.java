package app.transfur;

import org.junit.Test;
import static org.junit.Assert.*;

public class RateLimitTest {
    @Test public void boundedBurstAndNoIdleCredit() {
        RateLimit rate=new RateLimit(1000000);
        assertEquals(0,rate.delay(0,10000));
        assertEquals(10000000,rate.delay(0,10000));
        assertEquals(0,rate.delay(1000000000,10000));
        assertEquals(5000000,rate.delay(1005000000,10000));
    }
    @Test public void unlimited() {
        RateLimit rate=new RateLimit(0);
        for(int i=0;i<100;i++) assertEquals(0,rate.delay(0,65536));
    }
}
