// SPDX-License-Identifier: GPL-3.0-or-later
package org.jetzeto.pocketwalkerwear;
import java.util.*;

/** State machine matching upstream PocketWalkerPeer/1; clock supplied for tests. */
final class PeerPairing {
    static final class Peer {
        final String id,address,state,target;final int port;final long seen;
        Peer(String id,String address,int port,String state,String target,long seen){this.id=id;this.address=address;this.port=port;this.state=state;this.target=target;this.seen=seen;}
    }
    static final class Decision {
        final boolean reset,server;final Peer peer;
        Decision(boolean reset,boolean server,Peer peer){this.reset=reset;this.server=server;this.peer=peer;}
    }
    final String id;
    String state="available",target="",stable="";
    long stableSince,deadline;
    private final Map<String,Peer> peers=new HashMap<>();
    PeerPairing(String id){if(id==null || id.isEmpty())throw new IllegalArgumentException("Missing peer identity");this.id=id;}
    Decision receive(Peer peer,long now){
        if(peer.id.isEmpty() || peer.id.equals(id) || peer.id.length()>128 || peer.target.length()>128 || peer.port<1 || peer.port>65535 || !Arrays.asList("available","pairing","busy").contains(peer.state))return null;
        if(peers.size()>=64 && !peers.containsKey(peer.id))return null;
        peers.put(peer.id,peer);
        if(state.equals("available") && peer.state.equals("pairing") && peer.target.equals(id))return begin(peer,now);
        return null;
    }
    private Decision begin(Peer peer,long now){state="pairing";target=peer.id;deadline=now+8000;return new Decision(false,id.compareTo(peer.id)<0,peer);}
    private Decision reset(){state="available";target="";stable="";peers.clear();return new Decision(true,true,null);}
    Decision tick(long now,int transport){
        peers.values().removeIf(peer->now-peer.seen>2500);
        if(state.equals("busy"))return transport==2?null:reset();
        if(state.equals("pairing")){
            if(transport==2){state="busy";return null;}
            return now>=deadline?reset():null;
        }
        List<String> ids=new ArrayList<>();ids.add(id);
        for(Peer peer:peers.values())if(peer.state.equals("available"))ids.add(peer.id);
        Collections.sort(ids);String set=String.join("|",ids);
        if(!set.equals(stable)){stable=set;stableSince=now;return null;}
        if(ids.size()<2 || now-stableSince<1200 || (!ids.get(0).equals(id) && !ids.get(1).equals(id)))return null;
        return begin(peers.get(ids.get(0).equals(id)?ids.get(1):ids.get(0)),now);
    }
}
