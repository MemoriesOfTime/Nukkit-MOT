package cn.nukkit.entity.item;

import cn.nukkit.block.Block;
import cn.nukkit.entity.Entity;
import cn.nukkit.entity.EntityExplosive;
import cn.nukkit.entity.data.IntPositionEntityData;
import cn.nukkit.entity.mob.EntityEnderDragon;
import cn.nukkit.event.entity.EntityDamageByEntityEvent;
import cn.nukkit.event.entity.EntityDamageEvent;
import cn.nukkit.event.entity.EntityExplosionPrimeEvent;
import cn.nukkit.level.Explosion;
import cn.nukkit.level.GameRule;
import cn.nukkit.level.Position;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.nbt.tag.CompoundTag;
import org.jetbrains.annotations.Nullable;

/**
 * Created by PetteriM1
 */
public class EntityEndCrystal extends Entity implements EntityExplosive {

    public static final int NETWORK_ID = 71;
    public static final String TAG_RESPAWN_CRYSTAL = "DragonRespawnCrystal";

    protected boolean detonated = false;

    @Override
    public float getLength() {
        return 2.0f;
    }

    @Override
    public float getHeight() {
        return 2.0f;
    }

    @Override
    public float getWidth() {
        return 2.0f;
    }

    @Override
    public int getNetworkId() {
        return NETWORK_ID;
    }

    public EntityEndCrystal(FullChunk chunk, CompoundTag nbt) {
        super(chunk, nbt);
    }

    @Override
    protected void initEntity() {
        this.setMaxHealth(1);
        super.initEntity();
        this.setHealth(1);

        if (this.namedTag.contains("ShowBottom")) {
            this.setShowBase(this.namedTag.getBoolean("ShowBottom"));
        }
        if (this.invulnerable && this.namedTag.getBoolean(TAG_RESPAWN_CRYSTAL)) {
            this.setBeamTarget(new BlockVector3(0, 128, 0));
        }

        this.fireProof = true;
        this.setDataFlag(DATA_FLAGS, DATA_FLAG_FIRE_IMMUNE, true);
        this.extinguish();
    }

    @Override
    public void setOnFire(int seconds) {
        // fireProof 只阻止火焰伤害，仍允许写入燃烧时间。 / fireProof alone still allows fire ticks.
    }

    @Override
    public void saveNBT() {
        super.saveNBT();

        this.namedTag.putBoolean("ShowBottom", this.showBase());
    }

    @Override
    public boolean attack(EntityDamageEvent source) {
        if (this.closed || this.detonated || this.invulnerable
                || source instanceof EntityDamageByEntityEvent hit && hit.getDamager() instanceof EntityEnderDragon) {
            return false;
        }

        if (source.getCause() == EntityDamageEvent.DamageCause.FIRE || source.getCause() == EntityDamageEvent.DamageCause.FIRE_TICK || source.getCause() == EntityDamageEvent.DamageCause.LAVA) {
            return false;
        }

        // 伤害取消保留水晶，引爆取消只阻止爆炸。 / Only damage cancellation preserves the crystal.
        this.server.getPluginManager().callEvent(source);
        if (source.isCancelled() || this.closed) {
            return false;
        }
        if (source.getCause() == EntityDamageEvent.DamageCause.ENTITY_EXPLOSION
                || source.getCause() == EntityDamageEvent.DamageCause.BLOCK_EXPLOSION) {
            this.destroy(source);
        } else {
            this.explode(source);
        }
        return this.closed;
    }

    @Override
    public boolean canCollideWith(Entity entity) {
        return true;
    }

    public boolean showBase() {
        return this.getDataFlag(DATA_FLAGS, DATA_FLAG_SHOWBASE);
    }

    public void setShowBase(boolean value) {
        this.setDataFlag(DATA_FLAGS, DATA_FLAG_SHOWBASE, value);
    }

    public boolean setBeamTarget(@Nullable BlockVector3 target) {
        if (target != null) {
            return this.setDataProperty(new IntPositionEntityData(DATA_BLOCK_TARGET, target.x, target.y, target.z));
        }
        return this.getDataProperty(DATA_BLOCK_TARGET) != null
                && this.setDataProperty(new IntPositionEntityData(DATA_BLOCK_TARGET, 0, 0, 0));
    }

    @Override
    public void explode() {
        this.explode(null);
    }

    private void explode(EntityDamageEvent source) {
        if (this.closed || this.detonated) {
            return;
        }
        this.detonated = true;
        EntityExplosionPrimeEvent ev = new EntityExplosionPrimeEvent(this, 6);
        try {
            this.server.getPluginManager().callEvent(ev);
        } catch (RuntimeException | Error failure) {
            try {
                this.close();
            } catch (RuntimeException | Error closeFailure) {
                if (closeFailure != failure) failure.addSuppressed(closeFailure);
            }
            throw failure;
        }
        if (this.closed) {
            return;
        }
        Position pos = this.getPosition();
        this.destroy(source);
        if (ev.isCancelled()) {
            return;
        }
        Explosion explode = new Explosion(pos, ev.getForce(), this);
        if (ev.isBlockBreaking() && this.level.getGameRules().getBoolean(GameRule.MOB_GRIEFING)) {
            explode.explodeA();
        }
        explode.explodeB();
    }

    @Override
    public void kill() {
        if (!this.closed) {
            this.destroy(null);
        }
    }

    private void destroy(EntityDamageEvent source) {
        var fight = this.level.getEnderDragonFight();
        this.close();
        if (fight != null) {
            fight.onCrystalDestroyed(this, source);
        }
    }

    @Override
    public boolean onUpdate(int currentTick) {
        if (!this.closed && this.level.getEnderDragonFight() != null && this.level.getBlockIdAt(getFloorX(), getFloorY(), getFloorZ()) == Block.AIR) {
            this.level.setBlockAt(getFloorX(), getFloorY(), getFloorZ(), Block.FIRE);
        }
        return super.onUpdate(currentTick) || !this.closed;
    }

    @Override
    public String getName() {
        return this.hasCustomName() ? this.getNameTag() : "End Crystal";
    }
}
