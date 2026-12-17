package com.wintercogs.resourceflow.storage;

import java.util.Map;

final class SparseContract
{
    private static void eq(Object a, Object b) {
        if (!a.equals(b)) throw new AssertionError("expected " + a + " but got " + b);
    }
    static void run()
    {
        boolean[] keep = {true};
        long[] cap = {10};
        var s = new SparseResourceStore<String>(() -> cap[0], () -> 2, () -> keep[0]);
        s.restoreZero("mana");
        eq(true,s.contains("mana")); eq(0L,s.amountOf("mana"));
        eq(10L,s.insert("water",12,true)); eq(1,s.occupied());
        eq(10L,s.insert("water",12,false)); eq(0L,s.insert("iron",4,false));
        eq(10L,s.extract("water",Long.MAX_VALUE,false)); eq(2,s.occupied());
        eq(Map.of("water",0L,"mana",0L),s.snapshot());
        eq(4L,s.setAmount("mana",4)); eq(false,s.purgeZeros());
        keep[0] = false; eq(true,s.purgeZeros()); eq(1,s.occupied());
        eq(4L,s.insert("iron",4,false)); eq(4L,s.extract("mana",4,false));
        eq("iron",s.keyAt(0)); eq(false,s.contains("mana"));
        s.restore("mana",Long.MAX_VALUE-1); s.restore("mana",3);
        eq(Long.MAX_VALUE,s.amountOf("mana")); eq(0L,s.insert("mana",5,false));
        cap[0] = 2; eq(2L,s.setAmount("mana",10)); eq(0L,s.setAmount("mana",0));
        s.restoreZero("iron2"); eq(false,s.contains("iron2")); eq(false,s.purgeZeros());
        eq(Map.of("iron",4L),s.snapshot());
    }
}
