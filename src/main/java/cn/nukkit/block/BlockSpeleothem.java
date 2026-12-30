package cn.nukkit.block;

import cn.nukkit.Player;
import cn.nukkit.block.custom.properties.BlockProperties;
import cn.nukkit.block.custom.properties.BooleanBlockProperty;
import cn.nukkit.block.custom.properties.EnumBlockProperty;
import cn.nukkit.block.properties.BlockPropertiesHelper;
import cn.nukkit.block.properties.enums.DripstoneThickness;
import cn.nukkit.entity.Entity;
import cn.nukkit.entity.item.EntityFallingBlock;
import cn.nukkit.event.block.BlockFallEvent;
import cn.nukkit.event.block.BlockGrowEvent;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemBlock;
import cn.nukkit.level.Level;
import cn.nukkit.level.particle.DestroyBlockParticle;
import cn.nukkit.math.AxisAlignedBB;
import cn.nukkit.math.BlockFace;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.DoubleTag;
import cn.nukkit.nbt.tag.FloatTag;
import cn.nukkit.nbt.tag.ListTag;
import cn.nukkit.utils.Faceable;
import org.jetbrains.annotations.NotNull;

import java.util.concurrent.ThreadLocalRandom;

/**
 * 钟乳石/石笋形态方块的公共骨架，规则对齐原版 SpeleothemBlock，meta 布局沿用 {@link BlockPointedDripstone}。
 * <p>
 * Shared skeleton for speleothem blocks; the meta layout follows {@link BlockPointedDripstone}.
 */
public abstract class BlockSpeleothem extends BlockSolidMeta implements BlockPropertiesHelper, Faceable {

    // 原版每个随机刻的尖端生长概率（约 5 天一次）。
    // Vanilla tip-growth chance per random tick (about once per five in-game days).
    private static final float GROWTH_PROBABILITY = 0.011377778F;

    protected static final EnumBlockProperty<DripstoneThickness> THICKNESS =
            new EnumBlockProperty<>("dripstone_thickness", false, DripstoneThickness.class);
    protected static final BooleanBlockProperty HANGING = new BooleanBlockProperty("hanging", false);
    private static final BlockProperties PROPERTIES = new BlockProperties(HANGING, THICKNESS);

    protected BlockSpeleothem(int meta) {
        super(meta);
    }

    @Override
    public WaterloggingType getWaterloggingType() {
        return WaterloggingType.WHEN_PLACED_IN_WATER;
    }

    @Override
    public BlockProperties getBlockProperties() {
        return PROPERTIES;
    }

    protected abstract int getGrowthLimit();

    protected abstract int getGrowOnBlockId();

    @Override
    public boolean place(@NotNull Item item, @NotNull Block block, @NotNull Block target, @NotNull BlockFace face,
                         double fx, double fy, double fz, Player player) {
        boolean hanging;
        if (face == BlockFace.UP || face == BlockFace.DOWN) {
            hanging = face == BlockFace.DOWN;
        } else if (this.up().isSolid()) {
            hanging = true;
        } else if (!this.down().isSolid()) {
            return false;
        } else {
            hanging = false;
        }

        this.setHanging(hanging);
        if (!this.canSurvive()) {
            return false;
        }
        this.setThickness(this.calculateThickness(true));
        this.onPlaced();
        this.getLevel().setBlock(this, this, true, true);
        return true;
    }

    protected void onPlaced() {
    }

    @Override
    public int onUpdate(int type) {
        if (type == Level.BLOCK_UPDATE_NORMAL) {
            if (!this.canSurvive()) {
                this.breakSegment();
            } else {
                this.refreshThickness();
            }
            return type;
        }
        if (type == Level.BLOCK_UPDATE_RANDOM) {
            this.tryGrow();
            return type;
        }
        return 0;
    }

    protected void breakSegment() {
        if (this.isHanging()) {
            this.spawnFallingBlock(this);
        } else {
            this.getLevel().dropItem(this.add(0.5, 0.5, 0.5), this.toItem());
        }
        this.getLevel().setBlock(this, Block.get(BlockID.AIR), false, true);
    }

    /**
     * 玩家破坏中间段时，朝尖端方向的余下各段整体脱落。
     * <p>
     * Breaking a middle segment detaches the rest of the column towards the tip.
     */
    @Override
    public boolean onBreak(Item item, Player player) {
        boolean hanging = this.isHanging();
        Block towardStart = this.getSide(this.getTipFace().getOpposite());
        if (towardStart.getId() == this.getId()) {
            BlockSpeleothem newTip = (BlockSpeleothem) towardStart;
            newTip.setThickness(DripstoneThickness.TIP);
            this.getLevel().setBlock(towardStart, newTip);
        }

        DripstoneThickness thickness = this.getThickness();
        if (thickness == DripstoneThickness.TIP || thickness == DripstoneThickness.MERGE) {
            return super.onBreak(item, player);
        }

        Block block = this;
        while (block.getId() == this.getId()) {
            if (block != this) {
                this.getLevel().addParticle(new DestroyBlockParticle(block.add(0.5), block));
                if (hanging) {
                    this.spawnFallingBlock((BlockSpeleothem) block);
                } else {
                    this.getLevel().dropItem(block.add(0.5, 0.5, 0.5), block.toItem());
                }
            }
            this.getLevel().setBlock(block, Block.get(BlockID.AIR), false, true);
            block = block.getSide(this.getTipFace());
        }
        return true;
    }

    protected void spawnFallingBlock(BlockSpeleothem block) {
        BlockFallEvent event = new BlockFallEvent(block);
        this.level.getServer().getPluginManager().callEvent(event);
        if (event.isCancelled()) {
            return;
        }

        CompoundTag nbt = new CompoundTag()
                .putList(new ListTag<DoubleTag>("Pos")
                        .add(new DoubleTag("", block.x + 0.5))
                        .add(new DoubleTag("", block.y))
                        .add(new DoubleTag("", block.z + 0.5)))
                .putList(new ListTag<DoubleTag>("Motion")
                        .add(new DoubleTag("", 0))
                        .add(new DoubleTag("", 0))
                        .add(new DoubleTag("", 0)))
                .putList(new ListTag<FloatTag>("Rotation")
                        .add(new FloatTag("", 0))
                        .add(new FloatTag("", 0)))
                .putInt("TileID", block.getId())
                .putByte("Data", block.getDamage());

        Entity.createEntity(EntityFallingBlock.NETWORK_ID,
                this.getLevel().getChunk((int) block.x >> 4, (int) block.z >> 4), nbt).spawnToAll();
    }

    /**
     * 指定位置是否会融化；用于阻止生长，硫磺尖刺恒为 false。
     * <p>
     * Whether the position would melt, which forbids growth; always false for sulfur spikes.
     */
    protected boolean wouldMelt(Block position) {
        return false;
    }

    private void tryGrow() {
        if (!this.isHanging() || this.up().getId() == this.getId()
                || this.up().getId() != this.getGrowOnBlockId()) {
            return;
        }
        if (ThreadLocalRandom.current().nextFloat() >= GROWTH_PROBABILITY) {
            return;
        }
        BlockSpeleothem tip = this.findTip();
        if (tip == null || tip.down().getId() != BlockID.AIR) {
            return;
        }
        Block growth = tip.down();
        // 融化判定要看新尖端的位置：否则会从岩浆或强光旁长出立刻融化的尖端，形成免费物品循环。
        // The melt check targets the new tip; checking the start would allow free item loops next to lava or bright light.
        if (this.wouldMelt(growth)) {
            return;
        }
        BlockSpeleothem newTip = (BlockSpeleothem) Block.get(this.getId());
        newTip.setHanging(true);
        newTip.setThickness(DripstoneThickness.TIP);
        BlockGrowEvent event = new BlockGrowEvent(this, newTip);
        this.getLevel().getServer().getPluginManager().callEvent(event);
        if (event.isCancelled()) {
            return;
        }
        this.getLevel().setBlock(growth, newTip, true, true);
    }

    private BlockSpeleothem findTip() {
        Block cursor = this;
        for (int i = 1; i < this.getGrowthLimit(); i++) {
            if (cursor.getId() != this.getId() || !((BlockSpeleothem) cursor).isHanging()) {
                return null;
            }
            BlockSpeleothem speleothem = (BlockSpeleothem) cursor;
            if (speleothem.getThickness() == DripstoneThickness.TIP) {
                return speleothem;
            }
            cursor = cursor.down();
        }
        return null;
    }

    private void refreshThickness() {
        DripstoneThickness thickness = this.calculateThickness(true);
        if (thickness == this.getThickness()) {
            return;
        }
        BlockSpeleothem updated = (BlockSpeleothem) Block.get(this.getId(), this.getDamage());
        updated.setThickness(thickness);
        this.getLevel().setBlock(this, updated, true, false);
        // update=false 跳过的邻居更新必须补发，否则刷新只到旧尖端为止，其余段停在旧厚度。
        // Re-queue the neighbour updates skipped by update=false, or the refresh stops at the old tip.
        this.getLevel().updateAround(this);
    }

    private DripstoneThickness calculateThickness(boolean allowMerge) {
        BlockFace tipFace = this.getTipFace();
        Block inFront = this.getSide(tipFace);
        if (this.points(inFront, tipFace.getOpposite())) {
            boolean merged = ((BlockSpeleothem) inFront).getThickness() == DripstoneThickness.MERGE;
            return allowMerge || merged ? DripstoneThickness.MERGE : DripstoneThickness.TIP;
        }
        if (!this.points(inFront, tipFace)) {
            return DripstoneThickness.TIP;
        }
        DripstoneThickness inFrontThickness = ((BlockSpeleothem) inFront).getThickness();
        if (inFrontThickness == DripstoneThickness.TIP || inFrontThickness == DripstoneThickness.MERGE) {
            return DripstoneThickness.FRUSTUM;
        }
        return this.points(this.getSide(tipFace.getOpposite()), tipFace)
                ? DripstoneThickness.MIDDLE : DripstoneThickness.BASE;
    }

    /**
     * 同种方块且尖端朝向一致的相邻段才算同一根柱子；冰锥与硫磺尖刺互不拼接。
     * <p>
     * Only the same block with the same tip direction continues the column.
     */
    private boolean points(Block block, BlockFace tipFace) {
        return block.getId() == this.getId() && ((BlockSpeleothem) block).getTipFace() == tipFace;
    }

    private boolean canSurvive() {
        BlockFace tipFace = this.getTipFace();
        Block behind = this.getSide(tipFace.getOpposite());
        return behind.isSolid() || this.points(behind, tipFace);
    }

    private BlockFace getTipFace() {
        return this.isHanging() ? BlockFace.DOWN : BlockFace.UP;
    }

    public boolean isHanging() {
        return this.getBooleanValue(HANGING);
    }

    public void setHanging(boolean hanging) {
        this.setBooleanValue(HANGING, hanging);
    }

    public DripstoneThickness getThickness() {
        return this.getPropertyValue(THICKNESS);
    }

    public void setThickness(DripstoneThickness thickness) {
        this.setPropertyValue(THICKNESS, thickness);
    }

    @Override
    public BlockFace getBlockFace() {
        return this.isHanging() ? BlockFace.DOWN : BlockFace.UP;
    }

    @Override
    public Item toItem() {
        // 悬挂方向与厚度在放置时重算，物品统一给默认段。
        // Hanging and thickness are recomputed on placement, so the item carries the default.
        return new ItemBlock(Block.get(this.getId()), 0, 1);
    }

    @Override
    protected AxisAlignedBB recalculateBoundingBox() {
        return BlockShapeOffset.apply(this, this, 0.125);
    }

    // 碰撞箱宽度按厚度取 6/8/10/12 像素，站立尖端高 11 像素、悬挂尖端自 5 像素起，与原版一致。
    // Collision width follows the thickness (6/8/10/12 px); tips match vanilla (11 px standing, 5 px hanging).
    private double collisionHalfWidth() {
        switch (this.getThickness()) {
            case FRUSTUM:
                return 4 / 16d;
            case MIDDLE:
                return 5 / 16d;
            case BASE:
                return 6 / 16d;
            default:
                return 3 / 16d;
        }
    }

    @Override
    public double getMinX() {
        return this.x + 0.5 - this.collisionHalfWidth();
    }

    @Override
    public double getMaxX() {
        return this.x + 0.5 + this.collisionHalfWidth();
    }

    @Override
    public double getMinZ() {
        return this.z + 0.5 - this.collisionHalfWidth();
    }

    @Override
    public double getMaxZ() {
        return this.z + 0.5 + this.collisionHalfWidth();
    }

    @Override
    public double getMinY() {
        return this.getThickness() == DripstoneThickness.TIP && this.isHanging() ? this.y + 5 / 16d : this.y;
    }

    @Override
    public double getMaxY() {
        return this.getThickness() == DripstoneThickness.TIP && !this.isHanging() ? this.y + 11 / 16d : this.y + 1;
    }
}
