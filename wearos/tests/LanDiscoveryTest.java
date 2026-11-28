package org.jetzeto.pocketwalkerwear;
import java.net.*;
import java.util.*;
import javax.net.SocketFactory;
public class LanDiscoveryTest {
    static void require(boolean ok,String text){if(!ok)throw new AssertionError(text);}
    public static void main(String[] args) throws Exception {
        byte[] local={(byte)192,(byte)168,1,19};
        List<InetAddress> hosts=LanDiscovery.candidates(local,24,"192.168.1.70");
        require(hosts.size()==253,"Local /24 bounded");
        require(hosts.get(0).getHostAddress().equals("192.168.1.70"),"Saved peer first");
        for(InetAddress host:hosts) {
            String address=host.getHostAddress();
            require(!address.equals("192.168.1.19") && !address.endsWith(".0") && !address.endsWith(".255"),"Skip self/network/broadcast");
        }
        require(LanDiscovery.candidates(local,16,"10.0.0.5").size()==253,"Large subnet capped to local /24; unrelated saved address omitted");
        require(LanDiscovery.candidates(new byte[]{(byte)192,(byte)168,1,18},30,"").size()==1,"Small subnet respects prefix and excludes own host");
        try(ServerSocket server=new ServerSocket(0,1,InetAddress.getByName("127.0.0.1"));LanDiscovery search=new LanDiscovery()) {
            List<String> found=search.find(Collections.singletonList(InetAddress.getByName("127.0.0.1")),server.getLocalPort(),SocketFactory.getDefault());
            require(found.equals(Collections.singletonList("127.0.0.1")),"Live listener found");
            try(Socket probe=server.accept()){probe.setSoTimeout(1000);require(probe.getInputStream().read()==-1,"Probe sends no guest/protocol bytes");}
        }
        try(LanDiscovery search=new LanDiscovery()) {
            boolean rejected=false;try{search.find(hosts,0,SocketFactory.getDefault());}catch(IllegalArgumentException expected){rejected=true;}
            require(rejected,"Invalid port rejected");
        }
        System.out.println("PASS local subnet bounds, preferred address, self/broadcast exclusions, real TCP listener discovery and silent probe");
    }
}
