package cn.nukkit.block;

import cn.nukkit.Player;
import cn.nukkit.entity.Entity;
import cn.nukkit.entity.item.EntityPrimedTNT;
import cn.nukkit.entity.projectile.EntityArrow;
import cn.nukkit.entity.projectile.EntitySmallFireBall;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemTool;
import cn.nukkit.item.enchantment.Enchantment;
import cn.nukkit.level.Level;
import cn.nukkit.level.Sound;
import cn.nukkit.level.sound.TNTPrimeSound;
import cn.nukkit.level.vibration.VibrationEvent;
import cn.nukkit.level.vibration.VibrationType;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.DoubleTag;
import cn.nukkit.nbt.tag.FloatTag;
import cn.nukkit.nbt.tag.ListTag;
import cn.nukkit.utils.BlockColor;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Created on 2015/12/8 by xtypr.
 * Package cn.nukkit.block in project Nukkit .
 */
public class BlockTNT extends BlockSolidMeta {

    public BlockTNT() {
        this(0);
    }

    public BlockTNT(int meta) {
        super(meta);
    }


    @Override
    public String getName() {
        return "TNT";
    }

    @Override
    public int getId() {
        return TNT;
    }

    @Override
    public double getHardness() {
        return 0;
    }

    @Override
    public double getResistance() {
        return 0;
    }

    @Override
    public boolean canBeActivated() {
        return true;
    }

    @Override
    public int getBurnChance() {
        return 15;
    }

    @Override
    public int getBurnAbility() {
        return 100;
    }

    private static final int MAX_REENTRANT_PRIMES = 64;
    private static final ThreadLocal<Set<PrimeCell>> PRIMING = ThreadLocal.withInitial(HashSet::new);

    private record PrimeCell(Level level, int x, int y, int z, int layer) {
    }

    public void prime() {
        this.prime(80);
    }

    public void prime(int fuse) {
        this.prime(fuse, null);
    }

    public void prime(int fuse, Entity source) {
        this.primeAccepted(fuse, source);
    }

    /**
     * Removes this TNT block and spawns the primed entity only if the source cell is still
     * this TNT block and the world accepts replacing it with air.
     */
    public boolean primeAccepted(int fuse, Entity source) {
        Level targetLevel = this.getLevel();
        if (targetLevel == null || this.layer != 0) {
            return false;
        }
        PrimeCell key = new PrimeCell(targetLevel, this.getFloorX(), this.getFloorY(), this.getFloorZ(), this.layer);
        Set<PrimeCell> active = PRIMING.get();
        if (active.size() >= MAX_REENTRANT_PRIMES || !active.add(key)) {
            return false;
        }
        try {
            Block current = targetLevel.getBlock(this, this.layer);
            if (current == null || current.getFullId() != this.getFullId() || targetLevel.getBlockEntity(this) != null) {
                return false;
            }
            if (!targetLevel.setBlock(this, Block.get(BlockID.AIR), true)) {
                return false;
            }
            double mot = (ThreadLocalRandom.current().nextFloat() * 2 - 1) * 6.283185307179586;
            CompoundTag nbt = new CompoundTag()
                    .putList(new ListTag<DoubleTag>("Pos")
                            .add(new DoubleTag("", this.x + 0.5))
                            .add(new DoubleTag("", this.y))
                            .add(new DoubleTag("", this.z + 0.5)))
                    .putList(new ListTag<DoubleTag>("Motion")
                            .add(new DoubleTag("", -Math.sin(mot) * 0.02))
                            .add(new DoubleTag("", 0.2))
                            .add(new DoubleTag("", -Math.cos(mot) * 0.02)))
                    .putList(new ListTag<FloatTag>("Rotation")
                            .add(new FloatTag("", 0))
                            .add(new FloatTag("", 0)))
                    .putShort("Fuse", fuse);
            Entity tnt = new EntityPrimedTNT(
                    targetLevel.getChunk(this.getFloorX() >> 4, this.getFloorZ() >> 4),
                    nbt,
                    source
            );
            tnt.spawnToAll();
            targetLevel.addSound(new TNTPrimeSound(this));
            targetLevel.getVibrationManager().callVibrationEvent(
                    new VibrationEvent(source != null ? source : this, this.add(0.5, 0.5, 0.5), VibrationType.PRIME_FUSE)
            );
            return true;
        } finally {
            active.remove(key);
            if (active.isEmpty()) {
                PRIMING.remove();
            }
        }
    }

    @Override
    public int onUpdate(int type) {
        if ((type == Level.BLOCK_UPDATE_NORMAL || type == Level.BLOCK_UPDATE_REDSTONE) && this.level.isBlockPowered(this.getLocation())) {
            this.prime();
        }

        return 0;
    }

    @Override
    public boolean onActivate(Item item, Player player) {
        if (item.getId() == Item.FLINT_STEEL) {
            item.useOn(this);
            this.prime(80, player);
            return true;
        } else if (item.getId() == Item.FIRE_CHARGE) {
            if (!player.isCreative()) item.count--;
            this.level.addSoundToViewers(this, Sound.MOB_GHAST_FIREBALL);
            this.prime(80, player);
            return true;
        } else if (item instanceof ItemTool && item.hasEnchantment(Enchantment.ID_FIRE_ASPECT)) {
            item.useOn(this);
            this.prime(80, player);
            return true;
        }

        return false;
    }

    @Override
    public BlockColor getColor() {
        return BlockColor.TNT_BLOCK_COLOR;
    }

    @Override
    public boolean hasEntityCollision() {
        return true;
    }

    @Override
    public void onEntityCollide(Entity entity) {
        if ((entity instanceof EntityArrow && entity.isOnFire()) || entity instanceof EntitySmallFireBall) {
            entity.close();
            this.prime();
        }
    }
}
