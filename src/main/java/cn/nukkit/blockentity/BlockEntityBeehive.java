package cn.nukkit.blockentity;

import cn.nukkit.Player;
import cn.nukkit.block.Block;
import cn.nukkit.block.BlockBeehive;
import cn.nukkit.block.BlockFire;
import cn.nukkit.block.BlockLiquid;
import cn.nukkit.entity.Entity;
import cn.nukkit.entity.passive.EntityBee;
import cn.nukkit.level.Level;
import cn.nukkit.level.Position;
import cn.nukkit.level.Sound;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.math.BlockFace;
import cn.nukkit.math.SimpleAxisAlignedBB;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;

public class BlockEntityBeehive extends BlockEntity {

    private static final int CAPACITY = 3;
    private static final int FIRE_CHECK_INTERVAL = 20;
    private List<Occupant> occupants;
    private int fireCheckTicks;

    public BlockEntityBeehive(FullChunk chunk, CompoundTag nbt) {
        super(chunk, nbt);
    }

    @Override
    protected void initBlockEntity() {
        super.initBlockEntity();

        this.occupants = new ArrayList<>(CAPACITY);
        if (!this.namedTag.contains("ShouldSpawnBees")) {
            this.namedTag.putByte("ShouldSpawnBees", 0);
        }

        if (!this.namedTag.contains("Occupants")) {
            this.namedTag.putList(new ListTag<>("Occupants"));
        } else {
            ListTag<CompoundTag> occupantsTag = namedTag.getList("Occupants", CompoundTag.class);
            for (int i = 0; i < occupantsTag.size(); i++) {
                this.occupants.add(new Occupant(occupantsTag.get(i)));
            }
        }

        if (namedTag.contains("HoneyLevel")) {
            setHoneyLevel(namedTag.getByte("HoneyLevel"));
            namedTag.remove("HoneyLevel");
        }

        if (!isEmpty()) {
            scheduleUpdate();
        }
    }

    @Override
    public void saveNBT() {
        super.saveNBT();
        ListTag<CompoundTag> occupantsTag = new ListTag<>("Occupants");
        for (Occupant occupant : occupants) {
            occupantsTag.add(occupant.saveNBT());
        }
        this.namedTag.putList(occupantsTag);
    }

    public int getHoneyLevel() {
        Block block = getBlock();
        if (block instanceof BlockBeehive) {
            return ((BlockBeehive) block).getHoneyLevel();
        } else {
            return 0;
        }
    }

    public void setHoneyLevel(int honeyLevel) {
        Block block = getBlock();
        if (block instanceof BlockBeehive) {
            ((BlockBeehive) block).setHoneyLevel(honeyLevel);
            if (level.setBlock(block, block, true, true)) {
                level.updateComparatorOutputLevelSelective(block, false);
            }
        }
    }

    public boolean addOccupant(Occupant occupant) {
        if (closed || isFull()) {
            return false;
        }
        occupants.add(occupant);
        setDirty();
        scheduleUpdate();
        return true;
    }

    public Occupant addOccupant(Entity entity) {
        if (entity instanceof EntityBee bee) {
            boolean hasNectar = bee.getHasNectar();
            return addOccupant(bee, hasNectar ? 2400 : 600, hasNectar, true);
        } else {
            return addOccupant(entity, 600, false, true);
        }
    }

    public Occupant addOccupant(Entity entity, int ticksLeftToStay) {
        return addOccupant(entity, ticksLeftToStay, entity instanceof EntityBee bee && bee.getHasNectar(), true);
    }

    public Occupant addOccupant(Entity entity, int ticksLeftToStay, boolean hasNectar) {
        return addOccupant(entity, ticksLeftToStay, hasNectar, true);
    }

    public Occupant addOccupant(Entity entity, int ticksLeftToStay, boolean hasNectar, boolean playSound) {
        if (closed || isFull() || entity.isClosed() || !entity.isAlive()) {
            return null;
        }
        entity.saveNBT();
        Occupant occupant = new Occupant(ticksLeftToStay, entity.getSaveId(), entity.namedTag.clone());
        occupant.setHasNectar(hasNectar);
        if (!addOccupant(occupant)) {
            return null;
        }

        if (playSound) {
            level.addSound(this, Sound.BLOCK_BEEHIVE_ENTER);
        }
        entity.close();
        return occupant;
    }

    public Occupant[] getOccupants() {
        return occupants.toArray(Occupant.EMPTY_ARRAY);
    }

    public boolean removeOccupant(Occupant occupant) {
        if (!occupants.remove(occupant)) {
            return false;
        }
        setDirty();
        return true;
    }

    public boolean isHoneyEmpty() {
        return getHoneyLevel() == BlockBeehive.HONEY_LEVEL_MIN;
    }

    public boolean isHoneyFull() {
        return getHoneyLevel() == BlockBeehive.HONEY_LEVEL_MAX;
    }

    public boolean isEmpty() {
        return occupants.isEmpty();
    }

    public boolean isFull() {
        return occupants.size() >= CAPACITY;
    }

    public int getOccupantsCount() {
        return occupants.size();
    }
    
    public boolean isSpawnFaceValid(BlockFace face) {
        Position pos = getSide(face);
        if (pos.y < level.getMinBlockY() || pos.y > level.getMaxBlockY()) {
            return false;
        }
        FullChunk sideChunk = level.getChunkIfLoaded(pos.getChunkX(), pos.getChunkZ());
        if (sideChunk == null || !sideChunk.isGenerated()) {
            return false;
        }
        Block side = level.getBlock(pos, false);
        return side.canPassThrough() && !(side instanceof BlockLiquid) && !(side instanceof BlockFire)
                && level.getBlock(pos, 1, false).isAir();
    }

    public List<BlockFace> scanValidSpawnFaces() {
        return scanValidSpawnFaces(false);
    }

    public List<BlockFace> scanValidSpawnFaces(boolean preferFront) {
        if (preferFront) {
            Block block = getBlock();
            if (block instanceof BlockBeehive) {
                BlockFace beehiveFace = ((BlockBeehive) block).getBlockFace();
                if (isSpawnFaceValid(beehiveFace)) {
                    return Collections.singletonList(beehiveFace);
                }
            }
        }
        
        List<BlockFace> validFaces = new ArrayList<>(4);
        for (int faceIndex = 0; faceIndex < 4; faceIndex++) {
            BlockFace face = BlockFace.fromHorizontalIndex(faceIndex);
            if (isSpawnFaceValid(face)) {
                validFaces.add(face);
            }
        }
        
        return validFaces;
    }

    public Entity spawnOccupant(Occupant occupant, List<BlockFace> validFaces) {
        if (closed) {
            return null;
        }
        boolean emergency = validFaces == null;
        if (emergency) {
            validFaces = emergencyExits();
        }
        if (validFaces.isEmpty()) {
            return null;
        }
        return spawnOccupant(occupant, validFaces, emergency);
    }

    private List<BlockFace> emergencyExits() {
        List<BlockFace> exits = scanValidSpawnFaces();
        if (isSpawnFaceValid(BlockFace.UP)) {
            exits.add(BlockFace.UP);
        }
        if (isSpawnFaceValid(BlockFace.DOWN)) {
            exits.add(BlockFace.DOWN);
        }
        return exits;
    }

    private Entity spawnOccupant(Occupant occupant, List<BlockFace> validFaces, boolean emergency) {
        if (!occupants.contains(occupant)) {
            return null;
        }
        BlockFace face = validFaces.isEmpty() ? null : validFaces.get(ThreadLocalRandom.current().nextInt(validFaces.size()));
        Position pos = (face == null ? this : getSide(face)).add(0.5, 0.25, 0.5);
        FullChunk destination = level.getChunkIfLoaded(pos.getChunkX(), pos.getChunkZ());
        if (destination == null || !destination.isGenerated()) {
            return null;
        }

        CompoundTag data = occupant.getSaveData();
        float yaw = face == null ? 0 : face.getHorizontalAngle();
        Entity.getDefaultNBT(pos, null, yaw, 0).getTags().forEach(data::put);
        if (data.getBoolean("Baby") && data.contains("Age") && !data.getBoolean("AgeLocked")) {
            int age = Math.min(0, data.getShort("Age") + occupant.ticksInHive);
            data.putShort("Age", age).putBoolean("Baby", age < 0);
            if (age == 0) {
                data.putFloat("Scale", 1f);
            }
        }
        data.putShort("InLoveTicks", Math.max(0, data.getShort("InLoveTicks") - occupant.ticksInHive));
        data.putShort("InLoveCooldown", Math.max(0, data.getShort("InLoveCooldown") - occupant.ticksInHive));
        Entity entity = Entity.createEntity(occupant.actorIdentifier, destination, data);
        if (entity == null || entity.isClosed()) {
            return null;
        }
        removeOccupant(occupant);
        level.addSound(this, Sound.BLOCK_BEEHIVE_EXIT);
        if (entity instanceof EntityBee bee) {
            if (!emergency && occupant.hasNectar && occupant.ticksLeftToStay <= 0) {
                if (!isHoneyFull()) {
                    setHoneyLevel(getHoneyLevel() + 1);
                }
                bee.nectarDelivered(this);
            } else {
                bee.leftBeehive(this);
            }
        }
        entity.spawnToAll();
        return entity;
    }

    @Override
    public void onBreak() {
        onBreak(null);
    }

    public void onBreak(Player player) {
        if (closed) {
            return;
        }
        boolean anger = player != null && !player.isCreative() && server.getDifficulty() > 0;
        // 只有拆除时蜂巢本身才会腾空，可在没有出口时原地释放。
        // Only breaking the hive frees its own cell for a trapped occupant.
        List<BlockFace> exits = isEmpty() ? List.of() : emergencyExits();
        for (Occupant occupant : getOccupants()) {
            if (spawnOccupant(occupant, exits, true) instanceof EntityBee bee && anger) {
                bee.setHasNectar(false);
                bee.angerAt(player);
            }
        }
        if (anger) {
            angerNearbyBees(player);
        }
    }

    public void angerBees(Player player) {
        for (Occupant occupant : getOccupants()) {
            if (spawnOccupant(occupant, null) instanceof EntityBee bee) {
                bee.setHasNectar(false);
                bee.angerAt(player);
            }
        }
        angerNearbyBees(player);
    }

    private void angerNearbyBees(Player player) {
        var area = new SimpleAxisAlignedBB(x - 8, y - 6, z - 8, x + 9, y + 7, z + 9);
        for (Entity entity : level.getNearbyEntities(area)) {
            if (entity instanceof EntityBee bee && !bee.isAngry()) {
                bee.angerAt(player);
            }
        }
    }

    public static boolean isShelterTime(Level level) {
        return level.getDimension() == Level.DIMENSION_OVERWORLD && (!level.isDaytime() || level.isRaining());
    }

    public boolean isNearFire() {
        for (BlockFace face : BlockFace.values()) {
            if (level.getBlock(getSide(face), false) instanceof BlockFire) {
                return true;
            }
        }
        return false;
    }

    private void evacuate() {
        for (Occupant occupant : getOccupants()) {
            Entity released = spawnOccupant(occupant, null);
            if (released instanceof EntityBee bee) {
                bee.escapeFire();
            } else if (released == null) {
                // 出口刚打开时仍需先检查火情，避免按正常出巢结算蜂蜜。
                // Recheck fire before a newly opened exit can trigger normal honey delivery.
                occupant.ticksLeftToStay = Math.max(occupant.ticksLeftToStay, FIRE_CHECK_INTERVAL);
            }
        }
    }

    @Override
    public boolean onUpdate() {
        if (closed || isEmpty()) {
            return false;
        }
        if (fireCheckTicks-- <= 0) {
            if (!isBlockEntityValid()) {
                onBreak();
                close();
                return false;
            }
            setDirty();
            fireCheckTicks = FIRE_CHECK_INTERVAL - 1;
            if (isNearFire()) {
                evacuate();
                return !isEmpty();
            }
        }
        boolean shelter = isShelterTime(level);
        List<BlockFace> exits = null;
        for (Occupant occupant : getOccupants()) {
            occupant.ticksInHive++;
            if (occupant.ticksLeftToStay > 0) {
                occupant.ticksLeftToStay--;
            }
            if (occupant.ticksLeftToStay == 0 && !shelter) {
                if (exits == null) {
                    exits = scanValidSpawnFaces(true);
                }
                if (spawnOccupant(occupant, exits) == null) {
                    occupant.ticksLeftToStay = 20;
                }
            } else if (!occupant.isMuted() && ThreadLocalRandom.current().nextDouble() < 0.005) {
                level.addSound(add(0.5, 0, 0.5), occupant.workSound, 1f, occupant.workSoundPitch);
            }
        }
        return !isEmpty();
    }

    @Override
    public boolean isBlockEntityValid() {
        int id = this.getBlock().getId();
        return id == Block.BEEHIVE || id == Block.BEE_NEST;
    }

    public static final class Occupant implements Cloneable {

        public static final Occupant[] EMPTY_ARRAY = new Occupant[0];
        
        private int ticksLeftToStay;
        private int ticksInHive;
        private String actorIdentifier;
        private CompoundTag saveData;
        private Sound workSound = Sound.BLOCK_BEEHIVE_WORK;
        private float workSoundPitch = 1;
        private boolean hasNectar;
        private boolean muted;

        public Occupant(int ticksLeftToStay, String actorIdentifier, CompoundTag saveData) {
            this.ticksLeftToStay = Math.max(0, ticksLeftToStay);
            this.actorIdentifier = actorIdentifier;
            this.saveData = saveData;
        }

        private Occupant(CompoundTag saved) {
            this.ticksLeftToStay = Math.max(0, saved.getInt("TicksLeftToStay"));
            this.ticksInHive = saved.getInt("TicksInHive");
            this.actorIdentifier = saved.getString("ActorIdentifier");
            this.saveData = saved.getCompound("SaveData").clone();
            if (saved.contains("WorkSound")) {
                try {
                    this.workSound = Sound.valueOf(saved.getString("WorkSound"));
                } catch (IllegalArgumentException ignored) {

                }
            }
            if (saved.contains("WorkSoundPitch")) {
                this.workSoundPitch = saved.getFloat("WorkSoundPitch");
            }
            this.hasNectar = saved.getBoolean("HasNectar", saveData.getBoolean("HasNectar"));
            this.muted = saved.getBoolean("Muted");
        }

        public CompoundTag saveNBT() {
            CompoundTag compoundTag = new CompoundTag();
            compoundTag.putString("ActorIdentifier", actorIdentifier)
                    .putInt("TicksLeftToStay", ticksLeftToStay)
                    .putInt("TicksInHive", ticksInHive)
                    .putCompound("SaveData", saveData)
                    .putString("WorkSound", workSound.name())
                    .putFloat("WorkSoundPitch", workSoundPitch)
                    .putBoolean("HasNectar", hasNectar)
                    .putBoolean("Muted", muted);
            return compoundTag;
        }

        public boolean getHasNectar() {
            return hasNectar;
        }

        public void setHasNectar(boolean hasNectar) {
            this.hasNectar = hasNectar;
        }

        public int getTicksLeftToStay() {
            return ticksLeftToStay;
        }

        public void setTicksLeftToStay(int ticksLeftToStay) {
            this.ticksLeftToStay = Math.max(0, ticksLeftToStay);
        }

        public String getActorIdentifier() {
            return actorIdentifier;
        }

        public void setActorIdentifier(String actorIdentifier) {
            this.actorIdentifier = actorIdentifier;
        }

        public CompoundTag getSaveData() {
            return saveData.clone();
        }

        public void setSaveData(CompoundTag saveData) {
            this.saveData = saveData.clone();
        }

        public Sound getWorkSound() {
            return workSound;
        }

        public void setWorkSound(Sound workSound) {
            this.workSound = workSound;
        }

        public float getWorkSoundPitch() {
            return workSoundPitch;
        }

        public void setWorkSoundPitch(float workSoundPitch) {
            this.workSoundPitch = workSoundPitch;
        }

        public boolean isMuted() {
            return muted;
        }

        public void setMuted(boolean muted) {
            this.muted = muted;
        }

        @Override
        public String toString() {
            return "Occupant{" +
                    "ticksLeftToStay=" + ticksLeftToStay +
                    ", actorIdentifier='" + actorIdentifier + '\'' +
                    '}';
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (o == null || getClass() != o.getClass()) return false;
            Occupant occupant = (Occupant) o;
            return ticksLeftToStay == occupant.ticksLeftToStay &&
                    Objects.equals(actorIdentifier, occupant.actorIdentifier) &&
                    Objects.equals(saveData, occupant.saveData);
        }

        @Override
        public int hashCode() {
            return Objects.hash(ticksLeftToStay, actorIdentifier, saveData);
        }

        @Override
        protected Occupant clone() {
            try {
                Occupant occupant = (Occupant) super.clone();
                occupant.saveData = this.saveData.clone();
                return occupant;
            } catch (CloneNotSupportedException e) {
                throw new InternalError("Unexpected exception", e);
            }
        }
    }
}
