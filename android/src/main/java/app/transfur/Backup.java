package app.transfur;

import android.app.*;
import android.app.job.*;
import android.content.*;
import android.net.*;
import android.os.*;
import android.provider.DocumentsContract;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/** Only explicitly selected trees. Each job is pinned to the PC chosen at enrolment. */
public final class Backup extends JobService {
    private static final int BASE=3000;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final Map<Integer,Future<?>> running=new ConcurrentHashMap<>();

    static void schedule(Phone phone,Uri tree) throws Exception {
        var scheduler=phone.getSystemService(JobScheduler.class);
        String[] peer=phone.prefs.getString("key","").split("[|]");
        if(peer.length!=3) throw new IOException("Pair first");
        int id=BASE;
        for(JobInfo job:scheduler.getAllPendingJobs()) {
            if(tree.toString().equals(job.getExtras().getString("tree"))) throw new IOException("Already scheduled");
            id=Math.max(id,job.getId()+1);
        }
        phone.getContentResolver().takePersistableUriPermission(tree,Intent.FLAG_GRANT_READ_URI_PERMISSION);
        PersistableBundle extra=new PersistableBundle();
        extra.putString("tree",tree.toString());
        extra.putString("pin",peer[1]);
        extra.putString("folder",phone.name(DocumentsContract.buildDocumentUriUsingTree(tree,DocumentsContract.getTreeDocumentId(tree))));
        extra.putString("collection",UUID.randomUUID().toString());
        extra.putString("exclude",phone.prefs.getString("exclude",""));
        var info=new JobInfo.Builder(id,new ComponentName(phone,Backup.class))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED).setRequiresCharging(true)
            .setRequiresStorageNotLow(true).setPersisted(true).setPeriodic(TimeUnit.HOURS.toMillis(6))
            .setExtras(extra).build();
        if(scheduler.schedule(info)!=JobScheduler.RESULT_SUCCESS) throw new IOException("Scheduler unavailable");
        phone.message("Backup scheduled for "+extra.getString("folder"));
    }
    static void manage(Phone phone) {
        var scheduler=phone.getSystemService(JobScheduler.class);
        var jobs=scheduler.getAllPendingJobs();
        if(jobs.isEmpty()) { phone.message("No scheduled backups"); return; }
        String[] labels=new String[jobs.size()];
        for(int i=0;i<labels.length;i++) {
            JobInfo j=jobs.get(i);
            labels[i]=j.getExtras().getString("folder")+" · "+phone.prefs.getString("backup"+j.getId(),"Waiting");
        }
        new AlertDialog.Builder(phone).setTitle("Scheduled folders").setItems(labels,(d,i)->
            new AlertDialog.Builder(phone).setTitle("Stop future backups?")
                .setMessage("Originals and PC versions will remain.")
                .setPositiveButton("Stop",(v,w)->scheduler.cancel(jobs.get(i).getId()))
                .setNegativeButton("Keep",null).show()).show();
    }
    public boolean onStartJob(JobParameters params) {
        int id=params.getJobId();
        running.put(id,worker.submit(()->{
            var prefs=getSharedPreferences(Transfers.PREF,0);
            String result="Retry on next schedule";
            try {
                var cm=getSystemService(ConnectivityManager.class);
                var caps=cm.getNetworkCapabilities(cm.getActiveNetwork());
                if(caps==null || !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                        !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) || Transfers.running)
                    throw new IOException("Wait for Wi-Fi");
                var extra=params.getExtras();
                String[] key=prefs.getString("key","").split("[|]");
                if(key.length!=3 || !key[1].equals(extra.getString("pin")) || prefs.contains("bluetooth"))
                    throw new IOException("Check pairing");
                Map<String,String> remote;
                try(var socket=Routes.connect(this,prefs,key); Link link=new Link(socket)) {
                    link.login(key[2],"manifest");
                    remote=Sync.read(link.in);
                }
                Uri tree=Uri.parse(extra.getString("tree"));
                String prefix="Backups/"+Transfer.safe(extra.getString("folder"))+"-"+extra.getString("collection")+"/";
                scan(tree,DocumentsContract.getTreeDocumentId(tree),prefix,0,extra,key,prefs,remote);
                result="Checked "+java.time.LocalDateTime.now().withNano(0);
            } catch(Exception e) { result+=" · "+e.getClass().getSimpleName(); }
            String message=result;
            new Handler(Looper.getMainLooper()).post(()->{
                if(running.remove(id)!=null) {
                    prefs.edit().putString("backup"+id,message).apply();
                    jobFinished(params,false);
                }
            });
        }));
        return true;
    }
    private void scan(Uri tree,String id,String prefix,int depth,PersistableBundle extra,String[] key,
                      SharedPreferences prefs,Map<String,String> remote) throws Exception {
        if(depth>48) throw new IOException("Folder too deep");
        var resolver=getContentResolver();
        Uri children=DocumentsContract.buildChildDocumentsUriUsingTree(tree,id);
        try(var c=resolver.query(children,new String[]{"document_id","_display_name","mime_type"},null,null,null)) {
            if(c==null) throw new IOException("Folder unavailable");
            while(c.moveToNext()) {
                check(prefs,key);
                String child=c.getString(0),name=Transfer.safe(c.getString(1));
                if(name.contains("/") || Sync.excluded(name,extra.getString("exclude"))) continue;
                if(DocumentsContract.Document.MIME_TYPE_DIR.equals(c.getString(2))) {
                    scan(tree,child,prefix+name+"/",depth+1,extra,key,prefs,remote);
                    continue;
                }
                Path tmp=Files.createTempFile(getCacheDir().toPath(),"backup-",".tmp");
                try {
                    var hash=Transfer.sha();
                    try(InputStream in=Objects.requireNonNull(resolver.openInputStream(DocumentsContract.buildDocumentUriUsingTree(tree,child)));
                        OutputStream out=Files.newOutputStream(tmp)) {
                        byte[] buf=new byte[65536];
                        for(int n;(n=in.read(buf))!=-1;) {
                            check(prefs,key);
                            hash.update(buf,0,n); out.write(buf,0,n);
                        }
                    }
                    String digest=Transfer.hex(hash.digest());
                    String path=Transfer.safe(prefix+digest+"/"+name);
                    if(digest.equals(remote.get(path))) continue;
                    check(prefs,key);
                    try(var socket=Routes.connect(this,prefs,key); Link link=new Link(socket)) {
                        link.login(key[2],"syncPush");
                        link.send(tmp,path,(p,b,s)->check(prefs,key));
                    }
                } finally { Files.deleteIfExists(tmp); }
            }
        }
    }
    private void check(SharedPreferences prefs,String[] key) throws IOException {
        if(Thread.currentThread().isInterrupted() || !String.join("|",key).equals(prefs.getString("key",""))
                || prefs.contains("bluetooth") || getSystemService(ConnectivityManager.class).isActiveNetworkMetered())
            throw new InterruptedIOException();
    }
    public boolean onStopJob(JobParameters params) {
        var work=running.remove(params.getJobId());
        if(work!=null) work.cancel(true);
        return true;
    }
    public void onDestroy() { worker.shutdownNow(); super.onDestroy(); }
}
