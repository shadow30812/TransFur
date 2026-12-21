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
                Dashboard dashboard=(Dashboard)java.util.Arrays.stream(desktop.window.getContentPane().getComponents())
                    .filter(Dashboard.class::isInstance).findFirst().orElseThrow();
                assertTrue("Help must be visible at default size",dashboard.helpButton.getVisibleRect().height>=dashboard.helpButton.getHeight());
                boolean[] shown={false},opened={false};
                var menu=desktop.trayMenu(()->shown[0]=true,pause,desktop.button("Inbox",()->opened[0]=true),dashboard);
                java.util.Map<String,MenuItem> choices=new java.util.HashMap<>();
                for(int i=0;i<menu.getItemCount();i++) choices.put(menu.getItem(i).getLabel(),menu.getItem(i));
                for(String label:new String[]{"Open TransFur","Share files","Open inbox","Pause","Pair phone","Help","Quit"})
                    assertTrue(label,choices.containsKey(label));
                for(String label:new String[]{"Open inbox","Help","Pause"})
                    choices.get(label).getActionListeners()[0].actionPerformed(null);
                assertTrue(opened[0] && shown[0] && dashboard.helpButton.isSelected());
                assertTrue(desktop.host.paused);
                assertEquals("Resume",choices.get("Pause").getLabel());
                pause.doClick(0);
                assertEquals("Pause",choices.get("Pause").getLabel());
                dashboard.help.search.setText("manual pairing");
                assertTrue(dashboard.help.article.getText().contains("|callback"));
                dashboard.help.search.setText("zz-no-match");
                assertTrue(dashboard.help.article.getText().contains("No matching topics"));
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
