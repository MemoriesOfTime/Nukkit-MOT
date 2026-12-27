package cn.nukkit.block;

import cn.nukkit.blockentity.BlockEntity;
import cn.nukkit.blockentity.BlockEntityBrushableBlock;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemTool;
import org.jetbrains.annotations.NotNull;

/**
 * 可疑方块的内容只能通过刷取获得。
 * <p>
 * Only brushing can recover the contents of a suspicious block.
 */
public abstract class BlockBrushable extends BlockFallableMeta implements BlockEntityHolder<BlockEntityBrushableBlock> {

    protected BlockBrushable(int meta) {
        super(meta);
    }

    @Override
    public @NotNull Class<BlockEntityBrushableBlock> getBlockEntityClass() {
        return BlockEntityBrushableBlock.class;
    }

    @Override
    public @NotNull String getBlockEntityType() {
        return BlockEntity.BRUSHABLE_BLOCK;
    }

    @Override
    public boolean isSuspiciousBlock() {
        return true;
    }

    @Override
    public double getHardness() {
        return 0.25;
    }

    @Override
    public int getToolType() {
        return ItemTool.TYPE_SHOVEL;
    }

    @Override
    public Item[] getDrops(Item item) {
        return Item.EMPTY_ARRAY;
    }

    @Override
    public boolean breaksWhenMoved() {
        return true;
    }

    @Override
    public boolean sticksToPiston() {
        return false;
    }
}
