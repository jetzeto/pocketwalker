// SPDX-License-Identifier: GPL-3.0-or-later
package org.jetzeto.pocketwalkerwear;

import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.net.SocketFactory;

/** Bounded, user-initiated TCP discovery, compatible with existing melonDS IR servers. */
final class LanDiscovery implements AutoCloseable {
    private final AtomicBoolean cancelled=new AtomicBoolean();
    private final Set<Socket> sockets=ConcurrentHashMap.newKeySet();
    private final ExecutorService workers=Executors.newFixedThreadPool(8);
    static List<InetAddress> candidates(byte[] address,int prefix,String preferred) throws Exception {
        if(address.length!=4 || prefix<1 || prefix>30)throw new IllegalArgumentException("No usable Wi-Fi IPv4 subnet");
        long own=0;for(byte octet:address)own=(own<<8)|(octet&255);
        // Cap work to at most 254 peers on large networks instead of scanning an entire site.
        int effective=Math.max(prefix,24);
        long mask=(0xffffffffL<<(32-effective))&0xffffffffL,start=own&mask,end=start|(~mask&0xffffffffL);
        LinkedHashSet<InetAddress> result=new LinkedHashSet<>();
        if(preferred!=null && preferred.matches("(?:[0-9]{1,3}\\.){3}[0-9]{1,3}")) {
            String[] parts=preferred.split("\\.");long saved=0;boolean valid=true;
            for(String part:parts){int value=Integer.parseInt(part);if(value>255)valid=false;saved=(saved<<8)|value;}
            if(valid && saved>start && saved<end && saved!=own)result.add(ip(saved));
        }
        for(long host=start+1;host<end;host++)if(host!=own)result.add(ip(host));
        return new ArrayList<>(result);
    }
    private static InetAddress ip(long value) throws Exception {return InetAddress.getByAddress(new byte[]{(byte)(value>>24),(byte)(value>>16),(byte)(value>>8),(byte)value});}
    List<String> find(List<InetAddress> candidates,int port,SocketFactory factory) throws Exception {
        if(port<1 || port>65535 || candidates.size()>254)throw new IllegalArgumentException("Invalid discovery range or port");
        CompletionService<String> completed=new ExecutorCompletionService<>(workers);
        for(InetAddress address:candidates) {
            completed.submit(()->{
                if(cancelled.get())return null;
                try(Socket socket=factory.createSocket()) {
                    sockets.add(socket);
                    try {if(cancelled.get())return null;socket.connect(new InetSocketAddress(address,port),300);return address.getHostAddress();}
                    finally{sockets.remove(socket);}
                } catch(Exception unavailable){return null;}
            });
        }
        List<String> found=new ArrayList<>();long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(15);
        for(int count=0;count<candidates.size() && !cancelled.get() && found.size()<8;count++) {
            long remaining=end-System.nanoTime();if(remaining<=0)break;
            Future<String> result=completed.poll(remaining,TimeUnit.NANOSECONDS);if(result==null)break;
            String host=result.get();if(host!=null)found.add(host);
        }
        return found;
    }
    @Override public void close(){cancelled.set(true);for(Socket socket:sockets)try{socket.close();}catch(Exception ignored){}workers.shutdownNow();}
}
