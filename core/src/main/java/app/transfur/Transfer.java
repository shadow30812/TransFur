package app.transfur;

import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** One file per exchange. A receiver decides which verified ranges to request. */
public final class Transfer {
    static final int BLOCK = 4 * 1024 * 1024;
    static final int MAX_BLOCKS = 1 << 20;
    public interface Progress {
        void update(String name, long saved, long size) throws IOException;
    }
    public static final Progress SILENT = (name, saved, size) -> {};
    public static MessageDigest sha() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException e) { throw new AssertionError(e); }
    }
    public static String hex(byte[] b) {
        StringBuilder s = new StringBuilder();
        for (byte v : b) s.append(Integer.toHexString(256 + (v & 255)).substring(1));
        return s.toString();
    }
    static void require(boolean ok, String reason) throws IOException {
        if (!ok) throw new IOException(reason);
    }
    public static String safe(String path) throws IOException {
        require(!path.isEmpty() && path.length() <= 2048, "Invalid path");
        String[] names = path.split("/", -1);
        require(names.length <= 64, "Too many directories");
        for (String n : names) {
            require(!n.isEmpty() && !n.equals(".") && !n.equals("..") && !n.contains("\\")
                    && !n.startsWith(".transfur-") && n.length() <= 255
                    && !n.matches("(?s).*[\\p{Cntrl}\\u202a-\\u202e\\u2066-\\u2069].*"), "Unsafe file name");
        }
        return path;
    }
    static int count(long size) throws IOException {
        require(size >= 0 && size <= (long) MAX_BLOCKS * BLOCK, "Size outside protocol limits");
        int blocks=(int)((size + BLOCK - 1) / BLOCK);
        // Budget up to 64 bytes per digest including array overhead, before accepting a file.
        require(64L * blocks <= Runtime.getRuntime().maxMemory()/16, "File manifest too large for available memory");
        return blocks;
    }
    static int length(int i, long size) {
        return (int)Math.min(BLOCK, size - (long)i * BLOCK);
    }
    static byte[] hash(byte[] data, int n) {
        MessageDigest h = sha();
        h.update(data, 0, n);
        return h.digest();
    }
    public static void send(Path source, String name, DataInputStream in, DataOutputStream out,
                            Progress progress) throws IOException {
        require(Files.isRegularFile(source, NOFOLLOW_LINKS), "Select a regular file");
        try (RandomAccessFile f = new RandomAccessFile(source.toFile(), "r")) {
            long size = f.length();
            int blocks = count(size);
            var initial=Files.readAttributes(source,java.nio.file.attribute.BasicFileAttributes.class,NOFOLLOW_LINKS);
            out.writeUTF(safe(name));
            out.writeLong(size);
            out.flush();
            require(in.readBoolean(), "Receiver declined");
            byte[] buffer = new byte[(int)Math.min(BLOCK,Math.max(1,size))];
            MessageDigest whole = sha();
            byte[][] hashes = new byte[blocks][];
            for (int i = 0; i < blocks; i++) {
                int n = length(i, size);
                f.readFully(buffer, 0, n);
                if(blocks>1) whole.update(buffer, 0, n);
                hashes[i] = hash(buffer, n);
                out.write(hashes[i]);
            }
            var current=Files.readAttributes(source,java.nio.file.attribute.BasicFileAttributes.class,NOFOLLOW_LINKS);
            require(initial.size()==size && current.size()==size && initial.lastModifiedTime().equals(current.lastModifiedTime())
                    && Objects.equals(initial.fileKey(),current.fileKey()),"Source changed during preparation");
            out.write(blocks==1 ? hashes[0] : whole.digest());
            out.flush();
            byte[] bits = new byte[(blocks + 7) / 8];
            in.readFully(bits);
            BitSet missing = BitSet.valueOf(bits);
            require(missing.length() <= blocks, "Invalid request");
            long saved = size;
            for (int i = missing.nextSetBit(0); i >= 0; i = missing.nextSetBit(i+1))
                saved -= length(i, size);
            progress.update(name, saved, size);
            // Pipeline up to four ranges. Progress advances only on durable acknowledgements.
            ArrayDeque<Integer> pending = new ArrayDeque<>();
            for (int i = missing.nextSetBit(0); i >= 0; i = missing.nextSetBit(i+1)) {
                int n = length(i, size);
                // A single block already holds the exact snapshot that produced the manifest.
                if(blocks>1) {
                    f.seek((long)i * BLOCK);
                    f.readFully(buffer, 0, n);
                    require(Arrays.equals(hash(buffer, n), hashes[i]), "Source changed");
                } else {
                    var now=Files.readAttributes(source,java.nio.file.attribute.BasicFileAttributes.class,NOFOLLOW_LINKS);
                    require(now.size()==size && now.lastModifiedTime().equals(initial.lastModifiedTime())
                            && Objects.equals(now.fileKey(),initial.fileKey()),"Source changed");
                }
                Blocks.write(out,buffer,n);
                out.flush();
                pending.add(n);
                if (pending.size() == 4) {
                    require(in.readBoolean(), "Block rejected");
                    progress.update(name, saved += pending.remove(), size);
                }
            }
            while (!pending.isEmpty()) {
                require(in.readBoolean(), "Block rejected");
                progress.update(name, saved += pending.remove(), size);
            }
            require(f.length() == size, "Source size changed");
            if (!in.readBoolean()) throw new Skipped();
        }
    }

    public interface Approval { boolean accept(String name, long size) throws IOException; }
    // Only use an application-owned inbox. Never receive into an arbitrary shared tree.
    static Path destination(Path root, String name) throws IOException {
        require(Files.isDirectory(root, NOFOLLOW_LINKS), "Unsafe inbox");
        Path p = root;
        for (String part : safe(name).split("/")) {
            if (!p.equals(root)) {
                try { Files.createDirectory(p); } catch (FileAlreadyExistsException ignored) {}
                require(Files.isDirectory(p, NOFOLLOW_LINKS), "Unsafe destination directory");
            }
            p = p.resolve(part);
        }
        return p;
    }
    public static void directory(Path root,String name) throws IOException {
        Path dir=destination(root,name);
        try { Files.createDirectory(dir); } catch(FileAlreadyExistsException ignored) {}
        require(Files.isDirectory(dir,NOFOLLOW_LINKS),"Folder conflicts with an existing file");
    }
    static boolean matches(Path file, long size, byte[] expected, byte[] buf) throws IOException {
        if (!Files.isRegularFile(file, NOFOLLOW_LINKS) || Files.size(file) != size) return false;
        MessageDigest h = sha();
        try (InputStream stream = Files.newInputStream(file, NOFOLLOW_LINKS)) {
            for (int n; (n = stream.read(buf,0,Math.min(buf.length,65536))) != -1;) h.update(buf, 0, n);
        }
        return Arrays.equals(h.digest(), expected);
    }
    // Android restricts hard links even in app-private storage. The app is the only
    // writer there. Serialize all publishers, including snapshot imports, and use
    // the default no-replace move on that same filesystem.
    public static synchronized void publish(Path staged, Path destination) throws IOException {
        if (Files.exists(destination, NOFOLLOW_LINKS)) throw new FileAlreadyExistsException(destination.toString());
        if ("Dalvik".equals(System.getProperty("java.vm.name"))) {
            Files.move(staged, destination);
        } else {
            Files.createLink(destination, staged);
            Files.delete(staged);
        }
    }
    public enum Conflict { STOP, KEEP_BOTH, BACKUP, SKIP }
    public static class Skipped extends IOException {
        public Skipped() { super("Receiver skipped the file"); }
    }
    public interface Resolve { Conflict choose(String name) throws IOException; }

    // Hold a conservative budget across concurrent writers, including different inboxes.
    private static long reserved;
    static synchronized void reserve(long available,long needed) throws IOException {
        require(needed>=0 && (needed==0 || needed<=available-reserved),
            "Not enough free space. Saved ranges retained.");
        reserved+=needed;
    }
    static synchronized void release(long bytes) { reserved-=bytes; }
    private static final Set<Path> active = new HashSet<>();
    public static Path receive(Path root, DataInputStream in, DataOutputStream out,
                               Approval approve, Progress progress) throws IOException {
        return receive(root,in,out,approve,progress,name->Conflict.STOP);
    }
    public static Path receive(Path root, DataInputStream in, DataOutputStream out,
                               Approval approve, Progress progress, Resolve resolve) throws IOException {
        String name = safe(in.readUTF());
        long size = in.readLong();
        int blocks = count(size);
        boolean accepted = approve.accept(name, size);
        out.writeBoolean(accepted);
        out.flush();
        require(accepted, "Declined");
        byte[][] hashes = new byte[blocks][];
        for (int i=0;i<blocks;i++) {
            hashes[i]=new byte[32];
            in.readFully(hashes[i]);
        }
        byte[] digest = new byte[32];
        in.readFully(digest);
        Path dest = destination(root, name);
        MessageDigest identity = sha();
        identity.update(name.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        identity.update(digest);
        for (byte[] block : hashes) identity.update(block);
        Path part = root.resolve(".transfur-" + hex(identity.digest()) + ".part");
        long held=0;
        synchronized (active) { require(active.add(part), "Transfer already active"); }
        try {
            byte[] buf = new byte[(int)Math.min(BLOCK,Math.max(1,size))];
            boolean duplicate = matches(dest, size, digest, buf);
            boolean backup = false;
            if (!duplicate && Files.exists(dest,NOFOLLOW_LINKS)) {
                require(Files.isRegularFile(dest,NOFOLLOW_LINKS),"Unsafe destination");
                switch(resolve.choose(name)) {
                    case SKIP:
                        out.write(new byte[(blocks+7)/8]);
                        out.writeBoolean(false);
                        out.flush();
                        return null;
                    case KEEP_BOTH:
                        String base=dest.getFileName().toString();
                        int dot=base.lastIndexOf('.');
                        String suffix=" ("+hex(digest).substring(0,12)+")";
                        String alternative=dot>0 ? base.substring(0,dot)+suffix+base.substring(dot) : base+suffix;
                        dest=dest.resolveSibling(alternative);
                        duplicate=matches(dest,size,digest,buf);
                        require(duplicate || !Files.exists(dest,NOFOLLOW_LINKS),"Alternate name already exists");
                        break;
                    case BACKUP: backup=true; break;
                    default: throw new IOException("Name conflict. Existing file kept: "+name);
                }
            }
            if (duplicate) {
                progress.update(name,size,size);
                out.write(new byte[(blocks + 7) / 8]);
            } else {
                try { Files.createFile(part); } catch (FileAlreadyExistsException ignored) {}
                require(Files.isRegularFile(part, NOFOLLOW_LINKS), "Invalid staging file");
                try (RandomAccessFile f = new RandomAccessFile(part.toFile(), "rw")) {
                    require(f.length() <= size, "Unexpected staging size");
                    BitSet missing = new BitSet(blocks);
                    long saved = 0;
                    for (int i = 0; i < blocks; i++) {
                        int n = length(i, size);
                        long pos = (long)i * BLOCK;
                        if (pos + n <= f.length()) {
                            f.seek(pos);
                            f.readFully(buf, 0, n);
                            if (Arrays.equals(hashes[i], hash(buf, n))) {
                                saved += n;
                                continue;
                            }
                        }
                        missing.set(i);
                    }
                    long free = root.toFile().getUsableSpace();
                    reserve(free,size-saved);
                    held=size-saved;
                    progress.update(name, saved, size);
                    out.write(Arrays.copyOf(missing.toByteArray(), (blocks + 7) / 8));
                    out.flush();
                    if (!missing.isEmpty()) {
                        require(Files.getAttribute(part, "unix:nlink", NOFOLLOW_LINKS).equals(1),
                                "Staging file has another link");
                    }
                    for (int i = missing.nextSetBit(0); i >= 0; i = missing.nextSetBit(i+1)) {
                        int n = length(i, size);
                        Blocks.read(in,buf,n);
                        require(Arrays.equals(hash(buf, n), hashes[i]), "Corrupt block");
                        f.seek((long)i * BLOCK);
                        f.write(buf, 0, n);
                        f.getFD().sync();
                        progress.update(name, saved += n, size);
                        out.writeBoolean(true);
                        out.flush();
                    }
                    f.getFD().sync();
                }
                require(matches(part, size, digest, buf), "Final verification failed");
                if (backup) {
                    require(Files.isRegularFile(dest,NOFOLLOW_LINKS),"Destination changed during transfer");
                    Path previous=dest.resolveSibling("Previous-"+UUID.randomUUID()+"-"+dest.getFileName());
                    Files.move(dest,previous);
                    try { publish(part,dest); }
                    catch (IOException failure) {
                        if (!Files.exists(dest,NOFOLLOW_LINKS)) Files.move(previous,dest);
                        throw failure;
                    }
                } else publish(part, dest);
            }
            out.writeBoolean(true);
            out.flush();
            return dest;
        } finally { release(held); synchronized (active) { active.remove(part); } }
    }
}
