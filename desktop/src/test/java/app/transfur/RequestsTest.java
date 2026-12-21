package app.transfur;

import java.io.*;
import java.nio.file.*;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public class RequestsTest {
    @Rule public TemporaryFolder tmp=new TemporaryFolder();
    @Test public void preservesArgumentsWithoutShellEvaluation() throws Exception {
        Path root=tmp.newFolder().toPath();
        Path file=Files.writeString(root.resolve("hello 🦊 $(never)"),"only copy");
        Requests.enqueue(root,new String[]{"--send",file.toString()});
        try(var paths=Files.list(root.resolve("requests"))) {
            Path request=paths.findFirst().orElseThrow();
            assertArrayEquals(new File[]{file.toFile()},Requests.read(request));
            assertThrows(IOException.class,()->Requests.read(Files.createSymbolicLink(root.resolve("link"),request)));
        }
        assertEquals("only copy",Files.readString(file));
    }
}
