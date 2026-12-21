package app.transfur;

import java.net.*;
import java.nio.file.*;
import java.util.concurrent.TimeUnit;

/** Test-only host. Exposes generated test files on the PC loopback interface. */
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
            var cases=TransferMatrix.cases();
            cases.keySet().forEach(name -> host.offers.put(name,host.inbox.resolve(name)));
            host.start((name,size)->(name.equals("sample") && size==Transfer.BLOCK+123)
                            || (cases.containsKey(name) && cases.get(name)==size),
                    Transfer.SILENT,System.err::println);
            if (args.length>1) host.connectTo(InetAddress.getByName("127.0.0.1"),Integer.parseInt(args[1]));
            Files.writeString(Path.of(args[0]),host.fingerprint+" "+host.pairings.add("emulator")+" "+prefix+" "+host.pairings.invite()+"\n",
                    StandardOpenOption.CREATE_NEW);
            TimeUnit.MINUTES.sleep(12);
        }
    }
}
