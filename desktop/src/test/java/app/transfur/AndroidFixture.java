package app.transfur;

import java.net.*;
import java.nio.file.*;
import java.util.concurrent.TimeUnit;

/** Test-only host. Exposes a single generated fixture on the PC loopback interface. */
public class AndroidFixture {
    public static void main(String[] args) throws Exception {
        Path root=Files.createTempDirectory("transfur-fixture");
        try(Host host=new Host(root,InetAddress.getByName("127.0.0.1"),49495)) {
            Path serviceFile = root.resolve("fixture");
            Files.writeString(serviceFile,"verified service download");
            String prefix=java.util.UUID.randomUUID().toString();
            host.offers.put(prefix+"/service.txt",serviceFile);
            host.offers.put(prefix+"/other.txt",serviceFile);
            host.offers.put("sample",host.inbox.resolve("sample"));
            host.start((name,size)->name.equals("sample") && size==Transfer.BLOCK+123,
                    Transfer.SILENT,System.err::println);
            Files.writeString(Path.of(args[0]),host.fingerprint+" "+host.pairings.add("emulator")+" "+prefix+"\n",
                    StandardOpenOption.CREATE_NEW);
            TimeUnit.MINUTES.sleep(3);
        }
    }
}
