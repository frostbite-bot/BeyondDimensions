package com.wintercogs.resourceflow.automation;

import java.util.*;
import java.util.function.LongUnaryOperator;

/** Executable decision table, not part of the API or a Minecraft capability adapter. */
final class LogisticsContractProbe {
    record Locator(String provider,String payload) {}
    record Handle(String owner,int incarnation,boolean durable) {}
    enum State { REQUESTED, OWNED, RECOVER, COMPLETE, CANCELLED, INDETERMINATE }
    enum Availability { OK, UNLOADED, DENIED, MISSING }
    record Resolution(Availability availability,Handle handle) {}
    interface Provider { Resolution resolve(String payload, String actor); }
    static final class Registry {
        final Map<String,Provider> map=new HashMap<>();
        void add(String id, Provider p){if(map.putIfAbsent(id,p)!=null)throw new IllegalArgumentException(id);}
        Resolution resolve(Locator loc,String actor){
            Provider p=map.get(loc.provider);
            return p==null ? new Resolution(Availability.MISSING,null) : p.resolve(loc.payload,actor);
        }
    }
    // All fields model one specific resource line; no equality test is based on its display name.
    static final class Job {
        State state=State.REQUESTED;long held,accepted,returned;Handle bound;
        boolean acquire(String sourceOwner,Resolution target,long n) {
            if(state!=State.REQUESTED||n<=0||target.availability!=Availability.OK) return false;
            Handle h=target.handle;
            if(h==null||h.owner==null||h.owner.equals(sourceOwner)) return false;
            held=n;bound=h;state=State.OWNED;return true;
        }
        void dispatch(Resolution target,boolean sameSession,LongUnaryOperator sink) {
            if(state!=State.OWNED)return;
            if(target.availability==Availability.UNLOADED)return; // no chunk loads or callback
            if(target.availability!=Availability.OK || !bound.equals(target.handle)||!sameSession&&!bound.durable){
                state=State.RECOVER;return;
            }
            try{
                long n=sink.applyAsLong(held);
                if(n<0||n>held)throw new IllegalStateException("invalid receipt");
                held-=n;accepted+=n;if(held==0)state=State.COMPLETE;
            }catch(RuntimeException e){state=State.INDETERMINATE;} // deliberately no automatic payout/retry
        }
        void cancel(){if(state==State.REQUESTED)state=State.CANCELLED;else if(state==State.OWNED)state=State.RECOVER;}
        void recover(long room){
            if(state!=State.RECOVER)return;
            long n=Math.min(Math.max(0,room),held);returned+=n;held-=n;if(held==0)state=State.CANCELLED;
        }
    }
    static void check(boolean b){if(!b)throw new AssertionError("logistics contract");}
    static void verify(){
        Registry r=new Registry();var ref=new Locator("example:buffer","west");
        var h=new Handle("same-ledger",3,false);var ok=new Resolution(Availability.OK,h);
        var denied=new Resolution(Availability.DENIED,null);
        r.add(ref.provider,(p,a)-> "owner".equals(a)?ok:denied);
        try{r.add(ref.provider,(p,a)->ok);throw new AssertionError();}catch(IllegalArgumentException expected){}
        check(r.resolve(ref,"stranger").availability==Availability.DENIED);
        check(r.resolve(new Locator("absent:kind","not-gone-data"),"owner").availability==Availability.MISSING);
        var j=new Job();check(!j.acquire("same-ledger",ok,8));
        var unloaded=new Resolution(Availability.UNLOADED,null);check(!j.acquire("src",unloaded,8));check(j.held==0);
        check(!j.acquire("src",denied,8));check(j.acquire("src",ok,8));
        j.dispatch(unloaded,true,x->{throw new AssertionError("touched unloaded sink");});
        j.dispatch(ok,true,x->3);check(j.held==5&&j.accepted==3);
        j.dispatch(new Resolution(Availability.OK,new Handle("same-ledger",4,false)),true,x->{throw new AssertionError("rebound");});
        j.recover(0);check(j.held==5&&j.state==State.RECOVER);
        j.recover(3);j.recover(10);check(j.state==State.CANCELLED&&j.returned==5&&j.accepted==3);
        var reload=new Job();reload.acquire("src",ok,3);
        reload.dispatch(ok,false,x->{throw new AssertionError("volatile binding survived restart");});check(reload.state==State.RECOVER);
        var durable=new Resolution(Availability.OK,new Handle("durable-id",11,true));var resume=new Job();resume.acquire("src",durable,3);
        resume.dispatch(durable,false,x->x);check(resume.state==State.COMPLETE&&resume.accepted==3);
        var revoked=new Job();revoked.acquire("src",ok,3);revoked.dispatch(denied,true,x->{throw new AssertionError("revoked");});
        check(revoked.state==State.RECOVER);
        var uncertain=new Job();uncertain.acquire("src",ok,3);
        uncertain.dispatch(ok,true,x->{throw new RuntimeException("unknown whether foreign write reached storage");});
        uncertain.cancel();uncertain.recover(3);uncertain.dispatch(ok,true,x->{throw new AssertionError("uncertain write replay");});
        check(uncertain.state==State.INDETERMINATE && uncertain.returned==0);
        var invalid=new Job();invalid.acquire("src",ok,3);invalid.dispatch(ok,true,x->4);check(invalid.state==State.INDETERMINATE);
    }
}
