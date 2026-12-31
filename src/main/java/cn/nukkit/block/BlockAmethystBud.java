package cn.nukkit.block;

import cn.nukkit.Player;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemBlock;
import cn.nukkit.item.ItemTool;
import cn.nukkit.item.enchantment.Enchantment;
import cn.nukkit.math.AxisAlignedBB;
import cn.nukkit.math.BlockFace;
import cn.nukkit.math.SimpleAxisAlignedBB;
import cn.nukkit.utils.BlockColor;
import cn.nukkit.utils.Faceable;
import org.jetbrains.annotations.NotNull;

public abstract class BlockAmethystBud extends BlockTransparentMeta implements Faceable {
    public BlockAmethystBud() {
        this(0);
    }

    public BlockAmethystBud(int meta) {
        super(meta);
    }

    protected abstract String getSizeName();

    @Override
    public String getName() {
        return this.getSizeName() + " Amethyst Bud";
    }

    @Override
    public boolean place(@NotNull Item item, @NotNull Block block, @NotNull Block target, @NotNull BlockFace face, double fx, double fy, double fz, Player player) {
        if (Block.canConnectToFullSolid(this.getSide(face.getOpposite()))) {
            this.setDamage(face.getIndex());
            return this.getLevel().setBlock(this, this, true, true);
        }
        return false;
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
        int min = this.getCrystalOffset();
        int max = 16 - min;
        int height = this.getCrystalHeight();
        AxisAlignedBB box = switch (this.getBlockFace()) {
            case UP -> boundingBox(min, 0, min, max, height, max);
            case DOWN -> boundingBox(min, 16 - height, min, max, 16, max);
            case NORTH -> boundingBox(min, min, 16 - height, max, max, 16);
            case SOUTH -> boundingBox(min, min, 0, max, max, height);
            case EAST -> boundingBox(0, min, min, height, max, max);
            case WEST -> boundingBox(16 - height, min, min, 16, max, max);
        };
        return box.offset(this.x, this.y, this.z);
    }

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

    protected abstract int getCrystalHeight();

    protected abstract int getCrystalOffset();

    @Override
    public Item toItem() {
        return new ItemBlock(Block.get(this.getId()), 0, 1);
    }

    protected static AxisAlignedBB boundingBox(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        return new SimpleAxisAlignedBB(minX / 16.0D, minY / 16.0D, minZ / 16.0D, maxX / 16.0D, maxY / 16.0D, maxZ / 16.0D);
    }

    @Override
    public WaterloggingType getWaterloggingType() {
        return WaterloggingType.WHEN_PLACED_IN_WATER;
    }

    @Override
    public Item[] getDrops(Item item) {
        if (item != null && item.isPickaxe() && item.hasEnchantment(Enchantment.ID_SILK_TOUCH)) {
            return new Item[]{this.toItem()};
        }
        return Item.EMPTY_ARRAY;
    }

    @Override
    public BlockColor getColor() {
        return BlockColor.PURPLE_BLOCK_COLOR;
    }
}
