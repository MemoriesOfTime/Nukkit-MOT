package cn.nukkit.block;

import cn.nukkit.Player;
import cn.nukkit.event.level.StructureGrowEvent;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemDye;
import cn.nukkit.level.Level;
import cn.nukkit.level.generator.object.mushroom.HugeFungus;
import cn.nukkit.level.particle.BoneMealParticle;
import cn.nukkit.math.BlockFace;
import org.jetbrains.annotations.NotNull;

import javax.annotation.Nullable;
import java.util.concurrent.ThreadLocalRandom;

public abstract class BlockFungus extends BlockFlowable {

    protected BlockFungus() {
        super(0);
    }

    @Override
    public boolean place(@NotNull Item item, @NotNull Block block, @NotNull Block target, @NotNull BlockFace face, double fx, double fy, double fz, Player player) {
        if (!isValidSupport(down())) {
            return false;
        }
        return super.place(item, block, target, face, fx, fy, fz, player);
    }

    @Override
    public int onUpdate(int type) {
        if (type == Level.BLOCK_UPDATE_NORMAL && !isValidSupport(down())) {
            level.useBreakOn(this);
            return type;
        }

        return 0;
    }

    @Override
    public boolean onActivate(Item item, Player player) {
        if (item.isNull() || item.getId() != Item.DYE || item.getDamage() != ItemDye.BONE_MEAL || !isCurrentFungus()) {
            return false;
        }

        Block support = down();
        boolean growable = canGrow(support);
        // 玩家可以对能存活但不能长大的小菌使用骨粉。
        // Players can fertilize a fungus even where it can only survive.
        if (!growable && (player == null || !isValidSupport(support))) {
            return false;
        }

        level.addParticle(new BoneMealParticle(this));
        boolean creative = player != null && player.isCreative();
        if (player != null && !creative) {
            item.count--;
        }

        if (growable && (creative || ThreadLocalRandom.current().nextFloat() < 0.4f)) {
            grow(player);
        }
        return true;
    }

    private boolean isCurrentFungus() {
        if (!isValid() || y <= level.getMinBlockY() || y > level.getMaxBlockY()) {
            return false;
        }
        var chunk = level.getChunkIfLoaded(getChunkX(), getChunkZ());
        return chunk != null && chunk.isGenerated() && getLevelBlock().getId() == getId();
    }

    private boolean canGrow(Block support) {
        return y < level.getMaxBlockY() && canGrowOn(support);
    }

    protected abstract boolean canGrowOn(Block support);

    protected boolean isValidSupport(Block support) {
        return switch (support.getId()) {
            case CRIMSON_NYLIUM, WARPED_NYLIUM, SOUL_SOIL -> true;
            default -> BlockBush.isSupportValid(support);
        };
    }

    @Override
    public boolean canBeActivated() {
        return true;
    }

    public boolean grow(@Nullable Player cause) {
        if (!isCurrentFungus() || !canGrow(down())) {
            return false;
        }

        var blocks = HugeFungus.generate(this, ThreadLocalRandom.current());
        if (blocks.isEmpty()) {
            return false;
        }
        StructureGrowEvent event = new StructureGrowEvent(this, blocks);
        event.call();
        if (event.isCancelled() || !isCurrentFungus() || !canGrow(down())) {
            return false;
        }

        boolean changed = false;
        for (Block block : event.getBlockList()) {
            changed |= placeGrowthBlock(block);
        }
        return changed;
    }

    private boolean placeGrowthBlock(Block block) {
        var chunk = level.getChunkIfLoaded(block.getChunkX(), block.getChunkZ());
        if (chunk == null || !chunk.isGenerated()) return false;

        Block target = level.getBlock(block);
        if (block.equals(this)) {
            return target.getId() == getId() && level.setBlock(block, block);
        }
        if (!HugeFungus.canReplace(target, block.getId())) return false;
        if (!target.isAir() && !(target instanceof BlockLiquid) && !target.down().isAir()) {
            level.useBreakOn(target);
        }
        return level.setBlock(block, block);
    }
}
