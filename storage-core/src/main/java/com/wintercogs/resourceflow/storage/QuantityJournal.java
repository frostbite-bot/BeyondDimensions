package com.wintercogs.resourceflow.storage;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.ObjLongConsumer;
import java.util.function.ToLongFunction;

/**
 * Per-operation changes to an exact-key inventory. The baseline must stay unchanged during
 * planning. No game types, codecs, registries, tags, callbacks or external reservations.
 * Keys must be immutable, with stable equality and hash codes. Baseline quantities are
 * nonnegative, and distinct counts refer to positive entries (not retained filter slots).
 * Discard the journal to simulate. Server-thread confined.
 */
public final class QuantityJournal<K>
{
    private record Undo<K>(K key, Long previous) {}
    private final ToLongFunction<K> baseline;
    private final Map<K, Long> changes = new LinkedHashMap<>();
    private final ArrayList<Undo<K>> undo = new ArrayList<>();
    private int distinct;

    public QuantityJournal(ToLongFunction<K> baseline, int distinct)
    {
        this.baseline = Objects.requireNonNull(baseline);
        if (distinct < 0) throw new IllegalArgumentException("negative distinct count");
        this.distinct = distinct;
    }

    public long amountOf(K key)
    {
        return baseline.applyAsLong(Objects.requireNonNull(key)) + changes.getOrDefault(key, 0L);
    }

    /** Returns the amount actually accepted, never the remainder. */
    public long insert(K key, long request, long capacityPerKey, int maxDistinct)
    {
        if (request <= 0) return 0;
        long current = amountOf(key);
        long accepted = StockCapacity.accepted(current, request, capacityPerKey, current == 0, distinct, maxDistinct);
        if (accepted > 0) change(key, current, accepted);
        return accepted;
    }

    public long extract(K key, long request)
    {
        if (request <= 0) return 0;
        long current = amountOf(key);
        long removed = Math.min(current, request);
        if (removed > 0) change(key, current, -removed);
        return removed;
    }

    private void change(K key, long before, long delta)
    {
        Long previous = changes.get(key);
        undo.add(new Undo<>(key, previous));
        changes.put(key, (previous == null ? 0L : previous) + delta);
        count(before, before + delta);
    }

    public int mark() { return undo.size(); }

    public void rollback(int mark)
    {
        if (mark < 0 || mark > undo.size()) throw new IllegalArgumentException("invalid journal mark");
        while (undo.size() > mark)
        {
            var last = undo.removeLast();
            long before = amountOf(last.key);
            if (last.previous != null) changes.put(last.key, last.previous);
            else changes.remove(last.key);
            count(before, amountOf(last.key));
        }
    }

    private void count(long before, long after)
    {
        if (before == 0 && after > 0) distinct++;
        else if (before > 0 && after == 0) distinct--;
    }

    /**
     * Applies debits before credits in first-touched order, then consumes this journal. Callbacks
     * are the owner's trusted, nonthrowing writes; this is not a transaction over foreign handlers.
     * Completing the writes before clearing lets after-commit callbacks read the updated baseline.
     */
    public void apply(ObjLongConsumer<K> debit, ObjLongConsumer<K> credit)
    {
        changes.forEach((key, delta) -> { if (delta < 0) debit.accept(key, -delta); });
        changes.forEach((key, delta) -> { if (delta > 0) credit.accept(key, delta); });
        changes.clear();
        undo.clear();
    }
}
