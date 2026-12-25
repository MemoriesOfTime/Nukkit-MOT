package cn.nukkit.block;

import cn.nukkit.entity.Entity;
import cn.nukkit.event.block.BlockFromToEvent;
import cn.nukkit.event.block.LiquidFlowEvent;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemBlock;
import cn.nukkit.level.Level;
import cn.nukkit.level.particle.SmokeParticle;
import cn.nukkit.level.sound.FizzSound;
import cn.nukkit.math.AxisAlignedBB;
import cn.nukkit.math.SimpleAxisAlignedBB;
import cn.nukkit.math.Vector3;
import cn.nukkit.network.protocol.LevelSoundEventPacket;
import it.unimi.dsi.fastutil.longs.Long2ByteMap;
import it.unimi.dsi.fastutil.longs.Long2ByteOpenHashMap;

import java.util.concurrent.ThreadLocalRandom;

/**
 * @author MagicDroidX
 * Nukkit Project
 */
public abstract class BlockLiquid extends BlockTransparentMeta {

    protected static final byte CAN_FLOW_DOWN = 1;
    protected static final byte CAN_FLOW = 0;
    protected static final byte BLOCKED = -1;
    public int adjacentSources = 0;
    protected Vector3 flowVector = null;
    protected Long2ByteMap flowCostVisited = new Long2ByteOpenHashMap();

    private static final class FlowCostScratch {
        private static final int RADIUS = 5;
        private static final int SIDE = RADIUS * 2 + 1; // 11
        final byte[] status = new byte[SIDE * SIDE];
        final int[] stamp = new int[SIDE * SIDE];
        final int[] queue = new int[SIDE * SIDE * 4];
        final byte[] queuedOrigins = new byte[SIDE * SIDE];
        int generation;

        int nextGeneration() {
            int gen = ++this.generation;
            if (gen == 0) {
                java.util.Arrays.fill(this.stamp, 0);
                gen = ++this.generation;
            }
            return gen;
        }
    }

    private static final ThreadLocal<FlowCostScratch> FLOW_COST_SCRATCH =
            ThreadLocal.withInitial(FlowCostScratch::new);

    private static boolean isStandardLiquidClass(Class<?> type) {
        return type == BlockWater.class || type == BlockWaterStill.class
                || type == BlockLava.class || type == BlockLavaStill.class;
    }

    protected BlockLiquid(int meta) {
        super(meta);
    }

    @Override
    public boolean canBeFlowedInto() {
        return true;
    }

    @Override
    protected AxisAlignedBB recalculateBoundingBox() {
        return null;
    }

    @Override
    public Item[] getDrops(Item item) {
        return Item.EMPTY_ARRAY;
    }

    @Override
    public boolean hasEntityCollision() {
        return true;
    }

    @Override
    public boolean isBreakable(Item item) {
        return false;
    }

    @Override
    public boolean canBeReplaced() {
        return true;
    }

    @Override
    public boolean isSolid() {
        return false;
    }

    @Override
    public boolean canHarvestWithHand() {
        return false;
    }

    @Override
    public boolean breaksWhenMoved() {
        return true;
    }

    @Override
    public boolean sticksToPiston() {
        return false;
    }

    @Override
    public AxisAlignedBB getBoundingBox() {
        return null;
    }

    @Override
    public double getMaxY() {
        return this.y + 1 - getFluidHeightPercent();
    }

    @Override
    protected AxisAlignedBB recalculateCollisionBoundingBox() {
        return new SimpleAxisAlignedBB(this.x, this.y, this.z, this.x + 1, this.y + 0.9, this.z + 1);
    }

    public boolean usesWaterLogging() {
        return false;
    }

    public float getFluidHeightPercent() {
        float d = (float) this.getDamage();
        if (d >= 8) {
            d = 0;
        }

        return (d + 1) / 9f;
    }

    protected int getFlowDecay(Block block) {
        if (block.getId() != this.getId()) {
            Block layer1 = block.getLevelBlock(BlockLayer.WATERLOGGED);
            if (layer1.getId() != this.getId()) {
                return -1;
            } else {
                return layer1.getDamage();
            }
        }
        return block.getDamage();
    }

    protected int getEffectiveFlowDecay(Block block) {
        if (block.getId() != this.getId()) {
            block = block.getLevelBlock(BlockLayer.WATERLOGGED);
            if (block.getId() != this.getId()) {
                return -1;
            }
        }
        int decay = block.getDamage();
        if (decay >= 8) {
            decay = 0;
        }
        return decay;
    }

    public void clearCaches() {
        this.flowVector = null;
        this.flowCostVisited.clear();
    }

    public Vector3 getFlowVector() {
        if (this.flowVector != null) {
            return this.flowVector;
        }
        Vector3 vector = new Vector3(0, 0, 0);
        int decay = this.getEffectiveFlowDecay(this);
        for (int j = 0; j < 4; ++j) {
            int x = (int) this.x;
            int y = (int) this.y;
            int z = (int) this.z;
            switch (j) {
                case 0:
                    --x;
                    break;
                case 1:
                    x++;
                    break;
                case 2:
                    z--;
                    break;
                default:
                    z++;
            }
            Block sideBlock = this.level.getBlock(x, y, z);
            int blockDecay = this.getEffectiveFlowDecay(sideBlock);
            if (blockDecay < 0) {
                if (!sideBlock.canBeFlowedInto()) {
                    continue;
                }
                blockDecay = this.getEffectiveFlowDecay(this.level.getBlock(x, y - 1, z));
                if (blockDecay >= 0) {
                    int realDecay = blockDecay - (decay - 8);
                    vector.x += (sideBlock.x - this.x) * realDecay;
                    vector.y += (sideBlock.y - this.y) * realDecay;
                    vector.z += (sideBlock.z - this.z) * realDecay;
                }
            } else {
                int realDecay = blockDecay - decay;
                vector.x += (sideBlock.x - this.x) * realDecay;
                vector.y += (sideBlock.y - this.y) * realDecay;
                vector.z += (sideBlock.z - this.z) * realDecay;
            }
        }
        if (this.getDamage() >= 8) {
            if (!this.canFlowInto(this.level.getBlock((int) this.x, (int) this.y, (int) this.z - 1)) ||
                    !this.canFlowInto(this.level.getBlock((int) this.x, (int) this.y, (int) this.z + 1)) ||
                    !this.canFlowInto(this.level.getBlock((int) this.x - 1, (int) this.y, (int) this.z)) ||
                    !this.canFlowInto(this.level.getBlock((int) this.x + 1, (int) this.y, (int) this.z)) ||
                    !this.canFlowInto(this.level.getBlock((int) this.x, (int) this.y + 1, (int) this.z - 1)) ||
                    !this.canFlowInto(this.level.getBlock((int) this.x, (int) this.y + 1, (int) this.z + 1)) ||
                    !this.canFlowInto(this.level.getBlock((int) this.x - 1, (int) this.y + 1, (int) this.z)) ||
                    !this.canFlowInto(this.level.getBlock((int) this.x + 1, (int) this.y + 1, (int) this.z))) {
                // This exact Vector3 remains private until the final flow cache assignment.
                // Keep normalize() divisions and its positive-zero fallback before adding gravity.
                double fallingLengthSquared = vector.lengthSquared();
                if (fallingLengthSquared > 0) {
                    double fallingLength = Math.sqrt(fallingLengthSquared);
                    vector.x /= fallingLength;
                    vector.y /= fallingLength;
                    vector.z /= fallingLength;
                } else {
                    vector.x = 0;
                    vector.y = 0;
                    vector.z = 0;
                }
                // Keep add() arithmetic, including signed zero, without its temporary vector.
                vector.x += 0;
                vector.y += -6;
                vector.z += 0;
            }
        }
        // This exact Vector3 is private to this calculation until the final cache assignment.
        // Preserve normalize() arithmetic and its positive-zero result for zero/NaN length.
        double lengthSquared = vector.lengthSquared();
        if (lengthSquared > 0) {
            double length = Math.sqrt(lengthSquared);
            vector.x /= length;
            vector.y /= length;
            vector.z /= length;
        } else {
            vector.x = 0;
            vector.y = 0;
            vector.z = 0;
        }
        return this.flowVector = vector;
    }

    @Override
    public void addVelocityToEntity(Entity entity, Vector3 vector) {
        if (entity.canBeMovedByCurrents()) {
            Vector3 flow = this.getFlowVector();
            vector.x += flow.x;
            vector.y += flow.y;
            vector.z += flow.z;
        }
    }

    public int getFlowDecayPerBlock() {
        return 1;
    }

    @Override
    public int onUpdate(int type) {
        if (type == Level.BLOCK_UPDATE_NORMAL) {
            this.checkForHarden();
            if (this.usesWaterLogging() && layer > 0) {
                Block layer0 = this.level.getBlock(this, BlockLayer.NORMAL);
                if (layer0.getId() == 0) {
                    this.level.setBlock(this, layer, Block.get(Block.AIR), false, false);
                    this.level.setBlock(this, BlockLayer.NORMAL, this, false, false);
                } else if (layer0.getWaterloggingType() == WaterloggingType.NO_WATERLOGGING || (layer0.getWaterloggingType() == WaterloggingType.WHEN_PLACED_IN_WATER && getDamage() > 0)) {
                    this.level.setBlock(this, layer, Block.get(Block.AIR), true, true);
                }
            }
            this.level.scheduleUpdate(this, this.tickRate());
            return 0;
        } else if (type == Level.BLOCK_UPDATE_SCHEDULED) {
            int decay = this.getFlowDecay(this);
            int multiplier = this.getFlowDecayPerBlock();
            if (decay > 0) {
                int smallestFlowDecay = -100;
                this.adjacentSources = 0;
                smallestFlowDecay = this.getSmallestFlowDecay(this.level.getBlock((int) this.x, (int) this.y, (int) this.z - 1), smallestFlowDecay);
                smallestFlowDecay = this.getSmallestFlowDecay(this.level.getBlock((int) this.x, (int) this.y, (int) this.z + 1), smallestFlowDecay);
                smallestFlowDecay = this.getSmallestFlowDecay(this.level.getBlock((int) this.x - 1, (int) this.y, (int) this.z), smallestFlowDecay);
                smallestFlowDecay = this.getSmallestFlowDecay(this.level.getBlock((int) this.x + 1, (int) this.y, (int) this.z), smallestFlowDecay);
                int newDecay = smallestFlowDecay + multiplier;
                if (newDecay >= 8 || smallestFlowDecay < 0) {
                    newDecay = -1;
                }
                int topFlowDecay = this.getFlowDecay(this.level.getBlock((int) this.x, (int) this.y + 1, (int) this.z));
                if (topFlowDecay >= 0) {
                    newDecay = topFlowDecay | 0x08;
                }
                if (this.adjacentSources >= 2 && this instanceof BlockWater) {
                    Block bottomBlock = this.level.getBlock((int) this.x, (int) this.y - 1, (int) this.z);
                    if (bottomBlock.isSolid()) {
                        newDecay = 0;
                    } else if (bottomBlock instanceof BlockWater && bottomBlock.getDamage() == 0) {
                        newDecay = 0;
                    } else {
                        bottomBlock = bottomBlock.getLevelBlock(BlockLayer.WATERLOGGED);
                        if (bottomBlock instanceof BlockWater && bottomBlock.getDamage() == 0) {
                            newDecay = 0;
                        }
                    }
                }
                if (newDecay != decay) {
                    decay = newDecay;
                    boolean decayed = decay < 0;
                    Block to;
                    if (decayed) {
                        to = Block.get(BlockID.AIR);
                    } else {
                        to = getBlock(decay);
                    }
                    BlockFromToEvent event = new BlockFromToEvent(this, to);
                    level.getServer().getPluginManager().callEvent(event);
                    if (!event.isCancelled()) {
                        this.level.setBlock(this, layer, event.getTo(), true, true);
                        if (!decayed) {
                            this.level.scheduleUpdate(this, this.tickRate());
                        }
                    }
                }
            }
            if (decay >= 0) {
                int bottomY = (int) this.y - 1;
                if (bottomY >= this.level.getMinBlockY()) {
                    Block bottomBlock = this.level.getBlock((int) this.x, bottomY, (int) this.z);
                    this.flowIntoBlock(bottomBlock, decay | 0x08);
                    if (decay == 0 || !(usesWaterLogging() ? bottomBlock.canWaterloggingFlowInto() : bottomBlock.canBeFlowedInto())) {
                        int adjacentDecay;
                        if (decay >= 8) {
                            adjacentDecay = 1;
                        } else {
                            adjacentDecay = decay + multiplier;
                        }
                        if (adjacentDecay < 8) {
                            int directions = this.getOptimalFlowDirections();
                            if ((directions & 1) != 0) {
                                this.flowIntoBlock(this.level.getBlock((int) this.x - 1, (int) this.y, (int) this.z), adjacentDecay);
                            }
                            if ((directions & 2) != 0) {
                                this.flowIntoBlock(this.level.getBlock((int) this.x + 1, (int) this.y, (int) this.z), adjacentDecay);
                            }
                            if ((directions & 4) != 0) {
                                this.flowIntoBlock(this.level.getBlock((int) this.x, (int) this.y, (int) this.z - 1), adjacentDecay);
                            }
                            if ((directions & 8) != 0) {
                                this.flowIntoBlock(this.level.getBlock((int) this.x, (int) this.y, (int) this.z + 1), adjacentDecay);
                            }
                        }
                    }
                    this.checkForHarden();
                }
            }
        }
        return 0;
    }

    protected void flowIntoBlock(Block block, int newFlowDecay) {
        if (this.canFlowInto(block) && !(block instanceof BlockLiquid)) {
            if (this.usesWaterLogging()) {
                Block waterlogged = block.getLevelBlock(BlockLayer.WATERLOGGED);
                if (waterlogged instanceof BlockLiquid) {
                    return;
                }

                if (block.getWaterloggingType() == WaterloggingType.FLOW_INTO_BLOCK) {
                    block = waterlogged;
                }
            }

            LiquidFlowEvent event = new LiquidFlowEvent(block, this, newFlowDecay);
            level.getServer().getPluginManager().callEvent(event);
            if (!event.isCancelled()) {
                if (block.layer == 0 && block.getId() > 0) {
                    this.level.useBreakOn(block, block.getId() == COBWEB ? Item.get(Item.WOODEN_SWORD) : null);
                }
                this.level.setBlock(block, block.layer, getBlock(newFlowDecay), true, true);
                this.level.scheduleUpdate(block, this.tickRate());
            }
        }
    }

    private int calculateFlowCost(int blockX, int blockY, int blockZ, int accumulatedCost, int maxCost, int originOpposite, int lastOpposite) {
        int cost = 1000;
        for (int j = 0; j < 4; ++j) {
            if (j == originOpposite || j == lastOpposite) {
                continue;
            }
            int x = blockX;
            int y = blockY;
            int z = blockZ;
            if (j == 0) {
                --x;
            } else if (j == 1) {
                ++x;
            } else if (j == 2) {
                --z;
            } else if (j == 3) {
                ++z;
            }
            long hash = Level.blockHash(x, y, z, this.level.getDimensionData());
            byte status = this.flowCostVisited.getOrDefault(hash, (byte) 2);
            // The presence check preserves extension values stored in this protected map.
            if (status == 2 && !this.flowCostVisited.containsKey(hash)) {
                Block blockSide = this.level.getBlock(x, y, z);
                if (!this.canFlowInto(blockSide)) {
                    status = BLOCKED;
                } else if (usesWaterLogging()?
                        this.level.getBlock(x, y - 1, z).canWaterloggingFlowInto() :
                        this.level.getBlock(x, y - 1, z).canBeFlowedInto()) {
                    status = CAN_FLOW_DOWN;
                } else {
                    status = CAN_FLOW;
                }
                this.flowCostVisited.put(hash, status);
            }
            if (status == BLOCKED) {
                continue;
            } else if (status == CAN_FLOW_DOWN) {
                return accumulatedCost;
            }
            if (accumulatedCost >= maxCost) {
                continue;
            }
            int realCost = this.calculateFlowCost(x, y, z, accumulatedCost + 1, maxCost, originOpposite, j ^ 0x01);
            if (realCost < cost) {
                cost = realCost;
            }
        }
        return cost;
    }

    @Override
    public double getHardness() {
        return 100d;
    }

    @Override
    public double getResistance() {
        return 500;
    }

    private int getOptimalFlowDirections() {
        int maxCost = 4 / this.getFlowDecayPerBlock();
        if (maxCost <= 4
                && this.flowCostVisited.isEmpty()
                && this.level != null
                && this.level.getClass() == Level.class
                && isStandardLiquidClass(this.getClass())
                && cn.nukkit.utils.nativeaccel.NukkitNative.isSimEnabled()) {
            cn.nukkit.utils.nativeaccel.NukkitNativeBackend backend =
                    cn.nukkit.utils.nativeaccel.NukkitNative.backend();
            if (backend != null) {
                int nativeDirs = this.resolveOptimalFlowDirectionsNative(
                        FLOW_COST_SCRATCH.get(), (int) this.x, (int) this.y, (int) this.z, maxCost, backend);
                if (nativeDirs >= 0) {
                    return nativeDirs;
                }
            }
        }
        int minCost = Integer.MAX_VALUE;
        int directions = 0;
        for (int j = 0; j < 4; ++j) {
            int flowCost = 1000;
            int x = (int) this.x;
            int y = (int) this.y;
            int z = (int) this.z;
            if (j == 0) {
                --x;
            } else if (j == 1) {
                ++x;
            } else if (j == 2) {
                --z;
            } else {
                ++z;
            }
            Block block = this.level.getBlock(x, y, z);
            if (!this.canFlowInto(block)) {
                this.flowCostVisited.put(Level.blockHash(x, y, z, this.level.getDimensionData()), BLOCKED);
            } else if (usesWaterLogging()?
                    this.level.getBlock(x, y - 1, z).canWaterloggingFlowInto():
                    this.level.getBlock(x, y - 1, z).canBeFlowedInto()) {
                this.flowCostVisited.put(Level.blockHash(x, y, z, this.level.getDimensionData()), CAN_FLOW_DOWN);
                flowCost = maxCost = 0;
            } else if (maxCost > 0) {
                this.flowCostVisited.put(Level.blockHash(x, y, z, this.level.getDimensionData()), CAN_FLOW);
                flowCost = this.calculateFlowCost(x, y, z, 1, maxCost, j ^ 0x01, j ^ 0x01);
                maxCost = Math.min(maxCost, flowCost);
            }
            if (flowCost < minCost) {
                minCost = flowCost;
                directions = 1 << j;
            } else if (flowCost == minCost) {
                directions |= 1 << j;
            }
        }
        this.flowCostVisited.clear();
        return directions;
    }

    private int resolveOptimalFlowDirectionsNative(FlowCostScratch scratch,
                                                   int originX, int originY, int originZ,
                                                   int maxCost,
                                                   cn.nukkit.utils.nativeaccel.NukkitNativeBackend backend) {
        int gen = scratch.nextGeneration();
        byte[] statuses = scratch.status;
        int[] stamps = scratch.stamp;
        int[] queue = scratch.queue;
        byte[] queuedOrigins = scratch.queuedOrigins;
        int openMask = 0;
        int downMask = 0;
        int qTail = 0;

        for (int j = 0; j < 4; ++j) {
            int dx = j == 0 ? -1 : (j == 1 ? 1 : 0);
            int dz = j == 2 ? -1 : (j == 3 ? 1 : 0);
            int x = originX + dx;
            int z = originZ + dz;
            int gx = dx + FlowCostScratch.RADIUS;
            int gz = dz + FlowCostScratch.RADIUS;
            int cellIdx = gx * FlowCostScratch.SIDE + gz;
            stamps[cellIdx] = gen;
            Block block = this.level.getBlock(x, originY, z);
            if (!this.canFlowInto(block)) {
                statuses[cellIdx] = BLOCKED;
                queuedOrigins[cellIdx] = 0;
            } else {
                openMask |= 1 << j;
                Block below = this.level.getBlock(x, originY - 1, z);
                if (usesWaterLogging() ? below.canWaterloggingFlowInto() : below.canBeFlowedInto()) {
                    statuses[cellIdx] = CAN_FLOW_DOWN;
                    queuedOrigins[cellIdx] = 0;
                    downMask |= 1 << j;
                } else {
                    statuses[cellIdx] = CAN_FLOW;
                    int originBit = 1 << j;
                    queuedOrigins[cellIdx] = (byte) originBit;
                    queue[qTail++] = gx | (gz << 4) | (1 << 8) | (originBit << 12);
                }
            }
        }
        if (openMask == 0) {
            return 15;
        }
        if (downMask != 0) {
            return downMask;
        }
        if (maxCost <= 0) {
            return 15;
        }

        java.util.Arrays.fill(statuses, BLOCKED);
        for (int j = 0; j < 4; ++j) {
            if ((openMask & (1 << j)) != 0) {
                int gx = (j == 0 ? -1 : (j == 1 ? 1 : 0)) + FlowCostScratch.RADIUS;
                int gz = (j == 2 ? -1 : (j == 3 ? 1 : 0)) + FlowCostScratch.RADIUS;
                statuses[gx * FlowCostScratch.SIDE + gz] = CAN_FLOW;
            }
        }

        int effectiveMaxCost = maxCost;
        for (int qHead = 0; qHead < qTail; ++qHead) {
            int entry = queue[qHead];
            int dist = (entry >>> 8) & 0xF;
            if (dist > effectiveMaxCost) {
                break;
            }
            int gx = entry & 0xF;
            int gz = (entry >>> 4) & 0xF;
            int originBit = (entry >>> 12) & 0xF;
            for (int step = 0; step < 4; ++step) {
                if ((1 << (step ^ 1)) == originBit) {
                    continue;
                }
                int ngx = gx + (step == 0 ? -1 : (step == 1 ? 1 : 0));
                int ngz = gz + (step == 2 ? -1 : (step == 3 ? 1 : 0));
                int nextIdx = ngx * FlowCostScratch.SIDE + ngz;
                byte st;
                if (stamps[nextIdx] == gen) {
                    st = statuses[nextIdx];
                } else {
                    int nx = originX + (ngx - FlowCostScratch.RADIUS);
                    int nz = originZ + (ngz - FlowCostScratch.RADIUS);
                    Block side = this.level.getBlock(nx, originY, nz);
                    if (!this.canFlowInto(side)) {
                        st = BLOCKED;
                    } else {
                        Block below = this.level.getBlock(nx, originY - 1, nz);
                        st = (usesWaterLogging() ? below.canWaterloggingFlowInto() : below.canBeFlowedInto())
                                ? CAN_FLOW_DOWN : CAN_FLOW;
                    }
                    stamps[nextIdx] = gen;
                    statuses[nextIdx] = st;
                    queuedOrigins[nextIdx] = 0;
                }
                if (st == CAN_FLOW_DOWN) {
                    if (dist < effectiveMaxCost) {
                        effectiveMaxCost = dist;
                    }
                } else if (st == CAN_FLOW && dist < effectiveMaxCost) {
                    if ((queuedOrigins[nextIdx] & originBit) == 0) {
                        queuedOrigins[nextIdx] |= (byte) originBit;
                        queue[qTail++] = ngx | (ngz << 4) | ((dist + 1) << 8) | (originBit << 12);
                    }
                }
            }
        }

        return backend.simLiquidFlowDirections(statuses, maxCost, false);
    }

    private int getSmallestFlowDecay(Block block, int decay) {
        int blockDecay = this.getFlowDecay(block);
        if (blockDecay < 0) {
            return decay;
        } else if (blockDecay == 0) {
            ++this.adjacentSources;
        } else if (blockDecay >= 8) {
            blockDecay = 0;
        }
        return (decay >= 0 && blockDecay >= decay) ? decay : blockDecay;
    }

    protected void checkForHarden() {
    }

    protected void triggerLavaMixEffects(Vector3 pos) {
        this.getLevel().addSound(new FizzSound(pos.add(0.5, 0.5, 0.5), 2.6F + (ThreadLocalRandom.current().nextFloat() - ThreadLocalRandom.current().nextFloat()) * 0.8F));
        this.getLevel().addParticle(new SmokeParticle(pos.add(Math.random(), 1.2, Math.random())), null, 8);
    }

    public abstract BlockLiquid getBlock(int meta);

    @Override
    public boolean canPassThrough() {
        return true;
    }

    @Override
    public void onEntityCollide(Entity entity) {
        entity.resetFallDistance();
    }

    protected boolean liquidCollide(Block cause, Block result) {
        BlockFromToEvent event = new BlockFromToEvent(this, result);
        this.level.getServer().getPluginManager().callEvent(event);
        if (event.isCancelled()) {
            return false;
        }
        this.level.setBlock(this, event.getTo(), true, true);
        this.level.setBlock(this, BlockLayer.WATERLOGGED, Block.get(Block.AIR), true, true);
        this.getLevel().addLevelSoundEvent(this.add(0.5, 0.5, 0.5), LevelSoundEventPacket.SOUND_FIZZ);
        return true;
    }

    protected boolean canFlowInto(Block block) {
        if (this.usesWaterLogging()) {
            if (block.canWaterloggingFlowInto()) {
                Block blockLayer1 = block.getLevelBlock(BlockLayer.WATERLOGGED);
                return !(block instanceof BlockLiquid && block.getDamage() == 0) && !(blockLayer1 instanceof BlockLiquid && blockLayer1.getDamage() == 0);
            }
        }
        return block.canBeFlowedInto() && !(block instanceof BlockLiquid && block.getDamage() == 0);
    }

    @Override
    public Item toItem() {
        return new ItemBlock(Block.get(BlockID.AIR));
    }

    @Override
    public boolean isLiquid() {
        return true;
    }

    @Override
    public boolean isLiquidSource() {
        return this.getDamage() == 0;
    }
}
