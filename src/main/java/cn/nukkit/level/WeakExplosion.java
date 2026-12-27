package cn.nukkit.level;

import cn.nukkit.block.Block;
import cn.nukkit.block.BlockDecoratedPot;
import cn.nukkit.block.BlockID;
import cn.nukkit.block.BlockTNT;
import cn.nukkit.blockentity.BlockEntity;
import cn.nukkit.blockentity.BlockEntityShulkerBox;
import cn.nukkit.entity.Entity;
import cn.nukkit.entity.EntityExplosive;
import cn.nukkit.entity.item.EntityItem;
import cn.nukkit.entity.item.EntityXPOrb;
import cn.nukkit.event.block.BlockUpdateEvent;
import cn.nukkit.event.entity.EntityDamageByBlockEvent;
import cn.nukkit.event.entity.EntityDamageByEntityEvent;
import cn.nukkit.event.entity.EntityDamageEvent;
import cn.nukkit.event.entity.EntityDamageEvent.DamageCause;
import cn.nukkit.event.entity.EntityExplodeEvent;
import cn.nukkit.inventory.InventoryHolder;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemBlock;
import cn.nukkit.level.particle.HugeExplodeSeedParticle;
import cn.nukkit.level.util.ExplosionSource;
import cn.nukkit.math.*;
import cn.nukkit.network.protocol.LevelSoundEventPacket;
import cn.nukkit.utils.Hash;
import cn.nukkit.utils.Utils;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;

import java.util.ArrayList;
import java.util.List;

/**
 * Explosion that can't break stone (for fireballs)
 */
public class WeakExplosion extends Explosion {

    private final Level level;
    private final Position source;
    private final double size;
    private final ExplosionSource sourceObject;
    private final Entity excludedEntity;
    private boolean doesDamage = true;
    private List<Block> affectedBlocks = new ArrayList<>();

    public WeakExplosion(Position center, double size, Entity sourceObject) {
        this(center, size, new ExplosionSource.EntitySource(sourceObject));
    }

    /** Keep damage attribution separate from the physical projectile excluded from the blast. */
    public WeakExplosion(Position center, double size, Entity sourceObject, Entity excludedEntity) {
        this(center, size, new ExplosionSource.EntitySource(sourceObject), excludedEntity);
    }

    protected WeakExplosion(Position center, double size, ExplosionSource sourceObject) {
        this(center, size, sourceObject,
                sourceObject instanceof ExplosionSource.EntitySource es ? es.entity() : null);
    }

    private WeakExplosion(Position center, double size, ExplosionSource sourceObject, Entity excludedEntity) {
        super(center, size, sourceObject);
        this.level = center.getLevel();
        this.source = center;
        this.size = Math.max(size, 0);
        this.sourceObject = sourceObject;
        this.excludedEntity = excludedEntity;
    }

    @Override
    public boolean explodeA() {
        if (!hasSafeExplosionNumbers(1300d, 1000d, 0.22499999999999998)) return false;
        if (this.sourceObject instanceof ExplosionSource.EntitySource entitySource) {
            Entity entity = entitySource.entity();
            if (entity instanceof EntityExplosive && entity.isInsideOfWater()) {
                this.doesDamage = false;
                return true;
            }
        }

        if (this.size < 0.1) return false;
        if (!level.getServer().explosionBreakBlocks) return true;

        Vector3 vector = new Vector3(0, 0, 0);
        Vector3 vBlock = new Vector3(0, 0, 0);
        for (int i = 0; i < 16; ++i) {
            for (int j = 0; j < 16; ++j) {
                for (int k = 0; k < 16; ++k) {
                    if (i == 0 || i == 15 || j == 0 || j == 15 || k == 0 || k == 15) {
                        vector.setComponents((double) i / (double) 15 * 2d - 1, (double) j / (double) 15 * 2d - 1, (double) k / (double) 15 * 2d - 1);
                        double len = vector.length();
                        vector.setComponents((vector.x / len) * 0.3d, (vector.y / len) * 0.3d, (vector.z / len) * 0.3d);
                        double pointerX = this.source.x;
                        double pointerY = this.source.y;
                        double pointerZ = this.source.z;
                        for (double blastForce = this.size * (Utils.random.nextInt(700, 1301)) / 1000d; blastForce > 0; blastForce -= 0.22499999999999998) {
                            double previousBlastForce = blastForce;
                            int x = (int) pointerX;
                            int y = (int) pointerY;
                            int z = (int) pointerZ;
                            vBlock.x = pointerX >= x ? x : x - 1;
                            vBlock.y = pointerY >= y ? y : y - 1;
                            vBlock.z = pointerZ >= z ? z : z - 1;
                            if (!level.isYInRange(vBlock.y)) {
                                if (vBlock.y < level.getMinBlockY() && vector.y <= 0
                                        || vBlock.y > level.getMaxBlockY() && vector.y >= 0) {
                                    break;
                                }
                                // Preserve the ordinary final step and its loop decay, skipping only
                                // empty samples that cannot read a block or invoke a callback.
                                long skipped = emptyHeightRaySteps(pointerY, vector.y) - 1L;
                                double emptyDecay = skipped * (0.22499999999999998);
                                if (emptyDecay >= blastForce) {
                                    break;
                                }
                                blastForce -= emptyDecay;
                                pointerX += vector.x * skipped;
                                pointerY += vector.y * skipped;
                                pointerZ += vector.z * skipped;
                            } else {
                                Block block = this.level.getBlock(vBlock);
                                if (block.getId() != 0 && block.getResistance() < 20) {
                                    blastForce -= (block.getResistance() / 5 + 0.3d) * 0.3d;
                                    if (blastForce > 0) {
                                        if (!this.affectedBlocks.contains(block)) {
                                            this.affectedBlocks.add(block);
                                        }
                                    }
                                }
                            }
                            if (!hasSafeRayForce(previousBlastForce, blastForce, 0.22499999999999998)) return false;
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

    @Override
    public boolean explodeB() {
        if (!hasSafeExplosionNumbers(1300d, 1000d, 0.22499999999999998)) return false;
        LongOpenHashSet updateBlocks = null;
        double yield = (1d / this.size) * 100d;
        if (this.sourceObject instanceof ExplosionSource.EntitySource entitySource) {
            Entity exploder = entitySource.entity();
            EntityExplodeEvent ev = new EntityExplodeEvent(exploder, this.source, this.affectedBlocks, yield);
            this.level.getServer().getPluginManager().callEvent(ev);
            if (ev.isCancelled()) {
                return false;
            } else {
                yield = ev.getYield();
                this.affectedBlocks = ev.getBlockList();
            }
        }

        if (!hasSafeExplosionNumbers(1300d, 1000d, 0.22499999999999998)) return false;

        double explosionSize = this.size * 2d;
        double minX = NukkitMath.floorDouble(this.source.x - explosionSize - 1);
        double maxX = NukkitMath.ceilDouble(this.source.x + explosionSize + 1);
        double minY = NukkitMath.floorDouble(this.source.y - explosionSize - 1);
        double maxY = NukkitMath.ceilDouble(this.source.y + explosionSize + 1);
        double minZ = NukkitMath.floorDouble(this.source.z - explosionSize - 1);
        double maxZ = NukkitMath.ceilDouble(this.source.z + explosionSize + 1);
        AxisAlignedBB explosionBB = new SimpleAxisAlignedBB(minX, minY, minZ, maxX, maxY, maxZ);

        Entity[] list = this.level.getNearbyEntities(explosionBB, this.excludedEntity);

        for (Entity entity : list) {
            double distance = entity.distance(this.source) / explosionSize;
            if (distance <= 1) {
                Vector3 motion = entity.subtract(this.source).normalize();
                int exposure = 1;
                double impact = (1 - distance) * exposure;
                int damage = this.doesDamage ? (int) (((impact * impact + impact) / 2) * 5 * explosionSize + 1) : 0;

                if (this.sourceObject instanceof ExplosionSource.EntitySource es) {
                    entity.attack(new EntityDamageByEntityEvent(es.entity(), entity, DamageCause.ENTITY_EXPLOSION, damage));
                } else if (this.sourceObject instanceof ExplosionSource.BlockSource bs) {
                    entity.attack(new EntityDamageByBlockEvent(bs.block(), entity, DamageCause.BLOCK_EXPLOSION, damage));
                } else {
                    entity.attack(new EntityDamageEvent(entity, DamageCause.BLOCK_EXPLOSION, damage));
                }

                if (!(entity instanceof EntityItem || entity instanceof EntityXPOrb)) {
                    entity.setMotion(motion.multiply(impact));
                }
            }
        }

        ItemBlock air = new ItemBlock(Block.get(BlockID.AIR));
        BlockEntity container;

        for (Block block : this.affectedBlocks) {
            if (block instanceof BlockTNT tnt) {
                Entity exploder = (this.sourceObject instanceof ExplosionSource.EntitySource es) ? es.entity() : null;
                tnt.prime(Utils.rand(10, 30), exploder);
            } else if (block instanceof BlockDecoratedPot pot) {
                dropDecoratedPot(pot, yield);
            } else if (block.getId() == Block.BED_BLOCK && (block.getDamage() & 0x08) == 0x08) {
                this.level.setBlockAt(block.getFloorX(), block.getFloorY(), block.getFloorZ(), Block.AIR);
                continue; // We don't want drops from both bed parts
            } else if ((container = block.getLevel().getBlockEntity(block)) instanceof InventoryHolder inventoryHolder) {
                if (block.getLevel().getGameRules().getBoolean(GameRule.DO_TILE_DROPS)) {
                    if (container instanceof BlockEntityShulkerBox) {
                        this.level.dropItem(block.add(0.5, 0.5, 0.5), block.toItem());
                        inventoryHolder.getInventory().clearAll();
                    } else {
                        for (Item drop : inventoryHolder.getInventory().getContents().values()) {
                            this.level.dropItem(block.add(0.5, 0.5, 0.5), drop);
                        }
                        inventoryHolder.getInventory().clearAll();
                    }
                }
            } else if (Math.random() * 100 < yield) {
                for (Item drop : block.getDrops(air)) {
                    this.level.dropItem(block.add(0.5, 0.5, 0.5), drop);
                }
            }

            this.level.setBlockAt(block.getFloorX(), block.getFloorY(), block.getFloorZ(), BlockID.AIR);

            Vector3 pos = new Vector3(block.x, block.y, block.z);

            for (BlockFace side : BlockFace.values()) {
                Vector3 sideBlock = pos.getSide(side);
                long index = Hash.hashBlock((int) sideBlock.x, (int) sideBlock.y, (int) sideBlock.z);
                if (!this.affectedBlocks.contains(sideBlock) && (updateBlocks == null || !updateBlocks.contains(index))) {
                    BlockUpdateEvent ev = new BlockUpdateEvent(this.level.getBlock(sideBlock));
                    this.level.getServer().getPluginManager().callEvent(ev);
                    if (!ev.isCancelled()) {
                        ev.getBlock().onUpdate(Level.BLOCK_UPDATE_NORMAL);
                    }
                    if (updateBlocks == null) {
                        updateBlocks = new LongOpenHashSet();
                    }
                    updateBlocks.add(index);
                    this.level.antiXrayOnBlockChange(null, block, 0);
                }
            }
        }
        this.level.addParticle(new HugeExplodeSeedParticle(this.source));
        this.level.addLevelSoundEvent(source, LevelSoundEventPacket.SOUND_EXPLODE);
        return true;
    }
}
