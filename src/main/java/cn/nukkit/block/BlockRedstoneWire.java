package cn.nukkit.block;

import cn.nukkit.Player;
import cn.nukkit.event.block.BlockRedstoneEvent;
import cn.nukkit.event.redstone.RedstoneUpdateEvent;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemRedstone;
import cn.nukkit.level.Level;
import cn.nukkit.math.BlockFace;
import cn.nukkit.math.BlockFace.Plane;
import cn.nukkit.math.Vector3;
import cn.nukkit.utils.BlockColor;
import org.jetbrains.annotations.NotNull;

import java.util.EnumSet;

/**
 * @author Angelic47
 * Nukkit Project
 */
public class BlockRedstoneWire extends BlockFlowable {

    private boolean canProvidePower = true;
    private boolean scheduledDecay = false;

    private static final ThreadLocal<Integer> UPDATE_DEPTH = ThreadLocal.withInitial(() -> 0);
    private static final int MAX_UPDATE_DEPTH = 16;
    private static final BlockFace[] ALL_FACES = BlockFace.values();
    private static final BlockFace[] HORIZONTAL_FACES = {
            BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST
    };
    private static final BlockFace[] VERTICAL_FACES = {
            BlockFace.UP, BlockFace.DOWN
    };
    /**
     * 16-state horizontal output mask LUT indexed by connected horizontal neighbor bitmask
     * (bits 0..3 = {@link BlockFace#getHorizontalIndex()}: SOUTH=0, WEST=1, NORTH=2, EAST=3).
     */
    private static final byte[] POWER_OUTPUT_MASK = {
            0b1111, // 0000: dot
            0b0101, // 0001: SOUTH -> SOUTH | NORTH
            0b1010, // 0010: WEST  -> WEST  | EAST
            0b0011, // 0011: SOUTH | WEST
            0b0101, // 0100: NORTH -> NORTH | SOUTH
            0b0101, // 0101: NORTH | SOUTH
            0b0110, // 0110: NORTH | WEST
            0b0111, // 0111: NORTH | WEST | SOUTH
            0b1010, // 1000: EAST  -> EAST  | WEST
            0b1001, // 1001: EAST  | SOUTH
            0b1010, // 1010: EAST  | WEST
            0b1011, // 1011: EAST  | WEST  | SOUTH
            0b1100, // 1100: EAST  | NORTH
            0b1101, // 1101: EAST  | NORTH | SOUTH
            0b1110, // 1110: EAST  | NORTH | WEST
            0b1111  // 1111: all 4
    };

    public BlockRedstoneWire() {
        this(0);
    }

    public BlockRedstoneWire(int meta) {
        super(meta);
    }

    @Override
    public String getName() {
        return "Redstone Wire";
    }

    @Override
    public int getId() {
        return REDSTONE_WIRE;
    }

    @Override
    public boolean place(@NotNull Item item, @NotNull Block block, @NotNull Block target, @NotNull BlockFace face, double fx, double fy, double fz, Player player) {
        if (!canBePlacedOn(block.down())) {
            return false;
        }

        this.getLevel().setBlock(block, this, true, false);
        this.calculateCurrentChanges(true, true);
        Vector3 pos = getLocation();

        for (BlockFace blockFace : VERTICAL_FACES) {
            this.level.updateAroundRedstone(pos.getSide(blockFace), blockFace.getOpposite());
        }

        for (BlockFace blockFace : VERTICAL_FACES) {
            this.updateAround(pos.getSide(blockFace), blockFace.getOpposite());
        }

        for (BlockFace blockFace : HORIZONTAL_FACES) {
            Vector3 v = pos.getSide(blockFace);

            if (this.level.getBlock(v).isNormalBlock()) {
                this.updateAround(v.up(), BlockFace.DOWN);
            } else {
                this.updateAround(v.down(), BlockFace.UP);
            }
        }
        return true;
    }

    private void updateAround(Vector3 pos, BlockFace face) {
        if (this.level.getBlock(pos).getId() == Block.REDSTONE_WIRE) {
            this.level.updateAroundRedstone(pos, face);

            for (BlockFace side : ALL_FACES) {
                this.level.updateAroundRedstone(pos.getSide(side), side.getOpposite());
            }
        }
    }

    private void calculateCurrentChanges(boolean force, boolean stillExists) {
        if (UPDATE_DEPTH.get() >= MAX_UPDATE_DEPTH) {
            // Keep the stack bound without losing this cell's recomputation.
            if (stillExists && !this.level.isUpdateScheduled(this, this)) {
                this.level.scheduleUpdate(this, this, 1);
            }
            return;
        }
        UPDATE_DEPTH.set(UPDATE_DEPTH.get() + 1);
        try {
            Vector3 pos = this.getLocation();

            int meta = this.getDamage();
            int maxStrength = meta;
            this.canProvidePower = false;
            int power = this.getIndirectPower();

            this.canProvidePower = true;

            if (power > 0 && power > maxStrength - 1) {
                maxStrength = power;
            }

            int strength = 0;

            for (BlockFace face : HORIZONTAL_FACES) {
                Vector3 v = pos.getSide(face);

                if (v.getX() == this.getX() && v.getZ() == this.getZ()) {
                    continue;
                }

                strength = this.getMaxCurrentStrength(v, strength);

                boolean vNormal = this.level.getBlock(v).isNormalBlock();

                if (vNormal && !this.level.getBlock(pos.up()).isNormalBlock()) {
                    strength = this.getMaxCurrentStrength(v.up(), strength);
                } else if (!vNormal) {
                    strength = this.getMaxCurrentStrength(v.down(), strength);
                }
            }

            if (strength > maxStrength) {
                maxStrength = strength - 1;
            } else if (maxStrength > 0) {
                --maxStrength;
            } else {
                maxStrength = 0;
            }

            if (power > maxStrength - 1) {
                maxStrength = power;
            } else if (power < maxStrength && strength <= maxStrength) {
                maxStrength = Math.max(power, strength - 1);
            }

            if (meta != maxStrength) {
                if (stillExists) {
                    if (BlockRedstoneEvent.getHandlers().getRegisteredListeners().length != 0) {
                        this.level.getServer().getPluginManager().callEvent(new BlockRedstoneEvent(this, meta, maxStrength));
                    }
                    this.setDamage(maxStrength);
                    this.level.setBlock(this, this, false, false);
                }

                this.level.updateAroundRedstone(this, null);
                for (BlockFace face : ALL_FACES) {
                    this.level.updateAroundRedstone(pos.getSide(face), face.getOpposite());
                }

                if (maxStrength > 0) {
                    if (!scheduledDecay) {
                        this.level.scheduleUpdate(this, this, 2);
                        scheduledDecay = true;
                    }
                } else {
                    scheduledDecay = false;
                }
            } else if (force) {
                for (BlockFace face : ALL_FACES) {
                    this.level.updateAroundRedstone(pos.getSide(face), face.getOpposite());
                }
            }
        } finally {
            UPDATE_DEPTH.set(UPDATE_DEPTH.get() - 1);
        }
    }

    private int getMaxCurrentStrength(Vector3 pos, int maxStrength) {
        if (this.level.getBlockIdAt(pos.getFloorX(), pos.getFloorY(), pos.getFloorZ()) != REDSTONE_WIRE) {
            return maxStrength;
        } else {
            int strength = this.level.getBlockDataAt(pos.getFloorX(), pos.getFloorY(), pos.getFloorZ());
            return Math.max(strength, maxStrength);
        }
    }

    @Override
    public boolean onBreak(Item item) {
        this.getLevel().setBlock(this, Block.get(BlockID.AIR), true, true);

        Vector3 pos = getLocation();

        this.calculateCurrentChanges(false, false);

        for (BlockFace blockFace : ALL_FACES) {
            this.level.updateAroundRedstone(pos.getSide(blockFace), null);
        }

        for (BlockFace blockFace : HORIZONTAL_FACES) {
            Vector3 v = pos.getSide(blockFace);

            if (this.level.getBlock(v).isNormalBlock()) {
                this.updateAround(v.up(), BlockFace.DOWN);
            } else {
                this.updateAround(v.down(), BlockFace.UP);
            }
        }
        return true;
    }

    @Override
    public Item toItem() {
        return new ItemRedstone();
    }

    @Override
    public BlockColor getColor() {
        return BlockColor.AIR_BLOCK_COLOR;
    }

    @Override
    public int onUpdate(int type) {
        if (type == Level.BLOCK_UPDATE_SCHEDULED) {
            scheduledDecay = false;
            this.calculateCurrentChanges(false, true);
            return type;
        }

        if (type != Level.BLOCK_UPDATE_NORMAL && type != Level.BLOCK_UPDATE_REDSTONE) {
            return 0;
        }

        if (type == Level.BLOCK_UPDATE_NORMAL && !this.canBePlacedOn(this.down())) {
            this.getLevel().useBreakOn(this);
            return Level.BLOCK_UPDATE_NORMAL;
        }

        // This event has its own handler list, separate from BlockUpdateEvent.
        if (RedstoneUpdateEvent.getHandlers().getRegisteredListeners().length != 0) {
            RedstoneUpdateEvent ev = new RedstoneUpdateEvent(this);
            getLevel().getServer().getPluginManager().callEvent(ev);
            if (ev.isCancelled()) {
                return 0;
            }
        }

        this.calculateCurrentChanges(false, true);

        return Level.BLOCK_UPDATE_REDSTONE;
    }

    public boolean canBePlacedOn(Vector3 pos) {
        return this.canBePlacedOn(this.level.getBlock(pos));
    }

    public boolean canBePlacedOn(Block support) {
        return support.isSolid(BlockFace.UP);
    }

    @Override
    public int getStrongPower(BlockFace side) {
        return !this.canProvidePower ? 0 : getWeakPower(side);
    }

    @Override
    public int getWeakPower(BlockFace side) {
        if (!this.canProvidePower) {
            return 0;
        }
        int power = this.getDamage();
        if (power == 0) {
            return 0;
        }
        if (side == BlockFace.UP) {
            return power;
        }
        int connectedMask = 0;
        for (BlockFace face : HORIZONTAL_FACES) {
            if (this.isPowerSourceAt(face)) {
                connectedMask |= (1 << face.getHorizontalIndex());
            }
        }
        if (!side.getAxis().isHorizontal()) {
            return 0;
        }
        int outputBit = 1 << (side.getHorizontalIndex() ^ 2);
        return (POWER_OUTPUT_MASK[connectedMask] & outputBit) != 0 ? power : 0;
    }

    private boolean isPowerSourceAt(BlockFace side) {
        Vector3 pos = getLocation();
        Vector3 v = pos.getSide(side);
        Block block = this.level.getBlock(v);
        boolean flag = block.isNormalBlock();
        boolean flag1 = flag && this.level.getBlock(pos.up()).isNormalBlock();
        return !flag1 && flag && canConnectUpwardsTo(this.level, v.up()) || (canConnectTo(block, side) || !flag && canConnectUpwardsTo(block.down()));
    }

    protected static boolean canConnectUpwardsTo(Level level, Vector3 pos) {
        return canConnectUpwardsTo(level.getBlock(pos));
    }

    protected static boolean canConnectUpwardsTo(Block block) {
        return canConnectTo(block, null);
    }

    protected static boolean canConnectTo(Block block, BlockFace side) {
        if (block.getId() == Block.REDSTONE_WIRE) {
            return true;
        } else if (BlockRedstoneDiode.isDiode(block)) {
            BlockFace face = ((BlockRedstoneDiode) block).getFacing();
            return face == side || face.getOpposite() == side;
        } else {
            return block.isPowerSource() && side != null;
        }
    }

    @Override
    public boolean isPowerSource() {
        return this.canProvidePower;
    }

    private int getIndirectPower() {
        int power = 0;
        Vector3 pos = getLocation();

        for (BlockFace face : ALL_FACES) {
            int blockPower = this.getIndirectPower(pos.getSide(face), face);

            if (blockPower >= 15) {
                return 15;
            }

            if (blockPower > power) {
                power = blockPower;
            }
        }

        return power;
    }

    private int getIndirectPower(Vector3 pos, BlockFace face) {
        Block block = this.level.getBlock(pos);
        if (block.getId() == Block.REDSTONE_WIRE) {
            return 0;
        }
        if (block.isNormalBlock()) {
            int power = 0;
            for (BlockFace side : ALL_FACES) {
                power = Math.max(power, getStrongPower(pos.getSide(side), side));
                if (power >= 15) {
                    return power;
                }
            }
            return power;
        }
        return block.getWeakPower(face);
    }

    private int getStrongPower(Vector3 pos, BlockFace direction) {
        Block block = this.level.getBlock(pos);

        if (block.getId() == Block.REDSTONE_WIRE) {
            return 0;
        }

        return block.getStrongPower(direction);
    }
}
