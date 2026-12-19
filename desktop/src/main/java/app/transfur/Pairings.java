package app.transfur;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

final class Pairings {
    private final Path store;
    private final TreeMap<String,String> devices = new TreeMap<>();
    private String invitation;
    private long expires;

    Pairings(Path root) throws IOException {
        store=root.resolve("devices.properties");
        if (Files.exists(store,LinkOption.NOFOLLOW_LINKS)) {
            Properties p=new Properties();
            try (var in=Files.newInputStream(store,LinkOption.NOFOLLOW_LINKS)) { p.load(in); }
            for(String key:p.stringPropertyNames()) devices.put(key,p.getProperty(key));
        }
    }
    static String random() {
        byte[] bytes=new byte[32];
        new SecureRandom().nextBytes(bytes);
        return Transfer.hex(bytes);
    }
    private static String digest(String value) {
        return Transfer.hex(Transfer.sha().digest(value.getBytes(StandardCharsets.UTF_8)));
    }
    synchronized String invite() {
        invitation=random();
        expires=System.nanoTime()+TimeUnit.MINUTES.toNanos(2);
        return invitation;
    }
    synchronized void clearInvite() { invitation=null; }
    synchronized boolean authenticate(String token,String action) {
        if ("pair".equals(action)) {
            if (invitation==null || System.nanoTime()-expires>=0 ||
                !MessageDigest.isEqual(invitation.getBytes(StandardCharsets.UTF_8),
                                       token.getBytes(StandardCharsets.UTF_8))) return false;
            invitation=null;
            return true;
        }
        return devices.containsKey(digest(token));
    }
    synchronized String add(String model) throws IOException {
        if (model.isBlank() || model.length()>100 || !model.matches("[\\p{L}\\p{N} ._()\\-]+"))
            model="Android";
        String token=random();
        String hash=digest(token);
        var next=new TreeMap<>(devices);
        next.put(hash,model+" · "+hash.substring(0,8));
        save(next);
        return token;
    }
    synchronized Map<String,String> snapshot() { return new TreeMap<>(devices); }
    synchronized void remove(String hash) throws IOException {
        invitation=null;
        var next=new TreeMap<>(devices);
        if (hash==null) next.clear(); else next.remove(hash);
        save(next);
    }
    private void save(Map<String,String> updated) throws IOException {
        Path tmp=Files.createTempFile(store.getParent(),"devices",".tmp");
        Properties values=new Properties();
        values.putAll(updated);
        try(var out=new FileOutputStream(tmp.toFile())) {
            values.store(out,"Paired TransFur devices");
            out.getFD().sync();
        }
        Files.move(tmp,store,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        devices.clear();
        devices.putAll(updated);
    }
}
