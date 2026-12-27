package cn.nukkit.entity.projectile;

import cn.nukkit.MockServer;
import cn.nukkit.Server;
import cn.nukkit.block.Block;
import cn.nukkit.entity.Entity;
import cn.nukkit.entity.passive.EntityCow;
import cn.nukkit.event.EventPriority;
import cn.nukkit.event.HandlerList;
import cn.nukkit.event.Listener;
import cn.nukkit.event.entity.*;
import cn.nukkit.level.DimensionData;
import cn.nukkit.level.GameRules;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.vibration.VibrationManager;
import cn.nukkit.math.AxisAlignedBB;
import cn.nukkit.math.SimpleAxisAlignedBB;
import cn.nukkit.math.Vector3;
import cn.nukkit.plugin.Plugin;
import cn.nukkit.plugin.PluginManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

import java.util.Collections;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.*;

class EntityGhastFireBallCombustionGuardTest {

    @BeforeEach
    void setUp() {
        MockServer.init();
    }

    @AfterEach
    void tearDown() {
        MockServer.reset();
    }

    @Test
    void rejectedDamageSkipsCombustionWhileMarkingCollision() {
        Server server = MockServer.get();
        PluginManager pm = new PluginManager(server, null);
        when(server.getPluginManager()).thenReturn(pm);
        Plugin plugin = mock(Plugin.class);
        when(plugin.isEnabled()).thenReturn(true);

        AtomicInteger combustCalls = new AtomicInteger();
        Listener listener = new Listener() {};
        pm.registerEvent(EntityCombustByEntityEvent.class, listener, EventPriority.NORMAL,
                (l, event) -> combustCalls.incrementAndGet(), plugin);
        try {
            Level level = mockLevel();
            FullChunk chunk = mockChunk(level);
            EntityGhastFireBall fireball = new EntityGhastFireBall(chunk, Entity.getDefaultNBT(new Vector3(0.5, 64.0, 0.5)));

            Entity victim = mock(Entity.class);
            when(victim.attack(any())).thenReturn(false);

            fireball.onCollideWithEntity(victim);

            assertTrue(fireball.isCollided);
            assertEquals(0, combustCalls.get(), "Rejected damage must not dispatch EntityCombustByEntityEvent");
            verify(victim, never()).setOnFire(anyInt());
        } finally {
            HandlerList.unregisterAll(plugin);
        }
    }

    @Test
    void acceptedDamageDispatchesCombustionAndIgnitesVictim() {
        Server server = MockServer.get();
        PluginManager pm = new PluginManager(server, null);
        when(server.getPluginManager()).thenReturn(pm);
        Plugin plugin = mock(Plugin.class);
        when(plugin.isEnabled()).thenReturn(true);

        AtomicInteger combustCalls = new AtomicInteger();
        Listener listener = new Listener() {};
        pm.registerEvent(EntityCombustByEntityEvent.class, listener, EventPriority.NORMAL,
                (l, event) -> combustCalls.incrementAndGet(), plugin);
        try {
            Level level = mockLevel();
            FullChunk chunk = mockChunk(level);
            EntityGhastFireBall fireball = new EntityGhastFireBall(chunk, Entity.getDefaultNBT(new Vector3(0.5, 64.0, 0.5)));

            Entity victim = mock(Entity.class);
            when(victim.attack(any())).thenReturn(true);

            fireball.onCollideWithEntity(victim);

            assertTrue(fireball.isCollided);
            assertEquals(1, combustCalls.get());
            verify(victim, times(1)).setOnFire(5);
        } finally {
            HandlerList.unregisterAll(plugin);
        }
    }

    @ParameterizedTest
    @CsvSource({"false, 0, true", "true, 0, false", "false, 10, false"})
    void cowOnlyIgnitesWhenDamageIsApplied(boolean cancelDamage, int noDamageTicks, boolean applied) {
        FullChunk chunk = mockChunk(mockLevel());
        EntityCow cow = new EntityCow(chunk, Entity.getDefaultNBT(new Vector3(1.5, 64, 0.5)));
        cow.noDamageTicks = noDamageTicks;
        EntityGhastFireBall ball = new EntityGhastFireBall(chunk,
                Entity.getDefaultNBT(new Vector3(0.5, 64.6, 0.5), new Vector3(1, 0, 0)));
        PluginManager plugins = MockServer.get().getPluginManager();
        if (cancelDamage) {
            doAnswer(call -> {
                EntityDamageByEntityEvent event = call.getArgument(0);
                event.setCancelled();
                return null;
            }).when(plugins).callEvent(any(EntityDamageByEntityEvent.class));
        }

        ball.onCollideWithEntity(cow);

        assertTrue(ball.isCollided);
        assertEquals(applied ? 4f : 10f, cow.getHealth());
        assertEquals(applied, cow.isOnFire());
        verify(plugins, times(noDamageTicks == 0 ? 1 : 0)).callEvent(any(EntityDamageByEntityEvent.class));
        verify(plugins, times(applied ? 1 : 0)).callEvent(any(EntityCombustByEntityEvent.class));
    }

    private EntityGhastFireBall fireballAimedAt(Entity victim) {
        Level level = mockLevel();
        when(level.getBlock(anyInt(), anyInt(), anyInt())).thenReturn(Block.get(Block.AIR));
        victim.boundingBox = new SimpleAxisAlignedBB(5.89, 64, 10.21, 6.47, 65.8, 10.79);
        when(level.getCollidingEntities(any(AxisAlignedBB.class), any(Entity.class))).thenReturn(new Entity[]{victim});
        EntityGhastFireBall ball = new EntityGhastFireBall(mockChunk(level),
                Entity.getDefaultNBT(new Vector3(5.5, 64.6, 10.5), new Vector3(1.0201, 0, 0)));
        ball.setExplode(true);
        return ball;
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void explosionStaysAtFirstContactEvenWhenDamageIsRejected(boolean acceptDamage) {
        Entity victim = mock(Entity.class);
        when(victim.attack(any())).thenReturn(acceptDamage);
        EntityGhastFireBall ball = fireballAimedAt(victim);
        PluginManager plugins = MockServer.get().getPluginManager();
        doAnswer(call -> {
            EntityExplosionPrimeEvent event = call.getArgument(0);
            assertEquals(5.59, event.getEntity().x, 1e-6);
            event.setCancelled();
            return null;
        }).when(plugins).callEvent(any(EntityExplosionPrimeEvent.class));

        int tick = MockServer.get().getTick();
        assertTrue(ball.onUpdate(tick + 1));
        assertEquals(5.59, ball.x, 1e-6);
        verify(plugins, never()).callEvent(any(EntityExplosionPrimeEvent.class));
        ArgumentCaptor<EntityDamageByEntityEvent> damage = ArgumentCaptor.forClass(EntityDamageByEntityEvent.class);
        verify(victim).attack(damage.capture());
        assertEquals(7f, damage.getValue().getDamage());
        Vector3 hit = damage.getValue().getHitPosition();
        assertNotNull(hit);
        assertEquals(5.59, hit.x, 1e-6);
        assertEquals(10.5, hit.z, 1e-6);

        assertFalse(ball.onUpdate(tick + 2));
        assertTrue(ball.closed);
        verify(plugins).callEvent(any(ProjectileHitEvent.class));
        verify(plugins).callEvent(any(EntityExplosionPrimeEvent.class));
        assertEquals(hit, new Vector3(ball.x, ball.y, ball.z));
    }

    @Test
    void cancelledEntityHitKeepsFlying() {
        Entity victim = mock(Entity.class);
        EntityGhastFireBall ball = fireballAimedAt(victim);
        PluginManager plugins = MockServer.get().getPluginManager();
        doAnswer(call -> {
            ProjectileHitEvent event = call.getArgument(0);
            event.setCancelled();
            return null;
        }).when(plugins).callEvent(any(ProjectileHitEvent.class));

        int tick = MockServer.get().getTick();
        assertTrue(ball.onUpdate(tick + 1));
        verify(plugins).callEvent(any(ProjectileHitEvent.class));
        assertEquals(5.5 + 1.0201 * 0.99, ball.x, 1e-6);
        assertTrue(ball.onUpdate(tick + 2));
        verify(victim, never()).attack(any());
        verify(plugins, never()).callEvent(any(EntityExplosionPrimeEvent.class));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void explosionDamagesNearbyMobWithShooterOrFireballAsSource(boolean hasShooter) {
        EntityGhastFireBall ball = fireballAimedAt(mock(Entity.class));
        Entity shooter = hasShooter ? mock(Entity.class) : null;
        ball.shootingEntity = shooter;
        EntityCow nearby = new EntityCow(ball.chunk, Entity.getDefaultNBT(new Vector3(5.6, 64, 11.6)));
        when(ball.getLevel().getNearbyEntities(any(AxisAlignedBB.class), nullable(Entity.class)))
                .thenReturn(new Entity[]{nearby});

        int tick = MockServer.get().getTick();
        assertTrue(ball.onUpdate(tick + 1));
        assertFalse(ball.onUpdate(tick + 2));

        assertTrue(nearby.getHealth() < nearby.getMaxHealth());
        var damage = assertInstanceOf(EntityDamageByEntityEvent.class, nearby.getLastDamageCause());
        assertEquals(EntityDamageEvent.DamageCause.ENTITY_EXPLOSION, damage.getCause());
        assertSame(hasShooter ? shooter : ball, damage.getDamager());
    }

    private static Level mockLevel() {
        Level level = mock(Level.class);
        when(level.getServer()).thenReturn(MockServer.get());
        when(level.getMinBlockY()).thenReturn(-64);
        when(level.getMaxBlockY()).thenReturn(319);
        when(level.getDimensionData()).thenReturn(DimensionData.LEGACY_DIMENSION);
        when(level.getGameRules()).thenReturn(GameRules.getDefault());
        when(level.getChunkPlayers(anyInt(), anyInt())).thenReturn(Collections.emptyMap());
        when(level.getVibrationManager()).thenReturn(mock(VibrationManager.class));
        when(level.isYInRange(anyInt())).thenReturn(true);
        level.isBeingConverted = true;
        return level;
    }

    private static FullChunk mockChunk(Level level) {
        FullChunk chunk = mock(FullChunk.class);
        LevelProvider provider = mock(LevelProvider.class);
        when(chunk.getProvider()).thenReturn(provider);
        when(provider.getLevel()).thenReturn(level);
        return chunk;
    }
}
