package cn.nukkit.block;

import cn.nukkit.block.custom.properties.BlockProperties;
import cn.nukkit.block.custom.properties.BooleanBlockProperty;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemBlock;
import cn.nukkit.item.ItemTool;
import cn.nukkit.level.Level;
import cn.nukkit.utils.BlockColor;

/**
 * 冰锥：钟乳石形态，浮冰下向下生长；光过强、贴近岩浆或在下界时融化，非柱首段融化时作为下落方块坠落。
 * attached_bit 只是客户端渲染提示，与原版一样只在放置时刷新。
 * <p>
 * Icicle: a speleothem under packed ice; non-start segments melt near bright light, magma or in the
 * Nether and fall as blocks. {@code attached_bit} is a client-side hint refreshed only on placement.
 */
public class BlockIcicle extends BlockSpeleothem {

    private static final int MAX_GROWTH_LENGTH = 5;
    private static final int MAX_BLOCK_LIGHT = 4;

    private static final BooleanBlockProperty ATTACHED = new BooleanBlockProperty("attached_bit", false);
    // 声明顺序决定 meta 位：attached bit0、hanging bit1、thickness bit2-4，20 个状态连续排布。
    // Declaration order fixes the meta bits: attached bit0, hanging bit1, thickness bits2-4.
    private static final BlockProperties PROPERTIES = new BlockProperties(ATTACHED, HANGING, THICKNESS);

    public BlockIcicle() {
        this(0);
    }

    public BlockIcicle(int meta) {
        super(meta);
    }

    @Override
    public String getName() {
        return "Icicle";
    }

    @Override
    public int getId() {
        return ICICLE;
    }

    @Override
    public Item toItem() {
        return new ItemBlock(Block.get(this.getId()), 0, 1);
    }

    @Override
    public String getIdentifier() {
        return "minecraft:icicle";
    }

    @Override
    public BlockProperties getBlockProperties() {
        return PROPERTIES;
    }

    @Override
    protected int getGrowthLimit() {
        return MAX_GROWTH_LENGTH;
    }

    @Override
    protected int getGrowOnBlockId() {
        return BlockID.PACKED_ICE;
    }

    @Override
    protected void onPlaced() {
        this.setAttached(this.isStartPos());
    }

    @Override
    public int onUpdate(int type) {
        if (type == Level.BLOCK_UPDATE_RANDOM && this.melt()) {
            return type;
        }
        return super.onUpdate(type);
    }

    /**
     * 柱首不融化，先掉光下方悬空段。
     * <p>
     * The start segment never melts; the free-hanging segments below drop first.
     */
    private boolean melt() {
        if (this.isStartPos()) {
            return false;
        }
        if (!this.wouldMelt(this)) {
            return false;
        }
        this.spawnFallingBlock(this);
        this.getLevel().setBlock(this, Block.get(BlockID.AIR), false, true);
        return true;
    }

    @Override
    protected boolean wouldMelt(Block position) {
        Level level = position.getLevel();
        if (level.getDimension() == Level.DIMENSION_NETHER) {
            return true;
        }
        if (level.getBlockLightAt(position.getFloorX(), position.getFloorY(), position.getFloorZ()) > MAX_BLOCK_LIGHT) {
            return true;
        }
        return position.down().getId() == BlockID.MAGMA || position.down(2).getId() == BlockID.MAGMA;
    }

    private boolean isStartPos() {
        return this.isHanging()
                ? this.up().getId() != this.getId()
                : this.down().getId() != this.getId();
    }

    public boolean isAttached() {
        return this.getBooleanValue(ATTACHED);
    }

    public void setAttached(boolean attached) {
        this.setBooleanValue(ATTACHED, attached);
    }

    // 官方 1.26.60 方块数据未给出抗爆值，沿用冰的 0.5。
    // Blast resistance is absent from the 1.26.60 data, so it copies ice (0.5).
    @Override
    public double getHardness() {
        return 0.5;
    }

    @Override
    public double getResistance() {
        return 0.5;
    }

    @Override
    public int getToolType() {
        return ItemTool.TYPE_PICKAXE;
    }

    @Override
    public BlockColor getColor() {
        return BlockColor.ICE_BLOCK_COLOR;
    }
}
