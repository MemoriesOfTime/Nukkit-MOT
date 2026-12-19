package cn.nukkit.entity.projectile;

import cn.nukkit.MockServer;
import cn.nukkit.Server;
import cn.nukkit.entity.Entity;
import cn.nukkit.event.EventPriority;
import cn.nukkit.event.HandlerList;
import cn.nukkit.event.Listener;
import cn.nukkit.event.entity.EntityCombustByEntityEvent;
import cn.nukkit.level.DimensionData;
import cn.nukkit.level.GameRules;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.vibration.VibrationManager;
import cn.nukkit.math.Vector3;
import cn.nukkit.plugin.Plugin;
import cn.nukkit.plugin.PluginManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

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
