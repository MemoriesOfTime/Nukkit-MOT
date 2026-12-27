package cn.nukkit.entity.passive.bee;

import cn.nukkit.blockentity.BlockEntity;
import cn.nukkit.blockentity.BlockEntityBeehive;
import cn.nukkit.entity.EntityFlying;
import cn.nukkit.entity.route.FlightNavigation;
import cn.nukkit.entity.route.FlightPath;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.math.BlockFace;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.math.Vector3;

import java.util.HashMap;
import java.util.Map;

public record BeeNavigation(BlockVector3 nest) implements FlightNavigation.Goal {
    public static final FlightNavigation.Goal FLOWERS = BeePollination::findFlower;
    public static final BeeNavigation HIVES = new BeeNavigation(null);

    @Override
    public FlightPath find(EntityFlying bee) {
        Vector3 home = nest == null ? null : nest.asVector3();
        Map<BlockVector3, Vector3> entrances = new HashMap<>();
        FullChunk remembered = home == null ? null : bee.level.getChunkIfLoaded(home.getChunkX(), home.getChunkZ());
        if (remembered != null && remembered.isGenerated()
                && bee.level.getBlockEntityIfLoaded(home) instanceof BlockEntityBeehive hive) {
            addEntrances(hive, entrances);
            FlightPath known = FlightPath.plan(bee, entrances);
            if (known != null) {
                return known;
            }
            entrances.clear();
        }
        for (int cx = bee.getChunkX() - 1; cx <= bee.getChunkX() + 1; cx++) {
            for (int cz = bee.getChunkZ() - 1; cz <= bee.getChunkZ() + 1; cz++) {
                FullChunk chunk = bee.level.getChunkIfLoaded(cx, cz);
                if (chunk != null && chunk.isGenerated()) {
                    collectHives(bee, chunk, entrances);
                }
            }
        }
        if (home != null) {
            entrances.values().removeIf(home::equals);
        }
        return FlightPath.plan(bee, entrances);
    }

    private static void collectHives(EntityFlying bee, FullChunk chunk, Map<BlockVector3, Vector3> entrances) {
        for (BlockEntity tile : chunk.getBlockEntities().values()) {
            if (tile instanceof BlockEntityBeehive hive && Math.abs(hive.y - bee.getFloorY()) <= 10
                    && Math.abs(hive.x - bee.getFloorX()) <= 16 && Math.abs(hive.z - bee.getFloorZ()) <= 16) {
                addEntrances(hive, entrances);
            }
        }
    }

    private static void addEntrances(BlockEntityBeehive hive, Map<BlockVector3, Vector3> entrances) {
        if (hive.closed || hive.isFull() || !hive.isBlockEntityValid() || hive.isNearFire()) {
            return;
        }
        Vector3 pos = hive.floor();
        for (BlockFace face : hive.scanValidSpawnFaces()) {
            entrances.put(pos.getSide(face).asBlockVector3(), pos);
        }
    }
}
