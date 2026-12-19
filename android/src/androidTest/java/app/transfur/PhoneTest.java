package app.transfur;

import androidx.test.core.app.ActivityScenario;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Test;
import java.io.*;
import java.nio.file.*;
import static org.junit.Assert.*;

public class PhoneTest {
    @Test public void launchAndRecreate() {
        try (ActivityScenario<Phone> scenario = ActivityScenario.launch(Phone.class)) {
            scenario.recreate();
            scenario.onActivity(phone -> assertNotNull(phone.status));
        }
    }

    // Supply an isolated PC fixture through adb reverse. Never use a real user's inbox.
    @Test public void encryptedRoundTrip() throws Exception {
        var args=InstrumentationRegistry.getArguments();
        String pin=args.getString("testPin"), key=args.getString("testKey");
        org.junit.Assume.assumeTrue(pin!=null && key!=null);
        Path dir=Files.createTempDirectory(InstrumentationRegistry.getInstrumentation()
                .getTargetContext().getCacheDir().toPath(),"roundtrip");
        byte[] bytes=new byte[Transfer.BLOCK+123];
        new java.util.Random(9).nextBytes(bytes);
        Path source=dir.resolve("original");
        Files.write(source,bytes);
        try(var socket=Link.dial("127.0.0.1",49495,pin); Link l=new Link(socket)) {
            l.login(key,"send");
            l.send(source,"sample",Transfer.SILENT);
        }
        try(var socket=Link.dial("127.0.0.1",49495,pin); Link l=new Link(socket)) {
            l.login(key,"get");
            l.out.writeUTF("sample");
            l.out.flush();
            Path received=l.receive(dir,(n,s)->n.equals("sample"),Transfer.SILENT);
            assertArrayEquals(bytes,Files.readAllBytes(received));
        }
        assertArrayEquals(bytes,Files.readAllBytes(source));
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
                .putString("queue",queue).commit());
        Transfers.pause(prefs);
        assertEquals(queue,prefs.getString("queue",""));
        try (ActivityScenario<Phone> scenario = ActivityScenario.launch(Phone.class)) {
            scenario.onActivity(Phone::resumeQueue);
            for(int i=0;i<150 && !"[]".equals(prefs.getString("queue",""));i++) Thread.sleep(100);
            assertEquals(prefs.getString("status",""),"[]",prefs.getString("queue",""));
            assertArrayEquals("verified service download".getBytes(),Files.readAllBytes(
                    context.getFilesDir().toPath().resolve("Inbox/"+folder+"/other.txt")));
            assertArrayEquals("verified service download".getBytes(),Files.readAllBytes(
                    context.getFilesDir().toPath().resolve("Inbox/"+folder+"/service.txt")));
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
