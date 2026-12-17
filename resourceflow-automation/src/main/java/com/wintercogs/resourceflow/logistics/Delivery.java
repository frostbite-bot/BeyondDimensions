package com.wintercogs.resourceflow.logistics;

import java.util.ArrayDeque;
import java.util.List;
import java.util.Objects;

/**
 * An owner-held consignment, not a simulated reservation. Only move goods here after
 * acquiring them from an authoritative source. Save its snapshot as inventory, never
 * as a second copy. Failed/partial delivery keeps the balance under this owner's control.
 * Destinations must report accepted amounts exactly, without throwing after mutation.
 * Separate inventories saved at different times have no crash-atomicity guarantee.
 * Not thread-safe: all operations and checkpoints belong on the same authoritative thread.
 */
public final class Delivery<K> {
    public record Lot<K>(K key, long amount) {
        public Lot { Objects.requireNonNull(key); if (amount <= 0) throw new IllegalArgumentException("amount"); }
    }

    @FunctionalInterface
    public interface Receiver<K> {
        long accept(K exactKey, long offered);
    }

    private final ArrayDeque<Lot<K>> lots;
    private boolean dispatching;

    public Delivery(List<Lot<K>> owned) { lots = new ArrayDeque<>(owned); }

    public boolean isEmpty() { return lots.isEmpty(); }
    public int remainingLines() { return lots.size(); }

    /** In retry order; saving and reconstructing this list also preserves fairness. */
    public List<Lot<K>> snapshot() {
        return List.copyOf(lots);
    }

    /** At most one offer per line per call; a blocked first line cannot starve later ones. */
    public int dispatch(int lineBudget, Receiver<K> receiver) {
        if (lineBudget < 0 || dispatching) throw new IllegalStateException("invalid or nested dispatch");
        Objects.requireNonNull(receiver);
        int attempts = Math.min(lineBudget, lots.size());
        dispatching = true;
        try {
            for (int n = 0; n < attempts; n++) {
                Lot<K> lot = lots.getFirst();
                long accepted = receiver.accept(lot.key, lot.amount);
                if (accepted < 0 || accepted > lot.amount) throw new IllegalStateException("receiver returned invalid accepted amount");
                lots.removeFirst();
                if (accepted < lot.amount) lots.addLast(accepted == 0 ? lot : new Lot<>(lot.key, lot.amount - accepted));
            }
            return attempts;
        } finally { dispatching = false; }
    }
}
