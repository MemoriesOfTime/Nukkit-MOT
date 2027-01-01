package cn.nukkit.item;

import cn.nukkit.GameVersion;
import cn.nukkit.Player;
import cn.nukkit.block.Block;
import cn.nukkit.entity.BaseEntity;
import cn.nukkit.entity.Entity;
import cn.nukkit.entity.item.EntityElytraFirework;
import cn.nukkit.entity.item.EntityFirework;
import cn.nukkit.level.Level;
import cn.nukkit.math.BlockFace;
import cn.nukkit.math.Vector3;
import cn.nukkit.nbt.NBTIO;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;
import cn.nukkit.nbt.tag.Tag;
import cn.nukkit.network.protocol.LevelSoundEventPacket;
import cn.nukkit.network.protocol.ProtocolInfo;
import cn.nukkit.utils.DyeColor;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/**
 * @author CreeperFace
 */
public class ItemFirework extends Item {

    private static final ThreadLocal<GroundLaunch> GROUND_LAUNCH = new ThreadLocal<>();

    private record GroundLaunch(ItemFirework item, Entity shooter) {
    }

    private static final double PLAYER_LEASH_SCAN_RANGE = 16;

    public ItemFirework() {
        this(0);
    }

    public ItemFirework(Integer meta) {
        this(meta, 1);
    }

    public ItemFirework(Integer meta, int count) {
        super(FIREWORKS, meta, count, "Fireworks");

        if (!hasCompoundTag() || !this.getNamedTag().contains("Fireworks")) {
            CompoundTag tag = getNamedTag();
            if (tag == null) {
                tag = new CompoundTag();
                // Avoid the NPE problems in the following operations while getting the ListTag "Explosions"
                // Getting the value of "flight" has operations checking whether it's null or not.
                tag.putCompound("Fireworks", new CompoundTag("Fireworks")
                        .putList(new ListTag<CompoundTag>("Explosions"))
                );
                this.setNamedTag(tag);
            }
        }
    }

    @Override
    public boolean isSupportedOn(GameVersion protocolId) {
        return protocolId.getProtocol() >= ProtocolInfo.v1_2_0;
    }

    @Override
    public boolean canBeActivated() {
        return true;
    }

    @Override
    public boolean onActivate(Level level, Player player, Block block, Block target, BlockFace face, double fx, double fy, double fz) {
        if (block.canPassThrough()) {
            GroundLaunch previous = GROUND_LAUNCH.get();
            GROUND_LAUNCH.set(new GroundLaunch(this, player));
            try {
                // Retain both original virtual hooks before the shooter-aware overload.
                this.spawnFirework(level, block);
            } finally {
                if (previous == null) {
                    GROUND_LAUNCH.remove();
                } else {
                    GROUND_LAUNCH.set(previous);
                }
            }

            if (!player.isCreative()) {
                player.getInventory().decreaseCount(player.getInventory().getHeldItemIndex());
            }

            return true;
        }

        return false;
    }

    @Override
    public boolean onClickAir(Player player, Vector3 directionVector) {
        return this.tryBoostGlidingPlayer(player);
    }

    private boolean tryBoostGlidingPlayer(Player player) {
        if (!(player.getInventory().getChestplateFast() instanceof ItemElytra) || !player.isGliding()) {
            return false;
        }

        this.dropPlayerLeashes(player);
        this.spawnElytraFirework(player.getLevel(), player, player);

        if (!player.isCreative()) {
            this.count--;
        }

        return true;
    }

    private void dropPlayerLeashes(Player player) {
        boolean droppedAnyLeash = false;
        Entity[] entities = player.getLevel().getNearbyEntities(player.getBoundingBox().grow(PLAYER_LEASH_SCAN_RANGE, PLAYER_LEASH_SCAN_RANGE, PLAYER_LEASH_SCAN_RANGE), player);
        for (Entity entity : entities) {
            if (entity instanceof BaseEntity baseEntity && baseEntity.getLeadHolderId() == player.getId()) {
                baseEntity.unleash();
                droppedAnyLeash = true;
            }
        }

        if (droppedAnyLeash) {
            player.getLevel().addLevelSoundEvent(player, LevelSoundEventPacket.SOUND_LEAD_BREAK);
        }
    }

    public void addExplosion(FireworkExplosion explosion) {
        List<DyeColor> colors = explosion.getColors();
        List<DyeColor> fades = explosion.getFades();

        if (colors.isEmpty()) {
            return;
        }
        byte[] clrs = new byte[colors.size()];
        for (int i = 0; i < clrs.length; i++) {
            clrs[i] = (byte) colors.get(i).getDyeData();
        }

        byte[] fds = new byte[fades.size()];
        for (int i = 0; i < fds.length; i++) {
            fds[i] = (byte) fades.get(i).getDyeData();
        }

        CompoundTag namedTag = this.getOrCreateNamedTag();
        CompoundTag fireworks = namedTag.getCompound("Fireworks");
        ListTag<CompoundTag> explosions = fireworks.getList("Explosions", CompoundTag.class);
        CompoundTag tag = new CompoundTag()
                .putByteArray("FireworkColor", clrs)
                .putByteArray("FireworkFade", fds)
                .putBoolean("FireworkFlicker", explosion.flicker)
                .putBoolean("FireworkTrail", explosion.trail)
                .putByte("FireworkType", explosion.type.ordinal());
        fireworks.putList(explosions.add(tag));
        this.setNamedTag(namedTag.putCompound("Fireworks", fireworks));
    }

    public void clearExplosions() {
        CompoundTag namedTag = this.getNamedTag();
        if (namedTag == null || !(namedTag.get("Fireworks") instanceof CompoundTag fireworks)) {
            return;
        }
        if (fireworks.get("Explosions") instanceof ListTag<?> explosions && !explosions.isEmpty()) {
            fireworks.putList(new ListTag<CompoundTag>("Explosions"));
            this.setNamedTag(namedTag);
        }
    }

    public EntityFirework spawnFirework(Level level, Vector3 pos) {
        return spawnFirework(level, pos, null);
    }

    public EntityFirework spawnFirework(Level level, Vector3 pos, @Nullable Vector3 motion) {
        GroundLaunch launch = GROUND_LAUNCH.get();
        Entity shooter = launch != null && launch.item() == this ? launch.shooter() : null;
        return spawnFirework(level, pos, motion, shooter);
    }

    public EntityFirework spawnFirework(Level level, Vector3 pos, @Nullable Vector3 motion, @Nullable Entity shootingEntity) {
        boolean projectile = motion != null;
        CompoundTag nbt = Entity.getDefaultNBT(pos, motion, projectile ? (float) motion.yRotFromDirection() : 0, projectile ? (float) motion.xRotFromDirection() : 0)
                .putCompound("FireworkItem", NBTIO.putItemHelper(this));

        EntityFirework entity = new EntityFirework(level.getChunk(pos.getChunkX(), pos.getChunkZ()), nbt, projectile, shootingEntity);
        entity.spawnToAll();
        return entity;
    }

    public EntityElytraFirework spawnElytraFirework(Level level, Vector3 pos, Player player) {
        CompoundTag nbt = Entity.getDefaultNBT(pos, null, 0, 0)
                .putCompound("FireworkItem", NBTIO.putItemHelper(this));

        EntityElytraFirework entity = new EntityElytraFirework(level.getChunk(pos.getChunkX(), pos.getChunkZ()), nbt, player);
        entity.spawnToAll();
        return entity;
    }

    public int getFlight() {
        int flight = 0;
        Tag tag = this.getNamedTag();
        if (tag != null && (tag = ((CompoundTag)tag).get("Fireworks")) instanceof CompoundTag) {
            flight = ((CompoundTag)tag).getByte("Flight");
        }
        return flight;
    }

    public void setFlight(int flight) {
        CompoundTag compoundTag = this.getNamedTag();
        compoundTag.putCompound("Fireworks", compoundTag.getCompound("Fireworks").putByte("Flight", flight));
        this.setNamedTag(compoundTag);
    }

    public static class FireworkExplosion {

        private final List<DyeColor> colors = new ArrayList<>();
        private final List<DyeColor> fades = new ArrayList<>();
        private boolean flicker = false;
        private boolean trail = false;
        private ExplosionType type = ExplosionType.CREEPER_SHAPED;

        public List<DyeColor> getColors() {
            return this.colors;
        }

        public List<DyeColor> getFades() {
            return this.fades;
        }

        public boolean hasFlicker() {
            return this.flicker;
        }

        public boolean hasTrail() {
            return this.trail;
        }

        public ExplosionType getType() {
            return this.type;
        }

        public FireworkExplosion setFlicker(boolean flicker) {
            this.flicker = flicker;
            return this;
        }

        public FireworkExplosion setTrail(boolean trail) {
            this.trail = trail;
            return this;
        }

        public FireworkExplosion type(ExplosionType type) {
            this.type = type;
            return this;
        }

        public FireworkExplosion addColor(DyeColor color) {
            colors.add(color);
            return this;
        }

        public FireworkExplosion addFade(DyeColor fade) {
            fades.add(fade);
            return this;
        }

        public enum ExplosionType {
            SMALL_BALL,
            LARGE_BALL,
            STAR_SHAPED,
            CREEPER_SHAPED,
            BURST
        }
    }
}
