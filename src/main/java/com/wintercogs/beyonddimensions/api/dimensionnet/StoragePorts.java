package com.wintercogs.beyonddimensions.api.dimensionnet;

import com.wintercogs.beyonddimensions.api.storage.key.IStackKey;
import com.wintercogs.resourceflow.storage.ExactResourcePort;

import java.util.Objects;

/** Adapts a network already authorized by its owner; never resolves a network or grants access. */
public final class StoragePorts
{
    private StoragePorts() {}

    public static ExactResourcePort<IStackKey<?>> exact(UnifiedStorage storage)
    {
        Objects.requireNonNull(storage);
        return new ExactResourcePort<>()
        {
            @Override
            public long insert(IStackKey<?> key, long amount, boolean simulate)
            {
                if (amount <= 0 || key == null || key.isEmpty()) return 0;
                // BD returns the amount left, ResourceFlow returns the amount moved.
                return amount - storage.insert(key, amount, simulate).amount();
            }

            @Override
            public long extract(IStackKey<?> key, long amount, boolean simulate)
            {
                if (amount <= 0 || key == null || key.isEmpty()) return 0;
                return storage.extract(key, amount, simulate, false).amount();
            }
        };
    }
}
