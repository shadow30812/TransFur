package app.transfur;

import java.io.*;
import java.util.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class WifiDirectTest {
    static class Fake implements WifiDirect.Commands {
        final String original=UUID.randomUUID().toString();
        String active=original, created;
        boolean fail, failDelete;
        String dhcp="address = 192.168.49.50 | dhcp_server_identifier = 192.168.49.1 | lease = 3600";
        List<String> calls=new ArrayList<>();
        public String run(char[] password,String... args) throws IOException {
            String line=String.join(" ",args);
            calls.add(line);
            assertFalse(line.contains("secret12"));
            if(line.contains("DEVICE,TYPE")) return "eth0:ethernet\nwlan0:wifi\np2p-dev-wlan0:wifi-p2p";
            if(line.contains("SSID")) return "Home\nDIRECT-phone\nDIRECT-phone\nGuest\nDIRECT-abc";
            if(line.contains("GENERAL.CON-UUID")) return active;
            if(line.contains("DHCP4.OPTION")) return dhcp;
            if(line.contains("IP4.ADDRESS")) return "192.168.49.50/24";
            if(line.startsWith("connection add")) {
                assertTrue(line.contains("save no"));
                assertTrue(line.contains("ipv4.never-default yes"));
                assertTrue(line.contains("wifi-sec.psk-flags 2"));
                created=args[Arrays.asList(args).indexOf("connection.uuid")+1];
            } else if(line.startsWith("connection up uuid "+created)) {
                assertArrayEquals("secret12".toCharArray(),password);
                active=created;
                if(fail) throw new IOException("Connection failed");
            } else if(line.startsWith("connection delete")) {
                if(failDelete) throw new IOException("Busy");
                assertEquals("connection delete uuid "+created,line);
                if(active.equals(created)) active="--";
            } else if(line.startsWith("connection up uuid "+original)) active=original;
            else fail("Unexpected command "+line);
            return "";
        }
    }

    @Test public void temporaryGroupRestoresNetworkOnSuccessAndFailure() throws Exception {
        for(boolean fail:new boolean[]{false,true}) {
            Fake nm=new Fake();
            nm.fail=fail;
            WifiDirect wifi=WifiDirect.adapter(nm);
            assertEquals("wlan0",wifi.device);
            assertArrayEquals(new String[]{"DIRECT-abc","DIRECT-phone"},wifi.groups());
            char[] secret="secret12".toCharArray();
            if(fail) assertThrows(IOException.class,()->wifi.join("DIRECT-phone",secret));
            else assertEquals("192.168.49.50",wifi.join("DIRECT-phone",secret));
            assertArrayEquals(new char[8],secret);
            wifi.leave();
            assertEquals(nm.original,nm.active);
            assertEquals(1,nm.calls.stream().filter(s->s.startsWith("connection delete")).count());
        }
    }

    @Test public void detectOnlyPrivateGroupOwnerAndRetryCleanup() throws Exception {
        Fake nm=new Fake();
        WifiDirect wifi=WifiDirect.adapter(nm);
        wifi.join("DIRECT-test","secret12".toCharArray());
        assertEquals("192.168.49.1",wifi.groupOwner().getHostAddress());
        nm.dhcp="lease = 3600\ndhcp_server_identifier = 10.1.2.3";
        assertEquals("10.1.2.3",wifi.groupOwner().getHostAddress());
        for(String options:new String[]{"","dhcp_server_identifier = 8.8.8.8","routers = 10.0.0.1"}) {
            nm.dhcp=options;
            assertThrows(IOException.class,wifi::groupOwner);
        }
        nm.failDelete=true;
        assertThrows(IOException.class,wifi::leave);
        assertTrue(wifi.needsCleanup());
        nm.failDelete=false;
        wifi.leave();
        assertFalse(wifi.needsCleanup());
        assertEquals(nm.original,nm.active);
    }

    @Test public void leaveRespectsUserSwitchingNetworks() throws Exception {
        Fake nm=new Fake();
        WifiDirect wifi=WifiDirect.adapter(nm);
        wifi.join("DIRECT-test","secret12".toCharArray());
        nm.active="different";
        wifi.leave();
        assertEquals("different",nm.active);
    }

    @Test public void rejectBadInputBeforeNetworkChange() throws Exception {
        Fake nm=new Fake();
        WifiDirect wifi=WifiDirect.adapter(nm);
        for(String invalid:new String[]{"Home","DIRECT-abc\nfoo"})
            assertThrows(IOException.class,()->wifi.join(invalid,"secret12".toCharArray()));
        for(String invalid:new String[]{"short","secret12\nother"})
            assertThrows(IOException.class,()->wifi.join("DIRECT-test",invalid.toCharArray()));
        assertNull(nm.created);
        for(String invalid:new String[]{"localhost","127.0.0.1","8.8.8.8","::1","192.168.1.256"})
            assertThrows(IOException.class,()->Desktop.phoneAddress(invalid));
    }
}
