package cn.nukkit.level.format.modernanvil;

import cn.nukkit.nbt.NBTIO;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.DoubleTag;
import cn.nukkit.nbt.tag.FloatTag;
import cn.nukkit.nbt.tag.ListTag;
import cn.nukkit.utils.Zlib;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.RandomAccessFile;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 1.18+ Java Edition entity NBT: the region reader and the field conversion into Nukkit's loader.
 * <p>
 * 1.18+ Java 版实体 NBT：区域文件读取，以及转换到 Nukkit 实体加载器所需的字段。
 */
class JeEntityMappingTest {

    @TempDir
    Path tempDir;

    @Test
    void readsEntitiesRegionSlotAndConvertsToNukkitFields() throws Exception {
        Path world = this.tempDir.resolve("world");
        Path entities = world.resolve("entities");
        Files.createDirectories(entities);
        CompoundTag cow = new CompoundTag()
                .putString("id", "minecraft:cow")
                .putList(new ListTag<DoubleTag>("Pos")
                        .add(new DoubleTag("", 8.5))
                        .add(new DoubleTag("", 64.0))
                        .add(new DoubleTag("", 8.5)))
                .putList(new ListTag<DoubleTag>("Motion")
                        .add(new DoubleTag("", 0.0))
                        .add(new DoubleTag("", 0.0))
                        .add(new DoubleTag("", 0.0)))
                .putList(new ListTag<FloatTag>("Rotation")
                        .add(new FloatTag("", 0f))
                        .add(new FloatTag("", 0f)))
                .putFloat("Health", 10f)
                .putIntArray("UUID", new int[]{1, 2, 3, 4});
        CompoundTag root = new CompoundTag()
                .putIntArray("Position", new int[]{0, 0})
                .putList(new ListTag<CompoundTag>("Entities").add(cow));
        this.writeRegion(entities.resolve("r.0.0.mca"), NBTIO.write(root, ByteOrder.BIG_ENDIAN));

        List<CompoundTag> entitiesRead = EntityRegionReader.read(world + "/", 0, 0);

        assertEquals(1, entitiesRead.size());
        CompoundTag converted = JeEntityMapping.convert(entitiesRead.get(0));
        assertNotNull(converted);
        assertEquals("minecraft:cow", converted.getString("identifier"));
        assertFalse(converted.contains("id"));
        assertEquals("00000001-0000-0002-0000-000300000004", converted.getString("uuid"));
    }

    @Test
    void boatVariantsFoldOntoTheBedrockBoatIdentifier() {
        CompoundTag converted = JeEntityMapping.convert(new CompoundTag()
                .putString("id", "minecraft:cherry_chest_boat"));
        assertNotNull(converted);
        assertEquals("minecraft:chest_boat", converted.getString("identifier"));

        CompoundTag raft = JeEntityMapping.convert(new CompoundTag().putString("id", "minecraft:bamboo_raft"));
        assertNotNull(raft);
        assertEquals("minecraft:boat", raft.getString("identifier"));
    }

    @Test
    void zombieArmorItemsBecomeAnArmorListAndItemEntityItemsBecomeBedrockItems() {
        CompoundTag zombie = new CompoundTag()
                .putString("id", "minecraft:zombie")
                .putList(new ListTag<CompoundTag>("ArmorItems"));
        CompoundTag convertedZombie = JeEntityMapping.convert(zombie);
        assertNotNull(convertedZombie);
        assertTrue(convertedZombie.get("Armor") instanceof ListTag);
        assertFalse(convertedZombie.contains("ArmorItems"));

        CompoundTag itemEntity = new CompoundTag()
                .putString("id", "minecraft:item")
                .putCompound("Item", new CompoundTag()
                        .putString("id", "minecraft:stone")
                        .putInt("count", 5));
        CompoundTag convertedItem = JeEntityMapping.convert(itemEntity);
        assertNotNull(convertedItem);
        CompoundTag item = convertedItem.getCompound("Item");
        assertEquals("minecraft:stone", item.getString("Name"));
        assertEquals(5, item.getByte("Count"));
    }

    @Test
    void armorSlotsRunFromHeadToFeetInBothFormats() {
        CompoundTag boots = new CompoundTag().putString("id", "minecraft:iron_boots").putByte("Count", 1);
        CompoundTag helmet = new CompoundTag().putString("id", "minecraft:iron_helmet").putInt("count", 1);
        CompoundTag legacy = new CompoundTag().putString("id", "minecraft:zombie")
                .putList(new ListTag<CompoundTag>("ArmorItems").add(boots).add(new CompoundTag())
                        .add(new CompoundTag()).add(helmet));
        CompoundTag equipment = new CompoundTag().putCompound("feet", boots).putCompound("head", helmet)
                .putCompound("mainhand", new CompoundTag().putString("id", "minecraft:iron_sword").putInt("count", 1));
        CompoundTag modern = new CompoundTag().putString("id", "minecraft:zombie").putCompound("equipment", equipment);
        for (CompoundTag raw : List.of(legacy, modern)) {
            CompoundTag converted = JeEntityMapping.convert(raw);
            ListTag<CompoundTag> armor = converted.getList("Armor", CompoundTag.class);
            assertEquals(2, armor.size());
            for (CompoundTag item : armor.getAll()) {
                assertEquals(item.getString("Name").endsWith("boots") ? 3 : 0, item.getByte("Slot"));
            }
        }
        assertEquals("minecraft:iron_sword", JeEntityMapping.convert(modern).getCompound("Item").getString("Name"));
    }

    @Test
    void unmappableFallingBlockIsSkipped() {
        assertNull(JeEntityMapping.convert(new CompoundTag().putString("id", "minecraft:falling_block")));
    }

    @Test
    void climateVariantLosesItsJavaNamespace() {
        CompoundTag converted = JeEntityMapping.convert(new CompoundTag()
                .putString("id", "minecraft:chicken")
                .putString("variant", "minecraft:cold"));
        assertNotNull(converted);
        assertEquals("cold", converted.getString("variant"));
    }

    private void writeRegion(Path file, byte[] nbt) throws Exception {
        byte[] compressed = Zlib.deflate(nbt, 9);
        try (RandomAccessFile raf = new RandomAccessFile(file.toFile(), "rw")) {
            raf.write(new byte[8192]);
            raf.seek(0);
            // location entry: offset 2 sectors, one sector long
            raf.writeInt((2 << 8) | 1);
            raf.seek(8192);
            raf.writeInt(compressed.length + 1);
            raf.writeByte(2); // zlib
            raf.write(compressed);
        }
    }
}
