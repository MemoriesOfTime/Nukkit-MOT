package cn.nukkit.block;

import cn.nukkit.Player;
import cn.nukkit.blockentity.BlockEntity;
import cn.nukkit.blockentity.BlockEntityBell;
import cn.nukkit.entity.Entity;
import cn.nukkit.entity.item.EntityItem;
import cn.nukkit.event.block.BellRingEvent;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemBlock;
import cn.nukkit.item.ItemTool;
import cn.nukkit.level.Level;
import cn.nukkit.level.Position;
import cn.nukkit.math.AxisAlignedBB;
import cn.nukkit.math.BlockFace;
import cn.nukkit.math.SimpleAxisAlignedBB;
import cn.nukkit.math.Vector3;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.utils.BlockColor;
import cn.nukkit.utils.Faceable;
import org.jetbrains.annotations.NotNull;

public class BlockBell extends BlockTransparentMeta implements Faceable, BlockEntityHolder<BlockEntityBell> {
    public static final int TYPE_ATTACHMENT_STANDING = 0;
    public static final int TYPE_ATTACHMENT_HANGING = 1;
    public static final int TYPE_ATTACHMENT_SIDE = 2;
    public static final int TYPE_ATTACHMENT_MULTIPLE = 3;

    public BlockBell() {
        this(0);
    }

    public BlockBell(int meta) {
        super(meta);
    }

    @Override
    public String getName() {
        return "Bell";
    }

    @Override
    public int getId() {
        return BELL;
    }

    @NotNull
    @Override
    public Class<? extends BlockEntityBell> getBlockEntityClass() {
        return BlockEntityBell.class;
    }

    @NotNull
    @Override
    public String getBlockEntityType() {
        return BlockEntity.BELL;
    }

    @Override
    protected AxisAlignedBB recalculateBoundingBox() {
        int type = getAttachmentType();
        if (type == TYPE_ATTACHMENT_HANGING) {
            return new SimpleAxisAlignedBB(x + 0.25, y + 0.25, z + 0.25, x + 0.75, y + 1, z + 0.75);
        }

        BlockFace face = getBlockFace();
        boolean alongX = face.getAxis() == BlockFace.Axis.X;
        if (type == TYPE_ATTACHMENT_SIDE) {
            if (alongX) {
                double start = x + (face == BlockFace.EAST ? 0 : 0.1875);
                return new SimpleAxisAlignedBB(start, y + 0.25, z + 0.25, start + 0.8125, y + 0.9375, z + 0.75);
            }
            double start = z + (face == BlockFace.SOUTH ? 0 : 0.1875);
            return new SimpleAxisAlignedBB(x + 0.25, y + 0.25, start, x + 0.75, y + 0.9375, start + 0.8125);
        }

        boolean standing = type == TYPE_ATTACHMENT_STANDING;
        boolean spansX = standing ? !alongX : alongX;
        double dx = spansX ? 0 : 0.25;
        double dz = spansX ? 0.25 : 0;
        return new SimpleAxisAlignedBB(x + dx, y + (standing ? 0 : 0.25), z + dz,
                x + 1 - dx, y + (standing ? 0.8125 : 1), z + 1 - dz);
    }

    @Override
    public void onEntityCollide(Entity entity) {
        if (entity instanceof EntityItem && entity.positionChanged) {
            AxisAlignedBB boundingBox = entity.getBoundingBox();
            AxisAlignedBB blockBoundingBox = this.getCollisionBoundingBox();
            if (boundingBox.intersectsWith(blockBoundingBox)) {
                Vector3 entityCenter = new Vector3(
                        (boundingBox.getMaxX() - boundingBox.getMinX()) / 2,
                        (boundingBox.getMaxY() - boundingBox.getMinY()) / 2,
                        (boundingBox.getMaxZ() - boundingBox.getMinZ()) / 2
                );

                Vector3 blockCenter = new Vector3(
                        (blockBoundingBox.getMaxX() - blockBoundingBox.getMinX()) / 2,
                        (blockBoundingBox.getMaxY() - blockBoundingBox.getMinY()) / 2,
                        (blockBoundingBox.getMaxZ() - blockBoundingBox.getMinZ()) / 2
                );
                Vector3 entityPos = entity.add(entityCenter);
                Vector3 blockPos = this.add(
                        blockBoundingBox.getMinX() - x + blockCenter.x,
                        blockBoundingBox.getMinY() - y + blockCenter.y,
                        blockBoundingBox.getMinZ() - z + blockCenter.z
                );

                Vector3 entityVector = entityPos.subtract(blockPos);
                entityVector = entityVector.normalize().multiply(0.4);
                entityVector.y = Math.max(0.15, entityVector.y);
                if(this.ring(entity, BellRingEvent.RingCause.DROPPED_ITEM)) {
                    entity.setMotion(entityVector);
                }
            }
        }
    }

    @Override
    public boolean hasEntityCollision() {
        return true;
    }

    @Override
    protected AxisAlignedBB recalculateCollisionBoundingBox() {
        return recalculateBoundingBox().expand(0.000001, 0.000001, 0.000001);
    }

    @Override
    public boolean canBeActivated() {
        return true;
    }

    @Override
    public boolean onActivate(Item item, Player player) {
        return this.ring(player, player != null? BellRingEvent.RingCause.HUMAN_INTERACTION : BellRingEvent.RingCause.UNKNOWN);
    }

    public boolean ring(Entity causeEntity, BellRingEvent.RingCause cause) {
        return this.ring(causeEntity, cause, null);
    }

    public boolean ring(Entity causeEntity, BellRingEvent.RingCause cause, BlockFace hitFace) {
        BlockEntityBell bell = this.getOrCreateBlockEntity();
        if (bell == null) {
            return true;
        }
        boolean addException = true;
        BlockFace blockFace = getBlockFace();
        if (hitFace == null) {
            if (causeEntity != null) {
                if (causeEntity instanceof EntityItem) {
                    Position blockMid = this.add(0.5, 0.5, 0.5);
                    Vector3 vector = causeEntity.subtract(blockMid).normalize();
                    int x = vector.x < 0? -1 : vector.x > 0? 1 : 0;
                    int z = vector.z < 0? -1 : vector.z > 0? 1 : 0;
                    if (x != 0 && z != 0) {
                        if (Math.abs(vector.x) < Math.abs(vector.z)) {
                            x = 0;
                        } else {
                            z = 0;
                        }
                    }
                    hitFace = blockFace;
                    for (BlockFace face : BlockFace.values()) {
                        if (face.getXOffset() == x && face.getZOffset() == z) {
                            hitFace = face;
                            break;
                        }
                    }
                } else {
                    hitFace = causeEntity.getDirection();
                }
            } else {
                hitFace = blockFace;
            }
        }
        switch (this.getAttachmentType()) {
            case TYPE_ATTACHMENT_STANDING:
                if (hitFace.getAxis() != blockFace.getAxis()) {
                    return false;
                }
                break;
            case TYPE_ATTACHMENT_MULTIPLE:
                if (hitFace.getAxis() == blockFace.getAxis()) {
                    return false;
                }
                break;
            case TYPE_ATTACHMENT_SIDE:
                if (hitFace.getAxis() == blockFace.getAxis()) {
                    addException = false;
                }
                break;
        }

        BellRingEvent event = new BellRingEvent(this, cause, causeEntity);
        this.level.getServer().getPluginManager().callEvent(event);
        if (event.isCancelled()) {
            return false;
        }

        bell.setDirection(hitFace.getOpposite().getHorizontalIndex());
        bell.setTicks(0);
        bell.setRinging(true);
        if (addException && causeEntity instanceof Player) {
            bell.spawnExceptions.add((Player) causeEntity);
        }
        return true;
    }

    @SuppressWarnings("BooleanMethodIsAlwaysInverted")
    private boolean checkSupport() {
        switch (this.getAttachmentType()) {
            case TYPE_ATTACHMENT_STANDING:
                if (this.checkSupport(this.down(), BlockFace.UP)) {
                    return true;
                }
                break;
            case TYPE_ATTACHMENT_HANGING:
                if (this.checkSupport(this.up(), BlockFace.DOWN)) {
                    return true;
                }
                break;
            case TYPE_ATTACHMENT_MULTIPLE:
                BlockFace blockFace = getBlockFace();
                if (this.checkSupport(this.getSide(blockFace), blockFace.getOpposite()) &&
                        this.checkSupport(this.getSide(blockFace.getOpposite()), blockFace)) {
                    return true;
                }
                break;
            case TYPE_ATTACHMENT_SIDE:
                blockFace = getBlockFace();
                if (this.checkSupport(this.getSide(blockFace.getOpposite()), blockFace)) {
                    return true;
                }
                break;
        }

        return false;
    }

    private boolean checkSupport(Block support, BlockFace attachmentFace) {
        if (!support.isTransparent()) {
            return true;
        }

        if (attachmentFace == BlockFace.DOWN) {
            switch (support.getId()) {
                case HOPPER_BLOCK:
                case IRON_BARS:
                    return true;
                default:
                    return support instanceof BlockFence;
            }
        }

        if (support instanceof BlockCauldron) {
            return attachmentFace == BlockFace.UP;
        }

        if (attachmentFace == BlockFace.UP) {
            return Block.canStayOnFullSolid(support);
        }
        return false;
    }

    @Override
    public int onUpdate(int type) {
        if (type == Level.BLOCK_UPDATE_NORMAL) {
            if (!checkSupport()) {
                this.level.useBreakOn(this);
            }
            return type;
        } else if (type == Level.BLOCK_UPDATE_REDSTONE) {
            if (level.isBlockPowered(this)) {
                if (!isToggled()) {
                    setToggled(true);
                    this.level.setBlock(this, this, true, true);
                    ring(null, BellRingEvent.RingCause.REDSTONE);
                }
            } else if (isToggled()) {
                setToggled(false);
                this.level.setBlock(this, this, true, true);
            }
            return type;
        }
        return 0;
    }

    @Override
    public boolean place(@NotNull Item item, @NotNull Block block, @NotNull Block target, @NotNull BlockFace face, double fx, double fy, double fz, Player player) {
        if (block.canBeReplaced() && block.getId() != AIR && !(block instanceof BlockLiquid)) {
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
                if (this.checkSupport(block.getSide(face), face.getOpposite())) {
                    this.setAttachmentType(TYPE_ATTACHMENT_MULTIPLE);
                } else {
                    this.setAttachmentType(TYPE_ATTACHMENT_SIDE);
                }
        }
        if (!this.checkSupport()) {
            return false;
        }
        this.level.setBlock(this, this, true, true);
        this.createBlockEntity();
        return true;
    }

    @Override
    public BlockEntityBell createBlockEntity() {
        CompoundTag nbt = BlockEntity.getDefaultCompound(this, BlockEntity.BELL);
        return (BlockEntityBell) BlockEntity.createBlockEntity(BlockEntity.BELL, this, nbt);
    }

    @Override
    public BlockEntityBell getOrCreateBlockEntity() {
        BlockEntity blockEntity = this.getLevel().getBlockEntity(this);
        if (!(blockEntity instanceof BlockEntityBell)) {
            blockEntity = this.createBlockEntity();
        }
        return (BlockEntityBell) blockEntity;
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
        this.setDamage(this.getDamage() & (DATA_MASK ^ 0b11) | face.getHorizontalIndex());
    }

    public int getAttachmentType() {
        return (this.getDamage() & 0b1100) >> 2 & 0b11;
    }

    public void setAttachmentType(int attachmentType) {
        attachmentType = attachmentType & 0b11;
        this.setDamage(getDamage() & (DATA_MASK ^ 0b1100) | (attachmentType << 2));
    }

    public boolean isToggled() {
        return (this.getDamage() & 0b010000) == 0b010000;
    }

    public void setToggled(boolean toggled) {
        this.setDamage(this.getDamage() & (DATA_MASK ^ 0b010000) | (toggled? 0b010000 : 0b000000));
    }

    @Override
    public Item toItem() {
        return new ItemBlock(new BlockBell());
    }

    @Override
    public WaterloggingType getWaterloggingType() {
        return WaterloggingType.WHEN_PLACED_IN_WATER;
    }

    @Override
    public int getToolType() {
        return ItemTool.TYPE_PICKAXE;
    }

    @Override
    public boolean canHarvestWithHand() {
        return false;
    }

    @Override
    public double getHardness() {
        return 1;
    }

    @Override
    public double getResistance() {
        return 25;
    }

    @Override
    public int getToolTier() {
        return ItemTool.TIER_WOODEN;
    }

    @Override
    public BlockColor getColor() {
        return BlockColor.GOLD_BLOCK_COLOR;
    }
}