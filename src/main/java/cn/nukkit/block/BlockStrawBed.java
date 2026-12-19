package cn.nukkit.block;

import cn.nukkit.Player;
import cn.nukkit.Server;
import cn.nukkit.entity.Entity;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemBlock;
import cn.nukkit.item.ItemTool;
import cn.nukkit.level.GameRule;
import cn.nukkit.level.Level;
import cn.nukkit.math.AxisAlignedBB;
import cn.nukkit.math.BlockFace;
import cn.nukkit.math.SimpleAxisAlignedBB;
import cn.nukkit.utils.BlockColor;
import cn.nukkit.utils.CollisionHelper;
import cn.nukkit.utils.Faceable;
import cn.nukkit.utils.Utils;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * 草床：两格床，永不设置重生点；非主世界使用即毁，主世界起床即毁。状态位沿用床布局（bit0-1 方向、bit2 occupied、bit3 床头）。
 * <p>
 * Straw bed: a two-part bed that never sets a respawn point, destroyed on use outside the overworld and
 * on leave in the overworld. State bits follow the bed layout; the occupied bit is not maintained server-side.
 */
public class BlockStrawBed extends BlockTransparentMeta implements Faceable {

    private static final int DIRECTION_MASK = 0x03;
    private static final int HEAD_PIECE_BIT = 0x08;
    /** 起床销毁的复查间隔：Player#stopSleep 不回调方块，只能定时确认床上是否还有睡着的玩家。
     *  Re-check interval for destroy-on-leave; Player#stopSleep gives the block no callback. */
    private static final int SLEEP_CHECK_INTERVAL = 20;

    public BlockStrawBed() {
        this(0);
    }

    public BlockStrawBed(int meta) {
        super(meta);
    }

    @Override
    public int getId() {
        return STRAW_BED;
    }

    @Override
    public String getName() {
        return "Straw Bed";
    }

    @Override
    public boolean canBeActivated() {
        return true;
    }

    @Override
    public double getHardness() {
        return 0.2;
    }

    @Override
    public double getResistance() {
        return 0.2;
    }

    @Override
    public boolean breaksWhenMoved() {
        return true;
    }

    @Override
    public boolean sticksToPiston() {
        return false;
    }

    @Override
    protected AxisAlignedBB recalculateBoundingBox() {
        // 草床比普通床矮：JE BASE_SHAPE 与 BE 客户端注册表都是 4/16，而非床的 9/16。
        // Flatter than a normal bed: both JE and BE use 4/16 instead of the bed's 9/16.
        return new SimpleAxisAlignedBB(
                this.x,
                this.y,
                this.z,
                this.x + 1,
                this.y + 0.25,
                this.z + 1
        );
    }

    // 官方锄头最快，且草床不可含水。
    // Vanilla gives hoes the fastest break time, and a straw bed cannot be waterlogged.
    @Override
    public int getToolType() {
        return ItemTool.TYPE_HOE;
    }

    @Override
    public BlockColor getColor() {
        return BlockColor.YELLOW_BLOCK_COLOR;
    }

    @Override
    public BlockFace getBlockFace() {
        return BlockFace.fromHorizontalIndex(this.getDamage() & DIRECTION_MASK);
    }

    public boolean isHeadPiece() {
        return isHeadPiece(this);
    }

    private static boolean isHeadPiece(Block block) {
        return (block.getDamage() & HEAD_PIECE_BIT) != 0;
    }

    @Nullable
    private Block partner() {
        BlockFace facing = this.getBlockFace();
        Block other = this.getSide(this.isHeadPiece() ? facing.getOpposite() : facing);
        if (other.getId() != STRAW_BED || isHeadPiece(other) == this.isHeadPiece()
                || ((BlockStrawBed) other).getBlockFace() != facing) {
            return null;
        }
        return other;
    }

    @Override
    public boolean onActivate(Item item) {
        return this.onActivate(item, null);
    }

    @Override
    public boolean onActivate(Item item, Player player) {
        Block partner = this.partner();
        if (partner == null) {
            if (player != null) {
                player.sendTranslation("§7%tile.bed.notValid");
            }
            return true;
        }
        Block head = this.isHeadPiece() ? this : partner;

        Level level = this.getLevel();
        if (level.getDimension() != Level.DIMENSION_OVERWORLD) {
            // 非主世界用一次即毁且不爆炸（JE 按维度把 STRAW_BED_RULE 设为 DESTROY_ON_USE）。
            // Outside the overworld the bed is destroyed on use without exploding (JE DESTROY_ON_USE).
            return this.onBreak(item);
        }

        int time = level.getTime() % Level.TIME_FULL;
        boolean isNight = time >= Level.TIME_NIGHT && time < Level.TIME_SUNRISE;
        if (!isNight && !level.isThundering()) {
            if (player != null) {
                player.sendTranslation("§7%tile.bed.noSleep");
            }
            return true;
        }

        if (player == null) {
            return true;
        }

        if (player.distanceSquared(this) > 36) {
            player.sendTranslation("§7%tile.bed.tooFar");
            return true;
        }

        if (!player.isCreative()) {
            BlockFace secondPart = this.getBlockFace().getOpposite();
            AxisAlignedBB checkArea = new SimpleAxisAlignedBB(head.x - 8, head.y - 6.5, head.z - 8, head.x + 9, head.y + 5.5, head.z + 9)
                    .addCoord(secondPart.getXOffset(), 0, secondPart.getZOffset());

            for (Entity entity : CollisionHelper.getCollidingEntities(level, checkArea)) {
                if (!entity.isClosed() && Utils.monstersList.contains(entity.getNetworkId())) {
                    player.sendTranslation("§7%tile.bed.notSafe");
                    return true;
                }
            }
        }

        if (!this.sleepOnBed(player, head)) {
            player.sendTranslation("§7%tile.bed.occupied");
            return true;
        }

        // 主世界起床即毁（JE DESTROY_ON_LEAVE），但 Player#stopSleep 不给方块回调，睡眠期间只能按秒复查。
        // The overworld destroys the bed on leave, but Player#stopSleep gives no block callback, so re-check per second.
        level.scheduleUpdate(head, SLEEP_CHECK_INTERVAL);
        return true;
    }

    /**
     * 草床永不写重生点，但 Player#sleepOn 会在 bedSpawnpoints 为真时无条件 setSpawnBlock；Player 侧没有按床区分的入口，
     * 只能在这一个同步调用期间临时关掉该开关。
     * <p>
     * A straw bed never writes the respawn point, but Player#sleepOn always calls setSpawnBlock when
     * bedSpawnpoints is on. Player offers no per-bed switch, so the flag is toggled around this call.
     */
    private boolean sleepOnBed(Player player, Block head) {
        Server server = player.getServer();
        boolean bedSpawnpoints = server.bedSpawnpoints;
        if (!bedSpawnpoints) {
            return player.sleepOn(head);
        }
        server.bedSpawnpoints = false;
        try {
            return player.sleepOn(head);
        } finally {
            server.bedSpawnpoints = bedSpawnpoints;
        }
    }

    @Override
    public boolean place(@NotNull Item item, @NotNull Block block, @NotNull Block target, @NotNull BlockFace face, double fx, double fy, double fz, Player player) {
        if (player == null) {
            return false;
        }

        Block down = this.down();
        if (down.isTransparent() && !(down instanceof BlockSlab)) {
            return false;
        }

        Block next = this.getSide(player.getHorizontalFacing());
        Block downNext = next.down();
        if (!next.canBeReplaced() || (downNext.isTransparent() && !(downNext instanceof BlockSlab))) {
            return false;
        }

        int meta = player.getDirection().getHorizontalIndex();
        Level level = this.getLevel();
        if (level.isDenyProtected(next, player)) {
            return false;
        }
        // 两半先以 update=false 写入：update=true 会在另一半就位前触发孤儿清理，删掉刚放的半边（创造模式还会掉床）。
        // Write both halves with update=false; update=true would run orphan cleanup before the partner exists.
        level.setBlock(block, Block.get(STRAW_BED, meta), true, false);
        if (!level.setBlock(next, Block.get(STRAW_BED, meta | HEAD_PIECE_BIT), true, false)) {
            // 床头放不下时回退脚部，避免留下半张床。
            // Roll the foot back when the head cannot be placed.
            level.setBlock(block, Block.get(BlockID.AIR), false, false);
            level.updateAround(block);
            return false;
        }
        level.updateAround(block);
        level.updateAround(next);
        return true;
    }

    @Override
    public boolean onBreak(Item item) {
        Block secondPart = this.partner();
        if (secondPart != null) {
            this.getLevel().setBlock(secondPart, Block.get(BlockID.AIR), true, true);
        }
        // 第二格不更新，避免压在床上的可下落方块被重复触发。
        // Skip the second update so fallable blocks on the bed are not duplicated.
        this.getLevel().setBlock(this, Block.get(BlockID.AIR), true, false);

        for (Entity entity : this.level.getNearbyEntities(new SimpleAxisAlignedBB(this, this).grow(2, 1, 2))) {
            if (!(entity instanceof Player player) || player.getSleepingPos() == null) {
                continue;
            }
            if (player.getSleepingPos().equals(this) || player.getSleepingPos().equals(secondPart)) {
                player.stopSleep();
            }
        }

        return true;
    }

    @Override
    public int onUpdate(int type) {
        if (type == Level.BLOCK_UPDATE_SCHEDULED) {
            Block partner = this.partner();
            if (partner == null) {
                return 0;
            }
            if (this.hasSleeper(partner)) {
                this.getLevel().scheduleUpdate(this, SLEEP_CHECK_INTERVAL);
            } else if (this.getLevel().getDimension() == Level.DIMENSION_OVERWORLD) {
                this.destroyOnLeave(partner);
            }
            return 0;
        }

        if (type == Level.BLOCK_UPDATE_NORMAL && this.partner() == null) {
            this.removeOrphan();
        }
        return 0;
    }

    private boolean hasSleeper(Block partner) {
        for (Entity entity : this.level.getNearbyEntities(new SimpleAxisAlignedBB(this, this).grow(2, 1, 2))) {
            if (!(entity instanceof Player player) || !player.isSleeping()) {
                continue;
            }
            if (player.getSleepingPos().equals(this) || player.getSleepingPos().equals(partner)) {
                return true;
            }
        }
        return false;
    }

    private void destroyOnLeave(Block partner) {
        Level level = this.getLevel();
        level.setBlock(partner, Block.get(BlockID.AIR), true, true);
        level.setBlock(this, Block.get(BlockID.AIR), true, false);
    }

    /**
     * 另一半不存在时清除自己；床头是唯一掉落源，所以清理床头时补一次掉落。
     * <p>
     * Removes this half when the partner is gone; the head is the only drop source, so clearing a
     * head drops one bed.
     */
    private void removeOrphan() {
        Level level = this.getLevel();
        if (this.isHeadPiece() && level.getGameRules().getBoolean(GameRule.DO_TILE_DROPS)) {
            level.dropItem(this.add(0.5, 0.25, 0.5), this.toItem());
        }
        level.setBlock(this, Block.get(BlockID.AIR), true, true);
    }

    @Override
    public Item[] getDrops(Item item) {
        // 无玩家上下文的掉落只认床头，避免两半同时受影响时掉两份。
        // Player-less drops come from the head only, avoiding duplicates when both halves are hit.
        return this.isHeadPiece() ? new Item[]{this.toItem()} : Item.EMPTY_ARRAY;
    }

    @Override
    public Item[] getDrops(@Nullable Player player, Item item) {
        // 玩家破坏时哪一半都掉一份；创造/旁观过滤与 Block#getDrops 一致。
        // A player break drops one bed from either half; creative/spectator filtering matches Block#getDrops.
        if (player != null && !player.isSurvival() && !player.isAdventure()) {
            return Item.EMPTY_ARRAY;
        }
        return new Item[]{this.toItem()};
    }

    @Override
    public Item toItem() {
        return new ItemBlock(Block.get(this.getId()), 0, 1);
    }
}
