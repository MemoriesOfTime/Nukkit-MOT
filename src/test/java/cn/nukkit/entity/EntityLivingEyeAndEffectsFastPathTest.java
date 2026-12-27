package cn.nukkit.entity;

import cn.nukkit.MockServer;
import cn.nukkit.Server;
import cn.nukkit.block.Block;
import cn.nukkit.block.BlockLayer;
import cn.nukkit.block.BlockMagma;
import cn.nukkit.block.custom.CustomBlockManager;
import cn.nukkit.event.entity.EntityPotionEffectEvent;
import cn.nukkit.level.DimensionData;
import cn.nukkit.level.GameRules;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.ChunkSection;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.format.anvil.Chunk;
import cn.nukkit.level.format.generic.BaseChunk;
import cn.nukkit.level.format.leveldb.BlockStateMapping;
import cn.nukkit.level.format.leveldb.LevelDBProvider;
import cn.nukkit.level.format.leveldb.structure.*;
import cn.nukkit.math.Vector3;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.potion.Effect;
import com.sun.management.ThreadMXBean;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class EntityLivingEyeAndEffectsFastPathTest {

    @BeforeAll
    static void init() {
        MockServer.init();
        Effect.init();
    }

    @AfterAll
    static void cleanup() {
        MockServer.reset();
    }

    @Test
    void infiniteEffectSurvivesTicksAndReloadUntilClearedOrReplacedByAStrongerEffect() {
        Fixture fixture = new Fixture();
        PlainLiving actor = fixture.actor;
        actor.addEffect(Effect.getEffect(Effect.NIGHT_VISION).setDuration(400));
        actor.addEffect(Effect.getEffect(Effect.NIGHT_VISION).setDuration(-1));
        actor.addEffect(Effect.getEffect(Effect.NIGHT_VISION).setDuration(800));
        actor.entityBaseTick(20);
        assertEquals(-1, actor.getEffect(Effect.NIGHT_VISION).getDuration());
        actor.saveNBT();
        PlainLiving restored = new PlainLiving(fixture.chunk, actor.namedTag.clone());
        restored.entityBaseTick(5);
        assertEquals(-1, restored.getEffect(Effect.NIGHT_VISION).getDuration());
        restored.addEffect(Effect.getEffect(Effect.NIGHT_VISION).setDuration(2).setAmplifier(1));
        assertEquals(2, restored.getEffect(Effect.NIGHT_VISION).getDuration());
        restored.entityBaseTick(3);
        assertFalse(restored.hasEffect(Effect.NIGHT_VISION));
        restored.addEffect(Effect.getEffect(Effect.NIGHT_VISION).setDuration(-1));
        restored.removeEffect(Effect.NIGHT_VISION);
        assertFalse(restored.hasEffect(Effect.NIGHT_VISION));
    }

    @Test
    void commandsCanChangeParticlesWithoutReplacingOrRefillingTheStrongerEffect() {
        PlainLiving actor = new Fixture().actor;
        var command = EntityPotionEffectEvent.Cause.COMMAND;
        actor.addEffect(Effect.getEffect(Effect.NIGHT_VISION).setDuration(-1).setAmplifier(1), command);
        actor.addEffect(Effect.getEffect(Effect.NIGHT_VISION).setDuration(600).setAmplifier(1).setVisible(false), command);
        Effect nightVision = actor.getEffect(Effect.NIGHT_VISION);
        assertTrue(nightVision.isInfinite());
        assertFalse(nightVision.isVisible());
        actor.addEffect(Effect.getEffect(Effect.NIGHT_VISION).setDuration(-1), command);
        assertTrue(actor.getEffect(Effect.NIGHT_VISION).isVisible());
        assertEquals(1, actor.getEffect(Effect.NIGHT_VISION).getAmplifier());

        actor.addEffect(Effect.getEffect(Effect.ABSORPTION).setDuration(400).setAmplifier(2), command);
        actor.setAbsorption(1);
        actor.addEffect(Effect.getEffect(Effect.ABSORPTION).setDuration(-1).setVisible(false), command);
        Effect absorption = actor.getEffect(Effect.ABSORPTION);
        assertFalse(absorption.isVisible());
        assertEquals(400, absorption.getDuration());
        assertEquals(2, absorption.getAmplifier());
        assertEquals(1, actor.getAbsorption());
    }

    @Test
    void infiniteEffectsStillApplyAtTheirNormalInterval() {
        PlainLiving actor = new Fixture().actor;
        Effect wither = spy(Effect.getEffect(Effect.WITHER).setDuration(-1).setAmplifier(1));
        doNothing().when(wither).applyEffect(actor);
        actor.addEffect(wither);
        for (int tick = 0; tick < 60; tick++) {
            actor.entityBaseTick(1);
        }
        verify(wither, times(3)).applyEffect(actor);
        assertEquals(-1, wither.getDuration());
    }

    @Test
    void emptyEffectFastPathsStayConsistentAndAvoidIteratorAllocations() throws Exception {
        Fixture fixture = new Fixture();
        PlainLiving actor = fixture.actor;
        Map<Integer, Effect> effects = actor.getEffects();
        assertTrue(effects instanceof java.util.concurrent.ConcurrentHashMap,
                "Entity effects should remain a plain ConcurrentHashMap");
        assertTrue(effects.isEmpty());
        assertFalse(actor.hasEffect(Effect.LEVITATION));
        assertNull(actor.getEffect(Effect.LEVITATION));
        assertFalse(effects.values().iterator().hasNext());
        // Empty fast-path methods must be safe no-ops without touching null viewers or allocating snapshots.
        actor.sendPotionEffects(null);
        actor.removeAllEffects();

        Effect speed = Effect.getEffect(Effect.SPEED);
        effects.put(Effect.SPEED, speed);
        assertFalse(effects.isEmpty());
        assertTrue(actor.hasEffect(Effect.SPEED));
        assertSame(speed, actor.getEffect(Effect.SPEED));

        Iterator<Integer> keyIter = effects.keySet().iterator();
        assertTrue(keyIter.hasNext());
        assertEquals(Effect.SPEED, keyIter.next());
        keyIter.remove();
        assertTrue(effects.isEmpty());
        assertFalse(actor.hasEffect(Effect.SPEED));

        effects.computeIfAbsent(Effect.REGENERATION, Effect::getEffect);
        assertFalse(effects.isEmpty());
        effects.values().removeIf(e -> e.getId() == Effect.REGENERATION);
        assertTrue(effects.isEmpty());

        // 其他测试的 Mockito 插桩会让 Entity 的每次方法调用都产生额外分配。
        // Mockito instrumentation from other tests adds allocations to every Entity method call.
        String cp = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
        Path agent = Path.of(Mockito.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        Process probe = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-Xmx512m", "-javaagent:" + agent, "-cp", cp, AllocationProbe.class.getName()).redirectErrorStream(true).start();
        try {
            assertTrue(probe.waitFor(60, TimeUnit.SECONDS), "Empty effect allocation probe timed out");
            assertEquals(0, probe.exitValue(), new String(probe.getInputStream().readAllBytes(), StandardCharsets.UTF_8));
        } finally {
            if (probe.isAlive()) {
                probe.destroyForcibly();
                assertTrue(probe.waitFor(10, TimeUnit.SECONDS));
            }
        }
    }

    static final class AllocationProbe {
        public static void main(String[] args) {
            init();
            PlainLiving actor = new Fixture().actor;
            assertEmptyEffectAllocations(actor);
            actor.getEffects().put(Effect.SPEED, Effect.getEffect(Effect.SPEED));
            actor.getEffects().clear();
            assertEmptyEffectAllocations(actor);
        }
    }

    private static void assertEmptyEffectAllocations(Entity actor) {
        for (int i = 0; i < 5_000; i++) {
            assertEquals(0, probeEmptyEffects(actor));
        }
        ThreadMXBean mx = (ThreadMXBean) ManagementFactory.getThreadMXBean();
        mx.setThreadAllocatedMemoryEnabled(true);
        long tid = Thread.currentThread().getId();
        mx.getThreadAllocatedBytes(tid);
        long minAllocated = Long.MAX_VALUE;
        for (int round = 0; round < 5; round++) {
            long before = mx.getThreadAllocatedBytes(tid);
            int sink = 0;
            for (int i = 0; i < 5_000; i++) {
                sink += probeEmptyEffects(actor);
            }
            long allocated = mx.getThreadAllocatedBytes(tid) - before;
            assertEquals(0, sink);
            if (allocated < minAllocated) {
                minAllocated = allocated;
            }
        }
        // Allow for one-off ThreadMXBean bookkeeping, but not per-call snapshots or iterators.
        assertTrue(minAllocated <= 2_048L,
                "Empty effect fast paths should avoid per-call allocations, got " + minAllocated + " B across 5,000 calls");
    }

    private static int probeEmptyEffects(Entity actor) {
        actor.sendPotionEffects(null);
        actor.removeAllEffects();
        return actor.hasEffect(Effect.LEVITATION) || actor.getEffect(Effect.SLOW_FALLING) != null ? 1 : 0;
    }

    @Test
    void customEffectColorIsMixedWithNativeEffectsAndClearedOnRemoval() {
        PlainLiving actor = new Fixture().actor;
        Effect custom = new Effect(Effect.HASTE, "custom", 0, 0, 0) {
            @Override
            public int[] getColor() {
                return new int[]{30, 60, 90};
            }
        }.setAmbient(true);
        Effect speed = new Effect(Effect.SPEED, "speed", 3, 6, 9).setAmplifier(1);
        actor.getEffects().put(Effect.HASTE, custom);
        actor.getEffects().put(Effect.SPEED, speed);
        actor.recalculateEffectColor();
        assertEquals(0x0c1824, actor.getDataPropertyInt(Entity.DATA_POTION_COLOR));
        assertEquals(0, actor.getDataPropertyByte(Entity.DATA_POTION_AMBIENT));

        speed.setVisible(false);
        actor.recalculateEffectColor();
        assertEquals(0x1e3c5a, actor.getDataPropertyInt(Entity.DATA_POTION_COLOR));
        assertEquals(1, actor.getDataPropertyByte(Entity.DATA_POTION_AMBIENT));
        assertEquals((Effect.HASTE << 1) | 1, actor.getDataPropertyLong(Entity.DATA_VISIBLE_MOB_EFFECTS));

        actor.removeAllEffects(null);
        assertEquals(0, actor.getDataPropertyInt(Entity.DATA_POTION_COLOR));
        assertEquals(0, actor.getDataPropertyByte(Entity.DATA_POTION_AMBIENT));
        assertEquals(0, actor.getDataPropertyLong(Entity.DATA_VISIBLE_MOB_EFFECTS));
    }

    @Test
    void dryTickStillCallsPluginBubbleColumnOverride() {
        Fixture fixture = new Fixture();
        PlainLiving actor = new PlainLiving(fixture.chunk, Entity.getDefaultNBT(new Vector3(2.5, 64, 2.5))) {
            @Override
            public boolean isInsideBubbleColumn() {
                setAirTicks(100);
                return true;
            }
        };
        actor.noClip = true;
        actor.setAirTicks(300);
        actor.entityBaseTick(1);
        assertEquals(105, actor.getAirTicks());
    }

    @Test
    void underwaterTickChecksForBubblesAfterEffectCallbacks() {
        Fixture fixture = new Fixture();
        PlainLiving actor = fixture.actor;
        actor.noClip = true;
        actor.setAirTicks(300);
        ChunkSection eye = fixture.chunk.getSection(4);
        eye.setBlockId(2, 1, 2, Block.WATER);
        when(fixture.level.getBlockIdAt(2, 65, 2)).thenAnswer(call -> eye.getBlockId(2, 1, 2));
        when(fixture.level.getBlock(any(Vector3.class))).thenReturn(Block.get(Block.BUBBLE_COLUMN));
        actor.getEffects().put(Effect.HASTE, new Effect(Effect.HASTE, "bubble", 0, 0, 0) {
            @Override
            public boolean canTick() {
                return true;
            }

            @Override
            public void applyEffect(Entity entity) {
                eye.setBlockId(2, 1, 2, Block.BUBBLE_COLUMN);
            }
        }.setDuration(10));

        actor.entityBaseTick(1);
        assertEquals(305, actor.getAirTicks());
        actor.getEffects().clear();
        eye.setBlockId(2, 1, 2, Block.STILL_WATER);
        assertTrue(actor.entityBaseTick(3));
        assertEquals(302, actor.getAirTicks());
        actor.getEffects().put(Effect.WATER_BREATHING, Effect.getEffect(Effect.WATER_BREATHING).setDuration(20));
        actor.entityBaseTick(1);
        assertEquals(307, actor.getAirTicks());
    }

    @Test
    void nativeBreathingEffectsSkipOnlyTheRedundantBubbleProbe() {
        Fixture fixture = new Fixture();
        PlainLiving actor = fixture.actor;
        actor.noClip = true;
        actor.setAirTicks(300);
        fixture.chunk.getSection(4).setBlockId(2, 1, 2, Block.WATER);
        for (int id : new int[]{Effect.WATER_BREATHING, Effect.CONDUIT_POWER}) {
            actor.getEffects().put(id, Effect.getEffect(id).setDuration(20));
            actor.entityBaseTick(1);
            actor.getEffects().clear();
        }
        assertEquals(310, actor.getAirTicks());
        verify(fixture.level, never()).getBlockIdAt(2, 65, 2);
        actor.entityBaseTick(1);
        verify(fixture.level).getBlockIdAt(2, 65, 2);
        assertEquals(309, actor.getAirTicks());
    }

    @Test
    void bubbleColumnStillShortCircuitsPluginEffectCallbacks() {
        Fixture fixture = new Fixture();
        PlainLiving actor = new PlainLiving(fixture.chunk, Entity.getDefaultNBT(new Vector3(2.5, 64, 2.5))) {
            @Override
            public boolean hasEffect(int id) {
                if (id == Effect.WATER_BREATHING || id == Effect.CONDUIT_POWER) {
                    fail("Bubble columns must be checked before plugin breathing effects");
                }
                return super.hasEffect(id);
            }
        };
        actor.noClip = true;
        actor.setAirTicks(300);
        fixture.chunk.getSection(4).setBlockId(2, 1, 2, Block.WATER);
        when(fixture.level.getBlockIdAt(2, 65, 2)).thenReturn(Block.BUBBLE_COLUMN);
        actor.entityBaseTick(1);
        assertEquals(305, actor.getAirTicks());
        verify(fixture.level).getBlockIdAt(2, 65, 2);
    }

    @Test
    void dryTicksSkipTheProbeForNativeAnvilButRetainItForPluginChunks() {
        Fixture fixture = new Fixture();
        fixture.actor.noClip = true;
        Chunk anvil = Chunk.getEmptyChunk(0, 0);
        when(fixture.level.getChunk(0, 0)).thenReturn(anvil);
        when(fixture.level.getBlock(any(Vector3.class))).thenReturn(Block.get(Block.AIR));
        when(fixture.level.getBlock(any(Vector3.class), eq(BlockLayer.WATERLOGGED))).thenReturn(Block.get(Block.AIR));
        fixture.actor.chunk = anvil;
        fixture.actor.entityBaseTick(1);
        verify(fixture.level, never()).getBlockIdAt(2, 65, 2);

        fixture.actor.chunk = mock(FullChunk.class);
        fixture.actor.entityBaseTick(1);
        verify(fixture.level).getBlockIdAt(2, 65, 2);
    }

    @Test
    void bubbleColumnUsesCurrentLevelChunkWhenEntityStillReferencesOldChunk() {
        Fixture fixture = new Fixture();
        fixture.chunk.getSection(4).setBlockId(2, 1, 2, Block.BUBBLE_COLUMN);
        when(fixture.level.getMaxBlockY()).thenReturn(255);
        when(fixture.level.getBlockIdAt(2, 65, 2)).thenCallRealMethod();
        when(fixture.level.getBlockIdAt(2, 65, 2, 0)).thenCallRealMethod();
        fixture.actor.chunk = new LevelDBChunk(fixture.chunk.getProvider(), 0, 0);
        assertEquals(Block.BUBBLE_COLUMN, fixture.level.getBlockIdAt(2, 65, 2));
        assertTrue(fixture.actor.isInsideBubbleColumn());
    }

    @Test
    void suffocationSkipsNativeWaterOnlyWhileTheChunkIsCurrent() {
        Fixture fixture = new Fixture();
        for (int id : new int[]{Block.WATER, Block.STILL_WATER}) {
            fixture.chunk.getSection(4).setBlockId(2, 1, 2, id);
            when(fixture.level.getBlock(any(Vector3.class))).thenReturn(Block.get(id));
            assertFalse(fixture.actor.isInsideOfSolid());
        }
        verify(fixture.level, never()).getBlock(any(Vector3.class));

        LevelDBChunk replacement = new LevelDBChunk(fixture.chunk.getProvider(), 0, 0);
        when(fixture.level.getChunk(0, 0)).thenReturn(replacement);
        when(fixture.level.getBlock(any(Vector3.class))).thenReturn(Block.get(Block.STONE, 0, fixture.level, 2, 65, 2));
        assertTrue(fixture.actor.isInsideOfSolid());
    }

    @Test
    void anvilEyeProbeReadsBothLayersOnlyFromTheCurrentNativeChunk() {
        Fixture fixture = new Fixture();
        Chunk chunk = Chunk.getEmptyChunk(0, 0);
        fixture.actor.chunk = chunk;
        when(fixture.level.getChunk(0, 0)).thenReturn(chunk);
        when(fixture.level.getBlock(any(Vector3.class))).thenReturn(Block.get(Block.STONE));
        when(fixture.level.getBlock(any(Vector3.class), eq(BlockLayer.WATERLOGGED))).thenReturn(Block.get(Block.AIR));

        assertFalse(fixture.actor.isSubmerged());
        chunk.setBlockId(2, 65, 2, 1, Block.WATER);
        assertTrue(fixture.actor.isSubmerged());
        chunk.setBlockId(2, 65, 2, 1, Block.AIR);
        assertFalse(fixture.actor.isSubmerged());
        chunk.setBlockId(2, 65, 2, Block.STILL_WATER);
        assertTrue(fixture.actor.isSubmerged());
        verify(fixture.level, never()).getBlock(any(Vector3.class));
        assertEquals(-1, fixture.actor.getBuiltinBlockIdAt(2, 65, 2, 0));

        when(fixture.level.getChunk(0, 0)).thenReturn(fixture.chunk);
        assertFalse(fixture.actor.isSubmerged());
        verify(fixture.level).getBlock(any(Vector3.class));
    }

    @Test
    void pluginSectionsKeepTheirBlockMaterializationPath() {
        Fixture fixture = new Fixture();
        Chunk anvil = Chunk.getEmptyChunk(0, 0);
        when(fixture.level.getBlock(any(Vector3.class))).thenReturn(Block.get(Block.WATER));
        for (BaseChunk chunk : new BaseChunk[]{fixture.chunk, anvil}) {
            fixture.actor.chunk = chunk;
            when(fixture.level.getChunk(0, 0)).thenReturn(chunk);
            ChunkSection custom = mock(ChunkSection.class);
            chunk.getSections()[4] = custom;
            assertTrue(fixture.actor.isSubmerged());
            verifyNoInteractions(custom);
        }
        verify(fixture.level, times(2)).getBlock(any(Vector3.class));
    }

    @Test
    void completedEffectMutationsAreVisibleDuringConcurrentEmptyChecks() throws Exception {
        Map<Integer, Effect> effects = new Fixture().actor.getEffects();
        Effect speed = Effect.getEffect(Effect.SPEED);
        var stop = new AtomicBoolean();
        var started = new CountDownLatch(1);
        var reader = new FutureTask<>(() -> {
            started.countDown();
            while (!stop.get()) {
                effects.isEmpty();
            }
            return null;
        });
        new Thread(reader, "effect-empty-reader").start();
        try {
            assertTrue(started.await(5, TimeUnit.SECONDS));
            for (int i = 0; i < 20_000; i++) {
                effects.put(Effect.SPEED, speed);
                assertFalse(effects.isEmpty(), "Completed insertion must invalidate an empty result");
                Map.Entry<Integer, Effect> entry = effects.entrySet().iterator().next();
                effects.clear();
                assertTrue(effects.isEmpty(), "Completed clear must invalidate a populated result");
                entry.setValue(speed);
                assertFalse(effects.isEmpty(), "An entry can reinsert its mapping after a clear");
                effects.remove(Effect.SPEED);
                assertTrue(effects.isEmpty(), "Completed removal must invalidate a populated result");
            }
        } finally {
            stop.set(true);
            reader.get(5, TimeUnit.SECONDS);
        }
    }

    @Test
    void tickKeepsCapturedEffectsWhenCallbackMutatesTrackedMap() {
        for (int count : new int[]{2, 17}) {
            PlainLiving actor = new Fixture().actor;
            actor.noClip = true;
            actor.setAirTicks(300);
            Map<Integer, Effect> activeEffects = actor.getEffects();
            Effect removed = new Effect(Effect.SPEED, "removed", 0, 0, 0).setDuration(100);
            Effect replacement = new Effect(Effect.SPEED, "replacement", 0, 0, 0).setDuration(100);
            Effect mutator = new Effect(Effect.SPEED, "mutator", 0, 0, 0) {
                @Override
                public boolean canTick() {
                    return true;
                }

                @Override
                public void applyEffect(Entity entity) {
                    assertSame(removed, activeEffects.put(count - 1, replacement));
                }
            }.setDuration(100);
            activeEffects.put(0, mutator);
            for (int key = 1; key < count - 1; key++) {
                activeEffects.put(key, new Effect(Effect.SPEED, "witness", 0, 0, 0).setDuration(100));
            }
            activeEffects.put(count - 1, removed);

            actor.entityBaseTick(1);

            assertEquals(99, removed.getDuration());
            assertEquals(100, replacement.getDuration());
            assertSame(replacement, activeEffects.get(count - 1));
        }
    }

    @Test
    void dryLivingEntitySkipsBubbleColumnAndNonDamagingFloorBlockMaterialization() {
        Fixture fixture = new Fixture();
        PlainLiving dry = spy(fixture.actor);
        dry.age = 9; // age advances to 10 in super.entityBaseTick -> floorProbeDue = true
        dry.setAirTicks(300);
        doReturn(false).when(dry).canDespawn();
        doReturn(true).when(dry).isAlive();
        doReturn(false).when(dry).isInsideOfSolid();
        doReturn(false).when(dry).isInsideOfLava();
        doReturn(false).when(dry).isInsideOfFire();
        doNothing().when((Entity) dry).checkBlockCollision();

        dry.entityBaseTick(1);

        verify(dry, never()).isInsideBubbleColumn();
        verify(fixture.level, never()).getBlock(same(fixture.chunk), eq(2), eq(63), eq(2), eq(false));
        assertEquals(305, dry.getAirTicks());

        // Now place MAGMA under feet and verify getBlock IS called for magma collision
        fixture.s0.set(2, 15, 2, BlockStateMapping.get().getState(Block.MAGMA, 0));
        BlockMagma magma = mock(BlockMagma.class);
        when(fixture.level.getBlock(fixture.chunk, 2, 63, 2, false)).thenReturn(magma);
        dry.age = 19; // advances to 20 -> floorProbeDue = true
        dry.entityBaseTick(1);
        verify(fixture.level, times(1)).getBlock(fixture.chunk, 2, 63, 2, false);
        verify(magma, times(1)).onEntityCollide(dry);
    }

    @Test
    void customFloorBlockStillReceivesCollisionOnCatchUpTick() {
        Fixture fixture = new Fixture();
        int customId = CustomBlockManager.LOWEST_CUSTOM_BLOCK_ID + 1;
        fixture.s0.set(2, 15, 2, BlockStateSnapshot.builder().legacyId(customId).legacyData(0).build());
        BlockMagma custom = mock(BlockMagma.class);
        when(fixture.level.getBlock(fixture.chunk, 2, 63, 2, false)).thenReturn(custom);
        fixture.actor.noClip = true;
        fixture.actor.age = 8;
        fixture.actor.entityBaseTick(4);
        verify(custom).onEntityCollide(fixture.actor);
    }

    private static final class Fixture {
        final Level level = mock(Level.class);
        final StateBlockStorage s0 = new StateBlockStorage();
        final LevelDBChunk chunk;
        final PlainLiving actor;

        Fixture() {
            when(level.getServer()).thenReturn(Server.getInstance());
            when(level.isYInRange(anyInt())).thenReturn(true);
            when(level.getDimensionData()).thenReturn(DimensionData.LEGACY_DIMENSION);
            when(level.getGameRules()).thenReturn(GameRules.getDefault());
            lenient().when(level.getNearbyRideables(any(), any())).thenReturn(new Entity[0]);
            level.isBeingConverted = true;

            LevelDBProvider provider = mock(LevelDBProvider.class);
            when(provider.getLevel()).thenReturn(level);

            // Floor at y=63 is STONE (non-damaging), eye at y=65 is AIR
            s0.set(2, 15, 2, BlockStateMapping.get().getState(Block.STONE, 0));
            ChunkSection[] sections = new ChunkSection[16];
            sections[3] = new LevelDBChunkSection(3, new StateBlockStorage[]{s0, new StateBlockStorage()}, false);
            sections[4] = new LevelDBChunkSection(4, new StateBlockStorage[]{new StateBlockStorage(), new StateBlockStorage()}, false);
            chunk = new LevelDBChunk(provider, 0, 0, sections, null, null, null, null, null, ChunkState.FINISHED);
            when(level.getChunkIfLoaded(0, 0)).thenReturn(chunk);
            when(level.getChunk(anyInt(), anyInt(), anyBoolean())).thenReturn(chunk);
            when(level.getChunk(anyInt(), anyInt())).thenReturn(chunk);

            actor = new PlainLiving(chunk, Entity.getDefaultNBT(new Vector3(2.5, 64.0, 2.5)));
        }
    }

    static class PlainLiving extends cn.nukkit.entity.mob.EntityZombie {
        PlainLiving(FullChunk chunk, CompoundTag nbt) {
            super(chunk, nbt);
            this.dataProperties.putLong(DATA_FLAGS_EXTENDED, 0L);
        }
    }
}
