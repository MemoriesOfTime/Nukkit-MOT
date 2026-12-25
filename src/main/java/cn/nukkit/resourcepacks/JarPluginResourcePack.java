package cn.nukkit.resourcepacks;

import cn.nukkit.Server;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import lombok.extern.log4j.Log4j2;

import javax.annotation.Nullable;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Enumeration;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/**
 * 此类描述了放在jar插件文件内assets/resource_pack目录的资源包相关文件
 * <p>
 * Describes a resource pack bundled in a plugin jar under assets/resource_pack/.
 */
@Log4j2
public class JarPluginResourcePack extends AbstractResourcePack {
    public static final String RESOURCE_PACK_PATH = "assets/resource_pack/";
    protected File jarPluginFile;
    protected String packPath;
    protected ByteBuffer zippedByteBuffer;
    protected byte[] sha256;
    /**
     * jar 内嵌密钥，packs.yml 未配置时生效。
     * <p>
     * Key embedded in the plugin jar, effective when packs.yml configures none.
     */
    private String jarEncryptionKey = "";
    private boolean encryptionKeyConfigured;

    public static boolean hasResourcePack(File jarPluginFile) {
        return hasManifest(jarPluginFile, RESOURCE_PACK_PATH, true);
    }

    protected static boolean hasManifest(File jarPluginFile, String packPath, boolean rootFallback) {
        try (ZipFile jar = new ZipFile(jarPluginFile)) {
            return findManifestInJar(jar, packPath, rootFallback) != null;
        } catch (IOException e) {
            return false;
        }
    }

    @Nullable
    protected static ZipEntry findManifestInJar(ZipFile jar) {
        return findManifestInJar(jar, RESOURCE_PACK_PATH, true);
    }

    @Nullable
    protected static ZipEntry findManifestInJar(ZipFile jar, String packPath, boolean rootFallback) {
        ZipEntry manifest = jar.getEntry(packPath + "manifest.json");
        if (manifest == null) {
            manifest = jar.getEntry(packPath + "pack_manifest.json");
        }
        if (manifest == null && rootFallback) {
            manifest = jar.stream()
                    .filter(e -> !e.isDirectory() &&
                            (e.getName().toLowerCase(Locale.ROOT).endsWith("manifest.json") || e.getName().toLowerCase(Locale.ROOT).endsWith("pack_manifest.json")))
                    .filter(e -> {
                        File fe = new File(e.getName());
                        if (!fe.getName().equalsIgnoreCase("manifest.json") && !fe.getName().equalsIgnoreCase("pack_manifest.json")) {
                            return false;
                        }
                        return fe.getParent() == null || fe.getParentFile().getParent() == null;
                    })
                    .findFirst()
                    .orElse(null);
        }
        return manifest;
    }

    public JarPluginResourcePack(File jarPluginFile) {
        this(jarPluginFile, RESOURCE_PACK_PATH, true);
    }

    protected JarPluginResourcePack(File jarPluginFile, String packPath, boolean rootFallback) {
        if (!jarPluginFile.exists()) {
            throw new IllegalArgumentException(Server.getInstance().getLanguage()
                    .translateString("nukkit.resources.zip.not-found", jarPluginFile.getName()));
        }

        this.jarPluginFile = jarPluginFile;
        this.packPath = packPath;

        byte[] bytes;
        try (ZipFile jar = new ZipFile(jarPluginFile)) {
            ZipEntry manifest = findManifestInJar(jar, packPath, rootFallback);
            if (manifest == null) {
                throw new IllegalArgumentException(
                        Server.getInstance().getLanguage().translateString("nukkit.resources.zip.no-manifest"));
            }

            try (InputStream in = jar.getInputStream(manifest)) {
                this.manifest = JsonParser
                        .parseReader(new InputStreamReader(in, StandardCharsets.UTF_8))
                        .getAsJsonObject();
            }

            ZipEntry encryptionKeyEntry = jar.getEntry(packPath + "encryption.key");
            if (encryptionKeyEntry != null) {
                try (InputStream in = jar.getInputStream(encryptionKeyEntry)) {
                    this.jarEncryptionKey = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                }
            }

            bytes = zipPackEntries(jar, packPath);
        } catch (IOException e) {
            log.error("An error occurred while loading the resource pack inside of a jar plugin {}", jarPluginFile, e);
            throw new IllegalArgumentException("Failed to load resource pack from plugin jar: " + jarPluginFile.getName(), e);
        }

        this.zippedByteBuffer = ByteBuffer.allocateDirect(bytes.length);
        this.zippedByteBuffer.put(bytes);
        this.zippedByteBuffer.flip();
        this.sha256 = sha256(jarPluginFile, bytes);

        if (!this.verifyManifest()
                || !(this.manifest.getAsJsonObject("header").get("name") instanceof JsonPrimitive name)
                || !name.isString()) {
            throw new IllegalArgumentException(Server.getInstance().getLanguage().translateString("nukkit.resources.zip.invalid-manifest"));
        }
    }

    private static byte[] zipPackEntries(ZipFile jar, String packPath) throws IOException {
        ByteArrayOutputStream byteArrayOutputStream = new ByteArrayOutputStream();
        try (ZipOutputStream zipOutputStream = new ZipOutputStream(byteArrayOutputStream)) {
            Enumeration<? extends ZipEntry> entries = jar.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (entry.isDirectory() || !entry.getName().startsWith(packPath)
                        || entry.getName().endsWith("/encryption.key")) {
                    continue;
                }
                zipOutputStream.putNextEntry(new ZipEntry(entry.getName().substring(packPath.length())));
                try (InputStream in = jar.getInputStream(entry)) {
                    zipOutputStream.write(in.readAllBytes());
                }
                zipOutputStream.closeEntry();
            }
        }
        return byteArrayOutputStream.toByteArray();
    }

    private static byte[] sha256(File jarPluginFile, byte[] bytes) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(bytes);
        } catch (Exception e) {
            log.error("Failed to parse the SHA-256 of the resource pack inside of jar plugin {}", jarPluginFile.getName(), e);
            return null;
        }
    }

    @Override
    public int getPackSize() {
        return this.zippedByteBuffer.limit();
    }

    @Override
    public byte[] getSha256() {
        return this.sha256;
    }

    @Override
    public byte[] getPackChunk(int off, int len) {
        byte[] chunk;
        if (this.getPackSize() - off > len) {
            chunk = new byte[len];
        } else {
            chunk = new byte[this.getPackSize() - off];
        }

        try {
            zippedByteBuffer.get(off, chunk);
        } catch (Exception e) {
            log.error("An error occurred while processing the resource pack {} at offset:{} and length:{}", getPackName(), off, len, e);
        }

        return chunk;
    }

    /**
     * 生效密钥：packs.yml 显式配置优先，未配置时回退到 jar 内嵌密钥。
     * <p>
     * Effective key: an explicit packs.yml value wins, otherwise the jar key applies.
     */
    @Override
    public String getEncryptionKey() {
        return this.encryptionKeyConfigured ? super.getEncryptionKey() : this.jarEncryptionKey;
    }

    /**
     * {@code null} 表示未配置（回退到 jar 密钥），空串表示显式关闭加密。
     * <p>
     * {@code null} means unconfigured (falls back to the jar key); an empty string disables encryption.
     */
    @Override
    public void setEncryptionKey(String key) {
        this.encryptionKeyConfigured = key != null;
        super.setEncryptionKey(key);
    }
}
