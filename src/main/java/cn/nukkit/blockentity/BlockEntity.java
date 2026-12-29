package cn.nukkit.blockentity;

import cn.nukkit.Server;
import cn.nukkit.block.Block;
import cn.nukkit.level.Position;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.persistence.PersistentDataContainer;
import cn.nukkit.level.persistence.impl.PersistentDataContainerBlockWrapper;
import cn.nukkit.math.Vector3;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.utils.ChunkException;
import com.google.common.collect.BiMap;
import com.google.common.collect.HashBiMap;
import org.jetbrains.annotations.Nullable;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.lang.reflect.Constructor;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * @author MagicDroidX
 */
public abstract class BlockEntity extends Position {

    //WARNING: DO NOT CHANGE ANY NAME HERE, OR THE CLIENT WILL CRASH
    public static final String CHEST = "Chest";
    public static final String ENDER_CHEST = "EnderChest";
    public static final String FURNACE = "Furnace";
    public static final String BLAST_FURNACE = "BlastFurnace";
    public static final String SMOKER = "Smoker";
    public static final String SIGN = "Sign";
    public static final String MOB_SPAWNER = "MobSpawner";
    public static final String ENCHANT_TABLE = "EnchantTable";
    public static final String SKULL = "Skull";
    public static final String FLOWER_POT = "FlowerPot";
    public static final String BREWING_STAND = "BrewingStand";
    public static final String DAYLIGHT_DETECTOR = "DaylightDetector";
    public static final String MUSIC = "Music";
    public static final String ITEM_FRAME = "ItemFrame";
    public static final String GLOW_ITEM_FRAME = "GlowItemFrame";
    public static final String CAULDRON = "Cauldron";
    public static final String BEACON = "Beacon";
    public static final String PISTON_ARM = "PistonArm";
    public static final String MOVING_BLOCK = "MovingBlock";
    public static final String COMPARATOR = "Comparator";
    public static final String COMMAND_BLOCK = "CommandBlock";
    public static final String HOPPER = "Hopper";
    public static final String BED = "Bed";
    public static final String JUKEBOX = "Jukebox";
    public static final String SHULKER_BOX = "ShulkerBox";
    public static final String BANNER = "Banner";
    public static final String LECTERN = "Lectern";
    public static final String BEEHIVE = "Beehive";
    public static final String DROPPER = "Dropper";
    public static final String DISPENSER = "Dispenser";
    public static final String BARREL = "Barrel";
    public static final String CAMPFIRE = "Campfire";
    public static final String BELL = "Bell";
    public static final String END_GATEWAY = "EndGateway";
    public static final String DECORATED_POT = "DecoratedPot";
    public static final String TARGET = "Target";
    public static final String BRUSHABLE_BLOCK = "BrushableBlock";
    public static final String CONDUIT = "Conduit";
    public static final String HANGING_SIGN = "HangingSign";
    public static final String POTENT_SULFUR = "PotentSulfur";
    public static final String CHISELED_BOOKSHELF = "ChiseledBookshelf";
    public static final String CRAFTER = "Crafter";
    public static final String JIGSAW = "JigsawBlock";
    public static final String TRIAL_SPAWNER = "TrialSpawner";
    public static final String VAULT = "Vault";
    public static final String SHELF = "Shelf";
    public static final String STRUCTURE_BLOCK = "StructureBlock";
    public static final String CREAKING_HEART = "CreakingHeart";
    public static final String COPPER_GOLEM_STATUE = "CopperGolemStatue";
    public static final String SCULK_SENSOR = "SculkSensor";
    public static final String CALIBRATED_SCULK_SENSOR = "CalibratedSculkSensor";
    public static final String SCULK_SHRIEKER = "SculkShrieker";
    public static final String LODESTONE = "Lodestone";

    // Not a vanilla block entity
    public static final String PERSISTENT_CONTAINER = "PersistentContainer";

    // volatile + CAS：并行 tick 下并发构造，非原子 count++ 会复用 ID；public 兼容插件直写
    public static volatile long count = 1;
    private static final VarHandle COUNT = getCountHandle();

    private static VarHandle getCountHandle() {
        try {
            return MethodHandles.lookup().findStaticVarHandle(BlockEntity.class, "count", long.class);
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    public static long nextBlockEntityId() {
        long prev, next;
        do {
            prev = count;
            next = prev + 1;
        } while (!COUNT.compareAndSet(prev, next));
        return prev;
    }

    private static final BiMap<String, Class<? extends BlockEntity>> knownBlockEntities = HashBiMap.create(30);

    public FullChunk chunk;
    public String name;
    public long id;

    public boolean movable;

    public final AtomicBoolean scheduledForBlockEntityUpdate = new AtomicBoolean(false);

    public volatile boolean closed = false;
    public CompoundTag namedTag;
    protected Server server;

    private PersistentDataContainer persistentContainer;

    public BlockEntity(FullChunk chunk, CompoundTag nbt) {
        if (chunk == null || chunk.getProvider() == null) {
            throw new ChunkException("Invalid garbage chunk given to BlockEntity");
        }

        this.server = chunk.getProvider().getLevel().getServer();
        this.chunk = chunk;
        this.setLevel(chunk.getProvider().getLevel());
        this.namedTag = nbt;
        this.name = "";
        this.id = nextBlockEntityId();
        this.x = this.namedTag.getInt("x");
        this.y = this.namedTag.getInt("y");
        this.z = this.namedTag.getInt("z");
        this.movable = this.namedTag.getBoolean("isMovable", true);

        this.initBlockEntity();

        this.chunk.addBlockEntity(this);
        this.getLevel().addBlockEntity(this);
    }

    protected void initBlockEntity() {}

    public static BlockEntity createBlockEntity(String type, Position pos, CompoundTag nbt, Object... args) {
        return createBlockEntity(type, pos.getLevel().getChunk(pos.getFloorX() >> 4, pos.getFloorZ() >> 4), nbt, args);
    }

    public static BlockEntity createBlockEntity(String type, FullChunk chunk, CompoundTag nbt, Object... args) {
        BlockEntity blockEntity = null;

        Class<? extends BlockEntity> clazz = knownBlockEntities.get(type);
        if (clazz != null) {
            for (Constructor<?> constructor : clazz.getConstructors()) {
                if (blockEntity != null) {
                    break;
                }

                if (constructor.getParameterCount() != (args == null ? 2 : args.length + 2)) {
                    continue;
                }

                try {
                    if (args == null || args.length == 0) {
                        blockEntity = (BlockEntity) constructor.newInstance(chunk, nbt);
                    } else {
                        Object[] objects = new Object[args.length + 2];

                        objects[0] = chunk;
                        objects[1] = nbt;
                        System.arraycopy(args, 0, objects, 2, args.length);
                        blockEntity = (BlockEntity) constructor.newInstance(objects);

                    }
                } catch (Exception ignored) {}
            }
        } else {
            Server.getInstance().getLogger().warning("Tried to create block entity that doesn't exists: " + type);
        }

        return blockEntity;
    }

    public static boolean registerBlockEntity(String name, Class<? extends BlockEntity> c) {
        if (c == null) {
            return false;
        }

        knownBlockEntities.put(name, c);
        return true;
    }

    public final String getSaveId() {
        return knownBlockEntities.inverse().get(getClass());
    }

    public long getId() {
        return id;
    }

    public void saveNBT() {
        this.namedTag.putString("id", this.getSaveId());
        this.namedTag.putInt("x", (int) this.getX());
        this.namedTag.putInt("y", (int) this.getY());
        this.namedTag.putInt("z", (int) this.getZ());
        this.namedTag.putBoolean("isMovable", this.movable);
    }

    @Nullable
    public CompoundTag getCleanedNBT() {
        this.saveNBT();
        CompoundTag tag = this.namedTag.clone();
        tag.remove("x").remove("y").remove("z").remove("id");
        if (!tag.getTags().isEmpty()) {
            return tag;
        } else {
            return null;
        }
    }

    public Block getBlock() {
        return this.getLevelBlock();
    }

    public abstract boolean isBlockEntityValid();

    public boolean onUpdate() {
        return false;
    }

    public final void scheduleUpdate() {
        if (this.level.isBeingConverted) {
            return;
        }
        this.level.scheduleBlockEntityUpdate(this);
    }

    public void close() {
        if (!this.closed) {
            this.closed = true;
            if (this.chunk != null) {
                this.chunk.removeBlockEntity(this);
            }
            if (this.level != null) {
                this.level.removeBlockEntity(this);
            }
            this.level = null;
        }
    }

    public void onBreak() {}

    public void setDirty() {
        chunk.setChanged();
    }

    public String getName() {
        return name;
    }

    public boolean isMovable() {
        return movable;
    }

    public static CompoundTag getDefaultCompound(Vector3 pos, String id) {
        return new CompoundTag()
                .putString("id", id)
                .putInt("x", pos.getFloorX())
                .putInt("y", pos.getFloorY())
                .putInt("z", pos.getFloorZ());
    }

    public PersistentDataContainer getPersistentDataContainer() {
        if (this.persistentContainer == null) {
            this.persistentContainer = new PersistentDataContainerBlockWrapper(this);
        }
        return this.persistentContainer;
    }

    public boolean hasPersistentDataContainer() {
        return !this.getPersistentDataContainer().isEmpty();
    }

    public void onReplacedWith(BlockEntity blockEntity) {
        blockEntity.getPersistentDataContainer().setStorage(this.getPersistentDataContainer().getStorage().clone());
    }

    /**
     * Instance identity. A {@link BlockEntity} is uniquely identified by its runtime instance, not
     * by class + coordinates — otherwise a tile removed and recreated at the same position would be
     * treated as the same object by collections (e.g. the sculk vibration listener set), routing
     * callbacks to the stale, closed instance. Pair with {@link #hashCode()} (identity-based) so
     * every collection membership check matches actual lifecycle.
     */
    @Override
    public boolean equals(Object obj) {
        return this == obj;
    }

    @Override
    public int hashCode() {
        return System.identityHashCode(this);
    }

    public boolean canSaveToStorage() {
        return !this.closed;
    }

    protected int getBlockIdIfLoaded(int bx, int by, int bz) {
        if (!this.level.isYInRange(by)) {
            return 0;
        }

        int cx = bx >> 4;
        int cz = bz >> 4;
        FullChunk fullChunk = this.chunk;
        if (fullChunk == null || cx != fullChunk.getX() || cz != fullChunk.getZ()) {
            fullChunk = level.getChunkIfLoaded(cx, cz);
            if (fullChunk == null) {
                return -1;
            }
        }
        return fullChunk.getBlockId(bx & 0x0f, by, bz & 0x0f);
    }
}
