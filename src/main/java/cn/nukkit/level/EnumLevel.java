package cn.nukkit.level;

import cn.nukkit.Server;
import cn.nukkit.level.generator.End;
import cn.nukkit.level.generator.Generator;
import cn.nukkit.math.Vector3;
import cn.nukkit.utils.serverconfig.category.WorldEntry;
import org.jetbrains.annotations.ApiStatus;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Default dimensions and their Levels
 */
public enum EnumLevel {

    OVERWORLD,
    NETHER,
    THE_END;

    private volatile Level level;

    /**
     * 获取该维度当前注册的世界，未启用或未加载时为 null。
     * <p>
     * Get the level registered for this dimension, or null when absent.
     */
    public Level getLevel() {
        return level;
    }

    /**
     * 世界注册时回填其所属维度槽位。
     * <p>
     * Internal: bind the slot of the dimension this level belongs to.
     */
    @ApiStatus.Internal
    public static void onLevelRegistered(Server server, Level level) {
        String folder = level.getFolderName();
        // 不能合并为 else-if：level-name 与维度同名时两个槽位都指向同一世界。
        // No else-if: a level-name equal to a dimension name binds both slots.
        if (server.netherEnabled && folder.equalsIgnoreCase("nether")) {
            NETHER.level = level;
        }
        if (server.endEnabled && folder.equalsIgnoreCase("the_end")) {
            THE_END.level = level;
        }
    }

    /**
     * 只清理仍指向该实例的槽位，同名新世界不受旧实例关闭影响。
     * <p>
     * Internal: clear only slots still referring to this instance, so a replacement survives a late close.
     */
    @ApiStatus.Internal
    public static void onLevelClosed(Level closedLevel) {
        if (closedLevel == null) {
            return;
        }
        for (EnumLevel dimension : values()) {
            if (dimension.level == closedLevel) {
                dimension.level = null;
            }
        }
    }

    /**
     * 确保默认维度世界存在并加载；nether/end 槽位由世界注册回填。
     * <p>
     * Internal: load the default dimension levels; nether/end slots are bound at registration.
     */
    @ApiStatus.Internal
    public static void initLevels() {
        Server server = Server.getInstance();
        OVERWORLD.level = server.getDefaultLevel();
        if (server.netherEnabled) {
            if (server.getLevelByName("nether") == null) {
                server.generateLevel("nether", System.currentTimeMillis(), Generator.getGenerator(Generator.TYPE_NETHER));
                server.loadLevel("nether");
            }
            List<String> multiNetherList = server.getServerConfig().worldSettings().multiNetherWorlds();
            if (!multiNetherList.isEmpty()) {
                Map<String, WorldEntry> worlds = server.getServerConfig().worldSettings().worlds();
                for (String world : multiNetherList) {
                    Server.multiNetherWorlds.add(world);
                    String nether = world + "-nether";
                    if (server.getLevelByName(nether) == null) {
                        WorldEntry entry = worlds != null ? worlds.get(nether) : null;
                        if (entry != null) {
                            long seed = entry.seed() != 0 ? entry.seed() : System.currentTimeMillis();
                            Class<? extends Generator> gen = Generator.getGenerator(entry.generator());
                            Map<String, Object> options = new HashMap<>();
                            String settings = entry.generatorSettings();
                            if (settings != null && !settings.isEmpty()) {
                                options.put("preset", settings);
                            }
                            server.generateLevel(nether, seed, gen, options);
                        } else {
                            server.generateLevel(nether, System.currentTimeMillis(), Generator.getGenerator(Generator.TYPE_NETHER));
                        }
                        server.loadLevel(nether);
                    }
                }
            }
        }
        if (server.endEnabled) {
            if (server.getLevelByName("the_end") == null) {
                server.generateLevel("the_end", System.currentTimeMillis(), Generator.getGenerator(Generator.TYPE_THE_END));
                server.loadLevel("the_end");
                Vector3 endSpawn = End.spawnPoint();
                server.getLevelByName("the_end").setSpawnLocation(
                        new Vector3(endSpawn.getX() + 0.5, endSpawn.getY() - 1, endSpawn.getZ() + 0.5));
            }
        }
    }
}
