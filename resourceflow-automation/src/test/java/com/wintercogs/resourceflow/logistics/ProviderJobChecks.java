package com.wintercogs.resourceflow.logistics;

import com.wintercogs.resourceflow.identity.ResourceCatalog;
import com.wintercogs.resourceflow.identity.ResourceCatalog.Envelope;
import com.wintercogs.resourceflow.identity.ResourceCatalog.Key;
import com.wintercogs.resourceflow.storage.ExactResourcePort;
import com.wintercogs.resourceflow.storage.LocalResourceStore;
import java.io.*;
import java.util.*;
import static com.wintercogs.resourceflow.logistics.LoadedPortDirectory.*;
import static com.wintercogs.resourceflow.logistics.TransferJob.*;

public final class ProviderJobChecks {
    private static int checks;
    static void eq(Object want,Object got){if(!Objects.equals(want,got))throw new AssertionError(want+" != "+got);checks++;}
    static final String ACTOR="server:team/7";
    static final Owner SOURCE=new Owner("host:storage","source"),TARGET=new Owner("host:storage","receiver"),
            HOME=new Owner("host:storage","recovery");
    static final Envelope E=new Envelope("alpha:fluid",1,new byte[]{42});
    static ResourceCatalog catalog(boolean includeA){
        var b=new ResourceCatalog.Builder();
        for (String ns:includeA?List.of("alpha","bravo","charlie"):List.of("bravo","charlie")) {
            b.provider(ns,r->r.add("fluid",1,new ResourceCatalog.Codec<Integer>(){
                public byte[] encode(Integer v){return new byte[]{v.byteValue()};}
                public Integer decode(byte[] bytes){if(bytes.length!=1)throw new IllegalArgumentException();return bytes[0]&255;}
            }));
        }
        return b.build();
    }
    static final class Port implements ExactResourcePort<Key>{
        LocalResourceStore<Key> stock=new LocalResourceStore<>(Long.MAX_VALUE,20);
        int reads,writes;long acceptance=Long.MAX_VALUE,forecast=Long.MAX_VALUE;boolean throwsAfterWrite,deniedWithdraw,deniedDeliver,deniedRecover;
        public long extract(Key k,long n,boolean sim){if(!sim)writes++;return stock.extract(k,n,sim);}
        public long insert(Key k,long n,boolean sim){
            if(!sim){writes++;long put=stock.insert(k,Math.min(n,acceptance),false);if(throwsAfterWrite)throw new IllegalStateException("foreign write outcome unknown to caller");return put;}
            reads++;return stock.insert(k,Math.min(n,forecast),true);
        }
        boolean auth(String actor,Action action){
            return ACTOR.equals(actor) && switch(action) { case WITHDRAW->!deniedWithdraw;case DELIVER->!deniedDeliver;case RECOVER->!deniedRecover;};
        }
    }
    static final class Bench {
        final ResourceCatalog cat=catalog(true);
        final Key k=((ResourceCatalog.Known)cat.inspect(E)).key();
        final LoadedPortDirectory dir=new LoadedPortDirectory();
        final LoadedPortDirectory.Publisher p=dir.register("host","machine");
        final Address a=p.address("one","east"),b=p.address("two","west"),h=p.address("owner","store");
        final Port src=new Port(),dst=new Port(),home=new Port();
        Lease dest;
        Bench(boolean durableTarget) {
            p.loadedDurable("one","east",SOURCE,"host.v1","one#1",src,src::auth);
            dest=durableTarget?p.loadedDurable("two","west",TARGET,"host.v1","two#1",dst,dst::auth)
                    :p.loaded("two","west",TARGET,dst,dst::auth);
            p.loadedDurable("owner","store",HOME,"host.wallet.v1","wallet#1",home,home::auth);
            src.stock.insert(k,10,false);
        }
        TransferJob job(){return TransferJob.request(ACTOR,E,a,b,h,8);}
        Outcome tick(TransferJob j){return j.advance(cat,dir);}
    }

    // Consumer-owned persistence fixture; this is intentionally not a frozen network or save format.
    static byte[] encode(Snapshot s)throws IOException{
        var bytes=new ByteArrayOutputStream();
        try(var o=new DataOutputStream(bytes)){
            o.writeInt(1);o.writeLong(s.id().getMostSignificantBits());o.writeLong(s.id().getLeastSignificantBits());o.writeUTF(s.actor());
            o.writeUTF(s.resource().family());o.writeInt(s.resource().schema());byte[] raw=s.resource().bytes();o.writeInt(raw.length);o.write(raw);
            for(var a:List.of(s.source(),s.target(),s.recovery())){o.writeUTF(a.provider());o.writeUTF(a.location());o.writeUTF(a.face());}
            o.writeLong(s.demand());o.writeUTF(s.phase().name());for(long v:new long[]{s.held(),s.delivered(),s.returned(),s.inDoubt()})o.writeLong(v);
            o.writeUTF(s.uncertain().name());
            for(var stamp:new Stamp[]{s.sourceStamp(),s.targetStamp(),s.recoveryStamp()}) {
                o.writeBoolean(stamp!=null);if(stamp==null)continue;
                o.writeUTF(stamp.owner().domain());o.writeUTF(stamp.owner().id());o.writeUTF(stamp.protocol());o.writeUTF(stamp.incarnation());o.writeBoolean(stamp.durable());
            }
        }
        return bytes.toByteArray();
    }
    static Snapshot decode(byte[] copy)throws IOException{
        try(var i=new DataInputStream(new ByteArrayInputStream(copy))){
            if(i.readInt()!=1)throw new IOException("schema");
            UUID id=new UUID(i.readLong(),i.readLong());String actor=i.readUTF(),fam=i.readUTF();int schema=i.readInt(),len=i.readInt();
            if(len<0||len>1024)throw new IOException("payload length");
            byte[] payload=new byte[len];i.readFully(payload);Envelope e=new Envelope(fam,schema,payload);
            Address[] a=new Address[3];for(int n=0;n<3;n++)a[n]=new Address(i.readUTF(),i.readUTF(),i.readUTF());
            long demand=i.readLong();Phase phase=Phase.valueOf(i.readUTF());
            long held=i.readLong(),delivered=i.readLong(),returned=i.readLong(),doubt=i.readLong();Uncertain u=Uncertain.valueOf(i.readUTF());
            Stamp[] st=new Stamp[3];for(int n=0;n<3;n++)if(i.readBoolean())
                st[n]=new Stamp(new Owner(i.readUTF(),i.readUTF()),i.readUTF(),i.readUTF(),i.readBoolean());
            if(i.available()!=0)throw new IOException("trailing data");
            return new Snapshot(id,actor,e,a[0],a[1],a[2],demand,phase,held,delivered,returned,doubt,u,st[0],st[1],st[2]);
        }
    }
    static TransferJob reload(TransferJob j)throws IOException{
        var s=j.snapshot();var copy=decode(encode(s));eq(s,copy);return TransferJob.restore(copy);
    }

    public static void main(String[] args)throws Exception {
        Bench x=new Bench(true); var j=x.job();
        x.dest.close();eq(Outcome.WAIT_UNLOADED,x.tick(j));eq(0,x.src.writes);eq(0,x.dst.reads);
        x.dest=x.p.loadedDurable("two","west",TARGET,"host.v1","two#1",x.dst,x.dst::auth);
        x.src.deniedWithdraw=true;eq(Outcome.FORBIDDEN,x.tick(j));x.src.deniedWithdraw=false;
        x.dst.deniedDeliver=true;eq(Outcome.FORBIDDEN,x.tick(j));x.dst.deniedDeliver=false;
        x.home.deniedRecover=true;eq(Outcome.FORBIDDEN,x.tick(j));eq(0,x.src.writes);x.home.deniedRecover=false;
        x.dst.forecast=0;eq(Outcome.BACKPRESSURE,x.tick(j));eq(10L,x.src.stock.amountOf(x.k));x.dst.forecast=8;
        x.dst.acceptance=3;
        eq(Outcome.ACQUIRED,x.tick(j));eq(8L,j.snapshot().held());
        eq(Outcome.MOVED,x.tick(j));eq(5L,j.snapshot().held());eq(3L,j.snapshot().delivered());
        var partial=reload(j);x.dst.deniedDeliver=true;
        eq(Outcome.FORBIDDEN,x.tick(partial));eq(Phase.RECOVERING,partial.snapshot().phase());
        x.home.deniedRecover=true;eq(Outcome.FORBIDDEN,x.tick(partial));eq(0,x.home.writes);
        x.home.deniedRecover=false;x.home.acceptance=0;eq(Outcome.BACKPRESSURE,x.tick(partial));eq(5L,partial.snapshot().held());
        x.home.acceptance=10;eq(Outcome.MOVED,x.tick(partial));eq(Phase.CANCELLED,partial.snapshot().phase());
        eq(10L,x.src.stock.amountOf(x.k)+x.dst.stock.amountOf(x.k)+x.home.stock.amountOf(x.k));
        // Provider B wraps the same underlying stock on another face: never self-transfer.
        var alias=x.dir.register("thirdparty","wrap");
        alias.loaded("alias","north",SOURCE,x.src,x.src::auth);var same=TransferJob.request(ACTOR,E,x.a,alias.address("alias","north"),x.h,2);
        eq(Outcome.NO_DISTINCT_OWNERS,x.tick(same));
        // Identical exact bytes in different addon families must never collide.
        var other=((ResourceCatalog.Known)x.cat.inspect(new Envelope("bravo:fluid",1,new byte[]{42}))).key();
        var c=((ResourceCatalog.Known)x.cat.inspect(new Envelope("charlie:fluid",1,new byte[]{42}))).key();
        eq(false,x.k.equals(other));eq(false,c.equals(other));eq(0L,x.dst.stock.amountOf(other));

        var y=new Bench(true);var dy=y.job();y.dst.forecast=3;eq(Outcome.ACQUIRED,y.tick(dy));
        eq(Outcome.MOVED,y.tick(dy));eq(Phase.REQUESTED,dy.snapshot().phase());eq(3L,dy.snapshot().delivered());
        dy=reload(dy);y.dst.forecast=8;eq(Outcome.ACQUIRED,y.tick(dy));eq(Outcome.MOVED,y.tick(dy));eq(Phase.DELIVERED,dy.snapshot().phase());
        eq(8L,y.dst.stock.amountOf(y.k));
        var v=new Bench(false);var vj=v.job();v.tick(vj);vj=reload(vj);
        eq(Phase.RECOVERING,vj.snapshot().phase());v.tick(vj);eq(8L,v.home.stock.amountOf(v.k));eq(0L,v.dst.stock.amountOf(v.k));
        var m=new Bench(true);var mj=m.job();m.tick(mj);mj.cancel();
        var unknown=catalog(false);eq(Outcome.RESOURCE_UNAVAILABLE,mj.advance(unknown,m.dir));eq(E,mj.snapshot().resource());eq(8L,mj.snapshot().held());
        var unauthorizedHome=new Port();m.p.loadedDurable("owner","store",new Owner("host:storage","stranger"),"host.wallet.v1","wallet#5",unauthorizedHome,unauthorizedHome::auth);
        eq(Outcome.RECOVERY_CHANGED,m.tick(mj));eq(0,unauthorizedHome.writes);
        var z=new Bench(true);var zj=z.job();z.tick(zj);z.dst.acceptance=3;z.dst.throwsAfterWrite=true;
        eq(Outcome.UNCERTAIN,z.tick(zj));eq(0L,zj.snapshot().held());eq(8L,zj.snapshot().inDoubt());eq(Uncertain.DELIVER,zj.snapshot().uncertain());
        eq(3L,z.dst.stock.amountOf(z.k)); // ground truth for test only, NOT known to the job
        zj=reload(zj);zj.cancel();eq(Outcome.UNCERTAIN,z.tick(zj));eq(0,z.home.writes);eq(1,z.dst.writes);
        eq(0L,zj.snapshot().returned());eq(0L,zj.snapshot().held());eq(8L,zj.snapshot().inDoubt());
        var q=new Bench(true);var qj=q.job();q.tick(qj);
        var changed=new Port();q.p.loadedDurable("two","west",TARGET,"host.v1","two#2",changed,changed::auth);
        q.dest.close(); // old lease cannot evict the newer endpoint
        qj=reload(qj);eq(Outcome.TARGET_CHANGED,q.tick(qj));eq(0,changed.writes);
        eq(Outcome.MOVED,q.tick(qj));eq(8L,q.home.stock.amountOf(q.k));eq(Phase.CANCELLED,qj.snapshot().phase());
        var w=new Bench(true);var missing=TransferJob.request(ACTOR,E,w.a,new Address("gone:adapter","two","west"),w.h,4);
        eq(Outcome.PROVIDER_UNAVAILABLE,w.tick(missing));eq(0,w.src.writes);
        var requested=w.job();w.tick(requested);requested.cancel();w.home.acceptance=3;w.home.throwsAfterWrite=true;
        eq(Outcome.UNCERTAIN,w.tick(requested));eq(Uncertain.RECOVER,requested.snapshot().uncertain());
        requested=reload(requested);eq(Outcome.UNCERTAIN,w.tick(requested));eq(1,w.home.writes);eq(0L,requested.snapshot().returned());

        System.out.println("ProviderJobChecks: " + checks + " passed");
    }
}
