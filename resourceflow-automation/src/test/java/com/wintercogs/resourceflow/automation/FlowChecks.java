package com.wintercogs.resourceflow.automation;

import com.wintercogs.resourceflow.logistics.Delivery;
import java.util.*;
import static com.wintercogs.resourceflow.automation.PulseGraph.Decision.*;

public final class FlowChecks {
    private static int n;
    private static void eq(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) throw new AssertionError(expected + " != " + actual);
        n++;
    }
    public static void main(String[] args) {
        record Token(String family, int component) {}
        Token a = new Token("copper", 7), b = new Token("copper", 8);
        var manifest = List.of(new Delivery.Lot<>(a, 5), new Delivery.Lot<>(b, 8));
        var send = new Delivery<>(manifest);
        Map<Token,Long> arrived = new HashMap<>();
        send.dispatch(1, (k,v) -> 0);
        eq(b, send.snapshot().getFirst().key());
        send.dispatch(1, (k,v) -> {arrived.merge(k, 3L, Long::sum); return 3;});
        eq(List.of(new Delivery.Lot<>(a,5),new Delivery.Lot<>(b,5)), send.snapshot());
        var reload = new Delivery<>(send.snapshot());
        reload.dispatch(20, (k,v) -> { arrived.merge(k,v,Long::sum);return v;});
        eq(Map.of(a,5L,b,8L),arrived); eq(true,reload.isEmpty());
        var huge = new Delivery<>(List.of(new Delivery.Lot<>(a,Long.MAX_VALUE)));
        huge.dispatch(1, (k,v) -> 1);
        eq(Long.MAX_VALUE-1,huge.snapshot().getFirst().amount());
        try { huge.dispatch(1,(k,v)-> -1); throw new AssertionError(); }
        catch(IllegalStateException expected) { eq(Long.MAX_VALUE-1, huge.snapshot().getFirst().amount()); }

        // A catalyst ring has a positive net product but no legal first firing without an A/B seed.
        class Vat { int a,b,out; int goal=4; }
        var ring = new PulseGraph<String,Vat>(Map.of(
            "A to B", new PulseGraph.Node<>(List.of("B to A"), v -> {
                if (v.a==0) return waitHere(); v.a--;v.b++;return go(0);}),
            "B to A", new PulseGraph.Node<>(List.of("A to B"), v -> {
                if (v.b==0 || v.out>=v.goal) return waitHere();v.b--;v.a++;v.out++;return nextTick(0);})
        ));
        Vat vat = new Vat(); eq(PulseGraph.Stop.WAITING,ring.pulse("A to B",vat,32).stop());
        eq(0,vat.out); vat.a=1; String cursor="A to B";
        for(int i=0;i<8;i++) cursor=ring.pulse(cursor,vat,1).cursor();
        eq(4,vat.out); eq(1,vat.a+vat.b);
        eq(0,ring.pulse(cursor,vat,0).steps());
        var loop = new PulseGraph<String,int[]>(Map.of("loop",new PulseGraph.Node<>(List.of("loop"), v->{v[0]++;return go(0);})));
        var tally=new int[1]; eq(PulseGraph.Stop.BUDGET,loop.pulse("loop",tally,100).stop());
        eq(100,tally[0]);
        var stock = new HashMap<>(Map.of(a, 5L,b, 7L)); int[] stageCount={0};
        java.util.function.Supplier<List<Delivery.Lot<Token>>> stage = () -> {
            for(var lot : manifest) if(stock.getOrDefault(lot.key(),0L)<lot.amount())return List.of();
            stageCount[0]++;
            for(var lot : manifest) stock.merge(lot.key(),-lot.amount(),Long::sum);
            return manifest;
        };
        var kit = new KitController<Token>(List.of()); arrived.clear();
        kit.work(stage,(key,offered)->{throw new AssertionError("not ready");},8);
        eq(0,kit.pending());eq(Map.of(a,5L,b,7L),stock);
        stock.put(b,8L);
        kit.work(stage,(key,offered)->{
            long accept= key.equals(a)?2:0;
            arrived.merge(key, accept,Long::sum); return accept;
        }, 8);
        eq(2,kit.pending());eq(1,stageCount[0]);eq(2L,arrived.get(a));
        var resumed=new KitController<>(kit.snapshot());
        resumed.work(()->{throw new AssertionError("must not reacquire");},(key,offered)->{
            arrived.merge(key,offered,Long::sum);return offered;},8);
        eq(Map.of(a,5L,b,8L),arrived);eq(0,resumed.pending());eq(1,stageCount[0]);
        var returning = new KitController<>(manifest);
        returning.reclaim((key,offered)->key.equals(b)?3:0,8);
        eq(List.of(new Delivery.Lot<>(a,5),new Delivery.Lot<>(b,5)),returning.snapshot());
        LogisticsContractProbe.verify();
        System.out.println("FlowChecks: "+n+" passed; logistics registration and lifecycle probes passed");
    }
}
