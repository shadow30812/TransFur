package app.transfur;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.os.*;
import android.provider.*;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;

public final class Transfers extends Service {
    static final String PREF = "transfur";
    static final String CHANNEL = "transfers";
    static volatile boolean running;
    static volatile boolean paused;
    static final Set<Socket> active=ConcurrentHashMap.newKeySet();
    static final Object queueLock=new Object();
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    SharedPreferences prefs;
    NotificationManager manager;

    static void pause(SharedPreferences preferences) {
        paused = true;
        preferences.edit().putBoolean("paused",true).putString("status","Paused · saved blocks kept").apply();
        for(Socket s:active) try { s.close(); } catch(IOException ignored) {}
    }
    public static final class Pause extends BroadcastReceiver {
        public void onReceive(Context ctx,Intent ignored) {
            if(running) pause(ctx.getSharedPreferences(PREF,0));
        }
    }
    Notification notification(String text) {
        PendingIntent view = PendingIntent.getActivity(this,0,new Intent(this,Phone.class),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        var builder=new Notification.Builder(this,CHANNEL).setContentTitle("TransFur");
        if(paused) {
            PendingIntent resume=PendingIntent.getForegroundService(this,3,new Intent(this,Transfers.class),PendingIntent.FLAG_IMMUTABLE);
            builder.addAction(new Notification.Action.Builder(null,"Resume",resume).build());
        } else {
            PendingIntent stop=PendingIntent.getBroadcast(this,2,new Intent(this,Pause.class),PendingIntent.FLAG_IMMUTABLE);
            builder.addAction(new Notification.Action.Builder(null,"Pause",stop).build());
        }
        return builder
            .setContentText(text).setContentIntent(view).setOnlyAlertOnce(true)
            .setSmallIcon(android.R.drawable.stat_sys_upload).setOngoing(!paused).build();
    }
    void status(String message) {
        prefs.edit().putString("status",message).apply();
        manager.notify(1,notification(message));
    }
    @Override public int onStartCommand(Intent intent,int flags,int id) {
        prefs = getSharedPreferences(PREF,0);
        manager = getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(CHANNEL,"File transfers",NotificationManager.IMPORTANCE_LOW));
        if (running) return START_NOT_STICKY;
        running=true;
        paused=false;
        prefs.edit().putBoolean("paused",false).apply();
        manager.cancel(2);
        startForeground(1,notification("Preparing"));
        executor.submit(()->{
            try { process(); }
            catch(Exception e) { if (!paused) status("Stopped · "+e.getMessage()+" · Resume to retry"); }
            finally {
                active.clear();
                new Handler(Looper.getMainLooper()).post(()->{
                    running=false;
                    stopForeground(STOP_FOREGROUND_REMOVE);
                    if(paused) manager.notify(2,notification("Paused · saved blocks retained"));
                    stopSelf();
                });
            }
        });
        return START_NOT_STICKY;
    }
    void process() throws Exception {
        prefs.edit().remove("copyFailed").apply();
        int parallel=prefs.contains("bluetooth")?1:Math.min(4,Math.max(1,prefs.getInt("parallel",2)));
        // Leave room for the activity, TLS buffers and the service on small heaps.
        int memorySlots=(int)Math.max(1,Runtime.getRuntime().maxMemory()/(16L*1024*1024));
        parallel=Math.min(parallel,memorySlots);
        ExecutorService pool=Executors.newFixedThreadPool(parallel);
        try {
            while(!paused) {
                JSONArray jobs=Jobs.of(this).list(32);
                if(jobs.length()==0) break;
                ArrayList<Callable<Void>> batch=new ArrayList<>();
                Set<String> destinations=new HashSet<>();
                for(int i=0;i<jobs.length() && batch.size()<parallel;i++) {
                    JSONObject job=jobs.getJSONObject(i);
                    if(!destinations.add(job.getString("name"))) continue;
                    batch.add(()->{ processOne(job); return null; });
                }
                Exception failure=null;
                for(Future<Void> future:pool.invokeAll(batch)) try { future.get(); }
                catch(ExecutionException e) { failure=new IOException(e.getCause().getMessage(),e.getCause()); }
                if(failure!=null) throw failure;
            }
            if(!paused) status(prefs.getBoolean("copyFailed",false)?"Inbox retained · check destination for incomplete copies":"Complete · received files are in the inbox");
        } finally { pool.shutdownNow(); }
    }
    void processOne(JSONObject job) throws Exception {
        long started=SystemClock.elapsedRealtime();
        ProgressMeter meter=new ProgressMeter();
        String[] key = prefs.getString("key","").split("[|]");
        if (key.length!=3) throw new IOException("Pair your PC first");
        int attempt = 0;
        Path sync = getFilesDir().toPath().resolve("Sync");
        Files.createDirectories(sync);
        boolean exportFailed=false;
        while (!paused) {
            String name = Transfer.safe(job.getString("name"));
            String mode = job.getString("mode");
            boolean skipped=false;
            Path file = null;
            if ("mkdirLocal".equals(mode)) {
                Path root=getFilesDir().toPath().resolve("Inbox");
                Files.createDirectories(root);
                Transfer.directory(root,name);
            }
            if ("send".equals(mode)) file = stage(job);
            if ("syncPush".equals(mode)) file=sync.resolve(name);
            if (paused) break;
            status("Connecting · "+name);
            if (!"mkdirLocal".equals(mode)) try (var socket = Routes.connect(this,prefs,key)) {
                active.add(socket);
                if (paused) break;
                try (Link l = new Link(socket)) {
                    l.login(key[2],mode);
                    if("mkdir".equals(mode)) {
                        l.out.writeUTF(name);
                        l.out.flush();
                        if(!l.in.readBoolean()) throw new IOException("Folder declined");
                    } else if ("send".equals(mode) || "syncPush".equals(mode)) {
                        l.send(file,name,meter::progress);
                    } else {
                        l.out.writeUTF(name);
                        l.out.flush();
                        Path inbox = "syncPull".equals(mode) ? sync : getFilesDir().toPath().resolve("Inbox");
                        Files.createDirectories(inbox);
                        Path received=Transfer.receive(inbox,l.in,l.out,(n,s)->n.equals(name),meter::progress,n->{
                            if ("syncPull".equals(mode)) return Transfer.Conflict.SKIP;
                            String choice=prefs.getString("conflictChoice","");
                            if (!prefs.getBoolean("applyAll",false) && !name.equals(prefs.getString("choiceName",""))) choice="";
                            if (choice.isEmpty()) {
                                prefs.edit().putString("conflictName",name).commit();
                                throw new IOException("Select Resume to resolve the name conflict");
                            }
                            return Transfer.Conflict.valueOf(choice);
                        });
                        skipped=received==null;
                        if(!skipped && mode.equals("get") && !job.optString("destination").isEmpty()) {
                            try { Destination.copy(getContentResolver(),job.getString("destination"),received); }
                            catch(Exception ex) {
                                exportFailed=true;
                                prefs.edit().putBoolean("copyFailed",true).apply();
                            }
                        }
                    }
                }
            } catch (Transfer.Skipped skip) { skipped=true; }
            catch (SocketException | SocketTimeoutException | EOFException e) {
                if (paused) break;
                if (++attempt>8) {
                    prefs.edit().putBoolean("interrupted",true).apply();
                    throw e;
                }
                status("Connection interrupted · retry "+attempt+" of 8");
                for (int i=0; i<Math.min(attempt*10,100) && !paused; i++) Thread.sleep(100);
                continue;
            } finally { active.removeIf(Socket::isClosed); }
            synchronized(queueLock) {
                Jobs.of(this).remove(job.getString("id"));
                SharedPreferences.Editor update=prefs.edit();
                if (Jobs.of(this).empty() || (!prefs.getBoolean("applyAll",false) && name.equals(prefs.getString("choiceName",""))))
                    update.remove("conflictChoice").remove("applyAll").remove("choiceName");
                long elapsed=SystemClock.elapsedRealtime()-started;
                String log=java.time.LocalDateTime.now().withNano(0)+" · "+(skipped?"Skipped":exportFailed?"Inbox verified · destination copy failed":mode+" · confirmed")+" · "+name+" · "+meter.total+" bytes · "+elapsed+" ms\n"+prefs.getString("history","");
                if (!update.putString("history",
                        log.substring(0,Math.min(10000,log.length()))).commit()) throw new IOException("Cannot save queue");
            }
            if ("send".equals(mode)) Files.deleteIfExists(file);
            break;
        }
    }
    Path stage(JSONObject job) throws Exception {
        Path staging = getFilesDir().toPath().resolve("outgoing");
        Files.createDirectories(staging);
        Path path = staging.resolve(UUID.fromString(job.getString("id")).toString());
        if (Files.isRegularFile(path)) return path;
        Uri uri = Uri.parse(job.getString("uri"));
        if (!"content".equals(uri.getScheme())) throw new IOException("Choose a document");
        status("Preparing · "+job.getString("name"));
        Path temp = Files.createTempFile(staging,"snapshot",".tmp");
        try {
            try (InputStream in = getContentResolver().openInputStream(uri);
                 FileOutputStream out = new FileOutputStream(temp.toFile())) {
                if (in==null) throw new IOException("Source unavailable");
                byte[] data = new byte[262144];
                for (int n; (n=in.read(data))!=-1;) {
                    if (paused) throw new InterruptedIOException();
                    out.write(data,0,n);
                }
                out.getFD().sync();
            }
            Transfer.publish(temp,path);
        } finally { Files.deleteIfExists(temp); }
        return path;
    }
    final class ProgressMeter {
    long lastTime=SystemClock.elapsedRealtime(), lastBytes, total;
    void progress(String name,long saved,long size) throws IOException {
        if (paused) throw new InterruptedIOException();
        total=size;
        long now = SystemClock.elapsedRealtime();
        if (saved==0 || saved<lastBytes) { lastBytes=0; lastTime=now; }
        if (saved==size || now-lastTime>450 || saved==0) {
            prefs.edit().putInt("progress",size==0?1000:(int)(1000.0*saved/size)).apply();
            double speed = (saved-lastBytes)/1000.0/Math.max(1,now-lastTime);
            double left=speed==0?0:(size-saved)/1_000_000.0/speed;
            status(String.format(Locale.ROOT,"%s · %.1f%% · %.1f MB/s · %.0f s left",name,
                size==0 ? 100 : saved*100.0/size,speed,left));
            lastBytes=saved;
            lastTime=now;
        }
    }
    }
    @Override public void onTimeout(int startId,int fgsType) { pause(prefs); stopSelf(); }
    @Override public void onDestroy() { executor.shutdownNow(); super.onDestroy(); }
    @Override public IBinder onBind(Intent intent) { return null; }
}
