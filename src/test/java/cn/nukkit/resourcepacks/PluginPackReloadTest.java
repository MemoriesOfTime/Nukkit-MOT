package cn.nukkit.resourcepacks;

import cn.nukkit.GameVersion;
import cn.nukkit.MockServer;
import cn.nukkit.Server;
import cn.nukkit.lang.BaseLang;
import cn.nukkit.resourcepacks.loader.JarPluginResourcePackLoader;
import cn.nukkit.resourcepacks.loader.ResourcePackLoader;
import cn.nukkit.resourcepacks.loader.ZippedResourcePackLoader;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PluginPackReloadTest {

    private static final UUID DATA_PACK_ID = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
    private static final UUID PLUGIN_PACK_ID = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb");

    @TempDir
    Path tempDir;

    @BeforeEach
    void setUp() {
        MockServer.reset();
        BaseLang language = mock(BaseLang.class);
        when(language.translateString(any(String.class), any(String[].class))).thenReturn("loaded");
        when(Server.getInstance().getLanguage()).thenReturn(language);
        ZippedResourcePack.cacheRootOverride = tempDir.resolve("snapshot-cache").toFile();
    }

    @AfterEach
    void tearDown() {
        ZippedResourcePack.cacheRootOverride = null;
    }

    @Test
    void reloadPackOnlyReloadsServerDataPacksAndKeepsPluginPackInstance() throws IOException {
        File resourcePacksDir = Files.createDirectories(tempDir.resolve("resource_packs")).toFile();
        File pluginDir = Files.createDirectories(tempDir.resolve("plugins")).toFile();
        createDataPack(resourcePacksDir, "data", DATA_PACK_ID, "Data Pack v1");
        createPluginJar(new File(pluginDir, "TestPlugin.jar").toPath(), PLUGIN_PACK_ID, "Plugin Pack v1");

        ResourcePackManager manager = newManager(resourcePacksDir, pluginDir);
        ZippedResourcePack dataV1 = (ZippedResourcePack) manager.getPackById(DATA_PACK_ID);
        JarPluginResourcePack pluginV1 = (JarPluginResourcePack) manager.getPackById(PLUGIN_PACK_ID);
        assertNotNull(dataV1);
        assertNotNull(pluginV1);
        assertEquals(2, manager.getResourcePackCount());

        createDataPack(resourcePacksDir, "data", DATA_PACK_ID, "Data Pack v2");
        createPluginJar(new File(pluginDir, "TestPlugin.jar").toPath(), PLUGIN_PACK_ID, "Plugin Pack v2");

        manager.reloadPacks(false);

        ZippedResourcePack dataV2 = (ZippedResourcePack) manager.getPackById(DATA_PACK_ID);
        assertNotSame(dataV1, dataV2, "server data pack must be reloaded");
        assertTrue(dataV1.isSnapshotClosed(), "old data pack snapshot must be closed");
        assertEquals("Data Pack v2", dataV2.getPackName());

        JarPluginResourcePack pluginAfterPartialReload = (JarPluginResourcePack) manager.getPackById(PLUGIN_PACK_ID);
        assertSame(pluginV1, pluginAfterPartialReload, "plugin pack must not be reloaded by reloadpack");
        assertEquals("Plugin Pack v1", pluginAfterPartialReload.getPackName());
        assertEquals(2, manager.getResourcePackCount());

        manager.reloadPacks();

        JarPluginResourcePack pluginV2 = (JarPluginResourcePack) manager.getPackById(PLUGIN_PACK_ID);
        assertNotSame(pluginV1, pluginV2, "full reload must refresh plugin pack");
        assertEquals("Plugin Pack v2", pluginV2.getPackName());
        assertEquals(2, manager.getResourcePackCount());
    }

    @Test
    void reloadPackKeepsPluginPackWhenPluginJarIsRemoved() throws IOException {
        File resourcePacksDir = Files.createDirectories(tempDir.resolve("resource_packs")).toFile();
        File pluginDir = Files.createDirectories(tempDir.resolve("plugins")).toFile();
        Path pluginJar = pluginDir.toPath().resolve("TestPlugin.jar");
        createPluginJar(pluginJar, PLUGIN_PACK_ID, "Plugin Pack v1");

        ResourcePackManager manager = newManager(resourcePacksDir, pluginDir);
        ResourcePack pluginV1 = manager.getPackById(PLUGIN_PACK_ID);
        assertNotNull(pluginV1);

        Files.delete(pluginJar);
        manager.reloadPacks(false);

        assertSame(pluginV1, manager.getPackById(PLUGIN_PACK_ID));
        assertEquals(1, manager.getResourcePackCount());

        manager.reloadPacks();
        assertNull(manager.getPackById(PLUGIN_PACK_ID));
        assertEquals(0, manager.getResourcePackCount());
    }

    @Test
    void clearingPluginLoadersPreventsAccumulationAcrossServerReloads() throws IOException {
        File resourcePacksDir = Files.createDirectories(tempDir.resolve("resource_packs")).toFile();
        File pluginDir = Files.createDirectories(tempDir.resolve("plugins")).toFile();
        createDataPack(tempDir.toFile(), "custom-plugin-pack", PLUGIN_PACK_ID, "Custom Plugin Pack");
        Path pluginPackFile = tempDir.resolve("custom-plugin-pack.zip");

        ResourcePackManager manager = newManager(resourcePacksDir, pluginDir);
        CountingPluginLoader firstLoader = new CountingPluginLoader(pluginPackFile);
        manager.registerPackLoader(firstLoader);
        manager.reloadPacks();

        assertEquals(1, firstLoader.loadCount);
        ResourcePack firstPack = manager.getPackById(PLUGIN_PACK_ID);
        assertNotNull(firstPack);
        assertEquals(1, manager.getResourcePackCount());

        manager.reloadPacks(false);
        assertEquals(1, firstLoader.loadCount, "reloadpack must not re-read plugin loaders");

        // 模拟 Server.reload(): 旧插件停用后清理其 loader 并关闭旧包，随后插件重新注册新 loader。
        manager.clearPluginPackLoaders();
        assertNull(manager.getPackById(PLUGIN_PACK_ID));
        assertEquals(0, manager.getResourcePackCount());
        assertTrue(((ZippedResourcePack) firstPack).isSnapshotClosed(), "old plugin pack must be closed");

        CountingPluginLoader secondLoader = new CountingPluginLoader(pluginPackFile);
        manager.registerPackLoader(secondLoader);
        manager.reloadPacks();

        assertEquals(1, firstLoader.loadCount, "old plugin loader must not be invoked again");
        assertEquals(1, secondLoader.loadCount);
        assertEquals(1, manager.getResourcePackCount());
        assertNotNull(manager.getPackById(PLUGIN_PACK_ID));
    }

    @Test
    void loaderFailureDoesNotInvalidatePacksFromOtherLoaders() throws IOException {
        UUID flakyId = UUID.fromString("cccccccc-cccc-cccc-cccc-cccccccccccc");
        UUID stableId = UUID.fromString("dddddddd-dddd-dddd-dddd-dddddddddddd");
        createDataPack(tempDir.toFile(), "flaky-pack", flakyId, "Flaky Pack");
        createDataPack(tempDir.toFile(), "stable-pack", stableId, "Stable Pack");

        FlakyLoader flakyLoader = new FlakyLoader(tempDir.resolve("flaky-pack.zip"));
        CountingPluginLoader stableLoader = new CountingPluginLoader(tempDir.resolve("stable-pack.zip"));
        Set<ResourcePackLoader> loaders = new LinkedHashSet<>();
        loaders.add(flakyLoader);
        loaders.add(stableLoader);
        ResourcePackManager manager = new ResourcePackManager(loaders, tempDir.resolve("packs.yml").toFile());

        ResourcePack oldFlaky = manager.getPackById(flakyId);
        ResourcePack oldStable = manager.getPackById(stableId);
        assertNotNull(oldFlaky);
        assertNotNull(oldStable);

        flakyLoader.fail = true;
        ResourcePackManager.ReloadResult result = assertDoesNotThrow(() -> manager.reloadPacksWithResult(true));

        assertEquals(1, result.resourcePacks(), "only the healthy loader's pack counts as reloaded");
        assertEquals(0, result.behaviorPacks());
        assertEquals(1, manager.getResourcePackCount());
        assertNull(manager.getPackById(flakyId));
        ResourcePack newStable = manager.getPackById(stableId);
        assertNotNull(newStable);
        assertNotSame(oldStable, newStable);
        assertFalse(((ZippedResourcePack) newStable).isSnapshotClosed(), "healthy pack must still be served");
        assertTrue(((ZippedResourcePack) oldFlaky).isSnapshotClosed(), "failed loader's old pack must be closed");
    }

    @Test
    void pluginRegisteredZippedLoaderIsNotReloadedByReloadPack() throws IOException {
        UUID customId = UUID.fromString("eeeeeeee-eeee-eeee-eeee-eeeeeeeeeeee");
        File resourcePacksDir = Files.createDirectories(tempDir.resolve("resource_packs")).toFile();
        File pluginDir = Files.createDirectories(tempDir.resolve("plugins")).toFile();
        File customDir = Files.createDirectories(tempDir.resolve("plugin_custom_packs")).toFile();
        createDataPack(customDir, "custom", customId, "Custom Pack");

        ResourcePackManager manager = newManager(resourcePacksDir, pluginDir);
        CountingZippedLoader loader = new CountingZippedLoader(customDir);
        manager.registerPackLoader(loader);
        manager.reloadPacks();

        assertEquals(1, loader.loadCount);
        assertEquals(ResourcePackLoader.Type.SERVER, loader.getType(),
                "subclassing ZippedResourcePackLoader reports SERVER type");
        ResourcePack firstPack = manager.getPackById(customId);
        assertNotNull(firstPack);

        manager.reloadPacks(false);

        assertEquals(1, loader.loadCount, "plugin-registered zipped loader must not reload on reloadpack");
        assertSame(firstPack, manager.getPackById(customId));

        manager.reloadPacks(true);

        assertEquals(2, loader.loadCount, "full reload must still refresh plugin-registered loader");
        assertNotSame(firstPack, manager.getPackById(customId));
    }

    @Test
    void removingPackConfigClearsCdnAndKeyFromReusedPluginPack() throws IOException {
        File resourcePacksDir = Files.createDirectories(tempDir.resolve("resource_packs")).toFile();
        File pluginDir = Files.createDirectories(tempDir.resolve("plugins")).toFile();
        createPluginJar(new File(pluginDir, "TestPlugin.jar").toPath(), PLUGIN_PACK_ID, "Plugin Pack v1");
        File packConfig = tempDir.resolve("packs.yml").toFile();
        Files.writeString(packConfig.toPath(),
                PLUGIN_PACK_ID + ":\n  cdn: https://example.invalid/pack.mcpack\n  key: secret\n",
                StandardCharsets.UTF_8);

        ResourcePackManager manager = newManager(resourcePacksDir, pluginDir);
        ResourcePack pluginPack = manager.getPackById(PLUGIN_PACK_ID);
        assertNotNull(pluginPack);
        assertEquals("https://example.invalid/pack.mcpack", pluginPack.getCDNUrl());
        assertEquals("secret", pluginPack.getEncryptionKey());

        Files.delete(packConfig.toPath());
        manager.reloadPacks(false);

        assertSame(pluginPack, manager.getPackById(PLUGIN_PACK_ID), "plugin pack instance is reused");
        assertEquals("", pluginPack.getCDNUrl(), "stale CDN URL must be cleared");
        assertEquals("", pluginPack.getEncryptionKey(), "stale encryption key must be cleared");
    }

    private static final class CountingPluginLoader implements ResourcePackLoader {
        private final Path packFile;
        private int loadCount;

        private CountingPluginLoader(Path packFile) {
            this.packFile = packFile;
        }

        @Override
        public List<ResourcePack> loadPacks() {
            this.loadCount++;
            return List.of(new ZippedResourcePack(this.packFile.toFile()));
        }
    }

    private static final class FlakyLoader implements ResourcePackLoader {
        private final Path packFile;
        private boolean fail;

        private FlakyLoader(Path packFile) {
            this.packFile = packFile;
        }

        @Override
        public List<ResourcePack> loadPacks() {
            if (this.fail) {
                throw new IllegalStateException("simulated loader failure");
            }
            return List.of(new ZippedResourcePack(this.packFile.toFile()));
        }
    }

    private static final class CountingZippedLoader extends ZippedResourcePackLoader {
        private int loadCount;

        private CountingZippedLoader(File path) {
            super(path);
        }

        @Override
        public List<ResourcePack> loadPacks() {
            this.loadCount++;
            return super.loadPacks();
        }
    }

    private ResourcePackManager newManager(File resourcePacksDir, File pluginDir) {
        Set<cn.nukkit.resourcepacks.loader.ResourcePackLoader> loaders = new LinkedHashSet<>();
        loaders.add(new ZippedResourcePackLoader(resourcePacksDir));
        loaders.add(new JarPluginResourcePackLoader(pluginDir));
        return new ResourcePackManager(loaders, tempDir.resolve("packs.yml").toFile());
    }

    private void createDataPack(File dir, String fileName, UUID packId, String name) throws IOException {
        File packFile = new File(dir, fileName + ".zip");
        try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(packFile))) {
            zip.putNextEntry(new ZipEntry("manifest.json"));
            zip.write(manifest(packId, name, "resources").getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
    }

    private void createPluginJar(Path jarPath, UUID packId, String name) throws IOException {
        Files.deleteIfExists(jarPath);
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(jarPath))) {
            zip.putNextEntry(new ZipEntry(JarPluginResourcePack.RESOURCE_PACK_PATH + "manifest.json"));
            zip.write(manifest(packId, name, "resources").getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry(JarPluginResourcePack.RESOURCE_PACK_PATH + "textures/pack.txt"));
            zip.write(name.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
    }

    private static String manifest(UUID uuid, String name, String moduleType) {
        return "{\"format_version\":2,\"header\":{\"name\":\"" + name + "\",\"description\":\"d\","
                + "\"uuid\":\"" + uuid + "\",\"version\":[1,0,0],\"min_engine_version\":[1,21,0]},"
                + "\"modules\":[{\"type\":\"" + moduleType + "\","
                + "\"uuid\":\"" + UUID.nameUUIDFromBytes((uuid + moduleType).getBytes(StandardCharsets.UTF_8))
                + "\",\"version\":[1,0,0]}]}";
    }
}
