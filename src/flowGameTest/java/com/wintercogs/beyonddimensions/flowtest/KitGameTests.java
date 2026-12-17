package com.wintercogs.beyonddimensions.flowtest;

import com.wintercogs.beyonddimensions.api.storage.key.KeyAmount;
import com.wintercogs.beyonddimensions.api.storage.key.impl.EmptyStackKey;
import com.wintercogs.beyonddimensions.api.storage.key.impl.ItemStackKey;
import com.wintercogs.beyonddimensions.common.block.entity.NetInterfaceBlockEntity;
import com.wintercogs.beyonddimensions.common.block.orientation.FacingRule;
import com.wintercogs.beyonddimensions.common.init.BDBlocks;
import com.wintercogs.beyonddimensions.common.init.BDDataComponents;
import com.wintercogs.beyonddimensions.common.init.BDItems;
import com.wintercogs.beyonddimensions.common.init.BDMachineSettings;
import com.wintercogs.beyonddimensions.common.machine.RelativeSide;
import com.wintercogs.beyonddimensions.common.machine.setting.KitMode;
import com.wintercogs.beyonddimensions.common.machine.setting.PopMode;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;

@GameTestHolder("beyonddimensions")
@PrefixGameTestTemplate(false)
public class KitGameTests {
    record Bench(NetInterfaceBlockEntity be, Container east, Container west, BlockPos pos) {}

    static Bench bench(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        BlockPos pos = h.absolutePos(new BlockPos(2,1,2));
        level.setBlockAndUpdate(pos,BDBlocks.NET_INTERFACE.get().defaultBlockState());
        level.setBlockAndUpdate(pos.east(), Blocks.BARREL.defaultBlockState());
        level.setBlockAndUpdate(pos.west(), Blocks.BARREL.defaultBlockState());
        NetInterfaceBlockEntity be=(NetInterfaceBlockEntity)level.getBlockEntity(pos);
        be.setPopMode(PopMode.OPEN);
        outlet(be,Direction.EAST);
        be.setNeedsCapabilityUpdate();
        return new Bench(be,(Container)level.getBlockEntity(pos.east()),(Container)level.getBlockEntity(pos.west()),pos);
    }
    private static void outlet(NetInterfaceBlockEntity be,Direction side) {
        be.setSetting(BDMachineSettings.KIT_OUTLET.get(),RelativeSide.of(FacingRule.orientation(be.getBlockState()),side));
    }
    private static ItemStackKey key(Item item) { return new ItemStackKey(new ItemStack(item)); }
    static void expect(boolean value,String why) { if(!value)throw new AssertionError(why); }
    private static long total(Container chest,Item item) {
        long n=0;
        for(int i=0;i<chest.getContainerSize();i++) if(chest.getItem(i).is(item)) n+=chest.getItem(i).getCount();
        return n;
    }
    private static long inBuffer(NetInterfaceBlockEntity be,Item item) {
        return be.getStackHandler().getStorage().stream().filter(v->v.key().equals(key(item))).mapToLong(KeyAmount::amount).sum();
    }
    private static void fill(Container chest) {
        for(int i=0;i<chest.getContainerSize();i++) chest.setItem(i,new ItemStack(Items.STONE,64));
    }
    static void beginPartial(Bench b) {
        var be=b.be;
        be.setSetting(BDMachineSettings.OUTPUT_KIT.get(),KitMode.TOGETHER);
        be.getFakeStackHandler().setStackDirectly(0,key(Items.COPPER_INGOT),2);
        be.getFakeStackHandler().setStackDirectly(1,key(Items.IRON_INGOT),1);
        be.getStackHandler().setStackDirectly(0,key(Items.COPPER_INGOT),2);
        be.workContent();
        expect(total(b.east,Items.COPPER_INGOT)==0 && be.kitCargo().isEmpty(),"sent a partial kit before acquiring iron");
        fill(b.east);
        b.east.setItem(0,new ItemStack(Items.COPPER_INGOT,63));
        be.getStackHandler().setStackDirectly(1,key(Items.IRON_INGOT),1);
        be.workContent();
        expect(total(b.east,Items.COPPER_INGOT)==64,"did not deliver the one available copper");
        expect(be.kitCargo().stream().mapToLong(KeyAmount::amount).sum()==2,"wrong outstanding total");
        expect(total(b.west,Items.COPPER_INGOT)==0 && total(b.west,Items.IRON_INGOT)==0,"diverted kit to west");
    }
    @GameTest(template="flow_fixture")
    public static void kitPausesAndResumesOnSameTarget(GameTestHelper h) {
        var b=bench(h);
        expect(b.be.setting(BDMachineSettings.OUTPUT_KIT.get())==KitMode.INDEPENDENT,"changed default");
        beginPartial(b);
        b.be.setPopMode(PopMode.STOP);
        b.east.clearContent(); b.be.workContent();
        expect(b.be.kitCargo().size()==2 && total(b.east,Items.COPPER_INGOT)==0,"pause mutated cargo");
        b.be.setPopMode(PopMode.OPEN);
        b.be.workContent();
        expect(b.be.kitCargo().isEmpty() && total(b.east,Items.COPPER_INGOT)==1 && total(b.east,Items.IRON_INGOT)==1,"resumed wrong quantities");
        h.succeed();
    }
    @GameTest(template="flow_fixture")
    public static void changingTargetDoesNotRedirect(GameTestHelper h) {
        var b=bench(h); beginPartial(b);
        outlet(b.be,Direction.WEST); b.be.workContent(); b.be.workContent();
        expect(b.be.kitPaused() && b.be.kitCargo().isEmpty(),"didn't reclaim and pause");
        expect(inBuffer(b.be,Items.COPPER_INGOT)==1 && inBuffer(b.be,Items.IRON_INGOT)==1,"returned an accepted or lost an unaccepted line");
        expect(total(b.west,Items.COPPER_INGOT)==0 && total(b.west,Items.IRON_INGOT)==0,"pushed returned goods to replacement target");
        h.succeed();
    }
    @GameTest(template="flow_fixture")
    public static void ordinaryActivePushStillRunsOnServerTicks(GameTestHelper h) {
        var b=bench(h);
        b.be.getFakeStackHandler().setStackDirectly(0,key(Items.COPPER_INGOT),2);
        b.be.getFakeStackHandler().setStackDirectly(1,key(Items.IRON_INGOT),1);
        b.be.getStackHandler().setStackDirectly(0,key(Items.COPPER_INGOT),2);
        // No manual workContent call. The default redstone mode ignores redstone.
        h.runAtTickTime(24,()->{
            expect(total(b.east,Items.COPPER_INGOT)+total(b.west,Items.COPPER_INGOT)==2,"legacy push waited for the unfilled iron mark");
            expect(b.be.kitCargo().isEmpty(),"legacy push created kit cargo");
            h.succeed();
        });
    }
    @GameTest(template="flow_fixture")
    public static void sameFaceReplacementNeverReceivesTail(GameTestHelper h) {
        var b=bench(h);beginPartial(b);
        var world=h.getLevel();BlockPos target=b.pos.east();
        world.setBlockAndUpdate(target,Blocks.STONE.defaultBlockState());
        world.setBlockAndUpdate(target,Blocks.BARREL.defaultBlockState());
        var replacement=(Container)world.getBlockEntity(target);
        expect(replacement!=b.east,"fixture did not replace the actual receiver instance");
        b.be.setNeedsCapabilityUpdate();b.be.workContent();b.be.workContent();
        expect(b.be.kitPaused() && b.be.kitCargo().isEmpty(),"did not reclaim when the same face changed owner");
        expect(total(replacement,Items.COPPER_INGOT)==0 && total(replacement,Items.IRON_INGOT)==0,"replayed tail to new incarnation");
        expect(inBuffer(b.be,Items.COPPER_INGOT)==1 && inBuffer(b.be,Items.IRON_INGOT)==1,"wrong reclaimed balance");
        h.succeed();
    }
    @GameTest(template="flow_fixture")
    public static void fullRecoveryBufferAndQuickRearm(GameTestHelper h) {
        var b=bench(h);beginPartial(b);
        for(int i=0;i<b.be.getStackHandler().getSlots();i++)
            b.be.getStackHandler().setStackDirectly(i,key(Items.STONE),64);
        outlet(b.be,Direction.WEST);b.be.workContent();b.be.workContent();
        expect(b.be.kitPaused() && b.be.kitCargo().size()==2,"full receiver buffer silently erased cargo");
        expect(total(b.west,Items.COPPER_INGOT)+total(b.west,Items.IRON_INGOT)==0,"full buffer caused a redirect");
        b.be.getStackHandler().setStackDirectly(0,EmptyStackKey.INSTANCE,0);
        b.be.getStackHandler().setStackDirectly(1,EmptyStackKey.INSTANCE,0);
        b.be.workContent();
        expect(b.be.kitPaused() && b.be.kitCargo().isEmpty(),"expected recovered, awaiting acknowledgment");
        expect(inBuffer(b.be,Items.COPPER_INGOT)==1 && inBuffer(b.be,Items.IRON_INGOT)==1,"wrong recovered count");
        b.be.setPopMode(PopMode.STOP);b.be.setPopMode(PopMode.OPEN); // no intervening work tick
        expect(!b.be.kitPaused(),"quick server setting changes were missed");
        b.be.getFakeStackHandler().setStackDirectly(0,EmptyStackKey.INSTANCE,0);
        b.be.getFakeStackHandler().setStackDirectly(1,EmptyStackKey.INSTANCE,0);
        b.be.getFakeStackHandler().setStackDirectly(2,key(Items.GOLD_INGOT),1);
        b.be.getStackHandler().setStackDirectly(2,key(Items.GOLD_INGOT),1);
        b.be.workContent();
        expect(total(b.west,Items.GOLD_INGOT)==1 && total(b.west,Items.IRON_INGOT)==0 && total(b.west,Items.COPPER_INGOT)==0,
                "explicitly rearmed kit should send only the new order");
        h.succeed();
    }
    @GameTest(template="flow_fixture")
    public static void nbtReconstructionAndBreak(GameTestHelper h) {
        var b=bench(h); beginPartial(b);
        var world=h.getLevel(); var registry=world.registryAccess();
        var state=b.be.getBlockState();
        var saved=b.be.saveWithFullMetadata(registry);
        world.removeBlockEntity(b.pos);
        var reloaded=(NetInterfaceBlockEntity)BlockEntity.loadStatic(b.pos,state,saved,registry);
        world.setBlockEntity(reloaded);
        expect(reloaded.kitPaused() && reloaded.kitCargo().size()==2,"reloaded cargo must not assume target identity");
        world.destroyBlock(b.pos,false);
        long copper=0,iron=0;
        for(var e:world.getEntitiesOfClass(ItemEntity.class,new AABB(b.pos).inflate(2))) {
            ItemStack ball=e.getItem();
            if(!ball.is(BDItems.MATTER_COMPRESS_BALL.get()))continue;
            for(var line:ball.getOrDefault(BDDataComponents.ISTACK_SLOTS.get(), List.<KeyAmount>of())) {
                if(line.key().equals(key(Items.COPPER_INGOT))) copper+=line.amount();
                if(line.key().equals(key(Items.IRON_INGOT))) iron+=line.amount();
            }
        }
        expect(copper==1 && iron==1,"block break must drop only outstanding lines once, got "+copper+","+iron);
        h.succeed();
    }
}
