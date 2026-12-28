package dev.rive.common;

import java.net.InetAddress;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AddressRangesTest {
    @Test void overlapsAndAddressFamilies() {
        var ranges=new AddressRanges(List.of("192.0.2.0/24","192.0.2.128/30","2001:db8::/32","::1/128"));
        for (String value:List.of("192.0.2.0","192.0.2.255","2001:db8::9","::1"))
            assertTrue(ranges.contains(InetAddress.ofLiteral(value)));
        for (String value:List.of("192.0.3.0","2001:db9::1","0.0.0.1"))
            assertFalse(ranges.contains(InetAddress.ofLiteral(value)));
        assertTrue(new AddressRanges(List.of("0.0.0.0/0")).contains(InetAddress.ofLiteral("255.255.255.255")));
    }
    @Test void rejectsNonNetworksAndNames() {
        for (String invalid:List.of("example.org/24","127.0.0.1/8","1.2.3.4/33","::/129","127.1/16","::1%eth0/128"))
            assertThrows(IllegalArgumentException.class,()->new AddressRanges(List.of(invalid)));
    }
}
