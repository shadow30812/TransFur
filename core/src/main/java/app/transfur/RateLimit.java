package app.transfur;

import java.io.InterruptedIOException;
import java.util.concurrent.TimeUnit;

/** Per-stream pace with at most one buffer of burst. Zero means unlimited. */
final class RateLimit {
    final long bytesPerSecond;
    private long next;

    RateLimit(long bytesPerSecond) {
        if (bytesPerSecond<0) throw new IllegalArgumentException("Negative rate");
        this.bytesPerSecond=bytesPerSecond;
    }
    long delay(long now,int bytes) {
        if (bytesPerSecond==0 || bytes<=0) return 0;
        long wait = Math.max(0,next-now);
        next = now+wait+bytes*1_000_000_000L/bytesPerSecond;
        return wait;
    }
    void pace(int bytes) throws InterruptedIOException {
        long ns=delay(System.nanoTime(),bytes);
        if (ns==0) return;
        try { TimeUnit.NANOSECONDS.sleep(ns); }
        catch(InterruptedException ex) { Thread.currentThread().interrupt(); throw new InterruptedIOException(); }
    }
}
