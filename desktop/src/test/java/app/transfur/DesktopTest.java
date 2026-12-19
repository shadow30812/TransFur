package app.transfur;

import org.junit.*;
import org.junit.rules.TemporaryFolder;
import java.awt.*;
import java.nio.file.*;
import javax.swing.*;
import static org.junit.Assert.*;

public class DesktopTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();

    @Test public void openOffscreenWithPrivateInbox() throws Exception {
        Assume.assumeFalse(GraphicsEnvironment.isHeadless());
        Path home=temp.newFolder().toPath().resolve("private");
        SwingUtilities.invokeAndWait(()->{
            Desktop desktop=new Desktop(home);
            try {
                desktop.open(true);
                assertTrue(desktop.window.isDisplayable());
                assertEquals("TransFur",desktop.window.getTitle());
                assertEquals(256,desktop.icon.getWidth(null));
                assertTrue(desktop.host.listener.getInetAddress().isLoopbackAddress());
                assertTrue(Files.isDirectory(desktop.host.inbox));
            } catch(Exception e) { throw new AssertionError(e); }
            finally {
                desktop.window.dispose();
                if (desktop.host!=null) try { desktop.host.close(); }
                catch(Exception e) { throw new AssertionError(e); }
            }
        });
    }
}
