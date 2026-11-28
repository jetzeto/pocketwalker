// SPDX-License-Identifier: GPL-3.0-or-later
package org.jetzeto.pocketwalkerwear;
import android.net.Network;
import org.json.JSONObject;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Upstream PocketWalkerPeer/1 UDP presence and deterministic TCP pairing. */
final class AutoPeer implements AutoCloseable {
    private final DatagramSocket socket;
    private final android.net.wifi.WifiManager.MulticastLock wifiLock;
    private final Thread worker;
    private final PeerPairing pairing;
    private final List<InetAddress> broadcasts;
    private volatile boolean active=true;
    volatile String status="Searching for walkers...";
    AutoPeer(android.content.Context context,Network network,String id,List<InetAddress> broadcasts) throws Exception {
        pairing=new PeerPairing(id);this.broadcasts=broadcasts;
        wifiLock=context.getSystemService(android.net.wifi.WifiManager.class).createMulticastLock("walker-peer-discovery");
        wifiLock.setReferenceCounted(false);
        socket=new DatagramSocket(null);
        try{socket.setReuseAddress(true);socket.setBroadcast(true);network.bindSocket(socket);socket.bind(new InetSocketAddress(18082));socket.setSoTimeout(100);}
        catch(Exception error){socket.close();throw error;}
        try{
            wifiLock.acquire();
            Native.hostPeer(8081,""); // Reject incoming TCP until a partner is chosen.
            worker=new Thread(this::run,"walker-peer-discovery");worker.start();
        }catch(Exception error){socket.close();if(wifiLock.isHeld())wifiLock.release();throw error;}
    }
    private void apply(PeerPairing.Decision decision){
        if(decision==null)return;
        if(decision.reset){Native.hostPeer(8081,"");status="Searching for walkers...";}
        else {
            status="Pairing with walker...";
            if(decision.server)Native.hostPeer(8081,decision.peer.address);
            else Native.connect(decision.peer.address,decision.peer.port);
        }
    }
    private void announce() throws Exception {
        JSONObject json=new JSONObject();json.put("magic","PocketWalkerPeer/1");json.put("id",pairing.id);json.put("port",8081);json.put("state",pairing.state);json.put("target",pairing.target);
        byte[] data=json.toString().getBytes(StandardCharsets.UTF_8);
        for(InetAddress address:broadcasts)try{socket.send(new DatagramPacket(data,data.length,address,18082));}catch(java.io.IOException ignored){}
    }
    private void run(){
        long nextBroadcast=0;
        try{
            while(active){
                long now=android.os.SystemClock.elapsedRealtime();
                String previous=pairing.state;
                int transport=Native.status();
                if(transport==5){status="Cannot host: port 8081 in use";break;}
                apply(pairing.tick(now,transport));
                if(pairing.state.equals("busy"))status="Peer play connected";
                if(!previous.equals(pairing.state))nextBroadcast=0;
                if(now>=nextBroadcast){announce();nextBroadcast=now+500;}
                byte[] bytes=new byte[2049];DatagramPacket packet=new DatagramPacket(bytes,bytes.length);
                try{
                    socket.receive(packet);
                    if(packet.getLength()>2048 || !(packet.getAddress() instanceof Inet4Address) || packet.getAddress().isAnyLocalAddress() || packet.getAddress().isMulticastAddress())continue;
                    JSONObject json=new JSONObject(new String(packet.getData(),0,packet.getLength(),StandardCharsets.UTF_8));
                    if(!"PocketWalkerPeer/1".equals(json.optString("magic")))continue;
                    PeerPairing.Decision decision=pairing.receive(new PeerPairing.Peer(json.optString("id"),packet.getAddress().getHostAddress(),json.optInt("port",0),json.optString("state"),json.optString("target"),android.os.SystemClock.elapsedRealtime()),android.os.SystemClock.elapsedRealtime());
                    if(decision!=null){apply(decision);nextBroadcast=0;}
                }catch(SocketTimeoutException ignored){}catch(org.json.JSONException ignored){}
            }
        }catch(Exception error){if(active)status="Discovery stopped: "+error.getMessage();}
        finally{socket.close();if(wifiLock.isHeld())wifiLock.release();}
    }
    @Override public void close(){active=false;socket.close();worker.interrupt();boolean interrupted=false;while(worker.isAlive())try{worker.join();}catch(InterruptedException error){interrupted=true;}if(interrupted)Thread.currentThread().interrupt();}
}
