package app.transfur;

import java.io.*;
import java.util.zip.*;

/** Length zero denotes a raw range. Compressed payloads must be smaller than their output. */
final class Blocks {
    static void write(DataOutputStream out,byte[] data,int size) throws IOException {
        if (size>=16384 && worthTrying(data,size)) {
            byte[] packed=new byte[size-size/10];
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
        byte[] bytes=new byte[encoded];
        in.readFully(bytes);
        Inflater inflater=new Inflater();
        try {
            inflater.setInput(bytes);
            int offset=0;
            while(offset<size && !inflater.finished()) {
                int n=inflater.inflate(data,offset,size-offset);
                Transfer.require(n>0,"Truncated block");
                offset+=n;
            }
            Transfer.require(offset==size && inflater.finished() && inflater.getRemaining()==0,
                "Unverified compression boundary");
        } catch(DataFormatException e) { throw new IOException("Corrupt compressed block",e); }
        finally { inflater.end(); }
    }
}
