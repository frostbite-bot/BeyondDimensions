package com.wintercogs.resourceflow.storage;

import java.util.*;
import java.util.function.BooleanSupplier;
import java.util.function.IntSupplier;
import java.util.function.LongSupplier;

/**
 * One indexed entry per exact key; optional zero entries retain a slot. The visible position
 * of an entry can change when another entry disappears. Never use its index as persistent
 * identity. Capacity and distinct limits are evaluated on the owning thread for each move.
 */
public class SparseResourceStore<K> implements ExactResourcePort<K>
{
    protected final Map<K,Long> counts = new HashMap<>();
    protected final ArrayList<K> order = new ArrayList<>();
    protected final Map<K,Integer> positions = new HashMap<>();
    private final LongSupplier capacity;
    private final IntSupplier distinctLimit;
    private final BooleanSupplier retainZero;

    public SparseResourceStore(long capacity, int distinctLimit, boolean retainZero)
    {
        this(() -> capacity, () -> distinctLimit, () -> retainZero);
        if (capacity < 0 || distinctLimit < 0) throw new IllegalArgumentException("negative capacity");
    }

    protected SparseResourceStore(LongSupplier capacity, IntSupplier distinctLimit, BooleanSupplier retainZero)
    {
        this.capacity = Objects.requireNonNull(capacity);
        this.distinctLimit = Objects.requireNonNull(distinctLimit);
        this.retainZero = Objects.requireNonNull(retainZero);
    }

    public long amountOf(K key) { return counts.getOrDefault(key,0L); }
    public int occupied() { return order.size(); }
    public K keyAt(int i) { return order.get(i); }
    public boolean contains(K key) { return positions.containsKey(key); }
    public Map<K,Long> snapshot() { return Map.copyOf(counts); }

    protected void ensureInIndex(K key)
    {
        if (positions.putIfAbsent(key,order.size()) == null) order.add(key);
    }

    protected void removeFromIndex(K key)
    {
        Integer pos = positions.remove(key);
        if (pos == null) return;
        K tail = order.removeLast();
        if (pos < order.size()) {
            order.set(pos,tail);
            positions.put(tail,pos);
        }
    }

    @Override public long insert(K key,long requested,boolean simulate)
    {
        if (key == null || requested <= 0) return 0;
        long current = amountOf(key);
        long moved = StockCapacity.accepted(current,requested,capacity.getAsLong(),current == 0 && !contains(key),
                order.size(),distinctLimit.getAsInt());
        if (moved > 0 && !simulate) {
            counts.put(key,current + moved);
            ensureInIndex(key);
        }
        return moved;
    }

    @Override public long extract(K key,long requested,boolean simulate)
    {
        if (key == null || requested <= 0) return 0;
        long current = amountOf(key), moved = Math.min(requested,current);
        if (moved > 0 && !simulate) {
            long left = current - moved;
            if (left == 0 && !retainZero.getAsBoolean()) {
                counts.remove(key);
                removeFromIndex(key);
            } else {
                counts.put(key,left);
                if (left == 0) ensureInIndex(key);
            }
        }
        return moved;
    }

    /** Changes exact stock with normal capacity limits; returns the actual resulting amount. */
    public long setAmount(K key,long requested)
    {
        if (key == null) return 0;
        long current = amountOf(key), target = Math.max(0,Math.min(requested,capacity.getAsLong()));
        if (current == target) return current;
        if (target == 0 && !retainZero.getAsBoolean()) {
            counts.remove(key);
            removeFromIndex(key);
        } else {
            if (current == 0 && !contains(key) && occupied() >= distinctLimit.getAsInt()) return current;
            counts.put(key,target);
            ensureInIndex(key);
        }
        return target;
    }

    /** For loading or merging historic stock, not a normal transfer; ignores new capacity limits. */
    public void restore(K key,long n)
    {
        if (key == null || n <= 0) return;
        long current=amountOf(key);
        counts.put(key,current + Math.min(n,Long.MAX_VALUE-current));
        ensureInIndex(key);
    }

    /** Restore a saved zero reservation; does not create an occupied entry on remove-zero stores. */
    public void restoreZero(K key)
    {
        if (key != null && retainZero.getAsBoolean() && !counts.containsKey(key)) {
            counts.put(key,0L);
            ensureInIndex(key);
        }
    }

    /** Intended after an owner changes its zero policy to remove-on-zero. */
    public boolean purgeZeros()
    {
        if (retainZero.getAsBoolean()) return false;
        boolean changed = false;
        for (var it=counts.entrySet().iterator();it.hasNext();) {
            var e=it.next();
            if (e.getValue()<=0) {
                K key=e.getKey(); it.remove(); removeFromIndex(key); changed=true;
            }
        }
        return changed;
    }
}
