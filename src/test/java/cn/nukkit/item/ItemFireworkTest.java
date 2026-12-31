package cn.nukkit.item;

import cn.nukkit.inventory.BaseInventory;
import cn.nukkit.inventory.InventoryType;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.utils.DyeColor;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 克隆物品会从已序列化的 NBT 重新读取烟花效果。
 * <p>
 * Cloning an item reloads firework effects from serialized NBT.
 * <p>
 * Adapted from CloudburstMC/Nukkit (<a href="https://github.com/CloudburstMC/Nukkit/pull/2306">#2306</a>)
 */
class ItemFireworkTest {

    @Test
    void clearingExplosionsPersistsWithoutChangingFlight() {
        ItemFirework rocket = new ItemFirework();
        rocket.setFlight(3);
        rocket.addExplosion(new ItemFirework.FireworkExplosion().addColor(DyeColor.RED));
        assertEquals(1, rocket.clone().getNamedTag().getCompound("Fireworks").getList("Explosions").size());

        rocket.clearExplosions();

        CompoundTag saved = rocket.clone().getNamedTag().getCompound("Fireworks");
        assertEquals(0, saved.getList("Explosions").size());
        assertEquals(3, saved.getByte("Flight"));
    }

    @Test
    void clearingFlightOnlyRocketKeepsItStackableWithTheOriginal() {
        ItemFirework rocket = new ItemFirework();
        rocket.setNamedTag(new CompoundTag().putCompound("Fireworks", new CompoundTag().putByte("Flight", 2)));
        BaseInventory inventory = new BaseInventory(null, InventoryType.CHEST, Map.of(0, rocket.clone()), 1) {};

        rocket.clearExplosions();

        assertEquals(0, inventory.addItem(rocket).length);
        assertEquals(2, inventory.getItem(0).getCount());
        assertFalse(rocket.getNamedTag().getCompound("Fireworks").contains("Explosions"));
    }

    @Test
    void appendingExplosionsToFlightOnlyRocketPreservesOrderAndFlight() {
        ItemFirework rocket = new ItemFirework();
        rocket.setNamedTag(new CompoundTag().putCompound("Fireworks", new CompoundTag().putByte("Flight", 2)));

        rocket.addExplosion(new ItemFirework.FireworkExplosion().addColor(DyeColor.RED));
        rocket.addExplosion(new ItemFirework.FireworkExplosion().addColor(DyeColor.BLUE));

        CompoundTag saved = rocket.clone().getNamedTag().getCompound("Fireworks");
        assertEquals(2, saved.getByte("Flight"));
        var explosions = saved.getList("Explosions", CompoundTag.class);
        assertEquals(2, explosions.size());
        assertArrayEquals(new byte[]{(byte) DyeColor.RED.getDyeData()}, explosions.get(0).getByteArray("FireworkColor"));
        assertArrayEquals(new byte[]{(byte) DyeColor.BLUE.getDyeData()}, explosions.get(1).getByteArray("FireworkColor"));
    }

    @Test
    void clearingMissingDataIsANoOpAndAddingRecreatesTheExplosionList() {
        ItemFirework rocket = new ItemFirework();
        rocket.clearNamedTag();

        rocket.clearExplosions();
        assertFalse(rocket.hasCompoundTag());
        rocket.addExplosion(new ItemFirework.FireworkExplosion().addColor(DyeColor.RED));

        assertEquals(1, rocket.clone().getNamedTag().getCompound("Fireworks").getList("Explosions").size());
    }
}
