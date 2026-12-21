package app.transfur;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Conservative two-way merge. No overwrite, deletion or timestamp-based winner. */
public final class Sync {
    public static final int MAX_FILES = 100000;
    public final List<String> push = new ArrayList<>(), pull = new ArrayList<>(), conflicts = new ArrayList<>();

    public Sync(Map<String,String> local, Map<String,String> remote) {
        for (String name: local.keySet()) {
            if (!remote.containsKey(name)) push.add(name);
            else if (!Objects.equals(local.get(name),remote.get(name))) conflicts.add(name);
        }
        for (String name: remote.keySet()) if (!local.containsKey(name)) pull.add(name);
    }

    public enum Direction { BOTH, TO_PC, TO_PHONE }

    public void filter(String folder,Direction direction,String exclusions) throws IOException {
        String prefix=folder.isEmpty()?"":Transfer.safe(folder)+"/";
        java.util.function.Predicate<String> omit=name->!name.startsWith(prefix) || excluded(name,exclusions);
        push.removeIf(omit);
        pull.removeIf(omit);
        conflicts.removeIf(omit);
        if(direction==Direction.TO_PC) pull.clear();
        if(direction==Direction.TO_PHONE) push.clear();
    }
    public static boolean excluded(String name,String suffixes) {
        for(String token:suffixes.split(",")) {
            String suffix=token.trim().toLowerCase(Locale.ROOT);
            if(!suffix.isEmpty() && name.toLowerCase(Locale.ROOT).endsWith(suffix)) return true;
        }
        return false;
    }

    public static Map<String,String> scan(Path root) throws IOException {
        Transfer.require(Files.isDirectory(root,NOFOLLOW_LINKS),"Sync folder unavailable");
        Map<String,String> files=new TreeMap<>();
        byte[] buf=new byte[262144];
        try (var paths=Files.walk(root)) {
            for(Path p:(Iterable<Path>)paths::iterator) {
                if (!Files.isRegularFile(p,NOFOLLOW_LINKS) ||
                        p.getFileName().toString().startsWith(".transfur-")) continue;
                Transfer.require(files.size()<MAX_FILES,"Too many sync files");
                String name=Transfer.safe(root.relativize(p).toString());
                var hash=Transfer.sha();
                try(InputStream in=Files.newInputStream(p,NOFOLLOW_LINKS)) {
                    for(int n;(n=in.read(buf))!=-1;) hash.update(buf,0,n);
                }
                files.put(name,Transfer.hex(hash.digest()));
            }
        }
        return files;
    }
    public static void write(Map<String,String> files,DataOutputStream out) throws IOException {
        out.writeInt(files.size());
        for(var file:files.entrySet()) {
            out.writeUTF(file.getKey());
            out.writeUTF(file.getValue());
        }
        out.flush();
    }
    public static Map<String,String> read(DataInputStream in) throws IOException {
        int count=in.readInt();
        Transfer.require(count>=0 && count<=MAX_FILES,"Invalid sync file count");
        Map<String,String> files=new TreeMap<>();
        for(int i=0;i<count;i++) {
            String name=Transfer.safe(in.readUTF()), hash=in.readUTF();
            Transfer.require(hash.matches("[a-f0-9]{64}") && files.put(name,hash)==null,"Invalid manifest");
        }
        return files;
    }
}
