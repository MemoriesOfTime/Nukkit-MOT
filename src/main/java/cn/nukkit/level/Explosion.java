package cn.nukkit.level;

import cn.nukkit.Player;
import cn.nukkit.block.Block;
import cn.nukkit.block.BlockID;
import cn.nukkit.block.BlockTNT;
import cn.nukkit.blockentity.BlockEntity;
import cn.nukkit.blockentity.BlockEntityChest;
import cn.nukkit.blockentity.BlockEntityShulkerBox;
import cn.nukkit.entity.Entity;
import cn.nukkit.entity.EntityExplosive;
import cn.nukkit.entity.item.EntityItem;
import cn.nukkit.entity.item.EntityXPOrb;
import cn.nukkit.event.block.BlockExplodeEvent;
import cn.nukkit.event.block.BlockUpdateEvent;
import cn.nukkit.event.entity.*;
import cn.nukkit.event.entity.EntityDamageEvent.DamageCause;
import cn.nukkit.inventory.Inventory;
import cn.nukkit.inventory.InventoryHolder;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemBlock;
import cn.nukkit.level.particle.HugeExplodeSeedParticle;
import cn.nukkit.level.util.ExplosionSource;
import cn.nukkit.level.vibration.VibrationEvent;
import cn.nukkit.level.vibration.VibrationType;
import cn.nukkit.math.*;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.utils.Hash;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

public class Explosion {

    private static final int RAYS = 16;
    private final double STEP_LEN = 0.3d;

    private final Level level;
    private final Position source;
    private final double size;
    private final boolean finiteInputSize;
    private boolean numericalRefusal;
    private double fireSpawnChance;

    private Set<Block> affectedBlocks;
    private Set<Block> fireIgnitions;

    private final ExplosionSource sourceObject;
    private boolean doesDamage = true;

    public Explosion(Position center, double size, Entity sourceObject) {
        this(center, size, new ExplosionSource.EntitySource(sourceObject));
    }

    public Explosion(Position center, double size, Block sourceObject) {
        this(center, size, new ExplosionSource.BlockSource(sourceObject));
    }

    protected Explosion(Position center, double size, ExplosionSource sourceObject) {
        this.level = center.getLevel();
        this.source = center;
        this.finiteInputSize = Double.isFinite(size);
        this.size = Math.max(size, 0);
        this.sourceObject = sourceObject;
    }

    /** Numerical refusal also applies when an entity calls B after ignoring A's result. */
    protected final boolean hasSafeExplosionNumbers(double multiplier, double divisor, double decay) {
        double product = this.size * multiplier;
        double maximumForce = product / divisor;
        double radius = this.size * 2d;
        if (numericalRefusal || !finiteInputSize || !Double.isFinite(product)
                || !Double.isFinite(maximumForce) || !(maximumForce - decay < maximumForce)
                || !Double.isFinite(radius) || !safeBoundingAxis(this.source.x, radius)
                || !safeBoundingAxis(this.source.y, radius) || !safeBoundingAxis(this.source.z, radius)) {
            numericalRefusal = true;
            return false;
        }
        return true;
    }

    private static boolean safeBoundingAxis(double center, double radius) {
        return Double.isFinite(center) && center - radius - 1 > Integer.MIN_VALUE
                && center + radius + 1 < Integer.MAX_VALUE;
    }

    /** Number of ordinary ray steps before this inward ray can first sample provider height. */
    final long emptyHeightRaySteps(double y, double stepY) {
        if (y < this.level.getMinBlockY() && stepY > 0) {
            return Math.max(1L, (long) Math.ceil((this.level.getMinBlockY() - y) / stepY));
        }
        if (y >= (double) this.level.getMaxBlockY() + 1 && stepY < 0) {
            // The upper boundary is exclusive: floor(y) must be at most maxBlockY.
            return Math.max(1L, (long) Math.floor((y - ((double) this.level.getMaxBlockY() + 1))
                    / -stepY) + 1L);
        }
        return 1L;
    }

    /** A custom resistance must not make a ray nonfinite or increase its original force. */
    protected final boolean hasSafeRayForce(double previous, double current, double decay) {
        if (!Double.isFinite(current) || current > previous
                || current > 0 && !(current - decay < current)) {
            numericalRefusal = true;
            return false;
        }
        return true;
    }

    public double getFireSpawnChance() {
        return fireSpawnChance;
    }

    public void setFireSpawnChance(double fireSpawnChance) {
        this.fireSpawnChance = fireSpawnChance;
    }

    public boolean isIncendiary() {
        return fireSpawnChance > 0;
    }

    public void setIncendiary(boolean incendiary) {
        if (!incendiary) {
            fireSpawnChance = 0;
        } else if (fireSpawnChance <= 0) {
            fireSpawnChance = 1.0 / 3.0;
        }
    }

    /**
     * @return bool
     */
    public boolean explode() {
        return explodeA() && explodeB();
    }

    /**
     * Calculates which blocks will be destroyed by this explosion. If {@link #explodeB()} is called without calling this,
     * no blocks will be destroyed.
     *
     * @return {@code true} if success
     */
    public boolean explodeA() {
        if (!hasSafeExplosionNumbers(1.3d, 1d, STEP_LEN * 0.75d)) return false;
        if (this.sourceObject instanceof ExplosionSource.EntitySource entitySource) {
            Entity entity = entitySource.entity();
            if (entity instanceof EntityExplosive) {
                int blockLayer0 = level.getBlockIdAt(entity.getFloorX(), entity.getFloorY(), entity.getFloorZ());
                int blockLayer1 = level.getBlockIdAt(entity.getFloorX(), entity.getFloorY(), entity.getFloorZ(), 1);
                if (Block.isWater(blockLayer0) || Block.isWater(blockLayer1)) {
                    this.doesDamage = false;
                    return true;
                }
            }
        }

        if (this.size < 0.1) {
            return false;
        }

        if (affectedBlocks == null) {
            affectedBlocks = new LinkedHashSet<>();
        }

        boolean incendiary = fireSpawnChance > 0;
        if (incendiary && fireIgnitions == null) {
            fireIgnitions = new LinkedHashSet<>();
        }

        ThreadLocalRandom random = ThreadLocalRandom.current();
        Vector3 vector = new Vector3(0, 0, 0);
        Vector3 vBlock = new Vector3(0, 0, 0);

        int mRays = RAYS - 1;
        for (int i = 0; i < RAYS; ++i) {
            for (int j = 0; j < RAYS; ++j) {
                for (int k = 0; k < RAYS; ++k) {
                    if (i == 0 || i == mRays || j == 0 || j == mRays || k == 0 || k == mRays) {
                        vector.setComponents((double) i / mRays * 2d - 1, (double) j / mRays * 2d - 1, (double) k / mRays * 2d - 1);
                        double len = vector.length();
                        vector.setComponents((vector.x / len) * STEP_LEN, (vector.y / len) * STEP_LEN, (vector.z / len) * STEP_LEN);
                        double pointerX = this.source.x;
                        double pointerY = this.source.y;
                        double pointerZ = this.source.z;

                        for (double blastForce = this.size * random.nextDouble(0.7, 1.3); blastForce > 0; blastForce -= STEP_LEN * 0.75d) {
                            double previousBlastForce = blastForce;
                            int x = (int) pointerX;
                            int y = (int) pointerY;
                            int z = (int) pointerZ;
                            vBlock.setComponents(
                                    pointerX >= x ? x : x - 1,
                                    pointerY >= y ? y : y - 1,
                                    pointerZ >= z ? z : z - 1
                            );
                            if (!this.level.isYInRange((int) vBlock.y)) {
                                if (vBlock.y < level.getMinBlockY() && vector.y <= 0
                                        || vBlock.y > level.getMaxBlockY() && vector.y >= 0) {
                                    break;
                                }
                                // Preserve the ordinary final step and its loop decay, skipping only
                                // empty samples that cannot read a block or invoke a callback.
                                long skipped = emptyHeightRaySteps(pointerY, vector.y) - 1L;
                                double emptyDecay = skipped * (STEP_LEN * 0.75d);
                                if (emptyDecay >= blastForce) {
                                    break;
                                }
                                blastForce -= emptyDecay;
                                pointerX += vector.x * skipped;
                                pointerY += vector.y * skipped;
                                pointerZ += vector.z * skipped;
                            } else {
                                Block block = this.level.getBlock(vBlock);
                                if (!block.isAir()) {
                                    Block layer1 = block.getLevelBlockAtLayer(1);
                                    double resistance = Math.max(block.getResistance(), layer1.getResistance());
                                    blastForce -= (resistance / 5 + 0.3d) * STEP_LEN;
                                    if (blastForce > 0) {
                                        if (this.affectedBlocks.add(block)) {
                                            if (incendiary && random.nextDouble() <= fireSpawnChance) {
                                                this.fireIgnitions.add(block);
                                            }
                                            if (!layer1.isAir()) {
                                                this.affectedBlocks.add(layer1);
                                            }
                                        }
                                    }
                                }
                            }
                            if (!hasSafeRayForce(previousBlastForce, blastForce, STEP_LEN * 0.75d)) return false;
                            pointerX += vector.x;
                            pointerY += vector.y;
                            pointerZ += vector.z;
                        }
                    }
                }
            }
        }
        return true;
    }

    /**
     * Executes the explosion's effects on the world. This includes destroying blocks (if any),
     * harming and knocking back entities, and creating sounds and particles.
     *
     * @return {@code false} if explosion was canceled, otherwise {@code true}
     */
    public boolean explodeB() {
        if (!hasSafeExplosionNumbers(1.3d, 1d, STEP_LEN * 0.75d)) return false;
        LongOpenHashSet updateBlocks = null;
        Vector3 sourceVec = this.source.floor();
        double yield = (1d / this.size) * 100d;

        if (affectedBlocks == null) {
            affectedBlocks = new LinkedHashSet<>();
        }

        if (this.sourceObject instanceof ExplosionSource.EntitySource entitySource) {
            Entity exploder = entitySource.entity();
            List<Block> affectedBlocksList = new ArrayList<>(this.affectedBlocks);
            EntityExplodeEvent ev = new EntityExplodeEvent(exploder, this.source, affectedBlocksList, yield);
            ev.setIgnitions(fireIgnitions == null ? new LinkedHashSet<>(0) : fireIgnitions);
            this.level.getServer().getPluginManager().callEvent(ev);
            if (ev.isCancelled()) return false;
            yield = ev.getYield();
            affectedBlocks.clear();
            affectedBlocks.addAll(ev.getBlockList());
            fireIgnitions = ev.getIgnitions();
        } else if (this.sourceObject instanceof ExplosionSource.BlockSource blockSource) {
            BlockExplodeEvent ev = new BlockExplodeEvent(blockSource.block(), this.source, this.affectedBlocks,
                    fireIgnitions == null ? new LinkedHashSet<>(0) : fireIgnitions, yield, this.fireSpawnChance);
            this.level.getServer().getPluginManager().callEvent(ev);
            if (ev.isCancelled()) return false;
            yield = ev.getYield();
            affectedBlocks = ev.getAffectedBlocks();
            fireIgnitions = ev.getIgnitions();
        }

        if (!hasSafeExplosionNumbers(1.3d, 1d, STEP_LEN * 0.75d)) return false;

        double explosionSize = this.size * 2d;
        AxisAlignedBB explosionBB = new SimpleAxisAlignedBB(
                NukkitMath.floorDouble(this.source.x - explosionSize - 1),
                NukkitMath.floorDouble(this.source.y - explosionSize - 1),
                NukkitMath.floorDouble(this.source.z - explosionSize - 1),
                NukkitMath.ceilDouble(this.source.x + explosionSize + 1),
                NukkitMath.ceilDouble(this.source.y + explosionSize + 1),
                NukkitMath.ceilDouble(this.source.z + explosionSize + 1)
        );

        Entity[] nearbyEntities = this.level.getNearbyEntities(explosionBB,
                this.sourceObject instanceof ExplosionSource.EntitySource es ? es.entity() : null);

        for (Entity entity : nearbyEntities) {
            double distance = entity.distance(this.source) / explosionSize;
            if (distance > 1) continue;

            Vector3 motion = entity.subtract(this.source).normalize();
            float blockDensity = 1 - level.getBlockDensity(this.source, entity.boundingBox);
            double force = this.size * 2.0;
            double d = entity.distance(sourceVec) / force;
            double impact = (1.0 - d) * blockDensity;
            float damage = this.doesDamage ? (float) ((impact * impact + impact) / 2.0 * 7.0 * force + 1.0) : 0f;

            EntityDamageEvent damageEvent;
            if (this.sourceObject instanceof ExplosionSource.EntitySource es) {
                damageEvent = new EntityDamageByEntityEvent(es.entity(), entity, DamageCause.ENTITY_EXPLOSION, damage);
            } else if (this.sourceObject instanceof ExplosionSource.BlockSource bs) {
                damageEvent = new EntityDamageByBlockEvent(bs.block(), entity, DamageCause.BLOCK_EXPLOSION, damage);
            } else {
                damageEvent = new EntityDamageEvent(entity, DamageCause.BLOCK_EXPLOSION, damage);
            }
            entity.attack(damageEvent);

            if (!(entity instanceof EntityItem || entity instanceof EntityXPOrb)) {
                entity.motionX += motion.x * impact;
                entity.motionY += motion.y * impact;
                entity.motionZ += motion.z * impact;
            }
        }

        ItemBlock air = new ItemBlock(Block.get(BlockID.AIR));
        List<Vector3> smokePositions = new ArrayList<>();
        ThreadLocalRandom random = ThreadLocalRandom.current();

        for (Block originalBlock : new ArrayList<>(this.affectedBlocks)) {
            Block currentBlock = this.level.getBlock(originalBlock.getFloorX(), originalBlock.getFloorY(), originalBlock.getFloorZ(), originalBlock.layer);

            if (currentBlock.isAir() || currentBlock.getFullId() != originalBlock.getFullId()) {
                continue;
            }

            if (currentBlock instanceof BlockTNT tnt) {
                Entity exploder = (this.sourceObject instanceof ExplosionSource.EntitySource es) ? es.entity() : null;
                if (!tnt.primeAccepted(random.nextInt(10, 31), exploder)) continue;
            } else {
                if (!this.removeAndDropExplosionBlock(currentBlock, air, yield, random, true, true, false)) continue;
            }

            if (random.nextInt(8) == 0) {
                smokePositions.add(currentBlock);
            }

            if (currentBlock.layer == 0) {
                Vector3 pos = new Vector3(currentBlock.x, currentBlock.y, currentBlock.z);
                for (BlockFace side : BlockFace.values()) {
                    Vector3 sideBlock = pos.getSide(side);
                    long index = Hash.hashBlock(sideBlock.getFloorX(), sideBlock.getFloorY(), sideBlock.getFloorZ());
                    if (!this.affectedBlocks.contains(sideBlock) && (updateBlocks == null || !updateBlocks.contains(index))) {
                        this.processBlockUpdate(sideBlock);
                        Block layer1 = this.level.getBlock(sideBlock, 1);
                        if (!layer1.isAir()) {
                            this.processBlockUpdate(layer1);
                        }
                        if (updateBlocks == null) {
                            updateBlocks = new LongOpenHashSet();
                        }
                        updateBlocks.add(index);
                    }
                }
            }
        }

        if (fireIgnitions != null) {
            for (Vector3 pos : fireIgnitions) {
                Block toIgnite = level.getBlock(pos);
                if (toIgnite.isAir() && toIgnite.down().isSolid(BlockFace.UP)) {
                    level.setBlock(toIgnite, Block.get(BlockID.FIRE));
                }
            }
        }

        int count = smokePositions.size();
        CompoundTag data = new CompoundTag(new Object2ObjectOpenHashMap<>(count, 0.999999f))
                .putFloat("originX", (float) this.source.x)
                .putFloat("originY", (float) this.source.y)
                .putFloat("originZ", (float) this.source.z)
                .putFloat("radius", (float) this.size)
                .putInt("size", count);
        for (int i = 0; i < count; i++) {
            Vector3 pos = smokePositions.get(i);
            String prefix = "pos" + i;
            data.putFloat(prefix + "x", (float) pos.x);
            data.putFloat(prefix + "y", (float) pos.y);
            data.putFloat(prefix + "z", (float) pos.z);
        }

        this.level.addParticle(new HugeExplodeSeedParticle(this.source));
        this.level.addSound(this.source, Sound.RANDOM_EXPLODE);

        Object initiator = null;
        if (this.sourceObject instanceof ExplosionSource.EntitySource entitySource) {
            initiator = entitySource.entity();
        } else if (this.sourceObject instanceof ExplosionSource.BlockSource blockSource) {
            initiator = blockSource.block();
        }
        this.level.getVibrationManager().callVibrationEvent(new VibrationEvent(initiator, this.source.clone(), VibrationType.EXPLODE));

        return true;
    }

    private void processBlockUpdate(Vector3 pos) {
        Block block = this.level.getBlock(pos);
        BlockUpdateEvent ev = new BlockUpdateEvent(block);
        this.level.getServer().getPluginManager().callEvent(ev);
        if (!ev.isCancelled()) {
            ev.getBlock().onUpdate(Level.BLOCK_UPDATE_NORMAL);
        }
    }

    /**
     * Removes an exploded block before publishing any container or block drops so refused
     * removals or reentrant callbacks cannot duplicate items.
     */
    protected final boolean removeAndDropExplosionBlock(
            Block currentBlock,
            Item tool,
            double yield,
            ThreadLocalRandom random,
            boolean allowContainerLoot,
            boolean allowBlockDrops,
            boolean useSetBlockAt
    ) {
        Level targetLevel = currentBlock.getLevel() != null ? currentBlock.getLevel() : this.level;
        // Block entities belong to the primary layer, even if a secondary block shares its position.
        BlockEntity blockEntity = currentBlock.layer == 0 ? targetLevel.getBlockEntity(currentBlock) : null;
        Item shulkerDrop = null;
        Item[] blockDrops = null;
        if (blockEntity instanceof BlockEntityShulkerBox && allowContainerLoot) {
            shulkerDrop = currentBlock.toItem();
        } else if (!(blockEntity instanceof InventoryHolder) && allowBlockDrops && random.nextDouble() * 100 < yield) {
            // Capture drops before block removal and blockEntity.close() so entity-backed blocks
            // (flower pot, decorated pot, item frame, etc.) can still read their block entity state.
            blockDrops = currentBlock.getDrops(tool);
        }

        if (useSetBlockAt) {
            if (!targetLevel.setBlockAtLayer(currentBlock.getFloorX(), currentBlock.getFloorY(),
                    currentBlock.getFloorZ(), currentBlock.layer, BlockID.AIR, 0)) {
                return false;
            }
        } else {
            Vector3 blockPos = new Vector3(currentBlock.getFloorX(), currentBlock.getFloorY(), currentBlock.getFloorZ());
            if (!targetLevel.setBlock(blockPos, currentBlock.layer, Block.get(BlockID.AIR))) {
                return false;
            }
        }

        Vector3 dropPos = currentBlock.add(0.5, 0.5, 0.5);
        if (blockEntity instanceof InventoryHolder inventoryHolder) {
            if (blockEntity instanceof BlockEntityShulkerBox) {
                Inventory shulkerInventory = inventoryHolder.getInventory();
                if (shulkerInventory != null) {
                    shulkerInventory.clearAll();
                }
                blockEntity.close();
                if (shulkerDrop != null && !shulkerDrop.isNull()) {
                    targetLevel.dropItem(dropPos, shulkerDrop);
                }
            } else {
                Inventory sourceInventory = detachExplosionContainerInventory(blockEntity, inventoryHolder);
                List<Item> acceptedDrops = drainAcceptedInventoryDrops(sourceInventory);
                blockEntity.close();
                if (allowContainerLoot) {
                    for (Item drop : acceptedDrops) {
                        targetLevel.dropItem(dropPos, drop);
                    }
                }
            }
            return true;
        }

        if (blockEntity != null) {
            blockEntity.close();
        }

        if (blockDrops != null) {
            for (Item drop : blockDrops) {
                targetLevel.dropItem(dropPos, drop);
            }
        }
        return true;
    }

    private static Inventory detachExplosionContainerInventory(BlockEntity blockEntity, InventoryHolder holder) {
        if (blockEntity instanceof BlockEntityChest chest) {
            if (chest.namedTag != null && chest.isPaired()) {
                Inventory combined = chest.getInventory();
                if (combined != null) {
                    for (Player viewer : new HashSet<>(combined.getViewers())) {
                        viewer.removeWindow(combined);
                    }
                }
                chest.unpair();
            }
            return chest.getRealInventory();
        }
        return holder.getInventory();
    }

    private static List<Item> drainAcceptedInventoryDrops(Inventory inventory) {
        if (inventory == null) {
            return List.of();
        }
        List<Integer> slots = new ArrayList<>(inventory.getContents().keySet());
        if (slots.isEmpty()) {
            return List.of();
        }
        List<Item> acceptedDrops = new ArrayList<>(slots.size());
        for (int slot : slots) {
            Item current = inventory.getItem(slot);
            if (current == null || current.isNull() || current.getCount() <= 0) {
                continue;
            }
            Item copy = current.clone();
            if (inventory.clear(slot) && inventory.getItem(slot).isNull()) {
                acceptedDrops.add(copy);
            }
        }
        return acceptedDrops;
    }
}
