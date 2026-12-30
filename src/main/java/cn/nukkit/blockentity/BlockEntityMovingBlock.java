package cn.nukkit.blockentity;

import cn.nukkit.GameVersion;
import cn.nukkit.Player;
import cn.nukkit.api.OnlyNetEase;
import cn.nukkit.block.Block;
import cn.nukkit.block.BlockChest;
import cn.nukkit.block.BlockID;
import cn.nukkit.block.BlockTrapdoor;
import cn.nukkit.entity.Entity;
import cn.nukkit.level.BlockPalette;
import cn.nukkit.level.GlobalBlockPalette;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.math.AxisAlignedBB;
import cn.nukkit.math.BlockFace;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.math.SimpleAxisAlignedBB;
import cn.nukkit.math.Vector3;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.network.protocol.ProtocolInfo;

import java.util.ArrayList;
import java.util.List;

/**
 * Created by CreeperFace on 11.4.2017.
 */
public class BlockEntityMovingBlock extends BlockEntitySpawnable {

    protected Block block;
    protected BlockVector3 piston;

    public BlockEntityMovingBlock(FullChunk chunk, CompoundTag nbt) {
        super(chunk, nbt);
    }

    @Override
    protected void initBlockEntity() {
        if (namedTag.contains("movingBlock")) {
            CompoundTag blockData = namedTag.getCompound("movingBlock");
            this.block = Block.get(blockData.getInt("id"), blockData.getInt("meta"));
        } else {
            this.close();
            return;
        }

        if (namedTag.contains("pistonPosX") && namedTag.contains("pistonPosY") && namedTag.contains("pistonPosZ")) {
            this.piston = new BlockVector3(namedTag.getInt("pistonPosX"), namedTag.getInt("pistonPosY"), namedTag.getInt("pistonPosZ"));
        } else {
            this.piston = new BlockVector3(0, -1, 0);
        }

        super.initBlockEntity();

        // Must use the block entity update queue, not the block update queue — MOVING_BLOCK's
        // registered block class has no onUpdate, so block updates would never invoke this.
        this.scheduleUpdate();
    }

    @Override
    public boolean onUpdate() {
        // Verify the piston still exists and is properly moving this block.
        if (this.level != null) {
            if (!this.level.isChunkLoaded(this.piston.x >> 4, this.piston.z >> 4)) {
                this.restoreBlock();
                return false;
            }

            BlockEntity pistonEntity = this.level.getBlockEntity(this.piston);
            if (!(pistonEntity instanceof BlockEntityPistonArm)) {
                this.restoreBlock();
                return false;
            }

            BlockEntityPistonArm piston = (BlockEntityPistonArm) pistonEntity;
            boolean isAttached = false;
            BlockFace pushDir = piston.extending ? piston.facing : piston.facing.getOpposite();
            BlockVector3 thisPos = new BlockVector3(this.getFloorX(), this.getFloorY(), this.getFloorZ());
            for (BlockVector3 attachedPos : piston.attachedBlocks) {
                if (attachedPos.getSide(pushDir).equals(thisPos)) {
                    isAttached = true;
                    break;
                }
            }

            if (!isAttached) {
                this.restoreBlock();
                return false;
            }
        }

        return super.onUpdate();
    }

    Block restoreBlock() {
        Level level = this.level;
        Block movedBlock = this.block;
        CompoundTag blockEntityNbt = this.getBlockEntity();
        int blockX = this.getFloorX();
        int blockY = this.getFloorY();
        int blockZ = this.getFloorZ();

        this.close();
        if (level == null || movedBlock == null) {
            return movedBlock;
        }

        level.setBlock(blockX, blockY, blockZ, movedBlock, true, true);
        if (blockEntityNbt != null) {
            blockEntityNbt.putInt("x", blockX);
            blockEntityNbt.putInt("y", blockY);
            blockEntityNbt.putInt("z", blockZ);
            BlockEntity blockEntity = BlockEntity.createBlockEntity(
                    blockEntityNbt.getString("id"),
                    level.getChunk(blockX >> 4, blockZ >> 4),
                    blockEntityNbt);
            if (blockEntity != null && blockEntity.getBlock() instanceof BlockChest chest) {
                chest.tryPair();
            }
        }
        return movedBlock;
    }

    public CompoundTag getBlockEntity() {
        if (this.namedTag.contains("movingEntity")) {
            return this.namedTag.getCompound("movingEntity");
        }

        return null;
    }

    @Override
    public Block getBlock() {
        return this.block;
    }

    public AxisAlignedBB getMovingBounds() {
        AxisAlignedBB bounds = carriedBounds();
        if (bounds == null || !(level.getBlockEntityIfLoaded(piston.asVector3()) instanceof BlockEntityPistonArm arm)
                || arm.state != 1 && arm.state != 3) {
            return bounds;
        }
        // 基岩版按前后两次进度分别向下取整，覆盖这一步经过的格子。
        // Bedrock floors each endpoint separately and collides with both cells of the step.
        Vector3 previous = cellOffset(arm, arm.lastProgress);
        Vector3 step = cellOffset(arm, arm.progress).subtract(previous);
        return bounds.offset(previous.x, previous.y, previous.z).addCoord(step.x, step.y, step.z);
    }

    private static Vector3 cellOffset(BlockEntityPistonArm arm, float progress) {
        double offset = Math.max(0, Math.min(1, progress)) - (arm.extending ? 1 : 0);
        return arm.facing.getUnitVector().multiply(offset).floor();
    }

    private Block carriedBlock() {
        if (block == null || block.getId() == BlockID.MOVING_BLOCK) return null;
        Block carried = block.clone();
        carried.position(this);
        return carried.canPassThrough() ? null : carried;
    }

    public boolean supportsRider(AxisAlignedBB feet) {
        Block carried = carriedBlock();
        if (carried == null) return false;
        List<AxisAlignedBB> parts = new ArrayList<>();
        carried.addCollisionBoxesToList(feet, parts);
        for (AxisAlignedBB part : parts) {
            if (part.getMaxY() > feet.getMaxY()) return false;
        }
        return !parts.isEmpty();
    }

    private AxisAlignedBB carriedBounds() {
        Block carried = carriedBlock();
        if (carried == null) return null;
        List<AxisAlignedBB> parts = new ArrayList<>();
        carried.addCollisionBoxesToList(new SimpleAxisAlignedBB(this, add(1, 1.5, 1)), parts);
        if (parts.isEmpty()) return null;
        AxisAlignedBB bounds = parts.get(0).getOffsetBoundingBox(0, 0, 0);
        for (int i = 1; i < parts.size(); i++) {
            AxisAlignedBB part = parts.get(i);
            bounds.setBounds(Math.min(bounds.getMinX(), part.getMinX()), Math.min(bounds.getMinY(), part.getMinY()),
                    Math.min(bounds.getMinZ(), part.getMinZ()), Math.max(bounds.getMaxX(), part.getMaxX()),
                    Math.max(bounds.getMaxY(), part.getMaxY()), Math.max(bounds.getMaxZ(), part.getMaxZ()));
        }
        // 移动后只剩碰撞箱，无法再像静止门板那样在玩家接触时修正内侧面。
        // Moving blocks expose only a box, so the usual trapdoor contact adjustment cannot run later.
        if (carried instanceof BlockTrapdoor door && !door.isOpen()) {
            if (door.isTop()) bounds.setMinY(door.y + (1 - BlockTrapdoor.CLIENT_THICKNESS));
            else bounds.setMaxY(door.y + BlockTrapdoor.CLIENT_THICKNESS);
        }
        return bounds;
    }

    public void moveCollidedEntities(BlockEntityPistonArm piston, BlockFace moveDirection) {
        double offset = piston.extending ? piston.progress - 1 : -piston.progress;
        Vector3 step = moveDirection.getUnitVector().multiply(offset);
        AxisAlignedBB bounds = carriedBounds();
        if (bounds == null) return;
        bounds.offset(step.x, step.y, step.z);
        for (Entity entity : this.level.getCollidingEntities(bounds)) {
            piston.moveEntity(entity, moveDirection);
        }
    }

    @Override
    public boolean isBlockEntityValid() {
        return this.level.getBlockIdAt(getFloorX(), getFloorY(), getFloorZ()) == BlockID.MOVING_BLOCK;
    }

    @Override
    public CompoundTag getSpawnCompound() {
        return getSpawnCompound(ProtocolInfo.CURRENT_PROTOCOL);
    }

    @Override
    public CompoundTag getSpawnCompound(int protocol) {
        return getSpawnCompound(GameVersion.byProtocol(protocol, false));
    }

    @Override
    public void spawnTo(Player player) {
        if (closed) return;
        GameVersion version = player.getGameVersion();
        // 网易端收到移动方块时就查找活塞臂，标准端则需要在原方块消失前收到移动方块。
        // NetEase resolves the arm on arrival. Standard clients need the moving block before the source disappears.
        if (version == GameVersion.V1_21_130_NETEASE
                && level.getBlockEntityIfLoaded(piston.asVector3()) instanceof BlockEntityPistonArm arm
                && (arm.state == 0 || arm.state == 2)) return;
        player.dataPacket(createSpawnPacket(getSpawnCompound(version)));
    }

    @OnlyNetEase
    void spawnAfterArmStarts() {
        for (Player player : level.getChunkPlayers(getChunkX(), getChunkZ()).values()) {
            if (player.spawned && player.getGameVersion() == GameVersion.V1_21_130_NETEASE) spawnTo(player);
        }
    }

    public CompoundTag getSpawnCompound(GameVersion version) {
        CompoundTag tag = getDefaultCompound(this, MOVING_BLOCK)
                .putInt("pistonPosX", this.piston.x)
                .putInt("pistonPosY", this.piston.y)
                .putInt("pistonPosZ", this.piston.z);
        if (version != null && (version == GameVersion.V1_21_130_NETEASE || version.getProtocol() >= ProtocolInfo.v1_26_60)) {
            BlockPalette palette = GlobalBlockPalette.getPaletteByProtocol(version);
            int wire = GlobalBlockPalette.getOrCreateRuntimeId(version, block.getId(), block.getDamage());
            int fullId = GlobalBlockPalette.shouldUseHashedBlockNetworkIds(version)
                    ? palette.getLegacyFullIdFromHashId(wire) : palette.getLegacyFullId(wire);
            CompoundTag state = palette.getBlockStateTag(fullId);
            if (state != null) {
                return tag.putBoolean("expanding", namedTag.getBoolean("expanding"))
                        .putCompound("movingBlock", state.copy());
            }
        }
        return tag.putCompound("movingBlock", new CompoundTag()
                .putInt("id", block.getId()).putInt("meta", block.getDamage()));
    }
}
