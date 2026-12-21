package app.transfur;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** One explicitly chosen NetworkManager connection. Never save the passphrase. */
final class WifiDirect {
    interface Commands { String run(char[] password,String... args) throws IOException; }

    static String nmcli(char[] password,String... args) throws IOException {
        var cmd=new ArrayList<>(List.of("nmcli","--wait","25","--escape","no"));
        Collections.addAll(cmd,args);
        var builder=new ProcessBuilder(cmd).redirectError(ProcessBuilder.Redirect.DISCARD);
        builder.environment().put("LC_ALL","C.UTF-8");
        Process process=builder.start();
        try {
            try (var input=new OutputStreamWriter(process.getOutputStream(),StandardCharsets.UTF_8)) {
                if(password!=null) {
                    input.write("802-11-wireless-security.psk:");
                    input.write(password);
                    input.write('\n');
                }
            }
            var output=new ByteArrayOutputStream();
            Thread reader=new Thread(()->{
                try (var in=process.getInputStream()) { in.transferTo(output); }
                catch(IOException ignored) {}
            },"NetworkManager output");
            reader.setDaemon(true);
            reader.start();
            if(!process.waitFor(32,TimeUnit.SECONDS)) throw new IOException("NetworkManager timed out");
            reader.join(1000);
            if(process.exitValue()!=0 || reader.isAlive())
                throw new IOException("NetworkManager could not complete the request. Check Wi-Fi settings and the password.");
            return output.toString(StandardCharsets.UTF_8).strip();
        } catch(InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException();
        } finally { if(process.isAlive()) process.destroyForcibly(); }
    }

    final Commands commands;
    final String device;
    final String id=UUID.randomUUID().toString();
    private String prior="";
    private boolean created;

    WifiDirect(Commands commands,String device) {
        this.commands=commands;
        this.device=device;
    }

    static WifiDirect adapter(Commands commands) throws IOException {
        for(String row:commands.run(null,"-t","-f","DEVICE,TYPE","device","status").split("\\R")) {
            if(row.endsWith(":wifi")) return new WifiDirect(commands,row.substring(0,row.length()-5));
        }
        throw new IOException("No Wi-Fi adapter available. Join the phone network in Linux Wi-Fi settings.");
    }

    String[] groups() throws IOException {
        return commands.run(null,"-g","SSID","device","wifi","list","ifname",device,"--rescan","yes")
                .lines().filter(s->s.startsWith("DIRECT-") && s.length()<=32 && s.chars().noneMatch(Character::isISOControl))
                .distinct().sorted().toArray(String[]::new);
    }

    private String active() throws IOException {
        return commands.run(null,"-g","GENERAL.CON-UUID","device","show",device);
    }

    synchronized String join(String ssid,char[] password) throws IOException {
        try {
            if(created || !ssid.startsWith("DIRECT-") || ssid.length()>32 || ssid.chars().anyMatch(Character::isISOControl)
                    || password.length<8 || password.length>63)
                throw new IOException("Check the group name and password");
            for(char c:password) if(Character.isISOControl(c)) throw new IOException("Invalid password");
            prior=active();
            commands.run(null,"connection","add","save","no","type","wifi","ifname",device,
                    "con-name","TransFur-"+id,"connection.uuid",id,"ssid",ssid,"connection.autoconnect","no",
                    "ipv4.never-default","yes","ipv4.ignore-auto-dns","yes","ipv6.method","disabled",
                    "wifi-sec.key-mgmt","wpa-psk","wifi-sec.psk-flags","2");
            created=true;
            try {
                commands.run(password,"connection","up","uuid",id,"passwd-file","/dev/stdin");
                if(!id.equals(active())) throw new IOException("Wi-Fi connection changed");
                String address=commands.run(null,"-g","IP4.ADDRESS","device","show",device);
                return Desktop.phoneAddress(address.split("/",2)[0]).getHostAddress();
            } catch(IOException e) {
                try { leave(); } catch(IOException cleanup) { e.addSuppressed(cleanup); }
                throw e;
            }
        } finally { Arrays.fill(password,'\0'); }
    }

    synchronized boolean needsCleanup() { return created; }

    synchronized java.net.InetAddress groupOwner() throws IOException {
        if(!created || !id.equals(active())) throw new IOException("Wi-Fi connection changed");
        // never-default can leave IP4.GATEWAY empty. Android runs DHCP on the group owner.
        String options=commands.run(null,"-g","DHCP4.OPTION","device","show",device);
        for(String field:options.split("[|,\\r\\n]")) {
            String[] item=field.trim().split("\\s*=\\s*",2);
            if(item.length==2 && item[0].equals("dhcp_server_identifier"))
                return Desktop.phoneAddress(item[1]);
        }
        throw new IOException("Could not detect the phone address. Enter it in the Wi-Fi Direct dialog.");
    }

    synchronized void leave() throws IOException {
        if(!created) return;
        String current=active();
        commands.run(null,"connection","delete","uuid",id);
        created=false;
        if((current.equals(id) || current.isBlank() || current.equals("--"))
                && prior.matches("[a-fA-F0-9-]{36}")) {
            String now=active();
            if(now.isBlank() || now.equals("--") || now.equals(id))
                commands.run(null,"connection","up","uuid",prior,"ifname",device);
        }
    }
}
