package cn.nukkit.entity.projectile;

import cn.nukkit.MockServer;
import cn.nukkit.block.Block;
import cn.nukkit.entity.Entity;
import cn.nukkit.level.GameRules;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.vibration.VibrationManager;
import cn.nukkit.math.AxisAlignedBB;
import cn.nukkit.math.SimpleAxisAlignedBB;
import cn.nukkit.math.Vector3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class EntityEnderPearlCeilingTeleportTest {

    @Test
    void lowersDestinationBelowCeilingWhenHeadWouldEmbedInSolidBlock() {
        Level level = mock(Level.class);
        Block ceiling = mock(Block.class);
        when(ceiling.getBoundingBox()).thenReturn(new SimpleAxisAlignedBB(1234, 88, -1388, 1235, 89, -1387));
        when(level.getCollisionBlocks(any(AxisAlignedBB.class), eq(false))).thenAnswer(inv -> {
            AxisAlignedBB box = inv.getArgument(0);
            return box.getMaxY() > 88.0 ? new Block[]{ceiling} : new Block[0];
        });

        double adjusted = EntityEnderPearl.adjustForCeiling(level, 1234.5, 87.75, -1387.5, 0.3, 1.8);
        assertEquals(86.2, adjusted, 1e-6);
    }

    @Test
    void preservesDestinationWhenHeadIsClear() {
        Level level = mock(Level.class);
        when(level.getCollisionBlocks(any(AxisAlignedBB.class), eq(false))).thenReturn(new Block[0]);

        double adjusted = EntityEnderPearl.adjustForCeiling(level, 10.5, 64.0, 10.5, 0.3, 1.8);
        assertEquals(64.0, adjusted, 1e-6);
    }

    @Test
    void clampsToFloorTopWhenSpaceBelowCeilingIsOneBlockGap() {
        Level level = mock(Level.class);
        Block ceiling = mock(Block.class);
        when(ceiling.getBoundingBox()).thenReturn(new SimpleAxisAlignedBB(10, 65, 10, 11, 66, 11));
        Block floor = mock(Block.class);
        when(floor.getBoundingBox()).thenReturn(new SimpleAxisAlignedBB(10, 63, 10, 11, 64, 11));
        when(level.getCollisionBlocks(any(AxisAlignedBB.class), eq(false))).thenAnswer(inv -> {
            AxisAlignedBB box = inv.getArgument(0);
            if (box.getMaxY() > 65.0) {
                return new Block[]{ceiling};
            }
            if (box.getMinY() < 64.0) {
                return new Block[]{floor};
            }
            return new Block[0];
        });

        double adjusted = EntityEnderPearl.adjustForCeiling(level, 10.5, 64.75, 10.5, 0.3, 1.8);
        assertEquals(64.0, adjusted, 1e-6);
    }

    @Test
    void stepsBackToPreviousClearPositionWhenLandingInOneBlockSlit() {
        MockServer.init();
        try {
            Level level = mock(Level.class);
            when(level.getServer()).thenReturn(MockServer.get());
            when(level.getGameRules()).thenReturn(GameRules.getDefault());
            when(level.getVibrationManager()).thenReturn(mock(VibrationManager.class));
            level.isBeingConverted = true;

            FullChunk chunk = mock(FullChunk.class);
            LevelProvider provider = mock(LevelProvider.class);
            when(chunk.getProvider()).thenReturn(provider);
            when(provider.getLevel()).thenReturn(level);

            Block ceiling = mock(Block.class);
            when(ceiling.getBoundingBox()).thenReturn(new SimpleAxisAlignedBB(10, 65, 10, 11, 66, 11));
            Block floor = mock(Block.class);
            when(floor.getBoundingBox()).thenReturn(new SimpleAxisAlignedBB(10, 63, 10, 11, 64, 11));
            when(level.getCollisionBlocks(any(AxisAlignedBB.class), eq(false))).thenAnswer(inv -> {
                AxisAlignedBB box = inv.getArgument(0);
                if (box.getMaxX() > 10.0 && box.getMaxY() > 65.0) {
                    return new Block[]{ceiling};
                }
                if (box.getMinY() < 64.0) {
                    return new Block[]{floor};
                }
                return new Block[0];
            });

            Entity shooter = mock(Entity.class);
            when(shooter.getWidth()).thenReturn(0.6f);
            when(shooter.getHeight()).thenReturn(1.8f);
            shooter.x = 7.5;
            shooter.y = 64.0;
            shooter.z = 10.5;

            EntityEnderPearl pearl = new EntityEnderPearl(
                    chunk, Entity.getDefaultNBT(new Vector3(10.5, 64.75, 10.5)), shooter);
            pearl.lastX = 9.2;
            pearl.lastY = 64.2;
            pearl.lastZ = 10.5;

            Vector3 dest = pearl.resolveTeleportDestination();
            assertEquals(9.2, dest.x, 1e-6);
            assertEquals(64.2, dest.y, 1e-6);
            assertEquals(10.5, dest.z, 1e-6);
        } finally {
            MockServer.reset();
        }
    }

    @Test
    void stepsBackTowardShooterWhenLastPositionIsAlsoBlocked() {
        MockServer.init();
        try {
            Level level = mock(Level.class);
            when(level.getServer()).thenReturn(MockServer.get());
            when(level.getGameRules()).thenReturn(GameRules.getDefault());
            when(level.getVibrationManager()).thenReturn(mock(VibrationManager.class));
            level.isBeingConverted = true;

            FullChunk chunk = mock(FullChunk.class);
            LevelProvider provider = mock(LevelProvider.class);
            when(chunk.getProvider()).thenReturn(provider);
            when(provider.getLevel()).thenReturn(level);

            Block ceiling = mock(Block.class);
            when(ceiling.getBoundingBox()).thenReturn(new SimpleAxisAlignedBB(10, 65, 10, 11, 66, 11));
            Block floor = mock(Block.class);
            when(floor.getBoundingBox()).thenReturn(new SimpleAxisAlignedBB(10, 63, 10, 11, 64, 11));
            when(level.getCollisionBlocks(any(AxisAlignedBB.class), eq(false))).thenAnswer(inv -> {
                AxisAlignedBB box = inv.getArgument(0);
                if (box.getMaxX() > 10.0 && box.getMaxY() > 65.0) {
                    return new Block[]{ceiling};
                }
                if (box.getMinY() < 64.0) {
                    return new Block[]{floor};
                }
                return new Block[0];
            });

            Entity shooter = mock(Entity.class);
            when(shooter.getWidth()).thenReturn(0.6f);
            when(shooter.getHeight()).thenReturn(1.8f);
            shooter.x = 7.5;
            shooter.y = 64.0;
            shooter.z = 10.5;

            EntityEnderPearl pearl = new EntityEnderPearl(
                    chunk, Entity.getDefaultNBT(new Vector3(10.5, 64.75, 10.5)), shooter);
            pearl.lastX = 10.3;
            pearl.lastY = 64.75;
            pearl.lastZ = 10.5;

            Vector3 dest = pearl.resolveTeleportDestination();
            assertEquals(9.5, dest.x, 1e-6);
            assertEquals(64.0, dest.y, 1e-6);
            assertEquals(10.5, dest.z, 1e-6);
        } finally {
            MockServer.reset();
        }
    }
}
