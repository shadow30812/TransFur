package app.transfur;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.*;
import android.bluetooth.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.net.wifi.p2p.*;
import android.os.*;
import android.widget.*;
import java.io.*;
import java.net.*;
import java.util.*;
import javax.net.ssl.SSLSocket;

final class Routes {
    static final UUID SERVICE=UUID.fromString("cd354753-655f-40e4-a0dd-b2a3420d930a");

    static boolean pcConnects(SharedPreferences prefs) {
        return prefs.getBoolean("callback",false) || prefs.getBoolean("directAuto",false);
    }

    static SSLSocket connect(Context ctx, SharedPreferences prefs, String[] key) throws Exception {
        String address=prefs.getString("bluetooth","");
        if (!address.isEmpty()) return bluetooth(ctx,address,key[1]);
        if (!pcConnects(prefs)) return Link.dial(key[0],Link.PORT,key[1]);
        // A new Direct group can assign a different PC address. Only listen
        // on the group interface. The pinned certificate still identifies the PC.
        String iface=prefs.getString("directInterface",null);
        if (prefs.contains("directGroup") && iface!=null) {
            InetAddress local=interfaceAddress(iface);
            if (local!=null) return Link.awaitPC(local,null,Link.PHONE_PORT,key[1],12000);
            throw new IOException("Wi-Fi Direct disconnected. Check group details or choose another connection.");
        }
        return Link.awaitPC(key[0],key[1]);
    }

    @SuppressLint("MissingPermission")
    static SSLSocket bluetooth(Context ctx,String address,String pin) throws Exception {
        if(Build.VERSION.SDK_INT>=31 && ctx.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)!=PackageManager.PERMISSION_GRANTED)
            throw new IOException("Choose a Bluetooth device again");
        BluetoothAdapter adapter=ctx.getSystemService(BluetoothManager.class).getAdapter();
        if(adapter==null || !adapter.isEnabled()) throw new IOException("Turn Bluetooth on or choose Wi-Fi");
        BluetoothSocket radio=adapter.getRemoteDevice(address).createRfcommSocketToServiceRecord(SERVICE);
        try(ServerSocket tunnel=new ServerSocket(0,1,InetAddress.getByName("127.0.0.1"))) {
            radio.connect();
            SSLSocket secure=Link.dial("127.0.0.1",tunnel.getLocalPort(),pin);
            try {
                tunnel.setSoTimeout(5000);
                Socket relay=tunnel.accept();
                if (relay.getPort()!=secure.getLocalPort()) {
                    relay.close();
                    throw new IOException("Unexpected local connection");
                }
                relay.setReceiveBufferSize(65536);
                pump(radio.getInputStream(),relay.getOutputStream(),radio,relay);
                pump(relay.getInputStream(),radio.getOutputStream(),radio,relay);
                return secure;
            } catch(Exception e) { secure.close(); throw e; }
        } catch(Exception e) { radio.close(); throw e; }
    }

    static void pump(InputStream in,OutputStream out,Closeable radio,Closeable relay) {
        new Thread(()->{
            try {
                byte[] b=new byte[32768];
                for(int n;(n=in.read(b))!=-1;) out.write(b,0,n);
            } catch(IOException ignored) {
                // Closing either transport interrupts the other pump.
            } finally {
                try { radio.close(); } catch(IOException ignored) {}
                try { relay.close(); } catch(IOException ignored) {}
            }
        },"RFCOMM bridge").start();
    }

    @SuppressLint("MissingPermission")
    static void choose(Phone phone) {
        String[] options={"Wi-Fi, hotspot, Ethernet or USB network","Paired Bluetooth device","Create a Wi-Fi Direct group","PC connects to this phone"};
        new AlertDialog.Builder(phone).setTitle("Connection").setItems(options,(d,i)->{
            if (Transfers.running) { phone.message("Pause before changing connection"); return; }
            if (i==0) { phone.prefs.edit().remove("bluetooth").remove("directAuto").remove("callback").apply(); return; }
            if (i==2) { direct(phone); return; }
            if (i==3) {
                phone.prefs.edit().remove("bluetooth").remove("directAuto").putBoolean("callback",true).apply();
                addresses(phone);
                return;
            }
            if (Build.VERSION.SDK_INT>=31 && phone.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)!=PackageManager.PERMISSION_GRANTED) {
                phone.requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT},40);
                phone.message("After granting permission, select Bluetooth again");
                return;
            }
            BluetoothManager manager=phone.getSystemService(BluetoothManager.class);
            BluetoothAdapter adapter=manager==null?null:manager.getAdapter();
            if (adapter==null || !adapter.isEnabled()) { phone.message("Enable Bluetooth in Settings first"); return; }
            BluetoothDevice[] devices=adapter.getBondedDevices().toArray(new BluetoothDevice[0]);
            if (devices.length==0) { phone.message("Pair with the PC in Bluetooth settings first"); return; }
            String[] names=new String[devices.length];
            for(int n=0;n<devices.length;n++) names[n]=devices[n].getName()+" · "+devices[n].getAddress();
            new AlertDialog.Builder(phone).setTitle("Choose the paired PC").setItems(names,(dialog,n)->
                phone.prefs.edit().putString("bluetooth",devices[n].getAddress()).apply()).show();
        }).show();
    }

    private static InetAddress interfaceAddress(String name) {
        if (name==null) return null;
        try {
            NetworkInterface net=NetworkInterface.getByName(name);
            if(net!=null) for(InetAddress ip:Collections.list(net.getInetAddresses()))
                if(ip instanceof Inet4Address && ip.isSiteLocalAddress()) return ip;
        } catch(SocketException | SecurityException ignored) {}
        return null;
    }

    static void addresses(Phone phone) {
        List<String> ips=new ArrayList<>();
        try {
            for(NetworkInterface net:Collections.list(NetworkInterface.getNetworkInterfaces()))
                for(InetAddress address:Collections.list(net.getInetAddresses()))
                    if(address instanceof Inet4Address && address.isSiteLocalAddress())
                        ips.add(net.getName()+"   "+address.getHostAddress());
        } catch(SocketException | SecurityException ignored) {}
        new AlertDialog.Builder(phone).setTitle("Phone addresses")
            .setMessage((ips.isEmpty()?"Join a local network first":String.join("\n",ips))+
                "\n\nChoose PC connects on Linux. Use the address on the same network, then scan the PC code.")
            .setPositiveButton("OK",null).show();
    }

    // Keep the application channel alive across activity recreation and camera launches.
    private static WifiP2pManager.Channel ownedChannel;
    private static void releaseChannel() {
        if (ownedChannel!=null) { ownedChannel.close(); ownedChannel=null; }
    }
    static void direct(Phone phone) { group(phone,true,false); }
    static void manage(Phone phone) { group(phone,false,false); }
    static void onDestroy(Phone phone) {
        if (ownedChannel!=null && phone.isFinishing() && !Transfers.running && phone.prefs.contains("directGroup"))
            group(phone,false,true);
    }
    private static String permission() {
        return Build.VERSION.SDK_INT>=33 ? Manifest.permission.NEARBY_WIFI_DEVICES : Manifest.permission.ACCESS_FINE_LOCATION;
    }
    @SuppressLint("MissingPermission")
    private static void group(Phone phone,boolean create,boolean ending) {
        if(Transfers.running) { if(!ending) phone.message("Pause before changing connection"); return; }
        WifiP2pManager manager=phone.getSystemService(WifiP2pManager.class);
        if(manager==null) { if(!ending) phone.message("Wi-Fi Direct unavailable"); return; }
        if(phone.checkSelfPermission(permission())!=PackageManager.PERMISSION_GRANTED) {
            if (ending) return;
            String[] permissions=Build.VERSION.SDK_INT>=33 ? new String[]{permission()}
                :new String[]{Manifest.permission.ACCESS_COARSE_LOCATION,permission()};
            phone.requestPermissions(permissions,create?41:42);
            return;
        }
        try {
            var channel=manager.initialize(phone.getApplicationContext(),Looper.getMainLooper(),null);
            if (channel==null) { if(!ending) phone.message("Enable Wi-Fi first"); return; }
            manager.requestGroupInfo(channel,current->{
                if(current!=null) {
                    if(!owned(phone,current)) {
                        channel.close();
                        if(!ending) phone.message("Another Wi-Fi Direct group is active. Disconnect it in Settings first.");
                    } else if(ending) remove(phone,manager,channel);
                    else { channel.close(); details(phone,current); }
                    return;
                }
                releaseChannel();
                clearGroup(phone.prefs);
                if(!create || phone.isDestroyed() || phone.isFinishing() || Transfers.running) {
                    channel.close();
                    if(!ending) phone.message("No active TransFur group");
                    return;
                }
                try {
                    manager.createGroup(channel,new WifiP2pManager.ActionListener() {
                        public void onFailure(int reason) {
                            channel.close();
                            phone.message("Wi-Fi Direct unavailable ("+reason+"). Turn off the hotspot and check Wi-Fi.");
                        }
                        public void onSuccess() {
                            try {
                                manager.requestGroupInfo(channel,g->{
                                    if(g==null || !g.isGroupOwner() || g.getPassphrase()==null || g.getNetworkName()==null) {
                                        channel.close();
                                        phone.message("Group details unavailable. Check Wi-Fi Direct settings.");
                                        return;
                                    }
                                    phone.prefs.edit().putString("directGroup",g.getNetworkName())
                                        .putString("directInterface",g.getInterface()).putBoolean("directAuto",true)
                                        .remove("bluetooth").apply();
                                    if(phone.isFinishing() && !Transfers.running) remove(phone,manager,channel);
                                    else {
                                        releaseChannel();
                                        ownedChannel=channel;
                                        details(phone,g);
                                    }
                                });
                            } catch(SecurityException | IllegalArgumentException e) { channel.close(); phone.message("Check Nearby devices permission"); }
                        }
                    });
                } catch(SecurityException | IllegalArgumentException e) { channel.close(); phone.message("Cannot create a group"); }
            });
        } catch(SecurityException | IllegalArgumentException e) { if(!ending) phone.message("Check Wi-Fi Direct permissions"); }
    }

    static void clearGroup(SharedPreferences prefs) {
        prefs.edit().remove("directAuto").remove("directGroup").remove("directInterface").apply();
    }

    private static boolean owned(Phone phone,WifiP2pGroup group) {
        return group.isGroupOwner() && group.getNetworkName()!=null && group.getInterface()!=null &&
                group.getInterface().equals(phone.prefs.getString("directInterface",null)) &&
                group.getNetworkName().equals(phone.prefs.getString("directGroup",null));
    }

    private static void details(Phone phone,WifiP2pGroup group) {
        InetAddress local=interfaceAddress(group.getInterface());
        String address=local==null?"":"\nPhone address: "+local.getHostAddress();
        String info=group.getNetworkName()+"\nPassword: "+group.getPassphrase()+address+
                "\n\nOn Linux, choose Wi-Fi Direct in TransFur and enter this password. Scan Pair phone for the first connection.";
        phone.showWhenAlive(()->new AlertDialog.Builder(phone).setTitle("Join from Linux TransFur")
                .setMessage(info).setPositiveButton("OK",null)
                .setNegativeButton("End group",(d,i)->group(phone,false,true)).show());
    }

    private static void remove(Phone phone,WifiP2pManager manager,WifiP2pManager.Channel channel) {
        if(Transfers.running) { channel.close(); phone.message("Pause transfers first"); return; }
        try {
            manager.removeGroup(channel,new WifiP2pManager.ActionListener() {
                public void onSuccess() {
                    clearGroup(phone.prefs);
                    releaseChannel();
                    channel.close();
                    phone.message("Wi-Fi Direct disconnected");
                }
                public void onFailure(int reason) {
                    channel.close();
                    phone.message("Could not disconnect. Check Wi-Fi Direct settings.");
                }
            });
        } catch(SecurityException | IllegalArgumentException e) { channel.close(); phone.message("Check Wi-Fi Direct settings"); }
    }
}
