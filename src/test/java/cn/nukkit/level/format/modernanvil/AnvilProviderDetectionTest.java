package cn.nukkit.level.format.modernanvil;

import cn.nukkit.level.format.LevelProviderManager;
import cn.nukkit.level.format.anvil.Anvil;
import cn.nukkit.level.format.leveldb.LevelDBProvider;
import cn.nukkit.nbt.NBTIO;
import cn.nukkit.nbt.tag.CompoundTag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.FileOutputStream;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The two anvil providers ({@code anvil} and {@code modernanvil}) both accept a {@code region/}
 * folder; only {@code level.dat}'s {@code DataVersion} decides which one owns the world.
 * <p>
 * 两个 anvil provider（{@code anvil} 与 {@code modernanvil}）都认 {@code region/} 目录，真正的归属只由 {@code level.dat} 的
 * {@code DataVersion} 决定。
 */
class AnvilProviderDetectionTest {

    @TempDir
    Path tempDir;

    private String world(int dataVersion) throws Exception {
        Path world = this.tempDir.resolve("world" + dataVersion);
        Files.createDirectories(world.resolve("region"));
        CompoundTag data = new CompoundTag("Data").putString("LevelName", "test");
        if (dataVersion >= 0) {
            data.putInt("DataVersion", dataVersion);
        }
        try (FileOutputStream out = new FileOutputStream(world.resolve("level.dat").toFile())) {
            NBTIO.writeGZIPCompressed(new CompoundTag().putCompound("Data", data), out, ByteOrder.BIG_ENDIAN);
        }
        return world.toString() + "/";
    }

    @Test
    void legacyNameIsStillTheAnvilProvider() {
        // Plugins and existing server.properties refer to the 1.12-derived format as "anvil", so the
        // historical name must stay on it and the new format has to live under a new one.
        assertEquals("anvil", Anvil.getProviderName());
        assertEquals("modernanvil", ModernAnvil.getProviderName());
        assertEquals("cn.nukkit.level.format.anvil.Anvil", Anvil.class.getName());
        assertEquals("cn.nukkit.level.format.modernanvil.ModernAnvil", ModernAnvil.class.getName());
    }

    @Test
    void providerNamesResolveToTheExpectedClasses() {
        LevelProviderManager.addProvider(null, Anvil.class);
        LevelProviderManager.addProvider(null, ModernAnvil.class);
        // server.properties, plugin code and `generateLevel` look providers up by name, so the historic
        // "anvil" name must resolve to the legacy class and the new format must be reachable unnamed.
        assertEquals(Anvil.class, LevelProviderManager.getProviderByName("anvil"));
        assertEquals(ModernAnvil.class, LevelProviderManager.getProviderByName("modernanvil"));
    }

    @Test
    void generatedWorldReopensAsModern() throws Exception {
        Path world = this.tempDir.resolve("generated");
        Files.createDirectories(world);
        String path = world + "/";
        // A new modern world must write a DataVersion that the provider check accepts, otherwise the
        // next start would hand it to the legacy provider and fail to parse it.
        ModernAnvil.generate(path, "generated", 1L, cn.nukkit.level.generator.Generator.getGenerator("flat"));
        assertTrue(ModernAnvil.isValid(path));
        assertFalse(Anvil.isValid(path));

        // The dispatcher walks the registered providers, so a new world has to resolve to the modern
        // one no matter which order registration happened in.
        LevelProviderManager.addProvider(null, Anvil.class);
        LevelProviderManager.addProvider(null, ModernAnvil.class);
        assertEquals(ModernAnvil.class, LevelProviderManager.getProvider(path));
    }

    @Test
    void modernWorldBelongsToTheModernProvider() throws Exception {
        String path = world(3953);
        assertTrue(ModernAnvil.isValid(path));
        assertFalse(Anvil.isValid(path));
    }

    @Test
    void one17WorldAlsoBelongsToTheModernProvider() throws Exception {
        String path = world(2730);
        assertTrue(ModernAnvil.isValid(path));
        assertFalse(Anvil.isValid(path));
    }

    @Test
    void one13WorldIsAcceptedForUpgrade() throws Exception {
        String path = world(1519);
        assertTrue(ModernAnvil.isValid(path));
        assertFalse(Anvil.isValid(path));
    }

    @Test
    void twentySixFourWorldBelongsToTheModernProvider() throws Exception {
        String path = world(5136);
        assertTrue(ModernAnvil.isValid(path));
        assertFalse(Anvil.isValid(path));
    }

    @Test
    void preFlatteningWorldStaysWithAnvil() throws Exception {
        String path = world(1343);
        assertFalse(ModernAnvil.isValid(path));
        assertTrue(Anvil.isValid(path));
    }

    @Test
    void nukkitStyleWorldWithoutDataVersionStaysWithAnvil() throws Exception {
        String path = world(-1);
        assertFalse(ModernAnvil.isValid(path));
        assertTrue(Anvil.isValid(path));
    }

    @Test
    void twentySixOneDimensionsLayoutBelongsToTheModernProvider() throws Exception {
        String path = dimensionsWorld("minecraft/overworld", 5136);
        assertTrue(ModernAnvil.isValid(path));
        assertFalse(Anvil.isValid(path));
        LevelProviderManager.addProvider(null, Anvil.class);
        LevelProviderManager.addProvider(null, ModernAnvil.class);
        assertEquals(ModernAnvil.class, LevelProviderManager.getProvider(path));

        ModernAnvil provider = new ModernAnvil(null, path);
        assertEquals(path + "dimensions/minecraft/overworld/", provider.getRegionPath());
    }

    @Test
    void nonVanillaDimensionDirectoriesAreNotAccepted() throws Exception {
        String path = dimensionsWorld("custom/overworld", 5136);
        assertFalse(ModernAnvil.isValid(path));
    }

    @Test
    void staleRootRegionOrDbDoesNotStealTheModernDimensionsWorld() throws Exception {
        String path = dimensionsWorld("minecraft/overworld", 5136);
        Files.createDirectories(Path.of(path, "region"));
        Files.createDirectories(Path.of(path, "db"));

        assertFalse(Anvil.isValid(path));
        assertFalse(LevelDBProvider.isValid(path));
        assertTrue(ModernAnvil.isValid(path));
    }

    @Test
    void externalChunkSidecarsDoNotInvalidateTheWorld() throws Exception {
        String path = world(5136);
        Files.write(Path.of(path, "region/c.0.0.mcc"), new byte[]{1, 2, 3});
        assertTrue(ModernAnvil.isValid(path));
    }

    private String dimensionsWorld(String dimension, int dataVersion) throws Exception {
        Path world = this.tempDir.resolve("dimensions" + dataVersion + dimension.hashCode());
        Files.createDirectories(world.resolve("dimensions").resolve(dimension).resolve("region"));
        CompoundTag data = new CompoundTag("Data")
                .putString("LevelName", "test")
                .putInt("DataVersion", dataVersion);
        try (FileOutputStream out = new FileOutputStream(world.resolve("level.dat").toFile())) {
            NBTIO.writeGZIPCompressed(new CompoundTag().putCompound("Data", data), out, ByteOrder.BIG_ENDIAN);
        }
        return world.toString() + "/";
    }
}
