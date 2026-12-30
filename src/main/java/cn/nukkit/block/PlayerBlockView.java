package cn.nukkit.block;

import cn.nukkit.GameVersion;
import cn.nukkit.Player;
import cn.nukkit.api.OnlyNetEase;
import cn.nukkit.level.GlobalBlockPalette;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.format.leveldb.structure.BlockStateSnapshot;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunk;
import cn.nukkit.math.BlockFace;
import cn.nukkit.network.protocol.ProtocolInfo;

import javax.annotation.Nullable;

/**
 * 按玩家版本解析特殊方块的碰撞形状，不修改世界中的方块。
 * <p>
 * Resolve special block shapes for a player without changing the world blocks.
 */
public final class PlayerBlockView {
    private final Player player;

    public PlayerBlockView(Player player) {
        this.player = player;
    }

    boolean usesConnectionStates() {
        return player.getGameVersion().getProtocol() >= ProtocolInfo.v1_26_50_27;
    }

    @OnlyNetEase
    boolean connectsFenceToStickyHead(Block block, BlockFace face) {
        return block instanceof BlockPistonHeadSticky head && head.getBlockFace() == face
                && player.getGameVersion() == GameVersion.V1_21_130_NETEASE;
    }

    boolean usesWallStates() {
        return player.getGameVersion().getProtocol() >= ProtocolInfo.v1_16_100;
    }

    @Nullable
    public Block forFootSupport(Block block) {
        Block visible = forCollision(block);
        if (visible == null || !visible.canPassThrough() || visible instanceof BlockEndPortal) return visible;
        GameVersion version = player.getGameVersion();
        if (version == null || visible.level != player.level) return null;
        // 旧表的 208:6/7 仍是末地烛，方向未定义。仅接受竖直烛顶落脚，不新增侧面阻挡。
        // Old tables name 208:6/7 as end rods with undefined facing. Accept only vertical tip support.
        if (visible instanceof BlockEndRod && version.getProtocol() < ProtocolInfo.v1_13_0) {
            return Block.get(Block.END_ROD, 0, visible, visible.layer);
        }
        return null;
    }

    public Block forCollision(Block block) {
        if (player.getGameVersion() == null || block == null || block.level != player.level) return block;
        if (!(block instanceof BlockDoor || block instanceof BlockFence || block instanceof BlockThin
                || block instanceof BlockWall || block instanceof BlockStairs || block instanceof BlockEndGateway
                || block instanceof BlockChorusPlant || block instanceof BlockEndRod)) return block;
        Block visible = project(block);
        if (visible instanceof BlockChorusPlant plant && player.getGameVersion().getProtocol() < ProtocolInfo.v1_26_60) {
            return connectedChorusPlant(plant);
        }
        if (visible instanceof BlockEndGateway gateway && player.getGameVersion().isNetEase()
                && visible.level != null && visible.level.getDimension() != Level.DIMENSION_THE_END) {
            BlockEndGateway shape = (BlockEndGateway) gateway.clone();
            shape.solidForClient = true;
            return shape;
        }
        if (!(visible instanceof BlockDoor || visible instanceof BlockFence || visible instanceof BlockThin
                || visible instanceof BlockWall || visible instanceof BlockStairs && !usesConnectionStates())) {
            return visible;
        }
        // 邻居查询只投影状态，避免相邻楼梯或门的上下半部相互递归。
        // Project neighbours only once so that stairs and paired door halves cannot recurse.
        BlockMeta shape = (BlockMeta) (visible == block ? visible.clone() : visible);
        shape.collisionView = this;
        if (shape instanceof BlockStairs stairs) stairs.updateCorner();
        return shape;
    }

    private BlockChorusPlant connectedChorusPlant(BlockChorusPlant plant) {
        BlockChorusPlant shape = (BlockChorusPlant) plant.clone();
        shape.connections = 0;
        for (BlockFace face : BlockFace.values()) {
            Block neighbour = plant.getSideIfLoadedOrNull(face);
            if (neighbour == null) continue;
            int id = project(neighbour).getId();
            if (id == Block.CHORUS_PLANT || id == Block.CHORUS_FLOWER || face == BlockFace.DOWN && id == Block.END_STONE) {
                shape.connections |= 1 << face.getIndex();
            }
        }
        return shape;
    }

    Block project(Block block) {
        int id = block.getId();
        int data = block.getDamage();
        if (id == Block.AIR) return block;
        if (block instanceof BlockChorusPlant plant && player.getGameVersion().getProtocol() >= ProtocolInfo.v1_26_60) {
            return savedChorusPlant(plant);
        }
        int state = getPaletteState(player.getGameVersion(), block);
        if (state == -1) return block;
        if ((state & BlockDoor.DOOR_TOP_BIT) != 0 && Block.isDoor(state >> Block.DATA_BITS)) {
            int protocol = player.getGameVersion().getProtocol();
            if (protocol < ProtocolInfo.v1_16_100 && protocol != ProtocolInfo.v1_12_0) {
                // 反查可能得到 8 或 24，实际铰链均由最低位决定。
                // Both 8 and 24 can map to the same upper half. Only bit zero determines its hinge.
                state = (state & ~BlockDoor.DOOR_HINGE_BIT) | ((state & 1) << 4);
            }
        }
        if (state == (id << Block.DATA_BITS | data)) return block;
        return Block.get(state >> Block.DATA_BITS, state & Block.DATA_MASK, block, block.layer);
    }

    // 同一个旧 ID 可对应多种连接形状，不能从元数据还原。
    // Different saved connections share the same legacy ID and metadata.
    private BlockChorusPlant savedChorusPlant(BlockChorusPlant plant) {
        if (plant.level == null || plant.layer != 0) return plant;
        FullChunk chunk = plant.level.getChunkIfLoaded(plant.getChunkX(), plant.getChunkZ());
        if (!(chunk instanceof LevelDBChunk db) || !db.isGenerated()) return plant;
        BlockStateSnapshot state = db.getBlockStateSnapshot(plant.getFloorX(), plant.getFloorY(), plant.getFloorZ());
        if (state == null || state.isCustom() || state.getLegacyId() != Block.CHORUS_PLANT) return plant;
        var properties = state.getVanillaState().getCompound("states");
        BlockChorusPlant shape = (BlockChorusPlant) plant.clone();
        shape.connections = 0;
        for (BlockFace face : BlockFace.values()) {
            if (properties.getBoolean("minecraft:connection_" + face.getName())) {
                shape.connections |= 1 << face.getIndex();
            }
        }
        return shape;
    }

    private static int getPaletteState(GameVersion version, Block block) {
        int id = block.getId();
        int data = block.getDamage();
        if (version.getProtocol() < ProtocolInfo.v1_2_13) return (id & 0xff) << Block.DATA_BITS | (data & 0xf);
        int wireId = GlobalBlockPalette.getOrCreateRuntimeId(version, id, data);
        if (GlobalBlockPalette.shouldUseHashedBlockNetworkIds(version)) {
            return GlobalBlockPalette.getLegacyFullIdFromHashId(version, wireId);
        }
        return GlobalBlockPalette.getLegacyFullId(version, wireId);
    }
}
