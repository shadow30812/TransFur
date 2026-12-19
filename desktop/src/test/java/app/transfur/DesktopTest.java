package app.transfur;

import org.junit.*;
import org.junit.rules.TemporaryFolder;
import java.awt.*;
import java.nio.file.*;
import javax.swing.*;
import static org.junit.Assert.*;

public class DesktopTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();

    private JButton pauseButton(Container root) {
        for (Component child : root.getComponents()) {
            if (child instanceof JButton b && "Pause".equals(b.getText())) return b;
            if (child instanceof Container c) {
                JButton found=pauseButton(c);
                if (found!=null) return found;
            }
        }
        return null;
    }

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
                JButton pause=pauseButton(desktop.window.getContentPane());
                assertNotNull(pause);
                JMenuItem sync=desktop.window.getJMenuBar().getMenu(2).getItem(0);
                // All 8-click sequences of pause/resume and sync on/off.
                for (int sequence=0;sequence<256;sequence++) {
                    boolean paused=false, enabled=false;
                    for (int bit=0;bit<8;bit++) {
                        if ((sequence & (1<<bit))==0) {
                            pause.doClick(0);
                            paused=!paused;
                        } else {
                            sync.doClick(0);
                            enabled=!enabled;
                        }
                        assertEquals(paused,desktop.host.paused);
                        assertEquals(paused?"Resume":"Pause",pause.getText());
                        assertEquals(enabled,desktop.host.syncEnabled);
                    }
                    if (paused) pause.doClick(0);
                    if (enabled) sync.doClick(0);
                }
            } catch(Exception e) { throw new AssertionError(e); }
            finally {
                desktop.window.dispose();
                if (desktop.host!=null) try { desktop.host.close(); }
                catch(Exception e) { throw new AssertionError(e); }
            }
        });
    }
}
