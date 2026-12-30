package lab;

import java.util.Set;

final class LoopbackGuard {
    static boolean local(String address) {
        return address!=null && Set.of("127.0.0.1","::1","0:0:0:0:0:0:0:1").contains(address);
    }

    static boolean allowed(String host,int port) {
        return port>0 && port<=65535 && host!=null &&
            Set.of("127.0.0.1:"+port,"localhost:"+port,"[::1]:"+port).contains(host);
    }
}
