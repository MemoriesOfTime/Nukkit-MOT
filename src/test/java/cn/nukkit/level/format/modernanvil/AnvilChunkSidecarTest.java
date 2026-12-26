package cn.nukkit.level.format.modernanvil;

import cn.nukkit.block.BlockID;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.modernanvil.mapping.JeBlockMapper;
import cn.nukkit.nbt.NBTIO;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.ByteOrder;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Chunk root-level parsing: the lowercase {@code status} field and the {@code NukkitData} sidecar
 * that preserves Java Edition block entities, scheduled ticks and structures across a save.
 * <p>
 * 区块根级解析：小写 {@code status} 字段，以及保存时把 Java 版方块实体、计划刻和结构保留在
 * {@code NukkitData} 侧车中的往返行为。
 */
class AnvilChunkSidecarTest {

    @Test
    void lowercaseStatusIsReadAndPrefersTheLegacyUppercaseField() {
        CompoundTag root = minimalRoot()
                .putString("status", "minecraft:full")
                .putString("Status", "minecraft:empty");
        Chunk chunk = new Chunk((LevelProvider) null, root);

        assertTrue(chunk.isGenerated());
        assertTrue(chunk.isPopulated(), "lowercase status must win over the legacy Status field");
        assertTrue(chunk.isStructureProtected(), "imported terrain has no edit history");
    }

    @Test
    void pendingStructuresSurviveTheSidecarRoundTrip() {
        Chunk chunk = new Chunk(ModernAnvil.class);
        chunk.setGenerated();
        chunk.setPopulated();
        chunk.addPendingStructure("PopulatorTrialChambers", 42L);
        Chunk reloaded = Chunk.fromFastBinary(chunk.toFastBinary(), null);
        assertNotNull(reloaded);
        assertFalse(reloaded.isStructureProtected());
        assertEquals(chunk.getPendingStructures(), reloaded.getPendingStructures());
    }

    @Test
    void nonFullLowercaseStatusLeavesTheChunkUnpopulated() {
        CompoundTag root = minimalRoot().putString("status", "minecraft:features");
        Chunk chunk = new Chunk((LevelProvider) null, root);

        assertTrue(chunk.isGenerated());
        assertFalse(chunk.isPopulated());
    }

    @Test
    void protochunkStatusIsNotTreatedAsGenerated() {
        // Chunks before the terrain status have no blocks yet; Nukkit has to generate them.
        Chunk chunk = new Chunk((LevelProvider) null, minimalRoot().putString("status", "minecraft:noise_biomes"));
        assertFalse(chunk.isGenerated());

        Chunk empty = new Chunk((LevelProvider) null, minimalRoot().putString("status", "minecraft:empty"));
        assertFalse(empty.isGenerated());
    }

    @Test
    void oldStatusNamesKeepTheirGenerationStage() {
        for (String status : new String[]{"empty", "structure_starts", "structure_references", "biomes"}) {
            Chunk chunk = new Chunk((LevelProvider) null, minimalRoot().putString("Status", status));
            assertFalse(chunk.isGenerated(), status);
        }
        for (String status : new String[]{"postprocessed", "fullchunk"}) {
            CompoundTag level = new CompoundTag().putString("Status", status);
            Chunk chunk = new Chunk((LevelProvider) null, new CompoundTag().putCompound("Level", level));
            assertTrue(chunk.isPopulated(), status);
        }
    }

    @Test
    void missingUndergroundSkylightDoesNotBecomeSunlight() {
        CompoundTag above = new CompoundTag().putByte("Y", 1).putByteArray("SkyLight", new byte[2048]);
        CompoundTag root = minimalRoot().putString("status", "minecraft:full").putByte("isLightOn", 1)
                .putList(new ListTag<CompoundTag>("sections").add(sectionWithStone()).add(above));
        Chunk chunk = new Chunk((LevelProvider) null, root);
        assertEquals(0, chunk.getBlockSkyLight(1, 5, 2));
        assertEquals(15, chunk.getBlockSkyLight(1, 42, 2));
        Chunk reloaded = Chunk.fromFastBinary(chunk.toFastBinary(), null);
        assertNotNull(reloaded);
        assertEquals(0, reloaded.getBlockSkyLight(1, 5, 2));
    }

    @Test
    void emptySpaceInheritsTheSkyLightAtTheBaseOfTheSectionAbove() {
        byte[] sky = new byte[2048];
        sky[0] = 0x3f;
        CompoundTag above = new CompoundTag().putByte("Y", 2).putByteArray("SkyLight", sky);
        CompoundTag root = minimalRoot().putByte("isLightOn", 1)
                .putList(new ListTag<CompoundTag>("sections").add(new CompoundTag().putByte("Y", 1)).add(above));
        Chunk chunk = new Chunk((LevelProvider) null, root);
        assertEquals(15, chunk.getBlockSkyLight(0, 31, 0));
        assertEquals(3, chunk.getBlockSkyLight(1, 16, 0));
        assertEquals(3, chunk.getBlockSkyLight(1, 0, 0));
        assertEquals(0, chunk.getBlockSkyLight(2, 15, 0));
    }

    @Test
    void nukkitDefaultSkyLightSurvivesSaving() {
        Chunk chunk = new Chunk(ModernAnvil.class);
        chunk.setBlock(0, 1, 2, BlockID.STONE);
        chunk.setLightPopulated();
        Chunk reloaded = Chunk.fromFastBinary(chunk.toFastBinary(), null);
        assertNotNull(reloaded);
        assertEquals(15, reloaded.getBlockSkyLight(0, 15, 2));
    }

    @Test
    void lightOnMarksTheChunkLightPopulated() {
        Chunk chunk = new Chunk((LevelProvider) null, minimalRoot()
                .putString("status", "minecraft:full").putByte("isLightOn", 1));
        assertTrue(chunk.isLightPopulated(), "complete Java light must not be recomputed on load");
    }

    @Test
    void blockEntitiesTicksAndStructuresSurviveTheSidecarRoundTrip() throws Exception {
        CompoundTag root = minimalRoot().putString("status", "minecraft:full");
        root.putList(new ListTag<CompoundTag>("sections").add(sectionWithStone()));
        root.putList(blockEntities());
        root.putList(ticks("block_ticks", 3, 5, 4, 40));
        root.putList(ticks("fluid_ticks", 6, 5, 7, 12));
        root.putCompound("structures", new CompoundTag()
                .putCompound("minecraft:stronghold", new CompoundTag()
                        .putString("id", "minecraft:stronghold")
                        .putInt("x", 0).putInt("y", 0).putInt("z", 0)));

        Chunk chunk = new Chunk((LevelProvider) null, root);
        assertTrue(chunk.isPopulated());
        assertEquals(BlockID.STONE, chunk.getBlockId(1, 5, 2));

        CompoundTag saved = read(chunk.toFastBinary());
        // The chest sits on stone and stays in the Java root; the sign is over air, so only its
        // sidecar copy remains (Java Edition would discard it on load too).
        // 箱子下面是石头，保留在 Java 根级；告示牌下方是空气，只留在侧车（Java 版加载时也会丢弃）。
        ListTag<CompoundTag> savedEntities = saved.getList("block_entities", CompoundTag.class);
        assertEquals(1, savedEntities.size());
        assertEquals("minecraft:chest", savedEntities.get(0).getString("id"));
        assertEquals(1, saved.getList("block_ticks", CompoundTag.class).size());
        assertEquals(1, saved.getList("fluid_ticks", CompoundTag.class).size());
        assertEquals("minecraft:stronghold", saved.getCompound("structures")
                .getCompound("minecraft:stronghold").getString("id"));

        CompoundTag sidecar = saved.getCompound(Chunk.SIDECAR);
        assertEquals(2, sidecar.getList("JeBlockEntities", CompoundTag.class).size());
        assertEquals(1, sidecar.getList("JeBlockTicks", CompoundTag.class).size());
        assertEquals(1, sidecar.getList("JeFluidTicks", CompoundTag.class).size());
        assertEquals("minecraft:stronghold", sidecar.getCompound("JeStructures")
                .getCompound("minecraft:stronghold").getString("id"));

        // A second read/write cycle must not lose the air block entity from the sidecar.
        // 第二次读写不能把空气位置的方块实体从侧车中丢掉。
        Chunk decoded = Chunk.fromFastBinary(chunk.toFastBinary(), null);
        assertNotNull(decoded);
        assertTrue(decoded.isPopulated());
        CompoundTag resaved = read(decoded.toFastBinary());
        assertEquals(1, resaved.getList("block_entities", CompoundTag.class).size());
        assertEquals(2, resaved.getCompound(Chunk.SIDECAR)
                .getList("JeBlockEntities", CompoundTag.class).size());
    }

    private static CompoundTag minimalRoot() {
        return new CompoundTag()
                .putInt("DataVersion", Chunk.DATA_VERSION)
                .putInt("xPos", 2)
                .putInt("zPos", 3)
                .putLong("InhabitedTime", 77);
    }

    private static CompoundTag sectionWithStone() {
        ChunkSection section = new ChunkSection(0, true);
        section.setBlock(1, 5, 2, BlockID.STONE, 0);
        int[] biomes = new int[ChunkSection.BIOME_CELLS];
        Arrays.fill(biomes, 1);
        return section.toNbt(JeBlockMapper.get(), biomes);
    }

    private static ListTag<CompoundTag> blockEntities() {
        ListTag<CompoundTag> list = new ListTag<>("block_entities");
        list.add(new CompoundTag()
                .putString("id", "minecraft:chest")
                .putInt("x", 1).putInt("y", 5).putInt("z", 2));
        list.add(new CompoundTag()
                .putString("id", "minecraft:sign")
                .putInt("x", 4).putInt("y", 5).putInt("z", 4));
        return list;
    }

    private static ListTag<CompoundTag> ticks(String name, int x, int y, int z, int delay) {
        ListTag<CompoundTag> list = new ListTag<>(name);
        list.add(new CompoundTag()
                .putString("i", "minecraft:redstone_wire")
                .putInt("x", x).putInt("y", y).putInt("z", z)
                .putInt("t", delay).putInt("p", 0));
        return list;
    }

    private static CompoundTag read(byte[] binary) throws Exception {
        return NBTIO.read(new ByteArrayInputStream(binary), ByteOrder.BIG_ENDIAN);
    }
}
