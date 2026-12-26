package cn.nukkit.block;

import cn.nukkit.Player;
import cn.nukkit.Server;
import cn.nukkit.blockentity.BlockEntity;
import cn.nukkit.blockentity.BlockEntityBed;
import cn.nukkit.entity.Entity;
import cn.nukkit.event.block.BlockExplosionPrimeEvent;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemBed;
import cn.nukkit.lang.TranslationContainer;
import cn.nukkit.level.Explosion;
import cn.nukkit.level.GameRule;
import cn.nukkit.level.Level;
import cn.nukkit.level.Position;
import cn.nukkit.level.particle.DestroyBlockParticle;
import cn.nukkit.math.AxisAlignedBB;
import cn.nukkit.math.BlockFace;
import cn.nukkit.math.SimpleAxisAlignedBB;
import cn.nukkit.math.Vector3;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.plugin.InternalPlugin;
import cn.nukkit.utils.*;
import org.jetbrains.annotations.NotNull;

/**
 * @author MagicDroidX
 * Nukkit Project
 */
public class BlockBed extends BlockTransparentMeta implements Faceable, BlockEntityHolder<BlockEntityBed> {

    public BlockBed() {
        this(0);
    }

    public BlockBed(int meta) {
        super(meta);
    }

    @Override
    public int getId() {
        return BED_BLOCK;
    }

    @NotNull
    @Override
    public Class<? extends BlockEntityBed> getBlockEntityClass() {
        return BlockEntityBed.class;
    }

    @NotNull
    @Override
    public String getBlockEntityType() {
        return BlockEntity.BED;
    }

    @Override
    public boolean canBeActivated() {
        return true;
    }

    @Override
    public double getHardness() {
        return 0.2;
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
    public String getName() {
        return this.getDyeColor().getName() + " Bed Block";
    }

    @Override
    protected AxisAlignedBB recalculateBoundingBox() {
        return new SimpleAxisAlignedBB(
                this.x,
                this.y,
                this.z,
                this.x + 1,
                this.y + 0.5625,
                this.z + 1
        );
    }

    @Override
    public WaterloggingType getWaterloggingType() {
        return WaterloggingType.WHEN_PLACED_IN_WATER;
    }

    @Override
    public boolean onActivate(Item item) {
        return this.onActivate(item, null);
    }

    @Override
    public boolean onActivate(Item item, Player player) {
        if (this.level.getDimension() != Level.DIMENSION_OVERWORLD) {
            if (this.level.getGameRules().getBoolean(GameRule.RESPAWN_BLOCKS_EXPLODE)) {
                BlockExplosionPrimeEvent event = new BlockExplosionPrimeEvent(this, player, 5);
                event.setFireChance(0.3333);
                this.level.getServer().getPluginManager().callEvent(event);
                if (event.isCancelled()) {
                    return true;
                }
                if (this.getLevel().setBlock(this, Block.get(BlockID.AIR), true, true)) {
                    this.level.addParticle(new DestroyBlockParticle(this.add(0.5, 0.5, 0.5), this));
                }

                Explosion explosion = new Explosion(this.add(0.5, 0, 0.5), event.getForce(), this);
                explosion.setFireSpawnChance(event.getFireChance());
                if (event.isBlockBreaking()) {
                    explosion.explodeA();
                }
                explosion.explodeB();
            }
            return true;
        }

        Block blockNorth = this.north();
        Block blockSouth = this.south();
        Block blockEast = this.east();
        Block blockWest = this.west();

        Block b;
        if (this.isHeadPiece()) {
            b = this;
        } else {
            if (blockNorth.getId() == BED_BLOCK && (blockNorth.getDamage() & 0x08) == 0x08) {
                b = blockNorth;
            } else if (blockSouth.getId() == BED_BLOCK && (blockSouth.getDamage() & 0x08) == 0x08) {
                b = blockSouth;
            } else if (blockEast.getId() == BED_BLOCK && (blockEast.getDamage() & 0x08) == 0x08) {
                b = blockEast;
            } else if (blockWest.getId() == BED_BLOCK && (blockWest.getDamage() & 0x08) == 0x08) {
                b = blockWest;
            } else {
                if (player != null) {
                    player.sendTranslation("§7%tile.bed.notValid");
                }

                return true;
            }
        }

        int time = this.getLevel().getTime() % Level.TIME_FULL;
        boolean isNight = (time >= Level.TIME_NIGHT && time < Level.TIME_SUNRISE);

        if (player != null && !isNight && !this.getLevel().isThundering()) {
            Position spawn = Position.fromObject(b.add(0.5, 0.5, 0.5), player.getLevel());
            if (!player.getSpawn().equals(spawn)) {
                player.setSpawnBlock(this);
            }
            player.sendMessage(new TranslationContainer(TextFormat.GRAY + "%tile.bed.respawnSet"));
            player.sendTranslation("§7%tile.bed.noSleep");
            return true;
        }

        if (player != null) {
            if (player.distanceSquared(this) > 36) {
                player.sendTranslation("§7%tile.bed.tooFar");
                return true;
            }

            if (!player.isCreative()) {
                BlockFace secondPart = this.getBlockFace().getOpposite();
                AxisAlignedBB checkArea = new SimpleAxisAlignedBB(b.x - 8, b.y - 6.5, b.z - 8, b.x + 9, b.y + 5.5, b.z + 9).addCoord(secondPart.getXOffset(), 0, secondPart.getZOffset());

                for (Entity entity : this.getLevel().getCollidingEntities(checkArea)) {
                    if (!entity.isClosed() && Utils.monstersList.contains(entity.getNetworkId())) {
                        player.sendTranslation("§7%tile.bed.notSafe");
                        return true;
                    }
                }
            }

            if (!player.sleepOn(b)) {
                player.sendTranslation("§7%tile.bed.occupied");
            }
        }

        return true;
    }

    @Override
    public boolean place(@NotNull Item item, @NotNull Block block, @NotNull Block target, @NotNull BlockFace face, double fx, double fy, double fz, Player player) {
        Block down = this.down();
        if (!down.isTransparent() || down instanceof BlockSlab) {
            Block next = this.getSide(player.getHorizontalFacing());
            Block downNext = next.down();

            if (next.canBeReplaced() && (!downNext.isTransparent() || downNext instanceof BlockSlab)) {
                if (this.getLevel().isDenyProtected(next, player)) {
                    return false;
                }
                int meta = player.getDirection().getHorizontalIndex();

                this.getLevel().setBlock(block, Block.get(BED_BLOCK, meta), true, true);
                this.getLevel().setBlock(next, Block.get(BED_BLOCK, meta | 0x08), true, true);

                // HACK: Make bed color to update for the player
                Server.getInstance().getScheduler().scheduleDelayedTask(InternalPlugin.INSTANCE, () -> {
                    createBlockEntity(this, item.getDamage());
                    createBlockEntity(next, item.getDamage());
                }, 2);
                return true;
            }
        }

        return false;
    }

    @Override
    public boolean onBreak(Item item) {
        Block blockNorth = this.north();
        Block blockSouth = this.south();
        Block blockEast = this.east();
        Block blockWest = this.west();

        Block secondPart = null;
        if (this.isHeadPiece()) { // Top part of the bed
            if (blockNorth.getId() == BED_BLOCK && (blockNorth.getDamage() & 0x08) != 0x08) { // Check if the block ID & meta are right
                secondPart = blockNorth;
            } else if (blockSouth.getId() == BED_BLOCK && (blockSouth.getDamage() & 0x08) != 0x08) {
                secondPart = blockSouth;
            } else if (blockEast.getId() == BED_BLOCK && (blockEast.getDamage() & 0x08) != 0x08) {
                secondPart = blockEast;
            } else if (blockWest.getId() == BED_BLOCK && (blockWest.getDamage() & 0x08) != 0x08) {
                secondPart = blockWest;
            }
        } else { // Bottom part of the bed
            if (blockNorth.getId() == BED_BLOCK && this.isHeadPiece(blockNorth)) {
                secondPart = blockNorth;
            } else if (blockSouth.getId() == BED_BLOCK && this.isHeadPiece(blockSouth)) {
                secondPart = blockSouth;
            } else if (blockEast.getId() == BED_BLOCK && this.isHeadPiece(blockEast)) {
                secondPart = blockEast;
            } else if (blockWest.getId() == BED_BLOCK && this.isHeadPiece(blockWest)) {
                secondPart = blockWest;
            }
        }

        if (secondPart != null) {
            this.getLevel().setBlock(secondPart, Block.get(BlockID.AIR), true, true);
        }

        this.getLevel().setBlock(this, Block.get(BlockID.AIR), true, false); // Don't update both parts to prevent duplication bug if there are two fallable blocks on top of the bed

        for (Entity entity : this.level.getNearbyEntities(new SimpleAxisAlignedBB(this, this).grow(2, 1, 2))) {
            if (!(entity instanceof Player player)) {
                continue;
            }

            if (player.getSleepingPos() == null) {
                continue;
            }
            if (!player.getSleepingPos().equals(this) && !player.getSleepingPos().equals(secondPart)) {
                continue;
            }
            player.stopSleep();
        }

        return true;
    }

    private void createBlockEntity(Vector3 pos, int color) {
        CompoundTag nbt = BlockEntity.getDefaultCompound(pos, BlockEntity.BED);
        nbt.putByte("color", color);

        BlockEntity.createBlockEntity(BlockEntity.BED, this.level.getChunk(pos.getFloorX() >> 4, pos.getFloorZ() >> 4), nbt);
    }

    @Override
    public Item toItem() {
        return new ItemBed(this.getDyeColor().getWoolData());
    }

    @Override
    public BlockColor getColor() {
        return this.getDyeColor().getColor();
    }

    public DyeColor getDyeColor() {
        if (this.level != null) {
            BlockEntity blockEntity = this.level.getBlockEntity(this);

            if (blockEntity instanceof BlockEntityBed) {
                return ((BlockEntityBed) blockEntity).getDyeColor();
            }
        }

        return DyeColor.WHITE;
    }

    @Override
    public BlockFace getBlockFace() {
        return BlockFace.fromHorizontalIndex(this.getDamage() & 0x7);
    }

    public boolean isHeadPiece() {
        return this.isHeadPiece(this);
    }

    protected boolean isHeadPiece(Block block) {
        return (block.getDamage() & 0x08) == 0x08;
    }

    public boolean isBedValid() {
        BlockFace dir = getBlockFace();
        Block head;
        Block foot;
        if (isHeadPiece()) {
            head = this;
            foot = getSide(dir.getOpposite());
        } else {
            head = getSide(dir);
            foot = this;
        }

        return head.getId() == foot.getId()
                && ((BlockBed) head).isHeadPiece() && ((BlockBed) head).getBlockFace().equals(dir)
                && !((BlockBed) foot).isHeadPiece() && ((BlockBed) foot).getBlockFace().equals(dir);
    }
}
