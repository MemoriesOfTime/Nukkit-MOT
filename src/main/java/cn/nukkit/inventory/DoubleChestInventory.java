package cn.nukkit.inventory;

import cn.nukkit.Player;
import cn.nukkit.blockentity.BlockEntityChest;
import cn.nukkit.item.Item;
import cn.nukkit.level.Level;
import cn.nukkit.network.protocol.BlockEventPacket;
import cn.nukkit.network.protocol.InventorySlotPacket;
import cn.nukkit.network.protocol.LevelSoundEventPacket;
import cn.nukkit.network.protocol.types.inventory.ContainerSlotType;
import cn.nukkit.network.protocol.types.inventory.FullContainerName;
import org.jetbrains.annotations.ApiStatus;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * @author MagicDroidX
 * Nukkit Project
 */
public class DoubleChestInventory extends ContainerInventory implements InventoryHolder {

    private final ChestInventory left;
    private final ChestInventory right;

    public DoubleChestInventory(BlockEntityChest left, BlockEntityChest right) {
        super(null, InventoryType.DOUBLE_CHEST);
        this.holder = this;

        this.left = left.getRealInventory();
        this.left.setDoubleInventory(this);

        this.right = right.getRealInventory();
        this.right.setDoubleInventory(this);
        this.directSlotRead &= this.left.directSlotRead && this.right.directSlotRead;

        Map<Integer, Item> items = new HashMap<>();
        // First we add the items from the left chest
        for (int idx = 0; idx < this.left.getSize(); idx++) {
            if (this.left.getContents().containsKey(idx)) { // Don't forget to skip empty slots!
                items.put(idx, this.left.getContents().get(idx));
            }
        }
        // And them the items from the right chest
        for (int idx = 0; idx < this.right.getSize(); idx++) {
            if (this.right.getContents().containsKey(idx)) { // Don't forget to skip empty slots!
                items.put(idx + this.left.getSize(), this.right.getContents().get(idx)); // idx + this.left.getSize() so we don't overlap left chest items
            }
        }

        this.setContents(items);
    }

    @Override
    public Inventory getInventory() {
        return this;
    }

    @Override
    public BlockEntityChest getHolder() {
        return this.left.getHolder();
    }

    @Override
    public Item getItem(int index) {
        return index < this.left.getSize() ? this.left.getItem(index) : this.right.getItem(index - this.left.getSize());
    }

    @Override
    public Item getItemFast(int index) {
        int offset = this.left.getSize();
        return index < offset ? this.left.getItemFast(index) : this.right.getItemFast(index - offset);
    }

    @Override
    @ApiStatus.Internal
    public Item getUnclonedItem(int index) {
        return index < this.left.getSize()
                ? this.left.getUnclonedItem(index)
                : this.right.getUnclonedItem(index - this.left.getSize());
    }

    @Override
    void bindSlot(SlotChange change, int index) {
        int offset = this.left.getSize();
        if (index < offset) this.left.bindSlot(change, index);
        else this.right.bindSlot(change, index - offset);
    }

    @Override
    public boolean setItem(int index, Item item, boolean send) {
        return index < this.left.getSize() ? this.left.setItem(index, item, send) : this.right.setItem(index - this.left.getSize(), item, send);
    }

    @Override
    @ApiStatus.Internal
    public void setItemForce(int index, Item item) {
        if (index < this.left.getSize()) {
            this.left.setItemForce(index, item);
        } else {
            this.right.setItemForce(index - this.left.getSize(), item);
        }
    }

    @Override
    public boolean clear(int index) {
        return this.clear(index, true);
    }

    @Override
    public boolean clear(int index, boolean send) {
        return index < this.left.getSize() ? this.left.clear(index, send) : this.right.clear(index - this.left.getSize(), send);
    }

    @Override
    public boolean isEmpty() {
        return this.left.isEmpty() && this.right.isEmpty();
    }

    @Override
    public boolean isFull() {
        for (int i = 0; i < this.getSize(); i++) {
            Item slot = this.getItemFast(i);
            if (slot.isNull() || slot.getCount() < Math.min(slot.getMaxStackSize(), this.getMaxStackSize())) {
                return false;
            }
        }
        return true;
    }

    @Override
    public int getFreeSpace(Item item) {
        int limit = Math.min(item.getMaxStackSize(), this.getMaxStackSize());
        int space = 0;
        for (int i = 0; i < this.getSize(); i++) {
            Item slot = this.getItemFast(i);
            if (slot.isNull()) {
                space += limit;
            } else if (slot.equals(item)) {
                space += Math.max(0, limit - slot.getCount());
            }
        }
        return space;
    }

    @Override
    public Map<Integer, Item> getContents() {
        Map<Integer, Item> contents = new HashMap<>();

        for (int i = 0; i < this.getSize(); ++i) {
            Item item = this.getItemFast(i);
            if (!item.isNull()) {
                contents.put(i, item.clone());
            }
        }

        return contents;
    }

    @Override
    public void setContents(Map<Integer, Item> items) {
        if (items.size() > this.size) {
            Map<Integer, Item> newItems = new HashMap<>();
            for (int i = 0; i < this.size; i++) {
                newItems.put(i, items.get(i));
            }
            items = newItems;
        }

        // 与 BaseInventory.setContents 相同：溢出延后到槽位定稿后再装
        // Same as BaseInventory.setContents: route overflow after slots are final
        List<Item> deferredOverflow = new ArrayList<>();
        for (int i = 0; i < this.size; i++) {
            if (!items.containsKey(i)) {
                if (i < this.left.size) {
                    if (this.left.slots.containsKey(i)) {
                        this.clear(i);
                    }
                } else if (this.right.slots.containsKey(i - this.left.size)) {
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
    public void onOpen(Player who) {
        super.onOpen(who);
        this.left.viewers.add(who);
        this.right.viewers.add(who);
        this.left.checkTrappedChest();
        this.right.checkTrappedChest();

        if (this.getViewers().size() == 1) {
            Level level = this.left.getHolder().getLevel();
            if (level != null) {
                BlockEventPacket pk1 = new BlockEventPacket();
                pk1.x = (int) this.left.getHolder().getX();
                pk1.y = (int) this.left.getHolder().getY();
                pk1.z = (int) this.left.getHolder().getZ();
                pk1.eventType = 1;
                pk1.eventData = 1;

                BlockEventPacket pk2 = new BlockEventPacket();
                pk2.x = (int) this.right.getHolder().getX();
                pk2.y = (int) this.right.getHolder().getY();
                pk2.z = (int) this.right.getHolder().getZ();
                pk2.eventType = 1;
                pk2.eventData = 1;

                level.addLevelSoundEvent(this.left.getHolder().add(0.5, 0.5, 0.5), LevelSoundEventPacket.SOUND_CHEST_OPEN);
                level.addChunkPacket((int) this.left.getHolder().getX() >> 4, (int) this.left.getHolder().getZ() >> 4, pk1);
                level.addChunkPacket((int) this.right.getHolder().getX() >> 4, (int) this.right.getHolder().getZ() >> 4, pk2);
            }
        }
    }

    @Override
    public void onClose(Player who) {
        if (this.getViewers().size() == 1) {
            Level level = this.right.getHolder().getLevel();
            if (level != null) {
                BlockEventPacket pk1 = new BlockEventPacket();
                pk1.x = (int) this.right.getHolder().getX();
                pk1.y = (int) this.right.getHolder().getY();
                pk1.z = (int) this.right.getHolder().getZ();
                pk1.eventType = 1;
                pk1.eventData = 0;

                BlockEventPacket pk2 = new BlockEventPacket();
                pk2.x = (int) this.left.getHolder().getX();
                pk2.y = (int) this.left.getHolder().getY();
                pk2.z = (int) this.left.getHolder().getZ();
                pk2.eventType = 1;
                pk2.eventData = 0;

                level.addLevelSoundEvent(this.left.getHolder().add(0.5, 0.5, 0.5), LevelSoundEventPacket.SOUND_CHEST_CLOSED);
                level.addChunkPacket((int) this.right.getHolder().getX() >> 4, (int) this.right.getHolder().getZ() >> 4, pk1);
                level.addChunkPacket((int) this.left.getHolder().getX() >> 4, (int) this.left.getHolder().getZ() >> 4, pk2);
            }
        }

        this.left.viewers.remove(who);
        this.right.viewers.remove(who);
        super.onClose(who);
        this.left.checkTrappedChest();
        this.right.checkTrappedChest();
    }

    public ChestInventory getLeftSide() {
        return this.left;
    }

    public ChestInventory getRightSide() {
        return this.right;
    }

    public void sendSlot(Inventory inv, int index, Player... players) {
        if (players.length == 0) return;
        InventorySlotPacket pk = new InventorySlotPacket();
        pk.slot = inv == this.right ? this.left.getSize() + index : index;
        pk.item = inv.getItem(index).clone();

        for (Player player : players) {
            int id = player.getWindowId(this);
            if (id == -1) {
                this.close(player);
                continue;
            }
            pk.inventoryId = id;
            pk.containerNameData = new FullContainerName(ContainerSlotType.LEVEL_ENTITY, null);
            player.dataPacket(pk);
        }
    }
}
