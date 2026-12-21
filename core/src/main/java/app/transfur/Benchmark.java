package app.transfur;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;

/** Local baseline. Uses fresh disposable data and a transient key on every run. */
public final class Benchmark {
    public static String measure(Path directory) throws Exception {
        byte[] data=new byte[65536];
        new Random(30812).nextBytes(data);
        int rounds=128;
        double scale=(double)data.length*rounds*1000;
        Path scratch=Files.createTempFile(directory,".transfur-bench-",".tmp");
        try {
            var digest=Transfer.sha();
            for(int i=0;i<rounds;i++) digest.update(data);
            long start=System.nanoTime();
            try(var out=new FileOutputStream(scratch.toFile())) {
                for(int i=0;i<rounds;i++) out.write(data);
                out.getFD().sync();
            }
            long written=System.nanoTime();
            Transfer.require(Transfer.matches(scratch,(long)data.length*rounds,digest.digest(),new byte[data.length]),"Benchmark verification failed");
            long read=System.nanoTime();
            var gen=KeyGenerator.getInstance("AES");
            gen.init(128);
            var key=gen.generateKey();
            var cipher=Cipher.getInstance("AES/GCM/NoPadding");
            byte[] nonce=new byte[12];
            long begin=System.nanoTime();
            for(int i=0;i<rounds;i++) {
                nonce[11]=(byte)i;
                cipher.init(Cipher.ENCRYPT_MODE,key,new GCMParameterSpec(128,nonce));
                cipher.doFinal(data);
            }
            return String.format(Locale.ROOT,"Local benchmarks · 8 MiB%nDurable write   %.1f MB/s%nRead + SHA-256   %.1f MB/s%nAES-GCM   %.1f MB/s",
                    scale/(written-start),scale/(read-written),scale/(System.nanoTime()-begin));
        } finally { Files.deleteIfExists(scratch); }
    }
}
