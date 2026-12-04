package cn.nukkit.block;

import cn.nukkit.Player;
import cn.nukkit.blockentity.BlockEntity;
import cn.nukkit.blockentity.BlockEntityItemFrame;
import cn.nukkit.event.block.ItemFrameUseEvent;
import cn.nukkit.event.player.PlayerInteractEvent;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemID;
import cn.nukkit.item.ItemItemFrame;
import cn.nukkit.level.Level;
import cn.nukkit.level.sound.ItemFrameItemAddedSound;
import cn.nukkit.level.sound.ItemFrameItemRotated;
import cn.nukkit.math.BlockFace;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.Tag;
import cn.nukkit.network.protocol.LevelEventPacket;
import cn.nukkit.utils.Faceable;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.concurrent.ThreadLocalRandom;

/**
 * Created by Pub4Game on 03.07.2016.
 */
public class BlockItemFrame extends BlockTransparentMeta implements Faceable, BlockEntityHolder<BlockEntityItemFrame> {

    protected final static int[] FACING = new int[]{8, 9, 3, 2, 1, 0};

    private final static int WALL_FACING_BITMASK = 0x3; //11
    private final static int HAS_MAP_BIT = 0x4; //100
    private final static int DOWN_FACE_META = 0x8;
    private final static int UP_FACE_META = 0x9;
    //private final static int HAS_PHOTO_BIT = 0x10; //10000

    public BlockItemFrame() {
        this(0);
    }

    public BlockItemFrame(int meta) {
        super(meta);
    }

    @Override
    public int getId() {
        return ITEM_FRAME_BLOCK;
    }

    @Override
    public String getName() {
        return "Item Frame";
    }

    @NotNull
    @Override
    public Class<? extends BlockEntityItemFrame> getBlockEntityClass() {
        return BlockEntityItemFrame.class;
    }

    @NotNull
    @Override
    public String getBlockEntityType() {
        return BlockEntity.ITEM_FRAME;
    }

    @Override
    public int onUpdate(int type) {
        if (type == Level.BLOCK_UPDATE_NORMAL) {
            if (!this.getSide(getFacing()).isSolid()) {
                this.level.useBreakOn(this);
                return type;
            }
        }

        return 0;
    }

    @Override
    public boolean canBeActivated() {
        return true;
    }

    @Override
    public WaterloggingType getWaterloggingType() {
        return WaterloggingType.WHEN_PLACED_IN_WATER;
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
    public int onTouch(@Nullable Player player, PlayerInteractEvent.Action action) {
        this.onUpdate(Level.BLOCK_UPDATE_TOUCH);
        if (player != null && action == PlayerInteractEvent.Action.LEFT_CLICK_BLOCK) {
            BlockEntity itemFrame = this.level.getBlockEntity(this);
            if (itemFrame instanceof BlockEntityItemFrame && ((BlockEntityItemFrame) itemFrame).dropItem(player)) {
                return 1;
            }
        }
        return 0;
    }

    @Override
    public boolean onActivate(Item item, Player player) {
        BlockEntity blockEntity = this.getLevel().getBlockEntity(this);
        if (!(blockEntity instanceof BlockEntityItemFrame itemFrame)) {
            return false;
        }
        Item frameItem = itemFrame.getItem();
        if (frameItem == null || frameItem.getId() == Item.AIR) {
            Item itemToFrame = item.clone();
            ItemFrameUseEvent event = new ItemFrameUseEvent(player, this, itemFrame, itemToFrame, ItemFrameUseEvent.Action.PUT);
            this.getLevel().getServer().getPluginManager().callEvent(event);
            if (event.isCancelled()) {
                return false;
            }
            if (player != null && player.isSurvival()) {
                item.setCount(item.getCount() - 1);
                player.getInventory().setItemInHand(item);
            }
            itemToFrame.setCount(1);
            itemFrame.setItem(itemToFrame);
            if (itemToFrame.getId() == ItemID.MAP) {
                setStoringMap(true);
                this.getLevel().setBlock(this, this, true);
            }
            this.getLevel().addSound(new ItemFrameItemAddedSound(this));
        } else {
            ItemFrameUseEvent event = new ItemFrameUseEvent(player, this, itemFrame, null, ItemFrameUseEvent.Action.ROTATION);
            this.getLevel().getServer().getPluginManager().callEvent(event);
            if (event.isCancelled()) {
                return false;
            }
            itemFrame.setItemRotation((itemFrame.getItemRotation() + 1) % 8);
            if (isStoringMap()) {
                setStoringMap(false);
                this.getLevel().setBlock(this, this, true);
            }
            this.getLevel().addSound(new ItemFrameItemRotated(this));
        }
        return true;
    }

    @Override
    public boolean place(@NotNull Item item, @NotNull Block block, @NotNull Block target, @NotNull BlockFace face, double fx, double fy, double fz, Player player) {
        if (target.isSolid() && (!block.isSolid() || block.canBeReplaced())) {
            this.setBlockFace(face);
            this.getLevel().setBlock(block, this, true, true);
            CompoundTag nbt = new CompoundTag()
                    .putString("id", BlockEntity.ITEM_FRAME)
                    .putInt("x", (int) block.x)
                    .putInt("y", (int) block.y)
                    .putInt("z", (int) block.z)
                    .putByte("ItemRotation", 0)
                    .putFloat("ItemDropChance", 1.0f);
            if (item.hasCustomBlockData()) {
                for (Tag aTag : item.getCustomBlockData().getAllTags()) {
                    nbt.put(aTag.getName(), aTag);
                }
            }
            BlockEntity.createBlockEntity(BlockEntity.ITEM_FRAME, this.getChunk(), nbt);
            this.getLevel().addLevelEvent(this, LevelEventPacket.EVENT_SOUND_ITEM_FRAME_PLACED);
            return true;
        }
        return false;
    }

    @Override
    public boolean onBreak(Item item) {
        this.getLevel().setBlock(this, Block.get(BlockID.AIR), true, true);
        this.getLevel().addLevelEvent(this, LevelEventPacket.EVENT_SOUND_ITEM_FRAME_REMOVED);
        return true;
    }

    @Override
    public Item[] getDrops(Item item) {
        BlockEntity blockEntity = this.getLevel().getBlockEntity(this);
        if (blockEntity instanceof BlockEntityItemFrame itemFrame && ThreadLocalRandom.current().nextFloat() <= itemFrame.getItemDropChance()) {
            Item frameItem = itemFrame.getItem();
            if (frameItem != null) {
                return new Item[]{
                        toItem(), frameItem.clone()
                };
            }
        }
        return new Item[]{
                toItem()
        };
    }

    @Override
    public Item toItem() {
        return new ItemItemFrame();
    }

    @Override
    public boolean canPassThrough() {
        return true;
    }

    @Override
    public boolean hasComparatorInputOverride() {
        return true;
    }

    @Override
    public int getComparatorInputOverride() {
        BlockEntity blockEntity = this.level.getBlockEntity(this);

        if (blockEntity instanceof BlockEntityItemFrame) {
            return ((BlockEntityItemFrame) blockEntity).getAnalogOutput();
        }

        return super.getComparatorInputOverride();
    }

    public BlockFace getFacing() {
        return switch (this.getFacingMeta()) {
            case 0 -> BlockFace.WEST;
            case 1 -> BlockFace.EAST;
            case 2 -> BlockFace.NORTH;
            case 3 -> BlockFace.SOUTH;
            case DOWN_FACE_META -> BlockFace.UP;
            case UP_FACE_META -> BlockFace.DOWN;
            default -> null;
        };
    }

    @Override
    public void setBlockFace(@NotNull BlockFace face) {
        this.setDamage(FACING[face.getIndex()]);
    }

    public boolean isStoringMap() {
        return this.getFacingMeta() <= 3 && (this.getDamage() & HAS_MAP_BIT) != 0;
    }

    public void setStoringMap(boolean map) {
        int facingMeta = this.getFacingMeta();
        if (facingMeta > 3) {
            this.setDamage(facingMeta);
            return;
        }
        this.setDamage(facingMeta | (map ? HAS_MAP_BIT : 0x0));
    }

    private int getFacingMeta() {
        int damage = this.getDamage();
        if (damage == DOWN_FACE_META || damage == (DOWN_FACE_META | HAS_MAP_BIT)) {
            return DOWN_FACE_META;
        }
        if (damage == UP_FACE_META || damage == (UP_FACE_META | HAS_MAP_BIT)) {
            return UP_FACE_META;
        }
        return damage & WALL_FACING_BITMASK;
    }

    @Override
    public double getHardness() {
        return 0.25;
    }

    @Override
    public BlockFace getBlockFace() {
        return this.getFacing().getOpposite();
    }

    @Override
    public boolean isSolid() {
        return false;
    }
}
