package cn.nukkit.block;

import cn.nukkit.GameVersion;
import cn.nukkit.Player;
import cn.nukkit.PlayerHandle;
import cn.nukkit.api.OnlyNetEase;
import cn.nukkit.level.BlockPalette;
import cn.nukkit.level.GlobalBlockPalette;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.Chunk;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.format.generic.BaseFullChunk.BlockChanges;
import cn.nukkit.level.format.leveldb.structure.BlockStateSnapshot;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunk;
import cn.nukkit.level.format.leveldb.structure.StateBlockStorage;
import cn.nukkit.level.util.PalettedBlockStorage;
import cn.nukkit.math.BlockFace;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.network.protocol.*;
import cn.nukkit.network.protocol.types.BlockChangeEntry;
import cn.nukkit.network.protocol.types.SubChunkRequestResult;
import cn.nukkit.utils.BinaryStream;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import org.jetbrains.annotations.ApiStatus;

import javax.annotation.Nullable;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 玩家移动使用下发的方块形状，只保留与区块调色板结果不同的更新。
 * <p>
 * Movement uses the sent shapes. Only updates differing from the chunk palette need storage.
 */
public final class PlayerBlockView {
    private final Player player;
    private final Map<Long, Map<Integer, Integer>> overrides = new ConcurrentHashMap<>();

    public PlayerBlockView(Player player) {
        this.player = player;
    }

    // 同一格在一次广播前可能改动多次。发送被取消时，保留玩家最后看到的状态。
    // Several edits can share one broadcast. Keep the last visible state if that send is cancelled.
    public void retainUntilSent(Block previous, @Nullable BlockStateSnapshot snapshot) {
        if (previous.level != player.level || player.getGameVersion() == null) return;
        if (previous.layer == 1 && player.getGameVersion().getProtocol() < ProtocolInfo.v1_4_0) return;
        long column = Level.chunkHash(previous.getChunkX(), previous.getChunkZ());
        if (!player.hasClientChunk(column)) return;
        int key = localKey(previous.getFloorX(), previous.getFloorY(), previous.getFloorZ()) | previous.layer;
        overrides.compute(column, (index, cells) -> {
            if (cells == null) cells = new ConcurrentHashMap<>();
            cells.computeIfAbsent(key, ignored -> paletteState(previous, snapshot));
            return cells;
        });
    }

    public void onPacketSent(DataPacket packet) {
        GameVersion version = player.getGameVersion();
        if (version == null || player.level == null) return;
        if (packet instanceof UpdateBlockPacket update) {
            int layer = version.getProtocol() >= ProtocolInfo.v1_4_0 ? update.dataLayer : 0;
            if (layer < 0 || layer > 1) return;
            int sent = version.getProtocol() < ProtocolInfo.v1_2_13
                    ? legacyState(update.blockId, update.blockData) : update.blockRuntimeId;
            onBlockSent(new BlockVector3(update.x, update.y, update.z), sent, layer);
        } else if (packet instanceof UpdateSubChunkBlocksPacket batch) {
            for (BlockChangeEntry change : batch.standardBlocks) {
                onBlockSent(change.blockPos(), (int) change.runtimeID(), 0);
            }
            for (BlockChangeEntry change : batch.extraBlocks) {
                onBlockSent(change.blockPos(), (int) change.runtimeID(), 1);
            }
        } else if (packet instanceof LevelChunkPacket column) {
            onColumnSent(column, null);
        }
    }

    @ApiStatus.Internal
    public void onColumnSent(LevelChunkPacket column, @Nullable BlockChanges changes) {
        if (player.level == null || player.getGameVersion() == null || column.requestSubChunks) return;
        if (column.protocol >= ProtocolInfo.v1_20_60 && column.dimension != player.level.getDimension()) return;
        onColumnSent(Level.chunkHash(column.chunkX, column.chunkZ), changes);
    }

    @ApiStatus.Internal
    public void onColumnSent(long column, @Nullable BlockChanges changes) {
        if (changes == null || changes.isEmpty()) {
            forgetColumn(column);
            return;
        }
        Map<Integer, Integer> cells = new ConcurrentHashMap<>();
        changes.forEach((previous, snapshot) -> {
            if (previous.layer == 1 && player.protocol < ProtocolInfo.v1_4_0) return;
            int key = localKey(previous.getFloorX(), previous.getFloorY(), previous.getFloorZ()) | previous.layer;
            cells.computeIfAbsent(key, ignored -> paletteState(previous, snapshot));
        });
        if (cells.isEmpty()) forgetColumn(column);
        else overrides.put(column, cells);
    }

    private void onBlockSent(BlockVector3 position, int sent, int layer) {
        if (position.y < player.level.getMinBlockY() || position.y > player.level.getMaxBlockY()) return;
        long column = Level.chunkHash(position.x >> 4, position.z >> 4);
        if (!player.hasClientChunk(column)) return;
        FullChunk chunk = player.level.getChunkIfLoaded(position.x >> 4, position.z >> 4);
        if (chunk == null || !chunk.isGenerated()) return;

        int x = position.x & 15;
        int z = position.z & 15;
        int key = localKey(x, position.y, z) | layer;
        GameVersion version = player.getGameVersion();
        int state;
        if (layer == 1) {
            int id = decode(version, sent) >> Block.DATA_BITS;
            // 此客户端忽略含水层的熔岩更新，上一帧的水仍然生效。
            // This client ignores a lava update in the waterlogged layer, retaining any previous water.
            if (version == GameVersion.V1_21_130_NETEASE && Block.isLava(id)) return;
            int expected = chunk.getBlockRuntimeId(version, x, position.y, z, 1);
            int fluid = secondaryFluid(version, id);
            state = sent == expected || fluid == secondaryFluid(version, decode(version, expected) >> Block.DATA_BITS)
                    ? -1 : fluid << Block.DATA_BITS;
        } else {
            boolean legacy = version.getProtocol() < ProtocolInfo.v1_2_13;
            int expected = legacy ? legacyState(chunk.getBlockId(x, position.y, z, 0), chunk.getBlockData(x, position.y, z, 0))
                    : chunkNetworkId(chunk, position, version);
            state = sent == expected ? -1 : (legacy ? sent : decodeUpdate(version, sent));
        }
        // 即使单格更新与当前世界一致，随后到达的区段也可能覆盖它。
        // A later section can overwrite even an update that currently matches the world.
        if (version.getProtocol() >= ProtocolInfo.v1_18_0 && player.level.isOwnThread()) {
            var requests = new PlayerHandle(player).getSubChunkRequestState();
            if (requests != null) requests.rememberEarlyUpdate(column, position.y >> 4, key);
        }
        if (state == -1 && (overrides.isEmpty() || !overrides.containsKey(column))) return;
        overrides.compute(column, (index, cells) -> {
            if (state == -1) {
                if (cells == null) return null;
                cells.remove(key);
                return cells.isEmpty() ? null : cells;
            }
            if (cells == null) cells = new ConcurrentHashMap<>();
            cells.put(key, state);
            return cells;
        });
    }

    // 第二层只影响流体接触，不能把该层的实心方块当成脚下支撑。
    // Only fluid contact uses the second layer. A solid update there cannot support a player.
    private static int secondaryFluid(GameVersion version, int id) {
        if (version == GameVersion.V1_21_130_NETEASE && !Block.isWater(id)) return Block.AIR;
        return fluidId(id);
    }

    private static int fluidId(int id) {
        if (Block.isWater(id) || id == Block.BUBBLE_COLUMN) return Block.WATER;
        return Block.isLava(id) ? Block.LAVA : Block.AIR;
    }

    public int fluidAt(Block visible) {
        int fluid = fluidId(visible.getId());
        GameVersion version = player.getGameVersion();
        if (fluid != Block.AIR || version == null || version.getProtocol() < ProtocolInfo.v1_4_0) return fluid;
        Block extra = player.level.getBlock(visible, 1, false);
        return extra == null ? Block.AIR : secondaryFluid(version, project(extra).getId());
    }

    private static int chunkNetworkId(FullChunk chunk, BlockVector3 position, GameVersion version) {
        if (chunk instanceof LevelDBChunk db && version.getProtocol() >= ProtocolInfo.v1_26_60) {
            BlockStateSnapshot snapshot = db.getBlockStateSnapshot(position.x, position.y, position.z);
            if (snapshot != null) {
                return StateBlockStorage.getNetworkId(GlobalBlockPalette.getPaletteByProtocol(version),
                        GlobalBlockPalette.shouldUseHashedBlockNetworkIds(version), snapshot);
            }
        }
        return chunk.getBlockRuntimeId(version, position.x & 15, position.y, position.z & 15, 0);
    }

    // 完整列会忽略主动推送的区段。只有请求处理器确认送达的条目才能替换玩家视图。
    // Full columns ignore unsolicited sections. Only a confirmed response can replace the player's view.
    @ApiStatus.Internal
    public void onSubChunkSent(SubChunkPacket packet, int index, @Nullable byte[] section) {
        if (player.level == null || packet.dimension != player.level.getDimension()) return;
        // 绝对坐标格式只写入首项。
        // The absolute-position codec writes at most one entry.
        boolean relative = player.protocol >= ProtocolInfo.v1_18_10;
        if (!relative && index != 0) return;
        SubChunkPacket.SubChunkData entry = packet.subChunks.get(index);
        if (entry.result != SubChunkRequestResult.SUCCESS && entry.result != SubChunkRequestResult.SUCCESS_ALL_AIR) return;
        BlockVector3 pos = relative ? packet.centerPosition.add(entry.offset) : entry.position;
        long column = Level.chunkHash(pos.x, pos.z);
        var requests = new PlayerHandle(player).getSubChunkRequestState();
        Set<Integer> early = requests == null ? Set.of() : requests.takeEarlyUpdates(column, pos.y);
        // 网易端会在安装区段后重放早到的单格更新。
        // NetEase replays early block updates after it installs the section.
        boolean replay = player.getGameVersion() == GameVersion.V1_21_130_NETEASE;
        Map<Integer, Integer> replacement = entry.result == SubChunkRequestResult.SUCCESS_ALL_AIR
                ? airOverrides(pos, column) : sectionOverrides(pos, section, early);
        if (replay && !replacement.isEmpty()) replacement.keySet().removeAll(early);
        if (replacement.isEmpty() && !overrides.containsKey(column)) return;
        overrides.compute(column, (key, cells) -> {
            if (cells == null) return replacement.isEmpty() ? null : replacement;
            cells.keySet().removeIf(cell -> cell >> 13 == pos.y && !(replay && early.contains(cell)));
            cells.putAll(replacement);
            return cells.isEmpty() ? null : cells;
        });
    }

    // 异步读取区段和修改方块可能交错。只在存在差异时查发出的调色板，避免猜测加锁顺序。
    // Section reads can race edits. Resolve only affected cells from the sent palette, independent of lock order.
    private Map<Integer, Integer> sectionOverrides(BlockVector3 pos, byte[] data, Set<Integer> early) {
        var old = overrides.get(Level.chunkHash(pos.x, pos.z));
        if ((old == null && early.isEmpty()) || data == null || data.length == 0) return Map.of();
        var keys = new IntOpenHashSet(early);
        if (old != null) {
            for (int key : old.keySet()) {
                if (key >> 13 == pos.y) keys.add(key);
            }
        }
        if (keys.isEmpty()) return Map.of();
        FullChunk chunk = player.level.getChunkIfLoaded(pos.x, pos.z);
        if (chunk == null || !chunk.isGenerated()) return Map.of();
        var stream = new BinaryStream(data);
        int format = stream.getByte();
        if (format != 8 && format != 9) return Map.of();
        int layers = stream.getByte();
        if (format == 9) stream.getByte();
        var primary = layers > 0 ? PalettedBlockStorage.readFromNetwork(stream) : null;
        var secondary = layers > 1 ? PalettedBlockStorage.readFromNetwork(stream) : null;
        GameVersion version = player.getGameVersion();
        Map<Integer, Integer> cells = new ConcurrentHashMap<>();
        for (int key : keys) {
            int x = (key >> 1) & 15;
            int z = (key >> 5) & 15;
            int y = key >> 9;
            int layer = key & 1;
            var storage = layer == 0 ? primary : secondary;
            int sent = storage == null ? GlobalBlockPalette.getOrCreateRuntimeId(version, Block.AIR, 0)
                    : storage.getBlock(x, y & 15, z);
            int expected = layer == 0 ? chunkNetworkId(chunk, new BlockVector3((pos.x << 4) | x, y, (pos.z << 4) | z), version)
                    : chunk.getBlockRuntimeId(version, x, y, z, 1);
            if (sent != expected) cells.put(key, decodeUpdate(version, sent));
        }
        return cells;
    }

    // 全空气快照可能早于本刻的方块改动。仅当区段已非空时才需要逐格记录差异。
    // An all-air snapshot can predate edits in this tick. Only a now non-empty section needs a cell scan.
    private Map<Integer, Integer> airOverrides(BlockVector3 pos, long column) {
        if (!player.hasClientChunk(column) || pos.y < (player.level.getMinBlockY() >> 4)
                || pos.y > (player.level.getMaxBlockY() >> 4)) return Map.of();
        FullChunk chunk = player.level.getChunkIfLoaded(pos.x, pos.z);
        if (chunk == null || !chunk.isGenerated()) return Map.of();
        if (chunk instanceof Chunk sectioned) {
            var sections = sectioned.getSections();
            int index = pos.y + sectioned.getSectionOffset();
            if (sections != null && (index < 0 || index >= sections.length
                    || sections[index] == null || sections[index].isEmpty())) return Map.of();
        }

        GameVersion version = player.getGameVersion();
        Map<Integer, Integer> cells = new ConcurrentHashMap<>();
        for (int i = 0; i < 4096; i++) {
            int x = i & 15;
            int z = i >> 4 & 15;
            int y = (pos.y << 4) + (i >> 8);
            int key = localKey(x, y, z);
            if (chunk.getBlockId(x, y, z, 0) != Block.AIR) cells.put(key, Block.AIR);
            if (secondaryFluid(version, chunk.getBlockId(x, y, z, 1)) != Block.AIR) cells.put(key | 1, Block.AIR);
        }
        return cells;
    }

    private static int localKey(int x, int y, int z) {
        // 低位留给方块层，算术右移保留负区段的符号。
        // Reserve bit zero for the layer. Arithmetic shifts preserve negative section numbers.
        return (y << 9) | (z & 15) << 5 | (x & 15) << 1;
    }

    public void forgetColumn(long column) {
        overrides.remove(column);
    }

    public void clear() {
        overrides.clear();
    }

    public boolean hasOverrides() {
        return !overrides.isEmpty();
    }

    boolean usesConnectionStates() {
        return player.getGameVersion().getProtocol() >= ProtocolInfo.v1_26_50_27;
    }

    boolean usesLegacyColumnOffset() {
        return player.getGameVersion().getProtocol() < ProtocolInfo.v1_21_80;
    }

    boolean wrapsColumnXSeed() {
        int protocol = player.getGameVersion().getProtocol();
        return protocol >= ProtocolInfo.v1_21_80 && protocol < ProtocolInfo.v1_26_60;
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
        return collisionShape(block, project(block));
    }

    // 单格替换决定移动方块是否可见，载荷自身由方块实体下发。
    // An overlay determines whether the moving block is visible. Its payload comes from the block entity.
    @Nullable
    public Block forCarriedBlock(Block block) {
        if (player.getGameVersion() == null || block.level != player.level) return block;
        if (!(project(Block.get(Block.MOVING_BLOCK, 0, block)) instanceof BlockPistonExtension)) return null;
        return collisionShape(block, projectState(block, getPaletteState(player.getGameVersion(), block)));
    }

    private Block collisionShape(Block block, Block visible) {
        if (visible instanceof BlockChorusPlant plant && player.getGameVersion().getProtocol() < ProtocolInfo.v1_26_60) {
            return connectedChorusPlant(plant);
        }
        if (visible instanceof BlockEndGateway gateway && player.getGameVersion().isNetEase()
                && visible.level != null && visible.level.getDimension() != Level.DIMENSION_THE_END) {
            BlockEndGateway shape = (BlockEndGateway) gateway.clone();
            shape.solidForClient = true;
            return shape;
        }
        if (visible instanceof BlockPistonExtension moving) {
            BlockPistonExtension shape = (BlockPistonExtension) moving.clone();
            shape.collisionView = this;
            return shape;
        }
        if (!(visible instanceof BlockDoor || visible instanceof BlockFence || visible instanceof BlockThin
                || visible instanceof BlockWall || visible instanceof BlockStairs && !usesConnectionStates()
                || usesLegacyShape(visible))) {
            return visible;
        }
        // 邻居查询只投影状态，避免相邻楼梯或门的上下半部相互递归。
        // Project neighbours only once so that stairs and paired door halves cannot recurse.
        BlockMeta shape = (BlockMeta) (visible == block ? visible.clone() : visible);
        shape.collisionView = this;
        if (shape instanceof BlockStairs stairs) stairs.updateCorner();
        return shape;
    }

    // 共享调色板的客户端也可能有不同的碰撞箱。这些方块仅在需要旧形状时绑定玩家视图。
    // Clients sharing a palette can have different bounds. Only legacy shapes need a view for these blocks.
    private boolean usesLegacyShape(Block block) {
        if (block instanceof BlockBamboo || block instanceof BlockPointedDripstone || block instanceof BlockSulfurSpike) {
            return usesLegacyColumnOffset() || wrapsColumnXSeed();
        }
        int protocol = player.getGameVersion().getProtocol();
        if (protocol >= ProtocolInfo.v1_21_120) return false;
        return block instanceof BlockCopperGolemStatue
                || protocol < ProtocolInfo.v1_18_10 && block instanceof BlockCandle;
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
        int state = -1;
        if (!overrides.isEmpty()) {
            int x = block.getFloorX();
            int z = block.getFloorZ();
            Map<Integer, Integer> cells = overrides.get(Level.chunkHash(x >> 4, z >> 4));
            if (cells != null) state = cells.getOrDefault(localKey(x, block.getFloorY(), z) | block.layer, -1);
        }
        return projectState(block, state == -1 ? paletteState(block, null) : state);
    }

    private Block projectState(Block block, int state) {
        if (state == -1) return block;
        if ((state & BlockDoor.DOOR_TOP_BIT) != 0 && Block.isDoor(state >> Block.DATA_BITS)) {
            int protocol = player.getGameVersion().getProtocol();
            if (protocol < ProtocolInfo.v1_16_100 && protocol != ProtocolInfo.v1_12_0) {
                // 反查可能得到 8 或 24，实际铰链均由最低位决定。
                // Both 8 and 24 can map to the same upper half. Only bit zero determines its hinge.
                state = (state & ~BlockDoor.DOOR_HINGE_BIT) | ((state & 1) << 4);
            }
        }
        if (state == (block.getId() << Block.DATA_BITS | block.getDamage())) return block;
        Block shape = Block.get(state >> Block.DATA_BITS, state & Block.DATA_MASK, block, block.layer);
        if (shape instanceof BlockChorusPlant plant) plant.connections = state & Block.DATA_MASK;
        return shape;
    }

    @Nullable
    private static BlockStateSnapshot loadedSnapshot(Block block) {
        if (block.level == null) return null;
        FullChunk chunk = block.level.getChunkIfLoaded(block.getChunkX(), block.getChunkZ());
        if (chunk == null || !chunk.isGenerated()) return null;
        if (!(chunk instanceof LevelDBChunk) && block.getId() != Block.CHORUS_PLANT) return null;
        return chunk.getBlockStateSnapshot(block.getFloorX(), block.getFloorY(), block.getFloorZ());
    }

    private int paletteState(Block block, @Nullable BlockStateSnapshot snapshot) {
        int id = block.getId();
        if (id == Block.AIR) return 0;
        GameVersion version = player.getGameVersion();
        if (version.getProtocol() >= ProtocolInfo.v1_26_60 && block.layer == 0
                && (id == Block.CHORUS_PLANT || id == Block.INFO_UPDATE || block instanceof BlockHangingSign)) {
            if (snapshot == null) snapshot = loadedSnapshot(block);
            if (snapshot != null && !snapshot.isCustom() && snapshot.getLegacyId() == id
                    && (snapshot.getVersion() == version || id == Block.CHORUS_PLANT && version == GameVersion.V1_26_60)) {
                BlockPalette palette = GlobalBlockPalette.getPaletteByProtocol(snapshot.getVersion());
                int shape = palette.getCollisionOverride(snapshot.getRuntimeId(), false);
                if (shape != -1) return shape;
            }
        }
        return getPaletteState(version, block);
    }

    public static int getPaletteState(GameVersion version, Block block) {
        int id = block.getId();
        int data = block.getDamage();
        if (version.getProtocol() < ProtocolInfo.v1_2_13) return legacyState(id, data);
        return decode(version, GlobalBlockPalette.getOrCreateRuntimeId(version, id, data));
    }

    private static int legacyState(int id, int data) {
        return (id & 0xff) << Block.DATA_BITS | (data & 0xf);
    }

    private static int decodeUpdate(GameVersion version, int wireId) {
        int state = decode(version, wireId);
        if (version.getProtocol() < ProtocolInfo.v1_26_60) return state;
        // 普通更新不应让 Anvil 世界为一次方块替换初始化整张 LevelDB 状态表。
        // A normal overlay in an Anvil world should not initialize the LevelDB registry.
        if (state != -1 && wireId == GlobalBlockPalette.getOrCreateRuntimeId(version,
                state >> Block.DATA_BITS, state & Block.DATA_MASK)) return state;
        int shape = GlobalBlockPalette.getPaletteByProtocol(version).getCollisionOverride(
                wireId, GlobalBlockPalette.shouldUseHashedBlockNetworkIds(version));
        return shape == -1 ? state : shape;
    }

    private static int decode(GameVersion version, int wireId) {
        if (GlobalBlockPalette.shouldUseHashedBlockNetworkIds(version)) {
            return GlobalBlockPalette.getLegacyFullIdFromHashId(version, wireId);
        }
        return GlobalBlockPalette.getLegacyFullId(version, wireId);
    }
}
