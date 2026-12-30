package cn.nukkit.block;

import cn.nukkit.Player;
import cn.nukkit.block.util.RedstoneToggleHelper;
import cn.nukkit.event.block.BlockRedstoneEvent;
import cn.nukkit.event.block.DoorToggleEvent;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemBlock;
import cn.nukkit.item.ItemTool;
import cn.nukkit.level.Level;
import cn.nukkit.level.vibration.VibrationEvent;
import cn.nukkit.level.vibration.VibrationType;
import cn.nukkit.math.AxisAlignedBB;
import cn.nukkit.math.BlockFace;
import cn.nukkit.math.SimpleAxisAlignedBB;
import cn.nukkit.network.protocol.LevelEventPacket;
import cn.nukkit.utils.BlockColor;
import cn.nukkit.utils.Faceable;
import org.jetbrains.annotations.NotNull;

public class BlockTrapdoor extends BlockTransparentMeta implements Faceable {
    public static final double CLIENT_THICKNESS = 0.1825;
    public static final int DIRECTION_MASK = 0b11;
    public static final int TRAPDOOR_TOP_BIT = 0x04;
    public static final int TRAPDOOR_OPEN_BIT = 0x08;
    private static final AxisAlignedBB[] boundingBoxDamage = new AxisAlignedBB[16];

    static {
        for (int damage = 0; damage < 16; damage++) {
            boolean open = (damage & TRAPDOOR_OPEN_BIT) != 0;
            // 竖起时按客户端的侧面厚度计算，平放时保留旧版落脚和破坏回滚所用的高度。
            // Match the upright panel's inner face. Flat panels keep the legacy landing and break rollback height.
            double f = open ? CLIENT_THICKNESS : 0.1875;
            if (open) {
                boundingBoxDamage[damage] = switch (damage & DIRECTION_MASK) {
                    case 0 -> new SimpleAxisAlignedBB(0, 0, 0, f, 1, 1);
                    case 1 -> new SimpleAxisAlignedBB(1 - f, 0, 0, 1, 1, 1);
                    case 2 -> new SimpleAxisAlignedBB(0, 0, 0, 1, 1, f);
                    default -> new SimpleAxisAlignedBB(0, 0, 1 - f, 1, 1, 1);
                };
            } else if ((damage & TRAPDOOR_TOP_BIT) != 0) {
                boundingBoxDamage[damage] = new SimpleAxisAlignedBB(0, 1 - f, 0, 1, 1, 1);
            } else {
                boundingBoxDamage[damage] = new SimpleAxisAlignedBB(0, 0, 0, 1, f, 1);
            }
        }
    }

    public BlockTrapdoor() {
        this(0);
    }

    public BlockTrapdoor(int meta) {
        super(meta);
    }

    @Override
    public int onUpdate(int type) {
        if (type == Level.BLOCK_UPDATE_REDSTONE) {
            // 玩家手动操作过的活板门不被红石强制对齐 (issue #782)
            boolean powered = RedstoneToggleHelper.isPowered(level, this);
            boolean manualOverride = RedstoneToggleHelper.isManualOverride(level, this.getFloorX(), this.getFloorY(), this.getFloorZ());
            if ((!this.isOpen() && powered || this.isOpen() && !powered) && !manualOverride) {
                level.getServer().getPluginManager().callEvent(new BlockRedstoneEvent(this, this.isOpen() ? 15 : 0, this.isOpen() ? 0 : 15));
                this.setDamage(this.getDamage() ^ TRAPDOOR_OPEN_BIT);
                level.setBlock(this, this, true);
                level.addLevelEvent(this.add(0.5, 0.5, 0.5), LevelEventPacket.EVENT_SOUND_DOOR);
                return type;
            } else if (manualOverride && powered == this.isOpen()) {
                RedstoneToggleHelper.setManualOverride(level, this.getFloorX(), this.getFloorY(), this.getFloorZ(), false);
            }
        }

        return 0;
    }

    @Override
    public boolean onBreak(Item item) {
        RedstoneToggleHelper.setManualOverride(level, this.getFloorX(), this.getFloorY(), this.getFloorZ(), false);
        return super.onBreak(item);
    }

    @Override
    public double getHardness() {
        return 3;
    }

    @Override
    public double getResistance() {
        return 15;
    }

    @Override
    public int getToolType() {
        return ItemTool.TYPE_AXE;
    }

    @Override
    public boolean isSolid() {
        return false;
    }

    @Override
    public boolean canBeActivated() {
        return true;
    }

    @Override
    public String getName() {
        return "Oak Trapdoor";
    }

    @Override
    public int getId() {
        return TRAPDOOR;
    }

    @Override
    public double getMinX() {
        return x + this.getRelativeBoundingBox().getMinX();
    }

    @Override
    public double getMinY() {
        return y + this.getRelativeBoundingBox().getMinY();
    }

    @Override
    public double getMinZ() {
        return z + this.getRelativeBoundingBox().getMinZ();
    }

    @Override
    public double getMaxX() {
        return x + this.getRelativeBoundingBox().getMaxX();
    }

    @Override
    public double getMaxY() {
        return y + this.getRelativeBoundingBox().getMaxY();
    }

    @Override
    public double getMaxZ() {
        return z + this.getRelativeBoundingBox().getMaxZ();
    }

    @Override
    public boolean place(@NotNull Item item, @NotNull Block block, @NotNull Block target, @NotNull BlockFace face, double fx, double fy, double fz, Player player) {
        BlockFace facing;
        boolean top;
        int meta = 0;

        if (face.getAxis().isHorizontal() || player == null) {
            facing = face;
            top = fy > 0.5;
        } else {
            facing = player.getDirection().getOpposite();
            top = face != BlockFace.UP;
        }

        int faceBit = facing.getReversedHorizontalIndex();
        meta |= faceBit;

        if (top) {
            meta |= TRAPDOOR_TOP_BIT;
        }
        this.setDamage(meta);
        this.getLevel().setBlock(block, this, true, true);
        return true;
    }

    @Override
    public Item toItem() {
        return new ItemBlock(this, 0);
    }

    @Override
    public boolean onActivate(Item item, Player player) {
        if (this.toggle(player)) {
            level.addLevelEvent(this.add(0.5, 0.5, 0.5), LevelEventPacket.EVENT_SOUND_DOOR);
            return true;
        }
        return false;
    }

    public boolean toggle(Player player) {
        DoorToggleEvent ev = new DoorToggleEvent(this, player);
        this.getLevel().getServer().getPluginManager().callEvent(ev);
        if (ev.isCancelled()) {
            return false;
        }
        this.setDamage(this.getDamage() ^ TRAPDOOR_OPEN_BIT);
        this.getLevel().setBlock(this, this, true);
        // 玩家手动 toggle 时记录 override，避免红石随后把它"对齐"回去 (issue #782)
        if (player != null) {
            boolean powered = RedstoneToggleHelper.isPowered(level, this);
            boolean open = this.isOpen();
            RedstoneToggleHelper.setManualOverride(level, this.getFloorX(), this.getFloorY(), this.getFloorZ(), powered != open);
        }
        this.level.getVibrationManager().callVibrationEvent(new VibrationEvent(player != null ? player : this, this.add(0.5, 0.5, 0.5), this.isOpen() ? VibrationType.BLOCK_OPEN : VibrationType.BLOCK_CLOSE));
        return true;
    }

    public boolean isOpen() {
        return (this.getDamage() & TRAPDOOR_OPEN_BIT) == TRAPDOOR_OPEN_BIT;
    }

    public boolean isTop() {
        return (this.getDamage() & TRAPDOOR_TOP_BIT) == TRAPDOOR_TOP_BIT;
    }

    @Override
    public BlockFace getBlockFace() {
        return BlockFace.fromReversedHorizontalIndex(this.getDamage() & DIRECTION_MASK);
    }

    @Override
    public WaterloggingType getWaterloggingType() {
        return WaterloggingType.WHEN_PLACED_IN_WATER;
    }

    @Override
    public BlockColor getColor() {
        return BlockColor.WOOD_BLOCK_COLOR;
    }

    private AxisAlignedBB getRelativeBoundingBox() {
        return boundingBoxDamage[this.getDamage() >= boundingBoxDamage.length ? 0 : this.getDamage()];
    }
}
