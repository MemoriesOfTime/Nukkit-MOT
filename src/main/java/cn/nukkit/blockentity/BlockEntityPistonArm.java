package cn.nukkit.blockentity;

import cn.nukkit.GameVersion;
import cn.nukkit.Player;
import cn.nukkit.api.OnlyNetEase;
import cn.nukkit.block.Block;
import cn.nukkit.block.BlockAir;
import cn.nukkit.block.BlockID;
import cn.nukkit.entity.Entity;
import cn.nukkit.event.entity.EntityMoveByPistonEvent;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.math.AxisAlignedBB;
import cn.nukkit.math.BlockFace;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.math.SimpleAxisAlignedBB;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.IntTag;
import cn.nukkit.nbt.tag.ListTag;
import cn.nukkit.network.protocol.UpdateBlockPacket;
import cn.nukkit.utils.Faceable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * @author CreeperFace
 */
public class BlockEntityPistonArm extends BlockEntitySpawnable {

    public static final float MOVE_STEP = 0.5f;

    public float progress;
    public float lastProgress;
    public BlockFace facing;
    public boolean extending;
    public boolean sticky;
    public int state;
    public int newState;
    public List<BlockVector3> attachedBlocks;
    public boolean powered;
    private int movementStartTick = -1;
    private Set<Entity> pushedThisStep;

    public BlockEntityPistonArm(FullChunk chunk, CompoundTag nbt) {
        super(chunk, nbt);
    }

    @Override
    protected void initBlockEntity() {
        // 父类构造器先调用此方法，字段初始化器会覆盖刚恢复的进度。
        // The superclass calls this before field initializers, which would overwrite the restored step.
        this.state = this.namedTag.getByte("State");
        this.newState = this.namedTag.contains("NewState") ? this.namedTag.getByte("NewState") : 1;

        if (namedTag.contains("Progress")) {
            this.progress = namedTag.getFloat("Progress");
        }

        this.lastProgress = namedTag.contains("LastProgress") ? namedTag.getFloat("LastProgress") : 1;

        this.sticky = namedTag.getBoolean("Sticky");
        this.extending = namedTag.getBoolean("Extending");
        this.powered = namedTag.getBoolean("powered");


        if (namedTag.contains("facing")) {
            this.facing = BlockFace.fromIndex(namedTag.getInt("facing"));
        } else {
            Block b = this.getLevelBlock();

            if (b instanceof Faceable) {
                this.facing = ((Faceable) b).getBlockFace();
            } else {
                this.facing = BlockFace.NORTH;
            }
        }

        attachedBlocks = new ArrayList<>();

        if (namedTag.contains("AttachedBlocks")) {
            ListTag<IntTag> blocks = namedTag.getList("AttachedBlocks", IntTag.class);
            if (blocks != null && !blocks.isEmpty()) {
                for (int i = 0; i < blocks.size(); i += 3) {
                    this.attachedBlocks.add(new BlockVector3(
                            blocks.get(i).data,
                            blocks.get(i + 1).data,
                            blocks.get(i + 2).data
                    ));
                }
            }
        } else {
            namedTag.putList(new ListTag<>("AttachedBlocks"));
        }

        super.initBlockEntity();

        // Fix issue #410: ensure mid-move pistons complete after reload.
        boolean needsUpdate = !this.attachedBlocks.isEmpty() || (this.state == 1 || this.state == 3);

        if (needsUpdate) {
            // Ensure lastProgress != progress to avoid immediate finalize on first tick.
            // May exceed [0,1]; onUpdate clamps via Math.min/Math.max.
            if (this.extending) {
                this.lastProgress = this.progress - MOVE_STEP;
            } else {
                this.lastProgress = this.progress + MOVE_STEP;
            }

            this.scheduleUpdate();
        }
    }

    private void moveCollidedEntities() {
        BlockFace pushDir = this.extending ? facing : facing.getOpposite();
        for (BlockVector3 pos : this.attachedBlocks) {
            BlockEntity blockEntity = this.level.getBlockEntity(pos.getSide(pushDir));

            if (blockEntity instanceof BlockEntityMovingBlock) {
                ((BlockEntityMovingBlock) blockEntity).moveCollidedEntities(this, pushDir);
            }
        }

        // 只有被拉回的方块反向移动，活塞臂始终在底座前方。
        // Only the pulled blocks reverse direction. The arm stays in front of its base.
        AxisAlignedBB bb = new SimpleAxisAlignedBB(this, add(1, 1, 1))
                .offset(facing.getXOffset() * progress, facing.getYOffset() * progress, facing.getZOffset() * progress);

        Entity[] entities = this.level.getCollidingEntities(bb);

        for (Entity entity : entities) {
            this.moveEntity(entity, facing);
        }
    }

    void moveEntity(Entity entity, BlockFace moveDirection) {
        if (!entity.canBePushed() || pushedThisStep != null && !pushedThisStep.add(entity)) {
            return;
        }

        EntityMoveByPistonEvent event = new EntityMoveByPistonEvent(entity, entity.getPosition());
        this.level.getServer().getPluginManager().callEvent(event);

        if (!event.isCancelled()) {
            entity.onPushByPiston(this, moveDirection);
        }
    }

    public void move(boolean extending, List<BlockVector3> attachedBlocks) {
        this.extending = extending;
        this.lastProgress = this.progress = extending ? 0 : 1;
        this.state = this.newState = extending ? 1 : 3;
        this.attachedBlocks = attachedBlocks;
        this.movable = false;
        this.movementStartTick = this.server.getTick();

        this.spawnToAll();
        BlockFace direction = extending ? facing : facing.getOpposite();
        for (BlockVector3 pos : attachedBlocks) {
            if (level.getBlockEntityIfLoaded(pos.getSide(direction).asVector3()) instanceof BlockEntityMovingBlock moving) {
                moving.spawnAfterArmStarts();
            }
        }
        // Do NOT call moveCollidedEntities() here — it would push entities an extra time.
        this.lastProgress = extending ? -MOVE_STEP : 1 + MOVE_STEP;
        this.scheduleUpdate();
    }

    @Override
    public boolean onUpdate() {
        // 同刻推进会使客户端少一刻来推动玩家。
        // Advancing on the start tick leaves the client one tick short to push players.
        if (this.server.getTick() == this.movementStartTick) return true;
        boolean hasUpdate = true;

        if (this.extending) {
            this.progress = Math.min(1, this.progress + MOVE_STEP);
            this.lastProgress = Math.min(1, this.lastProgress + MOVE_STEP);
        } else {
            this.progress = Math.max(0, this.progress - MOVE_STEP);
            this.lastProgress = Math.max(0, this.lastProgress - MOVE_STEP);
        }

        // 活塞臂和多个移动方块可能同时触及同一玩家。每半步只推一次，结束帧没有位移。
        // The head and several carried blocks may overlap one player. Push once per half-step and never on the final idle frame.
        if (this.progress != this.lastProgress) {
            if (!this.attachedBlocks.isEmpty()) this.pushedThisStep = new HashSet<>();
            try {
                this.moveCollidedEntities();
            } finally {
                this.pushedThisStep = null;
            }
        } else {
            this.state = this.newState = extending ? 2 : 0;

            BlockFace pushDir = this.extending ? facing : facing.getOpposite();

            for (BlockVector3 pos : this.attachedBlocks) {
                BlockVector3 targetPos = pos.getSide(pushDir);
                BlockEntity movingBlock = this.level.getBlockEntity(targetPos);

                if (movingBlock instanceof BlockEntityMovingBlock movingBlockEntity) {
                    Block moved = movingBlockEntity.restoreBlock();
                    if (moved != null) {
                        this.level.scheduleUpdate(moved, targetPos.asVector3(), 0);
                    }
                } else {
                    // Fallback: clear orphaned MOVING_BLOCK to AIR to prevent ghost blocks.
                    Block blockAtTarget = this.level.getBlock(targetPos.x, targetPos.y, targetPos.z);
                    if (blockAtTarget.getId() == BlockID.MOVING_BLOCK) {
                        this.level.setBlock(targetPos.x, targetPos.y, targetPos.z, Block.get(BlockID.AIR), true, true);
                    }
                }
            }

            if (!extending) {
                if (this.level.getBlock(this.getSide(facing)).getId() == (sticky? BlockID.PISTON_HEAD_STICKY : BlockID.PISTON_HEAD)) {
                    this.level.setBlock(this.getSide(facing), new BlockAir());
                }
                this.movable = true;
            } else if (this.sticky) {
                this.syncStickyHead();
            }

            this.level.updateAroundObserver(this);

            this.level.scheduleUpdate(this.getLevelBlock(), 1);
            this.attachedBlocks.clear();
            hasUpdate = false;
        }

        this.level.addChunkPacket(getChunkX(), getChunkZ(), this.createSpawnPacket());
        return super.onUpdate() || hasUpdate;
    }

    @OnlyNetEase
    private void syncStickyHead() {
        // 网易客户端在伸出动画中会清除已收到的黏性活塞头。不能覆盖插件在这期间单独替换的方块。
        // NetEase clears the sticky head during extension. Preserve any per-player replacements made in the meantime.
        Block head = this.level.getBlock(this.getSide(this.facing), false);
        if (head == null || head.getId() != BlockID.PISTON_HEAD_STICKY) return;
        long column = Level.chunkHash(head.getChunkX(), head.getChunkZ());
        for (Player viewer : this.level.getChunkPlayers(head.getChunkX(), head.getChunkZ()).values()) {
            if (viewer.getGameVersion() == GameVersion.V1_21_130_NETEASE && viewer.hasClientChunk(column)
                    && Block.equals(head, viewer.getBlockView().forCollision(head))) {
                this.level.sendBlocks(viewer, new Block[]{head}, UpdateBlockPacket.FLAG_ALL);
            }
        }
    }

    private float getExtendedProgress(float progress) {
        return this.extending ? progress - 1 : 1 - progress;
    }

    @Override
    public boolean isBlockEntityValid() {
        return true;
    }

    @Override
    public void saveNBT() {
        super.saveNBT();
        this.namedTag.putByte("State", this.state);
        this.namedTag.putByte("NewState", this.newState);
        this.namedTag.putFloat("Progress", this.progress);
        this.namedTag.putFloat("LastProgress", this.lastProgress);
        this.namedTag.putBoolean("powered", this.powered);
        this.namedTag.putList(getAttachedBlocks());
        this.namedTag.putInt("facing", this.facing.getIndex());
        this.namedTag.putBoolean("Sticky", this.sticky);
        this.namedTag.putBoolean("Extending", this.extending);
    }

    @Override
    public CompoundTag getSpawnCompound() {
        return new CompoundTag()
                .putString("id", BlockEntity.PISTON_ARM)
                .putInt("x", (int) this.x)
                .putInt("y", (int) this.y)
                .putInt("z", (int) this.z)
                .putFloat("Progress", this.progress)
                .putFloat("LastProgress", this.lastProgress)
                .putBoolean("isMovable", this.movable)
                .putList(getAttachedBlocks())
                .putList(new ListTag<>("BreakBlocks"))
                .putBoolean("Sticky", this.sticky)
                .putByte("State", this.state)
                .putByte("NewState", this.newState);
    }

    private ListTag<IntTag> getAttachedBlocks() {
        ListTag<IntTag> attachedBlocks = new ListTag<>("AttachedBlocks");
        for (BlockVector3 block : this.attachedBlocks) {
            attachedBlocks.add(new IntTag("", block.x));
            attachedBlocks.add(new IntTag("", block.y));
            attachedBlocks.add(new IntTag("", block.z));
        }

        return attachedBlocks;
    }
}
