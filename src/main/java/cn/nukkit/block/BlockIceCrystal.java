package cn.nukkit.block;

import cn.nukkit.Player;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemBlock;
import cn.nukkit.item.ItemTool;
import cn.nukkit.level.Level;
import cn.nukkit.math.AxisAlignedBB;
import cn.nukkit.math.BlockFace;
import cn.nukkit.math.SimpleAxisAlignedBB;
import cn.nukkit.utils.BlockColor;
import cn.nukkit.utils.Faceable;
import org.jetbrains.annotations.NotNull;

/**
 * 冰晶，可附着在六个面上的簇状方块；meta 0-5 依次对应原版 {@code block_face} 的
 * down/up/north/south/west/east，与调色板 data 一一对应。
 * <p>
 * Ice crystal, a cluster attached to one of six faces; meta 0-5 is the vanilla
 * {@code block_face} value down/up/north/south/west/east, matching the palette data.
 */
public class BlockIceCrystal extends BlockTransparentMeta implements Faceable {

    // 原版碰撞箱沿附着方向长 7、截面 10（3..13）。
    // Vanilla shape is 7 px long along the attachment axis and 10 px wide (3..13).
    private static final int LENGTH = 7;
    private static final int MIN = 3;
    private static final int MAX = 13;

    public BlockIceCrystal() {
        this(0);
    }

    public BlockIceCrystal(int meta) {
        super(meta);
    }

    @Override
    public String getName() {
        return "Ice Crystal";
    }

    @Override
    public int getId() {
        return ICE_CRYSTAL;
    }

    @Override
    public boolean place(@NotNull Item item, @NotNull Block block, @NotNull Block target, @NotNull BlockFace face,
                         double fx, double fy, double fz, Player player) {
        if (!Block.canConnectToFullSolid(this.getSide(face.getOpposite()))) {
            return false;
        }
        this.setBlockFace(face);
        return this.getLevel().setBlock(this, this, true, true);
    }

    @Override
    public int onUpdate(int type) {
        if (type == Level.BLOCK_UPDATE_NORMAL
                && !Block.canConnectToFullSolid(this.getSide(this.getBlockFace().getOpposite()))) {
            this.getLevel().useBreakOn(this);
            return type;
        }
        return 0;
    }

    @Override
    public BlockFace getBlockFace() {
        return BlockFace.fromIndex(this.getDamage());
    }

    public void setBlockFace(BlockFace face) {
        this.setDamage(face.getIndex());
    }

    @Override
    protected AxisAlignedBB recalculateBoundingBox() {
        switch (this.getBlockFace()) {
            case UP:
                return this.shape(MIN, 0, MIN, MAX, LENGTH, MAX);
            case DOWN:
                return this.shape(MIN, 16 - LENGTH, MIN, MAX, 16, MAX);
            case NORTH:
                return this.shape(MIN, MIN, 16 - LENGTH, MAX, MAX, 16);
            case SOUTH:
                return this.shape(MIN, MIN, 0, MAX, MAX, LENGTH);
            case WEST:
                return this.shape(16 - LENGTH, MIN, MIN, 16, MAX, MAX);
            case EAST:
                return this.shape(0, MIN, MIN, LENGTH, MAX, MAX);
            default:
                return super.recalculateBoundingBox();
        }
    }

    private AxisAlignedBB shape(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        return new SimpleAxisAlignedBB(
                this.x + minX / 16.0D, this.y + minY / 16.0D, this.z + minZ / 16.0D,
                this.x + maxX / 16.0D, this.y + maxY / 16.0D, this.z + maxZ / 16.0D);
    }

    @Override
    public int getLightLevel() {
        return 4;
    }

    // 镐类加速，但 harvest_tools 为空，徒手也能掉落。
    // Pickaxe speeds it up, but no tool is required to harvest.
    @Override
    public int getToolType() {
        return ItemTool.TYPE_PICKAXE;
    }

    @Override
    public double getHardness() {
        return 1.5;
    }

    @Override
    public double getResistance() {
        return 1.5;
    }

    @Override
    public boolean breaksWhenMoved() {
        return true;
    }

    @Override
    public WaterloggingType getWaterloggingType() {
        return WaterloggingType.WHEN_PLACED_IN_WATER;
    }

    @Override
    public BlockColor getColor() {
        return BlockColor.ICE_BLOCK_COLOR;
    }

    @Override
    public Item toItem() {
        return new ItemBlock(Block.get(this.getId()), 0, 1);
    }
}
