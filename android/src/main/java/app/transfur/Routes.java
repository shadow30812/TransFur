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

    static SSLSocket connect(Context ctx, SharedPreferences prefs, String[] key) throws Exception {
        String address=prefs.getString("bluetooth","");
        if (address.isEmpty()) return Link.dial(key[0],Link.PORT,key[1]);
        return bluetooth(ctx,address,key[1]);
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
        String[] options={"Wi-Fi, hotspot, Ethernet or USB network","Paired Bluetooth device","Create a Wi-Fi Direct group"};
        new AlertDialog.Builder(phone).setTitle("Connection").setItems(options,(d,i)->{
            if (Transfers.running) { phone.message("Pause before changing connection"); return; }
            if (i==0) { phone.prefs.edit().remove("bluetooth").apply(); return; }
            if (i==2) { direct(phone); return; }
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

    @SuppressLint("MissingPermission")
    static void direct(Phone phone) {
        WifiP2pManager manager=phone.getSystemService(WifiP2pManager.class);
        if(manager==null) { phone.message("Wi-Fi Direct unavailable"); return; }
        String permission=Build.VERSION.SDK_INT>=33 ? Manifest.permission.NEARBY_WIFI_DEVICES : Manifest.permission.ACCESS_FINE_LOCATION;
        if(phone.checkSelfPermission(permission)!=PackageManager.PERMISSION_GRANTED) {
            String[] permissions=Build.VERSION.SDK_INT>=33 ? new String[]{permission}
                :new String[]{Manifest.permission.ACCESS_COARSE_LOCATION,permission};
            phone.requestPermissions(permissions,41);
            phone.message("After granting permission, select Wi-Fi Direct again");
            return;
        }
        var channel=manager.initialize(phone,Looper.getMainLooper(),null);
        if (channel==null) { phone.message("Enable Wi-Fi first"); return; }
        manager.createGroup(channel,new WifiP2pManager.ActionListener() {
            public void onFailure(int reason) { phone.message("Cannot create group ("+reason+"). Try a hotspot."); channel.close(); }
            public void onSuccess() {
                manager.requestGroupInfo(channel,group->{
                    if(group==null || group.getPassphrase()==null) { phone.message("Group unavailable"); channel.close(); return; }
                    phone.prefs.edit().remove("bluetooth").apply();
                    phone.directChannel=channel;
                    new AlertDialog.Builder(phone).setTitle("Join from Linux Wi-Fi settings")
                        .setMessage(group.getNetworkName()+"\nPassword: "+group.getPassphrase()+
                            "\n\nOpen TransFur on that network and scan the PC code.")
                        .setPositiveButton("OK",null).show();
                });
            }
        });
    }
}
