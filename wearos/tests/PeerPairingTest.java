// SPDX-License-Identifier: GPL-3.0-or-later
package org.jetzeto.pocketwalkerwear;
final class PeerPairingTest {
    static void check(boolean value,String message){if(!value)throw new AssertionError(message);}
    static PeerPairing.Peer peer(String id,String state,String target,long now){return new PeerPairing.Peer(id,"192.168.1.10",8081,state,target,now);}
    public static void main(String[] args){
        PeerPairing a=new PeerPairing("a"),b=new PeerPairing("b");
        a.receive(peer("b","available","",0),0);b.receive(peer("a","available","",0),0);
        check(a.tick(0,4)==null && b.tick(0,4)==null,"Wait for stable peer set");
        check(a.tick(1199,4)==null,"Settle delay respected");
        PeerPairing.Decision host=a.tick(1200,4),client=b.tick(1200,4);
        check(host.server && !client.server && host.peer.id.equals("b") && client.peer.id.equals("a"),"Same deterministic roles as upstream");
        a.tick(1300,2);b.tick(1300,2);check(a.state.equals("busy") && b.state.equals("busy"),"Connected peers advertise busy");
        check(a.tick(1400,4).reset && a.state.equals("available"),"Disconnect restarts discovery");
        PeerPairing late=new PeerPairing("c");
        check(late.receive(peer("b","pairing","c",0),0).server==false,"Directed pairing invitation accepted");
        check(late.tick(8000,4).reset,"Pairing timeout resets");
        PeerPairing third=new PeerPairing("c");third.receive(peer("a","available","",0),0);third.receive(peer("b","available","",0),0);third.tick(0,4);
        check(third.tick(1200,4)==null,"Third walker waits while first two pair");
        PeerPairing stale=new PeerPairing("a");stale.receive(peer("b","available","",0),0);stale.tick(0,4);
        check(stale.tick(2600,4)==null && stale.tick(4000,4)==null,"Stale peers expire");
        check(stale.receive(peer("a","pairing","a",4000),4000)==null,"Self ignored");
        check(stale.receive(new PeerPairing.Peer("b","127.0.0.1",0,"pairing","a",4000),4000)==null,"Invalid port ignored");
        check(stale.receive(peer("b","invalid","a",4000),4000)==null,"Invalid state ignored");
        PeerPairing busy=new PeerPairing("a");busy.receive(peer("b","busy","c",0),0);busy.tick(0,4);check(busy.tick(1200,4)==null,"Busy walker unavailable");
        System.out.println("PASS peer deterministic roles, directed invitations, settle/timeout/stale timers, busy/third-peer exclusion, reconnect, self and invalid input");
    }
}
