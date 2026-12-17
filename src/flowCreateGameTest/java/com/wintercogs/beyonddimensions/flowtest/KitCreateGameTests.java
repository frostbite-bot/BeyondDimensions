package com.wintercogs.beyonddimensions.flowtest;

import com.wintercogs.beyonddimensions.api.storage.key.KeyAmount;
import com.wintercogs.beyonddimensions.common.block.entity.NetInterfaceBlockEntity;
import com.wintercogs.beyonddimensions.common.init.BDDataComponents;
import com.wintercogs.beyonddimensions.common.init.BDItems;
import com.wintercogs.beyonddimensions.integration.module.create.contraption.NetInterfaceMountedStorage;
import com.wintercogs.beyonddimensions.integration.module.create.contraption.NetInterfaceMountedStorageType;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.NbtOps;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import java.util.List;

@GameTestHolder("beyonddimensions")
@PrefixGameTestTemplate(false)
public class KitCreateGameTests {
    /** Exercises Create's registered mounted-storage API and codec. This does not drive a moving
     * mechanical bearing or claim that every contraption type uses this code path. */
    @GameTest(template="flow_fixture")
    public static void mountedStorageRoundTrip(GameTestHelper h) {
        var b=KitGameTests.bench(h);KitGameTests.beginPartial(b);
        var world=h.getLevel();var state=b.be().getBlockState();
        var mounted=NetInterfaceMountedStorageType.NET_INTERFACE.get().mount(world,state,b.pos(),b.be());
        KitGameTests.expect(mounted!=null,"Create failed to mount the interface");
        var ops=world.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        var codec=NetInterfaceMountedStorage.CODEC.codec();
        var payload=codec.encodeStart(ops,mounted).getOrThrow();
        var resumed=codec.parse(ops,payload).getOrThrow();
        // The standard Create removal sequence detaches the BE before replacing its block.
        world.removeBlockEntity(b.pos());
        world.setBlockAndUpdate(b.pos(),Blocks.AIR.defaultBlockState());
        KitGameTests.expect(countPayload(world.getEntitiesOfClass(ItemEntity.class,new AABB(b.pos()).inflate(1)))==0,
                "mount dropped a second copy of transit cargo");
        world.setBlockAndUpdate(b.pos(),state);
        var restored=(NetInterfaceBlockEntity)world.getBlockEntity(b.pos());
        resumed.unmount(world,state,b.pos(),restored);
        KitGameTests.expect(restored.kitPaused() && restored.kitCargo().stream().mapToLong(KeyAmount::amount).sum()==2,
                "mounted codec/unmount lost pending cargo or reused a stale target");
        world.destroyBlock(b.pos(),false);
        KitGameTests.expect(countPayload(world.getEntitiesOfClass(ItemEntity.class,new AABB(b.pos()).inflate(1)))==2,
                "removed disassembled block should drop its undelivered cargo exactly once");
        h.succeed();
    }
    static long countPayload(List<ItemEntity> drops){
        long n=0;
        for(var drop:drops){
            var stack=drop.getItem();
            if(stack.is(BDItems.MATTER_COMPRESS_BALL.get()))
                n+=stack.getOrDefault(BDDataComponents.ISTACK_SLOTS.get(),List.of()).stream().mapToLong(KeyAmount::amount).sum();
        }
        return n;
    }
}
