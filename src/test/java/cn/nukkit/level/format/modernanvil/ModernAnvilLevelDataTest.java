package cn.nukkit.level.format.modernanvil;

import cn.nukkit.level.generator.Generator;
import cn.nukkit.math.Vector3;
import cn.nukkit.nbt.NBTIO;
import cn.nukkit.nbt.tag.CompoundTag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.FileOutputStream;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Java Edition level.dat schema changes: the 1.21.9+ {@code spawn} compound and the seed/generator
 * that moved to {@code WorldGenSettings}/{@code world_gen_settings.dat}.
 * <p>
 * Java 版 level.dat 结构变化：1.21.9+ 的 {@code spawn} 复合标签，以及移到
 * {@code WorldGenSettings}/{@code world_gen_settings.dat} 的 seed/generator。
 */
class ModernAnvilLevelDataTest {

    @TempDir
    Path tempDir;

    @Test
    void readsOneTwentyOneSpawnCompoundAndWorldGenSettings() throws Exception {
        Path world = this.writeWorld("1219",
                new CompoundTag("Data")
                        .putInt("DataVersion", 4554)
                        .putCompound("spawn", new CompoundTag()
                                .putIntArray("pos", new int[]{-480, 64, 192})
                                .putString("dimension", "minecraft:overworld"))
                        .putCompound("WorldGenSettings", generator("minecraft:noise", 12190L)),
                null);

        ModernAnvil provider = new ModernAnvil(null, world + "/");

        assertEquals(-480, provider.getSpawn().getFloorX());
        assertEquals(64, provider.getSpawn().getFloorY());
        assertEquals(192, provider.getSpawn().getFloorZ());
        assertEquals(12190L, provider.getSeed());
        assertEquals(defaultGenerator(), provider.getGenerator());
    }

    @Test
    void readsTwentySixDataFileAndFlatGenerator() throws Exception {
        Path world = this.writeWorld("26x",
                new CompoundTag("Data")
                        .putInt("DataVersion", 5136)
                        .putCompound("spawn", new CompoundTag()
                                .putIntArray("pos", new int[]{10, 70, 20})
                                .putString("dimension", "minecraft:overworld")),
                new CompoundTag()
                        .putCompound("data", generator("minecraft:flat", 9203469L))
                        .putInt("DataVersion", 5136));

        ModernAnvil provider = new ModernAnvil(null, world + "/");

        assertEquals(10, provider.getSpawn().getFloorX());
        assertEquals(70, provider.getSpawn().getFloorY());
        assertEquals(20, provider.getSpawn().getFloorZ());
        assertEquals(9203469L, provider.getSeed());
        assertEquals("flat", provider.getGenerator());
    }

    @Test
    void legacySpawnAndRandomSeedStillWin() throws Exception {
        Path world = this.writeWorld("legacy",
                new CompoundTag("Data")
                        .putInt("DataVersion", 3700)
                        .putInt("SpawnX", 96)
                        .putInt("SpawnY", 65)
                        .putInt("SpawnZ", 32)
                        .putLong("RandomSeed", 5001709L),
                null);

        ModernAnvil provider = new ModernAnvil(null, world + "/");

        assertEquals(96, provider.getSpawn().getFloorX());
        assertEquals(65, provider.getSpawn().getFloorY());
        assertEquals(32, provider.getSpawn().getFloorZ());
        assertEquals(5001709L, provider.getSeed());
    }

    @Test
    void setSpawnUpdatesTheSpawnCompound() throws Exception {
        Path world = this.writeWorld("updatespawn",
                new CompoundTag("Data")
                        .putInt("DataVersion", 4554)
                        .putCompound("spawn", new CompoundTag()
                                .putIntArray("pos", new int[]{1, 2, 3})
                                .putString("dimension", "minecraft:overworld")),
                null);

        ModernAnvil provider = new ModernAnvil(null, world + "/");
        provider.setSpawn(new Vector3(4, 5, 6));

        assertArrayEquals(new int[]{4, 5, 6},
                provider.getLevelData().getCompound("spawn").getIntArray("pos"));
    }

    @Test
    void setSpawnFloorsNegativeFractionalCoordinates() throws Exception {
        Path world = this.writeWorld("floorspawn",
                new CompoundTag("Data")
                        .putInt("DataVersion", 4554)
                        .putCompound("spawn", new CompoundTag()
                                .putIntArray("pos", new int[]{1, 2, 3})
                                .putString("dimension", "minecraft:overworld")),
                null);

        ModernAnvil provider = new ModernAnvil(null, world + "/");
        provider.setSpawn(new Vector3(-18.5, 70.5, -3.5));

        assertArrayEquals(new int[]{-19, 70, -4},
                provider.getLevelData().getCompound("spawn").getIntArray("pos"));
        assertEquals(-19, provider.getLevelData().getInt("SpawnX"));
        assertEquals(70, provider.getLevelData().getInt("SpawnY"));
        assertEquals(-4, provider.getLevelData().getInt("SpawnZ"));
    }

    private Path writeWorld(String name, CompoundTag data, CompoundTag worldGenSettings) throws Exception {
        Path world = this.tempDir.resolve(name);
        Files.createDirectories(world.resolve("region"));
        try (FileOutputStream out = new FileOutputStream(world.resolve("level.dat").toFile())) {
            NBTIO.writeGZIPCompressed(new CompoundTag().putCompound("Data", data), out, ByteOrder.BIG_ENDIAN);
        }
        if (worldGenSettings != null) {
            Path dataDir = world.resolve("data/minecraft");
            Files.createDirectories(dataDir);
            try (FileOutputStream out = new FileOutputStream(dataDir.resolve("world_gen_settings.dat").toFile())) {
                NBTIO.writeGZIPCompressed(worldGenSettings, out, ByteOrder.BIG_ENDIAN);
            }
        }
        return world;
    }

    private static CompoundTag generator(String type, long seed) {
        return new CompoundTag()
                .putLong("seed", seed)
                .putCompound("dimensions", new CompoundTag()
                        .putCompound("minecraft:overworld", new CompoundTag()
                                .putCompound("generator", new CompoundTag().putString("type", type))));
    }

    private static String defaultGenerator() {
        return Generator.getGenerator("DEFAULT").getSimpleName().toLowerCase(Locale.ROOT);
    }
}
