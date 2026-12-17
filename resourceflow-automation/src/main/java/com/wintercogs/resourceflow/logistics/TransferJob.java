package com.wintercogs.resourceflow.logistics;

import com.wintercogs.resourceflow.identity.ResourceCatalog;
import com.wintercogs.resourceflow.identity.ResourceCatalog.Envelope;
import com.wintercogs.resourceflow.identity.ResourceCatalog.Key;
import java.util.Objects;
import java.util.UUID;
import static com.wintercogs.resourceflow.logistics.LoadedPortDirectory.*;

/**
 * An experimental single-line consignment. Construct only from trusted, authorized server
 * commands or its own saved records; never deserialize a client-supplied balance/incarnation.
 * Each advance attempts at most one mutating port operation. An ordinary simulation is not a
 * reservation. An independently saved foreign inventory does not gain crash-atomicity here.
 */
public final class TransferJob {
    public enum Phase { REQUESTED, OWNED, RECOVERING, DELIVERED, CANCELLED, INDETERMINATE }
    public enum Uncertain { NONE, WITHDRAW, DELIVER, RECOVER }
    public enum Outcome { ACQUIRED, MOVED, BACKPRESSURE, WAIT_UNLOADED, PROVIDER_UNAVAILABLE,
        RESOURCE_UNAVAILABLE, FORBIDDEN, NO_DISTINCT_OWNERS, TARGET_CHANGED, RECOVERY_CHANGED, INVALID_SIMULATION, UNCERTAIN, TERMINAL }
    public record Snapshot(UUID id,String actor,Envelope resource,Address source,Address target,Address recovery,
                           long demand,Phase phase,long held,long delivered,long returned,long inDoubt,Uncertain uncertain,
                           Stamp sourceStamp,Stamp targetStamp,Stamp recoveryStamp) {
        public Snapshot {
            Objects.requireNonNull(id); Objects.requireNonNull(actor);Objects.requireNonNull(resource);
            Objects.requireNonNull(source);Objects.requireNonNull(target);Objects.requireNonNull(recovery);
            Objects.requireNonNull(phase);Objects.requireNonNull(uncertain);
            if(demand<=0 || held<0 || delivered<0 || returned<0 || inDoubt<0
                    || held>demand || delivered>demand-held || returned>demand-held-delivered
                    || inDoubt>demand-held-delivered-returned)throw new IllegalArgumentException("invalid balances");
            if((phase==Phase.INDETERMINATE)!=(uncertain!=Uncertain.NONE)
                    || (uncertain==Uncertain.NONE)!=(inDoubt==0))throw new IllegalArgumentException("invalid uncertainty");
            if((phase==Phase.OWNED || phase==Phase.RECOVERING) && (held==0 || sourceStamp==null || targetStamp==null))
                throw new IllegalArgumentException("unbound cargo");
            if(phase==Phase.REQUESTED && delivered>0 && (sourceStamp==null || targetStamp==null))
                throw new IllegalArgumentException("partly completed job lost its route identity");
            if(phase==Phase.DELIVERED && delivered!=demand)throw new IllegalArgumentException("unfinished delivery");
            if(phase==Phase.REQUESTED && (delivered==demand || returned!=0))throw new IllegalArgumentException("cannot request more");
            if((phase==Phase.REQUESTED||phase==Phase.CANCELLED||phase==Phase.DELIVERED||phase==Phase.INDETERMINATE)&&held!=0)
                throw new IllegalArgumentException("held goods outside custody");
        }
    }
    private final UUID id;
    private final String actor;
    private final Envelope resource;
    private final Address source,target,recovery;
    private final long demand;
    private Phase phase;private Uncertain uncertain;
    private long held,delivered,returned,inDoubt;
    private Stamp from,to,back;
    private boolean busy;
    public static TransferJob request(String trustedActor,Envelope key,Address from,Address to,Address recovery,long max) {
        return new TransferJob(new Snapshot(UUID.randomUUID(),trustedActor,key,from,to,recovery,max,Phase.REQUESTED,0,0,0,0,Uncertain.NONE,null,null,null));
    }
    /** A restored volatile binding is never silently used to continue a delivery. */
    public static TransferJob restore(Snapshot saved) {
        var j=new TransferJob(saved);
        if(j.phase==Phase.OWNED && (!j.from.durable() || !j.to.durable()))j.phase=Phase.RECOVERING;
        if(j.phase==Phase.REQUESTED && j.delivered>0 && (!j.from.durable() || !j.to.durable()))j.phase=Phase.CANCELLED;
        // Generic recovery is not a permission to redirect to a new object at the same address.
        if(j.back!=null && !j.back.durable())j.back=null;
        return j;
    }
    private TransferJob(Snapshot s) {
        id=s.id;actor=s.actor;resource=s.resource;source=s.source;target=s.target;recovery=s.recovery;
        demand=s.demand;phase=s.phase;held=s.held;delivered=s.delivered;returned=s.returned;inDoubt=s.inDoubt;
        uncertain=s.uncertain;from=s.sourceStamp;to=s.targetStamp;back=s.recoveryStamp;
    }
    public Snapshot snapshot() {
        requireIdle();
        return new Snapshot(id,actor,resource,source,target,recovery,demand,phase,held,delivered,returned,inDoubt,uncertain,from,to,back);
    }
    public void cancel() {
        requireIdle();if(phase==Phase.REQUESTED)phase=Phase.CANCELLED;else if(phase==Phase.OWNED)phase=Phase.RECOVERING;
    }
    private void requireIdle() { if(busy)throw new IllegalStateException("transfer already executing"); }
    public Outcome advance(ResourceCatalog catalog,LoadedPortDirectory directory) {
        requireIdle();busy=true;
        try {
            if(phase==Phase.INDETERMINATE)return Outcome.UNCERTAIN;
            if(phase==Phase.CANCELLED || phase==Phase.DELIVERED)return Outcome.TERMINAL;
            if(!(catalog.inspect(resource) instanceof ResourceCatalog.Known known))return Outcome.RESOURCE_UNAVAILABLE;
            Key key=known.key();
            if(phase==Phase.RECOVERING) {
                Resolution r=directory.resolve(actor,recovery,Action.RECOVER);
                Outcome unavailable=unavailable(r);if(unavailable!=null)return unavailable;
                if(back==null || !back.equals(r.live().stamp()))return Outcome.RECOVERY_CHANGED;
                return write(r.live(),key,true);
            }
            Resolution s=directory.resolve(actor,source,Action.WITHDRAW);
            Resolution t=directory.resolve(actor,target,Action.DELIVER);
            Outcome se=unavailable(s),te=unavailable(t);
            if(se!=null||te!=null) {
                if(phase==Phase.OWNED && (s.status()==Status.DENIED||t.status()==Status.DENIED
                        ||s.status()==Status.PROVIDER_UNAVAILABLE||t.status()==Status.PROVIDER_UNAVAILABLE))phase=Phase.RECOVERING;
                return se!=null ? se : te;
            }
            Stamp a=s.live().stamp(),b=t.live().stamp();
            if(a.owner()==null || b.owner()==null || a.owner().equals(b.owner())) {
                if(phase==Phase.OWNED)phase=Phase.RECOVERING;
                return Outcome.NO_DISTINCT_OWNERS;
            }
            if(from!=null && (!a.equals(from)||!b.equals(to))) {
                phase=held==0 ? Phase.CANCELLED : Phase.RECOVERING;
                return Outcome.TARGET_CHANGED;
            }
            if(phase==Phase.REQUESTED) {
                Resolution r=directory.resolve(actor,recovery,Action.RECOVER);
                Outcome re=unavailable(r); if(re!=null)return re;
                if(r.live().stamp().owner()==null)return Outcome.NO_DISTINCT_OWNERS;
                if(from!=null && (back==null || !back.equals(r.live().stamp())))return Outcome.RECOVERY_CHANGED;
                // Refuse known backpressure before withdrawing. Simulation is only an upper bound;
                // we still keep any remainder from the real operation in the owner-held job.
                long next=demand-delivered;
                try { next=bounded(t.live().port().insert(key,next,true),next); }
                catch(RuntimeException failure){return Outcome.INVALID_SIMULATION;}
                if(next==0)return Outcome.BACKPRESSURE;
                long got;
                try { got=bounded(s.live().port().extract(key,next,false),next); }
                catch(RuntimeException e){from=a;to=b;back=r.live().stamp();return quarantine(Uncertain.WITHDRAW,next);}
                if(got>0){from=a;to=b;back=r.live().stamp();}
                if(got==0)return Outcome.BACKPRESSURE;
                held=got;phase=Phase.OWNED;return Outcome.ACQUIRED;
            }
            return write(t.live(),key,false);
        } finally { busy=false; }
    }
    private static Outcome unavailable(Resolution r) {
        return switch(r.status()){
            case READY -> null; case UNLOADED -> Outcome.WAIT_UNLOADED;
            case DENIED -> Outcome.FORBIDDEN;case PROVIDER_UNAVAILABLE -> Outcome.PROVIDER_UNAVAILABLE;
        };
    }
    private Outcome write(Binding b,Key k,boolean back) {
        long n;
        try { n=bounded(b.port().insert(k,held,false),held); }
        catch(RuntimeException e){return quarantine(back?Uncertain.RECOVER:Uncertain.DELIVER,held);}
        if(n==0)return Outcome.BACKPRESSURE;
        held-=n;
        if(back)returned+=n;else delivered+=n;
        if(held==0)phase=back?Phase.CANCELLED:delivered==demand?Phase.DELIVERED:Phase.REQUESTED;
        return Outcome.MOVED;
    }
    private static long bounded(long n,long max) {
        if(n<0||n>max)throw new IllegalStateException("impossible receipt");
        return n;
    }
    private Outcome quarantine(Uncertain cause,long exposed){
        uncertain=cause;inDoubt=exposed;held=0;phase=Phase.INDETERMINATE;return Outcome.UNCERTAIN;
    }
}
