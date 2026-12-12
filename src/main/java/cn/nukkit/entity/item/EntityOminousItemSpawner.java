package cn.nukkit.entity.item;

import cn.nukkit.entity.Entity;
import cn.nukkit.entity.data.IntEntityData;
import cn.nukkit.entity.data.NBTEntityData;
import cn.nukkit.event.entity.EntityDamageEvent;
import cn.nukkit.item.Item;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.nbt.NBTIO;
import cn.nukkit.nbt.tag.CompoundTag;

import java.util.concurrent.ThreadLocalRandom;

/**
 * 试炼密室的不祥物品发射器，倒计时结束后掉落携带的物品。
 * <p>
 * The Trial Chamber's ominous item spawner; drops its item when the countdown ends.
 * <p>
 * 改编自 Nukkit-EC（<a href="https://github.com/EaseCation/Nukkit">EaseCation/Nukkit</a>）。
 * <p>
 * Adapted from Nukkit-EC (<a href="https://github.com/EaseCation/Nukkit">EaseCation/Nukkit</a>).
 */
public class EntityOminousItemSpawner extends Entity {

    public static final int NETWORK_ID = 145;

    private static final String TAG_ITEM = "item";
    private static final String TAG_TICKS = "ticks_before_removal";

    private Item item = Item.AIR_ITEM;
    private int ticksBeforeRemoval;

    public EntityOminousItemSpawner(FullChunk chunk, CompoundTag nbt) {
        super(chunk, nbt);
    }

    @Override
    public int getNetworkId() {
        return NETWORK_ID;
    }

    @Override
    public float getWidth() {
        return 0.5f;
    }

    @Override
    public float getHeight() {
        return 0.5f;
    }

    @Override
    protected void initEntity() {
        super.initEntity();

        if (this.namedTag.containsCompound(TAG_ITEM)) {
            this.item = NBTIO.getItemHelper(this.namedTag.getCompound(TAG_ITEM));
        }
        this.setDataProperty(new NBTEntityData(DATA_DISPLAY_ITEM, NBTIO.putItemHelper(this.item)));

        this.ticksBeforeRemoval = this.namedTag.contains(TAG_TICKS)
                ? this.namedTag.getInt(TAG_TICKS)
                : ThreadLocalRandom.current().nextInt(3 * 20, 6 * 20 + 1);
        this.setDataProperty(new IntEntityData(DATA_TICKS_BEFORE_REMOVAL, this.ticksBeforeRemoval));
    }

    @Override
    public void saveNBT() {
        super.saveNBT();
        this.namedTag.putCompound(TAG_ITEM, NBTIO.putItemHelper(this.item));
        this.namedTag.putInt(TAG_TICKS, this.ticksBeforeRemoval);
    }

    @Override
    public boolean attack(EntityDamageEvent source) {
        return source.getCause() == EntityDamageEvent.DamageCause.VOID && super.attack(source);
    }

    @Override
    public boolean canCollide() {
        return false;
    }

    @Override
    public boolean canBeMovedByCurrents() {
        return false;
    }

    @Override
    public boolean doesTriggerPressurePlate() {
        return false;
    }

    @Override
    public boolean onUpdate(int currentTick) {
        if (this.closed) {
            return false;
        }

        int tickDiff = currentTick - this.lastUpdate;
        if (tickDiff <= 0 && !this.justCreated) {
            return true;
        }
        this.lastUpdate = currentTick;

        this.ticksBeforeRemoval -= tickDiff;
        if (this.ticksBeforeRemoval > 0) {
            return true;
        }

        if (this.level != null && this.item != null && !this.item.isNull()) {
            this.level.dropItem(this, this.item);
        }
        this.close();
        return false;
    }

    public Item getItem() {
        return this.item;
    }

    public void setItem(Item item) {
        this.item = item == null ? Item.AIR_ITEM : item;
        this.setDataProperty(new NBTEntityData(DATA_DISPLAY_ITEM, NBTIO.putItemHelper(this.item)));
    }

    public int getTicksBeforeRemoval() {
        return this.ticksBeforeRemoval;
    }

    public void setTicksBeforeRemoval(int ticks) {
        this.ticksBeforeRemoval = ticks;
        this.setDataProperty(new IntEntityData(DATA_TICKS_BEFORE_REMOVAL, ticks));
    }

    @Override
    public String getName() {
        return "Ominous Item Spawner";
    }
}
