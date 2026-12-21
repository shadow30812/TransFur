package app.transfur;

import androidx.test.core.app.ActivityScenario;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Test;
import java.io.*;
import java.nio.file.*;
import static org.junit.Assert.*;

public class PhoneTest {
    // Cross a transfer block boundary without retaining the payload on a 16 MiB heap.
    private static final int SAMPLE_SIZE = Transfer.BLOCK + 123;
    private static final int CHUNK_SIZE = 64 * 1024;

    private static void writeSample(Path path) throws IOException {
        java.util.Random random = new java.util.Random(9);
        byte[] chunk = new byte[CHUNK_SIZE];
        try (OutputStream out = Files.newOutputStream(path)) {
            for (int offset = 0; offset < SAMPLE_SIZE; offset += chunk.length) {
                random.nextBytes(chunk);
                out.write(chunk, 0, Math.min(chunk.length, SAMPLE_SIZE - offset));
            }
        }
    }

    private static void assertSample(Path path) throws IOException {
        java.util.Random random = new java.util.Random(9);
        byte[] expected = new byte[CHUNK_SIZE];
        byte[] actual = new byte[CHUNK_SIZE];
        try (DataInputStream in = new DataInputStream(Files.newInputStream(path))) {
            for (int offset = 0; offset < SAMPLE_SIZE; offset += expected.length) {
                random.nextBytes(expected);
                int length = Math.min(expected.length, SAMPLE_SIZE - offset);
                in.readFully(actual, 0, length);
                for (int i = 0; i < length; i++) {
                    if (expected[i] != actual[i]) fail(path + " differs at byte " + (offset + i));
                }
            }
            assertEquals("Unexpected trailing bytes in " + path, -1, in.read());
        }
    }

    @Test public void helpWorksOfflineAndRestoresTopic() {
        try(ActivityScenario<HelpActivity> scenario=ActivityScenario.launch(HelpActivity.class)) {
            scenario.onActivity(help->{
                assertTrue(help.topics.getCount()>=18);
                help.search.setText("manual pairing");
                assertTrue(help.topics.getCount()>0);
                Guide item=(Guide)help.topics.getItemAtPosition(0);
                assertTrue(item.body.contains("|callback"));
                help.open(item);
            });
            scenario.recreate();
            scenario.onActivity(help->{
                assertEquals("manual pairing",help.search.getText().toString());
                assertEquals("Manual pairing without a camera",help.selected);
            });
        }
    }

    @Test public void launchAndRecreate() {
        try (ActivityScenario<Phone> scenario = ActivityScenario.launch(Phone.class)) {
            Phone[] previous=new Phone[1];
            scenario.onActivity(phone->{
                previous[0]=phone;
                // All 81 sequences of four taps across Files, Devices and Sync.
                for (int sequence=0;sequence<81;sequence++) {
                    int choices=sequence;
                    for (int tap=0;tap<4;tap++,choices/=3) {
                        int selected=choices%3;
                        assertTrue(phone.tabs[selected].performClick());
                        for (int i=0;i<3;i++) {
                            assertEquals(i==selected,phone.sections[i].getVisibility()==android.view.View.VISIBLE);
                            assertEquals(i==selected,phone.tabs[i].isSelected());
                            assertEquals(phone.getColor(i==selected?R.color.on_selection:R.color.ink),
                                phone.tabs[i].getCurrentTextColor());
                        }
                    }
                }
            });
            scenario.recreate();
            InstrumentationRegistry.getInstrumentation().runOnMainSync(()->
                    previous[0].showWhenAlive(()->fail("A stale activity tried to open a dialog")));
            scenario.onActivity(phone -> {
                assertNotNull(phone.status);
                assertEquals(2,phone.section);
            });
        }
    }

    @Test public void scanButtonOpensCameraActivityAndReturns() {
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        var context = instrumentation.getTargetContext();
        if (context.checkSelfPermission(android.Manifest.permission.CAMERA)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            instrumentation.getUiAutomation().grantRuntimePermission(
                    context.getPackageName(), android.Manifest.permission.CAMERA);
        }
        var monitor = instrumentation.addMonitor(
                com.journeyapps.barcodescanner.CaptureActivity.class.getName(), null, false);
        try (ActivityScenario<Phone> scenario = ActivityScenario.launch(Phone.class)) {
            scenario.onActivity(phone -> {
                phone.section(1);
                var buttons = new java.util.ArrayList<android.view.View>();
                phone.getWindow().getDecorView().findViewsWithText(
                        buttons, "Scan PC code", android.view.View.FIND_VIEWS_WITH_TEXT);
                assertEquals(1, buttons.size());
                assertTrue(buttons.get(0).performClick());
            });
            var scanner = instrumentation.waitForMonitorWithTimeout(monitor, 10000);
            assertNotNull("Scanner did not start", scanner);
            instrumentation.waitForIdleSync();
            instrumentation.runOnMainSync(() -> {
                assertFalse(scanner.isFinishing());
                scanner.finish();
            });
            scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED);
            scenario.onActivity(phone -> assertFalse(phone.isFinishing()));
        } finally {
            instrumentation.removeMonitor(monitor);
        }
    }

    @Test public void transferMatrix() throws Exception {
        var args=InstrumentationRegistry.getArguments();
        Path root=InstrumentationRegistry.getInstrumentation().getTargetContext().getCacheDir().toPath();
        TransferMatrix.run(Files.createTempDirectory(root,"matrix"),49495,
                args.getString("testPin"),args.getString("testKey"));
    }

    // Supply an isolated PC fixture through adb reverse. Never use a real user's inbox.
    @Test public void directModeEndsWithoutChangingSavedConnection() {
        var context=InstrumentationRegistry.getInstrumentation().getTargetContext();
        var prefs=context.getSharedPreferences("isolated-direct",0);
        for(boolean callback:new boolean[]{false,true}) {
            prefs.edit().clear().putBoolean("callback",callback).putString("key","saved")
                .putString("directGroup","DIRECT-test").putString("directInterface","missing-test")
                .putBoolean("directAuto",true).apply();
            assertTrue(Routes.pcConnects(prefs));
            assertThrows(IOException.class,()->Routes.connect(context,prefs,new String[]{"127.0.0.1","invalid"}));
            Routes.clearGroup(prefs);
            assertEquals(callback,Routes.pcConnects(prefs));
            assertFalse(prefs.contains("directInterface"));
            assertFalse(prefs.contains("directGroup"));
            assertEquals("saved",prefs.getString("key",""));
        }
    }

    @Test public void pcConnectsWithPinnedTls() throws Exception {
        var args=InstrumentationRegistry.getArguments();
        String pin=args.getString("testPin"), invite=args.getString("testInvite");
        assertNotNull(invite);
        var context=InstrumentationRegistry.getInstrumentation().getTargetContext();
        var prefs=context.getSharedPreferences("isolated-callback",0);
        assertTrue(prefs.edit().clear().commit());
        try(ActivityScenario<Phone> scenario=ActivityScenario.launch(Phone.class)) {
            scenario.onActivity(phone->{
                phone.prefs=prefs;
                phone.pair("127.0.0.1|"+pin+"|"+invite+"|callback");
            });
            for(int i=0;i<160 && !prefs.contains("key");i++) Thread.sleep(100);
            scenario.onActivity(phone->phone.prefs=context.getSharedPreferences(Transfers.PREF,0));
            assertTrue("PC initiated pairing failed",prefs.getBoolean("callback",false));
        }
        String[] pc=prefs.getString("key","").split("[|]");
        assertEquals(3,pc.length);
        String key=pc[2];
        for (int n=0;n<2;n++) {
            try (var socket=Routes.connect(context,prefs,pc); Link l=new Link(socket)) {
                l.login(key,"get");
                String name=args.getString("testFolder")+"/service.txt";
                l.out.writeUTF(name);
                l.out.flush();
                Path dir=Files.createTempDirectory(context.getCacheDir().toPath(),"pc-connects");
                Path copy=l.receive(dir,(p,size)->name.equals(p),Transfer.SILENT);
                assertArrayEquals("verified service download".getBytes(),Files.readAllBytes(copy));
            }
        }
    }

    @Test public void encryptedRoundTrip() throws Exception {
        var args=InstrumentationRegistry.getArguments();
        String pin=args.getString("testPin"), key=args.getString("testKey");
        org.junit.Assume.assumeTrue(pin!=null && key!=null);
        Path dir=Files.createTempDirectory(InstrumentationRegistry.getInstrumentation()
                .getTargetContext().getCacheDir().toPath(),"roundtrip");
        Path source=dir.resolve("original");
        writeSample(source);
        try(var socket=Link.dial("127.0.0.1",49495,pin); Link l=new Link(socket)) {
            l.login(key,"send");
            l.send(source,"sample",Transfer.SILENT);
        }
        try(var socket=Link.dial("127.0.0.1",49495,pin); Link l=new Link(socket)) {
            l.login(key,"get");
            l.out.writeUTF("sample");
            l.out.flush();
            Path received=l.receive(dir,(n,s)->n.equals("sample"),Transfer.SILENT);
            assertSample(received);
        }
        assertSample(source);
    }

    @Test public void migrateLegacyQueueOnlyOnce() throws Exception {
        var context=InstrumentationRegistry.getInstrumentation().getTargetContext();
        String name="migration-"+java.util.UUID.randomUUID();
        var prefs=context.getSharedPreferences(name,0);
        prefs.edit().putString("queue","[{id:'legacy',name:'file'}]").commit();
        try {
            try(Jobs jobs=new Jobs(context,name,name)) {
                assertEquals("file",jobs.list(1).getJSONObject(0).getString("name"));
                jobs.remove("legacy");
            }
            try(Jobs jobs=new Jobs(context,name,name)) { assertTrue(jobs.empty()); }
        } finally {
            context.deleteDatabase(name);
            context.deleteSharedPreferences(name);
        }
    }
    @Test public void queueRollbackAndPrioritySurviveReopen() throws Exception {
        Jobs jobs=Jobs.of(InstrumentationRegistry.getInstrumentation().getTargetContext());
        jobs.clear();
        try {
            jobs.append(new org.json.JSONArray("[{id:'a'},{id:'b'}]"),false);
            assertThrows(android.database.sqlite.SQLiteException.class,
                ()->jobs.append(new org.json.JSONArray("[{id:'c'},{id:'a'}]"),false));
            jobs.first("b");
            jobs.close();
            assertEquals(2,jobs.list(5).length());
            assertEquals("b",jobs.list(1).getJSONObject(0).getString("id"));
        } finally { jobs.clear(); }
    }

    @Test public void foregroundQueueAndResume() throws Exception {
        var args=InstrumentationRegistry.getArguments();
        String pin=args.getString("testPin"), key=args.getString("testKey");
        org.junit.Assume.assumeTrue(pin!=null && key!=null);
        var context=InstrumentationRegistry.getInstrumentation().getTargetContext();
        var prefs=context.getSharedPreferences(Transfers.PREF,0);
        String folder=args.getString("testFolder");
        String queue="[{\"id\":\"1\",\"name\":\""+folder+"/service.txt\",\"mode\":\"get\"},"+
                "{\"id\":\"2\",\"name\":\""+folder+"/other.txt\",\"mode\":\"get\"}]";
        assertTrue(prefs.edit().putString("key","127.0.0.1|"+pin+"|"+key)
                .commit());
        Jobs jobs=Jobs.of(context);
        jobs.clear();
        jobs.append(new org.json.JSONArray(queue),false);
        Transfers.pause(prefs);
        assertEquals(2,jobs.list(3).length());
        try (ActivityScenario<Phone> scenario = ActivityScenario.launch(Phone.class)) {
            scenario.onActivity(Phone::resumeQueue);
            for(int i=0;i<150 && !jobs.empty();i++) Thread.sleep(100);
            assertEquals(prefs.getString("status",""),0,jobs.list(1).length());
            assertArrayEquals("verified service download".getBytes(),Files.readAllBytes(
                    context.getFilesDir().toPath().resolve("Inbox/"+folder+"/other.txt")));
            assertArrayEquals("verified service download".getBytes(),Files.readAllBytes(
                    context.getFilesDir().toPath().resolve("Inbox/"+folder+"/service.txt")));
        }
    }

    @Test public void exportKeepsSourceAndDoesNotOverwrite() throws Exception {
        var context=InstrumentationRegistry.getInstrumentation().getTargetContext();
        Path root=Files.createTempDirectory(context.getCacheDir().toPath(),"export");
        String folder=java.util.UUID.randomUUID().toString();
        Transfer.directory(root,folder);
        Path file=root.resolve(folder+"/sample.txt");
        Files.write(file,new byte[]{42});
        try(ActivityScenario<Phone> scenario=ActivityScenario.launch(Phone.class)) {
            java.util.concurrent.atomic.AtomicReference<Phone> activity=new java.util.concurrent.atomic.AtomicReference<>();
            scenario.onActivity(activity::set);
            assertTrue(activity.get().export(root,file));
            assertTrue(activity.get().export(root,file));
            assertArrayEquals(new byte[]{42},Files.readAllBytes(file));
            try(var cursor=context.getContentResolver().query(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    new String[]{"_id"},"relative_path=?",new String[]{"Download/TransFur/"+folder+"/"},null)) {
                assertNotNull(cursor);
                assertEquals(2,cursor.getCount());
            }
        }
    }
    @Test public void receiveOnAndroidFilesystem() throws Exception {
        Path inbox = Files.createTempDirectory(InstrumentationRegistry.getInstrumentation()
                .getTargetContext().getCacheDir().toPath(),"receive");
        byte[] bytes = new byte[]{7,8,9};
        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        DataOutputStream wire = new DataOutputStream(raw);
        wire.writeUTF("nested/sample");
        wire.writeLong(bytes.length);
        wire.write(Transfer.sha().digest(bytes));
        wire.write(Transfer.sha().digest(bytes));
        wire.writeInt(0);
        wire.write(bytes);
        Path target = Transfer.receive(inbox,new DataInputStream(new ByteArrayInputStream(raw.toByteArray())),
            new DataOutputStream(new ByteArrayOutputStream()),(n,s)->true,Transfer.SILENT);
        assertArrayEquals(bytes,Files.readAllBytes(target));
        Path competing=Files.createTempFile(inbox,"second",".part");
        Files.write(competing,new byte[]{88});
        try {
            Transfer.publish(competing,target);
            fail("Must not replace an existing file");
        } catch(FileAlreadyExistsException expected) {
            assertArrayEquals(bytes,Files.readAllBytes(target));
            assertArrayEquals(new byte[]{88},Files.readAllBytes(competing));
        }
    }
}
