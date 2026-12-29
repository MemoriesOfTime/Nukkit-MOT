package cn.nukkit.inventory;

import cn.nukkit.Player;
import cn.nukkit.Server;
import cn.nukkit.block.Block;
import cn.nukkit.block.BlockID;
import cn.nukkit.blockentity.BlockEntity;
import cn.nukkit.entity.Entity;
import cn.nukkit.event.entity.EntityInventoryChangeEvent;
import cn.nukkit.event.inventory.InventoryOpenEvent;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemBlock;
import cn.nukkit.item.ItemBundle;
import cn.nukkit.level.Level;
import cn.nukkit.math.Vector3;
import cn.nukkit.network.protocol.InventoryContentPacket;
import cn.nukkit.network.protocol.InventorySlotPacket;
import cn.nukkit.network.protocol.ProtocolInfo;
import cn.nukkit.network.protocol.types.inventory.ContainerSlotType;
import cn.nukkit.network.protocol.types.inventory.FullContainerName;
import cn.nukkit.network.protocol.v113.ContainerSetContentPacket_v113;
import cn.nukkit.network.protocol.v113.ContainerSetSlotPacket_v113;
import lombok.extern.log4j.Log4j2;
import org.jetbrains.annotations.ApiStatus;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * @author MagicDroidX
 * Nukkit Project
 */
@Log4j2
public abstract class BaseInventory implements Inventory {

    protected final InventoryType type;

    protected int maxStackSize = Inventory.MAX_STACK;

    protected int size;

    protected final String name;

    protected final String title;

    // 公开表兼容 null。仅在已持有 slots 锁时直接访问底层表，避免提交时重复加锁。
    // Keep nulls for plugins. Use the backing map only while holding the public slots monitor.
    private final Map<Integer, Item> slotValues = new HashMap<>();
    public final Map<Integer, Item> slots = Collections.synchronizedMap(this.slotValues);

    // 插件可将 getItem 委托到其他背包，或让 getItemFast 返回副本。只有内置读取保证返回实际槽位引用。
    // Plugins may delegate getItem or return copies from getItemFast. Only native reads guarantee slot identity.
    private static final ClassValue<Boolean> DIRECT_SLOT_READ = new ClassValue<>() {
        @Override
        protected Boolean computeValue(Class<?> type) {
            try {
                Class<?> reader = type.getMethod("getItem", int.class).getDeclaringClass();
                return (reader == BaseInventory.class || reader == DoubleChestInventory.class
                        || reader == PlayerUIComponent.class || reader == DecoratedPotInventory.class)
                        && type.getMethod("getItemFast", int.class).getDeclaringClass() == reader;
            } catch (ReflectiveOperationException | SecurityException | LinkageError unavailable) {
                log.debug("Using public inventory reads for {}", type.getName(), unavailable);
                return false;
            }
        }
    };
    // 组合背包还需检查实际存储槽位的背包。Views must also check their backing inventories.
    boolean directSlotRead = DIRECT_SLOT_READ.get(getClass());

    protected final Set<Player> viewers = ConcurrentHashMap.newKeySet();

    protected InventoryHolder holder;

    public boolean destroyed = false;

    final Item air;

    public BaseInventory(InventoryHolder holder, InventoryType type) {
        this(holder, type, new HashMap<>());
    }

    public BaseInventory(InventoryHolder holder, InventoryType type, Map<Integer, Item> items) {
        this(holder, type, items, null);
    }

    public BaseInventory(InventoryHolder holder, InventoryType type, Map<Integer, Item> items, Integer overrideSize) {
        this(holder, type, items, overrideSize, null);
    }

    public BaseInventory(InventoryHolder holder, InventoryType type, Map<Integer, Item> items, Integer overrideSize, String overrideTitle) {
        air = new ItemBlock(Block.get(BlockID.AIR, null), 0, 0);

        this.holder = holder;

        this.type = type;

        this.size = Objects.requireNonNullElseGet(overrideSize, this.type::getDefaultSize);

        if (overrideTitle != null) {
            this.title = overrideTitle;
        } else {
            this.title = this.type.getDefaultTitle();
        }

        this.name = this.type.getDefaultTitle();

        if (!(this instanceof DoubleChestInventory)) {
            this.setContents(items);
        }
    }

    @Override
    public int getSize() {
        return size;
    }

    public void setSize(int size) {
        this.size = size;
    }

    @Override
    public int getMaxStackSize() {
        return maxStackSize;
    }

    @Override
    public String getName() {
        return name;
    }

    @Override
    public String getTitle() {
        return title;
    }

    // SAI netId 惰性分配双检：并发读者各发 id 互相覆盖，客户端会见到同槽两个 netId
    // Double-checked lazy assignment: racing observers would hand out different ids for one slot
    private static void ensureStackNetId(Item item) {
        if (item.getStackNetId() == 0 && !item.isNull()) {
            synchronized (item) {
                if (item.getStackNetId() == 0) {
                    item.autoAssignStackNetworkId();
                }
            }
        }
    }

    @Override
    public Item getItem(int index) {
        Item original = this.slots.get(index);
        if (original != null) {
            ensureStackNetId(original);
            return original.clone();
        }
        return new ItemBlock(Block.get(BlockID.AIR), null, 0);
    }

    @Override
    @ApiStatus.Internal
    public Item getUnclonedItem(int index) {
        Item item = this.slots.get(index);
        if (item != null) {
            ensureStackNetId(item);
            return item;
        }
        return new ItemBlock(Block.get(BlockID.AIR), null, 0);
    }

    @Override
    public Item getItemFast(int index) {
        Item item = this.slots.get(index);
        if (item == null) return air;
        ensureStackNetId(item);
        return item;
    }

    private Item observedSlot(int index) {
        return this.directSlotRead ? this.getItemFast(index) : this.slots.get(index);
    }

    @Override
    public Map<Integer, Item> getContents() {
        synchronized (this.slots) {
            return new HashMap<>(this.slotValues);
        }
    }

    @Override
    public void setContents(Map<Integer, Item> items) {
        if (items.size() > this.size) {
            TreeMap<Integer, Item> newItems = new TreeMap<>(items);
            items = newItems;
            newItems = new TreeMap<>();
            int i = 0;
            for (Map.Entry<Integer, Item> entry : items.entrySet()) {
                newItems.put(entry.getKey(), entry.getValue());
                i++;
                if (i >= this.size) {
                    break;
                }
            }
            items = newItems;
        }

        // 溢出必须等所有槽位定稿后再装：逐槽写入中途 addItem 的话，
        // 溢出会被后续槽位的 setItem/clear 覆盖丢失
        // Route overflow only after every slot is final; inserting it mid-loop
        // would let later iterations overwrite or clear it.
        List<Item> deferredOverflow = new ArrayList<>();
        for (int i = 0; i < this.size; ++i) {
            if (!items.containsKey(i)) {
                if (this.slots.containsKey(i)) {
                    this.clear(i);
                }
            } else {
                Item[] parts = splitOverstack(items.get(i));
                // 写入失败时槽位可能已经被监听器替换。A failed write can mean a listener replaced the stack.
                if (this.setItem(i, parts[0]) && parts[1] != null) {
                    deferredOverflow.add(parts[1]);
                }
            }
        }
        for (Item overflow : deferredOverflow) {
            this.routeOverflow(overflow);
        }
    }

    @Override
    public boolean setItem(int index, Item item, boolean send) {
        if (index < 0 || index >= this.size || !this.allowedToAdd(item)) {
            return false;
        }
        if (item.isNull()) {
            return this.clear(index, send);
        }
        return this.changeSlot(index, this.beginChange(index, item), send);
    }

    // 增减物品仍须通过可覆写的 setItem。只将原槽位传到对应的写入，事件重入时不继承它。
    // Carry the observed stack through virtual setItem, consuming it before any reentrant event.
    private static final ThreadLocal<SlotChange> pendingChange = new ThreadLocal<>();
    private volatile long bundleRevision;

    static final class SlotChange {
        final Item original;
        Item requested;
        BaseInventory target;
        int slot;
        long heldRevision = -1;
        Entity eventOwner;
        Item eventBefore;
        boolean forced;
        boolean retry;

        SlotChange(Item original, Item requested) {
            this.original = original == null || original.isNull() ? null : original;
            this.requested = requested;
        }

        boolean matchesRequest(Item item) {
            if (this.requested == item) return true;
            return item == null ? this.requested.isNull() : this.requested.equalsExact(item);
        }

        boolean apply(BaseInventory inventory, int index) {
            if (inventory.directSlotRead) {
                inventory.bindSlot(this, index);
            } else {
                this.target = inventory;
                this.slot = index;
            }
            SlotChange previous = pendingChange.get();
            pendingChange.set(this);
            try {
                return inventory.setItem(index, this.requested);
            } finally {
                pendingChange.set(previous);
            }
        }
    }

    // 同一物品可能被插件写入多个背包，只有原槽位应继承本次写入的前置条件。
    // A plugin can mirror the same stack elsewhere. Only the observed slot inherits the precondition.
    void bindSlot(SlotChange change, int index) {
        change.target = this;
        change.slot = index;
    }

    final SlotChange beginChange(int index, Item item) {
        SlotChange pending = pendingChange.get();
        if (pending != null && pending.target == this && pending.slot == index && pending.matchesRequest(item)) {
            pendingChange.set(null);
            // 插件可能复制后再转交。The event must see the copy passed by the overriding setter.
            pending.requested = item;
            return pending;
        }
        return new SlotChange(this.slots.get(index), item);
    }

    final boolean changeSlot(int index, SlotChange change, boolean send) {
        boolean clearing = change.requested == null || change.requested.isNull();
        if (clearing && change.original == null) return true;

        Item item = clearing ? air.clone() : change.requested;
        InventoryHolder owner = this.getHolder();
        if (owner instanceof Entity entity) {
            synchronized (this.slots) {
                if (!this.matchesOriginal(index, change)) return false;
            }
            change.eventOwner = entity;
            change.eventBefore = (change.original == null ? air : change.original).clone();
            item = this.fireSlotChange(index, change, item);
            if (item == null) return false;
        }

        Item[] parts = splitOverstack(item);
        Item old = this.commitSlot(index, change, parts[0]);
        if (old == null) return false;
        if (owner instanceof BlockEntity block) block.setDirty();
        this.onSlotChange(index, old.clone(), send);
        this.routeOverflow(parts[1]);
        return true;
    }

    // 强制回滚不检查旧值。收纳袋扫描会读嵌套库存，只在有其他收纳袋写入时重试扫描。
    // Force restores skip the precondition. Scan nested bundles outside the lock and retry only the scan.
    private Item commitSlot(int index, SlotChange change, Item item) {
        if (item != null) ensureStackNetId(item);
        while (true) {
            long revision = this.bundleRevision;
            if (change != null && !change.forced && this instanceof BundleInventory inventory
                    && !inventory.fits(change)) return null;
            if (item instanceof ItemBundle bundle) this.ensureUniqueBundleId(index, bundle);
            Item stored = item == null || item.isNull() ? null : item.clone();
            synchronized (this.slots) {
                if (revision != this.bundleRevision) continue;
                if (change != null && !this.acceptChange(index, change)) return null;
                Item old = this.storeSlot(index, stored);
                return old == null ? air : old;
            }
        }
    }

    private boolean acceptChange(int index, SlotChange change) {
        if (this.matchesOriginal(index, change)) return this.canCommit(index, change);
        // 已经触发的事件可能有外部副作用。Never replay a dispatched event.
        change.retry = change.eventOwner == null;
        return false;
    }

    final boolean matchesOriginal(int index, SlotChange change) {
        Item current = this.slotValues.get(index);
        if (current != null && current.isNull()) current = null;
        change.retry = current != change.original;
        return !change.retry;
    }

    boolean canCommit(int index, SlotChange change) {
        return true;
    }

    Item storeSlot(int index, Item stored) {
        Item old = stored == null ? this.slotValues.remove(index) : this.slotValues.put(index, stored);
        if (stored instanceof ItemBundle || this instanceof BundleInventory) this.bundleRevision++;
        return old;
    }

    Item fireSlotChange(int index, SlotChange change, Item item) {
        EntityInventoryChangeEvent event = new EntityInventoryChangeEvent(change.eventOwner, change.eventBefore, item, index);
        Server.getInstance().getPluginManager().callEvent(event);
        if (event.isCancelled()) {
            this.sendSlot(index, this.getViewers());
            return null;
        }
        return event.getNewItem();
    }

    /**
     * 把超叠堆拆分为"本槽合法数量 + 溢出"，不动调用方传入的对象。
     * 返回数组：[0] 应写入本槽的堆（原对象或克隆），[1] 溢出堆或 null。
     * <p>
     * Split an overstacked item into the legal per-slot amount plus overflow,
     * without mutating the caller's object. Returns [the stack to store in
     * this slot (original object or a clone), the overflow or null].
     */
    protected final Item[] splitOverstack(Item item) {
        // 用 getter 而非字段：ShelfInventory 等覆写 getMaxStackSize() 收紧单槽上限
        // Use the getter, not the field: ShelfInventory etc. override getMaxStackSize()
        int limit = Math.min(item.getMaxStackSize(), this.getMaxStackSize());
        if (item.getCount() <= limit || limit <= 0) {
            return new Item[]{item, null};
        }
        Item capped = item.clone();
        capped.setCount(limit);
        Item overflow = item.clone();
        overflow.setCount(item.getCount() - limit);
        // 溢出是服务端新产生的堆，清零 netId 让下游 setItem 重新分配；
        // 否则克隆与封顶堆共享同一 netId，破坏 SAI 的堆唯一标识
        overflow.setStackNetId(0);
        return new Item[]{capped, overflow};
    }

    /**
     * 溢出部分先尝试装回本库存，装不下再在世界掉落；无位置可掉的
     * （虚拟库存）记 warn 后丢弃，保证超叠永远不会留在单个槽位里。
     * <p>
     * Route overflow back into this inventory first, then drop it in the
     * world; if there is nowhere to drop (virtual inventory), warn and discard
     * so an overstack never stays in a single slot.
     */
    protected final void routeOverflow(Item overflow) {
        if (overflow == null || overflow.isNull() || overflow.getCount() <= 0) {
            return;
        }
        for (Item drop : this.addItem(overflow)) {
            if (drop == null || drop.getCount() <= 0) {
                continue;
            }
            InventoryHolder holder = this.getHolder();
            Level level = null;
            Vector3 pos = null;
            if (holder instanceof Entity entity) {
                level = entity.getLevel();
                pos = entity;
            } else if (holder instanceof BlockEntity blockEntity) {
                level = blockEntity.getLevel();
                pos = blockEntity;
            }
            if (level != null && pos != null) {
                level.dropItem(pos, drop);
            } else {
                log.warn("Discarded overstack overflow of {}x item id {} from inventory without a droppable location",
                        drop.getCount(), drop.getId());
            }
        }
    }

    @Override
    @ApiStatus.Internal
    public void setItemForce(int index, Item item) {
        if (index < 0 || index >= this.size) return;
        Item[] parts = item == null ? new Item[2] : splitOverstack(item);
        Item old = this.commitSlot(index, null, parts[0]);
        if (this.getHolder() instanceof BlockEntity block) block.setDirty();
        this.onSlotChange(index, old.clone(), false);
        this.routeOverflowForce(parts[1]);
    }

    /**
     * setItemForce 专用的溢出处理：契约要求不触发事件、不发网络包、
     * 不产生世界掉落，因此绕过 addItem/setItem，按堆叠上限分块直接
     * 写入空槽；装不下的记 warn 丢弃。
     * <p>
     * Overflow handling for setItemForce: the contract forbids events, network
     * packets and world drops, so chunks of up to the stack limit are written
     * straight into empty slots, bypassing addItem/setItem; whatever does not
     * fit is discarded with a warning.
     */
    protected final void routeOverflowForce(Item overflow) {
        if (overflow == null || overflow.isNull() || overflow.getCount() <= 0) {
            return;
        }
        int limit = Math.min(overflow.getMaxStackSize(), this.getMaxStackSize());
        if (limit <= 0) {
            return;
        }
        for (int i = 0; i < this.getSize() && overflow.getCount() > 0; ++i) {
            this.fillForcedSlot(i, overflow, false);
        }
        for (int i = 0; i < this.getSize() && overflow.getCount() > 0; ++i) {
            this.fillForcedSlot(i, overflow, true);
        }
        if (overflow.getCount() > 0) {
            log.warn("Discarded {}x item id {} overflowing setItemForce into a full inventory",
                    overflow.getCount(), overflow.getId());
        }
    }

    private void fillForcedSlot(int index, Item overflow, boolean empty) {
        SlotChange change;
        do {
            Item old = this.getUnclonedItem(index);
            if (empty != old.isNull() || (!empty && !overflow.equals(old))) return;
            int limit = Math.min(overflow.getMaxStackSize(), this.getMaxStackSize());
            int amount = Math.min(limit - old.getCount(), overflow.getCount());
            if (amount <= 0) return;
            Item stored = (empty ? overflow : old).clone();
            stored.setCount(old.getCount() + amount);
            change = new SlotChange(old, stored);
            change.forced = true;
            if (this.commitSlot(index, change, stored) != null) {
                overflow.setCount(overflow.getCount() - amount);
                this.onSlotChange(index, old.clone(), false);
            }
        } while (change.retry);
    }

    @Override
    public boolean contains(Item item) {
        int count = Math.max(1, item.getCount());
        boolean checkDamage = item.hasMeta() && item.getDamage() >= 0;
        boolean checkTag = item.getCompoundTag() != null;
        for (Item i : this.getContents().values()) {
            if (item.equals(i, checkDamage, checkTag)) {
                count -= i.getCount();
                if (count <= 0) {
                    return true;
                }
            }
        }

        return false;
    }

    @Override
    public Map<Integer, Item> all(Item item) {
        Map<Integer, Item> slots = new HashMap<>();
        boolean checkDamage = item.hasMeta() && item.getDamage() >= 0;
        boolean checkTag = item.getCompoundTag() != null;
        for (Map.Entry<Integer, Item> entry : this.getContents().entrySet()) {
            if (item.equals(entry.getValue(), checkDamage, checkTag)) {
                slots.put(entry.getKey(), entry.getValue());
            }
        }

        return slots;
    }

    @Override
    public void remove(Item item) {
        boolean checkDamage = item.hasMeta();
        boolean checkTag = item.getCompoundTag() != null;
        for (Map.Entry<Integer, Item> entry : this.getContents().entrySet()) {
            if (item.equals(entry.getValue(), checkDamage, checkTag)) {
                this.clear(entry.getKey());
            }
        }
    }

    @Override
    public int first(Item item, boolean exact) {
        int count = Math.max(1, item.getCount());
        boolean checkDamage = item.hasMeta();
        boolean checkTag = item.getCompoundTag() != null;
        for (Map.Entry<Integer, Item> entry : this.getContents().entrySet()) {
            if (item.equals(entry.getValue(), checkDamage, checkTag) && (entry.getValue().getCount() == count || (!exact && entry.getValue().getCount() > count))) {
                return entry.getKey();
            }
        }

        return -1;
    }

    @Override
    public int firstEmpty(Item item) {
        for (int i = 0; i < this.size; ++i) {
            if (this.getItem(i).getId() == Item.AIR) {
                return i;
            }
        }

        return -1;
    }

    @Override
    public void decreaseCount(int slot) {
        SlotChange change;
        do {
            Item original = this.observedSlot(slot);
            Item current = this.directSlotRead ? original : this.getItem(slot);
            if (current.isNull()) return;
            Item next = current.clone();
            next.setCount(next.getCount() - 1);
            change = new SlotChange(original, next);
            change.apply(this, slot);
        } while (change.retry);
    }

    @Override
    public boolean canAddItem(Item item) {
        synchronized (this.slots) {
            int count = item.getCount();
            boolean checkDamage = item.hasMeta();
            boolean checkTag = item.getCompoundTag() != null;
            // The stack limit of the item being added, not of whatever occupies the slot right now:
            // an empty slot holds air, and air stacks to 64 even when the incoming item does not.
            int maxStackSize = Math.min(item.getMaxStackSize(), this.getMaxStackSize());
            int i1 = this.getSize();
            for (int i = 0; i < i1; ++i) {
                Item slot = this.getItemFast(i);
                boolean empty = slot.getId() == Item.AIR;
                if (!empty && !item.equals(slot, checkDamage, checkTag)) continue;
                count -= empty ? maxStackSize : Math.max(0, maxStackSize - slot.getCount());

                if (count <= 0) {
                    return true;
                }
            }

            return false;
        }
    }

    @Override
    public boolean allowedToAdd(Item item) {
        return true;
    }

    // 被监听器拒绝的数量要退给调用方，不能再换一格尝试。其余数量仍可正常分配。
    // Return vetoed units to the caller without offering them to another slot. Keep processing the rest.
    private static final class StackTransfer {
        final Item remaining;
        int pending;

        StackTransfer(Item item) {
            this.remaining = item.clone();
            this.pending = item.getCount();
        }

        void record(int amount, SlotChange change, boolean accepted) {
            if (change.retry) return;
            if (accepted) this.remaining.setCount(this.remaining.getCount() - amount);
            // 委托写入可能复制物品，外层只能看到返回值。A delegated write can hide its event behind a copy.
            if (accepted || change.eventOwner != null || !change.target.directSlotRead) this.pending -= amount;
        }

        Item[] leftovers() {
            return this.remaining.isNull() ? Item.EMPTY_ARRAY : new Item[]{this.remaining};
        }
    }

    @Override
    public Item[] addItem(Item... slots) {
        if (slots.length != 1) return this.transferMultiple(slots, true);
        if (slots[0].isNull()) return Item.EMPTY_ARRAY;
        StackTransfer source = new StackTransfer(slots[0]);
        for (int i = 0; source.pending > 0 && i < this.getSize(); i++) this.fillSlot(i, source, false);
        for (int i = 0; source.pending > 0 && i < this.getSize(); i++) this.fillSlot(i, source, true);
        return source.leftovers();
    }

    @Override
    public Item[] removeItem(Item... slots) {
        if (slots.length != 1) return this.transferMultiple(slots, false);
        if (slots[0].isNull()) return Item.EMPTY_ARRAY;
        StackTransfer requested = new StackTransfer(slots[0]);
        for (int i = 0; requested.pending > 0 && i < this.size; i++) this.removeFromSlot(i, requested);
        return requested.leftovers();
    }

    private Item[] transferMultiple(Item[] items, boolean adding) {
        List<StackTransfer> transfers = new ArrayList<>(items.length);
        for (Item item : items) {
            if (!item.isNull()) transfers.add(new StackTransfer(item));
        }
        int active = transfers.size();
        int size = adding ? this.getSize() : this.size;
        for (int i = 0; active > 0 && i < size; i++) {
            for (StackTransfer transfer : transfers) {
                if (transfer.pending == 0) continue;
                if (adding) this.fillSlot(i, transfer, false);
                else this.removeFromSlot(i, transfer);
                if (transfer.pending == 0) active--;
            }
        }
        int next = 0;
        for (int i = 0; adding && i < size; i++) {
            while (next < transfers.size() && transfers.get(next).pending == 0) next++;
            if (next == transfers.size()) break;
            this.fillSlot(i, transfers.get(next), true);
        }
        List<Item> leftovers = new ArrayList<>();
        for (StackTransfer transfer : transfers) {
            if (!transfer.remaining.isNull()) leftovers.add(transfer.remaining);
        }
        return leftovers.toArray(Item.EMPTY_ARRAY);
    }

    private void fillSlot(int index, StackTransfer source, boolean empty) {
        SlotChange change;
        do {
            Item original = this.observedSlot(index);
            Item current = this.directSlotRead ? original : this.getItem(index);
            if (empty != current.isNull() || (!empty && !source.remaining.equals(current))) return;
            int limit = Math.min(source.remaining.getMaxStackSize(), this.getMaxStackSize());
            int count = empty ? 0 : current.getCount();
            int amount = Math.min(limit - count, source.pending);
            if (amount <= 0) return;
            Item next = (empty ? source.remaining : current).clone();
            next.setCount(count + amount);
            change = new SlotChange(original, next);
            boolean accepted = change.apply(this, index);
            source.record(amount, change, accepted);
        } while (change.retry);
    }

    private void removeFromSlot(int index, StackTransfer requested) {
        SlotChange change;
        do {
            Item original = this.observedSlot(index);
            Item current = this.directSlotRead ? original : this.getItem(index);
            if (current.isNull() || !requested.remaining.equals(current, current.hasMeta(), current.getCompoundTag() != null)) return;
            int amount = Math.min(current.getCount(), requested.pending);
            Item next = current.clone();
            next.setCount(current.getCount() - amount);
            change = new SlotChange(original, next);
            boolean accepted = change.apply(this, index);
            requested.record(amount, change, accepted);
        } while (change.retry);
    }

    @Override
    public boolean clear(int index, boolean send) {
        return this.changeSlot(index, this.beginChange(index, null), send);
    }

    @Override
    public void clearAll() {
        for (Integer index : this.getContents().keySet()) {
            this.clear(index);
        }
    }

    @Override
    public Set<Player> getViewers() {
        return viewers;
    }

    @Override
    public InventoryHolder getHolder() {
        return holder;
    }

    protected void ensureUniqueBundleId(int targetSlot, ItemBundle bundle) {
        HashSet<Integer> existingBundleIds = new HashSet<>();
        for (var entry : this.getContents().entrySet()) {
            if (entry.getKey() != targetSlot) {
                collectBundleIds(entry.getValue(), existingBundleIds, new HashSet<>());
            }
        }
        while (existingBundleIds.contains(bundle.getBundleId())) {
            bundle.assignNewBundleId();
        }
    }

    private void collectBundleIds(Item item, Set<Integer> bundleIds, Set<Integer> visitedBundleIds) {
        if (!(item instanceof ItemBundle bundle)) {
            return;
        }
        int currentId = bundle.getBundleId();
        if (!visitedBundleIds.add(currentId)) {
            return;
        }
        bundleIds.add(currentId);
        for (Item nested : bundle.getInventory().getContents().values()) {
            collectBundleIds(nested, bundleIds, visitedBundleIds);
        }
    }

    @Override
    public void setMaxStackSize(int maxStackSize) {
        this.maxStackSize = maxStackSize;
    }

    @Override
    public boolean open(Player who) {
        InventoryOpenEvent ev = new InventoryOpenEvent(this, who);
        who.getServer().getPluginManager().callEvent(ev);
        if (ev.isCancelled()) {
            return false;
        }
        this.onOpen(who);

        return true;
    }

    @Override
    public void close(Player who) {
        this.onClose(who);
    }

    @Override
    public void onOpen(Player who) {
        this.viewers.add(who);
        if (isContainerVibrationSource() && this.holder instanceof cn.nukkit.level.Position pos) {
            who.getLevel().getVibrationManager().callVibrationEvent(
                    new cn.nukkit.level.vibration.VibrationEvent(who, pos.add(0.5, 0.5, 0.5), cn.nukkit.level.vibration.VibrationType.CONTAINER_OPEN));
        }
    }

    @Override
    public void onClose(Player who) {
        this.viewers.remove(who);
        if (isContainerVibrationSource() && this.holder instanceof cn.nukkit.level.Position pos) {
            who.getLevel().getVibrationManager().callVibrationEvent(
                    new cn.nukkit.level.vibration.VibrationEvent(who, pos.add(0.5, 0.5, 0.5), cn.nukkit.level.vibration.VibrationType.CONTAINER_CLOSE));
        }
    }

    /**
     * Whether opening/closing this inventory emits a vibration (genuine container types only).
     */
    protected boolean isContainerVibrationSource() {
        return switch (this.type) {
            case CHEST, ENDER_CHEST, DOUBLE_CHEST, FURNACE, BLAST_FURNACE, SMOKER, BREWING_STAND,
                    DISPENSER, DROPPER, HOPPER, SHULKER_BOX, BARREL, CRAFTER,
                    MINECART_CHEST, MINECART_HOPPER, CHEST_BOAT -> true;
            default -> false;
        };
    }

    @Override
    public void onSlotChange(int index, Item before, boolean send) {
        if (send) {
            this.sendSlot(index, this.getViewers());
        }
    }

    @Override
    public void sendContents(Player player) {
        this.sendContents(new Player[]{player});
    }

    @Override
    public void sendContents(Player... players) {
        if (players.length == 0) return;
        InventoryContentPacket pk = new InventoryContentPacket();
        pk.slots = new Item[this.getSize()];
        for (int i = 0; i < this.getSize(); ++i) {
            pk.slots[i] = this.getItem(i);
        }

        if (Server.getInstance().minimumProtocol <= ProtocolInfo.v1_1_0) {
            ContainerSetContentPacket_v113 pk2 = new ContainerSetContentPacket_v113();
            pk2.slots = pk.slots.clone();
            for (Player player : players) {
                if (player.protocol > ProtocolInfo.v1_1_0) {
                    continue;
                }
                pk2.eid = player.getId();
                int id = player.getWindowId(this);
                if (id == -1 || !player.spawned) {
                    this.close(player);
                    continue;
                }
                pk2.windowid = (byte) id;
                player.dataPacket(pk2);
            }
        }

        for (Player player : players) {
            if (player.protocol < ProtocolInfo.v1_2_0) {
                continue;
            }
            int id = player.getWindowId(this);
            if (id == -1) {
                this.close(player);
                continue;
            }
            pk.inventoryId = id;
            pk.containerNameData = this.resolveFullContainerName(0);
            player.dataPacket(pk);
        }
    }

    @Override
    public boolean isFull() {
        synchronized (this.slots) {
            if (this.slotValues.size() < this.getSize()) {
                return false;
            }

            for (Item item : this.slotValues.values()) {
                if (item == null || item.getId() == 0 || item.getCount() < item.getMaxStackSize() || item.getCount() < this.maxStackSize) {
                    return false;
                }
            }

            return true;
        }
    }

    @Override
    public boolean isEmpty() {
        if (this.maxStackSize <= 0) {
            return false;
        }

        synchronized (this.slots) {
            for (Item item : this.slotValues.values()) {
                if (item != null && item.getId() != 0 && item.getCount() > 0) {
                    return false;
                }
            }
        }

        return true;
    }

    public int getFreeSpace(Item item) {
        int maxStackSize = Math.min(item.getMaxStackSize(), this.maxStackSize);
        int space = (this.getSize() - this.slots.size()) * maxStackSize;

        for (Item slot : this.getContents().values()) {
            if (slot == null || slot.getId() == 0) {
                space += maxStackSize;
                continue;
            }

            if (slot.equals(item, true, true)) {
                space += maxStackSize - slot.getCount();
            }
        }

        return space;
    }

    @Override
    public void sendContents(Collection<Player> players) {
        this.sendContents(players.toArray(Player.EMPTY_ARRAY));
    }

    @Override
    public void sendSlot(int index, Player player) {
        this.sendSlotTo(index, player);
    }

    private void sendSlotTo(int index, Player player) {
        int id = player.getWindowId(this);
        if (id == -1) {
            this.close(player);
            return;
        }

        Item item = this.getItem(index);
        if (player.protocol >= ProtocolInfo.v1_2_0) {
            InventorySlotPacket pk = new InventorySlotPacket();
            pk.slot = index;
            pk.item = item;
            pk.inventoryId = id;
            pk.containerNameData = this.resolveFullContainerName(index);
            player.dataPacket(pk);
        } else {
            ContainerSetSlotPacket_v113 pk = new ContainerSetSlotPacket_v113();
            pk.slot = index;
            pk.item = item;
            pk.windowid = (byte) id;
            player.dataPacket(pk);
        }
    }

    @Override
    public void sendSlot(int index, Player... players) {
        if (players.length == 0) return;
        Item item = this.getItem(index);

        InventorySlotPacket pk = new InventorySlotPacket();
        pk.slot = index;
        pk.item = item;
        pk.containerNameData = this.resolveFullContainerName(index);

        ContainerSetSlotPacket_v113 pk2 = null;

        for (Player player : players) {
            int id = player.getWindowId(this);
            if (id == -1) {
                this.close(player);
                continue;
            }
            if (player.protocol >= ProtocolInfo.v1_2_0) {
                pk.inventoryId = id;
                player.dataPacket(pk);
            } else {
                if (pk2 == null) {
                    pk2 = new ContainerSetSlotPacket_v113();
                    pk2.slot = index;
                    pk2.item = item.clone();
                }
                pk2.windowid = id;
                player.dataPacket(pk2);
            }
        }
    }

    @Override
    public void sendSlot(int index, Collection<Player> players) {
        this.sendSlot(index, players.toArray(Player.EMPTY_ARRAY));
    }

    @Override
    public InventoryType getType() {
        return type;
    }

    protected FullContainerName resolveFullContainerName(int index) {
        return new FullContainerName(resolveContainerSlotType(index), null);
    }

    protected ContainerSlotType resolveContainerSlotType(int index) {
        return switch (this.type) {
            case PLAYER -> {
                if (index < 9) {
                    yield ContainerSlotType.HOTBAR;
                }
                if (index < 36) {
                    yield ContainerSlotType.INVENTORY;
                }
                yield ContainerSlotType.ARMOR;
            }
            case OFFHAND -> ContainerSlotType.OFFHAND;
            case ENTITY_ARMOR -> ContainerSlotType.ARMOR;
            case BARREL -> ContainerSlotType.BARREL;
            case SHULKER_BOX -> ContainerSlotType.SHULKER_BOX;
            case FURNACE -> switch (index) {
                case 0 -> ContainerSlotType.FURNACE_INGREDIENT;
                case 1 -> ContainerSlotType.FURNACE_FUEL;
                default -> ContainerSlotType.FURNACE_RESULT;
            };
            case BLAST_FURNACE -> switch (index) {
                case 0 -> ContainerSlotType.BLAST_FURNACE_INGREDIENT;
                case 1 -> ContainerSlotType.FURNACE_FUEL;
                default -> ContainerSlotType.FURNACE_RESULT;
            };
            case SMOKER -> switch (index) {
                case 0 -> ContainerSlotType.SMOKER_INGREDIENT;
                case 1 -> ContainerSlotType.FURNACE_FUEL;
                default -> ContainerSlotType.FURNACE_RESULT;
            };
            case BREWING_STAND -> {
                if (index == 0) {
                    yield ContainerSlotType.BREWING_INPUT;
                }
                if (index == 4) {
                    yield ContainerSlotType.BREWING_FUEL;
                }
                yield ContainerSlotType.BREWING_RESULT;
            }
            case BEACON -> ContainerSlotType.BEACON_PAYMENT;
            case TRADING -> switch (index) {
                case 0 -> ContainerSlotType.TRADE2_INGREDIENT_1;
                case 1 -> ContainerSlotType.TRADE2_INGREDIENT_2;
                default -> ContainerSlotType.TRADE2_RESULT;
            };
            case HORSE -> index <= HorseInventory.SLOT_ARMOR ? ContainerSlotType.HORSE_EQUIP : ContainerSlotType.LEVEL_ENTITY;
            case UI -> ContainerSlotType.CRAFTING_INPUT;
            default -> ContainerSlotType.LEVEL_ENTITY;
        };
    }
}
