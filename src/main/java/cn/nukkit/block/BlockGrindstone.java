package cn.nukkit.block;

import cn.nukkit.Player;
import cn.nukkit.inventory.GrindstoneInventory;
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

public class BlockGrindstone extends BlockTransparentMeta implements Faceable {

    public static final int TYPE_ATTACHMENT_STANDING = 0;
    public static final int TYPE_ATTACHMENT_HANGING = 1;
    public static final int TYPE_ATTACHMENT_SIDE = 2;
    public static final int TYPE_ATTACHMENT_MULTIPLE = 3;

    public BlockGrindstone() {
        this(0);
    }

    public BlockGrindstone(int meta) {
        super(meta);
    }

    @Override
    public String getName() {
        return "Grindstone";
    }

    @Override
    public int getId() {
        return GRINDSTONE;
    }

    @Override
    public boolean canHarvestWithHand() {
        return false;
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
    public BlockColor getColor() {
        return BlockColor.IRON_BLOCK_COLOR;
    }

    @Override
    protected AxisAlignedBB recalculateBoundingBox() {
        if (getAttachmentType() != TYPE_ATTACHMENT_SIDE) {
            return new SimpleAxisAlignedBB(x + 0.125, y, z + 0.125, x + 0.875, y + 1, z + 0.875);
        }
        if (getBlockFace().getAxis() == BlockFace.Axis.X) {
            return new SimpleAxisAlignedBB(x, y + 0.125, z + 0.125, x + 1, y + 0.875, z + 0.875);
        }
        return new SimpleAxisAlignedBB(x + 0.125, y + 0.125, z, x + 0.875, y + 0.875, z + 1);
    }

    @Override
    public double getHardness() {
        return 2;
    }

    @Override
    public double getResistance() {
        return 6;
    }

    @Override
    public BlockFace getBlockFace() {
        return BlockFace.fromHorizontalIndex(getDamage() & 0b11);
    }

    @Override
    public void setBlockFace(BlockFace face) {
        if (face.getHorizontalIndex() == -1) {
            return;
        }
        setDamage(getDamage() & (DATA_MASK ^ 0b11) | face.getHorizontalIndex());
    }

    @Override
    public Item toItem() {
        return new ItemBlock(Block.get(GRINDSTONE));
    }

    @Override
    public boolean canBePushed() {
        return false;
    }

    @Override
    public boolean place(@NotNull Item item, @NotNull Block block, @NotNull Block target, @NotNull BlockFace face, double fx, double fy, double fz, Player player) {
        if (block.getId() != AIR && block.canBeReplaced()) {
            face = BlockFace.UP;
        }

        switch (face) {
            case UP:
                this.setAttachmentType(TYPE_ATTACHMENT_STANDING);
                this.setBlockFace(player.getDirection().getOpposite());
                break;
            case DOWN:
                this.setAttachmentType(TYPE_ATTACHMENT_HANGING);
                this.setBlockFace(player.getDirection().getOpposite());
                break;
            default:
                this.setBlockFace(face);
                this.setAttachmentType(TYPE_ATTACHMENT_SIDE);
        }

        if (!this.checkSupport()) {
            return false;
        }

        return super.place(item, block, target, face, fx, fy, fz, player);
    }

    @Override
    public int onUpdate(int type) {
        if (type == Level.BLOCK_UPDATE_NORMAL) {
            if (!checkSupport()) {
                this.level.useBreakOn(this, Item.get(Item.DIAMOND_PICKAXE));
            }
            return type;
        }
        return 0;
    }

    public int getAttachmentType() {
        return (getDamage() & 0b1100) >> 2 & 0b11;
    }

    public void setAttachmentType(int attachmentType) {
        attachmentType = attachmentType & 0b11;
        setDamage(getDamage() & (DATA_MASK ^ 0b1100) | (attachmentType << 2));
    }

    private boolean checkSupport() {
        switch (this.getAttachmentType()) {
            case TYPE_ATTACHMENT_STANDING:
                if (down().getId() != AIR) {
                    return true;
                }
                break;
            case TYPE_ATTACHMENT_HANGING:
                if (up().getId() != AIR) {
                    return true;
                }
                break;
            case TYPE_ATTACHMENT_SIDE:
                BlockFace blockFace = getBlockFace();
                if (getSide(blockFace.getOpposite()).getId() != AIR) {
                    return true;
                }
                break;
        }

        return false;
    }

    @Override
    public boolean canBeActivated() {
        return true;
    }

    @Override
    public boolean onActivate(Item item, Player player) {
        if (player == null) {
            return false;
        }
        if (player.isSneaking()) {
            Item itemInHand = player.getInventory().getItemInHand();
            if (!itemInHand.isNull() && !itemInHand.isTool()) {
                return false;
            }
        }
        player.addWindow(new GrindstoneInventory(player.getUIInventory(), this), Player.GRINDSTONE_WINDOW_ID);
        return true;
    }
}
