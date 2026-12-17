package com.wintercogs.beyonddimensions.flowtest;

import com.wintercogs.beyonddimensions.api.storage.handler.impl.AbstractUnorderedStackHandler.UiTimestampPolicy;
import com.wintercogs.beyonddimensions.api.storage.handler.impl.UnorderedStackHandlerKeepZero;
import com.wintercogs.beyonddimensions.api.storage.handler.impl.UnorderedStackHandlerRemoveZero;
import com.wintercogs.beyonddimensions.api.storage.key.ErrorData;
import com.wintercogs.beyonddimensions.api.storage.key.impl.EnergyStackKey;
import com.wintercogs.beyonddimensions.api.storage.key.impl.ItemStackKey;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Real server registries and existing save codec, not an alternate model of the NBT layout. */
@GameTestHolder("beyonddimensions")
@PrefixGameTestTemplate(false)
public final class StorageMigrationGameTests {
    private static void check(boolean value, String label) {
        if (!value) throw new AssertionError(label);
    }
    private static CompoundTag legacy(String type, CompoundTag payload) {
        var entry = new CompoundTag();
        entry.putString("Type",type);
        entry.put("TypedStack",payload);
        return entry;
    }
    private static CompoundTag legacyItem(String item,long n) {
        var payload = new CompoundTag();
        payload.putString("Item",item);
        payload.putLong("Amount",n);
        return legacy("beyonddimensions:stack_type/item",payload);
    }

    @GameTest(template="flow_fixture")
    public static void legacySparseSaveKeepsRealLongsAndReservations(GameTestHelper helper) {
        var registries = helper.getLevel().registryAccess();
        var save = new CompoundTag();
        var old = new ListTag();
        old.add(legacyItem("minecraft:iron_ingot",3_000_000_000L));
        old.add(legacyItem("minecraft:iron_ingot",12));
        old.add(legacyItem("minecraft:diamond",0));
        var energy = new CompoundTag();
        energy.putLong("Amount",6543L);
        old.add(legacy("beyonddimensions:stack_type/energy",energy));
        save.put("Stacks",old);
        save.putLong("slotCapacity",1L); save.putInt("slotMaxSize",1);
        var keep = new UnorderedStackHandlerKeepZero(UiTimestampPolicy.NONE);
        keep.deserializeNBT(registries,save);
        var iron = new ItemStackKey(new ItemStack(Items.IRON_INGOT));
        var diamond = new ItemStackKey(new ItemStack(Items.DIAMOND));
        check(keep.getStackByKey(iron).amount()==3_000_000_012L,"capped historic count or ignored a duplicate");
        check(keep.hasStack(diamond) && keep.getStackByKey(diamond).amount()==0L,"lost zero reservation");
        check(keep.getStackByKey(EnergyStackKey.INSTANCE).amount()==6543L,"lost non-item entry");
        check(keep.insert(iron,9,false).amount()==9,"new inserts ignored current limit");
        var modern=keep.serializeNBT(registries);
        check(modern.contains("stacks") && !modern.contains("Stacks"),"did not normalize to current save layout");
        modern.put("Stacks",old); // A mixed save must not double-count the legacy copy.
        var restored=new UnorderedStackHandlerRemoveZero(UiTimestampPolicy.NONE);
        restored.deserializeNBT(registries,modern);
        check(restored.getStackByKey(iron).amount()==3_000_000_012L && !restored.hasStack(diamond),"mixed format or zero policy drift");
        check(restored.getStackByKey(EnergyStackKey.INSTANCE).amount()==6543L,"lost energy on second load");
        helper.succeed();
    }

    @GameTest(template="flow_fixture")
    public static void absentResourceProviderPreservesOpaqueNbt(GameTestHelper helper) {
        var registries=helper.getLevel().registryAccess();
        var raw=new CompoundTag();
        raw.putString("type","resourceflow_test_absent:charge");
        raw.putByteArray("payload",new byte[]{0,127,-1});
        var nested = new CompoundTag();
        nested.putInt("pigment",39);
        raw.put("properties",nested);
        var entry=new CompoundTag();
        entry.put("key",raw); entry.putLong("amount",8_000_000_000L);
        var entries=new ListTag(); entries.add(entry);
        var save=new CompoundTag(); save.put("stacks",entries);
        for(int i=0;i<2;i++) {
            var store=new UnorderedStackHandlerKeepZero(UiTimestampPolicy.NONE);
            store.deserializeNBT(registries,save);
            check(store.getStorage().size()==1,"missing provider deleted or duplicated a resource");
            var only=store.getStorage().getFirst();
            check(raw.equals(ErrorData.raw(only.key())),"opaque original fields changed");
            check(only.amount()==8_000_000_000L,"opaque quantity changed");
            save=store.serializeNBT(registries);
        }
        helper.succeed();
    }
}
