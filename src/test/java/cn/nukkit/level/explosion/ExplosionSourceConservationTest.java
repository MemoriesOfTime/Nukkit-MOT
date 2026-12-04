package cn.nukkit.level.explosion;

import cn.nukkit.MockServer;
import cn.nukkit.Player;
import cn.nukkit.block.Block;
import cn.nukkit.block.BlockFlowerPot;
import cn.nukkit.block.BlockID;
import cn.nukkit.block.BlockTNT;
import cn.nukkit.blockentity.BlockEntity;
import cn.nukkit.blockentity.BlockEntityChest;
import cn.nukkit.blockentity.BlockEntityFlowerPot;
import cn.nukkit.entity.Entity;
import cn.nukkit.entity.item.EntityPrimedTNT;
import cn.nukkit.entity.mob.EntityWither;
import cn.nukkit.event.Event;
import cn.nukkit.event.entity.EntityDamageByEntityEvent;
import cn.nukkit.event.entity.EntityDamageEvent;
import cn.nukkit.event.entity.EntityExplodeEvent;
import cn.nukkit.event.entity.EntityExplosionPrimeEvent;
import cn.nukkit.item.Item;
import cn.nukkit.level.Explosion;
import cn.nukkit.level.GameRule;
import cn.nukkit.level.GameRules;
import cn.nukkit.level.Level;
import cn.nukkit.level.Position;
import cn.nukkit.level.StrongExplosion;
import cn.nukkit.level.WeakExplosion;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.vibration.VibrationManager;
import cn.nukkit.math.AxisAlignedBB;
import cn.nukkit.math.SimpleAxisAlignedBB;
import cn.nukkit.math.Vector3;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.DoubleTag;
import cn.nukkit.nbt.tag.FloatTag;
import cn.nukkit.nbt.tag.ListTag;
import cn.nukkit.plugin.PluginManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.mockito.MockedConstruction;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@Isolated
class ExplosionSourceConservationTest {

    private PluginManager previousPluginManager;
    private PluginManager pluginManager;
    private Consumer<Event> eventHandler;
    private boolean previousExplosionBreakBlocks;

    @BeforeAll
    static void initServer() {
        MockServer.init();
    }

    @BeforeEach
    void setUp() {
        MockServer.init();
        previousPluginManager = MockServer.get().getPluginManager();
        previousExplosionBreakBlocks = MockServer.get().explosionBreakBlocks;
        MockServer.get().explosionBreakBlocks = true;

        pluginManager = mock(PluginManager.class);
        eventHandler = event -> { };
        doAnswer(inv -> {
            eventHandler.accept(inv.getArgument(0));
            return null;
        }).when(pluginManager).callEvent(any(Event.class));
        when(MockServer.get().getPluginManager()).thenReturn(pluginManager);
    }

    @AfterEach
    void tearDown() {
        when(MockServer.get().getPluginManager()).thenReturn(previousPluginManager);
        MockServer.get().explosionBreakBlocks = previousExplosionBreakBlocks;
    }

    @Test
    void tntPrimeRefusesToSpawnEntityWhenWorldRefusesBlockRemoval() {
        WorldFixture world = new WorldFixture();
        BlockTNT tnt = world.placeTnt(2, 64, 2);
        world.acceptSetBlock = false;

        assertFalse(tnt.primeAccepted(20, null));
        assertTrue(world.addedEntities.isEmpty(), "refused TNT removal must not spawn EntityPrimedTNT");
        assertEquals(BlockID.TNT, world.blockAt(2, 64, 2).getId());
    }

    @Test
    void tntPrimePreventsReentrantDuplicatePrimingOfSameCell() {
        WorldFixture world = new WorldFixture();
        BlockTNT tnt = world.placeTnt(3, 64, 3);
        boolean[] reentered = {false};
        boolean[] innerResult = {true};
        world.onSetBlock = (pos, block) -> {
            if (!reentered[0]) {
                reentered[0] = true;
                innerResult[0] = tnt.primeAccepted(20, null);
            }
        };

        try (MockedConstruction<EntityPrimedTNT> primed = mockConstruction(EntityPrimedTNT.class)) {
            assertTrue(tnt.primeAccepted(20, null));
            assertTrue(reentered[0]);
            assertFalse(innerResult[0], "reentrant prime on the same TNT cell must be refused");
            assertEquals(1, primed.constructed().size());
            assertTrue(world.blockAt(3, 64, 3).isAir());
        }
    }

    @Test
    void explosionDoesNotDropBlockItemsWhenSetBlockIsRefused() {
        WorldFixture world = new WorldFixture();
        Block stone = world.placeBlock(1, 64, 0, BlockID.COBBLESTONE);
        world.acceptSetBlock = false;

        eventHandler = event -> {
            if (event instanceof EntityExplodeEvent explode) {
                explode.setBlockList(new ArrayList<>(List.of(stone)));
                explode.setYield(100);
            }
        };

        Entity initiator = mock(Entity.class);
        Explosion explosion = new Explosion(new Position(0, 64, 0, world.level), 3, initiator);
        assertTrue(explosion.explodeB());

        assertTrue(world.dropped.isEmpty(), "refused setBlock must never drop block loot");
        assertEquals(BlockID.COBBLESTONE, world.blockAt(1, 64, 0).getId());
    }

    @Test
    void explosionClearsContainerAndRemovesBlockBeforePublishingDrops() {
        WorldFixture world = new WorldFixture();
        Block chestBlock = world.placeBlock(1, 64, 0, BlockID.CHEST);
        BlockEntityChest chest = world.createChest(1, 64, 0);
        chest.getRealInventory().setItem(0, Item.get(Item.DIAMOND, 0, 5), false);

        List<Boolean> blockAlreadyAirOnDrop = new ArrayList<>();
        List<Boolean> chestEmptyOnDrop = new ArrayList<>();
        world.onDrop = (pos, item) -> {
            blockAlreadyAirOnDrop.add(world.blockAt(1, 64, 0).isAir());
            chestEmptyOnDrop.add(chest.getRealInventory().getContents().isEmpty());
        };
        eventHandler = event -> {
            if (event instanceof EntityExplodeEvent explode) {
                explode.setBlockList(new ArrayList<>(List.of(chestBlock)));
                explode.setYield(100);
            }
        };

        Entity initiator = mock(Entity.class);
        Explosion explosion = new Explosion(new Position(0, 64, 0, world.level), 3, initiator);
        assertTrue(explosion.explodeB());

        assertEquals(1, world.dropped.size());
        assertEquals(5, world.dropped.get(0).getCount());
        assertEquals(List.of(true), blockAlreadyAirOnDrop, "block must be removed before drops are published");
        assertEquals(List.of(true), chestEmptyOnDrop, "container inventory must be cleared before drops are published");
        assertTrue(chest.closed, "exploded container block entity must be closed");
    }

    @Test
    void explosionOnOneHalfOfPairedChestPreservesSurvivingHalf() {
        WorldFixture world = new WorldFixture();
        Block leftBlock = world.placeBlock(1, 64, 0, BlockID.CHEST);
        world.placeBlock(2, 64, 0, BlockID.CHEST);
        BlockEntityChest left = world.createChest(1, 64, 0);
        BlockEntityChest right = world.createChest(2, 64, 0);
        assertTrue(left.pairWith(right));

        left.getRealInventory().setItem(0, Item.get(Item.DIAMOND, 0, 2), false);
        right.getRealInventory().setItem(0, Item.get(Item.EMERALD, 0, 9), false);

        Player viewer = mock(Player.class);
        left.getInventory().getViewers().add(viewer);
        var doubleInv = left.getInventory();

        eventHandler = event -> {
            if (event instanceof EntityExplodeEvent explode) {
                explode.setBlockList(new ArrayList<>(List.of(leftBlock)));
                explode.setYield(100);
            }
        };

        Entity initiator = mock(Entity.class);
        Explosion explosion = new Explosion(new Position(0, 64, 0, world.level), 3, initiator);
        assertTrue(explosion.explodeB());

        verify(viewer).removeWindow(doubleInv);
        assertEquals(1, world.dropped.size());
        assertEquals(Item.DIAMOND, world.dropped.get(0).getId());
        assertEquals(2, world.dropped.get(0).getCount());
        assertEquals(9, right.getRealInventory().getItem(0).getCount(),
                "surviving double-chest half must keep its items");
        assertFalse(right.closed);
    }

    @Test
    void strongAndWeakExplosionsSkipStaleBlocksAlreadyRemovedFromWorld() {
        for (boolean strong : new boolean[]{true, false}) {
            WorldFixture world = new WorldFixture();
            Block staleSnapshot = Block.get(BlockID.COBBLESTONE);
            staleSnapshot.level = world.level;
            staleSnapshot.x = 1;
            staleSnapshot.y = 64;
            staleSnapshot.z = 0;
            // Live block at (1, 64, 0) is already air.

            eventHandler = event -> {
                if (event instanceof EntityExplodeEvent explode) {
                    explode.setBlockList(new ArrayList<>(List.of(staleSnapshot)));
                    explode.setYield(100);
                }
            };

            Entity initiator = mock(Entity.class);
            Explosion explosion = strong
                    ? new StrongExplosion(new Position(0, 64, 0, world.level), 3, initiator)
                    : new WeakExplosion(new Position(0, 64, 0, world.level), 3, initiator);
            assertTrue(explosion.explodeB());
            assertTrue(world.dropped.isEmpty(), "stale already-removed block must not produce phantom drops");
        }
    }

    @Test
    void witherDamageBlockBreakFiresExplosionEventsAndRespectsCancellation() {
        WorldFixture world = new WorldFixture();
        world.placeBlock(0, 65, 0, BlockID.COBBLESTONE);

        CompoundTag witherNbt = new CompoundTag()
                .putList(new ListTag<DoubleTag>("Pos")
                        .add(new DoubleTag("", 0.5))
                        .add(new DoubleTag("", 64.0))
                        .add(new DoubleTag("", 0.5)))
                .putList(new ListTag<DoubleTag>("Motion")
                        .add(new DoubleTag("", 0.0))
                        .add(new DoubleTag("", 0.0))
                        .add(new DoubleTag("", 0.0)))
                .putList(new ListTag<FloatTag>("Rotation")
                        .add(new FloatTag("", 0f))
                        .add(new FloatTag("", 0f)))
                .putInt("Invul", 0);
        class TestWither extends EntityWither {
            TestWither() {
                super(world.chunk, witherNbt);
            }

            void resetHurtWindow() {
                this.noDamageTicks = 0;
                this.attackTime = 0;
                this.knockBackTime = 0;
            }
        }
        TestWither wither = new TestWither();
        Player damager = mock(Player.class);
        lenient().when(damager.getBoundingBox()).thenReturn(new SimpleAxisAlignedBB(0, 64, 0, 1, 66, 1));
        lenient().when(damager.getLevel()).thenReturn(world.level);

        AtomicInteger primeEvents = new AtomicInteger();
        AtomicInteger explodeEvents = new AtomicInteger();
        eventHandler = event -> {
            if (event instanceof EntityExplosionPrimeEvent) {
                primeEvents.incrementAndGet();
            } else if (event instanceof EntityExplodeEvent explode) {
                explodeEvents.incrementAndGet();
                explode.setCancelled(true);
            }
        };

        // Utils.rand() has 50% chance per hit; run up to 64 hits until prime fires.
        for (int attempt = 0; attempt < 64 && primeEvents.get() == 0; attempt++) {
            wither.setHealth(wither.getMaxHealth());
            wither.resetHurtWindow();
            assertTrue(wither.attack(new EntityDamageByEntityEvent(damager, wither, EntityDamageEvent.DamageCause.ENTITY_ATTACK, 1f)));
        }

        assertTrue(primeEvents.get() >= 1, "Wither damage block break must fire EntityExplosionPrimeEvent");
        assertTrue(explodeEvents.get() >= 1, "Wither damage block break must fire EntityExplodeEvent");
        assertEquals(BlockID.COBBLESTONE, world.blockAt(0, 65, 0).getId(),
                "cancelled EntityExplodeEvent must keep blocks intact");
        assertTrue(world.dropped.isEmpty());

        // Also verify explosionBreakBlocks=false prevents even firing prime event.
        MockServer.get().explosionBreakBlocks = false;
        int primesBefore = primeEvents.get();
        for (int attempt = 0; attempt < 32; attempt++) {
            wither.setHealth(wither.getMaxHealth());
            wither.resetHurtWindow();
            assertTrue(wither.attack(new EntityDamageByEntityEvent(damager, wither, EntityDamageEvent.DamageCause.ENTITY_ATTACK, 1f)));
        }
        assertEquals(primesBefore, primeEvents.get(),
                "explosionBreakBlocks=false must prevent Wither damage block breaking");
    }

    @Test
    void explosionPreservesBlockEntityBackedFlowerPotDropsAfterBlockRemoval() {
        WorldFixture world = new WorldFixture();
        BlockFlowerPot pot = new BlockFlowerPot();
        pot.position(new Position(1, 64, 0, world.level));
        world.blocks.put(WorldFixture.posKey(1, 64, 0), pot);

        BlockEntityFlowerPot potEntity = mock(BlockEntityFlowerPot.class);
        potEntity.namedTag = new CompoundTag()
                .putShort("item", BlockID.POPPY)
                .putInt("data", 0);
        doAnswer(inv -> {
            world.blockEntities.remove(WorldFixture.posKey(1, 64, 0));
            return null;
        }).when(potEntity).close();
        world.blockEntities.put(WorldFixture.posKey(1, 64, 0), potEntity);
        world.onSetBlock = (pos, block) -> {
            if (block.isAir()) {
                world.blockEntities.remove(WorldFixture.posKey(pos.getFloorX(), pos.getFloorY(), pos.getFloorZ()));
            }
        };

        eventHandler = event -> {
            if (event instanceof EntityExplodeEvent explode) {
                explode.setYield(100);
                explode.setBlockList(new ArrayList<>(List.of(pot)));
            }
        };

        Explosion explosion = new Explosion(new Position(0, 64, 0, world.level), 3, mock(Entity.class));
        assertTrue(explosion.explodeB());
        assertEquals(BlockID.AIR, world.blockAt(1, 64, 0).getId());
        verify(potEntity).close();
        assertTrue(world.dropped.stream().anyMatch(i -> i.getId() == Item.FLOWER_POT),
                "exploded flower pot must drop the pot item");
        assertTrue(world.dropped.stream().anyMatch(i -> i.getId() == BlockID.POPPY),
                "exploded flower pot must preserve its potted plant drop read from BlockEntityFlowerPot");
    }

    @FunctionalInterface
    private interface BlockWriteCallback {
        void onWrite(Vector3 pos, Block block);
    }

    @FunctionalInterface
    private interface DropCallback {
        void onDrop(Vector3 pos, Item item);
    }

    private static final class WorldFixture {
        final Level level = mock(Level.class);
        final BaseFullChunk chunk = mock(BaseFullChunk.class);
        final LevelProvider provider = mock(LevelProvider.class);
        final GameRules gameRules = GameRules.getDefault();
        final Map<Long, Block> blocks = new HashMap<>();
        final Map<Long, BlockEntity> blockEntities = new HashMap<>();
        final List<Entity> addedEntities = new ArrayList<>();
        final List<Item> dropped = new ArrayList<>();

        boolean acceptSetBlock = true;
        BlockWriteCallback onSetBlock = (pos, block) -> { };
        DropCallback onDrop = (pos, item) -> { };

        WorldFixture() {
            level.isBeingConverted = true;
            lenient().when(level.getServer()).thenReturn(MockServer.get());
            lenient().when(level.getGameRules()).thenReturn(gameRules);
            lenient().when(level.getChunkPlayers(anyInt(), anyInt())).thenReturn(Collections.emptyMap());
            lenient().when(level.getChunk(anyInt(), anyInt())).thenReturn(chunk);
            lenient().when(level.getChunk(anyInt(), anyInt(), anyBoolean())).thenReturn(chunk);
            lenient().when(level.isChunkLoaded(anyInt(), anyInt())).thenReturn(true);
            lenient().when(level.getVibrationManager()).thenReturn(mock(VibrationManager.class));
            lenient().when(level.getNearbyEntities(any(AxisAlignedBB.class), nullable(Entity.class)))
                    .thenReturn(new Entity[0]);
            lenient().when(chunk.getProvider()).thenReturn(provider);
            lenient().when(provider.getLevel()).thenReturn(level);

            lenient().when(level.getBlock(anyInt(), anyInt(), anyInt())).thenAnswer(inv ->
                    blockAt(inv.getArgument(0), inv.getArgument(1), inv.getArgument(2)));
            lenient().when(level.getBlock(anyInt(), anyInt(), anyInt(), anyInt())).thenAnswer(inv ->
                    blockAt(inv.getArgument(0), inv.getArgument(1), inv.getArgument(2)));
            lenient().when(level.getBlock(any(Vector3.class))).thenAnswer(inv -> {
                Vector3 pos = inv.getArgument(0);
                return blockAt(pos.getFloorX(), pos.getFloorY(), pos.getFloorZ());
            });
            lenient().when(level.getBlock(any(Vector3.class), anyInt())).thenAnswer(inv -> {
                Vector3 pos = inv.getArgument(0);
                return blockAt(pos.getFloorX(), pos.getFloorY(), pos.getFloorZ());
            });

            lenient().when(level.getBlockEntity(any(Vector3.class))).thenAnswer(inv -> {
                Vector3 pos = inv.getArgument(0);
                return blockEntities.get(posKey(pos.getFloorX(), pos.getFloorY(), pos.getFloorZ()));
            });
            lenient().when(level.getBlockEntityIfLoaded(any(Vector3.class))).thenAnswer(inv -> {
                Vector3 pos = inv.getArgument(0);
                return blockEntities.get(posKey(pos.getFloorX(), pos.getFloorY(), pos.getFloorZ()));
            });

            lenient().when(level.setBlock(any(Vector3.class), any(Block.class), anyBoolean())).thenAnswer(inv ->
                    handleSetBlock(inv.getArgument(0), inv.getArgument(1)));
            lenient().when(level.setBlock(any(Vector3.class), anyInt(), any(Block.class))).thenAnswer(inv ->
                    handleSetBlock(inv.getArgument(0), inv.getArgument(2)));
            lenient().when(level.setBlock(any(Vector3.class), any(Block.class))).thenAnswer(inv ->
                    handleSetBlock(inv.getArgument(0), inv.getArgument(1)));

            doAnswer(inv -> {
                addedEntities.add(inv.getArgument(0));
                return null;
            }).when(level).addEntity(any(Entity.class));

            doAnswer(inv -> {
                Vector3 pos = inv.getArgument(0);
                Item item = inv.getArgument(1);
                onDrop.onDrop(pos, item);
                dropped.add(item.clone());
                return null;
            }).when(level).dropItem(any(Vector3.class), any(Item.class));
        }

        private boolean handleSetBlock(Vector3 pos, Block block) {
            if (!acceptSetBlock) {
                return false;
            }
            int x = pos.getFloorX();
            int y = pos.getFloorY();
            int z = pos.getFloorZ();
            Block previous = blockAt(x, y, z);
            if (previous.getFullId() == block.getFullId()) {
                return false;
            }
            Block placed = block.clone();
            placed.level = level;
            placed.x = x;
            placed.y = y;
            placed.z = z;
            placed.layer = 0;
            if (placed.isAir()) {
                blocks.remove(posKey(x, y, z));
            } else {
                blocks.put(posKey(x, y, z), placed);
            }
            onSetBlock.onWrite(pos, placed);
            return true;
        }

        Block blockAt(int x, int y, int z) {
            Block existing = blocks.get(posKey(x, y, z));
            if (existing != null) {
                return existing.clone();
            }
            Block air = Block.get(BlockID.AIR);
            air.level = level;
            air.x = x;
            air.y = y;
            air.z = z;
            air.layer = 0;
            return air;
        }

        Block placeBlock(int x, int y, int z, int id) {
            Block block = Block.get(id);
            block.level = level;
            block.x = x;
            block.y = y;
            block.z = z;
            block.layer = 0;
            blocks.put(posKey(x, y, z), block);
            return block;
        }

        BlockTNT placeTnt(int x, int y, int z) {
            BlockTNT tnt = new BlockTNT();
            tnt.level = level;
            tnt.x = x;
            tnt.y = y;
            tnt.z = z;
            tnt.layer = 0;
            blocks.put(posKey(x, y, z), tnt);
            return tnt;
        }

        BlockEntityChest createChest(int x, int y, int z) {
            CompoundTag nbt = new CompoundTag()
                    .putString("id", BlockEntity.CHEST)
                    .putInt("x", x)
                    .putInt("y", y)
                    .putInt("z", z)
                    .putList(new ListTag<CompoundTag>("Items"));
            BlockEntityChest chest = new BlockEntityChest(chunk, nbt);
            blockEntities.put(posKey(x, y, z), chest);
            return chest;
        }

        private static long posKey(int x, int y, int z) {
            return (((long) x & 0x3FFFFFFL) << 38) | (((long) z & 0x3FFFFFFL) << 12) | (y & 0xFFFL);
        }
    }
}
