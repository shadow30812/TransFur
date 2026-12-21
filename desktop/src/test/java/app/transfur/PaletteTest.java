package app.transfur;

import com.formdev.flatlaf.*;
import java.awt.Color;
import javax.swing.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class PaletteTest {
    private static double linear(int channel) {
        double value=channel/255.0;
        return value<=0.04045 ? value/12.92 : Math.pow((value+0.055)/1.055,2.4);
    }

    private static double luminance(Color c) {
        return 0.2126*linear(c.getRed())+0.7152*linear(c.getGreen())+0.0722*linear(c.getBlue());
    }

    private static void readable(String name,Color text,Color surface) {
        assertNotNull(name,text);
        double a=luminance(text),b=luminance(surface);
        assertTrue(name,(Math.max(a,b)+0.05)/(Math.min(a,b)+0.05)>=4.5);
    }

    @Test public void bothThemesKeepTextReadable() throws Exception {
        SwingUtilities.invokeAndWait(()->{
            LookAndFeel original=UIManager.getLookAndFeel();
            String source="app.transfur.theme";
            FlatLaf.registerCustomDefaultsSource(source);
            try {
                for(FlatLaf theme:new FlatLaf[]{new FlatLightLaf(),new FlatDarkLaf()}) {
                    assertTrue(FlatLaf.setup(theme));
                    for(String key:new String[]{"Label.foreground","TransFur.brand","TransFur.highlight"})
                        readable(key,UIManager.getColor(key),UIManager.getColor("Panel.background"));
                    for(String key:new String[]{"List.selection","List.selectionInactive","ToggleButton.selected"})
                        readable(key,UIManager.getColor(key+"Foreground"),UIManager.getColor(key+"Background"));
                    for(String style:new String[]{"share","pair"}) {
                        JButton button=new JButton();
                        button.putClientProperty("FlatLaf.styleClass",style);
                        readable(style,button.getForeground(),button.getBackground());
                    }
                }
            } finally {
                FlatLaf.unregisterCustomDefaultsSource(source);
                try { UIManager.setLookAndFeel(original); }
                catch(UnsupportedLookAndFeelException e) { throw new AssertionError(e); }
            }
        });
    }
}
