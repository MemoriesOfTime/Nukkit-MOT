package cn.nukkit.entity.projectile;

import cn.nukkit.MockServer;
import cn.nukkit.entity.Entity;
import cn.nukkit.entity.mob.EntityZombie;
import cn.nukkit.level.DimensionData;
import cn.nukkit.level.GameRules;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.vibration.VibrationManager;
import cn.nukkit.math.AxisAlignedBB;
import cn.nukkit.math.Vector3;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class EntityWindChargeOnHitTest {

    @BeforeEach
    void setUp() {
        MockServer.init();
    }

    @AfterEach
    void tearDown() {
        MockServer.reset();
    }

    @Test
    void onHitQueriesNearbyEntitiesAndKnocksBackOnlyLivingEntitiesWithinBurstRadius() {
        Level level = mockLevel();
        FullChunk chunk = mockChunk(level);

        EntityWindCharge charge = new EntityWindCharge(chunk, Entity.getDefaultNBT(new Vector3(0.5, 64.0, 0.5)));
        EntityZombie insideLiving = spy(new EntityZombie(chunk, Entity.getDefaultNBT(new Vector3(1.5, 64.0, 0.5))));
        EntityZombie outsideLiving = spy(new EntityZombie(chunk, Entity.getDefaultNBT(new Vector3(2.5, 64.0, 0.5))));
        Entity insideNonLiving = spy(new EntityWindCharge(chunk, Entity.getDefaultNBT(new Vector3(0.75, 64.0, 0.5))));

        when(level.getNearbyEntities(any(AxisAlignedBB.class), same(charge)))
                .thenReturn(new Entity[]{insideLiving, outsideLiving, insideNonLiving});

        double radius = charge.getBurstRadius();
        AxisAlignedBB expectedBox = charge.boundingBox.grow(radius, radius, radius);

        charge.onHit();

        ArgumentCaptor<AxisAlignedBB> boxCaptor = ArgumentCaptor.forClass(AxisAlignedBB.class);
        verify(level, times(1)).getNearbyEntities(boxCaptor.capture(), same(charge));
        verify(level, never()).getEntities();

        AxisAlignedBB queryBox = boxCaptor.getValue();
        assertEquals(expectedBox.getMinX(), queryBox.getMinX(), 1e-9);
        assertEquals(expectedBox.getMinY(), queryBox.getMinY(), 1e-9);
        assertEquals(expectedBox.getMinZ(), queryBox.getMinZ(), 1e-9);
        assertEquals(expectedBox.getMaxX(), queryBox.getMaxX(), 1e-9);
        assertEquals(expectedBox.getMaxY(), queryBox.getMaxY(), 1e-9);
        assertEquals(expectedBox.getMaxZ(), queryBox.getMaxZ(), 1e-9);

        verify(insideLiving, times(1)).setMotion(any(Vector3.class));
        verify(outsideLiving, never()).setMotion(any(Vector3.class));
        verify(insideNonLiving, never()).setMotion(any(Vector3.class));
        assertFalse(charge.isAlive());
    }

    @Test
    void onHitSkipsEntityScanWhenBurstRadiusIsNonPositive() {
        Level level = mockLevel();
        FullChunk chunk = mockChunk(level);

        EntityWindCharge zeroRadiusCharge = new EntityWindCharge(chunk, Entity.getDefaultNBT(new Vector3(0.5, 64.0, 0.5))) {
            @Override
            public double getBurstRadius() {
                return 0.0;
            }
        };

        zeroRadiusCharge.onHit();

        verify(level, never()).getNearbyEntities(any(AxisAlignedBB.class), any());
        verify(level, never()).getEntities();
        assertFalse(zeroRadiusCharge.isAlive());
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
