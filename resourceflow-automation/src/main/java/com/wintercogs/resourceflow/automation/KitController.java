package com.wintercogs.resourceflow.automation;

import com.wintercogs.resourceflow.logistics.Delivery;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/** A marked kit is acquired in full, then delivered with backpressure. The ordinary inventory,
 * not a simulation of an arbitrary foreign handler, must own and stage the entire kit. */
public final class KitController<K> {
    private enum Phase { PREPARE, SEND }
    private interface Work { boolean stage(); boolean send(); }
    private static final PulseGraph<Phase, Work> GRAPH = new PulseGraph<>(Map.of(
        Phase.PREPARE, new PulseGraph.Node<>(List.of(Phase.SEND), w ->
            w.stage() ? PulseGraph.Decision.go(0) : PulseGraph.Decision.waitHere()),
        Phase.SEND, new PulseGraph.Node<>(List.of(Phase.PREPARE), w ->
            w.send() ? PulseGraph.Decision.nextTick(0) : PulseGraph.Decision.waitHere())
    ));
    private Delivery<K> delivery;
    private boolean busy;

    /** Snapshots contain owned resources; missing/empty on an old save means waiting for a kit. */
    public KitController(List<Delivery.Lot<K>> owned) { delivery = new Delivery<>(owned); }
    public List<Delivery.Lot<K>> snapshot() { return delivery.snapshot(); }
    public int pending() { return delivery.remainingLines(); }

    public void work(Supplier<List<Delivery.Lot<K>>> acquireEntireKit, Delivery.Receiver<K> target, int lineBudget) {
        if (lineBudget <= 0 || busy) throw new IllegalStateException("invalid budget or reentrant work");
        busy = true;
        try {
            GRAPH.pulse(pending() == 0 ? Phase.PREPARE : Phase.SEND, new Work() {
                public boolean stage() {
                    delivery = new Delivery<>(acquireEntireKit.get());
                    return !delivery.isEmpty();
                }
                public boolean send() { delivery.dispatch(lineBudget, target); return delivery.isEmpty(); }
            }, 2);
        } finally { busy = false; }
    }

    /** Disabling a kit can return unaccepted lines to their owner's buffer. Full buffers leave
     * their remainder here; already delivered goods are never recreated or extracted back. */
    public void reclaim(Delivery.Receiver<K> buffer, int budget) {
        if (busy) throw new IllegalStateException("reentrant work");
        delivery.dispatch(budget, buffer);
    }
}
