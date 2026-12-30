package cn.nukkit.block;

import cn.nukkit.Player;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemBlock;
import cn.nukkit.item.ItemTool;
import cn.nukkit.math.AxisAlignedBB;
import cn.nukkit.math.BlockFace;
import cn.nukkit.math.SimpleAxisAlignedBB;
import cn.nukkit.utils.Faceable;
import org.jetbrains.annotations.NotNull;

/**
 * http://minecraft.gamepedia.com/End_Rod
 *
 * @author PikyCZ
 */
public class BlockEndRod extends BlockTransparentMeta implements Faceable {

    private static final int[] faces = {0, 1, 3, 2, 5, 4};

    public BlockEndRod() {
        this(0);
    }

    public BlockEndRod(int meta) {
        super(meta);
    }

    @Override
    public String getName() {
        return "End Rod";
    }

    @Override
    public int getId() {
        return END_ROD;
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
    public int getLightLevel() {
        return 14;
    }

    @Override
    public int getToolType() {
        return ItemTool.TYPE_PICKAXE;
    }

    @Override
    public boolean canPassThrough() {
        // 旧调色板中 208:6 和 208:7 是亮度 14 的隐形光源。
        // Legacy states 208:6 and 208:7 are aliases for an invisible level-14 light block.
        return getDamage() == 6 || getDamage() == 7;
    }

    @Override
    protected AxisAlignedBB recalculateBoundingBox() {
        if (canPassThrough()) return null;
        return switch (getDamage()) {
            case 2, 3 -> new SimpleAxisAlignedBB(x + 0.375, y + 0.375, z, x + 0.625, y + 0.625, z + 1);
            case 4, 5 -> new SimpleAxisAlignedBB(x, y + 0.375, z + 0.375, x + 1, y + 0.625, z + 0.625);
            default -> new SimpleAxisAlignedBB(x + 0.375, y, z + 0.375, x + 0.625, y + 1, z + 0.625);
        };
    }

    @Override
    public WaterloggingType getWaterloggingType() {
        return WaterloggingType.FLOW_INTO_BLOCK;
    }

    @Override
    public boolean canBeFlowedInto() {
        return false;
    }

    @Override
    public boolean place(@NotNull Item item, @NotNull Block block, @NotNull Block target, @NotNull BlockFace face, double fx, double fy, double fz, Player player) {
        this.setDamage(faces[player != null ? face.getIndex() : 0]);
        this.getLevel().setBlock(block, this, true, true);

        return true;
    }

    @Override
    public Item toItem() {
        return new ItemBlock(this, 0);
    }

    @Override
    public BlockFace getBlockFace() {
        return BlockFace.fromHorizontalIndex(this.getDamage() & 0x7);
    }
}
