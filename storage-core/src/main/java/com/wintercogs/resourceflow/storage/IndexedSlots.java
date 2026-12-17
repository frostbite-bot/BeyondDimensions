package com.wintercogs.resourceflow.storage;

import java.util.*;
import java.util.function.BiPredicate;
import java.util.function.Function;
import java.util.function.IntToLongFunction;
import java.util.function.ToLongFunction;

/**
 * Fixed slots with exact-key and family indexes. Multiple slots can hold the same exact key.
 * Null means an unoccupied slot; no key class has to supply an "empty item".
 * The owner provides slot restrictions and per-resource stacking limits.
 * Server-thread confined. Both insert and extract report moved quantities.
 */
public final class IndexedSlots<K,T> implements ExactResourcePort<K>
{
    /** Live index, not persistent identity. Removal fills its position from the tail. */
    public static final class Bucket
    {
        private final ArrayList<Integer> order = new ArrayList<>();
        private final Map<Integer,Integer> pos = new HashMap<>();
        public int size() { return order.size(); }
        public int get(int i) { return order.get(i); }
        public List<Integer> snapshot() { return new ArrayList<>(order); }
        private void add(int i) {
            if (pos.putIfAbsent(i, order.size()) == null) order.add(i);
        }
        private void remove(int i) {
            Integer index = pos.remove(i);
            if (index == null) return;
            int tail = order.removeLast();
            if (index < order.size()) { order.set(index, tail); pos.put(tail,index); }
        }
    }

    public interface Observer<K>
    {
        default void present(K key) {}
        default void absent(K key) {}
        default void cleared() {}
        default void changed() {}
    }

    private final Object[] keys;
    private final long[] amounts;
    private final Map<K,Bucket> exact = new HashMap<>();
    private final Map<T,Bucket> families = new HashMap<>();
    private final Function<K,T> family;
    private final IntToLongFunction slotCapacity;
    private final ToLongFunction<K> stackLimit;
    private final BiPredicate<Integer,K> accepts;
    private final Observer<K> observer;

    public IndexedSlots(int size, Function<K,T> family, IntToLongFunction slotCapacity,
                        ToLongFunction<K> stackLimit, BiPredicate<Integer,K> accepts, Observer<K> observer)
    {
        if (size < 0) throw new IllegalArgumentException("negative slot count");
        this.keys = new Object[size];
        this.amounts = new long[size];
        this.family = Objects.requireNonNull(family);
        this.slotCapacity = Objects.requireNonNull(slotCapacity);
        this.stackLimit = Objects.requireNonNull(stackLimit);
        this.accepts = Objects.requireNonNull(accepts);
        this.observer = Objects.requireNonNull(observer);
        initEmptyBucket();
    }

    public int size() { return keys.length; }
    public boolean inBounds(int slot) { return slot >= 0 && slot < size(); }
    @SuppressWarnings("unchecked")
    public K keyAt(int slot) { return (K) keys[slot]; }
    public long amountAt(int slot) { return amounts[slot]; }
    /** Use null to inspect the empty-slot bucket. */
    public Optional<Bucket> exactBucket(K key) { return Optional.ofNullable(exact.get(key)); }
    public Optional<Bucket> familyBucket(T type) { return Optional.ofNullable(families.get(type)); }

    private static <A> Bucket ensure(Map<A,Bucket> map, A key) { return map.computeIfAbsent(key, k -> new Bucket()); }
    private void initEmptyBucket() {
        var empty = ensure(exact, null);
        for (int i=0; i<size(); i++) empty.add(i);
    }
    public void clear() {
        Arrays.fill(keys, null); Arrays.fill(amounts, 0);
        exact.clear(); families.clear(); initEmptyBucket();
        observer.cleared(); observer.changed();
    }
    private static <A> void unlink(Map<A,Bucket> map, A key, int i, boolean keep) {
        Bucket b = map.get(key);
        if (b == null) return;
        b.remove(i);
        if (!keep && b.size() == 0) map.remove(key);
    }
    /** Reindex even on equal-key replacement (observable legacy bucket ordering). */
    private void replace(int i, K key, long amount) {
        K old = keyAt(i);
        unlink(exact,old,i,old == null);
        if (old != null) unlink(families,family.apply(old),i,false);
        keys[i] = key; amounts[i] = amount;
        ensure(exact,key).add(i);
        if (key != null) { ensure(families,family.apply(key)).add(i); observer.present(key); }
        if (old != null && !exact.containsKey(old)) observer.absent(old);
    }
    /** Trusted loading/editing path; does not use insertion filters or native stack limits. */
    public void set(int i, K key, long count) {
        if (!inBounds(i)) return;
        long n = key == null || count <= 0 ? 0 : Math.max(0, Math.min(count, slotCapacity.applyAsLong(i)));
        replace(i,n == 0 ? null : key,n);
        observer.changed();
    }
    private long room(int slot, K key, long limit) {
        long cap = Math.min(slotCapacity.applyAsLong(slot),stackLimit.applyAsLong(key));
        return StockCapacity.accepted(amounts[slot],limit,cap,false,0,0);
    }
    private long add(int i, K key, long n, boolean simulate) {
        long add = room(i,key,n);
        if (!simulate && add > 0) {
            if (keyAt(i) == null) replace(i,key,add); else amounts[i]+=add;
        }
        return add;
    }
    public long insert(int slot, K key, long n, boolean simulate) {
        if (key == null || n <= 0 || !inBounds(slot) || !accepts.test(slot,key)) return 0;
        K current = keyAt(slot);
        if (current != null && !current.equals(key)) return 0;
        long done = add(slot,key,n,simulate);
        if (!simulate && done > 0) observer.changed();
        return done;
    }
    @Override public long insert(K key, long n, boolean simulate) {
        if (key == null || n <= 0) return 0;
        long left=n;
        // Existing stacks are topped up first; the filter chooses only which empty slots to claim.
        Bucket occupied=exact.get(key);
        if (occupied!=null)
            for (int slot:occupied.snapshot()) { left-=add(slot,key,left,simulate); if (left==0) break; }
        if (left>0)
            for (int slot:exact.get(null).snapshot()) {
                if (accepts.test(slot,key)) left-=add(slot,key,left,simulate);
                if (left==0) break;
            }
        if (!simulate && left<n) observer.changed();
        return n-left;
    }
    private long take(int i,long requested,boolean simulate) {
        long n=Math.min(amounts[i],requested);
        if (!simulate && n>0) {
            if (n==amounts[i]) replace(i,null,0); else amounts[i]-=n;
        }
        return n;
    }
    public long extract(int slot,long n,boolean simulate) {
        if (!inBounds(slot) || n<=0) return 0;
        long removed=take(slot,n,simulate);
        if (!simulate && removed>0) observer.changed();
        return removed;
    }
    @Override public long extract(K key,long n,boolean simulate) {
        if (key==null || n<=0) return 0;
        Bucket b=exact.get(key);
        if (b==null) return 0;
        long left=n;
        for (int slot:b.snapshot()) { left-=take(slot,left,simulate); if (left==0) break; }
        if (!simulate && left<n) observer.changed();
        return n-left;
    }
    /** Fuzzy selection stays outside key equality. Returns one variant, never a merged quantity. */
    public K mostAbundant(K requested,BiPredicate<K,K> matches) {
        K best=null; long most=0; int mostCarry=0;
        for (var e:exact.entrySet()) {
            K variant=e.getKey();
            if (variant==null || !matches.test(variant,requested)) continue;
            // A single slot fits in a long, while the exact sum of many slots need not.
            // Two unsigned words are enough for an int-sized slot array and allocate nothing.
            long total=0; int carry=0;
            Bucket b=e.getValue();
            for (int i=0;i<b.size();i++) {
                long next=total+amounts[b.get(i)];
                if (Long.compareUnsigned(next,total)<0) carry++;
                total=next;
            }
            if (carry>mostCarry || (carry==mostCarry && Long.compareUnsigned(total,most)>0)) {
                mostCarry=carry; most=total; best=variant;
            }
        }
        return best;
    }
}
