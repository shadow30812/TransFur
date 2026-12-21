package app.transfur;

import javax.swing.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;

/** Private local handoff from the file manager. No sharing before desktop confirmation. */
final class Requests {
    static void enqueue(Path home,String[] args) throws IOException {
        if(args.length<2 || args.length>501) throw new IOException("Select 1 to 500 files");
        Path dir=home.resolve("requests");
        Files.createDirectories(dir);
        if(!dir.toRealPath().equals(dir)) throw new IOException("Unsafe request directory");
        Path temp=Files.createTempFile(dir,"selection-",".tmp");
        try {
            try(var out=new DataOutputStream(Files.newOutputStream(temp))) {
                out.writeInt(args.length-1);
                for(int i=1;i<args.length;i++) out.writeUTF(Path.of(args[i]).toAbsolutePath().normalize().toString());
            }
            Files.move(temp,dir.resolve(UUID.randomUUID()+".request"),StandardCopyOption.ATOMIC_MOVE);
        } finally { Files.deleteIfExists(temp); }
    }
    static File[] read(Path path) throws IOException {
        if(!Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS) || Files.size(path)>2_000_000)
            throw new IOException("Invalid selection");
        try(var in=new DataInputStream(Files.newInputStream(path,LinkOption.NOFOLLOW_LINKS))) {
            int count=in.readInt();
            if(count<1 || count>500) throw new IOException("Invalid selection");
            File[] files=new File[count];
            for(int i=0;i<count;i++) files[i]=new File(in.readUTF());
            return files;
        }
    }
    static void listen(Desktop app) throws IOException {
        Path dir=app.home.resolve("requests");
        Files.createDirectories(dir);
        if(!dir.toRealPath().equals(dir)) throw new IOException("Unsafe request directory");
        javax.swing.Timer timer=new javax.swing.Timer(1500,null);
        timer.addActionListener(e->{
            timer.stop();
            try(var paths=Files.newDirectoryStream(dir,"*.request")) {
                for(Path path:paths) {
                    File[] files=read(path);
                    Files.delete(path);
                    app.window.setVisible(true);
                    app.window.setState(java.awt.Frame.NORMAL);
                    JTextArea list=new JTextArea(10,48);
                    list.setEditable(false);
                    for(File f:files) list.append(f+"\n");
                    if(JOptionPane.showConfirmDialog(app.window,new JScrollPane(list),
                            "Share with paired phones?",JOptionPane.YES_NO_OPTION)==JOptionPane.YES_OPTION)
                        app.share(files);
                    break;
                }
            } catch(IOException ex) { app.report("Could not read desktop selection"); }
            finally { timer.start(); }
        });
        timer.start();
    }
}
