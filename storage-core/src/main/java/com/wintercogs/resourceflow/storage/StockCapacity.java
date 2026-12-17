package com.wintercogs.resourceflow.storage;

/** Capacity accounting shared by positive-stock and reserved-zero inventories; no slot is assumed for an untyped key. */
public final class StockCapacity
{
    private StockCapacity() {}

    public static long accepted(long current, long requested, long capacity, boolean needsSlot, int used, int limit)
    {
        if (requested <= 0 || current >= capacity || (needsSlot && used >= limit)) return 0;
        return Math.min(requested, capacity - current);
    }
}
