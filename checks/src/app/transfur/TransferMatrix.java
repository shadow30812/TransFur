package app.transfur;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import static org.junit.Assert.*;

/** Run identical cases against a loopback Linux host and the adb-reversed Linux fixture. */
public final class TransferMatrix {
    static Map<String,Integer> cases() {
        Map<String,Integer> cases=new LinkedHashMap<>();
        for (int size : new int[]{0,1,16383,16384,16385,Transfer.BLOCK-1,Transfer.BLOCK,Transfer.BLOCK+1})
            for (String folder : new String[]{"","資料/🦊/"})
                for (String kind : new String[]{"random","zeros"})
                    cases.put(folder+kind+"-"+size,size);
        return cases;
    }

    static void run(Path root,int port,String pin,String key) throws Exception {
        assertNotNull(pin);
        assertNotNull(key);
        truncationAndConflicts(root);
        Path source=root.resolve("source");
        byte[] chunk=new byte[65536];
        for (var entry : cases().entrySet()) {
            String name=entry.getKey();
            int size=entry.getValue();
            Random random=new Random(30812);
            Arrays.fill(chunk,(byte)0);
            var expected=Transfer.sha();
            try (OutputStream out=Files.newOutputStream(source)) {
                for (int left=size;left>0;left-=chunk.length) {
                    if (name.contains("random")) random.nextBytes(chunk);
                    int n=Math.min(left,chunk.length);
                    out.write(chunk,0,n);
                    expected.update(chunk,0,n);
                }
            }
            try (Link link=new Link(Link.dial("127.0.0.1",port,pin))) {
                link.login(key,"send");
                link.send(source,name,Transfer.SILENT);
            }
            boolean interrupt=size>Transfer.BLOCK;
            for (int attempt=interrupt?0:1;attempt<=1;attempt++) {
                boolean pause=attempt==0;
                long[] first={-1};
                try (Link link=new Link(Link.dial("127.0.0.1",port,pin))) {
                    link.login(key,"get");
                    link.out.writeUTF(name);
                    link.out.flush();
                    try {
                        Path file=link.receive(root,(p,s)->name.equals(p) && size==s,(p,s,total)->{
                            if (first[0]<0) first[0]=s;
                            if (pause && s==Transfer.BLOCK) throw new InterruptedIOException("test pause");
                        });
                        assertFalse(name,pause);
                        assertEquals(root.resolve(name),file);
                        assertEquals(name,interrupt?Transfer.BLOCK:0,first[0]);
                    } catch (InterruptedIOException e) {
                        if (!pause || !"test pause".equals(e.getMessage())) throw e;
                        assertFalse(Files.exists(root.resolve(name)));
                    }
                }
            }
            byte[] digest=expected.digest();
            for (Path file : new Path[]{source,root.resolve(name)}) {
                assertEquals(name,size,Files.size(file));
                var actual=Transfer.sha();
                try (InputStream in=Files.newInputStream(file)) {
                    for (int n;(n=in.read(chunk))!=-1;) actual.update(chunk,0,n);
                }
                assertArrayEquals(name,digest,actual.digest());
                Files.delete(file);
            }
        }
    }

    private static Path receive(Path root,byte[] wire,Transfer.Conflict choice) throws IOException {
        return Transfer.receive(root,new DataInputStream(new ByteArrayInputStream(wire)),
                new DataOutputStream(new ByteArrayOutputStream()),(p,s)->true,Transfer.SILENT,n->choice);
    }

    private static void truncationAndConflicts(Path root) throws Exception {
        byte[] data={1,2,3,4,5}, old={5,4,3,2,1};
        var bytes=new ByteArrayOutputStream();
        var out=new DataOutputStream(bytes);
        out.writeUTF("item");
        out.writeLong(data.length);
        out.write(Transfer.sha().digest(data));
        out.write(Transfer.sha().digest(data));
        out.writeInt(0);
        out.write(data);
        byte[] wire=bytes.toByteArray();
        Path item=root.resolve("item");
        for (int cut=0;cut<wire.length;cut++) {
            try {
                receive(root,Arrays.copyOf(wire,cut),Transfer.Conflict.STOP);
                fail("Accepted incomplete packet at "+cut);
            } catch (IOException expected) { assertFalse(Files.exists(item)); }
            assertArrayEquals(data,Files.readAllBytes(receive(root,wire,Transfer.Conflict.STOP)));
            Files.delete(item);
        }
        // Flip each bit in both digests and the payload, one at a time.
        int digestStart=wire.length-data.length-4-64;
        for (int i=digestStart;i<wire.length;i++) {
            if (i>=digestStart+64 && i<digestStart+68) continue;
            for (int bit=0;bit<8;bit++) {
                byte[] damaged=wire.clone();
                damaged[i]^=(byte)(1<<bit);
                try {
                    receive(root,damaged,Transfer.Conflict.STOP);
                    fail("Accepted mutation at "+i+" bit "+bit);
                } catch (IOException expected) {
                    assertFalse(Files.exists(item));
                }
            }
        }
        assertArrayEquals(data,Files.readAllBytes(receive(root,wire,Transfer.Conflict.STOP)));
        for (var choice : Transfer.Conflict.values()) {
            Path dir=Files.createDirectory(root.resolve(choice.name()));
            Path target=Files.write(dir.resolve("item"),old);
            try {
                Path result=receive(dir,wire,choice);
                assertNotEquals(Transfer.Conflict.STOP,choice);
                if (choice==Transfer.Conflict.SKIP) assertNull(result);
                else {
                    assertArrayEquals(data,Files.readAllBytes(result));
                    assertEquals(result,receive(dir,wire,choice));
                }
            } catch (IOException e) {
                if (choice!=Transfer.Conflict.STOP || !e.getMessage().startsWith("Name conflict")) throw e;
            }
            if (choice==Transfer.Conflict.BACKUP) {
                try (var backups=Files.newDirectoryStream(dir,"Previous-*")) {
                    assertArrayEquals(old,Files.readAllBytes(backups.iterator().next()));
                }
            } else assertArrayEquals(old,Files.readAllBytes(target));
        }
    }
}
