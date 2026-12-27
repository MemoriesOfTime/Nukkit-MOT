package cn.nukkit.blockentity;

import cn.nukkit.block.Block;
import cn.nukkit.block.BlockBrushable;
import cn.nukkit.item.Item;
import cn.nukkit.level.GameRule;
import cn.nukkit.level.Level;
import cn.nukkit.level.Sound;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.generator.loot.ArchaeologyLoot;
import cn.nukkit.level.generator.loot.TrailRuinsChest;
import cn.nukkit.level.particle.DestroyBlockParticle;
import cn.nukkit.level.particle.PunchBlockParticle;
import cn.nukkit.math.BlockFace;
import cn.nukkit.math.NukkitRandom;
import cn.nukkit.math.Vector3;
import cn.nukkit.nbt.NBTIO;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.utils.Utils;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * @author glorydark
 */
public class BlockEntityBrushableBlock extends BlockEntitySpawnable implements BlockEntityNameable {

    private static final int BRUSH_COOLDOWN_TICKS = 10;
    private static final int BRUSH_RESET_TICKS = 40;
    private static final int DECAY_INTERVAL_TICKS = 4;
    private static final int REQUIRED_BRUSHES_TO_BREAK = 10;
    private static final int NO_DIRECTION = 6;

    public static final String RARE_LOOT_TABLE = "loot_tables/entities/trail_ruins_brushable_block_rare.json";
    public static final String COMMON_LOOT_TABLE = "loot_tables/entities/trail_ruins_brushable_block_common.json";
    private static final String EMPTY_LOOT_TABLE = "loot_tables/entities/empty_brushable_block.json";

    private String blockType;
    private Item item;
    private int brushDirection;
    private int brushCount;
    private long brushCountResetsAtTick;
    private long coolDownEndsAtTick;

    public BlockEntityBrushableBlock(FullChunk chunk, CompoundTag nbt) {
        super(chunk, nbt);
    }

    public void setBrushDirection(@Nullable BlockFace face) {
        this.brushDirection = face == null ? NO_DIRECTION : face.getIndex();
        this.namedTag.putByte("brush_direction", this.brushDirection);
        this.setDirty();
    }

    // 旧插件依赖非空方向。未刷取时只在 API 边界回退，保留协议中的未定方向。
    @NotNull
    public BlockFace getBrushDirection() {
        return brushDirection == NO_DIRECTION ? BlockFace.DOWN : BlockFace.fromIndex(brushDirection);
    }

    public void setBrushCount(int brushCount) {
        this.brushCount = clampBrushCount(brushCount);
        this.namedTag.putInt("brush_count", this.brushCount);
        this.setDirty();
    }

    private static int clampBrushCount(int count) {
        return Math.max(0, Math.min(count, REQUIRED_BRUSHES_TO_BREAK - 1));
    }

    public int getBrushCount() {
        return brushCount;
    }

    public void setRare(boolean rare) {
        this.namedTag.putString("LootTable", TrailRuinsChest.lootTable(rare));
        ensureLootSeed();
        this.setDirty();
    }

    public boolean isRare() {
        return RARE_LOOT_TABLE.equals(getLootTablePath());
    }

    public String getLootTablePath() {
        return namedTag.getString("LootTable");
    }

    @Override
    protected void initBlockEntity() {
        // 区块异步序列化时，刷取完成的方块实体可能已经脱离世界。
        this.blockType = getBlock().toItem().getNamespaceId();
        this.item = namedTag.containsCompound("item") ? NBTIO.getItemHelper(namedTag.getCompound("item")) : Item.AIR_ITEM;
        this.brushCount = clampBrushCount(namedTag.getInt("brush_count"));
        int direction = namedTag.containsByte("brush_direction") ? namedTag.getByte("brush_direction") : NO_DIRECTION;
        this.brushDirection = brushCount > 0 && direction >= 0 && direction < NO_DIRECTION ? direction : NO_DIRECTION;
        ensureLootSeed();
        if (brushCount > 0) {
            brushCountResetsAtTick = level.getCurrentTick() + BRUSH_RESET_TICKS;
            scheduleUpdate();
        }
        super.initBlockEntity();
    }

    private void ensureLootSeed() {
        if (!namedTag.contains("LootTableSeed") && ArchaeologyLoot.byPath(getLootTablePath()) != null) {
            namedTag.putInt("LootTableSeed", Utils.random.nextInt());
        }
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
        Block current = getBlock();
        return current.isSuspiciousBlock() && blockType.equals(current.toItem().getNamespaceId());
    }

    @Override
    public CompoundTag getSpawnCompound() {
        CompoundTag tag = getDefaultCompound(this, BRUSHABLE_BLOCK)
                .putString("type", blockType)
                .putInt("brush_count", brushCount)
                .putByte("brush_direction", brushDirection);
        if (brushCount > 0 && !item.isNull()) {
            tag.putCompound("item", NBTIO.putItemHelper(item));
        }
        if (!getLootTablePath().isEmpty()) {
            tag.putString("LootTable", getLootTablePath()).putInt("LootTableSeed", namedTag.getInt("LootTableSeed"));
        }
        return tag;
    }

    /**
     * 长按会重复发送交互，冷却由方块共享。仅完成转换时消耗耐久。
     * <p>
     * Held use sends repeated interactions. The block shares one cooldown and charges durability only on completion.
     */
    public boolean brush(BlockFace face) {
        if (closed || face == null || !(getBlock() instanceof BlockBrushable block) || block.getBlockEntity() != this) {
            return false;
        }
        long now = level.getCurrentTick();
        brushCountResetsAtTick = now + BRUSH_RESET_TICKS;
        if (now < coolDownEndsAtTick || !resolveLoot()) {
            return false;
        }
        coolDownEndsAtTick = now + BRUSH_COOLDOWN_TICKS;
        if (brushDirection == NO_DIRECTION) {
            setBrushDirection(face);
        }
        if (brushCount + 1 == REQUIRED_BRUSHES_TO_BREAK) {
            return finishBrushing(block);
        }

        setBrushCount(brushCount + 1);
        syncProgress(block);
        scheduleUpdate();
        level.addSoundToViewers(this, block.getId() == Block.SUSPICIOUS_SAND
                ? Sound.BRUSH_SUSPICIOUS_SAND : Sound.BRUSH_SUSPICIOUS_GRAVEL);
        level.addParticle(new PunchBlockParticle(this, block, face));
        return false;
    }

    // 空实体可能先于生成任务创建，补入战利品时保留已有的刷取进度和冷却。
    public void applyPendingLoot(CompoundTag generated) {
        if (!copyPendingLootTo(namedTag, generated)) {
            return;
        }
        ensureLootSeed();
        item = NBTIO.getItemHelper(namedTag.getCompound("item"));
        setDirty();
        spawnToAll();
    }

    @ApiStatus.Internal
    public boolean copyPendingLootTo(CompoundTag target, CompoundTag generated) {
        if (closed || target.contains("LootTable") || target.contains("item")
                || !generated.containsCompound("item")) {
            return false;
        }
        target.putString("LootTable", generated.getString("LootTable"));
        if (generated.contains("LootTableSeed")) {
            target.putInt("LootTableSeed", generated.getInt("LootTableSeed"));
        }
        target.putCompound("item", generated.getCompound("item").copy());
        return true;
    }

    private boolean resolveLoot() {
        String path = getLootTablePath();
        if (!item.isNull() || path.isEmpty() || EMPTY_LOOT_TABLE.equals(path)) {
            return true;
        }
        // 不把尚未支持的外部战利品表当作空方块消耗。
        ArchaeologyLoot table = ArchaeologyLoot.byPath(path);
        if (table == null) {
            return false;
        }
        item = table.roll(NukkitRandom.seeded(namedTag.getInt("LootTableSeed")));
        if (item.isNull()) {
            return false;
        }
        namedTag.putCompound("item", NBTIO.putItemHelper(item));
        setDirty();
        return true;
    }

    private boolean finishBrushing(BlockBrushable block) {
        Level world = level;
        boolean sand = block.getId() == Block.SUSPICIOUS_SAND;
        Vector3 drop = getSideVec(getBrushDirection()).add(0.5, 0.5, 0.5);
        if (!world.setBlock(this, Block.get(sand ? Block.SAND : Block.GRAVEL), true, true)) {
            return false;
        }
        close();
        if (!item.isNull() && world.getGameRules().getBoolean(GameRule.DO_TILE_DROPS)) {
            world.dropItem(drop, item, new Vector3());
        }
        world.addSoundToViewers(block, sand ? Sound.BRUSH_COMPLETED_SUSPICIOUS_SAND : Sound.BRUSH_COMPLETED_SUSPICIOUS_GRAVEL);
        world.addParticle(new DestroyBlockParticle(block.add(0.5, 0.5, 0.5), block));
        return true;
    }

    @Override
    public boolean onUpdate() {
        if (closed || brushCount == 0) {
            return false;
        }
        long now = level.getCurrentTick();
        if (now < brushCountResetsAtTick) {
            return true;
        }
        if (!(getBlock() instanceof BlockBrushable block) || block.getBlockEntity() != this) {
            close();
            return false;
        }
        setBrushCount(brushCount - 2);
        if (brushCount == 0) {
            setBrushDirection(null);
        }
        brushCountResetsAtTick = now + DECAY_INTERVAL_TICKS;
        syncProgress(block);
        return brushCount > 0;
    }

    private void syncProgress(BlockBrushable block) {
        // MOT 的 hanging 位独立于低两位的 brushed_progress。
        int progress = getCompletionState();
        if (block.getDamage(0x3) != progress) {
            block.setDamage(0x3, progress);
            level.setBlock(block, block, true, false);
        }
        spawnToAll();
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
