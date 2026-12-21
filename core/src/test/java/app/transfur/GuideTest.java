package app.transfur;

import java.util.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class GuideTest {
    @Test public void shippedGuideCoversBothConnectionDirectionsAndRecovery() {
        var all=Guide.search("");
        assertTrue(all.size()>=18);
        Set<String> titles=new HashSet<>();
        for(var topic:all) {
            assertTrue(titles.add(topic.title));
            assertTrue(topic.body.length()>100);
        }
        for(String query:new String[]{"manual pairing","callback","49494","49496","wiFi direct",
            "Keep both","retry first","Download","Bluetooth","folder backup","Nautilus","clipboard","tray"})
            assertFalse(query,Guide.search(query).isEmpty());
        assertTrue(Guide.search("nonexistent-topic-4567").isEmpty());
    }
}
