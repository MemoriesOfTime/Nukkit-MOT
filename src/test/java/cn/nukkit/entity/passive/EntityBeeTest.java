package cn.nukkit.entity.passive;

import cn.nukkit.MockServer;
import cn.nukkit.Player;
import cn.nukkit.block.Block;
import cn.nukkit.block.BlockBeehive;
import cn.nukkit.block.BlockDoublePlant;
import cn.nukkit.blockentity.BlockEntity;
import cn.nukkit.blockentity.BlockEntityBeehive;
import cn.nukkit.entity.Entity;
import cn.nukkit.entity.passive.bee.BeeNavigation;
import cn.nukkit.entity.passive.bee.BeePollination;
import cn.nukkit.entity.route.FlightNavigation;
import cn.nukkit.event.block.BlockGrowEvent;
import cn.nukkit.event.entity.EntityDamageByEntityEvent;
import cn.nukkit.event.entity.EntityDamageEvent;
import cn.nukkit.event.entity.EntityPotionEffectEvent;
import cn.nukkit.event.player.PlayerInteractEvent;
import cn.nukkit.inventory.PlayerInventory;
import cn.nukkit.item.Item;
import cn.nukkit.item.enchantment.Enchantment;
import cn.nukkit.level.DimensionEnum;
import cn.nukkit.level.GameRule;
import cn.nukkit.level.GameRules;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.format.anvil.Anvil;
import cn.nukkit.level.format.anvil.Chunk;
import cn.nukkit.level.vibration.VibrationManager;
import cn.nukkit.math.BlockFace;
import cn.nukkit.math.SimpleAxisAlignedBB;
import cn.nukkit.math.Vector3;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.potion.Effect;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class EntityBeeTest {
    private static final Vector3 NEST = new Vector3(10, 64, 8);
    private Level level;
    private Chunk chunk;
    private Player player;
    private BlockEntityBeehive hive;

    @BeforeAll
    static void init() {
        MockServer.init();
        Effect.init();
        Entity.registerEntity("Bee", EntityBee.class);
        BlockEntity.registerBlockEntity(BlockEntity.BEEHIVE, BlockEntityBeehive.class);
    }

    @BeforeEach
    void setup() {
        var server = MockServer.get();
        when(server.getMobAiEnabled()).thenReturn(true);
        when(server.getDifficulty()).thenReturn(2);
        level = mock(Level.class);
        level.isBeingConverted = true;
        when(level.getFlightNavigation()).thenReturn(new FlightNavigation());
        when(level.getServer()).thenReturn(server);
        when(level.getVibrationManager()).thenReturn(mock(VibrationManager.class));
        when(level.getDimensionData()).thenReturn(DimensionEnum.OVERWORLD.getDimensionData());
        when(level.getMaxBlockY()).thenReturn(255);
        when(level.isDaytime()).thenReturn(true);
        when(level.getGameRules()).thenReturn(GameRules.getDefault());
        when(level.getNearbyEntities(any(), any())).thenReturn(new Entity[0]);
        when(level.getNearbyEntities(any())).thenReturn(new Entity[0]);
        player = mock(Player.class);
        player.level = level;
        player.x = 8.5;
        player.y = 64;
        player.z = 8.5;
        when(player.isAlive()).thenReturn(true);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        when(player.getLevel()).thenReturn(level);
        when(player.getBoundingBox()).thenReturn(new SimpleAxisAlignedBB(8, 64, 8, 9, 66, 9));
        when(player.isSurvival()).thenReturn(true);
        when(level.getPlayers()).thenReturn(Map.of(1L, player));
        Anvil provider = mock(Anvil.class);
        when(provider.getLevel()).thenReturn(level);
        chunk = Chunk.getEmptyChunk(0, 0);
        chunk.setProvider(provider);
        chunk.setGenerated();
        when(level.getChunk(0, 0)).thenReturn(chunk);
        when(level.getChunk(0, 0, true)).thenReturn(chunk);
        when(level.getChunkIfLoaded(0, 0)).thenReturn(chunk);
        when(level.getBlock(any(Vector3.class))).thenAnswer(i -> block(i.getArgument(0)));
        when(level.getBlock(any(Vector3.class), eq(false))).thenAnswer(i -> block(i.getArgument(0)));
        when(level.getBlock(any(Vector3.class), eq(1), eq(false))).thenReturn(Block.get(Block.AIR));
        when(level.getBlock(anyInt(), anyInt(), anyInt())).thenReturn(Block.get(Block.AIR));
        when(level.getBlock(anyInt(), anyInt(), anyInt(), eq(0))).thenAnswer(i ->
                block(new Vector3(i.getArgument(0, Integer.class), i.getArgument(1, Integer.class), i.getArgument(2, Integer.class))));
        when(level.getBlock(any(FullChunk.class), anyInt(), anyInt(), anyInt(), eq(0), eq(false))).thenAnswer(i ->
                block(new Vector3(i.getArgument(1, Integer.class), i.getArgument(2, Integer.class), i.getArgument(3, Integer.class))));
        when(level.setBlock(any(Vector3.class), any(Block.class), anyBoolean(), anyBoolean())).thenAnswer(i -> {
            Vector3 pos = i.getArgument(0);
            Block state = i.getArgument(1);
            return chunk.setBlock(pos.getFloorX(), pos.getFloorY(), pos.getFloorZ(), state.getId(), state.getDamage());
        });
        chunk.setBlock(10, 64, 8, Block.BEE_NEST);
        hive = new BlockEntityBeehive(chunk, BlockEntity.getDefaultCompound(NEST, BlockEntity.BEEHIVE));
        when(level.getBlockEntityIfLoaded(NEST)).thenAnswer(i -> hive);
        when(level.getBlockEntity(any(Vector3.class))).thenAnswer(i -> hive);
    }

    private Block block(Vector3 pos) {
        int x = pos.getFloorX(), y = pos.getFloorY(), z = pos.getFloorZ();
        return Block.get(chunk.getBlockId(x, y, z), chunk.getBlockData(x, y, z), level, x, y, z);
    }

    private EntityBee bee() {
        return new EntityBee(chunk, Entity.getDefaultNBT(new Vector3(8.5, 64.6, 8.5)));
    }

    private EntityBee lowTunnel() {
        for (int x = 1; x < 15; x++) {
            for (int z = 1; z < 15; z++) {
                chunk.setBlock(x, 63, z, Block.STONE);
                chunk.setBlock(x, 65, z, Block.STONE);
            }
        }
        return new EntityBee(chunk, Entity.getDefaultNBT(new Vector3(8.5, 64.25, 8.5)));
    }

    @Test
    void sameCellRoutesHaveIndependentProgressAndRespectTerrainEdits() {
        EntityBee first = lowTunnel();
        var second = new EntityBee(chunk, Entity.getDefaultNBT(new Vector3(8.5, 64.25, 8.5)));
        chunk.setBlock(5, 64, 8, Block.DANDELION);
        FlightNavigation navigation = level.getFlightNavigation();
        var path = navigation.findRoute(first, BeeNavigation.FLOWERS).flight();
        var copy = navigation.findRoute(second, BeeNavigation.FLOWERS).flight();
        assertNotSame(path, copy);
        assertEquals(path.target(), copy.target());
        for (int i = 0; i < 10; i++) {
            assertNotNull(path.waypoint(first));
        }
        assertNull(path.waypoint(first));
        assertNotNull(copy.waypoint(second));
        chunk.setBlockAtLayer(7, 64, 8, 1, Block.STILL_WATER);
        assertNull(copy.waypoint(second));
        chunk.setBlock(5, 64, 8, Block.AIR);
        assertNull(navigation.findRoute(first, BeeNavigation.FLOWERS).flight());
        chunk.setBlock(5, 64, 8, Block.DANDELION);
        assertNotNull(navigation.findRoute(first, BeeNavigation.FLOWERS).flight());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void sameCellChecksEachBeesActualStartBeforeSharingRoutes(boolean returning) {
        var edge = new EntityBee(chunk, Entity.getDefaultNBT(new Vector3(8.1, 64.25, 8.5)));
        var center = new EntityBee(chunk, Entity.getDefaultNBT(new Vector3(8.5, 64.25, 8.5)));
        chunk.setBlock(7, 64, 8, Block.STILL_WATER);
        chunk.setBlock(9, 64, 8, Block.DANDELION);
        FlightNavigation navigation = level.getFlightNavigation();
        assertNull(navigation.findRoute(edge, returning ? BeeNavigation.HIVES : BeeNavigation.FLOWERS).flight());
        var flight = navigation.findRoute(center, returning ? BeeNavigation.HIVES : BeeNavigation.FLOWERS).flight();
        assertNotNull(flight);
        assertEquals(returning ? NEST : new Vector3(9, 64, 8), flight.target());
        assertNull(navigation.findRoute(edge, returning ? BeeNavigation.HIVES : BeeNavigation.FLOWERS).flight());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void lastSearchAndCachedMissAreFailuresOnlyNewWorkIsDeferred(boolean returning) {
        FlightNavigation navigation = level.getFlightNavigation();
        chunk.setBlock(10, 64, 8, Block.AIR);
        var last = bee();
        var sameCell = bee();
        var waiting = new EntityBee(chunk, Entity.getDefaultNBT(new Vector3(9.5, 64.25, 8.5)));
        for (int i = 0; i < 47; i++) {
            var pos = new Vector3(1.5 + i % 7, 64.25, 1.5 + i / 7);
            var bee = new EntityBee(chunk, Entity.getDefaultNBT(pos));
            assertFalse(navigation.findRoute(bee, BeeNavigation.FLOWERS).deferred());
        }
        assertFalse(navigation.busy());
        var result = navigation.findRoute(last, returning ? BeeNavigation.HIVES : BeeNavigation.FLOWERS);
        assertTrue(navigation.busy());
        assertFalse(result.deferred());
        assertNull(result.flight());
        assertEquals(result, navigation.findRoute(sameCell, returning ? BeeNavigation.HIVES : BeeNavigation.FLOWERS));
        assertTrue(navigation.findRoute(waiting, returning ? BeeNavigation.HIVES : BeeNavigation.FLOWERS).deferred());
        navigation.reset();
        assertFalse(navigation.findRoute(waiting, returning ? BeeNavigation.HIVES : BeeNavigation.FLOWERS).deferred());
    }

    @Test
    void searchLimitDefersNewRequestsWithoutLosingNectarOrStoppingActiveFlights() {
        FlightNavigation navigation = level.getFlightNavigation();
        EntityBee active = lowTunnel();
        active.setHasNectar(true);
        active.updateMove(1);
        double previousX = active.x;
        for (int i = 0; !navigation.busy() && i < 100; i++) {
            var pos = new Vector3(1.5 + i % 7, 64.25, 1.5 + i / 7);
            var bee = new EntityBee(chunk, Entity.getDefaultNBT(pos));
            navigation.findRoute(bee, BeeNavigation.FLOWERS);
        }
        assertTrue(navigation.busy());
        active.updateMove(1);
        assertTrue(active.x > previousX);
        var waiting = new EntityBee(chunk, Entity.getDefaultNBT(new Vector3(7.5, 64.25, 8.5)));
        waiting.setHasNectar(true);
        waiting.updateMove(1);
        assertEquals(7.5, waiting.x);
        assertTrue(waiting.getHasNectar());
        navigation.reset();
        waiting.updateMove(1);
        assertTrue(waiting.x > 7.5);
    }

    @Test
    void fliesAroundWallInLowTunnelToPollinateAndReturn() {
        EntityBee bee = lowTunnel();
        chunk.setBlock(5, 64, 8, Block.DANDELION);
        for (int z = 5; z <= 11; z++) {
            chunk.setBlock(7, 64, z, Block.STONE);
        }
        boolean outbound = false;
        boolean inbound = false;
        for (int tick = 1; tick <= 650 && !bee.closed; tick++) {
            bee.onUpdate(tick);
            assertEquals(64, bee.getFloorY());
            if (bee.getFloorX() == 7) {
                assertTrue(bee.z <= 5 - bee.getWidth() / 2 || bee.z >= 12 + bee.getWidth() / 2);
                outbound |= !bee.getHasNectar();
                inbound |= bee.getHasNectar();
            }
        }
        assertTrue(outbound);
        assertTrue(inbound);
        assertTrue(bee.closed);
        assertTrue(hive.getOccupants()[0].getHasNectar());
    }

    @Test
    void replansWhenPassageClosesDuringFlight() {
        EntityBee bee = lowTunnel();
        chunk.setBlock(3, 64, 8, Block.DANDELION);
        for (int tick = 1; tick <= 5; tick++) {
            bee.onUpdate(tick);
        }
        assertTrue(bee.x < 8);
        chunk.setBlock(6, 64, 8, Block.STONE);
        chunk.setBlock(6, 64, 7, Block.STILL_WATER);
        chunk.setBlock(6, 64, 9, Block.STILL_LAVA);
        chunk.setBlock(5, 64, 9, Block.FIRE);
        chunk.setBlockAtLayer(6, 64, 10, 1, Block.STILL_WATER);
        for (int tick = 6; tick <= 100 && bee.x > 4; tick++) {
            bee.onUpdate(tick);
            assertFalse(bee.isOnFire());
            if (bee.x > 6 - bee.getWidth() / 2 && bee.x < 7 + bee.getWidth() / 2) {
                assertTrue(bee.z <= 7 - bee.getWidth() / 2 || bee.z >= 11 + bee.getWidth() / 2, tick + " " + bee);
            }
        }
        assertTrue(bee.x < 4);
        assertEquals(bee.getMaxHealth(), bee.getHealth());
    }

    @Test
    void climbsThroughHighOpeningAndDescendsToFlower() {
        for (int y = 61; y <= 68; y++) {
            for (int z = 3; z <= 13; z++) {
                chunk.setBlock(7, y, z, Block.STONE);
            }
        }
        chunk.setBlock(7, 66, 8, Block.AIR);
        chunk.setBlock(5, 64, 8, Block.RED_FLOWER);
        EntityBee bee = bee();
        boolean crossed = false;
        for (int tick = 1; tick <= 100 && (bee.x > 6 || bee.getFloorY() != 64); tick++) {
            bee.onUpdate(tick);
            if (bee.getFloorX() == 7) {
                assertTrue(bee.y >= 66 && bee.y + bee.getHeight() <= 67);
                assertEquals(8, bee.getFloorZ());
                crossed = true;
            }
        }
        assertTrue(crossed);
        assertTrue(bee.x <= 6);
        assertEquals(64, bee.getFloorY());
    }

    @Test
    void refusesDetourThroughUngeneratedChunk() {
        EntityBee bee = new EntityBee(chunk, Entity.getDefaultNBT(new Vector3(0.5, 64.25, 8.5)));
        Chunk ungenerated = mock(Chunk.class);
        when(level.getChunkIfLoaded(-1, 0)).thenReturn(ungenerated);
        chunk.setBlock(0, 64, 6, Block.DANDELION);
        for (BlockFace face : BlockFace.values()) {
            if (face != BlockFace.WEST) {
                chunk.setBlock(face.getXOffset(), 64 + face.getYOffset(), 6 + face.getZOffset(), Block.STONE);
            }
        }
        assertNull(BeePollination.findFlower(bee));
        verify(ungenerated, atLeastOnce()).isGenerated();
        verify(ungenerated, never()).getBlockId(anyInt(), anyInt(), anyInt());
        verify(ungenerated, never()).getBlockId(anyInt(), anyInt(), anyInt(), anyInt());
        verify(level, never()).getChunk(-1, 0);
        verify(level, never()).getChunk(eq(-1), eq(0), anyBoolean());
    }

    @Test
    void skipsSealedFlowerForLowerFlowerInSameColumn() {
        chunk.setBlock(6, 64, 8, Block.DANDELION);
        for (BlockFace face : BlockFace.values()) {
            chunk.setBlock(6 + face.getXOffset(), 64 + face.getYOffset(), 8 + face.getZOffset(), Block.STONE);
        }
        chunk.setBlock(6, 61, 8, Block.DANDELION);
        EntityBee bee = bee();
        for (int tick = 1; tick <= 510 && !bee.getHasNectar(); tick++) {
            bee.onUpdate(tick);
        }
        assertTrue(bee.getHasNectar());
        assertEquals(61, bee.getFloorY());
    }

    @Test
    void pollinatesCoveredFloweringLeavesFromExposedSide() {
        EntityBee bee = lowTunnel();
        chunk.setBlock(5, 64, 8, Block.AZALEA_LEAVES_FLOWERED);
        for (int tick = 1; tick <= 30; tick++) {
            bee.onUpdate(tick);
        }
        assertEquals(6, bee.getFloorX());
        assertEquals(64, bee.getFloorY());
        assertEquals(8, bee.getFloorZ());
        bee.updateMove(400);
        assertTrue(bee.getHasNectar());
    }

    @Test
    void entersFromFarSideWhenNearEntranceIsBlockedMidFlight() {
        EntityBee bee = lowTunnel();
        bee.setHasNectar(true);
        bee.onUpdate(1);
        assertTrue(bee.x > 8.5);
        chunk.setBlock(9, 64, 8, Block.STONE);
        chunk.setBlock(10, 64, 7, Block.STONE);
        chunk.setBlock(10, 64, 9, Block.STONE);
        for (int tick = 2; tick <= 100 && !bee.closed; tick++) {
            bee.onUpdate(tick);
        }
        assertTrue(bee.closed);
        assertEquals(11, bee.getFloorX());
        assertEquals(8, bee.getFloorZ());
        assertTrue(hive.getOccupants()[0].getHasNectar());
    }

    private void sealHive() {
        for (BlockFace face : BlockFace.values()) {
            Vector3 side = NEST.getSide(face);
            chunk.setBlock(side.getFloorX(), side.getFloorY(), side.getFloorZ(), Block.STONE);
        }
    }

    @Test
    void switchesFromSealedHomeToReachableHive() {
        sealHive();
        Vector3 alternative = new Vector3(4, 64, 8);
        chunk.setBlock(4, 64, 8, Block.BEEHIVE);
        var other = new BlockEntityBeehive(chunk, BlockEntity.getDefaultCompound(alternative, BlockEntity.BEEHIVE));
        when(level.getBlockEntityIfLoaded(alternative)).thenReturn(other);
        var nbt = Entity.getDefaultNBT(new Vector3(8.5, 64.25, 8.5))
                .putBoolean("HasNectar", true).putIntArray("HivePos", new int[]{10, 64, 8});
        EntityBee bee = new EntityBee(chunk, nbt);
        for (int tick = 1; tick <= 90 && !bee.closed; tick++) {
            bee.onUpdate(tick);
        }
        assertTrue(bee.closed);
        assertTrue(hive.isEmpty());
        assertTrue(other.getOccupants()[0].getHasNectar());
    }

    @Test
    void foragesReturnsAndDeliversAfterReload() {
        chunk.setBlock(8, 64, 8, Block.DANDELION);
        EntityBee bee = bee();
        bee.setHealth(6);
        for (int tick = 1; tick < 400; tick++) {
            bee.onUpdate(tick);
        }
        assertFalse(bee.getHasNectar());
        bee.onUpdate(400);
        assertTrue(bee.getHasNectar());
        assertTrue(bee.getBooleanEntityProperty("minecraft:has_nectar"));
        for (int tick = 0; tick < 20 && !bee.closed; tick++) {
            bee.onUpdate(401 + tick);
        }
        assertTrue(bee.closed);
        assertEquals(1, hive.getOccupantsCount());
        assertEquals(2400, hive.getOccupants()[0].getTicksLeftToStay());
        assertTrue(hive.getOccupants()[0].getHasNectar());
        hive.saveNBT();
        CompoundTag saved = hive.namedTag.clone();
        hive.close();
        hive = new BlockEntityBeehive(chunk, saved);
        hive.getOccupants()[0].setTicksLeftToStay(1);
        assertFalse(hive.onUpdate());
        assertEquals(1, hive.getHoneyLevel());
        EntityBee released = (EntityBee) chunk.getEntities().values().iterator().next();
        assertFalse(released.getHasNectar());
        assertEquals(6, released.getHealth());
        assertEquals(9.5, released.z);
        released.saveNBT();
        assertArrayEquals(new int[]{10, 64, 8}, released.namedTag.getIntArray("HivePos"));
    }

    @Test
    void brokenFlowerCannotFinishPollination() {
        chunk.setBlock(8, 64, 8, Block.DANDELION);
        EntityBee bee = bee();
        bee.updateMove(399);
        chunk.setBlock(8, 64, 8, Block.AIR);
        bee.updateMove(1);
        assertFalse(bee.getHasNectar());
        assertNull(BeePollination.findFlower(bee));
    }

    @Test
    void flowerSearchDoesNotLoadChunksOrReadUngeneratedTerrain() {
        EntityBee bee = new EntityBee(chunk, Entity.getDefaultNBT(new Vector3(0.5, 64.6, 0.5)));
        Chunk ungenerated = mock(Chunk.class);
        when(level.getChunkIfLoaded(-1, 0)).thenReturn(ungenerated);
        assertNull(BeePollination.findFlower(bee));
        verify(ungenerated, atLeastOnce()).isGenerated();
        verify(ungenerated, never()).getBlockId(anyInt(), anyInt(), anyInt());
        verify(level, atLeastOnce()).getChunkIfLoaded(-1, -1);
        verify(level, never()).getChunk(-1, -1);
        verify(level, never()).getChunk(eq(-1), eq(-1), anyBoolean());
    }

    @Test
    void shelterAndCapacity() {
        when(level.isRaining()).thenReturn(true);
        EntityBee bee = bee();
        for (int tick = 0; tick < 20 && !bee.closed; tick++) {
            bee.updateMove(1);
        }
        assertTrue(bee.closed);
        assertEquals(600, hive.getOccupants()[0].getTicksLeftToStay());
        hive.addOccupant(bee(), 1);
        hive.addOccupant(bee(), 1);
        EntityBee fourth = bee();
        assertNull(hive.addOccupant(fourth));
        assertFalse(fourth.closed);
        assertTrue(hive.onUpdate());
        assertEquals(3, hive.getOccupantsCount());
        when(level.isRaining()).thenReturn(false);
        when(level.isDaytime()).thenReturn(false);
        assertTrue(hive.onUpdate());
        assertEquals(3, hive.getOccupantsCount());
        when(level.isDaytime()).thenReturn(true);
        assertTrue(hive.onUpdate());
        assertEquals(1, hive.getOccupantsCount());
    }

    @Test
    void blockedExitCannotDuplicateHoney() {
        hive.addOccupant(bee(), 1, true);
        for (int i = 0; i < 4; i++) {
            Vector3 side = NEST.getSide(BlockFace.fromHorizontalIndex(i));
            chunk.setBlock(side.getFloorX(), side.getFloorY(), side.getFloorZ(), Block.STONE);
        }
        assertTrue(hive.onUpdate());
        assertEquals(0, hive.getHoneyLevel());
        assertEquals(1, hive.getOccupantsCount());
        chunk.setBlock(10, 64, 9, Block.AIR);
        hive.getOccupants()[0].setTicksLeftToStay(1);
        assertFalse(hive.onUpdate());
        assertEquals(1, hive.getHoneyLevel());
        assertFalse(hive.onUpdate());
        assertEquals(1, hive.getHoneyLevel());
    }

    @Test
    void harvestPersistsAllSixLevelsAndDirection() {
        for (int i = 0; i <= 5; i++) {
            hive.setHoneyLevel(i);
            BlockBeehive block = (BlockBeehive) hive.getBlock();
            assertEquals(i, block.getComparatorInputOverride());
            assertEquals(BlockFace.SOUTH, block.getBlockFace());
            assertEquals(i == 5, block.isFull());
        }
        hive.addOccupant(bee());
        Item silkDrop = hive.getBlock().toItem();
        assertEquals(5, silkDrop.getCustomBlockData().getByte("HoneyLevel"));
        assertEquals(1, silkDrop.getCustomBlockData().getList("Occupants").size());
        assertTrue(hive.getBlock().onActivate(Item.get(Item.SHEARS), null));
        assertTrue(hive.isHoneyEmpty());
        assertEquals(1, hive.getOccupantsCount());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void breakingNeverDuplicatesTheOccupant(boolean silkTouch) throws ReflectiveOperationException {
        level.gameRules = level.getGameRules();
        var vibrations = Level.class.getDeclaredField("vibrationManager");
        vibrations.setAccessible(true);
        vibrations.set(level, level.getVibrationManager());
        Item tool = Item.get(Item.DIAMOND_AXE);
        if (silkTouch) {
            tool.addEnchantment(Enchantment.getEnchantment(Enchantment.ID_SILK_TOUCH).setLevel(1));
        }
        hive.addOccupant(bee());
        doCallRealMethod().when(level).useBreakOn(NEST, BlockFace.UP, tool, null, false);
        assertNotNull(level.useBreakOn(NEST, BlockFace.UP, tool, null, false));
        assertTrue(hive.closed);
        assertEquals(silkTouch ? 0 : 1, chunk.getEntities().size());
        if (silkTouch) {
            verify(level).dropItem(any(Vector3.class), argThat(drop ->
                    drop.getCustomBlockData().getList("Occupants").size() == 1));
        } else {
            verify(level, never()).dropItem(any(Vector3.class), any(Item.class));
        }
    }

    private PlayerInventory hold(Item item) {
        var inventory = new PlayerInventory(player);
        when(player.getInventory()).thenReturn(inventory);
        assertTrue(inventory.setItemInHand(item));
        return inventory;
    }

    @Test
    void smokeAndBottleHarvest() {
        hive.setHoneyLevel(5);
        hive.addOccupant(bee());
        chunk.setBlock(10, 61, 8, Block.SOUL_CAMPFIRE_BLOCK);
        PlayerInventory inventory = hold(Item.get(Item.GLASS_BOTTLE, 0, 2));
        Item bottles = inventory.getItemInHand();
        assertTrue(hive.getBlock().onActivate(bottles, player));
        assertEquals(2, bottles.count, "the caller must not write the detached stack back");
        bottles = inventory.getItemInHand();
        assertEquals(Item.GLASS_BOTTLE, bottles.getId());
        assertEquals(1, bottles.count);
        assertTrue(hive.isHoneyEmpty());
        assertEquals(1, hive.getOccupantsCount());
        verify(player).giveItem(argThat((Item item) -> item.getId() == Item.HONEY_BOTTLE));

        chunk.setBlock(10, 61, 8, Block.SOUL_CAMPFIRE_BLOCK, 4);
        hive.setHoneyLevel(5);
        assertTrue(hive.getBlock().onActivate(bottles, player));
        assertEquals(Item.HONEY_BOTTLE, inventory.getItemInHand().getId());
        assertTrue(hive.isEmpty());
        EntityBee angry = (EntityBee) chunk.getEntities().values().iterator().next();
        assertTrue(angry.isAngry());
        assertSame(player, angry.getTarget());
    }

    @Test
    void cancelledHandChangeLeavesHoneyAndBottlesIntact() {
        hive.setHoneyLevel(5);
        PlayerInventory inventory = mock(PlayerInventory.class);
        when(player.getInventory()).thenReturn(inventory);
        Item bottles = Item.get(Item.GLASS_BOTTLE, 0, 2);
        when(inventory.getItemInHandFast()).thenReturn(bottles);
        assertFalse(hive.getBlock().onActivate(bottles, player));
        verify(inventory).setItemInHandIfUnchanged(any(), anyLong());
        assertTrue(hive.isHoneyFull());
        assertEquals(2, bottles.count);
        verify(player, never()).giveItem(any(Item.class));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void interactionCannotHarvestAfterReplacingTheHand(boolean restoreBottles) throws ReflectiveOperationException {
        hive.setHoneyLevel(5);
        PlayerInventory inventory = hold(Item.get(Item.GLASS_BOTTLE, 0, 2));
        Item bottles = inventory.getItemInHand();
        Item diamonds = Item.get(Item.DIAMOND, 0, 9);
        var server = Level.class.getDeclaredField("server");
        server.setAccessible(true);
        server.set(level, MockServer.get());
        when(level.isYInRange(anyInt())).thenReturn(true);
        doCallRealMethod().when(level).useItemOn(NEST, bottles, BlockFace.UP, 0, 0, 0, player, true);
        var plugins = MockServer.get().getPluginManager();
        doAnswer(i -> {
            inventory.setItemInHand(diamonds);
            if (restoreBottles) {
                inventory.setItemInHand(bottles);
            }
            return null;
        }).when(plugins).callEvent(any(PlayerInteractEvent.class));
        try {
            assertNull(level.useItemOn(NEST, bottles, BlockFace.UP, 0, 0, 0, player, true));
            verify(plugins).callEvent(argThat(event -> event instanceof PlayerInteractEvent e && e.getPlayer() == player));
            assertTrue((restoreBottles ? bottles : diamonds).equalsExact(inventory.getItemInHand()));
            assertTrue(hive.isHoneyFull());
            verify(player, never()).giveItem(any(Item.class));
        } finally {
            doNothing().when(plugins).callEvent(any(PlayerInteractEvent.class));
        }
    }

    @Test
    void staleBottleCannotOverwriteTheNewHeldStack() {
        hive.setHoneyLevel(5);
        Item diamonds = Item.get(Item.DIAMOND, 0, 9);
        PlayerInventory inventory = hold(diamonds);
        assertFalse(hive.getBlock().onActivate(Item.get(Item.GLASS_BOTTLE), player));
        assertTrue(diamonds.equalsExact(inventory.getItemInHand()));
        assertTrue(hive.isHoneyFull());
    }

    @Test
    void calmAdultUsesPlayerQueryAndStillFollowsFlowers() {
        EntityBee bee = bee();
        bee.ticksLived = Math.floorMod(-bee.getId(), 10);
        hold(Item.getBlockItem(Block.DANDELION));
        when(player.canBeFollowed()).thenReturn(true);
        when(level.getNearbyPlayerTargets(any(), same(bee))).thenReturn(new Level.NearbyPlayerTargets(List.of(player)));
        assertSame(player, bee.updateMove(1));
        verify(level).getNearbyPlayerTargets(any(), same(bee));
        verify(level, never()).getNearbyEntities(any(), same(bee));
    }

    @Test
    void missingPlayerIndexFallsBackToFullQuery() {
        EntityBee bee = bee();
        bee.ticksLived = Math.floorMod(-bee.getId(), 10);
        when(level.getNearbyPlayerTargets(any(), same(bee))).thenReturn(null);
        bee.updateMove(1);
        verify(level).getNearbyEntities(any(), same(bee));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void babiesAndBreedingAdultsStillFindOtherBees(boolean baby) {
        EntityBee bee = bee();
        EntityBee other = new EntityBee(chunk, Entity.getDefaultNBT(new Vector3(4.5, 64.5, 8.5)));
        if (baby) {
            bee.setBaby(true);
        } else {
            bee.setInLove();
            other.setInLove();
        }
        bee.ticksLived = Math.floorMod(-bee.getId(), 10);
        when(level.getNearbyEntities(any(), same(bee))).thenReturn(new Entity[]{other});
        assertSame(other, bee.updateMove(1));
        verify(level, never()).getNearbyPlayerTargets(any(), same(bee));
    }

    @Test
    void angryBeeReacquiresNonPlayerAfterReload() {
        var attacker = new EntityCow(chunk, Entity.getDefaultNBT(new Vector3(8.5, 64.25, 8.5)));
        var nbt = Entity.getDefaultNBT(new Vector3(7.5, 64.25, 8.5))
                .putInt("AngerTime", 100).putString("AngryAt", attacker.getUniqueId().toString());
        EntityBee bee = new EntityBee(chunk, nbt);
        bee.ticksLived = Math.floorMod(-bee.getId(), 10);
        when(level.getNearbyEntities(any(), same(bee))).thenReturn(new Entity[]{attacker});
        assertSame(attacker, bee.updateMove(1));
        verify(level, never()).getNearbyPlayerTargets(any(), same(bee));
    }

    @Test
    void flowersBreedAndAccelerateGrowth() {
        EntityBee bee = bee();
        assertFalse(bee.isBreedingItem(Item.getBlockItem(Block.DOUBLE_PLANT, BlockDoublePlant.TALL_GRASS)));
        assertFalse(bee.isBreedingItem(Item.getBlockItem(Block.OPEN_EYEBLOSSOM)));
        Item flower = Item.getBlockItem(Block.DOUBLE_PLANT, BlockDoublePlant.LILAC);
        assertTrue(bee.onInteract(player, flower, bee));
        assertTrue(bee.isInLove());
        assertFalse(bee.onInteract(player, flower, bee));
        EntityBee baby = bee();
        baby.setBaby(true);
        assertTrue(baby.onInteract(player, flower, baby));
        assertEquals(-21600, baby.age);
        baby.saveNBT();
        assertEquals(-21600, new EntityBee(chunk, baby.namedTag.clone()).age);
    }

    @Test
    void breedingSpawnsOneBabyAndStartsCooldown() {
        EntityBee first = bee();
        EntityBee second = bee();
        when(level.getChunkEntities(0, 0, false)).thenReturn(chunk.getEntities());
        Item flower = Item.getBlockItem(Block.DANDELION);
        assertTrue(first.onInteract(player, flower, first));
        assertTrue(second.onInteract(player, flower, second));
        second.entityBaseTick(1);
        first.entityBaseTick(20);
        assertTrue(first.isInLoveCooldown());
        assertTrue(second.isInLoveCooldown());
        assertEquals(3, chunk.getEntities().size());
        assertEquals(1, chunk.getEntities().values().stream().filter(e -> e instanceof EntityBee bee && bee.isBaby()).count());
    }

    @Test
    void cropGrowthRespectsStageCapGameRuleAndCancellation() {
        EntityBee bee = bee();
        bee.setHasNectar(true);
        chunk.setBlock(8, 63, 8, Block.WHEAT_BLOCK, 6);
        assertTrue(BeePollination.growCrop(bee));
        assertEquals(7, chunk.getBlockData(8, 63, 8));
        assertFalse(BeePollination.growCrop(bee));
        chunk.setBlock(8, 63, 8, Block.COCOA, 3);
        level.getGameRules().setGameRule(GameRule.MOB_GRIEFING, false);
        assertFalse(BeePollination.growCrop(bee));
        level.getGameRules().setGameRule(GameRule.MOB_GRIEFING, true);
        assertTrue(BeePollination.growCrop(bee));
        assertEquals(7, chunk.getBlockData(8, 63, 8));
        var plugins = MockServer.get().getPluginManager();
        doAnswer(i -> {
            i.getArgument(0, BlockGrowEvent.class).setCancelled();
            return null;
        }).when(plugins).callEvent(any(BlockGrowEvent.class));
        assertFalse(BeePollination.growCrop(bee));
        assertEquals(7, chunk.getBlockData(8, 63, 8));
    }

    @Test
    void stingOnlyOnceAfterSuccessfulHitAndPersistCountdown() {
        EntityBee bee = bee();
        bee.angerAt(player);
        for (int tick = 0; tick < 24; tick++) {
            bee.entityBaseTick(1);
        }
        when(player.attack(any(EntityDamageByEntityEvent.class))).thenReturn(true);
        bee.attackEntity(player);
        assertTrue(bee.hasStung());
        assertFalse(bee.isAngry());
        assertEquals(1, bee.getDataPropertyInt(Entity.DATA_MARK_VARIANT));
        verify(player).addEffect(argThat(effect -> effect.getId() == Effect.POISON && effect.getDuration() == 200),
                eq(EntityPotionEffectEvent.Cause.ATTACK));
        bee.angerAt(player);
        bee.attackEntity(player);
        verify(player, times(1)).attack(any(EntityDamageEvent.class));
        bee.saveNBT();
        EntityBee reload = new EntityBee(chunk, bee.namedTag.clone());
        assertTrue(reload.hasStung());
        reload.entityBaseTick(1200);
        assertFalse(reload.isAlive());
    }

    @Test
    void attackAlertsOnlyNearbyBeesAndAngerExpires() {
        EntityBee hit = bee();
        EntityBee neighbor = bee();
        EntityBee far = bee();
        far.x += 22;
        when(level.getNearbyEntities(any(), same(hit))).thenReturn(new Entity[]{neighbor, far});
        var event = new EntityDamageByEntityEvent(player, hit, EntityDamageEvent.DamageCause.ENTITY_ATTACK, 1);
        assertTrue(hit.attack(event));
        assertSame(player, hit.getTarget());
        assertSame(player, neighbor.getTarget());
        assertFalse(far.isAngry());
        neighbor.saveNBT();
        EntityBee restored = new EntityBee(chunk, neighbor.namedTag.clone());
        assertTrue(restored.isAngry());
        assertTrue(restored.targetOption(player, 1));
        restored.entityBaseTick(500);
        assertFalse(restored.isAngry());
        assertNull(restored.getTarget());
    }

    @Test
    void cancelledDamageAndBlockedStingsHaveNoSideEffects() {
        EntityBee bee = bee();
        var event = new EntityDamageByEntityEvent(player, bee, EntityDamageEvent.DamageCause.ENTITY_ATTACK, 1);
        event.setCancelled();
        assertFalse(bee.attack(event));
        assertFalse(bee.isAngry());
        bee.angerAt(player);
        for (int i = 0; i < 24; i++) {
            bee.entityBaseTick(1);
        }
        when(player.attack(any(EntityDamageEvent.class))).thenReturn(false);
        bee.attackEntity(player);
        verify(player).attack(any(EntityDamageEvent.class));
        assertTrue(bee.isAngry());
        assertFalse(bee.hasStung());
        verify(player, never()).addEffect(any(), any());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void sealedHiveRetainsOccupantsUntilFireEscapeIsSafe(boolean verticalExit) {
        var occupant = hive.addOccupant(bee(), 0, true);
        sealHive();
        chunk.setBlock(10, 65, 8, Block.FIRE);
        assertTrue(hive.onUpdate());
        assertSame(occupant, hive.getOccupants()[0]);
        assertTrue(chunk.getEntities().isEmpty());
        hive.angerBees(player);
        assertSame(occupant, hive.getOccupants()[0]);
        assertTrue(chunk.getEntities().isEmpty());

        Vector3 exit = NEST.getSide(verticalExit ? BlockFace.DOWN : BlockFace.WEST);
        chunk.setBlock(exit.getFloorX(), exit.getFloorY(), exit.getFloorZ(), Block.AIR);
        for (int i = 0; i < 20 && !hive.isEmpty(); i++) {
            hive.onUpdate();
        }
        assertTrue(hive.isEmpty());
        assertEquals(0, hive.getHoneyLevel());
        Entity escaped = chunk.getEntities().values().iterator().next();
        assertEquals(exit, escaped.floor());
        assertFalse(escaped.isInsideOfSolid());
    }

    @Test
    void breakingASealedHiveStillReleasesItsOccupants() {
        hive.addOccupant(bee());
        sealHive();
        hive.onBreak(player);
        chunk.setBlock(10, 64, 8, Block.AIR);
        assertTrue(hive.isEmpty());
        assertEquals(1, chunk.getEntities().size());
        EntityBee escaped = (EntityBee) chunk.getEntities().values().iterator().next();
        assertFalse(escaped.isInsideOfSolid());
        assertSame(player, escaped.getTarget());
    }

    @Test
    void fireEvacuatesEvenAtNightWithoutProducingHoney() {
        when(level.isDaytime()).thenReturn(false);
        hive.addOccupant(bee(), 0, true);
        chunk.setBlock(9, 64, 8, Block.FIRE);
        assertFalse(hive.onUpdate());
        assertEquals(0, hive.getHoneyLevel());
        EntityBee escaped = (EntityBee) chunk.getEntities().values().iterator().next();
        assertFalse(escaped.isAngry());
        escaped.saveNBT();
        assertTrue(escaped.namedTag.getInt("PanicTicks") >= 400);
        assertFalse(escaped.namedTag.contains("HivePos"));
    }

    @Test
    void failedSpawnRetainsNectarWithoutIncrementingHoney() {
        var occupant = new BlockEntityBeehive.Occupant(1, "MissingBee", new CompoundTag());
        occupant.setHasNectar(true);
        hive.addOccupant(occupant);
        assertTrue(hive.onUpdate());
        assertSame(occupant, hive.getOccupants()[0]);
        assertTrue(occupant.getHasNectar());
        assertEquals(0, hive.getHoneyLevel());
    }

    @Test
    void goldenDandelionPausesBabyGrowthInsideAndOutsideTheHive() {
        EntityBee baby = bee();
        baby.setBaby(true);
        Item golden = Item.getBlockItem(Block.GOLDEN_DANDELION);
        assertTrue(baby.onInteract(player, golden, baby));
        baby.entityBaseTick(20);
        assertEquals(-24000, baby.age);
        hive.addOccupant(baby, 1);
        assertFalse(hive.onUpdate());
        EntityBee released = (EntityBee) chunk.getEntities().values().iterator().next();
        assertEquals(-24000, released.age);
        assertTrue(released.onInteract(player, golden, released));
        released.entityBaseTick(20);
        assertEquals(-23980, released.age);
    }

    @Test
    void feedingDangerousFlowersAppliesEffects() {
        EntityBee bee = bee();
        assertTrue(bee.onInteract(player, Item.getBlockItem(Block.OPEN_EYEBLOSSOM), bee));
        assertTrue(bee.hasEffect(Effect.POISON));
        assertFalse(bee.isInLove());
        assertTrue(bee.onInteract(player, Item.getBlockItem(Block.WITHER_ROSE), bee));
        assertTrue(bee.hasEffect(Effect.WITHER));
    }

    @Test
    void hivePlacedByCommandGetsAnOccupantContainer() {
        hive.close();
        hive = null;
        Block block = block(NEST);
        block.onUpdate(Level.BLOCK_UPDATE_NORMAL);
        verify(level).scheduleUpdate(block, 1);
        block.onUpdate(Level.BLOCK_UPDATE_SCHEDULED);
        assertInstanceOf(BlockEntityBeehive.class, chunk.getTile(10, 64, 8));
    }

    @Test
    void peacefulDoesNotDeleteBees() {
        when(MockServer.get().getDifficulty()).thenReturn(0);
        EntityBee bee = bee();
        bee.angerAt(player);
        assertTrue(bee.onUpdate(1));
        assertFalse(bee.isAngry());
        assertFalse(bee.closed);
    }
}
