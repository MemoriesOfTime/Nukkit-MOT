package cn.nukkit.block;

import cn.nukkit.Player;
import cn.nukkit.event.block.BlockGrowEvent;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemBlock;
import cn.nukkit.level.Level;
import cn.nukkit.level.particle.BoneMealParticle;
import cn.nukkit.math.BlockFace;
import cn.nukkit.utils.BlockColor;
import org.jetbrains.annotations.NotNull;

import java.util.concurrent.ThreadLocalRandom;

/**
 * 红色灌木：与 bush 同属原版 BushBlock 的十字形地面植物，只有一种状态，支撑面沿用 bush 的判定。
 * <p>
 * Red shrub: a single-state cross-shaped ground plant sharing vanilla's BushBlock and its support test.
 */
public class BlockRedShrub extends BlockFlowable {

    public BlockRedShrub() {
        this(0);
    }

    public BlockRedShrub(int meta) {
        super(meta);
    }

    @Override
    public String getName() {
        return "Red Shrub";
    }

    @Override
    public int getId() {
        return RED_SHRUB;
    }

    @Override
    public Item toItem() {
        return new ItemBlock(Block.get(this.getId()), 0, 1);
    }

    @Override
    public boolean canBeReplaced() {
        return true;
    }

    @Override
    public boolean place(@NotNull Item item, @NotNull Block block, @NotNull Block target, @NotNull BlockFace face, double fx, double fy, double fz, Player player) {
        if (!BlockBush.isSupportValid(this.down())) {
            return false;
        }
        return this.getLevel().setBlock(block, this, true);
    }

    @Override
    public boolean canBeActivated() {
        return true;
    }

    @Override
    public boolean onActivate(Item item, Player player) {
        if (item.getId() != Item.DYE || item.getDamage() != 0x0f) {
            return false;
        }
        if (player != null && !player.isCreative()) {
            item.count--;
        }
        this.level.addParticle(new BoneMealParticle(this));

        Level level = this.getLevel();
        ThreadLocalRandom random = ThreadLocalRandom.current();
        BlockFace[] faces = BlockFace.values();
        for (int i = 0; i < 8; i++) {
            Block target = this.getSide(faces[random.nextInt(faces.length)]);
            if (target.getId() != BlockID.AIR || !BlockBush.isSupportValid(target.down())) {
                continue;
            }
            BlockGrowEvent event = new BlockGrowEvent(this, Block.get(RED_SHRUB));
            level.getServer().getPluginManager().callEvent(event);
            if (event.isCancelled()) {
                continue;
            }
            level.setBlock(target, Block.get(RED_SHRUB), true, true);
            level.addParticle(new BoneMealParticle(target));
        }
        return true;
    }

    @Override
    public int onUpdate(int type) {
        if (type == Level.BLOCK_UPDATE_NORMAL && !BlockBush.isSupportValid(this.down())) {
            this.getLevel().useBreakOn(this);
            return Level.BLOCK_UPDATE_NORMAL;
        }
        return 0;
    }

    @Override
    public Item[] getDrops(Item item) {
        // 原版无条件掉落自身；需要剪刀或精准采集的是 bush，不是 red_shrub。
        // Vanilla drops the shrub unconditionally; shears or Silk Touch apply to bush, not red_shrub.
        return new Item[]{this.toItem()};
    }

    @Override
    public BlockColor getColor() {
        return BlockColor.CRIMSON_NYLIUM_BLOCK_COLOR;
    }
}
