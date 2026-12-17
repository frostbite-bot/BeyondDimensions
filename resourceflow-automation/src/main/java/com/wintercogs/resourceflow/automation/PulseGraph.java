package com.wintercogs.resourceflow.automation;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

/**
 * A graph definition is immutable and shareable. A host owns its cursor and domain state.
 * A pulse runs on the host thread; it cannot execute more nodes than its budget even if all
 * nodes immediately loop. Each node must itself be bounded; this is not a wall clock limit.
 * This executes an existing plan; it does not solve recipes or assume a loop can bootstrap.
 */
public final class PulseGraph<N, C> {
    public enum Stop { WAITING, YIELDED, BUDGET }
    public record Result<N>(N cursor, int steps, Stop stop) {}

    /** No edge: retry this node on a later pulse. A yielding edge advances but stops this pulse. */
    public record Decision(int edge, boolean yield) {
        public Decision { if (edge < -1 || edge == -1 && !yield) throw new IllegalArgumentException("invalid edge"); }
        public static Decision waitHere() { return new Decision(-1, true); }
        public static Decision go(int edge) { return new Decision(edge, false); }
        public static Decision nextTick(int edge) { return new Decision(edge, true); }
    }

    public record Node<N, C>(List<N> successors, Function<C, Decision> action) {
        public Node { successors = List.copyOf(successors); Objects.requireNonNull(action); }
    }

    private final Map<N, Node<N, C>> nodes;

    public PulseGraph(Map<N, Node<N, C>> definition) {
        nodes = Map.copyOf(definition);
        for (var node : nodes.values())
            for (N successor : node.successors)
                if (!nodes.containsKey(successor)) throw new IllegalArgumentException("unknown successor: " + successor);
    }

    public Result<N> pulse(N cursor, C context, int budget) {
        if (budget < 0 || !nodes.containsKey(cursor)) throw new IllegalArgumentException("invalid budget or cursor");
        for (int step = 0; step < budget; step++) {
            Node<N, C> node = nodes.get(cursor);
            Decision next = Objects.requireNonNull(node.action.apply(context));
            if (next.edge == -1) return new Result<>(cursor, step + 1, Stop.WAITING);
            cursor = node.successors.get(next.edge);
            if (next.yield) return new Result<>(cursor, step + 1, Stop.YIELDED);
        }
        return new Result<>(cursor, budget, Stop.BUDGET);
    }
}
