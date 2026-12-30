package cn.nukkit.block;

import cn.nukkit.Player;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemBlock;
import cn.nukkit.item.ItemTool;
import cn.nukkit.level.Level;
import cn.nukkit.math.AxisAlignedBB;
import cn.nukkit.math.BlockFace;
import cn.nukkit.utils.BlockColor;
import org.jetbrains.annotations.NotNull;

public class BlockLantern extends BlockFlowable {

    public static final int HANGING_BIT = 0x01;

    public BlockLantern() {
        this(0);
    }

    public BlockLantern(int meta) {
        super(meta);
    }

    @Override
    public int getId() {
        return LANTERN;
    }

    @Override
    public String getName() {
        return "Lantern";
    }

    private boolean isBlockAboveValid() {
        Block support = this.up();
        switch (support.getId()) {
            case IRON_BARS:
            case HOPPER_BLOCK:
            case CHAIN_BLOCK:
                return true;
            default:
                if (support instanceof BlockCampfire) {
                    return true;
                }
                if (support instanceof BlockFence) {
                    return true;
                }
                if (support instanceof BlockSlab && (support.getDamage() & 0x08) == 0x00) {
                    return true;
                }
                if (support instanceof BlockStairs && (support.getDamage() & 0x04) == 0x00) {
                    return true;
                }
                return !support.isTransparent() && support.isSolid() && !support.isPowerSource();
        }
    }

    private boolean isBlockUnderValid() {
        Block down = this.down();
        return !down.isTransparent() || down.isNarrowSurface() || Block.canStayOnFullSolid(down);
    }

    @Override
    public boolean place(@NotNull Item item, @NotNull Block block, @NotNull Block target, @NotNull BlockFace face, double fx, double fy, double fz, Player player) {
        if(this.getLevelBlock() instanceof BlockLiquid || this.getLevelBlock(BlockLayer.WATERLOGGED) instanceof BlockLiquid) {
            return false;
        }

        boolean isUnderValid = this.isBlockUnderValid();
        boolean hanging = face != BlockFace.UP && this.isBlockAboveValid() && (!isUnderValid || face == BlockFace.DOWN);
        if (!isUnderValid && !hanging) {
            return false;
        }

        this.setHanging(hanging);

        this.getLevel().setBlock(this, this, true, true);
        return true;
    }

    @Override
    public int onUpdate(int type) {
        if (type == Level.BLOCK_UPDATE_NORMAL) {
            if (!this.isHanging()) {
                if (!this.isBlockUnderValid()) {
                    level.useBreakOn(this);
                }
            } else if (!this.isBlockAboveValid()) {
                level.useBreakOn(this);
            }
            return type;
        }
        return 0;
    }

    public boolean isHanging() {
        return this.getDamage(HANGING_BIT) == 1;
    }

    public void setHanging(boolean hanging) {
        this.setDamage(HANGING_BIT, hanging ? 1 : 0);
    }

    @Override
    public int getLightLevel() {
        return 15;
    }

    @Override
    public double getResistance() {
        return 3.5;
    }

    @Override
    public double getHardness() {
        return 3.5;
    }


    @Override
    public int getToolType() {
        return ItemTool.TYPE_PICKAXE;
    }

    @Override
    protected AxisAlignedBB recalculateBoundingBox() {
        return this;
    }

    @Override
    public double getMinX() {
        return x + (5.0/16);
    }

    @Override
    public double getMinY() {
        return y + (this.isHanging() ? 0.125 : 0);
    }

    @Override
    public double getMinZ() {
        return z + (5.0/16);
    }

    @Override
    public double getMaxX() {
        return x + (11.0/16);
    }

    @Override
    public double getMaxY() {
        return this.getMinY() + 0.5;
    }

    @Override
    public double getMaxZ() {
        return z + (11.0/16);
    }

    @Override
    public int getToolTier() {
        return ItemTool.TIER_WOODEN;
    }

    @Override
    public Item toItem() {
        return new ItemBlock(this);
    }

    @Override
    public boolean canPassThrough() {
        return false;
    }

    @Override
    public BlockColor getColor() {
        return BlockColor.IRON_BLOCK_COLOR;
    }

}
