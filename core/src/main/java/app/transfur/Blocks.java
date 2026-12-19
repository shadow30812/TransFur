package app.transfur;

import java.io.*;
import java.util.zip.*;

/** Length zero denotes a raw range. Compressed payloads must be smaller than their output. */
final class Blocks {
    static void write(DataOutputStream out,byte[] data,int size) throws IOException {
        if (size>=16384 && worthTrying(data,size)) {
            int budget=(int)Math.min(size-size/10,Runtime.getRuntime().maxMemory()/32);
            byte[] packed=new byte[budget];
            int n=compress(data,size,packed);
            if(n>0) {
                out.writeInt(n);
                out.write(packed,0,n);
                return;
            }
        }
        out.writeInt(0);
        out.write(data,0,size);
    }
    static boolean worthTrying(byte[] data,int size) {
        int sample=Math.min(32768,size);
        return compress(data,sample,new byte[sample*9/10])>0;
    }
    static int compress(byte[] data,int size,byte[] result) {
        Deflater deflater=new Deflater(Deflater.BEST_SPEED);
        try {
            deflater.setInput(data,0,size);
            deflater.finish();
            int n=deflater.deflate(result);
            return deflater.finished()?n:0;
        } finally { deflater.end(); }
    }
    static void read(DataInputStream in,byte[] data,int size) throws IOException {
        int encoded=in.readInt();
        if(encoded==0) { in.readFully(data,0,size); return; }
        Transfer.require(encoded>0 && encoded<size && size<=Transfer.BLOCK,"Invalid block length");
        byte[] bytes=new byte[Math.min(65536,encoded)];
        Inflater inflater=new Inflater();
        try {
            int offset=0;
            while(!inflater.finished()) {
                if (inflater.needsInput()) {
                    Transfer.require(encoded>0,"Truncated block");
                    int next=Math.min(encoded,bytes.length);
                    in.readFully(bytes,0,next);
                    inflater.setInput(bytes,0,next);
                    encoded-=next;
                }
                // A zlib trailer can cross a read boundary after all output was produced.
                int n=offset<size ? inflater.inflate(data,offset,size-offset) : inflater.inflate(new byte[1]);
                offset+=n;
                Transfer.require(offset<=size && (n>0 || inflater.needsInput() || inflater.finished()),
                        "Invalid compressed block");
            }
            Transfer.require(offset==size && encoded==0 && inflater.getRemaining()==0,
                "Unverified compression boundary");
        } catch(DataFormatException e) { throw new IOException("Corrupt compressed block",e); }
        finally { inflater.end(); }
    }
}
