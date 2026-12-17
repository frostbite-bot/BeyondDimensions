package com.wintercogs.resourceflow.storage;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.atomic.AtomicReference;

/** Runs with just Java 21; no bootstrapped game or dependency mocks. */
public final class StorageContractTest
{
    private record Key(String kind, String id, String components) {}
    private static final Key WATER = new Key("fluid", "water", "");
    private static final Key IRON = new Key("item", "iron", "");
    private static final Key NAMED_IRON = new Key("item", "iron", "custom_name:Alice");
    private static final Key MAGIC = new Key("third_party", "mana", "");
    private static int checks;
    private static void eq(Object expected, Object actual)
    {
        checks++;
        if (!expected.equals(actual)) throw new AssertionError("expected " + expected + ", got " + actual);
    }

    public static void main(String[] args)
    {
        OrderedContract.run();
        SparseContract.run();
        var s = new LocalResourceStore<Key>(Long.MAX_VALUE, 2);
        eq(Long.MAX_VALUE, s.insert(WATER, Long.MAX_VALUE, true));
        eq(Map.of(), s.snapshot());
        s.insert(WATER, Long.MAX_VALUE - 1, false);
        eq(1L, s.insert(WATER, Long.MAX_VALUE, false));
        eq(Long.MAX_VALUE, s.amountOf(WATER));
        s.insert(IRON, 10, false);
        eq(0L, s.insert(NAMED_IRON, 7, false));
        eq(0L, s.extract(NAMED_IRON, 1, true));
        eq(0L, s.extract(IRON, -9, false));
        var old = s.snapshot();
        eq(false, s.transact(tx -> {
            eq(10L, tx.extract(IRON, Long.MAX_VALUE));
            eq(7L, tx.insert(NAMED_IRON, 7));
            eq(7L, tx.stored(NAMED_IRON));
            eq(0L, s.amountOf(NAMED_IRON));
            return false;
        }));
        eq(old, s.snapshot());
        var leaked = new AtomicReference<LocalResourceStore.Edit<Key>>();
        eq(true, s.transact(tx -> {
            leaked.set(tx);
            return tx.extract(IRON, 10) == 10 && tx.insert(MAGIC, 74) == 74;
        }));
        try { leaked.get().extract(MAGIC, 1); throw new AssertionError(); }
        catch (IllegalStateException expected) { checks++; }
        eq(Map.of(WATER, Long.MAX_VALUE, MAGIC, 74L), s.snapshot());
        eq(Map.of(WATER, Long.MAX_VALUE, IRON, 10L), old);
        try { s.transact(tx -> { tx.extract(MAGIC, 2); s.insert(IRON, 1, false); return true; }); throw new AssertionError(); }
        catch (IllegalStateException expected) { checks++; }
        eq(74L, s.amountOf(MAGIC));

        // Removing the last reservation differs between keep-zero (false) and remove-zero (true).
        eq(3L, StockCapacity.accepted(0, 3, 64, false, 1, 1));
        eq(0L, StockCapacity.accepted(0, 3, 64, true, 1, 1));
        // Failed probes restore slot-count transitions, deltas, and first-touch order.
        var base = new HashMap<>(Map.of("a", 5L, "b", 8L));
        var changes = new QuantityJournal<String>(k -> base.getOrDefault(k, 0L), 2);
        eq(0L, changes.insert("c", 4, 100, 2));
        changes.extract("a", 5);
        int mark = changes.mark();
        changes.insert("x", 5, 100, 2);
        changes.extract("b", 8);
        changes.insert("c", 5, 100, 2);
        changes.rollback(mark);
        eq(8L, changes.amountOf("b"));
        eq(0L, changes.amountOf("c"));
        eq(0L, changes.amountOf("x"));
        changes.insert("y", 5, 100, 2);
        changes.extract("b", 1);
        var trace = new ArrayList<String>();
        changes.apply((k,n) -> { trace.add("-" + k); base.merge(k, -n, Long::sum); },
                      (k,n) -> { trace.add("+" + k); base.merge(k, n, Long::sum); });
        eq(List.of("-a", "-b", "+y"), trace);
        eq(5L, changes.amountOf("y"));

        // Differential check against an eager copy-and-replace reference implementation.
        var rng = new Random(0xBDD1AEL);
        var actual = new LocalResourceStore<Integer>(83, 5);
        Map<Integer,Long> expected = new HashMap<>();
        for (int i = 0; i < 5000; i++)
        {
            var shadow = new HashMap<>(expected);
            boolean commit = rng.nextBoolean();
            actual.transact(tx -> {
                for (int j = 0; j < 9; j++)
                {
                    int k = rng.nextInt(8), n = rng.nextInt(100);
                    long oldAmount = shadow.getOrDefault(k, 0L);
                    if (rng.nextBoolean())
                    {
                        long add = oldAmount == 0 && shadow.size() == 5 ? 0 : Math.min(n, 83 - oldAmount);
                        eq(add, tx.insert(k,n));
                        if (add > 0) shadow.put(k, oldAmount + add);
                    }
                    else
                    {
                        long take = Math.min(oldAmount, n);
                        eq(take, tx.extract(k,n));
                        if (take == oldAmount) shadow.remove(k); else shadow.put(k, oldAmount-take);
                    }
                }
                return commit;
            });
            if (commit) expected = shadow;
            eq(expected, actual.snapshot());
        }
        System.out.println("PASS " + checks + " assertions");
    }
}
