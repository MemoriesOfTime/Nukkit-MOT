package cn.nukkit.resourcepacks;

import cn.nukkit.GameVersion;
import cn.nukkit.MockServer;
import cn.nukkit.Server;
import cn.nukkit.lang.BaseLang;
import cn.nukkit.resourcepacks.loader.JarPluginResourcePackLoader;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class JarPluginBehaviourPackTest {

    private static final String RESOURCE_UUID = "11111111-1111-1111-1111-111111111111";
    private static final String BEHAVIOUR_UUID = "22222222-2222-2222-2222-222222222222";
    private static final String ENCRYPTION_KEY = "0123456789abcdefGHIJKLMNOPQRSTUV";

    @TempDir
    Path tempDir;

    @BeforeEach
    void setUp() {
        MockServer.reset();
        BaseLang language = mock(BaseLang.class);
        when(language.translateString(any(String.class), any(String[].class))).thenReturn("loaded");
        when(Server.getInstance().getLanguage()).thenReturn(language);
    }

    @Test
    void loadsResourceAndBehaviourPacksFromSamePluginJar() throws Exception {
        Path pluginJar = tempDir.resolve("plugin.jar");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(pluginJar))) {
            writeEntry(zip, JarPluginResourcePack.RESOURCE_PACK_PATH + "manifest.json",
                    manifest(RESOURCE_UUID, "resources", "Resource Pack"));
            writeEntry(zip, JarPluginResourcePack.RESOURCE_PACK_PATH + "textures/rp.txt", "rp");
            writeEntry(zip, JarPluginBehaviourPack.BEHAVIOUR_PACK_PATH + "manifest.json",
                    manifest(BEHAVIOUR_UUID, "data", "Behaviour Pack"));
            writeEntry(zip, JarPluginBehaviourPack.BEHAVIOUR_PACK_PATH + "entities/bp.json", "bp");
            writeEntry(zip, JarPluginBehaviourPack.BEHAVIOUR_PACK_PATH + "encryption.key", ENCRYPTION_KEY);
        }

        List<ResourcePack> packs = new JarPluginResourcePackLoader(tempDir.toFile()).loadPacks();

        assertEquals(2, packs.size());
        ResourcePack resource = packs.stream()
                .filter(pack -> pack.getPackId().toString().equals(RESOURCE_UUID))
                .findFirst().orElseThrow();
        ResourcePack behaviour = packs.stream()
                .filter(pack -> pack.getPackId().toString().equals(BEHAVIOUR_UUID))
                .findFirst().orElseThrow();

        assertFalse(resource.isBehaviourPack());
        assertFalse(resource.isAddonPack());
        assertTrue(behaviour instanceof JarPluginBehaviourPack);
        assertTrue(behaviour.isBehaviourPack());
        assertTrue(behaviour.isAddonPack());
        assertEquals(ENCRYPTION_KEY, behaviour.getEncryptionKey());

        assertEquals(List.of("manifest.json", "entities/bp.json"), entryNames(behaviour));
        assertEquals(List.of("manifest.json", "textures/rp.txt"), entryNames(resource));

        ResourcePackManager manager = new ResourcePackManager(Set.of(new JarPluginResourcePackLoader(tempDir.toFile())),
                tempDir.resolve("packs.yml").toFile());
        GameVersion version = GameVersion.getLastVersion();
        assertEquals(List.of(RESOURCE_UUID), ids(manager.getResourceStack(version)));
        assertEquals(List.of(BEHAVIOUR_UUID), ids(manager.getBehaviorStack(version)));
    }

    @Test
    void loadsBehaviourPackFromSubdirectoryOfBehaviourPacks() throws Exception {
        Path pluginJar = tempDir.resolve("subdir.jar");
        String prefix = JarPluginBehaviourPack.BEHAVIOUR_PACK_PATH + "addon/";
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(pluginJar))) {
            writeEntry(zip, prefix + "manifest.json", manifest(BEHAVIOUR_UUID, "data", "Subdir Pack"));
            writeEntry(zip, prefix + "entities/addon.json", "addon");
        }

        assertEquals(List.of(prefix), JarPluginBehaviourPack.findPackPaths(pluginJar.toFile()));
        assertTrue(JarPluginBehaviourPack.hasBehaviourPack(pluginJar.toFile()));
        JarPluginBehaviourPack direct = new JarPluginBehaviourPack(pluginJar.toFile());
        assertEquals(BEHAVIOUR_UUID, direct.getPackId().toString());
        assertEquals(List.of("manifest.json", "entities/addon.json"), entryNames(direct));

        List<ResourcePack> packs = new JarPluginResourcePackLoader(tempDir.toFile()).loadPacks();

        assertEquals(1, packs.size());
        ResourcePack pack = packs.get(0);
        assertTrue(pack instanceof JarPluginBehaviourPack);
        assertTrue(pack.isBehaviourPack());
        assertEquals(List.of("manifest.json", "entities/addon.json"), entryNames(pack));
    }

    @Test
    void rootPackExcludesNestedEncryptionKeys() throws Exception {
        Path pluginJar = tempDir.resolve("nested.jar");
        String root = JarPluginBehaviourPack.BEHAVIOUR_PACK_PATH;
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(pluginJar))) {
            writeEntry(zip, root + "manifest.json", manifest(BEHAVIOUR_UUID, "data", "Root"));
            writeEntry(zip, root + "encryption.key", ENCRYPTION_KEY);
            writeEntry(zip, root + "sub/manifest.json", manifest(RESOURCE_UUID, "data", "Child"));
            writeEntry(zip, root + "sub/encryption.key", "child-key");
            writeEntry(zip, root + "sub/deeper/encryption.key", "nested-key");
            writeEntry(zip, root + "sub/other-encryption.key", "ordinary file");
        }

        JarPluginBehaviourPack pack = new JarPluginBehaviourPack(pluginJar.toFile());
        assertEquals(BEHAVIOUR_UUID, pack.getPackId().toString());
        assertEquals(ENCRYPTION_KEY, pack.getEncryptionKey());
        assertEquals(List.of("manifest.json", "sub/manifest.json", "sub/other-encryption.key"), entryNames(pack));
    }

    @Test
    void multiplePacksRequireExplicitSelectionButLoaderLoadsBoth() throws IOException {
        File pluginJar = tempDir.resolve("multiple.jar").toFile();
        String root = JarPluginBehaviourPack.BEHAVIOUR_PACK_PATH;
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(pluginJar.toPath()))) {
            writeEntry(zip, root + "b/manifest.json", manifest(BEHAVIOUR_UUID, "data", "B"));
            writeEntry(zip, root + "a/pack_manifest.json", manifest(RESOURCE_UUID, "data", "A"));
        }

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> new JarPluginBehaviourPack(pluginJar));
        assertTrue(error.getMessage().contains("Multiple behaviour packs"));
        List<ResourcePack> packs = new JarPluginResourcePackLoader(tempDir.toFile()).loadPacks();
        assertEquals(List.of("A", "B"), packs.stream().map(ResourcePack::getPackName).toList());
    }

    @ParameterizedTest
    @ValueSource(strings = {"null", "{}", "[]", "42", "true"})
    void invalidNameDoesNotPreventLoadingSiblingPack(String name) throws IOException {
        Path pluginJar = tempDir.resolve("bad-name.jar");
        String root = JarPluginBehaviourPack.BEHAVIOUR_PACK_PATH;
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(pluginJar))) {
            writeEntry(zip, root + "a/manifest.json",
                    manifest(RESOURCE_UUID, "data", "invalid").replace("\"invalid\"", name));
            writeEntry(zip, root + "b/manifest.json", manifest(BEHAVIOUR_UUID, "data", "Valid"));
        }

        List<ResourcePack> packs = new JarPluginResourcePackLoader(tempDir.toFile()).loadPacks();
        assertEquals(1, packs.size());
        assertEquals(BEHAVIOUR_UUID, packs.get(0).getPackId().toString());
    }

    @Test
    void ignoresPackWithoutDataModuleInBehaviourPacksDirectory() throws IOException {
        Path pluginJar = tempDir.resolve("not-data.jar");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(pluginJar))) {
            writeEntry(zip, JarPluginBehaviourPack.BEHAVIOUR_PACK_PATH + "manifest.json",
                    manifest(BEHAVIOUR_UUID, "resources", "Not A Behaviour Pack"));
        }

        assertTrue(new JarPluginResourcePackLoader(tempDir.toFile()).loadPacks().isEmpty());
    }

    @Test
    void invalidBehaviourPackDoesNotPreventResourcePackFromSameJar() throws IOException {
        Path pluginJar = tempDir.resolve("mixed-invalid.jar");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(pluginJar))) {
            writeEntry(zip, JarPluginResourcePack.RESOURCE_PACK_PATH + "manifest.json",
                    manifest(RESOURCE_UUID, "resources", "Resource Pack"));
            writeEntry(zip, JarPluginBehaviourPack.BEHAVIOUR_PACK_PATH + "manifest.json", "{}");
        }

        List<ResourcePack> packs = new JarPluginResourcePackLoader(tempDir.toFile()).loadPacks();

        assertEquals(1, packs.size());
        assertEquals(RESOURCE_UUID, packs.get(0).getPackId().toString());
        assertFalse(packs.get(0).isBehaviourPack());
    }

    private static String manifest(String uuid, String moduleType, String name) {
        return "{\"format_version\":2,\"header\":{\"name\":\"" + name + "\",\"description\":\"d\","
                + "\"uuid\":\"" + uuid + "\",\"version\":[1,0,0],\"min_engine_version\":[1,21,0]},"
                + "\"modules\":[{\"type\":\"" + moduleType + "\","
                + "\"uuid\":\"" + java.util.UUID.nameUUIDFromBytes(uuid.getBytes(StandardCharsets.UTF_8)) + "\","
                + "\"version\":[1,0,0]}]}";
    }

    private static void writeEntry(ZipOutputStream zip, String name, String content) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(content.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    private static List<String> entryNames(ResourcePack pack) throws Exception {
        ByteArrayOutputStream reassembled = new ByteArrayOutputStream();
        for (int off = 0; off < pack.getPackSize(); off += 4096) {
            reassembled.write(pack.getPackChunk(off, 4096));
        }
        byte[] bytes = reassembled.toByteArray();
        assertEquals(pack.getPackSize(), bytes.length);
        assertArrayEquals(pack.getSha256(), MessageDigest.getInstance("SHA-256").digest(bytes));

        List<String> names = new ArrayList<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (!entry.isDirectory()) {
                    names.add(entry.getName());
                }
            }
        }
        return names;
    }

    private static List<String> ids(ResourcePack[] packs) {
        List<String> ids = new ArrayList<>();
        for (ResourcePack pack : packs) {
            ids.add(pack.getPackId().toString());
        }
        return ids;
    }
}
