package app.transfur;

import java.io.*;
import java.util.*;

/** A one-use catalogue. Requests refer only to positions in the sender's snapshot. */
public final class Catalog {
    public interface Picker { int[] select(String[] names) throws IOException; }
    static final int MAX=10000, CHARS=512000;
    static void check(int count,int chars) throws IOException {
        Transfer.require(count>0 && count<=MAX && chars<=CHARS,"Select a smaller non-empty folder");
    }
    public static int[] offer(Link link,String[] names) throws IOException {
        check(names.length,0);
        link.out.writeInt(names.length);
        int chars=0;
        for(String name:names) {
            check(names.length,chars+=name.length());
            link.out.writeUTF(Transfer.safe(name));
        }
        link.out.flush();
        int n=link.in.readInt();
        Transfer.require(n>=0 && n<=names.length,"Invalid request count");
        int[] result=new int[n];
        BitSet seen=new BitSet();
        for(int i=0;i<n;i++) {
            int index=link.in.readInt();
            Transfer.require(index>=0 && index<names.length && !seen.get(index),"Invalid selection");
            seen.set(index);
            result[i]=index;
        }
        return result;
    }
    static void browse(Link link,Picker picker) throws IOException {
        int count=link.in.readInt();
        check(count,0);
        String[] names=new String[count];
        int chars=0;
        for(int i=0;i<count;i++) {
            names[i]=Transfer.safe(link.in.readUTF());
            check(count,chars+=names[i].length());
        }
        int[] indexes=picker.select(names);
        link.out.writeInt(indexes.length);
        for(int i:indexes) link.out.writeInt(i);
        link.out.flush();
    }
}
