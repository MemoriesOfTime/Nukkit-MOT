package cn.nukkit.block;

import cn.nukkit.Player;
import cn.nukkit.Server;
import cn.nukkit.block.custom.properties.BlockProperties;
import cn.nukkit.block.custom.properties.IntBlockProperty;
import cn.nukkit.block.properties.BlockPropertiesHelper;
import cn.nukkit.event.block.BlockGrowEvent;
import cn.nukkit.item.Item;
import cn.nukkit.level.Level;
import cn.nukkit.level.particle.BoneMealParticle;
import cn.nukkit.math.BlockFace;
import cn.nukkit.utils.BlockColor;
import cn.nukkit.utils.Utils;
import org.jetbrains.annotations.NotNull;

/**
 * @author MagicDroidX
 * Nukkit Project
 */
public abstract class BlockCrops extends BlockFlowable implements BlockPropertiesHelper {

    protected static final IntBlockProperty GROWTH = new IntBlockProperty("growth", false, 7, 0);

    protected static final BlockProperties PROPERTIES = new BlockProperties(GROWTH);

    public static final int MINIMUM_LIGHT_LEVEL = 9;

    protected BlockCrops(int meta) {
        super(meta);
    }

    @Override
    public boolean canBeActivated() {
        return true;
    }

    @Override
    public BlockProperties getBlockProperties() {
        return PROPERTIES;
    }

    @Override
    public boolean place(@NotNull Item item, @NotNull Block block, @NotNull Block target, @NotNull BlockFace face, double fx, double fy, double fz, Player player) {
        if (block.down().getId() == FARMLAND) {
            this.getLevel().setBlock(block, this, true, true);
            return true;
        }
        return false;
    }

    @Override
    public boolean onActivate(Item item, Player player) {
        // Bone meal
        if (item.getId() == Item.DYE && item.getDamage() == 0x0f) {
            if (this.getPropertyValue(GROWTH) < 7) {
                BlockCrops block = (BlockCrops) this.clone();

                int newGrowth = block.getPropertyValue(GROWTH) + Utils.random.nextInt(3) + 2;
                block.setPropertyValue(GROWTH, Math.min(newGrowth, GROWTH.getMaxValue()));

                BlockGrowEvent ev = new BlockGrowEvent(this, block);
                Server.getInstance().getPluginManager().callEvent(ev);

                if (ev.isCancelled()) {
                    return false;
                }

                this.getLevel().setBlock(this, ev.getNewState(), false, true);

                this.level.addParticle(new BoneMealParticle(this));

                if (player != null && !player.isCreative()) {
                    item.count--;
                }
            }

            return true;
        }

        return false;
    }

    public boolean growOneStage() {
        int growth = getPropertyValue(GROWTH);
        if (growth >= GROWTH.getMaxValue()) {
            return false;
        }
        BlockCrops next = (BlockCrops) clone();
        next.setPropertyValue(GROWTH, growth + 1);
        BlockGrowEvent event = new BlockGrowEvent(this, next);
        Server.getInstance().getPluginManager().callEvent(event);
        return !event.isCancelled() && level.setBlock(this, event.getNewState(), false, true);
    }

    @Override
    public int onUpdate(int type) {
        if (type == Level.BLOCK_UPDATE_NORMAL) {
            if (this.down().getId() != FARMLAND) {
                this.getLevel().useBreakOn(this);
                return Level.BLOCK_UPDATE_NORMAL;
            }
        } else if (type == Level.BLOCK_UPDATE_RANDOM) {
            if (Utils.random.nextInt(2) == 1) {
                int growth = this.getPropertyValue(GROWTH);
                if (growth < 7) {

                    Class<?> cropType = this.getClass();
                    if (cropType == BlockWheat.class || cropType == BlockCarrot.class || cropType == BlockPotato.class) {
                        this.setPropertyValue(GROWTH, growth + 1);
                    } else {
                        this.setPropertyValue(GROWTH, this.getPropertyValue(GROWTH) + 1);
                    }

                    BlockCrops block = (BlockCrops) this.clone();
                    BlockGrowEvent ev = new BlockGrowEvent(this, block);
                    Server.getInstance().getPluginManager().callEvent(ev);

                    if (!ev.isCancelled()) {
                        this.getLevel().setBlock(this, ev.getNewState(), false, true);
                    } else {
                        return Level.BLOCK_UPDATE_RANDOM;
                    }
                }
            } else {
                return Level.BLOCK_UPDATE_RANDOM;
            }
        }

        return 0;
    }

    @Override
    public BlockColor getColor() {
        return BlockColor.FOLIAGE_BLOCK_COLOR;
    }
}
