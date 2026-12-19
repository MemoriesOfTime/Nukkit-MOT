package cn.nukkit.resourcepacks;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.jetbrains.annotations.ApiStatus;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import java.util.zip.ZipFile;

/**
 * 此类描述了放在jar插件文件内assets/behaviour_packs目录的行为包相关文件。
 * <p>
 * Describes a behaviour pack bundled in a plugin jar under assets/behaviour_packs/.
 */
public class JarPluginBehaviourPack extends JarPluginResourcePack {
    public static final String BEHAVIOUR_PACK_PATH = "assets/behaviour_packs/";

    private final boolean behaviourPack;

    /**
     * 多个子目录包含行为包时，需明确指定包路径。
     * <p>
     * An explicit pack path is required when multiple subdirectories contain packs.
     */
    public JarPluginBehaviourPack(File jarPluginFile) {
        this(jarPluginFile, singlePackPath(jarPluginFile));
    }

    private static String singlePackPath(File jarPluginFile) {
        List<String> paths = findPackPaths(jarPluginFile);
        if (paths.size() > 1) {
            throw new IllegalArgumentException("Multiple behaviour packs in " + jarPluginFile.getName()
                    + ", specify a pack path");
        }
        return paths.isEmpty() ? BEHAVIOUR_PACK_PATH : paths.get(0);
    }

    /**
     * @param packPath 包内容在 jar 内的根目录前缀（以 '/' 结尾）
     *                 <p>
     *                 pack root prefix inside the jar, ending with '/'
     */
    @ApiStatus.Internal
    public JarPluginBehaviourPack(File jarPluginFile, String packPath) {
        super(jarPluginFile, packPath, false);
        this.behaviourPack = hasDataModule(this.manifest);
    }

    /**
     * 查找 jar 内所有行为包根目录：优先使用 {@code assets/behaviour_packs/} 根目录下的清单，
     * 否则读取其一级子目录中带清单的包。
     * <p>
     * Finds every behaviour pack root in the jar: prefers a manifest directly under
     * {@code assets/behaviour_packs/}, otherwise accepts packs in its immediate subdirectories.
     */
    public static List<String> findPackPaths(File jarPluginFile) {
        List<String> paths = new ArrayList<>();
        try (ZipFile jar = new ZipFile(jarPluginFile)) {
            if (findManifestInJar(jar, BEHAVIOUR_PACK_PATH, false) != null) {
                paths.add(BEHAVIOUR_PACK_PATH);
                return paths;
            }
            TreeSet<String> roots = new TreeSet<>();
            jar.stream().forEach(entry -> {
                if (entry.isDirectory()) {
                    return;
                }
                String name = entry.getName();
                if (!name.startsWith(BEHAVIOUR_PACK_PATH)) {
                    return;
                }
                String relative = name.substring(BEHAVIOUR_PACK_PATH.length());
                int slash = relative.indexOf('/');
                if (slash <= 0) {
                    return;
                }
                String leaf = relative.substring(slash + 1);
                if (leaf.equals("manifest.json") || leaf.equals("pack_manifest.json")) {
                    roots.add(BEHAVIOUR_PACK_PATH + relative.substring(0, slash + 1));
                }
            });
            paths.addAll(roots);
        } catch (IOException e) {
            return paths;
        }
        return paths;
    }

    public static boolean hasBehaviourPack(File jarPluginFile) {
        return !findPackPaths(jarPluginFile).isEmpty();
    }

    @Override
    public boolean isBehaviourPack() {
        return this.behaviourPack;
    }

    @Override
    public boolean isAddonPack() {
        return this.behaviourPack;
    }

    private static boolean hasDataModule(JsonObject manifest) {
        if (!manifest.has("modules") || !manifest.get("modules").isJsonArray()) {
            return false;
        }
        for (JsonElement moduleElement : manifest.getAsJsonArray("modules")) {
            if (!moduleElement.isJsonObject()) {
                continue;
            }
            JsonElement type = moduleElement.getAsJsonObject().get("type");
            if (type != null && type.isJsonPrimitive() && type.getAsJsonPrimitive().isString()
                    && "data".equals(type.getAsString())) {
                return true;
            }
        }
        return false;
    }
}
