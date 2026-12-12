package cn.nukkit.block;

import cn.nukkit.entity.Entity;
import cn.nukkit.entity.EntityLiving;
import cn.nukkit.entity.item.EntityArmorStand;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemBlock;
import cn.nukkit.item.ItemTool;
import cn.nukkit.item.enchantment.Enchantment;
import cn.nukkit.level.GameRule;
import cn.nukkit.level.Level;
import cn.nukkit.math.AxisAlignedBB;
import cn.nukkit.math.BlockFace;
import cn.nukkit.math.SimpleAxisAlignedBB;
import cn.nukkit.utils.BlockColor;
import cn.nukkit.utils.CollisionHelper;
import cn.nukkit.utils.Identifier;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Set;

/**
 * 脆冰：生物站在上方时逐级开裂（age 0-3），裂满后消失且不留水。MOT 没有踩踏回调，只能由随机刻发现上方生物，
 * 首次开裂平均等待约 4096/randomTickSpeed 刻（默认 3 约 68 秒），randomTickSpeed=0 时不会发生。
 * <p>
 * Brittle ice: cracks in stages (age 0-3) while a living entity stands on it, then vanishes without water.
 * MOT has no step-on hook, so random ticks discover the entity above (~68 s at the default randomTickSpeed of 3).
 */
public class BlockBrittleIce extends BlockTransparentMeta {

    private static final int MAX_AGE = 3;
    // 原版两级开裂间隔 24 tick（JE BrittleIceBlock.TICK_DELAY）。
    // Vanilla waits 24 ticks between cracking stages.
    private static final int CRACK_DELAY = 24;
    // JE does_not_break_brittle_ice 标签的全部内容；MOT 尚无 frostbite 生物类，仍按标签保留标识符。
    // Full content of JE's does_not_break_brittle_ice tag; MOT has no frostbite mob yet.
    private static final Set<Identifier> DOES_NOT_BREAK_BRITTLE_ICE = Set.of(
            new Identifier("minecraft:frostbite"),
            new Identifier("minecraft:stray"));

    public BlockBrittleIce() {
        this(0);
    }

    public BlockBrittleIce(int meta) {
        super(meta);
    }

    @Override
    public int getId() {
        return BRITTLE_ICE;
    }

    @Override
    public String getName() {
        return "Brittle Ice";
    }

    @Override
    public double getHardness() {
        return 0.5;
    }

    @Override
    public double getResistance() {
        return 0.5;
    }

    @Override
    public double getFrictionFactor() {
        return 0.98;
    }

    @Override
    public int getToolType() {
        return ItemTool.TYPE_PICKAXE;
    }

    @Override
    public BlockColor getColor() {
        return BlockColor.ICE_BLOCK_COLOR;
    }

    @Override
    public boolean diffusesSkyLight() {
        return true;
    }

    @Override
    public boolean canSilkTouch() {
        return true;
    }

    @Override
    public int onUpdate(int type) {
        if (type != Level.BLOCK_UPDATE_RANDOM && type != Level.BLOCK_UPDATE_SCHEDULED) {
            return 0;
        }
        if (this.level.isUpdateScheduled(this, this) || !this.hasCrackingEntityOnTop()) {
            return 0;
        }
        if (this.slightlyMelt()) {
            this.propagateMelting();
        } else {
            this.level.scheduleUpdate(this, CRACK_DELAY);
        }
        return 0;
    }

    private boolean slightlyMelt() {
        int age = this.getDamage();
        if (age >= MAX_AGE) {
            this.level.setBlock(this, get(AIR), true);
            return true;
        }
        this.setDamage(age + 1);
        this.level.setBlock(this, this, true);
        return false;
    }

    private void propagateMelting() {
        Deque<BlockBrittleIce> queue = new ArrayDeque<>();
        queue.add(this);
        while (!queue.isEmpty()) {
            BlockBrittleIce current = queue.poll();
            for (BlockFace face : BlockFace.values()) {
                if (!(current.getSide(face) instanceof BlockBrittleIce neighbour)) {
                    continue;
                }
                if (neighbour.slightlyMelt()) {
                    // 邻居也裂满消失时继续透过它蔓延，否则大范围连锁只断在第一环。
                    // Keep spreading through a neighbour that broke too, or a large chain stops at the first ring.
                    queue.add(neighbour);
                } else {
                    this.level.scheduleUpdate(neighbour, CRACK_DELAY);
                }
            }
        }
    }

    private boolean hasCrackingEntityOnTop() {
        // 覆盖物低于 1/4 格（地毯、两层雪、活板门）时生物仍站在冰上。
        // Covers below a quarter block still count as standing on the ice.
        AxisAlignedBB above = new SimpleAxisAlignedBB(
                this.x, this.y + 1, this.z,
                this.x + 1, this.y + 1.25, this.z + 1);
        for (Entity entity : CollisionHelper.getCollidingEntities(this.level, above)) {
            if (this.shouldEntityIncreaseCracking(entity)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 按 BE 规则决定是否踩裂：只有生物算数，mob_griefing 关闭时玩家与生物都不生效，标签内生物始终豁免。
     * <p>
     * BE cracking rule: only living entities count, mob_griefing gates players and mobs alike, and
     * entities in does_not_break_brittle_ice are always exempt.
     */
    private boolean shouldEntityIncreaseCracking(Entity entity) {
        // 原版盔甲架属于 LivingEntity，MOT 的盔甲架不是。
        // Vanilla armor stands are LivingEntities, MOT's are not.
        if (!(entity instanceof EntityLiving) && !(entity instanceof EntityArmorStand)) {
            return false;
        }
        // BE 下 mob_griefing 关闭时玩家同样不能踩裂，与 JE 豁免玩家不同。
        // On Bedrock, disabling mob_griefing also stops players, unlike JE which exempts them.
        if (!this.level.getGameRules().getBoolean(GameRule.MOB_GRIEFING)) {
            return false;
        }
        Identifier identifier = entity.getIdentifier();
        return identifier == null || !DOES_NOT_BREAK_BRITTLE_ICE.contains(identifier);
    }

    @Override
    public Item toItem() {
        // 裂纹只存在于世界状态，物品始终是未开裂的 age 0。
        // Cracks live only in the world state; the item is always the uncracked age 0.
        return new ItemBlock(Block.get(BRITTLE_ICE, 0), 0);
    }

    @Override
    public Item[] getDrops(Item item) {
        if (item.hasEnchantment(Enchantment.ID_SILK_TOUCH)) {
            return new Item[]{this.toItem()};
        }
        return Item.EMPTY_ARRAY;
    }
}
