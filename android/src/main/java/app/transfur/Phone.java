package app.transfur;

import android.app.*;
import android.graphics.Typeface;
import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.net.nsd.*;
import android.os.*;
import android.provider.*;
import android.view.*;
import android.widget.*;
import com.google.zxing.integration.android.IntentIntegrator;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import org.json.*;

public class Phone extends Activity {
    SharedPreferences prefs;
    LinearLayout page;
    TextView status, device;
    final LinearLayout[] sections=new LinearLayout[3];
    final Button[] tabs=new Button[3];
    ProgressBar meter;
    int section;
    android.net.ConnectivityManager.NetworkCallback network;
    long lastSync;
    @Override protected void onStart() {
        super.onStart();
        network=new android.net.ConnectivityManager.NetworkCallback() {
            @Override public void onAvailable(android.net.Network net) {
                runOnUiThread(()->page.postDelayed(()->{
                    if(isDestroyed() || isFinishing() || !hasWindowFocus()) return;
                    if(!Transfers.running && !prefs.getBoolean("paused",false) && prefs.contains("key")
                        && !Jobs.of(Phone.this).empty() && !prefs.contains("conflictName")
                        && prefs.getBoolean("interrupted",false)) resumeQueue();
                    if(prefs.getBoolean("auto",false) && SystemClock.elapsedRealtime()-lastSync>5000) sync(true);
                },1200));
            }
        };
        getSystemService(android.net.ConnectivityManager.class).registerDefaultNetworkCallback(network);
    }
    @Override protected void onStop() {
        getSystemService(android.net.ConnectivityManager.class).unregisterNetworkCallback(network);
        super.onStop();
    }
    int ink,accent;
    void section(int index) {
        section=index;
        for(int i=0;i<3;i++) {
            sections[i].setVisibility(i==index?View.VISIBLE:View.GONE);
            tabs[i].setTextColor(i==index?getColor(R.color.on_selection):ink);
            tabs[i].setTypeface(null,i==index?Typeface.BOLD:Typeface.NORMAL);
            tabs[i].setSelected(i==index);
            tabs[i].setBackgroundResource(i==index?R.drawable.selected_tab:android.R.color.transparent);
        }
    }
    @Override public void onSaveInstanceState(Bundle state) {
        state.putInt("section",section);
        super.onSaveInstanceState(state);
    }
    final SharedPreferences.OnSharedPreferenceChangeListener listener = (p,k)->refresh();
    int dp(int n) { return Math.round(n*getResources().getDisplayMetrics().density); }
    TextView text(String label,int size) {
        TextView t = new TextView(this);
        t.setText(label);
        t.setTextSize(size);
        t.setTextColor(ink);
        if(size>=20) t.setTypeface(null,Typeface.BOLD);
        t.setPadding(0,dp(12),0,dp(12));
        page.addView(t);
        return t;
    }
    void action(String label,Runnable run) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setOnClickListener(v->run.run());
        boolean send=label.equals("Send files");
        boolean main=send || label.equals("Scan PC code") || label.equals("Preview changes");
        if(main) {
            b.setTypeface(null,Typeface.BOLD);
            b.setMinHeight(dp(60));
            b.setTextSize(17);
        }
        b.setTextColor(send?getColor(R.color.on_send):main?getColor(R.color.on_selection):ink);
        b.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        b.setPadding(dp(18),dp(10),dp(18),dp(10));
        android.graphics.drawable.GradientDrawable shape=new android.graphics.drawable.GradientDrawable();
        shape.setColor(getColor(send?R.color.send:main?R.color.selection:R.color.button));
        if(!main) shape.setStroke(dp(1),getColor(R.color.outline));
        shape.setCornerRadius(dp(14));
        b.setBackground(new android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(0x30878787),shape,null));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
        lp.setMargins(0,dp(3),0,dp(3));
        page.addView(b,lp);
    }
    void showWhenAlive(Runnable action) {
        runOnUiThread(()->{
            if (!isFinishing() && !isDestroyed()) action.run();
        });
    }
    void message(String s) { runOnUiThread(()->Toast.makeText(this,s,Toast.LENGTH_LONG).show()); }
    void refresh() {
        String[] key = prefs.getString("key","").split("[|]");
        device.setText(key.length==3 ? "Paired PC  ·  "+(prefs.contains("bluetooth")?"Bluetooth":prefs.getBoolean("directAuto",false)?"Wi-Fi Direct":Routes.pcConnects(prefs)?"PC connects · "+key[0]:key[0]) : "Pair a PC to begin");
        status.setText(prefs.getString("status","Ready"));
        meter.setProgress(prefs.getInt("progress",0));
    }
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs=getSharedPreferences(Transfers.PREF,0);
        try {
            if(!Jobs.of(this).empty() && !Transfers.running && state==null)
                prefs.edit().putString("status","Unfinished transfers · choose Resume or inspect pending files").apply();
        } catch(android.database.SQLException e) {
            message("Could not open transfer queue. Free storage and retry. App data retained.");
            finish();
            return;
        }
        if (getActionBar()!=null) getActionBar().hide();
        ink=getColor(R.color.ink);
        accent=getColor(R.color.accent);
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(getColor(R.color.canvas));
        page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(20),dp(18),dp(20),dp(24));
        scroll.addView(page);
        LinearLayout shell=new LinearLayout(this);
        shell.setOrientation(LinearLayout.VERTICAL);
        shell.setBackgroundColor(getColor(R.color.canvas));
        shell.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        shell.setOnApplyWindowInsetsListener((v,insets)->{
            v.setPadding(insets.getSystemWindowInsetLeft(),insets.getSystemWindowInsetTop(),
                insets.getSystemWindowInsetRight(),insets.getSystemWindowInsetBottom());
            return insets;
        });
        setContentView(shell);
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.transfur);
        LinearLayout brand=new LinearLayout(this);
        brand.setGravity(Gravity.CENTER_VERTICAL);
        brand.addView(logo,dp(52),dp(52));
        TextView title=new TextView(this);
        title.setText("TransFur  "+BuildConfig.VERSION_NAME);
        title.setTextSize(21);
        title.setTypeface(null,Typeface.BOLD);
        title.setTextColor(getColor(R.color.fox));
        title.setPadding(dp(14),0,0,0);
        brand.addView(title,new LinearLayout.LayoutParams(0,-2,1));
        Button help=new Button(this);
        help.setText("Help");
        help.setAllCaps(false);
        help.setTextColor(accent);
        help.setBackgroundColor(0x00000000);
        help.setOnClickListener(v->startActivity(new Intent(this,HelpActivity.class)));
        brand.addView(help,dp(68),dp(48));
        page.addView(brand);
        device=text("",15);
        LinearLayout strip=new LinearLayout(this);
        strip.setBackgroundResource(R.color.menu);
        strip.setPadding(dp(12),dp(8),dp(12),dp(8));
        shell.addView(strip);
        device.setPadding(dp(14),dp(14),dp(14),dp(14));
        android.graphics.drawable.GradientDrawable card=new android.graphics.drawable.GradientDrawable();
        card.setColor(getColor(R.color.surface));
        device.setTextColor(accent);
        card.setCornerRadius(dp(18));
        device.setBackground(card);
        String[] labels={"Files","Devices","Sync"};
        for(int i=0;i<3;i++) {
            int index=i;
            tabs[i]=new Button(this);
            tabs[i].setText(labels[i]);
            tabs[i].setAllCaps(false);
            tabs[i].setPadding(0,0,0,0);
            tabs[i].setOnClickListener(v->{ section(index); scroll.scrollTo(0,0); });
            strip.addView(tabs[i],new LinearLayout.LayoutParams(0,dp(50),1));
            sections[i]=new LinearLayout(this);
            sections[i].setOrientation(LinearLayout.VERTICAL);
            page.addView(sections[i]);
        }
        section(state==null?(prefs.contains("key")?0:1):state.getInt("section"));
        page=sections[1];
        text("Connect to Linux",20);
        action("Connection method",()->Routes.choose(this));
        action("Scan PC code",()->new IntentIntegrator(this).setDesiredBarcodeFormats(IntentIntegrator.QR_CODE)
            .setPrompt("Scan the TransFur code on your PC").initiateScan());
        action("Find paired PC",this::discover);
        action("Wi-Fi Direct · details or disconnect",()->Routes.manage(this));
        action("Show phone addresses",()->Routes.addresses(this));
        if(state==null && prefs.contains("key") && !prefs.contains("bluetooth") && !Routes.pcConnects(prefs) &&
                Intent.ACTION_MAIN.equals(getIntent().getAction())) page.postDelayed(this::discover,500);
        action("Enter pairing details",this::manual);
        action("Test connection speed",()->new Thread(()->{
            String[] key=prefs.getString("key","").split("[|]");
            if(key.length!=3) { message("Pair your PC first"); return; }
            message("Testing upload and download");
            try(var socket=Routes.connect(this,prefs,key); Link l=new Link(socket)) {
                l.login(key[2],"speed");
                double[] rates=l.measure(prefs.contains("bluetooth"));
                String baseline=Benchmark.measure(getCacheDir().toPath());
                showWhenAlive(()->new AlertDialog.Builder(this).setTitle("Encrypted throughput")
                    .setMessage(String.format(Locale.ROOT,"To PC    %.2f MB/s\nTo phone    %.2f MB/s\n\n%s",rates[0],rates[1],baseline))
                    .setPositiveButton("Close",null).show());
            } catch(Exception e) { message(e.toString()); }
        }).start());
        action("Background transfer settings",()->new AlertDialog.Builder(this)
            .setTitle("When the screen locks")
            .setMessage("Allow notifications for Pause and Resume. If Realme stops a transfer, open App info → Battery usage and allow background activity. Android may still limit long transfers.")
            .setPositiveButton("App info",(d,w)->startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+getPackageName()))))
            .setNegativeButton("Close",null).show());
        action("Parallel transfers",()->new AlertDialog.Builder(this).setTitle("Parallel files · next batch")
            .setSingleChoiceItems(new String[]{"1 · sequential","2 · balanced","3","4"},prefs.getInt("parallel",2)-1,(d,i)->{
                prefs.edit().putInt("parallel",i+1).apply(); d.dismiss();
            }).show());
        page=sections[0];
        text("Local transfers",20);
        action("Send files",()->startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true),10));
        action("Send folder",()->startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE),11));
        action("Receive from PC",this::browse);
        action("Let PC browse a folder",()->startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE),13));
        action("Where to save received files",()->new AlertDialog.Builder(this)
            .setTitle("Keep verified originals in Inbox")
            .setMessage("Optional extra copies go directly into the selected folder. Check free space first. A failed copy may leave an incomplete document.")
            .setPositiveButton("Choose folder", (d,w)->startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE),14))
            .setNeutralButton("Inbox only",(d,w)->prefs.edit().remove("destination").apply()).show());
        status=text("",15);
        status.setTextColor(accent);
        meter=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
        meter.setMax(1000);
        meter.setProgressBackgroundTintList(getColorStateList(R.color.track));
        meter.setProgressTintList(android.content.res.ColorStateList.valueOf(accent));
        page.addView(meter,-1,dp(16));
        action("Pause",()->Transfers.pause(prefs));
        action("Resume",this::resumeQueue);
        action("Pending files · retry or remove",this::pending);
        action("Saved partial files",()->{
            StringBuilder report=new StringBuilder();
            for(String folder:new String[]{"Inbox","Sync"}) {
                Path root=getFilesDir().toPath().resolve(folder);
                if(!Files.isDirectory(root)) continue;
                try(var files=Files.newDirectoryStream(root,".transfur-*.part")) {
                    for(Path file:files) {
                        if(report.length()>8000) { report.append("…"); break; }
                        report.append(folder).append(" · ").append(file.getFileName().toString(),10,18)
                            .append(" · ").append(Files.size(file)).append(" bytes staged\n");
                    }
                } catch(Exception e) { report.append("Check folder access\n"); }
            }
            new AlertDialog.Builder(this).setTitle("Partial files").setMessage(report.length()==0?"No partial files":
                report+"\nResume the queue or request the same file again. TransFur verifies each saved block.")
                .setPositiveButton("Close",null).show();
        });
        action("Clear pending queue",()->{
            if (Transfers.running) { message("Pause first"); return; }
            new AlertDialog.Builder(this).setTitle("Clear remaining jobs?")
              .setMessage("Saved blocks and original files will stay on disk. Select the same files to resume later.")
              .setNegativeButton("Cancel",null).setPositiveButton("Clear",(d,w)->
                  { try { Jobs.of(this).clear(); } catch(Exception e) { message("Queue could not be cleared"); return; }
                  prefs.edit().remove("conflictName").remove("conflictChoice").remove("applyAll").putString("status","Queue cleared").apply(); }).show();
        });
        action("Inbox · save to Downloads",()->inbox("Inbox"));
        page=sections[2];
        text("Sync folder",20);
        text("Only new files are copied. Conflicts stay on each device. Enable Folder sync on the PC first.",15);
        action("Copy files into Sync",()->startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true),12));
        action("View Sync · save to Downloads",()->inbox("Sync"));
        action("Sync rules",this::rules);
        action("Preview changes",()->sync(false));
        action("Schedule folder backup",()->{
            if(!prefs.contains("key")) { message("Pair a PC first"); return; }
            new AlertDialog.Builder(this).setTitle("Back up a folder to PC Sync")
                .setMessage("Select Camera or another local folder. Android checks about every six hours while charging on unmetered Wi-Fi. New versions are kept. Enable Sync and session backup acceptance on Linux. All paired phones can read PC Sync.")
                .setPositiveButton("Choose folder",(d,w)->startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE),15))
                .setNegativeButton("Cancel",null).show();
        });
        action("Manage backups",()->Backup.manage(this));
        CheckBox auto=new CheckBox(this);
        auto.setText("Sync on opening or reconnecting while the app is visible");
        auto.setChecked(prefs.getBoolean("auto",false));
        auto.setOnCheckedChangeListener((v,on)->prefs.edit().putBoolean("auto",on).apply());
        page.addView(auto);
        if (state==null && auto.isChecked() && Intent.ACTION_MAIN.equals(getIntent().getAction())) sync(true);
        page=sections[0];
        text("Clipboard",20);
        action("Send clipboard text",()->clipboard(true));
        action("Get shared PC text",()->clipboard(false));
        action("Transfer history",()->{
            ArrayAdapter<String> history=new ArrayAdapter<>(this,android.R.layout.simple_list_item_1,
                prefs.getString("history","No transfers yet").split("\\n"));
            EditText query=new EditText(this);
            query.setHint("Search transfers");
            query.addTextChangedListener(new android.text.TextWatcher() {
                public void beforeTextChanged(CharSequence s,int start,int count,int after) {}
                public void onTextChanged(CharSequence s,int start,int before,int count) { history.getFilter().filter(s); }
                public void afterTextChanged(android.text.Editable e) {}
            });
            new AlertDialog.Builder(this).setCustomTitle(query).setAdapter(history,null)
                .setPositiveButton("Close",null).show();
        });
        prefs.registerOnSharedPreferenceChangeListener(listener);
        refresh();

        if (state==null && (Intent.ACTION_SEND.equals(getIntent().getAction()) ||
                Intent.ACTION_SEND_MULTIPLE.equals(getIntent().getAction()))) importFiles(getIntent(),false);
    }
    @Override public void onRequestPermissionsResult(int request,String[] names,int[] results) {
        super.onRequestPermissionsResult(request,names,results);
        if(request==41 || request==42) {
            if(results.length==0 || results[results.length-1]!=android.content.pm.PackageManager.PERMISSION_GRANTED)
                message("Wi-Fi Direct needs Nearby devices or location permission");
            else if(request==41) Routes.direct(this);
            else Routes.manage(this);
        }
    }
    @Override protected void onDestroy() {
        prefs.unregisterOnSharedPreferenceChangeListener(listener);
        Routes.onDestroy(this);
        super.onDestroy();
    }
    void clipboard(boolean send) {
        ClipboardManager clipboard=getSystemService(ClipboardManager.class);
        ClipData current=send ? clipboard.getPrimaryClip() : null;
        CharSequence text=current==null ? null : current.getItemAt(0).getText();
        shareText(send,text);
    }
    void shareText(boolean send,CharSequence text) {
        ClipboardManager clipboard=getSystemService(ClipboardManager.class);
        if (send && (text==null || text.length()>20000)) { message("Copy up to 20,000 characters first"); return; }
        new Thread(()->{
            try {
                String[] key=prefs.getString("key","").split("[|]");
                if(key.length!=3) throw new IOException("Pair your PC first");
                try(var socket=Routes.connect(this,prefs,key); Link link=new Link(socket)) {
                    link.login(key[2],send?"writeText":"readText");
                    if (send) {
                        link.out.writeUTF(text.toString());
                        link.out.flush();
                        if (link.in.readBoolean()) message("Text sent for approval");
                    } else {
                        String value=link.in.readUTF();
                        if(value.isEmpty()) { message("Share a clipboard snapshot on the PC first"); return; }
                        showWhenAlive(()->new AlertDialog.Builder(this).setTitle("Copy PC text?").setMessage(value)
                            .setPositiveButton("Copy",(d,w)->clipboard.setPrimaryClip(ClipData.newPlainText("TransFur",value)))
                            .setNegativeButton("Cancel",null).show());
                    }
                }
            } catch(Exception e) { message(e.toString()); }
        }).start();
    }
    void discover() {
        String[] key=prefs.getString("key","").split("[|]");
        if (key.length!=3 || key[1].length()<8) { message("Scan the PC code once before rediscovery"); return; }
        if (Routes.pcConnects(prefs) && !prefs.contains("bluetooth")) {
            new Thread(()->{
                try (var socket=Routes.connect(this,prefs,key); Link link=new Link(socket)) {
                    link.login(key[2],"list");
                    message("Connected to PC");
                } catch(Exception e) { message("Open TransFur on Linux and select PC connects"); }
            }).start();
            return;
        }
        NsdManager nsd=getSystemService(NsdManager.class);
        if(nsd==null) { message("Use QR pairing instead"); return; }
        NsdManager.DiscoveryListener scan=new NsdManager.DiscoveryListener() {
            public void onDiscoveryStarted(String s) { message("Looking for the paired PC"); }
            public void onDiscoveryStopped(String s) {}
            public void onServiceLost(NsdServiceInfo info) {}
            public void onStartDiscoveryFailed(String type,int code) { message("Use QR pairing instead"); }
            public void onStopDiscoveryFailed(String type,int code) {}
            public void onServiceFound(NsdServiceInfo info) {
                if (!info.getServiceName().equals("TransFur "+key[1].substring(0,8))) return;
                try { nsd.resolveService(info,new NsdManager.ResolveListener() {
                    public void onResolveFailed(NsdServiceInfo i,int code) { message("Could not resolve PC"); }
                    public void onServiceResolved(NsdServiceInfo i) {
                        if (!(i.getHost() instanceof java.net.Inet4Address)) return;
                        String ip=i.getHost().getHostAddress();
                        new Thread(()->{
                            try(var socket=Link.dial(ip,Link.PORT,key[1]); Link l=new Link(socket)) {
                                l.login(key[2],"list");
                                if (prefs.getString("key","").equals(String.join("|",key)))
                                    prefs.edit().putString("key",ip+"|"+key[1]+"|"+key[2]).apply();
                                message("Found PC · "+ip);
                            } catch(Exception e) { message("Could not verify PC"); }
                        }).start();
                    }
                }); } catch (SecurityException | IllegalArgumentException e) { message("Could not resolve PC"); }
            }
        };
        try {
            nsd.discoverServices("_transfur._tcp.",NsdManager.PROTOCOL_DNS_SD,scan);
            new Handler(Looper.getMainLooper()).postDelayed(()->{
                try { nsd.stopServiceDiscovery(scan); }
                catch(SecurityException | IllegalArgumentException ignored) {}
            },6000);
        } catch (SecurityException | IllegalArgumentException e) { message("Use QR pairing instead"); }
    }
    void manual() {
        EditText value = new EditText(this);
        value.setHint("IP|fingerprint|pairing key");
        String[] prior=prefs.getString("key","").split("[|]");
        if(prior.length==3) value.setText(prior[0]);
        new AlertDialog.Builder(this).setTitle("Private pairing details").setView(value)
            .setPositiveButton("Pair",(d,w)->pair(value.getText().toString())).setNegativeButton("Cancel",null).show();
    }
    void pair(String code) {
        String[] prior=prefs.getString("key","").split("[|]");
        if (code!=null && code.matches("[0-9.]{7,15}") && prior.length==3) {
            prefs.edit().putString("key",code+"|"+prior[1]+"|"+prior[2]).apply();
            return;
        }
        boolean callback=code!=null && code.endsWith("|callback");
        if (callback) code=code.substring(0,code.length()-9);
        if (code==null || !code.matches("[0-9.]{7,15}[|][0-9a-f]{64}[|][0-9a-f]{64}")) {
            message("Invalid pairing code"); return;
        }
        String[] old = prefs.getString("key","").split("[|]");
        if (Transfers.running || (old.length==3 && !code.contains("|"+old[1]+"|")
                && !Jobs.of(this).empty())) {
            message("Finish your current queue before changing PCs"); return;
        }
        String[] candidate=code.split("[|]");
        new Thread(()->{
            try(var socket=callback ? Link.awaitPC(candidate[0],candidate[1]) :
                    prefs.contains("bluetooth") ? Routes.connect(this,prefs,candidate) :
                    Link.dial(candidate[0],Link.PORT,candidate[1]); Link link=new Link(socket)) {
                link.login(candidate[2],"pair");
                link.out.writeUTF(Build.MODEL);
                link.out.flush();
                String token=link.in.readUTF();
                if(!token.matches("[a-f0-9]{64}")) throw new IOException("Invalid device key");
                runOnUiThread(()->{
                    if(Transfers.running || (!Jobs.of(this).empty() &&
                        !prefs.getString("key","").contains("|"+candidate[1]+"|"))) {
                        message("Current queue belongs to a different PC"); return;
                    }
                    var update=prefs.edit().putString("key",candidate[0]+"|"+candidate[1]+"|"+token);
                    update.putBoolean("callback",callback);
                    if (!callback) update.remove("directAuto");
                    if (callback) update.remove("bluetooth");
                    if (old.length!=3 || !old[1].equals(candidate[1])) update.putBoolean("auto",false);
                    update.apply();
                    section(0);
                    message("Paired securely");
                });
            } catch(Exception e) { message(callback ? "Pairing failed · check the phone address in PC connects" :
                "Pairing failed · try PC connects on Linux and scan its new code"); }
        }).start();
    }
    @Override protected void onActivityResult(int req,int result,Intent data) {
        super.onActivityResult(req,result,data);
        if (result!=RESULT_OK || data==null) return;
        if(req==15) {
            try { Backup.schedule(this,Objects.requireNonNull(data.getData())); }
            catch(Exception e) { message("Cannot schedule backup · "+e.getMessage()); }
            return;
        }
        if(req==14) {
            try {
                Uri folder=Objects.requireNonNull(data.getData());
                getContentResolver().takePersistableUriPermission(folder,Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                prefs.edit().putString("destination",folder.toString()).apply();
                message("New downloads will also be copied to the selected folder");
            } catch(Exception e) { message("Could not retain folder access"); }
            return;
        }
        if (req==12) {
            new Thread(()->{
                try {
                    Path root=getFilesDir().toPath().resolve("Sync");
                    Files.createDirectories(root);
                    ClipData items=data.getClipData();
                    for(int i=0;i<(items==null?1:items.getItemCount());i++) {
                        Uri uri=items==null ? data.getData() : items.getItemAt(i).getUri();
                        Path path=root.resolve(name(uri));
                        Path tmp=Files.createTempFile(root,".transfur-import-",".tmp");
                        try (InputStream in=Objects.requireNonNull(getContentResolver().openInputStream(uri));
                             FileOutputStream out=new FileOutputStream(tmp.toFile())) {
                            byte[] buf=new byte[65536];
                            for(int n;(n=in.read(buf))!=-1;) out.write(buf,0,n);
                            out.getFD().sync();
                            Transfer.publish(tmp,path);
                        } finally { Files.deleteIfExists(tmp); }
                    }
                    message("Added to Sync");
                } catch(Exception e) { message("Copy stopped · "+e.getMessage()); }
            }).start();
        } else if (req==10) importFiles(data,true);
        else if (req==11 || req==13) {
            Uri tree=data.getData();
            new Thread(()->{
                try {
                    retain(tree);
                    JSONArray jobs=new JSONArray();
                    String id=DocumentsContract.getTreeDocumentId(tree);
                    Uri doc=DocumentsContract.buildDocumentUriUsingTree(tree,id);
                    walk(tree,id,name(doc)+"/",jobs,0);
                    if(req==13) {
                        String[] peer=prefs.getString("key","").split("[|]");
                        if(peer.length!=3) throw new IOException("Pair a PC first");
                        String[] names=new String[jobs.length()];
                        for(int i=0;i<names.length;i++) names[i]=jobs.getJSONObject(i).getString("name");
                        message("Select files on the PC within two minutes");
                        try(var socket=Routes.connect(this,prefs,peer); Link l=new Link(socket)) {
                            l.login(peer[2],"catalog");
                            JSONArray selected=new JSONArray();
                            for(int index:Catalog.offer(l,names)) selected.put(jobs.getJSONObject(index));
                            showWhenAlive(()->{
                                if(String.join("|",peer).equals(prefs.getString("key",""))) confirm(selected);
                            });
                        }
                        return;
                    }
                    showWhenAlive(()->confirm(jobs));
                } catch(Exception e) { message(e.toString()); }
            }).start();
        } else {
            var scan=IntentIntegrator.parseActivityResult(req,result,data);
            if(scan!=null) pair(scan.getContents());
        }
    }
    void retain(Uri uri) {
        try { getContentResolver().takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION); }
        catch(SecurityException ignored) { /* Share grants can be temporary. */ }
    }
    String name(Uri uri) throws IOException {
        try (Cursor c=getContentResolver().query(uri,new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)) {
            if(c==null || !c.moveToFirst()) throw new IOException("Cannot read document name");
            return leaf(c.getString(0));
        }
    }
    String leaf(String s) throws IOException {
        if (s==null || s.contains("/")) throw new IOException("Invalid name");
        return Transfer.safe(s);
    }
    void walk(Uri tree,String id,String prefix,JSONArray jobs,int depth) throws Exception {
        if(jobs.length()>10000) throw new IOException("Choose a smaller folder");
        if(depth>=64) throw new IOException("Folder too deep");
        Uri children=DocumentsContract.buildChildDocumentsUriUsingTree(tree,id);
        try (Cursor c=getContentResolver().query(children,new String[]{"document_id","_display_name","mime_type"},null,null,null)) {
            if(c==null) throw new IOException("Folder unavailable");
            if(c.getCount()==0) jobs.put(job(prefix.substring(0,prefix.length()-1),null).put("mode","mkdir"));
            while(c.moveToNext()) {
                String child=c.getString(0), path=prefix+leaf(c.getString(1));
                if(DocumentsContract.Document.MIME_TYPE_DIR.equals(c.getString(2))) walk(tree,child,path+"/",jobs,depth+1);
                else jobs.put(job(path,DocumentsContract.buildDocumentUriUsingTree(tree,child)));
            }
        }
    }
    JSONObject job(String name,Uri uri) throws Exception {
        return new JSONObject().put("mode",uri==null?"get":"send").put("name",Transfer.safe(name))
           .put("id",UUID.randomUUID().toString()).put("uri",uri==null?"":uri.toString());
    }
    void importFiles(Intent data,boolean persist) {
        try {
            if(Intent.ACTION_SEND.equals(data.getAction()) && !data.hasExtra(Intent.EXTRA_STREAM)
                    && data.getCharSequenceExtra(Intent.EXTRA_TEXT)!=null) {
                String shared=data.getCharSequenceExtra(Intent.EXTRA_TEXT).toString();
                new AlertDialog.Builder(this).setTitle("Send text to paired PC?").setMessage(shared)
                    .setPositiveButton("Send",(d,w)->shareText(true,shared)).setNegativeButton("Cancel",null).show();
                return;
            }
            ArrayList<Uri> sources=new ArrayList<>();
            if (data.getClipData()!=null) {
                for(int i=0;i<data.getClipData().getItemCount();i++) sources.add(data.getClipData().getItemAt(i).getUri());
            } else if(data.getData()!=null) sources.add(data.getData());
            else if(Intent.ACTION_SEND_MULTIPLE.equals(data.getAction())) sources.addAll(data.getParcelableArrayListExtra(Intent.EXTRA_STREAM));
            else sources.add(data.getParcelableExtra(Intent.EXTRA_STREAM));
            JSONArray jobs=new JSONArray();
            for(Uri uri:sources) {
                if(uri==null || !"content".equals(uri.getScheme())) throw new IOException("Select a document");
                if(persist) retain(uri);
                jobs.put(job(name(uri),uri));
            }
            confirm(jobs);
        } catch(Exception e) { message(e.toString()); }
    }
    void confirm(JSONArray jobs) {
        if(jobs.length()==0) { message("No files selected"); return; }
        StringBuilder list = new StringBuilder();
        for(int i=0;i<Math.min(jobs.length(),10);i++) list.append(jobs.optJSONObject(i).optString("name")).append("\n");
        new AlertDialog.Builder(this).setTitle("Transfer "+jobs.length()+" file(s)?").setMessage(list)
            .setPositiveButton("Continue",(d,w)->{
                if(!prefs.contains("key")) { message("Pair your PC first"); return; }
                try {
                    for(int i=0;i<jobs.length();i++) {
                        JSONObject entry=jobs.getJSONObject(i);
                        if("get".equals(entry.optString("mode"))) entry.put("destination",prefs.getString("destination",""));
                    }
                    Jobs.of(this).append(jobs,false);
                    if(!Transfers.running) resumeQueue(); else message("Added to the queue");
                } catch(Exception e) { message(e.toString()); }
            }).setNegativeButton("Cancel",null).show();
    }
    void pending() {
        try {
            JSONArray jobs=Jobs.of(this).list(500);
            if(jobs.length()==0) { message("Queue empty"); return; }
            String[] names=new String[jobs.length()];
            for(int i=0;i<names.length;i++) names[i]=jobs.getJSONObject(i).getString("name");
            new AlertDialog.Builder(this).setTitle("Pending files · first 500").setItems(names,(d,i)->{
                String id=jobs.optJSONObject(i).optString("id");
                new AlertDialog.Builder(this).setTitle(names[i]).setMessage("Saved blocks and originals will be kept.")
                    .setPositiveButton("Retry first",(v,w)->{
                        if(Transfers.running) { message("Pause first"); return; }
                        try { Jobs.of(this).first(id); resumeQueue(); } catch(Exception e) { message(e.getMessage()); }
                    }).setNeutralButton("Remove job",(v,w)->{
                        if(Transfers.running) { message("Pause first"); return; }
                        try { Jobs.of(this).remove(id); } catch(Exception e) { message(e.getMessage()); }
                    }).setNegativeButton("Cancel",null).show();
            }).show();
        } catch(Exception e) { message("Cannot read saved jobs"); }
    }
    void resumeQueue() {
        if(Transfers.running) { message("Transfer still active"); return; }
        if(Jobs.of(this).empty()) { message("Queue empty"); return; }
        if(prefs.contains("conflictName")) {
            CheckBox remember=new CheckBox(this);
            remember.setText("Apply to all conflicts in this queue");
            new AlertDialog.Builder(this).setTitle("Already in inbox · "+prefs.getString("conflictName",""))
                .setView(remember).setItems(new String[]{"Keep both","Skip","Back up and replace"},(d,i)->{
                    String choice=new String[]{"KEEP_BOTH","SKIP","BACKUP"}[i];
                    prefs.edit().putString("choiceName",prefs.getString("conflictName","")).putString("conflictChoice",choice).putBoolean("applyAll",remember.isChecked())
                        .remove("conflictName").apply();
                    resumeQueue();
                }).show();
            return;
        }
        if (Build.VERSION.SDK_INT>=33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS")!=android.content.pm.PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"},30);
        prefs.edit().putBoolean("paused",false).putBoolean("interrupted",false).apply();
        startForegroundService(new Intent(this,Transfers.class));
    }
    void browse() {
        new Thread(()->{
            try {
                String[] key=prefs.getString("key","").split("[|]");
                if(key.length!=3) throw new IOException("Pair your PC first");
                try(var socket=Routes.connect(this,prefs,key); Link l=new Link(socket)) {
                    l.login(key[2],"list");
                    int count=l.in.readInt();
                    if(count<1 || count>100000) throw new IOException("No available files or list too large");
                    String[] names=new String[count];
                    boolean[] dirs=new boolean[count];
                    for(int i=0;i<count;i++) {
                        names[i]=Transfer.safe(l.in.readUTF());
                        dirs[i]=l.in.readBoolean();
                    }
                    boolean[] selected=new boolean[count];
                    showWhenAlive(()->new AlertDialog.Builder(this).setTitle("Shared files")
                        .setMultiChoiceItems(names,selected,(dialog,i,b)->selected[i]=b)
                        .setNeutralButton("Receive all",(dialog,w)->{
                            try {
                                JSONArray jobs=new JSONArray();
                                for(int i=0;i<count;i++) jobs.put(job(names[i],null).put("mode",dirs[i]?"mkdirLocal":"get"));
                                confirm(jobs);
                            } catch(Exception e) { message(e.toString()); }
                        })
                        .setPositiveButton("Receive",(dialog,w)->{
                            try {
                                JSONArray jobs=new JSONArray();
                                for(int i=0;i<count;i++) if(selected[i]) jobs.put(job(names[i],null).put("mode",dirs[i]?"mkdirLocal":"get"));
                                confirm(jobs);
                            } catch(Exception e) { message(e.toString()); }
                        }).setNegativeButton("Cancel",null).show());
                }
            } catch(Exception e) { message(e.toString()); }
        }).start();
    }
    void rules() {
        LinearLayout form=new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        EditText folder=new EditText(this),exclude=new EditText(this);
        folder.setHint("Sync subfolder · blank for all");
        folder.setText(prefs.getString("scope",""));
        exclude.setHint("Ignore suffixes · .tmp, .bak");
        exclude.setText(prefs.getString("exclude",""));
        Spinner direction=new Spinner(this);
        direction.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,
            new String[]{"Both ways","Phone to PC","PC to phone"}));
        direction.setSelection(prefs.getInt("direction",0));
        form.addView(folder); form.addView(exclude); form.addView(direction);
        new AlertDialog.Builder(this).setTitle("Sync rules").setView(form).setPositiveButton("Save",(d,w)->{
            try {
                String scope=folder.getText().toString().trim();
                if(!scope.isEmpty()) Transfer.safe(scope);
                prefs.edit().putString("scope",scope).putString("exclude",exclude.getText().toString())
                    .putInt("direction",direction.getSelectedItemPosition()).apply();
            } catch(IOException e) { message("Use a relative folder name"); }
        }).setNegativeButton("Cancel",null).show();
    }
    void sync(boolean automatic) {
        lastSync=SystemClock.elapsedRealtime();
        if(Transfers.running || !Jobs.of(this).empty()) {
            if(!automatic) message("Resume or clear the current queue first");
            return;
        }
        new Thread(()->{
            try {
                String[] key=prefs.getString("key","").split("[|]");
                if(key.length!=3) throw new IOException("Pair your PC first");
                Path root=getFilesDir().toPath().resolve("Sync");
                Files.createDirectories(root);
                Map<String,String> local=Sync.scan(root);
                Sync diff;
                try(var socket=Routes.connect(this,prefs,key); Link l=new Link(socket)) {
                    l.login(key[2],"manifest");
                    diff=new Sync(local,Sync.read(l.in));
                    // Scheduled version archives are not mirrored into a phone's normal Sync tree.
                    diff.pull.removeIf(n->n.startsWith("Backups/"));
                    diff.filter(prefs.getString("scope",""),Sync.Direction.values()[prefs.getInt("direction",0)],prefs.getString("exclude",""));
                }
                JSONArray jobs=new JSONArray();
                for(String s:diff.push) jobs.put(job(s,null).put("mode","syncPush"));
                for(String s:diff.pull) jobs.put(job(s,null).put("mode","syncPull"));
                String summary=diff.push.size()+" to PC · "+diff.pull.size()+" to phone · "+
                    diff.conflicts.size()+" conflicts left untouched";
                runOnUiThread(()->{
                    if(isFinishing() || isDestroyed() || !String.join("|",key).equals(prefs.getString("key",""))) return;
                    message(summary);
                    if (jobs.length()==0) return;
                    if(!automatic) {
                        StringBuilder preview=new StringBuilder(summary);
                        for(int i=0;i<Math.min(jobs.length(),100);i++) {
                            JSONObject entry=jobs.optJSONObject(i);
                            preview.append("\n").append(entry.optString("mode").equals("syncPush")?"To PC · ":"To phone · ").append(entry.optString("name"));
                        }
                        new AlertDialog.Builder(this).setTitle("Preview · first 100 changes").setMessage(preview)
                            .setPositiveButton("Continue",(d,w)->confirm(jobs)).setNegativeButton("Cancel",null).show();
                    }
                    else if(hasWindowFocus() && !Transfers.running && prefs.getBoolean("auto",false)
                            && Jobs.of(this).empty()
                            ) try { if(Jobs.of(this).append(jobs,true)) resumeQueue(); }
                    catch(Exception failure) { message("Cannot save sync jobs"); }
                });
            } catch(Exception e) { if(!automatic) message("Enable Sync on the paired PC · "+e); }
        }).start();
    }
    void inbox(String folder) {
        Path root=getFilesDir().toPath().resolve(folder);
        try {
            Files.createDirectories(root);
            try(var paths=Files.walk(root)) {
                String[] names=paths.filter(p->Files.isRegularFile(p,LinkOption.NOFOLLOW_LINKS))
                    .filter(p->!p.getFileName().toString().startsWith(".transfur-"))
                    .map(p->root.relativize(p).toString()).toArray(String[]::new);
                if(names.length==0) { message("Inbox empty"); return; }
                new AlertDialog.Builder(this).setTitle("Copy to Downloads")
                    .setItems(names,(d,i)->new Thread(()->export(root,root.resolve(names[i]))).start())
                    .setPositiveButton("Copy all",(d,i)->new Thread(()->{
                        for(String item:names) if(!export(root,root.resolve(item))) return;
                        message("All copies verified");
                    }).start()).setNegativeButton("Cancel",null).show();
            }
        } catch(Exception e) { message(e.toString()); }
    }
    boolean export(Path root,Path file) {
        try {
            ContentValues row=new ContentValues();
            row.put(MediaStore.MediaColumns.DISPLAY_NAME,file.getFileName().toString());
            Path parent=root.relativize(file).getParent();
            row.put(MediaStore.MediaColumns.RELATIVE_PATH,Environment.DIRECTORY_DOWNLOADS+"/TransFur/"+
                    (parent==null?"":Transfer.safe(parent.toString())+"/"));
            row.put(MediaStore.MediaColumns.IS_PENDING,1);
            ContentResolver resolver=getContentResolver();
            Uri target=Objects.requireNonNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI,row));
            try(OutputStream out=Objects.requireNonNull(resolver.openOutputStream(target))) {
                Files.copy(file,out);
            }
            var h=Transfer.sha();
            try(InputStream in=Objects.requireNonNull(resolver.openInputStream(target))) {
                byte[] b=new byte[65536];
                for(int n;(n=in.read(b))!=-1;) h.update(b,0,n);
            }
            if(!Transfer.matches(file,Files.size(file),h.digest(),new byte[65536])) throw new IOException("Verification failed");
            row.clear();
            row.put(MediaStore.MediaColumns.IS_PENDING,0);
            if(resolver.update(target,row,null,null)!=1) throw new IOException("Export unavailable");
            message("Verified copy saved in Downloads/TransFur");
            return true;
        } catch(Exception e) { message("Inbox retained · "+e.getMessage()); return false; }
    }
}
