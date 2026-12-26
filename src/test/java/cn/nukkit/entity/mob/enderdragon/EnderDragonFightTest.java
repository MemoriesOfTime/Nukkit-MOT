package cn.nukkit.entity.mob.enderdragon;

import cn.nukkit.MockServer;
import cn.nukkit.Player;
import cn.nukkit.block.Block;
import cn.nukkit.blockentity.BlockEntity;
import cn.nukkit.blockentity.BlockEntityEndGateway;
import cn.nukkit.entity.Entity;
import cn.nukkit.entity.item.EntityEndCrystal;
import cn.nukkit.entity.mob.EntityEnderDragon;
import cn.nukkit.entity.projectile.EntityEnderPearl;
import cn.nukkit.event.block.BlockExplodeEvent;
import cn.nukkit.event.entity.EntityCombustByBlockEvent;
import cn.nukkit.event.entity.EntityDeathEvent;
import cn.nukkit.event.entity.EntityExplodeEvent;
import cn.nukkit.event.entity.EntitySpawnEvent;
import cn.nukkit.event.player.PlayerTeleportEvent.TeleportCause;
import cn.nukkit.level.GameRules;
import cn.nukkit.level.Level;
import cn.nukkit.level.Location;
import cn.nukkit.level.Sound;
import cn.nukkit.level.format.anvil.Chunk;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.format.generic.BaseLevelProvider;
import cn.nukkit.level.format.leveldb.LevelDBProvider;
import cn.nukkit.level.generator.populator.impl.PopulatorEndObsidianPillar.ObsidianPillar;
import cn.nukkit.level.particle.HugeExplodeSeedParticle;
import cn.nukkit.level.vibration.VibrationManager;
import cn.nukkit.math.AxisAlignedBB;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.math.SimpleAxisAlignedBB;
import cn.nukkit.math.Vector3;
import cn.nukkit.nbt.NBTIO;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.IntTag;
import cn.nukkit.nbt.tag.ListTag;
import cn.nukkit.network.protocol.*;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

import java.nio.ByteOrder;
import java.util.HashSet;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class EnderDragonFightTest {
    private Level level;
    private Player player;
    private BaseFullChunk chunk;
    private CompoundTag world;
    private final AtomicReference<byte[]> stored = new AtomicReference<>();

    @BeforeAll
    static void boot() {
        MockServer.init();
        BlockEntity.registerBlockEntity(BlockEntity.END_GATEWAY, BlockEntityEndGateway.class);
        Entity.registerEntity("EnderDragon", EntityEnderDragon.class);
        Entity.registerEntity("EndCrystal", EntityEndCrystal.class);
    }

    @BeforeEach
    void world() {
        world = new CompoundTag();
        level = mock(Level.class);
        level.isBeingConverted = true;
        when(level.getAutoSave()).thenReturn(true);
        when(level.getGameRules()).thenReturn(GameRules.getDefault());
        chunk = mock(BaseFullChunk.class);
        BaseLevelProvider provider = mock(BaseLevelProvider.class);
        when(chunk.getProvider()).thenReturn(provider);
        when(provider.getLevel()).thenReturn(level);
        when(provider.getLevelData()).thenReturn(world);
        when(level.getProvider()).thenReturn(provider);
        when(level.getServer()).thenReturn(MockServer.get());
        when(level.getMaxBlockY()).thenReturn(255);
        when(level.getHighestBlockAt(0, 0)).thenReturn(66);
        when(level.getChunk(anyInt(), anyInt())).thenReturn(chunk);
        when(level.getChunk(anyInt(), anyInt(), anyBoolean())).thenReturn(chunk);
        when(level.getChunkIfLoaded(anyInt(), anyInt())).thenReturn(chunk);
        when(chunk.isPopulated()).thenReturn(true);
        when(level.populateChunk(anyInt(), anyInt())).thenReturn(true);
        when(level.getNearbyEntities(any())).thenReturn(new Entity[0]);
        when(level.getNearbyEntities(any(), any())).thenReturn(new Entity[0]);
        when(level.getVibrationManager()).thenReturn(mock(VibrationManager.class));
        when(level.getEntities()).thenReturn(new Entity[0]);
        player = mock(Player.class);
        player.protocol = ProtocolInfo.CURRENT_PROTOCOL;
        player.spawned = true;
        when(player.isAlive()).thenReturn(true);
        when(player.isOnline()).thenReturn(true);
        when(level.getPlayers()).thenReturn(Map.of(1L, player));
    }

    @Test
    void coldPopulatedArenaLoadsInBatches() {
        var loaded = new HashSet<Long>();
        when(level.getChunkIfLoaded(anyInt(), anyInt())).thenAnswer(call ->
                loaded.contains(Level.chunkHash(call.getArgument(0), call.getArgument(1))) ? chunk : null);
        when(level.getChunk(anyInt(), anyInt(), eq(true))).thenAnswer(call -> {
            loaded.add(Level.chunkHash(call.getArgument(0), call.getArgument(1)));
            return chunk;
        });
        EnderDragonFight fight = new EnderDragonFight(level);
        for (int i = 0; i < 40 && !fight.isArenaReady(); i++) {
            int before = loaded.size();
            fight.tick();
            assertTrue(loaded.size() - before <= 9);
        }
        assertTrue(fight.isArenaReady());
        assertEquals(289, loaded.size());
    }

    @Test
    void asyncArenaWaitsForCenterAndPopulationNeighboursEvenOnRejection() {
        when(level.isAsyncChunkLoadEnabled()).thenReturn(true);
        when(level.getChunkIfLoaded(anyInt(), anyInt())).thenReturn(null);
        EnderDragonFight fight = new EnderDragonFight(level);
        fight.tick();
        verify(level, times(9)).requestChunkLoadAsync(anyInt(), anyInt());
        verify(level, never()).getChunk(anyInt(), anyInt(), eq(true));
        verify(level, never()).populateChunk(anyInt(), anyInt());

        when(level.getChunkIfLoaded(anyInt(), anyInt())).thenReturn(chunk);
        when(chunk.isPopulated()).thenReturn(false);
        when(level.getChunkIfLoaded(-9, -9)).thenReturn(null);
        fight.tick();
        verify(level).requestChunkLoadAsync(-9, -9);
        verify(level, never()).populateChunk(-8, -8);
        assertFalse(fight.isArenaReady());

        when(level.getChunkIfLoaded(-9, -9)).thenReturn(chunk);
        fight.tick();
        verify(level).populateChunk(-8, -8);
        assertTrue(fight.isArenaReady());
    }

    @Test
    void pillarGeneratesOneVulnerableCrystalBeforeTheFightHasViewers() {
        when(level.getPlayers()).thenReturn(Map.of());
        EnderDragonFight fight = new EnderDragonFight(level);
        ObsidianPillar pillar = ObsidianPillar.getObsidianPillars(level.getSeed())[0];
        int x = pillar.getCenterX();
        int z = pillar.getCenterZ();
        when(chunk.getX()).thenReturn(x >> 4);
        when(chunk.getZ()).thenReturn(z >> 4);
        when(chunk.isGenerated()).thenReturn(true);
        when(chunk.isPopulated()).thenReturn(true);
        fight.beforeChunkPopulateEvent(chunk);
        verify(level, never()).addEntity(isA(EntityEndCrystal.class));

        when(level.getBlockIdAt(x, pillar.getHeight(), z)).thenReturn(Block.BEDROCK);
        fight.beforeChunkPopulateEvent(chunk);
        var captor = ArgumentCaptor.forClass(EntityEndCrystal.class);
        verify(level).addEntity(captor.capture());
        EntityEndCrystal crystal = captor.getValue();
        assertFalse(crystal.invulnerable);
        assertTrue(crystal.showBase());
        assertEquals(0, crystal.distanceSquared(new Vector3(x + 0.5, pillar.getHeight() + 1, z + 0.5)));

        when(level.getNearbyEntities(any())).thenReturn(new Entity[]{crystal});
        fight.beforeChunkPopulateEvent(chunk);
        verify(level, times(1)).addEntity(isA(EntityEndCrystal.class));
    }

    @Test
    void endFireStaysUnderCrystalsWithoutIgnitingThem() {
        var fight = new EnderDragonFight(level);
        when(level.getEnderDragonFight()).thenReturn(fight);
        var tag = Entity.getDefaultNBT(new Vector3(42.5, 89, 0.5)).putShort("Fire", 156);
        var crystal = new EntityEndCrystal(chunk, tag);
        assertFalse(crystal.isOnFire());
        assertTrue(crystal.getDataFlag(Entity.DATA_FLAGS, Entity.DATA_FLAG_FIRE_IMMUNE));

        crystal.onUpdate(crystal.lastUpdate);
        verify(level).setBlockAt(42, 89, 0, Block.FIRE);
        Block.get(Block.FIRE).onEntityCollide(crystal);
        verify(MockServer.get().getPluginManager(), never()).callEvent(isA(EntityCombustByBlockEvent.class));
        crystal.setOnFire(8);
        assertFalse(crystal.isOnFire());
        assertFalse(crystal.getDataFlag(Entity.DATA_FLAGS, Entity.DATA_FLAG_ONFIRE));
        crystal.saveNBT();
        assertEquals(0, crystal.namedTag.getShort("Fire"));
    }

    @Test
    void pillarBlastPrecedesCrystalAndUsesBedrockEffectsForEachViewer() {
        var pillars = new DragonPillars(level);
        var top = pillars.crystalPosition(5);
        var legacy = mock(Player.class);
        legacy.protocol = ProtocolInfo.v1_12_0;
        var viewer = mock(Player.class);
        viewer.protocol = ProtocolInfo.v1_13_0;
        when(chunk.isGenerated()).thenReturn(true);
        when(level.getChunkPlayers(top.x >> 4, top.z >> 4)).thenReturn(Map.of(1, viewer, 2, legacy));
        pillars.rebuild(5, true);

        var explosion = ArgumentCaptor.forClass(LevelEventPacket.class);
        var debris = ArgumentCaptor.forClass(LevelEventGenericPacket.class);
        var order = inOrder(viewer, level);
        order.verify(viewer).dataPacket(explosion.capture());
        order.verify(viewer).dataPacket(debris.capture());
        order.verify(level).addEntity(isA(EntityEndCrystal.class));
        var event = explosion.getValue();
        assertEquals(2025, event.evid);
        assertEquals(5, event.data);
        assertEquals(top.x + 0.5, event.x);
        assertEquals(top.y - 1, event.y);
        assertEquals(top.z + 0.5, event.z);
        assertEquals(2026, debris.getValue().eventId);
        var data = debris.getValue().tag;
        assertEquals(event.x, data.getFloat("originX"));
        assertEquals(event.y, data.getFloat("originY"));
        assertEquals(event.z, data.getFloat("originZ"));
        assertEquals(5f, data.getFloat("radius"));
        assertTrue(data.contains("size"));
        assertEquals(0, data.getInt("size"));
        verify(level).setBlockAt(top.x, top.y, top.z, Block.FIRE);
        verify(level).addParticle(isA(HugeExplodeSeedParticle.class), same(legacy));
        verify(legacy, never()).dataPacket(isA(LevelEventGenericPacket.class));
        verify(level, never()).addParticle(isA(HugeExplodeSeedParticle.class));
        verify(level, never()).addSound(any(), eq(Sound.RANDOM_EXPLODE));
    }

    @Test
    void cancelledAndRepairedPillarsDoNotPlayExplosionEffects() {
        var pillars = new DragonPillars(level);
        when(level.getChunkPlayers(anyInt(), anyInt())).thenReturn(Map.of(1, player));
        var plugins = MockServer.get().getPluginManager();
        doAnswer(call -> {
            call.getArgument(0, BlockExplodeEvent.class).setCancelled();
            return null;
        }).doNothing().when(plugins).callEvent(isA(BlockExplodeEvent.class));
        pillars.rebuild(0, true);
        pillars.rebuild(1, false);
        verify(player, never()).dataPacket(isA(LevelEventPacket.class));
        verify(player, never()).dataPacket(isA(LevelEventGenericPacket.class));
        verify(level, never()).addLevelSoundEvent(any(), eq(LevelSoundEventPacket.SOUND_EXPLODE),
                anyInt(), anyString(), anyBoolean(), anyBoolean(), any(Player[].class));
    }

    @Test
    void rebuiltPillarCrystalsSurviveChunkReloadAtNegativeCoordinates() {
        var pillars = new DragonPillars(level);
        var positions = ObsidianPillar.getObsidianPillars(level.getSeed());
        when(chunk.isGenerated()).thenReturn(true);
        for (int i = 0; i < positions.length; i++) {
            int cx = positions[i].getCenterX() >> 4;
            int cz = positions[i].getCenterZ() >> 4;
            when(chunk.getX()).thenReturn(cx);
            when(chunk.getZ()).thenReturn(cz);
            clearInvocations(level);
            pillars.rebuild(i, false);
            var captor = ArgumentCaptor.forClass(EntityEndCrystal.class);
            verify(level).addEntity(captor.capture());
            EntityEndCrystal crystal = captor.getValue();
            verify(level, never()).getChunk(anyInt(), anyInt(), eq(true));
            crystal.saveNBT();
            var snapshot = new CompoundTag().putInt("xPos", cx).putInt("zPos", cz)
                    .putList(new ListTag<CompoundTag>("Entities").add(crystal.namedTag.clone()));
            Chunk restored = new Chunk(level.getProvider(), snapshot);
            restored.initChunk();
            assertEquals(1, restored.getEntities().size());
            assertEquals(crystal.getUniqueId(), restored.getEntities().values().iterator().next().getUniqueId());
            assertEquals(new BlockVector3(0, 128, 0),
                    restored.getEntities().values().iterator().next().getDataProperty(Entity.DATA_BLOCK_TARGET).getData());
        }
    }

    @Test
    void arenaWaitsForPopulationAndOnlyTracksOneDragon() {
        EntityEnderDragon dragon = mock(EntityEnderDragon.class);
        when(dragon.getUniqueId()).thenReturn(UUID.randomUUID());
        when(dragon.getId()).thenReturn(17L);
        when(dragon.getHealth()).thenReturn(200f, 200f, 100f);
        when(dragon.getMaxHealth()).thenReturn(200);
        when(dragon.getName()).thenReturn("Ender Dragon");
        when(dragon.isAlive()).thenReturn(true);
        when(level.getEntities()).thenReturn(new Entity[]{dragon});
        when(level.populateChunk(0, 0)).thenReturn(false, true);
        EnderDragonFight fight = new EnderDragonFight(level);
        fight.tick();
        assertFalse(fight.hasExitPortal());
        fight.tick();
        assertEquals(66, fight.getExitPortalLocation().y);
        verify(dragon).setFight(fight);
        fight.updateDragon(dragon);
        fight.onDragonKilled(mock(EntityEnderDragon.class));
        assertFalse(fight.isDragonKilled());
        fight.onDragonClosed(dragon);
        verify(player).dataPacket(argThat(packet -> packet instanceof BossEventPacket bar
                && bar.type == BossEventPacket.TYPE_SHOW && bar.healthPercent == 1f && bar.filteredTitle.equals(bar.title)));
        verify(player).dataPacket(argThat(packet -> packet instanceof BossEventPacket bar
                && bar.type == BossEventPacket.TYPE_HEALTH_PERCENT && bar.healthPercent == 0.5f));
        verify(player).dataPacket(argThat(packet -> packet instanceof BossEventPacket bar
                && bar.type == BossEventPacket.TYPE_HIDE && bar.bossEid == 17));
    }

    @Test
    void barFollowsHealthAndSurvivesLeavingAndReenteringTheArena() {
        EnderDragonFight fight = new EnderDragonFight(level);
        fight.tick();
        var dragons = ArgumentCaptor.forClass(EntityEnderDragon.class);
        verify(level).addEntity(dragons.capture());
        verify(player).dataPacket(argThat(packet -> packet instanceof BossEventPacket bar
                && bar.type == BossEventPacket.TYPE_SHOW && bar.healthPercent == 1f));
        EntityEnderDragon dragon = dragons.getValue();
        dragon.setHealth(100);
        dragon.setHealth(150);
        verify(player).dataPacket(argThat(packet -> packet instanceof BossEventPacket bar
                && bar.type == BossEventPacket.TYPE_HEALTH_PERCENT && bar.healthPercent == 0.5f));
        verify(player).dataPacket(argThat(packet -> packet instanceof BossEventPacket bar
                && bar.type == BossEventPacket.TYPE_HEALTH_PERCENT && bar.healthPercent == 0.75f));
        fight.tick();
        verify(player, times(1)).dataPacket(argThat(packet -> packet instanceof BossEventPacket bar
                && bar.type == BossEventPacket.TYPE_SHOW));

        when(level.getPlayers()).thenReturn(Map.of());
        fight.tick();
        verify(player).dataPacket(argThat(packet -> packet instanceof BossEventPacket bar
                && bar.type == BossEventPacket.TYPE_HIDE));
        when(level.getPlayers()).thenReturn(Map.of(1L, player));
        fight.tick();
        verify(player, times(2)).dataPacket(argThat(packet -> packet instanceof BossEventPacket bar
                && bar.type == BossEventPacket.TYPE_SHOW));
        verify(player).dataPacket(argThat(packet -> packet instanceof BossEventPacket bar
                && bar.type == BossEventPacket.TYPE_SHOW && bar.healthPercent == 0.75f));
        dragon.close();
        verify(player, times(2)).dataPacket(argThat(packet -> packet instanceof BossEventPacket bar
                && bar.type == BossEventPacket.TYPE_HIDE));
    }

    @Test
    void legacyDragonBarRefreshesHealthWhenTheActorReturns() {
        player.protocol = ProtocolInfo.v1_1_0;
        EnderDragonFight fight = new EnderDragonFight(level);
        fight.tick();
        var dragons = ArgumentCaptor.forClass(EntityEnderDragon.class);
        verify(level).addEntity(dragons.capture());
        EntityEnderDragon dragon = dragons.getValue();
        clearInvocations(player);

        dragon.setHealth(100);
        verify(player).dataPacket(argThat(packet -> packet instanceof UpdateAttributesPacket attributes
                && attributes.entityId == dragon.getId() && attributes.entries[0].getMaxValue() == 200
                && attributes.entries[0].getValue() == 100));
        verify(player, never()).dataPacket(isA(BossEventPacket.class));

        clearInvocations(player);
        fight.onDragonSpawned(dragon, player);
        var order = inOrder(player);
        order.verify(player).dataPacket(argThat(packet -> packet instanceof UpdateAttributesPacket attributes
                && attributes.entityId == dragon.getId() && attributes.entries[0].getValue() == 100));
        order.verify(player).dataPacket(argThat(packet -> packet instanceof BossEventPacket bar
                && bar.type == BossEventPacket.TYPE_SHOW && bar.bossEid == dragon.getId()));
        fight.close();
        verify(player).dataPacket(argThat(packet -> packet instanceof BossEventPacket bar
                && bar.type == BossEventPacket.TYPE_HIDE && bar.bossEid == dragon.getId()));
    }

    @Test
    void aReconnectingPlayerGetsOneCurrentBarAfterJoining() {
        when(level.getCurrentTick()).thenReturn(20L);
        EnderDragonFight fight = new EnderDragonFight(level);
        fight.tick();
        var dragons = ArgumentCaptor.forClass(EntityEnderDragon.class);
        verify(level).addEntity(dragons.capture());
        verify(player).dataPacket(argThat(packet -> packet instanceof BossEventPacket bar
                && bar.type == BossEventPacket.TYPE_SHOW && bar.healthPercent == 1f));
        Player reconnect = mock(Player.class);
        reconnect.protocol = ProtocolInfo.CURRENT_PROTOCOL;
        when(reconnect.isAlive()).thenReturn(true);
        when(reconnect.isOnline()).thenReturn(true);
        when(level.getPlayers()).thenReturn(Map.of(1L, reconnect));
        when(level.getCurrentTick()).thenReturn(40L);
        fight.tick();
        verify(player).dataPacket(argThat(packet -> packet instanceof BossEventPacket bar
                && bar.type == BossEventPacket.TYPE_HIDE));
        verify(reconnect, never()).dataPacket(isA(BossEventPacket.class));

        dragons.getValue().setHealth(150);
        reconnect.spawned = true;
        when(level.getCurrentTick()).thenReturn(60L);
        fight.tick();
        verify(reconnect).dataPacket(argThat(packet -> packet instanceof BossEventPacket bar
                && bar.type == BossEventPacket.TYPE_SHOW && bar.healthPercent == 0.75f));
        fight.close();
        verify(reconnect).dataPacket(argThat(packet -> packet instanceof BossEventPacket bar
                && bar.type == BossEventPacket.TYPE_HIDE));
    }

    @Test
    void nativeBarReturnsWithTheClientActorButNeverForSpectators() {
        EnderDragonFight fight = new EnderDragonFight(level);
        fight.tick();
        var dragons = ArgumentCaptor.forClass(EntityEnderDragon.class);
        verify(level).addEntity(dragons.capture());
        EntityEnderDragon dragon = dragons.getValue();
        dragon.setHealth(120);
        clearInvocations(player);
        fight.onDragonSpawned(dragon, player);
        verify(player).dataPacket(argThat(packet -> packet instanceof BossEventPacket bar
                && bar.type == BossEventPacket.TYPE_SHOW && bar.bossEid == dragon.getId() && bar.healthPercent == 0.6f));
        when(player.isSpectator()).thenReturn(true);
        fight.onDragonSpawned(dragon, player);
        verify(player, times(1)).dataPacket(isA(BossEventPacket.class));
    }

    @Test
    void bossBarTracksDistanceFromTheDragonWithoutPausingTheArena() {
        when(player.distanceSquared(isA(EntityEnderDragon.class))).thenReturn(126d * 126, 125d * 125, 126d * 126);
        EnderDragonFight fight = new EnderDragonFight(level);
        when(level.getCurrentTick()).thenReturn(20L);
        fight.tick();
        assertTrue(fight.isArenaReady());
        verify(player, never()).dataPacket(isA(BossEventPacket.class));

        when(level.getCurrentTick()).thenReturn(40L);
        fight.tick();
        verify(player).dataPacket(argThat(packet -> packet instanceof BossEventPacket bar && bar.type == BossEventPacket.TYPE_SHOW));

        when(level.getCurrentTick()).thenReturn(60L);
        fight.tick();
        assertTrue(fight.isArenaReady());
        verify(player).dataPacket(argThat(packet -> packet instanceof BossEventPacket bar && bar.type == BossEventPacket.TYPE_HIDE));
        verify(level).addEntity(isA(EntityEnderDragon.class));
    }

    @Test
    void reloadAtLastDeathTickWaitsForArenaAndSettlesFirstKillOnce() {
        EnderDragonFight fight = new EnderDragonFight(level);
        fight.tick();
        var dragons = ArgumentCaptor.forClass(EntityEnderDragon.class);
        verify(level).addEntity(dragons.capture());
        EntityEnderDragon dragon = dragons.getValue();
        dragon.setPhase(DragonPhase.SITTING_SCANNING);
        dragon.setHealth(0);
        for (int tick = 1; tick < 200; tick++) {
            dragon.onUpdate(tick);
        }
        dragon.saveNBT();
        fight.save();
        EnderDragonFight restored = new EnderDragonFight(level);
        when(level.getEnderDragonFight()).thenReturn(restored);
        when(level.populateChunk(0, 0)).thenReturn(false, true);
        EntityEnderDragon loaded = new EntityEnderDragon(chunk, dragon.namedTag.clone());
        when(level.getEntities()).thenReturn(new Entity[]{loaded});
        clearInvocations(level);
        assertTrue(loaded.onUpdate(200));
        restored.tick();
        assertTrue(loaded.onUpdate(201));
        verify(level, never()).dropExpOrb(any(), anyInt());
        restored.tick();
        assertFalse(loaded.onUpdate(202));
        restored.tick();
        assertTrue(restored.isDragonKilled());
        assertTrue(restored.isPreviouslyKilled());
        verify(level).dropExpOrb(loaded, 960);
        verify(level).dropExpOrb(loaded, 2400);
        verify(level).setBlockAt(0, 70, 0, Block.DRAGON_EGG);
        verify(level).setBlockAt(1, 66, 0, Block.END_PORTAL);
        assertEquals(19, world.getCompound("EnderDragonFight").getIntArray("Gateways").length);
        verify(level, never()).addEntity(isA(EntityEnderDragon.class));
    }

    @Test
    void dragonClosedByDeathListenerStillSettlesFirstKillOnce() {
        EnderDragonFight fight = new EnderDragonFight(level);
        fight.tick();
        var dragons = ArgumentCaptor.forClass(EntityEnderDragon.class);
        verify(level).addEntity(dragons.capture());
        EntityEnderDragon dragon = dragons.getValue();
        var plugins = level.getServer().getPluginManager();
        doAnswer(call -> {
            EntityDeathEvent event = call.getArgument(0);
            event.getEntity().close();
            assertTrue(dragon.isClosed());
            assertFalse(fight.isDragonKilled());
            fight.tick();
            return null;
        }).doNothing().when(plugins).callEvent(isA(EntityDeathEvent.class));

        dragon.setPhase(DragonPhase.SITTING_SCANNING);
        dragon.setHealth(0);
        for (int tick = 1; tick <= 200; tick++) {
            dragon.onUpdate(tick);
        }

        verify(plugins).callEvent(argThat(event -> event instanceof EntityDeathEvent death && death.getEntity() == dragon));
        assertTrue(fight.isDragonKilled());
        assertTrue(fight.isPreviouslyKilled());
        verify(level, times(10)).dropExpOrb(dragon, 960);
        verify(level).dropExpOrb(dragon, 2400);
        verify(level).setBlockAt(0, 70, 0, Block.DRAGON_EGG);
        verify(level).setBlockAt(1, 66, 0, Block.END_PORTAL);
        assertEquals(19, world.getCompound("EnderDragonFight").getIntArray("Gateways").length);
        for (int tick = 0; tick < 1200; tick++) {
            fight.tick();
        }
        verify(level).addEntity(isA(EntityEnderDragon.class));
    }

    @Test
    void dragonRemovedBySpawnListenerIsRetriedAfterDelay() {
        var plugins = level.getServer().getPluginManager();
        doAnswer(call -> {
            EntitySpawnEvent event = call.getArgument(0);
            event.getEntity().close();
            return null;
        }).doNothing().when(plugins).callEvent(isA(EntitySpawnEvent.class));
        EnderDragonFight fight = new EnderDragonFight(level);
        fight.tick();
        fight.tick();
        verify(level).addEntity(isA(EntityEnderDragon.class));
        for (int i = 0; i < 1200; i++) {
            fight.tick();
        }
        var dragons = ArgumentCaptor.forClass(EntityEnderDragon.class);
        verify(level, times(2)).addEntity(dragons.capture());
        assertTrue(dragons.getAllValues().get(0).isClosed());
        assertFalse(dragons.getValue().isClosed());
        dragons.getValue().kill();
        assertTrue(fight.isDragonKilled());
    }

    @Test
    void closedDragonWithoutRemovalCallbackDoesNotBlockReplacement() {
        EntityEnderDragon dragon = mock(EntityEnderDragon.class);
        when(dragon.getUniqueId()).thenReturn(UUID.randomUUID());
        when(dragon.isAlive()).thenReturn(true);
        when(level.getEntities()).thenReturn(new Entity[]{dragon});
        EnderDragonFight fight = new EnderDragonFight(level);
        fight.tick();
        verify(dragon).setFight(fight);
        when(dragon.isClosed()).thenReturn(true);
        for (int tick = 0; tick < 1200; tick++) {
            fight.tick();
        }
        verify(level).addEntity(isA(EntityEnderDragon.class));
    }

    @Test
    void ritualResumesAtSavedTickAndAbortsWhenOneCrystalBreaks() {
        when(level.getBlockIdAt(1, 66, 0)).thenReturn(Block.END_PORTAL);
        EnderDragonFight fight = new EnderDragonFight(level);
        fight.tick();
        assertTrue(fight.isDragonKilled());
        fight.tryRespawn();
        assertFalse(world.getCompound("EnderDragonFight").contains("RespawnStage"));
        EntityEndCrystal[] crystals = placeCrystals();
        fight.tryRespawn();
        for (int i = 0; i < 55; i++) {
            fight.tick();
        }
        fight.save();
        EnderDragonFight restored = new EnderDragonFight(level);
        restored.tick();
        restored.save();
        CompoundTag state = world.getCompound("EnderDragonFight");
        assertEquals("PREPARING_TO_SUMMON_PILLARS", state.getString("RespawnStage"));
        assertEquals(55, state.getInt("RespawnTime"));
        assertEquals(20, state.getIntArray("Gateways").length);
        restored.onCrystalDestroyed(crystals[0], null);
        assertFalse(world.getCompound("EnderDragonFight").contains("RespawnStage"));
        verify(level).setBlockAt(1, 66, 0, Block.END_PORTAL);
    }

    private EntityEndCrystal[] placeCrystals() {
        EntityEndCrystal[] crystals = new EntityEndCrystal[4];
        for (int i = 0; i < 4; i++) {
            crystals[i] = mock(EntityEndCrystal.class);
            when(crystals[i].isAlive()).thenReturn(true);
            when(crystals[i].getUniqueId()).thenReturn(UUID.randomUUID());
            when(crystals[i].add(0, 1, 0)).thenReturn(new Location(0, 68, 0, level));
        }
        when(level.getNearbyEntities(any())).thenAnswer(call -> {
            AxisAlignedBB box = call.getArgument(0);
            if (box.getMinY() != 67) {
                return new Entity[0];
            }
            int index = box.getMinX() == -3 ? 0 : box.getMinX() == 3 ? 1 : box.getMinZ() == -3 ? 2 : 3;
            return new Entity[]{crystals[index]};
        });
        return crystals;
    }

    @Test
    void legacyPortalRechecksCrystalsPlacedBeforeTheArenaWasReady() {
        when(level.getBlockIdAt(1, 66, 0)).thenReturn(Block.END_PORTAL);
        when(level.populateChunk(8, 8)).thenReturn(false, true);
        EnderDragonFight fight = new EnderDragonFight(level);
        fight.tick();
        assertFalse(fight.isArenaReady());
        placeCrystals();
        fight.tryRespawn();
        assertFalse(fight.hasExitPortal());

        fight.tick();
        fight.save();

        assertTrue(fight.isArenaReady());
        CompoundTag state = world.getCompound("EnderDragonFight");
        assertEquals("PREPARING_TO_SUMMON_PILLARS", state.getString("RespawnStage"));
        assertEquals(4, state.getList("RespawnCrystals", CompoundTag.class).size());
        verify(level).setBlockAt(1, 66, 0, Block.AIR);
        verify(level, never()).addEntity(isA(EntityEnderDragon.class));
    }

    @Test
    void oneCrystalCannotFillAllFourRitualSlots() {
        when(level.getBlockIdAt(1, 66, 0)).thenReturn(Block.END_PORTAL);
        var crystal = new EntityEndCrystal(chunk, Entity.getDefaultNBT(new Vector3(.5, 67, 3.5)));
        when(level.getNearbyEntities(any())).thenReturn(new Entity[]{crystal});
        EnderDragonFight fight = new EnderDragonFight(level);
        fight.tick();
        assertTrue(fight.isDragonKilled());
        assertFalse(world.getCompound("EnderDragonFight").contains("RespawnStage"));
        verify(level, never()).setBlockAt(1, 66, 0, Block.AIR);
    }

    @Test
    void ritualAimsAtSkyThenPillarAndClearsSurvivingBeamsOnAbort() {
        EnderDragonFight fight = new EnderDragonFight(level);
        EntityEndCrystal[] crystals = startRitual(fight);
        EntityEndCrystal survivor = spy(new EntityEndCrystal(chunk, Entity.getDefaultNBT(new Vector3(-2.5, 67, .5))));
        doReturn(crystals[0].getUniqueId()).when(survivor).getUniqueId();
        crystals[0] = survivor;
        when(level.getEntities()).thenReturn(crystals);

        fight.tick();
        assertEquals(new BlockVector3(0, 128, 0), survivor.getDataProperty(Entity.DATA_BLOCK_TARGET).getData());
        assertEquals(new Vector3(0, 128, 0), survivor.getDataPropertyPos(Entity.DATA_BLOCK_TARGET));
        for (int tick = 1; tick < 102; tick++) {
            fight.tick();
        }
        ObsidianPillar first = ObsidianPillar.getObsidianPillars(level.getSeed())[0];
        assertEquals(new BlockVector3(first.getCenterX(), first.getHeight() + 1, first.getCenterZ()),
                survivor.getDataProperty(Entity.DATA_BLOCK_TARGET).getData());
        fight.onCrystalDestroyed(crystals[1], null);
        assertEquals(new BlockVector3(), survivor.getDataProperty(Entity.DATA_BLOCK_TARGET).getData());
    }

    @Test
    void firstKillAndRespawnConsumeOneGatewayEachAndAwardOneEgg() {
        EnderDragonFight fight = new EnderDragonFight(level);
        var viewer = mock(Player.class);
        viewer.protocol = ProtocolInfo.CURRENT_PROTOCOL;
        when(level.getChunkPlayers(anyInt(), anyInt())).thenReturn(Map.of(1, viewer));
        fight.tick();
        var dragons = ArgumentCaptor.forClass(EntityEnderDragon.class);
        verify(level).addEntity(dragons.capture());
        dragons.getValue().kill();
        assertTrue(fight.isDragonKilled());
        assertEquals(19, world.getCompound("EnderDragonFight").getIntArray("Gateways").length);
        when(chunk.isGenerated()).thenReturn(true);
        when(chunk.isPopulated()).thenReturn(true);
        EntityEndCrystal[] crystals = placeCrystals();
        fight.tryRespawn();
        clearInvocations(MockServer.get().getPluginManager());
        for (int i = 0; i < 600; i++) {
            fight.tick();
        }
        assertTrue(fight.isDragonKilled());
        var pillars = ArgumentCaptor.forClass(EntityEndCrystal.class);
        verify(level, times(10)).addEntity(pillars.capture());
        EntityEndCrystal pillar = pillars.getValue();
        pillar.saveNBT();
        CompoundTag snapshot = pillar.namedTag.clone();
        doReturn(new Entity[]{pillar}).when(level).getNearbyEntities(argThat(box -> box.getMinY() > 67));
        fight.tick();
        assertFalse(fight.isDragonKilled());
        assertFalse(pillar.invulnerable);
        assertEquals(new BlockVector3(), pillar.getDataProperty(Entity.DATA_BLOCK_TARGET).getData());
        verify(MockServer.get().getPluginManager(), times(10)).callEvent(isA(BlockExplodeEvent.class));
        verify(MockServer.get().getPluginManager(), times(4)).callEvent(isA(EntityExplodeEvent.class));
        var blasts = ArgumentCaptor.forClass(LevelEventPacket.class);
        verify(viewer, times(14)).dataPacket(blasts.capture());
        assertEquals(10, blasts.getAllValues().stream().filter(p -> p.evid == 2025 && p.data == 5).count());
        assertEquals(4, blasts.getAllValues().stream().filter(p -> p.evid == 2025 && p.data == 6).count());
        verify(level, times(14)).addLevelSoundEvent(any(), eq(LevelSoundEventPacket.SOUND_EXPLODE),
                eq(-1), eq(""), eq(false), eq(false), any(Player[].class));
        for (EntityEndCrystal crystal : crystals) {
            verify(crystal).close();
        }
        EntityEndCrystal stale = new EntityEndCrystal(chunk, snapshot);
        assertTrue(stale.invulnerable);
        doReturn(new Entity[]{stale}).when(level).getNearbyEntities(any());
        new EnderDragonFight(level).tick();
        assertFalse(stale.invulnerable);
        verify(level, times(2)).addEntity(dragons.capture());
        dragons.getValue().kill();
        verify(level).setBlockAt(0, 70, 0, Block.DRAGON_EGG);
        assertEquals(18, world.getCompound("EnderDragonFight").getIntArray("Gateways").length);
    }

    @Test
    void interruptedRitualPersistsCrystalVulnerability() {
        when(level.getBlockIdAt(1, 66, 0)).thenReturn(Block.END_PORTAL);
        EnderDragonFight fight = new EnderDragonFight(level);
        fight.tick();
        EntityEndCrystal[] crystals = placeCrystals();
        fight.tryRespawn();
        ObsidianPillar pillar = ObsidianPillar.getObsidianPillars(level.getSeed())[0];
        Vector3 position = new Vector3(pillar.getCenterX() + 0.5, pillar.getHeight() + 1, pillar.getCenterZ() + 0.5);
        EntityEndCrystal rebuilt = new EntityEndCrystal(chunk, Entity.getDefaultNBT(position)
                .putBoolean("ShowBottom", true).putBoolean("Invulnerable", true));
        doReturn(new Entity[]{rebuilt}).when(level).getNearbyEntities(any());
        clearInvocations(chunk);
        fight.onCrystalDestroyed(crystals[0], null);
        assertFalse(rebuilt.invulnerable);
        verify(chunk).setChanged();
    }

    private EntityEndCrystal[] startRitual(EnderDragonFight fight) {
        when(level.getBlockIdAt(1, 66, 0)).thenReturn(Block.END_PORTAL);
        when(chunk.isGenerated()).thenReturn(true);
        fight.tick();
        EntityEndCrystal[] crystals = placeCrystals();
        fight.tryRespawn();
        return crystals;
    }

    @Test
    void breakingRitualCrystalDuringPillarBlastLeavesNoProtectedCrystal() {
        EnderDragonFight fight = new EnderDragonFight(level);
        EntityEndCrystal[] crystals = startRitual(fight);
        AtomicReference<EntityEndCrystal> rebuilt = new AtomicReference<>();
        doAnswer(call -> {
            rebuilt.set(call.getArgument(0));
            return null;
        }).when(level).addEntity(isA(EntityEndCrystal.class));
        doAnswer(call -> rebuilt.get() == null ? new Entity[0] : new Entity[]{rebuilt.get()})
                .when(level).getNearbyEntities(argThat(box -> box.getMinY() > 67));
        var plugins = MockServer.get().getPluginManager();
        doAnswer(call -> {
            fight.onCrystalDestroyed(crystals[0], null);
            return null;
        }).doNothing().when(plugins).callEvent(isA(BlockExplodeEvent.class));

        for (int tick = 0; tick < 145; tick++) {
            fight.tick();
        }

        assertTrue(fight.isDragonKilled());
        assertFalse(world.getCompound("EnderDragonFight").contains("RespawnStage"));
        assertNotNull(rebuilt.get());
        assertFalse(rebuilt.get().invulnerable);
        assertEquals(new Vector3(), rebuilt.get().getDataPropertyPos(Entity.DATA_BLOCK_TARGET));
        verify(level).setBlockAt(1, 66, 0, Block.END_PORTAL);
    }

    @Test
    void interruptingSavedPillarRepairDoesNotResumeTheAbortedRitual() {
        EntityEndCrystal[] crystals = startRitual(new EnderDragonFight(level));
        world.getCompound("EnderDragonFight").putString("RespawnStage", "SUMMONING_PILLARS").putInt("RespawnTime", 40);
        EnderDragonFight restored = new EnderDragonFight(level);
        var plugins = MockServer.get().getPluginManager();
        doAnswer(call -> {
            restored.onCrystalDestroyed(crystals[0], null);
            return null;
        }).doNothing().when(plugins).callEvent(isA(EntitySpawnEvent.class));

        restored.tick();

        assertTrue(restored.isDragonKilled());
        assertFalse(world.getCompound("EnderDragonFight").contains("RespawnStage"));
        verify(level).setBlockAt(1, 66, 0, Block.END_PORTAL);
        verify(crystals[1], never()).setBeamTarget(any(BlockVector3.class));
        verify(level, never()).addEntity(isA(EntityEnderDragon.class));
    }

    @Test
    void abortDuringArenaReloadClearsProtectionOncePillarsLoad() {
        EnderDragonFight fight = new EnderDragonFight(level);
        EntityEndCrystal[] crystals = startRitual(fight);
        for (int tick = 0; tick < 141; tick++) {
            fight.tick();
        }
        var captor = ArgumentCaptor.forClass(EntityEndCrystal.class);
        verify(level).addEntity(captor.capture());
        EntityEndCrystal rebuilt = captor.getValue();
        when(level.getPlayers()).thenReturn(Map.of());
        fight.tick();
        when(level.getPlayers()).thenReturn(Map.of(1L, player));
        when(level.isAsyncChunkLoadEnabled()).thenReturn(true);
        when(level.getChunkIfLoaded(2, 0)).thenReturn(null);
        fight.tick();
        assertFalse(fight.isArenaReady());
        fight.onCrystalDestroyed(crystals[0], null);
        assertTrue(rebuilt.invulnerable);

        when(level.getChunkIfLoaded(2, 0)).thenReturn(chunk);
        doReturn(new Entity[]{rebuilt}).when(level).getNearbyEntities(argThat(box -> box.getMinY() > 67));
        fight.tick();
        assertTrue(fight.isArenaReady());
        assertFalse(rebuilt.invulnerable);
    }

    @Test
    void resumedRitualRebuildsMissingPillarWithoutReplacingSavedCrystal() {
        useLevelDb();
        EnderDragonFight fight = new EnderDragonFight(level);
        startRitual(fight);
        for (int tick = 0; tick < 181; tick++) {
            fight.tick();
        }
        fight.save();
        var captor = ArgumentCaptor.forClass(EntityEndCrystal.class);
        verify(level, times(2)).addEntity(captor.capture());
        EntityEndCrystal saved = captor.getAllValues().get(0);
        EntityEndCrystal missing = captor.getAllValues().get(1);
        doReturn(new Entity[]{saved}).when(level).getNearbyEntities(
                argThat(box -> box.isVectorInside(saved)));
        clearInvocations(level);

        EnderDragonFight restored = new EnderDragonFight(level);
        for (int tick = 0; tick < 3; tick++) {
            restored.tick();
        }
        var repaired = ArgumentCaptor.forClass(EntityEndCrystal.class);
        verify(level).addEntity(repaired.capture());
        assertEquals(0, repaired.getValue().distanceSquared(missing));
        assertTrue(repaired.getValue().invulnerable);
        assertFalse(saved.isClosed());
    }

    @Test
    void finalRitualTickWaitsForMissingPillarsBeforeSpawningDragon() {
        startRitual(new EnderDragonFight(level));
        world.getCompound("EnderDragonFight").putString("RespawnStage", "SUMMONING_DRAGON").putInt("RespawnTime", 99);
        EnderDragonFight restored = new EnderDragonFight(level);
        restored.tick();
        verify(level).addEntity(isA(EntityEndCrystal.class));
        verify(level, never()).addEntity(isA(EntityEnderDragon.class));
        for (int tick = 0; tick < 10; tick++) {
            restored.tick();
        }
        verify(level, times(10)).addEntity(isA(EntityEndCrystal.class));
        verify(level).addEntity(isA(EntityEnderDragon.class));
        assertFalse(restored.isDragonKilled());
    }

    @Test
    void restoredRitualAndLiveDragonClearOnlyStalePortalBlocks() {
        startRitual(new EnderDragonFight(level));
        when(level.getBlockIdAt(-1, 66, -1)).thenReturn(Block.END_PORTAL);
        when(level.getBlockIdAt(0, 66, 1)).thenReturn(Block.OBSIDIAN);
        when(level.getBlockIdAt(1, 67, 0)).thenReturn(Block.OBSIDIAN);
        clearInvocations(level);
        new EnderDragonFight(level).tick();
        verify(level).setBlockAt(-1, 66, -1, Block.AIR);
        verify(level).setBlockAt(1, 66, 0, Block.AIR);
        verify(level, never()).setBlockAt(eq(0), eq(66), eq(1), anyInt());
        verify(level, never()).setBlockAt(eq(1), eq(67), eq(0), anyInt());

        CompoundTag state = world.getCompound("EnderDragonFight");
        state.putBoolean("DragonKilled", false).remove("RespawnStage");
        clearInvocations(level);
        new EnderDragonFight(level).tick();
        verify(level).setBlockAt(-1, 66, -1, Block.AIR);
        verify(level, never()).setBlockAt(eq(0), eq(66), eq(1), anyInt());
    }

    @Test
    void abortedRitualRepairsStalePillarSnapshotAndPreservesPluginCrystal() {
        when(level.getBlockIdAt(1, 66, 0)).thenReturn(Block.END_PORTAL);
        when(chunk.isGenerated()).thenReturn(true);
        when(chunk.isPopulated()).thenReturn(true);
        EnderDragonFight fight = new EnderDragonFight(level);
        fight.tick();
        EntityEndCrystal[] crystals = placeCrystals();
        fight.tryRespawn();
        for (int tick = 0; tick < 141; tick++) {
            fight.tick();
        }
        var captor = ArgumentCaptor.forClass(EntityEndCrystal.class);
        verify(level).addEntity(captor.capture());
        EntityEndCrystal rebuilt = captor.getValue();
        rebuilt.saveNBT();
        CompoundTag snapshot = rebuilt.namedTag.clone();
        EntityEndCrystal pluginCrystal = new EntityEndCrystal(chunk,
                Entity.getDefaultNBT(rebuilt.add(1, 0, 0)).putBoolean("ShowBottom", true).putBoolean("Invulnerable", true));
        fight.save();
        doReturn(new Entity[]{rebuilt, pluginCrystal}).when(level).getNearbyEntities(
                argThat(box -> box.getMinY() > 67));
        EnderDragonFight resumed = new EnderDragonFight(level);
        resumed.tick();
        assertTrue(rebuilt.invulnerable);
        resumed.onCrystalDestroyed(crystals[0], null);
        assertFalse(rebuilt.invulnerable);
        assertTrue(pluginCrystal.invulnerable);
        EntityEndCrystal stale = new EntityEndCrystal(chunk, snapshot);
        assertTrue(stale.invulnerable);
        doReturn(new Entity[]{stale, pluginCrystal}).when(level).getNearbyEntities(any());
        clearInvocations(chunk);
        new EnderDragonFight(level).tick();
        assertFalse(stale.invulnerable);
        assertTrue(pluginCrystal.invulnerable);
        verify(chunk).setChanged();
    }

    private LevelDBProvider useLevelDb() {
        LevelDBProvider provider = mock(LevelDBProvider.class);
        when(level.getProvider()).thenReturn(provider);
        when(chunk.isGenerated()).thenReturn(true);
        when(provider.readWorldKey(any())).thenAnswer(call -> stored.get());
        doAnswer(call -> {
            stored.set(call.getArgument(1));
            return null;
        }).when(provider).writeWorldKey(any(), any());
        return provider;
    }

    @Test
    void convertedAnvilFightResumesOnceAndThenUsesTheLevelDbKey() throws Exception {
        EnderDragonFight anvil = new EnderDragonFight(level);
        spawnDragon(anvil).kill();
        placeCrystals();
        anvil.tryRespawn();
        for (int i = 0; i < 11; i++) {
            anvil.tick();
        }
        anvil.save();
        byte[] levelDat = NBTIO.write(world.clone(), ByteOrder.LITTLE_ENDIAN);
        CompoundTag converted = NBTIO.read(levelDat, ByteOrder.LITTLE_ENDIAN);
        LevelDBProvider provider = useLevelDb();
        when(provider.getLevelData()).thenReturn(converted);
        clearInvocations(level);

        EnderDragonFight restored = new EnderDragonFight(level);
        assertTrue(restored.isPreviouslyKilled());
        assertTrue(restored.isDragonKilled());
        restored.tick();
        restored.save();
        CompoundTag state = NBTIO.read(stored.get(), ByteOrder.LITTLE_ENDIAN);
        assertEquals("PREPARING_TO_SUMMON_PILLARS", state.getString("RespawnStage"));
        assertEquals(11, state.getInt("RespawnTime"));
        assertArrayEquals(converted.getCompound("EnderDragonFight").getIntArray("Gateways"), state.getIntArray("Gateways"));
        assertEquals(19, state.getIntArray("Gateways").length);

        EnderDragonFight reloaded = new EnderDragonFight(level);
        reloaded.tick();
        reloaded.save();
        assertEquals(12, NBTIO.read(stored.get(), ByteOrder.LITTLE_ENDIAN).getInt("RespawnTime"));
        verify(level, never()).addEntity(isA(EntityEnderDragon.class));
    }

    private EntityEnderDragon spawnDragon(EnderDragonFight fight) {
        fight.tick();
        var dragon = ArgumentCaptor.forClass(EntityEnderDragon.class);
        verify(level).addEntity(dragon.capture());
        return dragon.getValue();
    }

    @Test
    void completedRitualRemovesOnlyConsumedCrystalsFromStaleChunks() throws Exception {
        useLevelDb();
        when(level.getBlockIdAt(1, 66, 0)).thenReturn(Block.END_PORTAL);
        EnderDragonFight fight = new EnderDragonFight(level);
        fight.tick();
        EntityEndCrystal[] crystals = placeCrystals();
        fight.tryRespawn();
        for (int tick = 0; tick < 601; tick++) {
            fight.tick();
        }
        assertFalse(fight.isDragonKilled());
        EntityEndCrystal stale = mock(EntityEndCrystal.class);
        UUID consumed = crystals[0].getUniqueId();
        when(stale.getUniqueId()).thenReturn(consumed);
        EntityEndCrystal replacement = mock(EntityEndCrystal.class);
        when(replacement.getUniqueId()).thenReturn(UUID.randomUUID());
        when(level.getEntities()).thenReturn(new Entity[]{stale, replacement});
        EnderDragonFight restored = new EnderDragonFight(level);
        restored.tick();
        restored.save();
        new EnderDragonFight(level).tick();
        verify(stale, times(2)).close();
        verify(replacement, never()).close();

        when(level.getEntities()).thenReturn(new Entity[]{replacement});
        EnderDragonFight clean = new EnderDragonFight(level);
        clean.tick();
        clean.save();
        assertFalse(NBTIO.read(stored.get(), ByteOrder.LITTLE_ENDIAN).contains("ConsumedCrystals"));
    }

    @Test
    void firstEggSnapshotExcludesTheDyingDragon() {
        var provider = useLevelDb();
        var dragon = spawnDragon(new EnderDragonFight(level));
        doAnswer(call -> {
            assertFalse(dragon.canBeSavedWithChunk());
            return null;
        }).when(provider).saveChunkSync(0, 0, chunk);
        dragon.kill();
        verify(provider).saveChunkSync(0, 0, chunk);
    }

    @Test
    void saveAfterFailedCommitPersistsCollectionWithoutReplacingEgg() throws Exception {
        var provider = useLevelDb();
        var fight = new EnderDragonFight(level);
        var dragon = spawnDragon(fight);
        doThrow(new IllegalStateException("write failed")).doNothing().when(provider).saveChunkSync(0, 0, chunk);
        assertThrows(IllegalStateException.class, dragon::kill);
        verify(level).setBlockAt(0, 70, 0, Block.DRAGON_EGG);
        clearInvocations(level);
        when(level.getBlockIdAt(0, 70, 0)).thenReturn(Block.AIR);
        fight.save();
        verify(provider, times(2)).saveChunkSync(0, 0, chunk);
        assertFalse(NBTIO.read(stored.get(), ByteOrder.LITTLE_ENDIAN).getBoolean("PendingFirstEgg"));
        new EnderDragonFight(level).tick();
        verify(level, never()).setBlockAt(0, 70, 0, Block.DRAGON_EGG);
    }

    @Test
    void committedPortalWithPendingMarkerDoesNotReplaceCollectedEgg() throws Exception {
        var provider = useLevelDb();
        var dragon = spawnDragon(new EnderDragonFight(level));
        doThrow(new IllegalStateException("write failed")).doNothing().when(provider).saveChunkSync(0, 0, chunk);
        assertThrows(IllegalStateException.class, dragon::kill);
        clearInvocations(level);
        when(level.getBlockIdAt(1, 66, 0)).thenReturn(Block.END_PORTAL);
        new EnderDragonFight(level).tick();
        verify(level, never()).setBlockAt(0, 70, 0, Block.DRAGON_EGG);
        assertFalse(NBTIO.read(stored.get(), ByteOrder.LITTLE_ENDIAN).getBoolean("PendingFirstEgg"));
    }

    @Test
    void holdDefersAllFightWritesUntilResumeEvenWithoutViewers() {
        var provider = useLevelDb();
        var fight = new EnderDragonFight(level);
        var server = level.getServer();
        boolean previous = server.holdWorldSave;
        try {
            server.holdWorldSave = true;
            spawnDragon(fight).kill();
            fight.save();
            fight.tick();
            verify(provider, never()).writeWorldKey(any(), any());
            verify(provider, never()).saveChunkSync(anyInt(), anyInt(), any());
            server.holdWorldSave = false;
            when(level.getPlayers()).thenReturn(Map.of());
            fight.tick();
            verify(provider).saveChunkSync(0, 0, chunk);
            assertNotNull(stored.get());
        } finally {
            server.holdWorldSave = previous;
        }
    }

    @Test
    void disabledAutoSaveDefersImmediateWritesUntilReenabled() {
        var provider = useLevelDb();
        when(level.getAutoSave()).thenReturn(false);
        var fight = new EnderDragonFight(level);
        spawnDragon(fight).kill();
        fight.tick();
        verify(provider, never()).writeWorldKey(any(), any());
        verify(provider, never()).saveChunkSync(anyInt(), anyInt(), any());
        when(level.getAutoSave()).thenReturn(true);
        fight.tick();
        fight.tick();
        verify(provider).saveChunkSync(0, 0, chunk);
        verify(provider, times(2)).writeWorldKey(any(), any());
    }

    @Test
    void levelDbReplaysInterruptedFirstKillOnlyOnce() throws Exception {
        var provider = useLevelDb();
        var dragon = spawnDragon(new EnderDragonFight(level));
        doThrow(new IllegalStateException("interrupted chunk write")).doNothing().when(provider).saveChunkSync(0, 0, chunk);
        assertThrows(IllegalStateException.class, dragon::kill);
        assertTrue(NBTIO.read(stored.get(), ByteOrder.LITTLE_ENDIAN).getBoolean("PendingFirstEgg"));
        EntityEnderDragon stale = mock(EntityEnderDragon.class);
        when(stale.getUniqueId()).thenReturn(dragon.getUniqueId());
        when(level.getEntities()).thenReturn(new Entity[]{stale});
        clearInvocations(level);
        var restored = new EnderDragonFight(level);
        restored.save();
        verify(provider, times(1)).saveChunkSync(0, 0, chunk);
        assertTrue(NBTIO.read(stored.get(), ByteOrder.LITTLE_ENDIAN).getBoolean("PendingFirstEgg"));
        restored.tick();
        verify(stale).close();
        verify(level).setBlockAt(0, 70, 0, Block.DRAGON_EGG);
        assertFalse(NBTIO.read(stored.get(), ByteOrder.LITTLE_ENDIAN).getBoolean("PendingFirstEgg"));
        clearInvocations(level);
        new EnderDragonFight(level).tick();
        verify(level, never()).setBlockAt(0, 70, 0, Block.DRAGON_EGG);
    }

    @Test
    void restoredFightRepairsMissingPortalAndGatewayWithoutReplacingCollectedEgg() {
        EnderDragonFight fight = new EnderDragonFight(level);
        fight.tick();
        var dragon = ArgumentCaptor.forClass(EntityEnderDragon.class);
        verify(level).addEntity(dragon.capture());
        dragon.getValue().kill();
        clearInvocations(level);
        EnderDragonFight restored = new EnderDragonFight(level);
        restored.tick();
        restored.tick();
        verify(level).setBlockAt(1, 66, 0, Block.END_PORTAL);
        verify(level).setBlockAt(anyInt(), eq(75), anyInt(), eq(Block.END_GATEWAY));
        verify(level, never()).setBlockAt(anyInt(), anyInt(), anyInt(), eq(Block.DRAGON_EGG));
        assertEquals(19, world.getCompound("EnderDragonFight").getIntArray("Gateways").length);
    }

    @Test
    void legacyZeroExitPairsWithOuterGateway() {
        CompoundTag tag = new CompoundTag().putInt("x", 96).putInt("y", 75)
                .putList(new ListTag<IntTag>("ExitPortal")
                        .add(new IntTag("0", 0)).add(new IntTag("1", 0)).add(new IntTag("2", 0)));
        BlockEntityEndGateway gateway = new BlockEntityEndGateway(chunk, tag);
        assertNull(gateway.getExitPortal());
        gateway.saveNBT();
        assertFalse(tag.contains("ExitPortal"));
        player.level = level;
        when(level.getBlockIdAt(1024, 65, 0)).thenReturn(Block.END_STONE);
        Block stone = mock(Block.class);
        when(stone.isSolid()).thenReturn(true);
        when(level.getBlock(1024, 65, 0)).thenReturn(stone);
        when(level.getBlockIdAt(1024, 75, 0)).thenReturn(Block.END_GATEWAY);
        when(level.getBlockIdAt(1024, 77, 0)).thenReturn(Block.BEDROCK);
        gateway.teleportEntity(player);
        assertEquals(new BlockVector3(1024, 75, 0), gateway.getExitPortal());
        verify(player).teleport(eq(new Vector3(1024.5, 78, 0.5)), eq(TeleportCause.END_GATEWAY));
    }

    @Test
    void gatewayOverVoidUsesCapOnlyWithHeadroom() {
        BlockEntityEndGateway gateway = new BlockEntityEndGateway(chunk, new CompoundTag());
        gateway.setExitPortal(new BlockVector3(-78, 75, 56));
        when(level.getBlockIdAt(-78, 75, 56)).thenReturn(Block.END_GATEWAY);
        when(level.getBlockIdAt(-78, 77, 56)).thenReturn(Block.BEDROCK);
        assertEquals(new BlockVector3(-78, 78, 56), gateway.getSafeExitPortal());
        when(level.getBlockIdAt(-78, 79, 56)).thenReturn(Block.BEDROCK);
        assertNull(gateway.getSafeExitPortal());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void gatewayExcludesOnlyFightDragons(boolean bound) {
        BlockEntityEndGateway gateway = new BlockEntityEndGateway(chunk, new CompoundTag());
        gateway.setExitPortal(new BlockVector3(1024, 75, 0));
        when(level.getBlockIdAt(1024, 75, 0)).thenReturn(Block.END_GATEWAY);
        when(level.getBlockIdAt(1024, 77, 0)).thenReturn(Block.BEDROCK);
        EntityEnderDragon dragon = new EntityEnderDragon(chunk, Entity.getDefaultNBT(new Vector3(.5, 0, .5)));
        if (bound) {
            dragon.setFight(new EnderDragonFight(level));
        }

        gateway.teleportEntity(dragon);

        assertEquals(bound ? .5 : 1024.5, dragon.x);
        assertEquals(!bound, gateway.isTeleportCooldown());
        if (bound) {
            verify(level, never()).populateChunk(anyInt(), anyInt());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"touching", "left", "spectator", "pearlSpectator"})
    void delayedGatewayRequiresContactAndEligiblePlayer(String state) {
        BlockEntityEndGateway gateway = new BlockEntityEndGateway(chunk, new CompoundTag());
        gateway.setExitPortal(new BlockVector3(1040, 75, 16));
        when(level.getBlockIdAt(1040, 75, 16)).thenReturn(Block.END_GATEWAY);
        when(level.getBlockIdAt(1040, 77, 16)).thenReturn(Block.BEDROCK);
        when(level.populateChunk(anyInt(), anyInt())).thenReturn(false, true);
        player.level = level;
        when(player.getBoundingBox()).thenReturn(new SimpleAxisAlignedBB(0.9, 0, 0, 1.5, 1.8, 0.6));
        if (state.equals("pearlSpectator")) {
            EntityEnderPearl pearl = mock(EntityEnderPearl.class);
            pearl.shootingEntity = player;
            gateway.teleportEntity(pearl);
        } else {
            gateway.teleportEntity(player);
        }
        if (state.equals("left")) {
            when(player.getBoundingBox()).thenReturn(new SimpleAxisAlignedBB(3, 0, 0, 3.6, 1.8, 0.6));
        }
        when(player.isSpectator()).thenReturn(state.equals("spectator") || state.equals("pearlSpectator"));
        gateway.onUpdate();
        when(player.isSpectator()).thenReturn(false);
        when(player.getBoundingBox()).thenReturn(new SimpleAxisAlignedBB(0, 0, 0, 0.6, 1.8, 0.6));
        for (int i = 0; i < 7; i++) gateway.onUpdate();
        verify(player, times(state.equals("touching") ? 1 : 0)).teleport(any(Vector3.class), eq(TeleportCause.END_GATEWAY));
    }

    @Test
    void pendingPearlTransfersDistantShooterOnceChunksAreReady() {
        BlockEntityEndGateway gateway = new BlockEntityEndGateway(chunk, new CompoundTag());
        gateway.setExitPortal(new BlockVector3(1040, 75, 16));
        when(level.getBlockIdAt(1040, 75, 16)).thenReturn(Block.END_GATEWAY);
        when(level.getBlockIdAt(1040, 77, 16)).thenReturn(Block.BEDROCK);
        when(level.populateChunk(anyInt(), anyInt())).thenReturn(false, true);
        player.level = level;
        player.x = 50;
        EntityEnderPearl pearl = mock(EntityEnderPearl.class);
        pearl.shootingEntity = player;
        gateway.teleportEntity(pearl);
        verify(pearl).close();
        verify(player, never()).teleport(any(Vector3.class), eq(TeleportCause.END_GATEWAY));
        for (int i = 0; i < 8; i++) gateway.onUpdate();
        verify(player).teleport(eq(new Vector3(1040.5, 78, 16.5)), eq(TeleportCause.END_GATEWAY));
    }

    @Test
    void delayedGatewayRoundTripsAndKnownExitHasHeadroom() {
        BlockEntityEndGateway gateway = new BlockEntityEndGateway(chunk, new CompoundTag());
        gateway.saveNBT();
        assertFalse(gateway.namedTag.contains("ExitPortal"));
        assertNull(gateway.getExitPortal());
        gateway.setExitPortal(new BlockVector3(100, 75, 0));
        BlockEntityEndGateway restored = new BlockEntityEndGateway(chunk, gateway.namedTag.clone());
        when(level.getBlockIdAt(100, 77, 0)).thenReturn(Block.BEDROCK);
        when(level.getBlockIdAt(101, 65, 0)).thenReturn(Block.END_STONE);
        Block stone = mock(Block.class);
        when(stone.isSolid()).thenReturn(true);
        when(level.getBlock(101, 65, 0)).thenReturn(stone);
        assertEquals(new BlockVector3(101, 66, 0), restored.getSafeExitPortal());
    }
}
