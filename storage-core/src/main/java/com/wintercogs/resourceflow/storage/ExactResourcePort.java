package com.wintercogs.resourceflow.storage;

/**
 * Transfers one exact resource key. Both methods return the positive amount moved,
 * not the remainder (or zero if refused); a nonpositive request moves nothing.
 * Simulation must not mutate and is neither a reservation nor a promise that a later
 * call succeeds. Bind the port to its side, authorization and lifetime in the adapter.
 * Enumeration, fuzzy queries, transport and transactions are separate capabilities.
 */
public interface ExactResourcePort<K>
{
    long insert(K key, long amount, boolean simulate);

    long extract(K key, long amount, boolean simulate);
}
