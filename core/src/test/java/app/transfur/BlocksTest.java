package app.transfur;

import org.junit.Test;
import java.io.*;
import java.util.*;
import static org.junit.Assert.*;

public class BlocksTest {
    byte[] encode(byte[] data) throws IOException {
        var buf=new ByteArrayOutputStream();
        Blocks.write(new DataOutputStream(buf),data,data.length);
        return buf.toByteArray();
    }
    byte[] decode(byte[] wire,int size) throws IOException {
        byte[] data=new byte[size];
        Blocks.read(new DataInputStream(new ByteArrayInputStream(wire)),data,size);
        return data;
    }
    @Test public void compressAndBoundOutput() throws Exception {
        byte[] input=new byte[Transfer.BLOCK];
        byte[] wire=encode(input);
        assertTrue(wire.length<input.length/10);
        assertArrayEquals(input,decode(wire,input.length));
        assertThrows(IOException.class,()->decode(wire,input.length-1));
        wire[wire.length-1]++;
        assertThrows(IOException.class,()->decode(wire,input.length));
    }
    @Test public void randomDataRemainsRaw() throws Exception {
        byte[] input=new byte[Transfer.BLOCK];
        new Random(20).nextBytes(input);
        byte[] wire=encode(input);
        assertEquals(input.length+4,wire.length);
        assertArrayEquals(input,decode(wire,input.length));
    }
    @Test public void rejectBadLengthsBeforeAllocating() {
        for(byte b:new byte[]{-1,127})
            assertThrows(IOException.class,()->decode(new byte[]{b,0,0,1},32));
    }
}
