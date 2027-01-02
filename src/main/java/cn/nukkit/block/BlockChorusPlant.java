package cn.nukkit.block;

import cn.nukkit.Player;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemID;
import cn.nukkit.item.ItemTool;
import cn.nukkit.item.enchantment.Enchantment;
import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.Level;
import cn.nukkit.math.AxisAlignedBB;
import cn.nukkit.math.BlockFace;
import cn.nukkit.math.SimpleAxisAlignedBB;
import cn.nukkit.math.Vector3;
import cn.nukkit.utils.BlockColor;
import cn.nukkit.utils.Utils;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.NotNull;

public class BlockChorusPlant extends BlockTransparent {

    transient int connections;

    @ApiStatus.Internal
    public static int connectionMask(ChunkManager level, Vector3 pos) {
        int mask = 0;
        for (BlockFace face : BlockFace.values()) {
            int id = level.getBlockIdAt(pos.getFloorX() + face.getXOffset(), pos.getFloorY() + face.getYOffset(),
                    pos.getFloorZ() + face.getZOffset());
            if (id == Block.CHORUS_PLANT || id == Block.CHORUS_FLOWER || face == BlockFace.DOWN && id == Block.END_STONE) {
                mask |= 1 << face.getIndex();
            }
        }
        return mask;
    }

    @Override
    public int getId() {
        return CHORUS_PLANT;
    }

    @Override
    public String getName() {
        return "Chorus Plant";
    }

    @Override
    protected AxisAlignedBB recalculateBoundingBox() {
        return new SimpleAxisAlignedBB(
                x + inset(BlockFace.WEST), y + inset(BlockFace.DOWN), z + inset(BlockFace.NORTH),
                x + 1 - inset(BlockFace.EAST), y + 1 - inset(BlockFace.UP), z + 1 - inset(BlockFace.SOUTH));
    }

    private double inset(BlockFace face) {
        return (connections & 1 << face.getIndex()) == 0 ? 0.125 : 0;
    }

    @Override
    public double getHardness() {
        return 0.4;
    }

    @Override
    public double getResistance() {
        return 0.4;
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
    public boolean place(@NotNull Item item, @NotNull Block block, @NotNull Block target, @NotNull BlockFace face, double fx, double fy, double fz, Player player) {
        Block down = block.down();
        if (!(down instanceof BlockEndStone) &&
        !(down instanceof BlockChorusPlant) &&
        !(block.north() instanceof BlockChorusPlant) &&
        !(block.east() instanceof BlockChorusPlant) &&
        !(block.south() instanceof BlockChorusPlant) &&
        !(block.west() instanceof BlockChorusPlant)) {
            return false;
        }

        this.level.setBlock(block, this, true, true);
        return true;
    }

    @Override
    public int onUpdate(int type) {
        if (type == Level.BLOCK_UPDATE_NORMAL) {
            if (this.down().isTransparent() &&
            !(this.down() instanceof BlockChorusPlant) &&
            !(this.north() instanceof BlockChorusPlant) &&
            !(this.east() instanceof BlockChorusPlant) &&
            !(this.south() instanceof BlockChorusPlant) &&
            !(this.west() instanceof BlockChorusPlant)) {
                this.getLevel().useBreakOn(this);

                return Level.BLOCK_UPDATE_NORMAL;
            }
        }

        return 0;
    }

    @Override
    public BlockColor getColor() {
        return BlockColor.PURPLE_BLOCK_COLOR;
    }

    @Override
    public Item[] getDrops(Item item) {
        if (item.hasEnchantment(Enchantment.ID_SILK_TOUCH)) {
            return new Item[]{this.toItem()};
        }
        return Utils.rand() ? new Item[]{Item.get(ItemID.CHORUS_FRUIT, 0, 1)} : Item.EMPTY_ARRAY;
    }

    @Override
    public int getToolType() {
        return ItemTool.TYPE_AXE;
    }

    @Override
    public boolean diffusesSkyLight() {
        return true;
    }
}
