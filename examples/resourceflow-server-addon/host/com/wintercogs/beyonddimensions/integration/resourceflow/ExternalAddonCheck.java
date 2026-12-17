package com.wintercogs.beyonddimensions.integration.resourceflow;
import com.wintercogs.resourceflow.identity.ResourceCatalog;
import com.wintercogs.resourceflow.logistics.*;
import example.pipes.ExternalMachines;
import java.util.UUID;

public final class ExternalAddonCheck {
    static int checks;
    static void test(boolean yes) { if(!yes)throw new AssertionError(checks+1);checks++; }
    public static void main(String[] args) {
        // Namespace and these two handles are given by trusted host integration; no registry
        // or BD type is passed to the independent addon.
        var b=new ResourceCatalog.Builder();b.provider("examplepipes",ExternalMachines::define);
        var cat=b.build();var key=((ResourceCatalog.Known)cat.inspect(ExternalMachines.SOLUTE)).key();
        var d=new LoadedPortDirectory();var pub=d.register("examplepipes","machines");
        UUID player=UUID.fromString("00000000-0000-4000-8100-000000000007");
        var m=new ExternalMachines(key,pub,NetworkFlowOrder.principal(7,player));
        test(m.remaining()==12 && m.received()==0);
        var rejected=NetworkFlowOrder.open(player,7,()->false,ExternalMachines.SOLUTE,m.source,m.sink,m.back,5);
        test(rejected.isEmpty());
        var other=NetworkFlowOrder.open(player,8,()->true,ExternalMachines.SOLUTE,m.source,m.sink,m.back,5).orElseThrow();
        test(other.advance(cat,d)==TransferJob.Outcome.FORBIDDEN && m.remaining()==12);
        var gate=new boolean[]{true};
        var job=NetworkFlowOrder.open(player,7,()->gate[0],ExternalMachines.SOLUTE,m.source,m.sink,m.back,5).orElseThrow();
        test(job.advance(cat,d)==TransferJob.Outcome.ACQUIRED && m.remaining()==7 && m.received()==0);
        gate[0]=false;
        test(job.advance(cat,d)==TransferJob.Outcome.MOVED && m.recovered()==5 && m.received()==0);
        test(job.snapshot().phase()==TransferJob.Phase.CANCELLED);
        gate[0]=true;
        job=NetworkFlowOrder.open(player,7,()->gate[0],ExternalMachines.SOLUTE,m.source,m.sink,m.back,4).orElseThrow();
        test(job.advance(cat,d)==TransferJob.Outcome.ACQUIRED);
        test(job.advance(cat,d)==TransferJob.Outcome.MOVED && m.received()==4 && m.remaining()==3);
        test(job.snapshot().phase()==TransferJob.Phase.DELIVERED);
        m.close();
        job=NetworkFlowOrder.open(player,7,()->gate[0],ExternalMachines.SOLUTE,m.source,m.sink,m.back,3).orElseThrow();
        test(job.advance(cat,d)==TransferJob.Outcome.WAIT_UNLOADED && m.remaining()==3);
        System.out.println("ExternalAddonCheck: "+checks+" passed (independent addon -> BD policy -> external ports)");
    }
}
