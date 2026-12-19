package cn.nukkit.blockentity;

import cn.nukkit.item.Item;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.math.BlockFace;
import cn.nukkit.nbt.NBTIO;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.utils.Utils;

/**
 * @author glorydark
 */
public class BlockEntityBrushableBlock extends BlockEntitySpawnable implements BlockEntityNameable {

    private static final int BRUSH_COOLDOWN_TICKS = 10;

    private static final int BRUSH_RESET_TICKS = 40;

    private static final int REQUIRED_BRUSHES_TO_BREAK = 10;

    /**
     * 刷子方块的战利品表路径；考古生成器写入、方块实体重载时用它恢复 rare。
     * <p>
     * Loot-table paths of the brushable block; the archaeology generator writes them and the block
     * entity reads them back to restore {@code rare}.
     */
    public static final String RARE_LOOT_TABLE = "loot_tables/entities/trail_ruins_brushable_block_rare.json";
    public static final String COMMON_LOOT_TABLE = "loot_tables/entities/trail_ruins_brushable_block_common.json";

    private Item item;

    private byte brushDirection;

    private int brushCount;

    private long brushCountResetsAtTick;

    private long coolDownEndsAtTick;

    // 不写字段默认值：BlockEntity 构造器会在 super(...) 中调用 initBlockEntity()，
    // 字段初始化器晚于构造器执行，会把从 LootTable 恢复的 rare 覆盖回 false。
    // No field initializer: BlockEntity's constructor calls initBlockEntity() inside super(...), and
    // field initializers run after the constructor, which would reset the restored rare back to false.
    private boolean rare;

    public BlockEntityBrushableBlock(FullChunk chunk, CompoundTag nbt) {
        super(chunk, nbt);
    }

    public void setBrushDirection(BlockFace face) {
        this.brushDirection = (byte) face.getIndex();
        this.namedTag.putByte("brush_direction", this.brushDirection);
    }

    public BlockFace getBrushDirection() {
        return BlockFace.fromIndex(this.brushDirection);
    }

    public void setBrushCount(int brushCount) {
        this.brushCount = brushCount;
        this.namedTag.putInt("brush_count", brushCount);
    }

    public int getBrushCount() {
        return brushCount;
    }

    public void setRare(boolean rare) {
        this.rare = rare;
        this.namedTag.putString("LootTable", getLootTablePath());
    }

    public boolean isRare() {
        return rare;
    }

    @Override
    protected void initBlockEntity() {
        if (this.namedTag.contains("item")) {
            this.item = NBTIO.getItemHelper(this.namedTag.getCompound("item"));
        } else {
            this.item = Item.AIR_ITEM.clone();
        }
        // 生成时写入的 LootTable 决定稀有表，重开存档后需要恢复 rare
        // The LootTable written at generation selects the rare table; restore rare after a reload
        this.rare = RARE_LOOT_TABLE.equals(this.namedTag.getString("LootTable"));

        super.initBlockEntity();
    }

    @Override
    public String getName() {
        return this.hasName() ? this.namedTag.getString("CustomName") : "Brushable Block";
    }

    @Override
    public void setName(String name) {
        if (name == null || name.isEmpty()) {
            this.namedTag.remove("CustomName");
            return;
        }
        this.namedTag.putString("CustomName", name);
    }

    @Override
    public boolean hasName() {
        return this.namedTag.contains("CustomName");
    }

    @Override
    public boolean isBlockEntityValid() {
        return getBlock().isSuspiciousBlock();
    }

    @Override
    public CompoundTag getSpawnCompound() {
        return new CompoundTag()
                .putString("id", BlockEntity.BRUSHABLE_BLOCK)
                .putInt("x", (int) this.x)
                .putInt("y", (int) this.y)
                .putInt("z", (int) this.z)
                .putCompound("item", NBTIO.putItemHelper(this.item))
                .putString("type", getBlock().toItem().getNamespaceId())
                .putInt("LootTableSeed", Utils.random.nextInt())
                .putString("LootTable", getLootTablePath());
    }

    // todo: check if paths are correct.
    public String getLootTablePath() {
        return rare ? RARE_LOOT_TABLE : COMMON_LOOT_TABLE;
    }

    private int getCompletionState() {
        if (this.brushCount == 0) {
            return 0;
        } else if (this.brushCount < 3) {
            return 1;
        } else {
            return this.brushCount < 6 ? 2 : 3;
        }
    }
}
