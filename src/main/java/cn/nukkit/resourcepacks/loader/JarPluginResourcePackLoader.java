package cn.nukkit.resourcepacks.loader;

import cn.nukkit.Server;
import cn.nukkit.lang.BaseLang;
import cn.nukkit.resourcepacks.JarPluginBehaviourPack;
import cn.nukkit.resourcepacks.JarPluginResourcePack;
import cn.nukkit.resourcepacks.ResourcePack;
import com.google.common.io.Files;
import lombok.extern.log4j.Log4j2;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

@Log4j2
public class JarPluginResourcePackLoader implements ResourcePackLoader {

    protected final File jarPath;

    public JarPluginResourcePackLoader(File jarPath) {
        this.jarPath = jarPath;
    }

    @Override
    public ResourcePackLoader.Type getType() {
        return Type.PLUGIN;
    }

    @Override
    public List<ResourcePack> loadPacks() {
        var baseLang = Server.getInstance().getLanguage();
        List<ResourcePack> loadedResourcePacks = new ArrayList<>();
        for (File jar : ResourcePackLoader.listFilesInNameOrder(jarPath)) {
            if (jar.isDirectory() || !Files.getFileExtension(jar.getName()).equals("jar")) {
                continue;
            }
            loadedResourcePacks.addAll(loadPacksFromJar(jar, baseLang));
        }
        return loadedResourcePacks;
    }

    private static List<ResourcePack> loadPacksFromJar(File jar, BaseLang baseLang) {
        List<ResourcePack> loadedResourcePacks = new ArrayList<>();
        if (JarPluginResourcePack.hasResourcePack(jar)) {
            ResourcePack resourcePack = createPack(jar, () -> new JarPluginResourcePack(jar), baseLang);
            if (resourcePack != null) {
                loadedResourcePacks.add(resourcePack);
                logLoaded(jar, resourcePack, baseLang);
            }
        }
        for (String packPath : JarPluginBehaviourPack.findPackPaths(jar)) {
            ResourcePack behaviourPack = createPack(jar, () -> new JarPluginBehaviourPack(jar, packPath), baseLang);
            if (behaviourPack == null) {
                continue;
            }
            if (!behaviourPack.isBehaviourPack()) {
                log.warn("Ignoring pack in plugin '{}' without a data module", jar.getName());
                continue;
            }
            loadedResourcePacks.add(behaviourPack);
            logLoaded(jar, behaviourPack, baseLang);
        }
        return loadedResourcePacks;
    }

    @Nullable
    private static ResourcePack createPack(File jar, Supplier<ResourcePack> factory, BaseLang baseLang) {
        try {
            log.info(baseLang.translateString("nukkit.resources.plugin.loading", jar.getName()));
            return factory.get();
        } catch (RuntimeException e) {
            log.warn(baseLang.translateString("nukkit.resources.fail", new String[]{jar.getName(), e.getMessage()}), e);
            return null;
        }
    }

    private static void logLoaded(File jar, ResourcePack pack, BaseLang baseLang) {
        log.info(baseLang.translateString("nukkit.resources.plugin.loaded", new String[]{jar.getName(), pack.getPackName()}));
    }
}
