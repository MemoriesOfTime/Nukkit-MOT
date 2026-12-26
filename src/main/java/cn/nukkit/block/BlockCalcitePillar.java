package cn.nukkit.block;

import cn.nukkit.Player;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemBlock;
import cn.nukkit.item.ItemTool;
import cn.nukkit.math.BlockFace;
import cn.nukkit.utils.BlockColor;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * 方解石柱，按点击面定向；meta 沿用 BlockBasalt 的 0/1/2 = y/x/z。
 * <p>
 * Calcite pillar oriented by the clicked face; meta follows BlockBasalt's 0/1/2 = y/x/z.
 */
public class BlockCalcitePillar extends BlockSolidMeta {

    public BlockCalcitePillar() {
        this(0);
    }

    public BlockCalcitePillar(int meta) {
        super(meta);
    }

    @Override
    public int getId() {
        return CALCITE_PILLAR;
    }

    @Override
    public String getName() {
        return "Calcite Pillar";
    }

    @Override
    public boolean place(@NotNull Item item, @NotNull Block block, @NotNull Block target, @NotNull BlockFace face,
                         double fx, double fy, double fz, @Nullable Player player) {
        this.setPillarAxis(face.getAxis());
        this.getLevel().setBlock(block, this, true, true);
        return true;
    }

    public void setPillarAxis(BlockFace.Axis axis) {
        switch (axis) {
            case X:
                this.setDamage(1);
                break;
            case Z:
                this.setDamage(2);
                break;
            case Y:
            default:
                this.setDamage(0);
                break;
        }
    }

    public BlockFace.Axis getPillarAxis() {
        switch (this.getDamage() % 3) {
            case 1:
                return BlockFace.Axis.X;
            case 2:
                return BlockFace.Axis.Z;
            case 0:
            default:
                return BlockFace.Axis.Y;
        }
    }

    @Override
    public double getHardness() {
        return 0.75;
    }

    @Override
    public double getResistance() {
        return 3.75;
    }

    @Override
    public int getToolType() {
        return ItemTool.TYPE_PICKAXE;
    }

    @Override
    public int getToolTier() {
        return ItemTool.TIER_WOODEN;
    }

    @Override
    public boolean canHarvestWithHand() {
        return false;
    }

    @Override
    public BlockColor getColor() {
        return BlockColor.WHITE_TERRACOTA_BLOCK_COLOR;
    }

    @Override
    public Item toItem() {
        return new ItemBlock(Block.get(this.getId(), 0), 0);
    }
}
