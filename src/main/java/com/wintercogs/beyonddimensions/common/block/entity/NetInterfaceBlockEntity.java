package com.wintercogs.beyonddimensions.common.block.entity;

import com.google.common.collect.ArrayListMultimap;
import com.google.common.collect.Multimap;
import com.wintercogs.resourceflow.automation.KitController;
import com.wintercogs.beyonddimensions.common.block.orientation.FacingRule;
import com.wintercogs.resourceflow.logistics.Delivery;
import com.wintercogs.beyonddimensions.api.storage.key.IStackKey;
import com.wintercogs.beyonddimensions.api.machine.MachineSettings;
import com.wintercogs.beyonddimensions.common.machine.setting.KitMode;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import com.wintercogs.beyonddimensions.api.capability.helper.CapabilityHelper;
import com.wintercogs.beyonddimensions.api.capability.helper.wrapper.IStackHandlerWrapper;
import com.wintercogs.beyonddimensions.api.capability.helper.wrapper.StackHandlerWrapperHelper;
import com.wintercogs.beyonddimensions.api.storage.handler.impl.RestrictedStackHandler;
import com.wintercogs.beyonddimensions.api.storage.handler.impl.StackHandler;
import com.wintercogs.beyonddimensions.api.storage.key.KeyAmount;
import com.wintercogs.beyonddimensions.api.storage.key.impl.EmptyStackKey;
import com.wintercogs.beyonddimensions.api.storage.key.impl.ItemStackKey;
import com.wintercogs.beyonddimensions.api.util.CapCtx;
import com.wintercogs.beyonddimensions.api.util.CommonHandler;
import com.wintercogs.beyonddimensions.common.init.BDMachineSettings;
import com.wintercogs.beyonddimensions.common.init.BDBlockEntities;
import com.wintercogs.beyonddimensions.common.init.BDDataComponents;
import com.wintercogs.beyonddimensions.common.init.BDItems;
import com.wintercogs.beyonddimensions.common.item.MatterCompressionBall;
import com.wintercogs.beyonddimensions.common.machine.MachineSides;
import com.wintercogs.beyonddimensions.common.machine.setting.FuzzyMode;
import com.wintercogs.beyonddimensions.common.machine.setting.PopMode;
import com.wintercogs.beyonddimensions.common.menu.NetInterfaceAccess;
import com.wintercogs.beyonddimensions.common.menu.NetInterfaceBaseMenu;
import com.wintercogs.beyonddimensions.config.ServerConfigRuntime;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.capabilities.BlockCapability;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

public class NetInterfaceBlockEntity extends BaseMachineBlockEntity implements MenuProvider, NetInterfaceAccess
{

    // 槽位数在创建时按服务端配置确定
    private final int capacity = ServerConfigRuntime.interfaceCapacity;

    // 用来标记物品或者流体的槽位，只由UI控制
    private final StackHandler fakeStackHandler = new StackHandler(capacity)
    {
        // 只触发方块自身的保存，但是不向周围发信
        @Override
        public void onChange()
        {
            if (level != null && !level.isClientSide())
                level.blockEntityChanged(worldPosition);
        }
    };

    private final StackHandler stackHandler = new StackHandler(capacity)
    {
        @Override
        public void onChange()
        {
            if (level != null && !level.isClientSide())
                level.blockEntityChanged(worldPosition);
        }
    };

    // 只许放入、只许取出的面各用一个视图
    private final StackHandler inputOnly = new RestrictedStackHandler(stackHandler, true, false);
    private final StackHandler outputOnly = new RestrictedStackHandler(stackHandler, false, true);

    private final Direction[] directions = Direction.values();

    private int redstoneLevel = 0;
    private static final String KIT_CARGO = "output_kit_cargo";
    private static final int LINES_PER_WORK = 8, SLOTS_PER_FACE = 8;
    // Real resources owned by the block, not ghost flags or a duplicate of the visible buffer.
    private KitController<IStackKey<?>> kit = new KitController<>(List.of());
    // A foreign capability has no portable identity. Never assume that an equal position,
    // a replacement block of the same type, or a fresh instance after reload is the same owner.
    private record Target(Direction side, BlockEntity owner) {}
    private @Nullable Target boundKitTarget;
    private boolean kitPaused;
    // An explicit setting edit, not a polled tick state. A rapid off/on must count.
    private boolean recoveryAcknowledged;
    private final Map<Object, Integer> kitSlotCursors = new IdentityHashMap<>();

    public List<KeyAmount> kitCargo()
    {
        return kit.snapshot().stream().map(lot -> new KeyAmount(lot.key(), lot.amount())).toList();
    }

    public void loadKit(List<KeyAmount> owned, boolean wasPaused)
    {
        boundKitTarget = null;
        recoveryAcknowledged = false;
        kitPaused = wasPaused || !owned.isEmpty();
        kit = new KitController<>(owned.stream().filter(k -> !k.isEmpty())
                .map(k -> new Delivery.Lot<IStackKey<?>>(k.key(), k.amount())).toList());
    }

    public boolean kitPaused() { return kitPaused; }

    private @Nullable Target currentKitTarget()
    {
        if (level == null) return null;
        Direction side = setting(BDMachineSettings.KIT_OUTLET.get()).direction(FacingRule.orientation(getBlockState()));
        BlockPos pos = worldPosition.relative(side);
        if (!MachineSides.mode(this, side).allowsOutput() || !level.isLoaded(pos)) return null;
        BlockEntity owner = level.getBlockEntity(pos);
        return owner == null || owner instanceof NetedBlockEntity ? null : new Target(side, owner);
    }

    private boolean sameKitTarget()
    {
        Target now = currentKitTarget();
        return now != null && boundKitTarget != null && now.side == boundKitTarget.side && now.owner == boundKitTarget.owner;
    }

    public int kitStatus()
    {
        if (kitPaused) return kit.pending() == 0 ? -3 : -4 - kit.pending();
        if (kit.pending() > 0) return getPopMode() == PopMode.OPEN && ServerConfigRuntime.interfacePushOut ? kit.pending() : -40;

        if (setting(BDMachineSettings.OUTPUT_KIT.get()) != KitMode.TOGETHER) return -1;
        if (getPopMode() != PopMode.OPEN || !ServerConfigRuntime.interfacePushOut) return -2;
        return currentKitTarget() == null ? -4 : 0;
    }

    // 存储相邻方块的能力，按面分开
    // 每个面按照 typedId -> 堆叠处理器 的结构存储，使用Multimap，因为一个typedId可以对应多个处理器
    private final Map<Direction, Multimap<ResourceLocation, Object>> handlerCache = new EnumMap<>(Direction.class);
    private boolean needsCapabilityUpdate = true;

    public StackHandler getStackHandler()
    {
        return this.stackHandler;
    }

    public StackHandler getFakeStackHandler()
    {
        return this.fakeStackHandler;
    }

    @Override
    public boolean isMenuValid()
    {
        return !this.isRemoved();
    }

    @Override
    public void onMenuDataChanged()
    {
        if (this.level != null && !this.level.isClientSide())
        {
            this.level.blockEntityChanged(this.getBlockPos());
        }
    }

    public int getRedstoneLevel()
    {
        return redstoneLevel;
    }

    public NetInterfaceBlockEntity(BlockPos pos, BlockState blockState)
    {
        super(BDBlockEntities.NET_INTERFACE_BLOCK_ENTITY.get(), pos, blockState);
    }

    @Override
    public boolean shouldWork()
    {
        if (level == null) return false;

        // 无论接口是否工作，更新红石信号
        int empty = stackHandler.getBucket(EmptyStackKey.INSTANCE).map(StackHandler.SlotBucket::size).orElse(stackHandler.getSlots());
        int notEmpty = stackHandler.getSlots() - empty;

        int newRedstoneLevel = (int) (((float) notEmpty / stackHandler.getSlots()) * 15);
        if (redstoneLevel != newRedstoneLevel)
        {
            redstoneLevel = newRedstoneLevel;
            level.updateNeighbourForOutputSignal(worldPosition, getBlockState().getBlock());
        }

        return super.shouldWork(); // 接口方块使用内部缓存进行弹出，因此不需要检测getNet
    }

    @Override
    public void workContent()
    {
        super.workContent();

        boolean grouped = setting(BDMachineSettings.OUTPUT_KIT.get()) == KitMode.TOGETHER;
        if (!kitPaused && kit.pending() > 0 && (!grouped || !sameKitTarget()))
        {
            kitPaused = true;
            recoveryAcknowledged = false;
            setChanged();
        }
        if (kitPaused)
        {
            // Never silently redirect a partial kit, or feed its returned lines to the old
            // legacy push in this tick. An explicit stop/start of active push acknowledges recovery.
            if (kit.pending() > 0)
            {
                kit.reclaim((key, amount) -> amount - stackHandler.insert(key, amount, false).amount(), LINES_PER_WORK);
                setChanged();
            }
            if (kit.pending() == 0 && recoveryAcknowledged)
            {
                kitPaused = false;
                recoveryAcknowledged = false;
                boundKitTarget = null;
                setChanged();
            }
            return;
        }
        if (getNet() != null)
        {
            if (ServerConfigRuntime.interfaceReceive)
                transferToNet();
            if (ServerConfigRuntime.interfaceOutput && kit.pending() == 0)
                transferFromNet();
        }

        if (ServerConfigRuntime.interfacePushOut)
        {
            // 尝试输出物品到周围
            if (getPopMode() == PopMode.OPEN)
            {
                // 在使用缓存前确保它是最新的
                updateCapabilityCache();
                if (grouped)
                {
                    int before = kit.pending();
                    kit.work(this::stageKit, this::pushKitLine, LINES_PER_WORK);
                    if (kit.pending() == 0) boundKitTarget = null;
                    if (before > 0 || kit.pending() > 0) setChanged();
                }
                else popStack();
            }
        }
    }

    // The plan addresses distinct BD-owned slots, on the server thread. No neighbor is called
    // between the all-lines check and withdrawal; the backing handler only marks this chunk dirty.
    private List<Delivery.Lot<IStackKey<?>>> stageKit()
    {
        Target candidate = currentKitTarget();
        if (candidate == null) return List.of();
        var targets = handlerCache.get(candidate.side);
        if (targets == null) return List.of();
        List<Integer> slots = new ArrayList<>();
        for (int i = 0; i < capacity; i++)
        {
            KeyAmount mark = fakeStackHandler.getStackBySlot(i);
            if (mark.isEmpty()) continue;
            if (!targets.containsKey(mark.key().getTypeId())) return List.of();
            KeyAmount stock = stackHandler.getStackBySlot(i);
            if (stock.isEmpty() || !mark.key().getTypeId().equals(stock.key().getTypeId())) return List.of();
            boolean same = getFuzzyMode() == FuzzyMode.ENABLE ? mark.key().isSame(stock.key())
                    : mark.key().isSameTypeSameComponents(stock.key());
            if (!same || stock.amount() < mark.amount()) return List.of();
            slots.add(i);
        }
        List<Delivery.Lot<IStackKey<?>>> owned = new ArrayList<>(slots.size());
        for (int slot : slots)
        {
            KeyAmount taken = stackHandler.extract(slot, fakeStackHandler.getStackBySlot(slot).amount(), false);
            owned.add(new Delivery.Lot<>(taken.key(), taken.amount()));
        }
        if (!owned.isEmpty()) boundKitTarget = candidate;
        return owned;
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private long pushKitLine(IStackKey<?> key, long offered)
    {
        // Native wrappers may narrow long to int. Count only units actually represented by
        // their concrete stack (including third-party keys) before trusting a remainder.
        long limit = Math.min(Integer.MAX_VALUE, offered);
        Object typed = key.copyStackWithCount(limit);
        KeyAmount represented = key.fromStackObject(typed);
        if (represented == null || represented.isEmpty() || !key.isSameTypeSameComponents(represented.key())
                || represented.amount() > limit) return 0;
        long n = represented.amount();
        if (!sameKitTarget()) return 0;
        // Reacquire the exact face's live capability for each receipt, never a cached wrapper
        // belonging to a now-replaced neighbor. A blocked outlet cannot fall through to another.
        var cap = CapabilityHelper.BlockCapabilityMap.get(key.getTypeId());
        Function factory = StackHandlerWrapperHelper.stackWrappers.get(key.getTypeId());
        if (cap == null || factory == null) return 0;
        Object neighbor = level.getCapability(cap, boundKitTarget.owner.getBlockPos(), boundKitTarget.side.getOpposite());
        if (neighbor == null) return 0;
        IStackHandlerWrapper target = (IStackHandlerWrapper) factory.apply(neighbor);
        int size = target.getSlots();
        if (size <= 0) return 0;
        int slot = kitSlotCursors.getOrDefault(neighbor, 0) % size;
        for (int i = 0; i < Math.min(size, SLOTS_PER_FACE); i++)
        {
            int current = slot;
            slot = slot + 1 == size ? 0 : slot + 1;
            kitSlotCursors.put(neighbor, slot);
            long left = target.insert(current, key.copyStackWithCount(n), false);
            if (left < 0 || left > n) throw new IllegalStateException("Invalid receiver remainder: " + left);
            if (left < n) return n - left;
        }
        return 0;
    }

    // 更新能力缓存
    public void updateCapabilityCache()
    {
        if (level == null || !needsCapabilityUpdate) return;

        handlerCache.clear();
        kitSlotCursors.clear();

        for (Direction dir : directions)
        {
            BlockPos targetPos = this.getBlockPos().relative(dir);
            BlockEntity neighbor = level.getBlockEntity(targetPos);
            if (neighbor != null && !(neighbor instanceof NetedBlockEntity))
            {
                Multimap<ResourceLocation, Object> handlers = ArrayListMultimap.create();
                CapabilityHelper.BlockCapabilityMap.forEach(
                        (resourceLocation, cap) -> {
                            Object handler = level.getCapability(cap, targetPos, dir.getOpposite());
                            if (handler != null)
                            {
                                handlers.put(resourceLocation, handler);
                            }
                        }
                );
                handlerCache.put(dir, handlers);
            }
        }

        needsCapabilityUpdate = false;
    }

    public void setNeedsCapabilityUpdate()
    {
        needsCapabilityUpdate = true;
    }

    @Override
    public void invalidateCapabilities()
    {
        super.invalidateCapabilities();
        setNeedsCapabilityUpdate();
    }

    @Override
    public void setSettings(MachineSettings settings)
    {
        PopMode before = getPopMode();
        super.setSettings(settings);
        PopMode after = getPopMode();
        if (kitPaused && before != after)
        {
            // The settings mutation arrives on the server even while redstone pauses work.
            if (after == PopMode.STOP) recoveryAcknowledged = true;
            if (kit.pending() == 0 && (recoveryAcknowledged || before == PopMode.STOP))
            {
                kitPaused = false;
                recoveryAcknowledged = false;
                boundKitTarget = null;
            }
            setChanged();
        }
    }

    @Override
    protected void onSettingsChanged()
    {
        super.onSettingsChanged();
        if (kit.pending() > 0 && (setting(BDMachineSettings.OUTPUT_KIT.get()) != KitMode.TOGETHER || !sameKitTarget()))
            kitPaused = true;
        // 面配置可能变了，相邻方块要重新取能力
        invalidateCapabilities();
    }

    // 按面限制：只许放入的面取不出，只许取出的面放不进，禁用的面没有能力
    private @Nullable StackHandler storageFor(@Nullable Direction side)
    {
        return switch (MachineSides.mode(this, side))
        {
            case INPUT -> inputOnly;
            case OUTPUT -> outputOnly;
            case BOTH -> stackHandler;
            case NONE -> null;
        };
    }

    //--- 能力注册 (通过事件) ---
    public static void registerCapability(RegisterCapabilitiesEvent event)
    {

        CapabilityHelper.BlockCapabilityMap.forEach(
                (resourceLocation, directionBlockCapability) -> {
                    CommonHandler handler = CapabilityHelper.CommonHandlerMap.get(resourceLocation);
                    event.registerBlockEntity(
                            (BlockCapability<? super Object, ? extends Direction>) directionBlockCapability,
                            BDBlockEntities.NET_INTERFACE_BLOCK_ENTITY.get(),
                            (be, side) -> {
                                StackHandler storage = be.storageFor(side);
                                if (handler != null && storage != null)
                                {
                                    if (handler.isContextual())
                                        return handler.apply(storage, new CapCtx(be.level, be.getBlockPos(), be));
                                    else
                                        return handler.apply(storage, null);
                                }
                                return null; // 没有对应的处理器，或者这一面被禁用
                            }
                    );
                }
        );
    }


    public void transferToNet()
    {
        NetInterfaceAccess.transferToNet(getNet(), stackHandler, fakeStackHandler, capacity);
    }

    public void transferFromNet()
    {
        NetInterfaceAccess.transferFromNet(getNet(), stackHandler, fakeStackHandler, capacity, getFuzzyMode());
    }

    public void popStack()
    {
        // 只送往允许输出的面
        handlerCache.forEach((dir, handlers) -> {
            if (MachineSides.mode(this, dir).allowsOutput())
                popStack(handlers);
        });
    }

    private void popStack(Multimap<ResourceLocation, Object> handlers)
    {
        handlers.forEach(
                (typeId, handler) -> {
                    Function handlerGetter = StackHandlerWrapperHelper.stackWrappers.get(typeId);

                    IStackHandlerWrapper<Object> stackHandlerWrapper = (IStackHandlerWrapper) handlerGetter.apply(handler);

                    for (int i = 0; i < capacity; i++)
                    {
                        if (fakeStackHandler.getStackBySlot(i).key().getTypeId().equals(typeId))
                        {
                            if (getFuzzyMode() == FuzzyMode.ENABLE
                                    && !fakeStackHandler.getStackBySlot(i).key().isSame(stackHandler.getStackBySlot(i).key()))
                            {
                                continue;
                            }
                            if (getFuzzyMode() == FuzzyMode.DISABLE
                                    && !fakeStackHandler.getStackBySlot(i).key().isSameTypeSameComponents(stackHandler.getStackBySlot(i).key()))
                            {
                                continue;
                            }

                            KeyAmount current = stackHandler.getStackBySlot(i);
                            for (int slot = 0; slot < stackHandlerWrapper.getSlots(); slot++)
                            {
                                long remainging = stackHandlerWrapper.insert(slot, current.toStack(), false);
                                long extract = current.amount() - remainging;
                                stackHandler.extract(i, extract, false);
                                current = new KeyAmount(current.key(), current.amount() - extract);
                                if (current.isEmpty())
                                    break;
                            }
                        }
                    }
                }
        );

    }

    public void dropContent()
    {
        if (level == null) return;

        List<KeyAmount> dropList = new ArrayList<>();
        List<KeyAmount> allOwned = new ArrayList<>(stackHandler.getStorage());
        allOwned.addAll(kitCargo());
        for (KeyAmount stack : allOwned)
        {
            if (!stack.isEmpty())
            {
                // 如果内含物质球，直接弹出，防止NBT套娃
                if (stack.key() instanceof ItemStackKey itemStackKey)
                {
                    if (itemStackKey.getSource() instanceof MatterCompressionBall)
                        Block.popResource(level, getBlockPos(), itemStackKey.copyStackWithCount(stack.amount()));
                    else
                        dropList.add(stack);
                }
                else
                {
                    dropList.add(stack);
                }
            }
        }
        ItemStack ball = new ItemStack(BDItems.MATTER_COMPRESS_BALL.get(), 1);
        if (!dropList.isEmpty())
        {
            ball.set(BDDataComponents.ISTACK_SLOTS, dropList);
            Block.popResource(level, getBlockPos(), ball);
        }
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries)
    {
        super.loadAdditional(tag, registries);
        this.stackHandler.deserializeNBT(registries, tag.getCompound("inventory"));
        this.fakeStackHandler.deserializeNBT(registries, tag.getCompound("flags"));
        loadKit(tag.contains(KIT_CARGO, Tag.TAG_LIST)
                ? KeyAmount.CODEC.listOf().parse(registries.createSerializationContext(NbtOps.INSTANCE), tag.get(KIT_CARGO)).getOrThrow()
                : List.of(), tag.getBoolean("output_kit_paused"));
    }

    @Override
    public void onLoad()
    {
        super.onLoad();
        // 加载后需要更新缓存
        setNeedsCapabilityUpdate();
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries)
    {
        super.saveAdditional(tag, registries);
        tag.put("inventory", stackHandler.serializeNBT(registries));
        tag.put("flags", fakeStackHandler.serializeNBT(registries));
        if (kitPaused) tag.putBoolean("output_kit_paused", true);
        if (kit.pending() > 0) tag.put(KIT_CARGO, KeyAmount.CODEC.listOf()
                .encodeStart(registries.createSerializationContext(NbtOps.INSTANCE), kitCargo()).getOrThrow());
    }

    @Override
    public @NotNull Component getDisplayName()
    {
        return Component.translatable("menu.title.beyonddimensions.net_interface_menu");
    }

    @Override
    public @Nullable AbstractContainerMenu createMenu(int containerId, @NotNull Inventory inventory, Player player)
    {
        return new NetInterfaceBaseMenu(containerId, player.getInventory(), this);
    }

    @Override
    public int getTicksPerWork()
    {
        return 9;
    }
}
