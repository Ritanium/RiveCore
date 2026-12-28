package dev.rive.common;

import java.math.BigInteger;
import java.net.InetAddress;
import java.util.*;

/** Immutable union of IPv4 and IPv6 CIDR ranges with logarithmic membership tests and no DNS. */
public final class AddressRanges {
    private final NavigableMap<BigInteger,BigInteger> ipv4=new TreeMap<>(),ipv6=new TreeMap<>();
    public AddressRanges(Collection<String> networks) {
        if (networks.size()>100000) throw invalid();
        for (var entry:networks) {
            String[] pair=entry.strip().split("/",-1);
            if (pair.length!=2 || !pair[0].matches("[0-9A-Fa-f:.]{2,45}") || !pair[1].matches("[0-9]{1,3}")) throw invalid();
            byte[] address=InetAddress.ofLiteral(pair[0]).getAddress();
            if (address.length==4 && !pair[0].matches("[0-9]{1,3}(\\.[0-9]{1,3}){3}")) throw invalid();
            int shift=8*address.length-Integer.parseInt(pair[1]);
            BigInteger start=new BigInteger(1,address);
            if (shift<0 || !start.equals(start.shiftRight(shift).shiftLeft(shift))) throw invalid();
            var end=start.add(BigInteger.ONE.shiftLeft(shift)).subtract(BigInteger.ONE);
            (address.length==4?ipv4:ipv6).merge(start,end,BigInteger::max);
        }
        union(ipv4);
        union(ipv6);
    }
    private static IllegalArgumentException invalid() {return new IllegalArgumentException("network range");}
    private static void union(NavigableMap<BigInteger,BigInteger> map) {
        var iterator=map.entrySet().iterator();
        Map.Entry<BigInteger,BigInteger> prior=null;
        while (iterator.hasNext()) {
            var next=iterator.next();
            if (prior!=null && prior.getValue().compareTo(next.getKey())>=0) {
                prior.setValue(prior.getValue().max(next.getValue()));
                iterator.remove();
            } else prior=next;
        }
    }
    public boolean empty() {return ipv4.isEmpty() && ipv6.isEmpty();}
    public boolean contains(InetAddress address) {
        byte[] bytes=address.getAddress();
        var point=new BigInteger(1,bytes);
        var range=(bytes.length==4?ipv4:ipv6).floorEntry(point);
        return range!=null && range.getValue().compareTo(point)>=0;
    }
}
