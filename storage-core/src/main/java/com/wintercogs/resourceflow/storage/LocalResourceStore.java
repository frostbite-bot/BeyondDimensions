package com.wintercogs.resourceflow.storage;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Predicate;

/**
 * A single-owner, server-thread-confined, sparse inventory. Removed keys do not
 * occupy a slot. Multiple exact key types can coexist; the library needs neither
 * an item registry nor an implementation of a Minecraft stack interface.
 */
public final class LocalResourceStore<K> implements ExactResourcePort<K>
{
    private final Map<K, Long> counts = new LinkedHashMap<>();
    private final long capacity;
    private final int maxDistinct;
    private boolean editing;

    public LocalResourceStore(long capacityPerKey, int maxDistinct)
    {
        if (capacityPerKey < 0 || maxDistinct < 0) throw new IllegalArgumentException("negative capacity");
        this.capacity = capacityPerKey;
        this.maxDistinct = maxDistinct;
    }

    /** Inventory only. A snapshot grants no right to spend its resources. */
    public Map<K, Long> snapshot() { return Collections.unmodifiableMap(new LinkedHashMap<>(counts)); }
    public long amountOf(K key) { return counts.getOrDefault(Objects.requireNonNull(key), 0L); }

    @Override
    public long insert(K key, long amount, boolean simulate)
    {
        requireIdle();
        long current = amountOf(key);
        long accepted = StockCapacity.accepted(current, amount, capacity, current == 0, counts.size(), maxDistinct);
        if (accepted > 0 && !simulate) counts.put(key, current + accepted);
        return accepted;
    }

    @Override
    public long extract(K key, long amount, boolean simulate)
    {
        requireIdle();
        if (amount <= 0) return 0;
        long current = amountOf(key), removed = Math.min(amount, current);
        if (removed > 0 && !simulate) decrement(key, removed);
        return removed;
    }

    private void decrement(K key, long amount)
    {
        long remaining = counts.get(key) - amount;
        if (remaining == 0) counts.remove(key);
        else counts.put(key, remaining);
    }

    public interface Edit<K>
    {
        long stored(K key);
        long insert(K key, long request);
        long extract(K key, long request);
    }

    /**
     * Commits this store's changes together iff the callback returns true. False or an
     * exception discards the changes. Do not mutate other ports from the callback: their
     * changes cannot be rolled back. Unlike simulate, this method never crosses ticks.
     */
    public boolean transact(Predicate<Edit<K>> plan)
    {
        Objects.requireNonNull(plan);
        requireIdle();
        editing = true;
        var journal = new QuantityJournal<K>(this::amountOf, counts.size());
        class Session implements Edit<K>
        {
            boolean active = true;
            private void check() { if (!active) throw new IllegalStateException("closed edit"); }
            public long stored(K key) { check(); return journal.amountOf(key); }
            public long insert(K key, long n) { check(); return journal.insert(key, n, capacity, maxDistinct); }
            public long extract(K key, long n) { check(); return journal.extract(key, n); }
        }
        var session = new Session();
        try
        {
            if (!plan.test(session)) return false;
            journal.apply(this::decrement, (key, n) -> counts.merge(key, n, Math::addExact));
            return true;
        }
        finally { session.active = false; editing = false; }
    }

    private void requireIdle()
    {
        if (editing) throw new IllegalStateException("use the open edit");
    }
}
