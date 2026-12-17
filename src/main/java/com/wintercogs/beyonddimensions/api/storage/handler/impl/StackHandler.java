package com.wintercogs.beyonddimensions.api.storage.handler.impl;

import com.wintercogs.resourceflow.storage.IndexedSlots;
import com.mojang.serialization.*;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import com.wintercogs.beyonddimensions.BeyondDimensions;
import com.wintercogs.beyonddimensions.api.storage.handler.IStackHandler;
import com.wintercogs.beyonddimensions.api.storage.key.ErrorData;
import com.wintercogs.beyonddimensions.api.storage.key.IStackKey;
import com.wintercogs.beyonddimensions.api.storage.key.KeyAmount;
import com.wintercogs.beyonddimensions.api.storage.key.impl.EmptyStackKey;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.RegistryOps;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.stream.Stream;

/**
 * 有序、固定槽位的堆叠容器实现（箱子类）。
 * - 槽位数固定，允许同一 Key 占用多个槽位（与虚拟容器相反）
 * - 采用数组存储 + 多级索引（类型桶/精确 Key 桶 + 换尾删除） + BitSet 空槽位快速定位
 * - insert(key, ...) 优先合并已有同 Key 的槽位，再填充空槽
 * - insert(slot, ...) 仅对指定槽位尝试
 */
public class StackHandler implements IStackHandler
{

    private static final MapCodec<StackHandler> NEW_FMT = RecordCodecBuilder.mapCodec(instance ->
            instance.group(
                    KeyAmount.CODEC.listOf().fieldOf("stacks")
                            .forGetter(sh -> {
                                ArrayList<KeyAmount> list = new ArrayList<>(sh.size);
                                for (int i = 0; i < sh.size; i++)
                                {
                                    list.add(new KeyAmount(sh.keyAt(i), sh.contents.amountAt(i)));
                                }
                                return list;
                            })
            ).apply(instance, StackHandler::new)
    );

    // === 兼容型 MapCodec：新优先，旧回退（写时永远写新） ===
    public static final MapCodec<StackHandler> TYPE_CODEC = new MapCodec<>()
    {
        private static final String K_NEW_STACKS = "stacks";   // 新
        private static final String K_OLD_STACKS = "Stacks";   // 旧（大写）
        private static final String K_TYPED = "TypedStack";

        @Override
        public <T> DataResult<StackHandler> decode(DynamicOps<T> ops, MapLike<T> input)
        {
            final T kNewStacks = ops.createString(K_NEW_STACKS); // "stacks"
            final T kOldStacks = ops.createString(K_OLD_STACKS); // "Stacks"
            final T kTyped = ops.createString(K_TYPED);

            // 1) 新格式优先：{ "stacks": [ KeyAmount, ... ] }
            if (input.get(kNewStacks) != null)
            {
                return NEW_FMT.decode(ops, input);
            }

            // 2) 旧格式回退：{ "Stacks": [ { "TypedStack": <Compound or IntTag>, ... }, ... ] }
            final T oldNode = input.get(kOldStacks);
            if (oldNode == null)
            {
                // 让 NEW_FMT 报缺键错误（便于定位数据异常）
                return NEW_FMT.decode(ops, input);
            }

            return ops.getStream(oldNode).flatMap((Stream<T> stream) -> {
                ArrayList<KeyAmount> out = new ArrayList<>();

                stream.forEach(elem -> {
                    // 旧条目本身必须是个对象
                    var entryML = ops.getMap(elem).result().orElse(null);
                    if (entryML == null)
                    {
                        out.add(new KeyAmount(EmptyStackKey.INSTANCE, 0L));
                        return;
                    }

                    // 取出 TypedStack 节点
                    T typedNode = entryML.get(kTyped);
                    if (typedNode == null)
                    {
                        // 丢失 TypedStack，判空占位
                        out.add(new KeyAmount(EmptyStackKey.INSTANCE, 0L));
                        return;
                    }

                    // 旧占位：TypedStack 不是 Compound（例如 IntTag(1)）
                    if (ops.getMap(typedNode).result().isEmpty())
                    {
                        out.add(new KeyAmount(EmptyStackKey.INSTANCE, 0L));
                        return;
                    }

                    // 关键点：直接把 TypedStack 本体交给 KeyAmount.CODEC
                    KeyAmount ka = KeyAmount.CODEC.decode(ops, typedNode)
                            .map(com.mojang.datafixers.util.Pair::getFirst)
                            .resultOrPartial(err -> BeyondDimensions.LOGGER.warn(
                                    "Failed to decode old Stacks -> KeyAmount (from TypedStack): {}", err))
                            .orElse(new KeyAmount(EmptyStackKey.INSTANCE, 0L));

                    out.add(ka);
                });

                return DataResult.success(new StackHandler(out));
            });
        }

        @Override
        public <T> RecordBuilder<T> encode(StackHandler value, DynamicOps<T> ops, RecordBuilder<T> prefix)
        {
            return NEW_FMT.encode(value, ops, prefix); // 只写新格式
        }

        @Override
        public <T> java.util.stream.Stream<T> keys(DynamicOps<T> ops)
        {
            return java.util.stream.Stream.of(ops.createString(K_NEW_STACKS));
        }
    };

    public static final Codec<StackHandler> CODEC = TYPE_CODEC.codec();

    /* ================= 基本存储（固定大小） ================= */

    private final int size;

    private final IndexedSlots<IStackKey<?>, ResourceLocation> contents;

    private IStackKey<?> keyAt(int slot)
    {
        IStackKey<?> key = contents.keyAt(slot);
        return key == null ? EmptyStackKey.INSTANCE : key;
    }

    private static IStackKey<?> coreKey(IStackKey<?> key)
    {
        return key == EmptyStackKey.INSTANCE ? null : key;
    }

    /**
     * 读档时每个资源在存档里的原样数据，保存时编码不了就写回它；正常编码过一次后不再需要
     */
    private final Map<IStackKey<?>, Tag> loadedKeys = new HashMap<>();

    /**
     * key -> 具体存储物的对照（只维护类型，不维护数量；不缓存 EmptyStackKey）
     */
    private final Map<IStackKey<?>, Object> key2stackMap = new HashMap<>();

    /* ================= 只读视图 ================= */

    private final List<KeyAmount> entriesView = Collections.unmodifiableList(new AbstractList<>()
    {
        @Override
        public KeyAmount get(int index)
        {
            if (index < 0 || index >= size) return new KeyAmount(EmptyStackKey.INSTANCE, 0L);
            return new KeyAmount(keyAt(index), contents.amountAt(index));
        }

        @Override
        public int size()
        {
            return size;
        }
    });

    /* ================= 索引（类型桶 / 精确 Key 桶 / 空桶） ================= */

    public static final class SlotBucket
    {
        private final IndexedSlots.Bucket bucket;
        public SlotBucket() { this(new IndexedSlots.Bucket()); }
        private SlotBucket(IndexedSlots.Bucket bucket) { this.bucket = bucket; }
        public int size() { return bucket.size(); }
        public int get(int i) { return bucket.get(i); }
        public List<Integer> snapshot() { return bucket.snapshot(); }
    }

    public Optional<SlotBucket> getBucket(ResourceLocation typeId)
    {
        return contents.familyBucket(typeId).map(SlotBucket::new);
    }

    public Optional<SlotBucket> getBucket(IStackKey<?> key)
    {
        if (key == null) return Optional.empty();
        return contents.exactBucket(coreKey(key)).map(SlotBucket::new);
    }

    public StackHandler(int size)
    {
        this.size = Math.max(0, size);
        this.contents = new IndexedSlots<>(this.size, IStackKey::getTypeId, this::getSlotCapacity,
                IStackKey::getVanillaMaxStackSize, this::isStackValid, new IndexedSlots.Observer<IStackKey<?>>()
        {
            @Override public void present(IStackKey<?> key) { key2stackMap.computeIfAbsent(key, IStackKey::copyStack); }
            @Override public void absent(IStackKey<?> key) { key2stackMap.remove(key); }
            @Override public void cleared() { key2stackMap.clear(); }
            @Override public void changed() { onChange(); }
        });
    }

    public StackHandler(List<KeyAmount> stacks)
    {
        this(stacks.size());
        for (int i = 0; i < this.size; i++)
        {
            KeyAmount ka = stacks.get(i);
            if (ka != null)
            {
                setStackDirectly(i, ka.key(), ka.amount());
            }
            else
            {
                setStackDirectly(i, EmptyStackKey.INSTANCE, 0);
            }
        }
    }

    /* ================= IStackHandler 实现 ================= */

    @Override
    public List<KeyAmount> getStorage()
    {
        return entriesView;
    }

    @Override
    public void onChange()
    { /* 根据需要覆写（保存/脏标记/事件） */ }

    @Override
    public int getSlots()
    {
        return size;
    }

    @Override
    public void clearStorage() { contents.clear(); }

    @Override
    public @NotNull KeyAmount getStackBySlot(int slot)
    {
        if (!contents.inBounds(slot)) return new KeyAmount(EmptyStackKey.INSTANCE, 0);
        return new KeyAmount(keyAt(slot), contents.amountAt(slot));
    }

    @Override
    public @NotNull KeyAmount getStackByKey(IStackKey<?> key)
    {
        if (coreKey(key) == null) return new KeyAmount(EmptyStackKey.INSTANCE, 0);
        var b = contents.exactBucket(key).orElse(null);
        return new KeyAmount(key, b == null || b.size() == 0 ? 0 : contents.amountAt(b.get(0)));
    }

    @Override
    public boolean hasStack(IStackKey<?> key)
    {
        return coreKey(key) != null && contents.exactBucket(key).isPresent();
    }

    @Override
    public void setStackDirectly(int slot, IStackKey<?> key, long amount)
    {
        contents.set(slot, coreKey(key), amount);
    }

    @Override
    public void addStackDirectly(IStackKey<?> key, long amount)
    {
        if (coreKey(key) == null || amount <= 0) return;
        var empty = contents.exactBucket(null).orElseThrow();
        if (empty.size() > 0) setStackDirectly(empty.get(0), key, amount);
    }

    @Override
    public @NotNull KeyAmount insert(int slot, IStackKey<?> key, long amount, boolean simulate)
    {
        if (coreKey(key) == null || amount <= 0) return new KeyAmount(EmptyStackKey.INSTANCE, 0);
        return new KeyAmount(key, amount - contents.insert(slot, key, amount, simulate));
    }

    @Override
    public @NotNull KeyAmount insert(IStackKey<?> key, long amount, boolean simulate)
    {
        if (coreKey(key) == null || amount <= 0) return new KeyAmount(EmptyStackKey.INSTANCE, 0);
        return new KeyAmount(key, amount - contents.insert(key, amount, simulate));
    }

    @Override
    public @NotNull KeyAmount extract(int slot, long count, boolean simulate)
    {
        if (!contents.inBounds(slot) || count <= 0) return new KeyAmount(EmptyStackKey.INSTANCE, 0);
        IStackKey<?> actual = keyAt(slot);
        return new KeyAmount(actual, contents.extract(slot, count, simulate));
    }

    @Override
    public @NotNull KeyAmount extract(IStackKey<?> key, long amount, boolean simulate, boolean fuzzy)
    {
        var actual = fuzzy ? contents.mostAbundant(key, IStackKey::isSame) : key;
        if (coreKey(actual) == null || amount <= 0) return new KeyAmount(EmptyStackKey.INSTANCE, 0);
        return new KeyAmount(actual, contents.extract(actual, amount, simulate));
    }

    @Override
    public long getSlotCapacity(int slot)
    {
        return Long.MAX_VALUE;
    }

    @Override
    public boolean isStackValid(int slot, IStackKey<?> key)
    {
        return key != null; // 如需白名单/黑名单，覆写或改成策略；空键在外层已过滤
    }

    @Override
    public boolean isEmpty()
    {
        return contents.exactBucket(null).orElseThrow().size() == size;
    }

    /**
     * 存档，格式同 {@link #CODEC}：逐个槽位编码，编码不了的资源写回读档时的原样数据或封装成错误数据，
     * 一个资源不会拖垮整台机器的保存
     */
    public CompoundTag serializeNBT(HolderLookup.Provider provider)
    {
        RegistryOps<Tag> ops = RegistryOps.create(NbtOps.INSTANCE, provider);
        ListTag stacks = new ListTag();
        for (int i = 0; i < size; i++)
        {
            ErrorData.Saved key = ErrorData.encodeForSave(keyAt(i), ops, loadedKeys.get(keyAt(i)));
            CompoundTag entry = new CompoundTag();
            if (key == null)
            {
                // 连错误数据都存不下的资源跳过，这一格记为空
                entry.put("key", IStackKey.CODEC.encodeStart(ops, EmptyStackKey.INSTANCE).getOrThrow());
                entry.putLong("amount", 0L);
            }
            else
            {
                if (key.encoded()) loadedKeys.remove(keyAt(i));
                entry.put("key", key.tag());
                entry.putLong("amount", contents.amountAt(i));
            }
            stacks.add(entry);
        }
        CompoundTag tag = new CompoundTag();
        tag.put("stacks", stacks);
        return tag;
    }

    /**
     * 读档：逐个槽位解析并捕获一切错误；解析不了的资源封装成错误数据留在原槽位，连这样也不行的槽位打一条日志后留空。
     * 同时记下每个资源在存档里的原样数据
     */
    public void deserializeNBT(HolderLookup.Provider provider, CompoundTag tag)
    {
        clearStorage();
        loadedKeys.clear();
        RegistryOps<Tag> ops = RegistryOps.create(NbtOps.INSTANCE, provider);
        try (ErrorData.Report ignored = ErrorData.report("device storage"))
        {
            if (!tag.contains("stacks", Tag.TAG_LIST))
            {
                // 旧格式整体解析
                StackHandler decoded = CODEC.parse(ops, tag).getOrThrow(IllegalStateException::new);
                for (int i = 0; i < decoded.size; i++)
                    setStackDirectly(i, decoded.keyAt(i), decoded.contents.amountAt(i));
                return;
            }
            ListTag stacks = tag.getList("stacks", Tag.TAG_COMPOUND);
            for (int i = 0; i < Math.min(size, stacks.size()); i++)
            {
                CompoundTag entry = stacks.getCompound(i);
                try
                {
                    KeyAmount slot = KeyAmount.CODEC.parse(ops, entry).getOrThrow();
                    setStackDirectly(i, slot.key(), slot.amount());
                    Tag raw = entry.get("key");
                    if (raw != null && !slot.key().isEmpty()) loadedKeys.put(slot.key(), raw);
                }
                catch (Throwable e)
                {
                    BeyondDimensions.LOGGER.warn("Skipped device storage slot {}: {}", i, e.toString());
                }
            }
        }
    }

    /**
     * 根据key获取已经缓存的对应stack，自行判断类型；返回值数量未设定，需要调用方自行 setCount；若要缓存请复制副本
     */
    public @Nullable Object getOutStackByKey(IStackKey<?> key)
    {
        return (key == null || key == EmptyStackKey.INSTANCE) ? null : key2stackMap.get(key);
    }
}
