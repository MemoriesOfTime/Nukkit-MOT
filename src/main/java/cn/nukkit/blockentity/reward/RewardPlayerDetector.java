package cn.nukkit.blockentity.reward;

import cn.nukkit.Player;
import cn.nukkit.block.Block;
import cn.nukkit.block.BlockID;
import cn.nukkit.level.Level;
import cn.nukkit.math.NukkitMath;
import cn.nukkit.math.Vector3;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 宝库 / 试炼刷怪笼共用的玩家检测：方块坐标距离 + 旁观过滤 + 可选视线判定。
 * <p>
 * Shared player detection for vaults and trial spawners: block-coordinate distance, spectator
 * filtering and optional line of sight.
 */
public final class RewardPlayerDetector {

    /**
     * 视线采样步长（方块）；0.25 保证不会跳过一格墙。
     * <p>
     * Ray-march step in blocks; 0.25 cannot skip a one-block wall.
     */
    private static final double SIGHT_STEP = 0.25;

    private RewardPlayerDetector() {
    }

    /**
     * @param requireLineOfSight 试炼刷怪笼的首次扫描需要视线，宝库不需要
     *            <p>
     *            The trial spawner's first scan requires line of sight; a vault never does
     * @param includeCreative 宝库包含创造玩家，试炼刷怪笼排除
     *            <p>
     *            Vaults include creative players, trial spawners exclude them
     */
    public static List<Player> detect(Level level, Vector3 pos, double range, boolean requireLineOfSight,
                                      boolean includeCreative) {
        List<Player> result = new ArrayList<>();
        double rangeSquared = range * range;
        int bx = pos.getFloorX();
        int by = pos.getFloorY();
        int bz = pos.getFloorZ();

        for (Player player : level.getPlayers().values()) {
            if (player.isSpectator() || (!includeCreative && player.isCreative())) {
                continue;
            }
            double dx = player.getFloorX() - bx;
            double dy = player.getFloorY() - by;
            double dz = player.getFloorZ() - bz;
            if (dx * dx + dy * dy + dz * dz > rangeSquared) {
                continue;
            }
            if (requireLineOfSight && !hasLineOfSight(level, bx, by, bz, player)) {
                continue;
            }
            result.add(player);
        }
        return result;
    }

    /**
     * 把持久 UUID 折成 64 位作为 Bedrock actor unique id 的替身；MOT 的实体 id 每次登录都会变，不能用于记录已领奖。
     * <p>
     * Folds the persistent UUID into 64 bits as a stand-in for the Bedrock actor unique id; MOT's entity
     * id is per-session and would let a relogged player loot the vault again.
     */
    public static long actorId(Player player) {
        UUID uuid = player.getUniqueId();
        return uuid.getMostSignificantBits() ^ uuid.getLeastSignificantBits();
    }

    private static boolean hasLineOfSight(Level level, int bx, int by, int bz, Player player) {
        double ox = bx + 0.5;
        double oy = by + 0.5;
        double oz = bz + 0.5;
        double dx = player.x - ox;
        double dy = player.y + player.getEyeHeight() - oy;
        double dz = player.z - oz;

        double length = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (length < SIGHT_STEP) {
            return true;
        }
        int steps = (int) Math.ceil(length / SIGHT_STEP);
        for (int i = 1; i < steps; i++) {
            double t = i / (double) steps;
            int x = NukkitMath.floorDouble(ox + dx * t);
            int y = NukkitMath.floorDouble(oy + dy * t);
            int z = NukkitMath.floorDouble(oz + dz * t);
            if (x == bx && y == by && z == bz) {
                continue;
            }
            if (!level.isYInRange(y)) {
                return false;
            }
            Block block = level.getBlock(x, y, z);
            if (block.getId() == BlockID.AIR || block.isTransparent()) {
                continue;
            }
            return false;
        }
        return true;
    }
}
