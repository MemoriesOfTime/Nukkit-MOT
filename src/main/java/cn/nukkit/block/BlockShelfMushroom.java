package cn.nukkit.block;

import cn.nukkit.Player;
import cn.nukkit.event.block.BlockGrowEvent;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemBlock;
import cn.nukkit.item.ItemDye;
import cn.nukkit.level.Level;
import cn.nukkit.level.particle.BoneMealParticle;
import cn.nukkit.math.AxisAlignedBB;
import cn.nukkit.math.BlockFace;
import cn.nukkit.math.SimpleAxisAlignedBB;
import cn.nukkit.utils.BlockColor;
import cn.nukkit.utils.Faceable;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * 架状蘑菇：墙面两阶段植被，meta = {@code growth << 2 | 朝向}，朝向取 {@link BlockFace#getHorizontalIndex()}
 * （南 0 西 1 北 2 东 3），与官方调色板 s/w/n/e 顺序一致。
 * <p>
 * Shelf mushroom: a two-stage wall plant, meta = {@code growth << 2 | facing} using the block-face
 * horizontal index, which mirrors the vanilla palette's s/w/n/e order.
 */
public class BlockShelfMushroom extends BlockTransparentMeta implements Faceable {

    private static final int DIRECTION_MASK = 0b011;
    private static final int GROWTH_MASK = 0b100;
    private static final int MAX_GROWTH = 1;

    // 碰撞箱：贴墙深度 7 px（成熟 10 px），宽 10 px（成熟 14 px），高 4..11 px。
    // Collision box: 7 px deep (10 grown), 10 px wide (14 grown), 4..11 px tall.
    private static final double MIN_Y = 4 / 16d;
    private static final double MAX_Y = 11 / 16d;

    public BlockShelfMushroom() {
        this(0);
    }

    public BlockShelfMushroom(int meta) {
        super(meta);
    }

    @Override
    public String getName() {
        return "Shelf Mushroom";
    }

    @Override
    public int getId() {
        return SHELF_MUSHROOM;
    }

    @Override
    public boolean place(@NotNull Item item, @NotNull Block block, @NotNull Block target, @NotNull BlockFace face, double fx, double fy, double fz, @Nullable Player player) {
        // 原版只挂在竖直面上：点侧面直接取该面，点顶/底面时按视线方向依次尝试四个水平方向。
        // Vanilla mounts on a vertical face only: a side click uses that face, a top/bottom click
        // tries the four horizontals in look order.
        BlockFace facing = face.getAxis().isHorizontal() ? face
                : (player != null ? findFacing(player.getHorizontalFacing()) : BlockFace.NORTH);
        if (facing == null || !canConnectToFullSolid(this.getSide(facing.getOpposite()))) {
            return false;
        }
        this.setBlockFace(facing);
        this.setGrowth(0);
        return this.getLevel().setBlock(this, this, true, true);
    }

    /**
     * 按视线方向挑朝向：墙落在视线一侧，与 JE {@code FACING = direction.getOpposite()} 一致。
     * <p>
     * Picks the facing for a top/bottom click, matching JE's {@code FACING = direction.getOpposite()}.
     */
    @Nullable
    private BlockFace findFacing(@NotNull BlockFace look) {
        for (BlockFace candidate : new BlockFace[]{look, look.rotateY(), look.rotateYCCW(), look.getOpposite()}) {
            if (canConnectToFullSolid(this.getSide(candidate))) {
                return candidate.getOpposite();
            }
        }
        return null;
    }

    @Override
    public int onUpdate(int type) {
        if (type == Level.BLOCK_UPDATE_NORMAL
                && !canConnectToFullSolid(this.getSide(this.getBlockFace().getOpposite()))) {
            this.getLevel().useBreakOn(this);
            return Level.BLOCK_UPDATE_NORMAL;
        }
        return 0;
    }

    @Override
    public boolean canBeActivated() {
        return true;
    }

    @Override
    public boolean onActivate(@NotNull Item item, @Nullable Player player) {
        if (item.getId() != Item.DYE || item.getDamage() != ItemDye.BONE_MEAL || this.getGrowth() >= MAX_GROWTH) {
            return false;
        }

        Block grown = Block.get(this.getId(), this.getDamage() | GROWTH_MASK, this);
        BlockGrowEvent event = new BlockGrowEvent(this, grown);
        this.getLevel().getServer().getPluginManager().callEvent(event);
        if (event.isCancelled()) {
            return false;
        }

        this.getLevel().setBlock(this, grown, true, true);
        this.getLevel().addParticle(new BoneMealParticle(this));
        if (player != null && !player.isCreative()) {
            item.count--;
        }
        return true;
    }

    @Override
    protected AxisAlignedBB recalculateBoundingBox() {
        boolean grown = this.getGrowth() > 0;
        double inset = (grown ? 1 : 3) / 16d;
        double depth = (grown ? 10 : 7) / 16d;
        double far = 1 - inset;
        return switch (this.getBlockFace()) {
            case NORTH -> this.box(inset, far, 1 - depth, 1);
            case SOUTH -> this.box(inset, far, 0, depth);
            case WEST -> this.box(1 - depth, 1, inset, far);
            case EAST -> this.box(0, depth, inset, far);
            default -> super.recalculateBoundingBox();
        };
    }

    private AxisAlignedBB box(double minX, double maxX, double minZ, double maxZ) {
        return new SimpleAxisAlignedBB(
                this.x + minX, this.y + MIN_Y, this.z + minZ,
                this.x + maxX, this.y + MAX_Y, this.z + maxZ);
    }

    @Override
    public Item[] getDrops(Item item) {
        // 原版：不成熟掉 1 个，成熟掉 2 个，不需要剪刀或精准采集。
        // Vanilla drops one item, two when grown, with no shears or Silk Touch.
        return new Item[]{new ItemBlock(Block.get(this.getId()), 0, this.getGrowth() + 1)};
    }

    @Override
    public Item toItem() {
        return new ItemBlock(Block.get(this.getId()), 0, 1);
    }

    @Override
    public double getHardness() {
        return 0;
    }

    @Override
    public double getResistance() {
        return 0;
    }

    @Override
    public boolean breaksWhenMoved() {
        return true;
    }

    @Override
    public BlockColor getColor() {
        return BlockColor.YELLOW_TERRACOTA_BLOCK_COLOR;
    }

    @Override
    public BlockFace getBlockFace() {
        return BlockFace.fromHorizontalIndex(this.getDamage() & DIRECTION_MASK);
    }

    @Override
    public void setBlockFace(BlockFace face) {
        int index = face.getHorizontalIndex();
        if (index < 0) {
            index = BlockFace.SOUTH.getHorizontalIndex();
        }
        this.setDamage((this.getDamage() & ~DIRECTION_MASK) | index);
    }

    public int getGrowth() {
        return (this.getDamage() & GROWTH_MASK) >> 2;
    }

    public void setGrowth(int growth) {
        this.setDamage((this.getDamage() & ~GROWTH_MASK) | ((growth & 0b1) << 2));
    }
}
