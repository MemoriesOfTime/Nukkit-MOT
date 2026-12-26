package cn.nukkit.blockentity.trialspawner;

import cn.nukkit.Player;
import cn.nukkit.level.Level;
import cn.nukkit.math.Vector3;

import java.util.ArrayList;
import java.util.List;

/**
 * 试炼刷怪笼与宝库共用的玩家检测：按方块坐标距离过滤，可选视线检查。
 * <p>
 * Shared player detection for trial spawners and vaults: block-position distance plus an optional
 * line-of-sight check.
 */
public final class RewardPlayerDetector {

    private static final double RAY_STEP = 0.2;

    private RewardPlayerDetector() {
    }

    /**
     * @param includeCreative 为 true 时把创造模式玩家也算作参与者（宝库口径）
     *                        <p>
     *                        when true, creative players count as participants (vault behaviour)
     */
    public static List<Player> detect(Level level, Vector3 pos, int range, boolean requireLineOfSight, boolean includeCreative) {
        List<Player> found = new ArrayList<>();
        double rangeSquared = (double) range * range;
        Vector3 center = new Vector3(pos.getFloorX() + 0.5, pos.getFloorY() + 0.5, pos.getFloorZ() + 0.5);
        for (Player player : level.getPlayers().values()) {
            if (player.isSpectator() || (!includeCreative && player.isCreative())) {
                continue;
            }
            if (blockDistanceSquared(player, pos) > rangeSquared) {
                continue;
            }
            if (requireLineOfSight && !hasLineOfSight(level, center, player.getEyePosition())) {
                continue;
            }
            found.add(player);
        }
        return found;
    }

    /**
     * 沿射线以固定步长采样，遇到不透明方块即视为遮挡。MOT 没有体素射线 API，步进采样在 14 格检测半径内足够稳定。
     * <p>
     * Samples the segment at a fixed step and treats the first opaque block as an obstruction. MOT has no
     * voxel raycast API, and step sampling is stable enough within the 14 block detection range.
     */
    public static boolean hasLineOfSight(Level level, Vector3 from, Vector3 to) {
        double dx = to.x - from.x;
        double dy = to.y - from.y;
        double dz = to.z - from.z;
        double length = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (length < RAY_STEP) {
            return true;
        }
        if (cn.nukkit.utils.CollisionHelper.traceAmanatidesWooWallNative(
                level, from.x, from.y, from.z, to.x, to.y, to.z, null) == 0) {
            return true;
        }
        int startX = from.getFloorX();
        int startY = from.getFloorY();
        int startZ = from.getFloorZ();
        for (double travelled = RAY_STEP; travelled < length - RAY_STEP; travelled += RAY_STEP) {
            double ratio = travelled / length;
            int x = (int) Math.floor(from.x + dx * ratio);
            int y = (int) Math.floor(from.y + dy * ratio);
            int z = (int) Math.floor(from.z + dz * ratio);
            if (x == startX && y == startY && z == startZ) {
                continue;
            }
            if (!level.getBlock(x, y, z).isTransparent()) {
                return false;
            }
        }
        return true;
    }

    private static double blockDistanceSquared(Vector3 first, Vector3 second) {
        double dx = first.getFloorX() - second.getFloorX();
        double dy = first.getFloorY() - second.getFloorY();
        double dz = first.getFloorZ() - second.getFloorZ();
        return dx * dx + dy * dy + dz * dz;
    }
}
