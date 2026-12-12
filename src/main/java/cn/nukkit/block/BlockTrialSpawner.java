package cn.nukkit.block;

import cn.nukkit.Player;
import cn.nukkit.block.custom.properties.BlockProperties;
import cn.nukkit.block.custom.properties.BooleanBlockProperty;
import cn.nukkit.block.custom.properties.IntBlockProperty;
import cn.nukkit.block.properties.BlockPropertiesHelper;
import cn.nukkit.blockentity.BlockEntityTrialSpawner;
import cn.nukkit.blockentity.trialspawner.TrialSpawnerState;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemTool;
import cn.nukkit.level.format.leveldb.LevelDBConstants;
import cn.nukkit.math.BlockFace;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.Tag;
import org.cloudburstmc.nbt.NbtMap;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Map;

/**
 * 试炼刷怪笼。方块只承载 ominous 与 trial_spawner_state 两个状态，刷怪、发奖与冷却由方块实体驱动。
 * <p>
 * Trial spawner. The block only carries the ominous and trial_spawner_state properties; spawning,
 * reward ejection and cooldown are driven by the block entity.
 */
public class BlockTrialSpawner extends BlockSolidMeta implements BlockEntityHolder<BlockEntityTrialSpawner>, BlockPropertiesHelper {

    /**
     * 调色板 data = {@code trial_spawner_state + 6 * ominous}（0..11 稠密），网易与标准调色板都须按此公式写入。
     * 位打包无法表达 6 进制，meta 直接按公式读写，PROPERTIES 只提供属性名与取值范围。
     * <p>
     * Palette data is {@code trial_spawner_state + 6 * ominous} (dense 0..11) in both the NetEase and
     * standard palettes. Bit packing cannot express radix-6, so meta follows the formula directly.
     */
    public static final BooleanBlockProperty OMINOUS = new BooleanBlockProperty("ominous", false);

    public static final IntBlockProperty TRIAL_SPAWNER_STATE = new IntBlockProperty("trial_spawner_state", false, 5, 0);

    private static final BlockProperties PROPERTIES = new BlockProperties(TRIAL_SPAWNER_STATE, OMINOUS);

    private static final int STATE_COUNT = 6;

    public BlockTrialSpawner() {
        this(0);
    }

    public BlockTrialSpawner(int meta) {
        super(meta);
    }

    @Override
    public String getName() {
        return "Trial Spawner";
    }

    @Override
    public int getId() {
        return TRIAL_SPAWNER;
    }

    @Override
    public String getIdentifier() {
        return "minecraft:trial_spawner";
    }

    @Override
    public BlockProperties getBlockProperties() {
        return PROPERTIES;
    }

    /**
     * 有效组合是 6 进制，BlockProperties 的 2 次幂位打包无法表达；默认实现会把 meta 6-11 当成非法 state，
     * 在 LevelDB 序列化时抛 InvalidBlockPropertyMetaException，所以这里手写状态 NBT。
     * <p>
     * The valid combinations are radix-6, which BlockProperties' power-of-two packing cannot express;
     * the default would reject meta 6-11 during LevelDB serialization.
     */
    @Override
    public NbtMap getStateNbt() {
        return NbtMap.builder()
                .putString("name", this.getIdentifier())
                .putCompound("states", NbtMap.builder()
                        .putInt(TRIAL_SPAWNER_STATE.getPersistenceName(), this.getTrialSpawnerState())
                        .putByte(OMINOUS.getPersistenceName(), (byte) (this.isOminous() ? 1 : 0))
                        .build())
                .putInt("version", LevelDBConstants.STATE_VERSION)
                .build();
    }

    @NotNull
    @Override
    public Class<? extends BlockEntityTrialSpawner> getBlockEntityClass() {
        return BlockEntityTrialSpawner.class;
    }

    @NotNull
    @Override
    public String getBlockEntityType() {
        return BlockEntityTrialSpawner.TYPE;
    }

    public int getTrialSpawnerState() {
        return this.getDamage() % STATE_COUNT;
    }

    public void setTrialSpawnerState(int state) {
        this.setDamage(Math.min(Math.max(state, 0), STATE_COUNT - 1) + (this.isOminous() ? STATE_COUNT : 0));
    }

    public boolean isOminous() {
        return this.getDamage() >= STATE_COUNT;
    }

    public void setOminous(boolean ominous) {
        this.setDamage(this.getTrialSpawnerState() + (ominous ? STATE_COUNT : 0));
    }

    @Override
    public boolean place(@NotNull Item item, @NotNull Block block, @NotNull Block target, @NotNull BlockFace face,
                         double fx, double fy, double fz, @Nullable Player player) {
        return BlockEntityHolder.setBlockAndCreateEntity(this, true, true, this.createBlockEntityTag(item)) != null;
    }

    private CompoundTag createBlockEntityTag(Item item) {
        CompoundTag tag = new CompoundTag();
        if (item.hasCustomName()) {
            tag.putString("CustomName", item.getCustomName());
        }
        if (item.hasCustomBlockData()) {
            for (Map.Entry<String, Tag> entry : item.getCustomBlockData().getTags().entrySet()) {
                tag.put(entry.getKey(), entry.getValue());
            }
        }
        return tag;
    }

    @Override
    public Item toItem() {
        return Item.fromString("minecraft:trial_spawner");
    }

    @Override
    public double getHardness() {
        return 50;
    }

    @Override
    public double getResistance() {
        return 50;
    }

    @Override
    public int getToolType() {
        return ItemTool.TYPE_PICKAXE;
    }

    @Override
    public int getToolTier() {
        return ItemTool.TIER_WOODEN;
    }

    @Override
    public boolean canHarvestWithHand() {
        return false;
    }

    /**
     * 原版按阶段发光（等待 4，激活与发奖 8）；MOT 光照按方块 id 缓存、不看 meta，状态切换不改变传播后的光照。
     * <p>
     * Vanilla glows by phase (4 waiting, 8 active or ejecting). MOT caches light per block id, so state
     * flips do not change propagated light.
     */
    @Override
    public int getLightLevel() {
        return TrialSpawnerState.byOrdinal(this.getTrialSpawnerState()).getLightLevel();
    }

    @Override
    public boolean canBePushed() {
        return false;
    }

    @Override
    public boolean canBePulled() {
        return false;
    }

    @Override
    public Item[] getDrops(Item item) {
        return Item.EMPTY_ARRAY;
    }
}
