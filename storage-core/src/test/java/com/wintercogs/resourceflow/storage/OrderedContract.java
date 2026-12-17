package com.wintercogs.resourceflow.storage;

import java.util.*;

final class OrderedContract {
    private static void eq(Object a,Object b) { if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b); }
    static void run() {
        record K(String family,String variant) {}
        K warm=new K("mana","warm"),cold=new K("mana","cold"),iron=new K("item","ingot");
        var events=new ArrayList<String>();
        var s=new IndexedSlots<K,String>(4,K::family,i->7,k->3L,(i,k)->i!=1,new IndexedSlots.Observer<>() {
            public void changed(){events.add("changed");}
        });
        eq(8L,s.insert(warm,8,true)); eq(0,events.size());
        eq(8L,s.insert(warm,8,false)); eq(1,events.size());
        eq(List.of(0,2,3),s.exactBucket(warm).orElseThrow().snapshot());
        eq(3L,s.amountAt(0)); eq(null,s.keyAt(1));
        eq(0L,s.insert(1,cold,2,false)); eq(0L,s.insert(0,cold,2,false));
        s.set(1,cold,10); eq(7L,s.amountAt(1)); // privileged load, not regular insertion
        eq(warm,s.mostAbundant(cold,(a,b)->a.family.equals(b.family)));
        eq(7L,s.extract(warm,7,false));
        eq(List.of(3),s.exactBucket(warm).orElseThrow().snapshot());
        eq(cold,s.mostAbundant(warm,(a,b)->a.family.equals(b.family)));
        eq(0L,s.extract(-1,8,false)); eq(0L,s.extract(iron,8,false));
        s.clear(); eq(List.of(0,1,2,3),s.exactBucket(null).orElseThrow().snapshot());
        eq(Optional.empty(),s.familyBucket("mana"));
        eq(4,events.size());
        var large = new IndexedSlots<K,String>(4,K::family,i->Long.MAX_VALUE,k->Long.MAX_VALUE,
                (i,k)->true, new IndexedSlots.Observer<>() {});
        large.set(0,cold,Long.MAX_VALUE);
        large.set(1,warm,Long.MAX_VALUE); large.set(2,warm,Long.MAX_VALUE); large.set(3,warm,Long.MAX_VALUE);
        eq(warm,large.mostAbundant(cold,(a,b)->a.family.equals(b.family)));
    }
}
