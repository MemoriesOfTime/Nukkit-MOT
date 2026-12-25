package cn.nukkit.resourcepacks;

import cn.nukkit.GameVersion;
import cn.nukkit.Nukkit;
import cn.nukkit.Server;
import cn.nukkit.network.protocol.ProtocolInfo;
import cn.nukkit.resourcepacks.loader.ResourcePackLoader;
import cn.nukkit.resourcepacks.loader.ZippedResourcePackLoader;
import cn.nukkit.utils.Config;
import cn.nukkit.utils.ConfigSection;
import cn.nukkit.utils.Utils;
import com.google.gson.JsonArray;
import it.unimi.dsi.fastutil.objects.Object2ObjectLinkedOpenHashMap;
import lombok.extern.log4j.Log4j2;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.util.*;

import static cn.nukkit.network.protocol.ProtocolInfo.SUPPORTED_PROTOCOLS;

@Log4j2
public class ResourcePackManager {

    private final Map<UUID, ResourcePack> allPacksById = new Object2ObjectLinkedOpenHashMap<>();
    private final Map<UUID, ResourcePack> resourcePacksById = new Object2ObjectLinkedOpenHashMap<>();
    private final Set<ResourcePack> resourcePacks = new LinkedHashSet<>();
    private final Map<UUID, ResourcePack> behaviorPacksById = new Object2ObjectLinkedOpenHashMap<>();
    private final Set<ResourcePack> behaviorPacks = new LinkedHashSet<>();
    private final Set<ResourcePackLoader> loaders;
    private final Set<ResourcePackLoader> pluginLoaders = new LinkedHashSet<>();
    private final Map<ResourcePackLoader, List<ResourcePack>> packsByLoader = new LinkedHashMap<>();
    private File packConfigFile;

    public ResourcePackManager(ResourcePackLoader... loaders) {
        this(new LinkedHashSet<>(Arrays.asList(loaders)));
    }

    public ResourcePackManager(Set<ResourcePackLoader> loaders) {
        this(loaders, new File(Nukkit.DATA_PATH, "resource_packs" + File.separator + "packs.yml"));
    }

    public ResourcePackManager(Set<ResourcePackLoader> loaders, File packConfigFile) {
        this.loaders = loaders;
        this.packConfigFile = packConfigFile;
        reloadPacks();
    }

    public ResourcePackManager(File path) {
        this(new ZippedResourcePackLoader(path));
    }

    /**
     * @deprecated use {@link #getResourceStack(GameVersion)}
     */
    @Deprecated
    public ResourcePack[] getResourceStack() {
        return this.resourcePacks.toArray(ResourcePack.EMPTY_ARRAY);
    }

    public ResourcePack[] getResourceStack(GameVersion gameVersion) {
        return this.resourcePacks.stream()
                .filter(pack -> pack.getPackProtocol() <= gameVersion.getProtocol())
                .filter(pack -> pack.getSupportType().isCompatibleWith(gameVersion))
                .toArray(ResourcePack[]::new);
    }

    public ResourcePack[] getBehaviorStack(GameVersion gameVersion) {
        return this.behaviorPacks.stream()
                .filter(pack -> pack.getPackProtocol() <= gameVersion.getProtocol())
                .filter(pack -> pack.getSupportType().isCompatibleWith(gameVersion))
                .toArray(ResourcePack[]::new);
    }

    public ResourcePack getPackById(UUID id) {
        return this.allPacksById.get(id);
    }

    public int getResourcePackCount() {
        return this.resourcePacks.size();
    }

    public int getBehaviorPackCount() {
        return this.behaviorPacks.size();
    }

    public void registerPackLoader(ResourcePackLoader loader) {
        if (this.loaders.add(loader)) {
            this.pluginLoaders.add(loader);
        }
    }

    /**
     * 移除所有通过 {@link #registerPackLoader(ResourcePackLoader)} 注册的插件加载器，
     * 并关闭其已加载的资源包。供完整重载在重新启用插件前调用，避免旧插件加载器跨次累积
     * 并钉住已卸载插件的类加载器。
     * <p>
     * Removes all plugin loaders registered through
     * {@link #registerPackLoader(ResourcePackLoader)} and closes the packs they loaded.
     * A full reload calls this before re-enabling plugins so stale loaders do not
     * accumulate across reloads or pin unloaded plugin class loaders.
     */
    public void clearPluginPackLoaders() {
        if (this.pluginLoaders.isEmpty()) {
            return;
        }
        Iterator<Map.Entry<ResourcePackLoader, List<ResourcePack>>> iterator = this.packsByLoader.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<ResourcePackLoader, List<ResourcePack>> entry = iterator.next();
            if (this.pluginLoaders.contains(entry.getKey())) {
                for (ResourcePack pack : entry.getValue()) {
                    closePackQuietly(pack);
                }
                iterator.remove();
            }
        }
        this.loaders.removeAll(this.pluginLoaders);
        this.pluginLoaders.clear();
        this.rebuildPackIndexes();
    }

    /**
     * 重新加载所有资源包。正在下载资源包的预登录玩家不做专门处理：其客户端锁定的
     * 旧实例 size/SHA-256 校验失败后自行报错，重连即按新实例重新下载。
     * <p>
     * Players mid-download (pre-login) are not handled specially: the transfer
     * they pinned fails validation on the client and they re-download from the
     * new instances on rejoin.
     * <p>
     * 必须先关闭旧实例再加载：释放快照文件句柄后，loader 才能物理删除并重建
     * 快照（Windows 上被句柄占用的名字处于 delete-pending，同名重建会以
     * ERROR_ACCESS_DENIED 失败），同时避免旧实例的 fd 与快照磁盘空间泄漏。
     * <p>
     * Old instances are then closed before loading: only with their snapshot
     * handles released can the loaders physically delete and re-create snapshot
     * files (on Windows a pinned name stays delete-pending and re-creation fails
     * with ERROR_ACCESS_DENIED), and it prevents the old instances' file
     * descriptors and snapshot disk space from leaking.
     * <p>
     * 应在主线程调用（与玩家资源包下载同线程，保证关闭时无在途读取）。
     * Must be called on the main thread (same thread as player pack downloads,
     * so no chunk read can be in flight while an old instance is closed).
     */
    public void reloadPacks() {
        this.reloadPacks(true);
    }

    /**
     * 本次重载实际重新读取的资源包与行为包数量。
     * <p>
     * Counts of resource packs and behaviour packs actually re-read by a reload.
     */
    public record ReloadResult(int resourcePacks, int behaviorPacks) {
    }

    /**
     * 重新加载资源包。{@code reloadPluginPacks} 为 {@code false} 时仅重载服务器
     * 数据目录中的资源包和行为包，插件提供的资源包保持现有实例不重新读取。
     * <p>
     * Reloads packs. When {@code reloadPluginPacks} is {@code false}, only packs from
     * the server data directories are reloaded; packs supplied by plugins keep their
     * current instances and are not re-read.
     */
    public void reloadPacks(boolean reloadPluginPacks) {
        this.reloadPacksWithResult(reloadPluginPacks);
    }

    /**
     * 重新加载资源包并返回本次实际重载的数量。
     * <p>
     * Reloads packs and returns how many were actually re-read by this call.
     */
    public ReloadResult reloadPacksWithResult(boolean reloadPluginPacks) {
        int reloadedResourcePacks = 0;
        int reloadedBehaviorPacks = 0;
        Map<ResourcePackLoader, List<ResourcePack>> nextPacksByLoader = new LinkedHashMap<>();
        for (ResourcePackLoader loader : this.loaders) {
            List<ResourcePack> loadedPacks;
            if (this.shouldReloadLoader(loader, reloadPluginPacks)) {
                // 仅关闭当前 loader 自己的旧实例后再加载：释放该 loader 的快照句柄，
                // 同时某个 loader 失败不会让其他 loader 的现有资源包一起失效。
                // Close only this loader's old instances before loading: releases its
                // snapshot handles, and a failure in one loader cannot invalidate packs
                // owned by other loaders.
                List<ResourcePack> oldPacks = this.packsByLoader.get(loader);
                if (oldPacks != null) {
                    for (ResourcePack pack : oldPacks) {
                        closePackQuietly(pack);
                    }
                }
                try {
                    loadedPacks = loader.loadPacks();
                } catch (RuntimeException e) {
                    log.error("Failed to reload resource packs from loader {}", loader.getClass().getName(), e);
                    loadedPacks = Collections.emptyList();
                }
                if (loadedPacks == null) {
                    loadedPacks = Collections.emptyList();
                }
                for (ResourcePack pack : loadedPacks) {
                    if (pack.isBehaviourPack()) {
                        reloadedBehaviorPacks++;
                    } else {
                        reloadedResourcePacks++;
                    }
                }
            } else {
                loadedPacks = this.packsByLoader.getOrDefault(loader, Collections.emptyList());
            }
            nextPacksByLoader.put(loader, loadedPacks);
        }
        this.packsByLoader.clear();
        this.packsByLoader.putAll(nextPacksByLoader);
        this.rebuildPackIndexes();

        this.applyPackConfig();

        log.info(Server.getInstance().getLanguage().translateString("nukkit.resources.success", String.valueOf(this.resourcePacks.size())));
        return new ReloadResult(reloadedResourcePacks, reloadedBehaviorPacks);
    }

    private void rebuildPackIndexes() {
        this.allPacksById.clear();
        this.resourcePacksById.clear();
        this.resourcePacks.clear();
        this.behaviorPacksById.clear();
        this.behaviorPacks.clear();
        this.packsByLoader.values().forEach(loadedPacks -> loadedPacks.forEach(pack -> {
            this.allPacksById.put(pack.getPackId(), pack);
            if (pack.isBehaviourPack()) {
                this.behaviorPacksById.put(pack.getPackId(), pack);
                this.behaviorPacks.add(pack);
            } else {
                this.resourcePacksById.put(pack.getPackId(), pack);
                this.resourcePacks.add(pack);
            }
        }));
    }

    private boolean shouldReloadLoader(ResourcePackLoader loader, boolean reloadPluginPacks) {
        // 仅内建的服务器数据目录加载器会在 reloadpack 时重载；通过 registerPackLoader
        // 动态注册的插件加载器（即使继承 ZippedResourcePackLoader）仅在完整 reload 时重载。
        // Only built-in server data-directory loaders reload on reloadpack; plugin loaders
        // registered through registerPackLoader (even ZippedResourcePackLoader subclasses)
        // reload only on a full reload.
        if (reloadPluginPacks) {
            return true;
        }
        return !this.pluginLoaders.contains(loader) && loader.getType() == ResourcePackLoader.Type.SERVER;
    }

    private static void closePackQuietly(ResourcePack pack) {
        if (pack instanceof AutoCloseable closeable) {
            try {
                closeable.close();
            } catch (Exception e) {
                log.debug("Failed to close resource pack {}", pack.getPackId(), e);
            }
        }
    }

    /**
     * 读取并应用 packs.yml 配置（CDN URL、加密密钥、栈优先级）
     * <p>
     * Load and apply packs.yml configuration (CDN URLs, encryption keys, stack priority)
     */
    private void applyPackConfig() {
        if (this.packConfigFile == null) {
            return;
        }
        if (!this.packConfigFile.exists()) {
            File parent = this.packConfigFile.getParentFile();
            if (parent != null) {
                parent.mkdirs();
            }
            try (InputStream in = Server.class.getClassLoader().getResourceAsStream("packs.yml")) {
                if (in != null) {
                    Utils.writeFile(this.packConfigFile, in);
                }
            } catch (IOException e) {
                log.warn("Failed to create default packs.yml", e);
                return;
            }
        }
        Config config;
        try {
            config = new Config(this.packConfigFile, Config.YAML);
        } catch (RuntimeException e) {
            log.warn("Failed to load packs.yml; pack-specific configuration was ignored", e);
            return;
        }
        if (!hasValidPackConfigStructure(config)) {
            log.warn("Invalid packs.yml structure: every top-level entry must be a pack section");
            return;
        }
        // 配置被删除或条目被移除时，复用的资源包实例必须清掉旧的 CDN/密钥设置。
        // Clear stale CDN/key settings on reused pack instances when config entries
        // disappear; freshly loaded instances start empty and skip these calls.
        for (List<ResourcePack> packs : this.packsByLoader.values()) {
            for (ResourcePack pack : packs) {
                String cdn = pack.getCDNUrl();
                if (cdn != null && !cdn.isEmpty()) {
                    pack.setCDNUrl("");
                }
                String key = pack.getEncryptionKey();
                if (key != null && !key.isEmpty()) {
                    pack.setEncryptionKey("");
                }
            }
        }
        Map<UUID, Integer> priorities = new HashMap<>();
        for (String packId : config.getSections("").keySet()) {
            ResourcePack pack;
            try {
                pack = this.getPackById(UUID.fromString(packId));
            } catch (IllegalArgumentException e) {
                log.warn("Invalid UUID in packs.yml: {}", packId);
                continue;
            }
            if (pack == null) {
                log.warn("Pack in packs.yml not found on disk: {}", packId);
                continue;
            }
            String cdn = config.getString(packId + ".cdn");
            if (!cdn.isEmpty()) {
                pack.setCDNUrl(cdn);
            }
            String keyPath = packId + ".key";
            if (config.exists(keyPath)) {
                pack.setEncryptionKey(config.getString(keyPath));
            }
            String priorityPath = packId + ".priority";
            if (config.exists(priorityPath)) {
                Object priority = config.get(priorityPath);
                if (priority instanceof Integer || priority instanceof Long || priority instanceof Short
                        || priority instanceof Byte) {
                    priorities.put(pack.getPackId(), ((Number) priority).intValue());
                } else {
                    log.warn("Invalid priority in packs.yml for pack {}: {} (expected a whole number)", packId, priority);
                }
            }
        }
        if (!priorities.isEmpty()) {
            orderByPriority(this.resourcePacks, priorities);
            orderByPriority(this.behaviorPacks, priorities);
        }
    }

    /**
     * 按 packs.yml 中的 priority 排列资源包栈：优先级高的位于栈的上层，其内容覆盖下层资源包。
     * <p>
     * Orders a stack by the {@code priority} set in packs.yml. The first pack of the stack is the top
     * one, whose textures and definitions override those of the packs below it, so a higher priority
     * is placed earlier. Packs without a priority count as 0; packs of equal priority keep their load
     * order (loader registration order, then file name), so the result never depends on the
     * filesystem.
     */
    private static void orderByPriority(Set<ResourcePack> stack, Map<UUID, Integer> priorities) {
        List<ResourcePack> ordered = new ArrayList<>(stack);
        ordered.sort(Comparator.comparingInt((ResourcePack pack) -> priorities.getOrDefault(pack.getPackId(), 0))
                .reversed());
        stack.clear();
        stack.addAll(ordered);
    }

    private static boolean hasValidPackConfigStructure(Config config) {
        for (Object value : config.getRootSection().values()) {
            if (!(value instanceof ConfigSection)) {
                return false;
            }
        }
        return true;
    }

    protected static class ProtocolConverter {
        private static final Map<String, Integer> PROTOCOL_MAP = new HashMap<>();

        static {
            Field[] fields = ProtocolInfo.class.getDeclaredFields();

            for (Field field : fields) {
                String fieldName = field.getName();
                if (fieldName.startsWith("v") && SUPPORTED_PROTOCOLS.contains(getFieldValue(field))) {
                    try {
                        String versionKey = fieldName.substring(1).replace("_", ".");
                        PROTOCOL_MAP.put(versionKey, (Integer) field.get(null));
                    } catch (IllegalAccessException e) {
                        log.error("Error accessing field {}: {}", fieldName, e.getMessage());
                    }
                }
            }
        }

        private static int getFieldValue(Field field) {
            try {
                return field.getInt(null);
            } catch (IllegalAccessException e) {
                throw new RuntimeException("Failed to get field value: " + field.getName(), e);
            }
        }

        public static int convertToProtocol(JsonArray minEngineVersion) {
            if (minEngineVersion == null || minEngineVersion.size() < 3) {
                throw new IllegalArgumentException("Invalid minEngineVersion array");
            }

            int major = minEngineVersion.get(0).getAsInt();
            int minor = minEngineVersion.get(1).getAsInt();
            int patch = minEngineVersion.get(2).getAsInt();

            String baseKey = major + "." + minor + "." + patch;

            if (minEngineVersion.size() >= 4) {
                int extra = minEngineVersion.get(3).getAsInt();
                String fullKey = baseKey + "." + extra;
                if (PROTOCOL_MAP.containsKey(fullKey)) {
                    return PROTOCOL_MAP.get(fullKey);
                }
            }

            if (PROTOCOL_MAP.containsKey(baseKey)) {
                return PROTOCOL_MAP.get(baseKey);
            }

            return findClosestProtocol(major, minor, patch);
        }

        private static int findClosestProtocol(int major, int minor, int patch) {
            for (int p = patch; p >= 0; p--) {
                String key = major + "." + minor + "." + p;
                if (PROTOCOL_MAP.containsKey(key)) {
                    return PROTOCOL_MAP.get(key);
                }
            }

            String minorKey = major + "." + minor + ".0";
            if (PROTOCOL_MAP.containsKey(minorKey)) {
                return PROTOCOL_MAP.get(minorKey);
            }

            return SUPPORTED_PROTOCOLS.get(0);
        }
    }
}
