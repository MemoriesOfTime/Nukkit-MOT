package cn.nukkit.block;

import cn.nukkit.Player;
import cn.nukkit.block.custom.properties.BlockProperties;
import cn.nukkit.block.custom.properties.BooleanBlockProperty;
import cn.nukkit.block.custom.properties.EnumBlockProperty;
import cn.nukkit.block.properties.BlockPropertiesHelper;
import cn.nukkit.block.properties.VanillaProperties;
import cn.nukkit.block.properties.enums.VaultState;
import cn.nukkit.blockentity.BlockEntityVault;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemTool;
import cn.nukkit.math.BlockFace;
import cn.nukkit.utils.Faceable;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * 宝库方块。状态机由方块实体驱动，方块本身只保存朝向、预兆位和当前状态。
 * <p>
 * Vault block. Its block entity drives the state machine; the block only stores facing, the ominous
 * bit and the current state.
 */
public class BlockVault extends BlockSolidMeta implements Faceable, BlockPropertiesHelper, BlockEntityHolder<BlockEntityVault> {

    private static final BooleanBlockProperty OMINOUS = new BooleanBlockProperty("ominous", false);
    private static final EnumBlockProperty<VaultState> VAULT_STATE = new EnumBlockProperty<>("vault_state", false, VaultState.class);

    /**
     * meta = direction | vault_state &lt;&lt; 2 | ominous &lt;&lt; 4。原版调色板按 ominous 分组、组内按 vault_state，
     * 朝向变化最快（网易 766/819/860 即此序）；1.20.70/1.20.80 只有 ominous=0 的 16 个状态。
     * <p>
     * Meta is direction | vault_state &lt;&lt; 2 | ominous &lt;&lt; 4. Vanilla palettes group by ominous then
     * vault_state with facing varying fastest; the 1.20.70/1.20.80 palettes only carry the ominous=0 states.
     */
    private static final BlockProperties PROPERTIES = new BlockProperties(
            VanillaProperties.CARDINAL_DIRECTION,
            VAULT_STATE,
            OMINOUS
    );

    public BlockVault() {
        this(0);
    }

    public BlockVault(int meta) {
        super(meta);
    }

    @Override
    public String getName() {
        return "Vault";
    }

    @Override
    public int getId() {
        return VAULT;
    }

    @Override
    public String getIdentifier() {
        return "minecraft:vault";
    }

    @Override
    public BlockProperties getBlockProperties() {
        return PROPERTIES;
    }

    @NotNull
    @Override
    public Class<? extends BlockEntityVault> getBlockEntityClass() {
        return BlockEntityVault.class;
    }

    @NotNull
    @Override
    public String getBlockEntityType() {
        return BlockEntityVault.BLOCK_ENTITY_ID;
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

    @Override
    public boolean canBePushed() {
        return false;
    }

    @Override
    public boolean canBePulled() {
        return false;
    }

    /**
     * 原版按状态发光（6 / 12）；MOT 光照按方块 id 缓存、不看 meta，状态切换不改变传播后的光照。
     * <p>
     * Vanilla glows by state (6 / 12); MOT caches light per block id, so state flips do not change propagated light.
     */
    @Override
    public int getLightLevel() {
        return this.getVaultState().getLightLevel();
    }

    @Override
    public boolean canBeActivated() {
        return true;
    }

    @Override
    public boolean onActivate(@NotNull Item item, @Nullable Player player) {
        if (player == null || item.isNull()) {
            return false;
        }
        // 原版只在 ACTIVE 时接受插入；其余状态把交互让给后续逻辑（例如放置方块）。
        // Vanilla only accepts a key in ACTIVE; other states hand the interaction back untouched.
        if (this.getVaultState() != VaultState.ACTIVE) {
            return false;
        }
        BlockEntityVault vault = this.getBlockEntity();
        if (vault == null) {
            return false;
        }
        vault.tryInsertKey(player, item);
        return true;
    }

    @Override
    public boolean place(@NotNull Item item, @NotNull Block block, @NotNull Block target, @NotNull BlockFace face,
                         double fx, double fy, double fz, @Nullable Player player) {
        this.setBlockFace(player != null ? player.getHorizontalFacing().getOpposite() : BlockFace.NORTH);
        this.setVaultState(VaultState.INACTIVE);
        this.setOminous(false);
        return BlockEntityHolder.setBlockAndCreateEntity(this, true, true) != null;
    }

    @Override
    public Item toItem() {
        // 状态存在 meta 里，掉落物只能带默认状态，否则物品会带上 active/ejecting 之类的无效 meta。
        // The state lives in meta, so the dropped item must carry the default state only.
        return Item.getBlockItem(VAULT);
    }

    @Override
    public Item[] getDrops(Item item) {
        // 原版战利品表没有 pools，破坏后不掉落自身。
        // Vanilla's loot table has no pools, so it never drops itself.
        return Item.EMPTY_ARRAY;
    }

    @Override
    public BlockFace getBlockFace() {
        return this.getPropertyValue(VanillaProperties.CARDINAL_DIRECTION);
    }

    @Override
    public void setBlockFace(BlockFace face) {
        this.setPropertyValue(VanillaProperties.CARDINAL_DIRECTION,
                face != null && face.getHorizontalIndex() >= 0 ? face : BlockFace.NORTH);
    }

    public VaultState getVaultState() {
        return this.getPropertyValue(VAULT_STATE);
    }

    public void setVaultState(VaultState state) {
        this.setPropertyValue(VAULT_STATE, state);
    }

    public boolean isOminous() {
        return this.getPropertyValue(OMINOUS);
    }

    public void setOminous(boolean ominous) {
        this.setPropertyValue(OMINOUS, ominous);
    }
}
