package cn.nukkit.entity.mob;

import cn.nukkit.MockServer;
import cn.nukkit.block.Block;
import cn.nukkit.entity.Entity;
import cn.nukkit.entity.EntityFlying;
import cn.nukkit.entity.EntityJumping;
import cn.nukkit.entity.EntitySwimming;
import cn.nukkit.entity.projectile.EntityProjectile;
import cn.nukkit.event.Event;
import cn.nukkit.event.entity.EntityShootBowEvent;
import cn.nukkit.event.entity.ProjectileLaunchEvent;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.math.Vector3;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.plugin.PluginManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@Isolated("shared MockServer state")
class EntityRangedCancelAndNullTargetTest {

    private SparseMobConstructionWorld world;
    private PluginManager pluginManager;

    @BeforeEach
    void setUp() throws Exception {
        world = new SparseMobConstructionWorld();
        if (Block.list == null) {
            Block.init();
        }
        cn.nukkit.potion.Effect.init();
        cn.nukkit.item.Item.init();
        Entity.registerEntity("Arrow", cn.nukkit.entity.projectile.EntityArrow.class, true);
        Entity.registerEntity("Snowball", cn.nukkit.entity.projectile.EntitySnowball.class, true);
        when(world.level.getChunk(anyInt(), anyInt())).thenReturn(world.chunk);
        pluginManager = mock(PluginManager.class);
        when(world.server.getPluginManager()).thenReturn(pluginManager);
        when(world.server.getMobAiEnabled()).thenReturn(true);
        when(world.level.getBlockIdAt(anyInt(), anyInt(), anyInt())).thenReturn(Block.AIR);
        when(world.level.getBlockIdAt(any(), anyInt(), anyInt(), anyInt())).thenReturn(Block.AIR);
    }

    @AfterEach
    void tearDown() {
        MockServer.reset();
    }

    @Test
    void strayClosesArrowWhenShootBowCancelledWithNullTargetOrDistantTarget() {
        List<EntityProjectile> spawned = new ArrayList<>();
        doAnswer(invocation -> {
            Event ev = invocation.getArgument(0);
            if (ev instanceof EntityShootBowEvent shoot) {
                spawned.add(shoot.getProjectile());
                shoot.setCancelled(true);
            }
            return null;
        }).when(pluginManager).callEvent(any(Event.class));

        TestStray stray = new TestStray(world.chunk, Entity.getDefaultNBT(new Vector3(0.5, 64, 0.5)));
        Entity victim = targetEntityAt(10.5, 64, 0.5);

        stray.setTargetVector(null);
        stray.stayTime = 0;
        for (int attempt = 0; attempt < 128 && spawned.isEmpty(); attempt++) {
            stray.readyAttack();
            assertDoesNotThrow(() -> stray.attackEntity(victim));
        }
        assertFalse(spawned.isEmpty(), "Stray should attempt to fire within 128 rolls");
        assertTrue(spawned.get(0).closed, "Cancelled bow shot with null target must close projectile");

        spawned.clear();
        stray.setTargetVector(new Vector3(12.5, 64, 0.5));
        stray.stayTime = 0;
        for (int attempt = 0; attempt < 128 && spawned.isEmpty(); attempt++) {
            stray.readyAttack();
            assertDoesNotThrow(() -> stray.attackEntity(victim));
        }
        assertFalse(spawned.isEmpty());
        assertTrue(spawned.get(0).closed, "Cancelled bow shot at range must close projectile instead of leaking");
        stray.close();
    }

    @Test
    void strayAndSnowGolemCloseProjectileWhenLaunchCancelledWithNullOrDistantTarget() {
        List<Entity> launched = new ArrayList<>();
        doAnswer(invocation -> {
            Event ev = invocation.getArgument(0);
            if (ev instanceof ProjectileLaunchEvent launch) {
                launched.add(launch.getEntity());
                launch.setCancelled(true);
            }
            return null;
        }).when(pluginManager).callEvent(any(Event.class));

        TestStray stray = new TestStray(world.chunk, Entity.getDefaultNBT(new Vector3(0.5, 64, 0.5)));
        Entity victim = targetEntityAt(6.5, 64, 0.5);
        stray.setTargetVector(null);
        stray.stayTime = 0;
        for (int attempt = 0; attempt < 128 && launched.isEmpty(); attempt++) {
            stray.readyAttack();
            assertDoesNotThrow(() -> stray.attackEntity(victim));
        }
        assertFalse(launched.isEmpty());
        assertTrue(launched.get(0).closed, "Cancelled ProjectileLaunchEvent on Stray must close arrow");
        stray.close();

        launched.clear();
        TestSnowGolem golem = new TestSnowGolem(world.chunk, Entity.getDefaultNBT(new Vector3(0.5, 64, 0.5)));
        golem.setTargetVector(null);
        golem.stayTime = 0;
        for (int attempt = 0; attempt < 128 && launched.isEmpty(); attempt++) {
            golem.readyAttack();
            assertDoesNotThrow(() -> golem.attackEntity(victim));
        }
        assertFalse(launched.isEmpty(), "SnowGolem should attempt to throw snowball within 128 rolls");
        assertTrue(launched.get(0).closed, "Cancelled ProjectileLaunchEvent on SnowGolem with null target must close snowball");
        golem.close();
    }

    @Test
    void jumpingFlyingAndSwimmingHandleTargetClearedDuringCheckTargetWithoutNpe() {
        ClearingJumping jumping = new ClearingJumping(world.chunk, Entity.getDefaultNBT(new Vector3(0.5, 64, 0.5)));
        jumping.primeTarget(new Vector3(8.5, 64, 8.5));
        assertDoesNotThrow(() -> jumping.updateMove(1));
        jumping.close();

        ClearingFlying flying = new ClearingFlying(world.chunk, Entity.getDefaultNBT(new Vector3(0.5, 70, 0.5)));
        flying.primeTarget(new Vector3(8.5, 70, 8.5));
        assertDoesNotThrow(() -> flying.updateMove(1));
        flying.close();

        ClearingSwimming swimming = new ClearingSwimming(world.chunk, Entity.getDefaultNBT(new Vector3(0.5, 62, 0.5)));
        swimming.primeTarget(new Vector3(8.5, 62, 8.5));
        assertDoesNotThrow(() -> swimming.updateMove(1));
        swimming.close();
    }

    private Entity targetEntityAt(double x, double y, double z) {
        Entity target = new Entity(world.chunk, Entity.getDefaultNBT(new Vector3(x, y, z))) {
            @Override
            public int getNetworkId() {
                return 32;
            }

            @Override
            public float getHeight() {
                return 1.8f;
            }
        };
        return target;
    }

    private static final class TestStray extends EntityStray {
        TestStray(FullChunk chunk, CompoundTag nbt) {
            super(chunk, nbt);
        }

        void setTargetVector(Vector3 value) {
            this.target = value;
        }

        void readyAttack() {
            this.attackDelay = 30;
        }

        @Override
        public Block[] getLineOfSight(int maxDistance, int maxLength) {
            return new Block[0];
        }
    }

    private static final class TestSnowGolem extends EntitySnowGolem {
        TestSnowGolem(FullChunk chunk, CompoundTag nbt) {
            super(chunk, nbt);
        }

        void setTargetVector(Vector3 value) {
            this.target = value;
        }

        void readyAttack() {
            this.attackDelay = 30;
        }
    }

    private static final class ClearingJumping extends EntityJumping {
        ClearingJumping(FullChunk chunk, CompoundTag nbt) {
            super(chunk, nbt);
        }

        void primeTarget(Vector3 value) {
            this.target = value;
            this.followTarget = null;
        }

        @Override
        protected void checkTarget() {
            this.target = null;
        }

        @Override
        public int getNetworkId() {
            return 37;
        }

        @Override
        public int getKillExperience() {
            return 0;
        }

        @Override
        public boolean move(double dx, double dy, double dz) {
            return false;
        }

        @Override
        public void updateMovement() {}
    }

    private static final class ClearingFlying extends EntityFlying {
        ClearingFlying(FullChunk chunk, CompoundTag nbt) {
            super(chunk, nbt);
        }

        void primeTarget(Vector3 value) {
            this.target = value;
            this.followTarget = null;
        }

        @Override
        protected void checkTarget() {
            this.target = null;
        }

        @Override
        public int getNetworkId() {
            return 41;
        }

        @Override
        public int getKillExperience() {
            return 0;
        }

        @Override
        public boolean move(double dx, double dy, double dz) {
            return false;
        }

        @Override
        public void updateMovement() {}
    }

    private static final class ClearingSwimming extends EntitySwimming {
        ClearingSwimming(FullChunk chunk, CompoundTag nbt) {
            super(chunk, nbt);
        }

        void primeTarget(Vector3 value) {
            this.target = value;
            this.followTarget = null;
        }

        @Override
        protected void checkTarget() {
            this.target = null;
        }

        @Override
        public int getNetworkId() {
            return 17;
        }

        @Override
        public int getKillExperience() {
            return 0;
        }

        @Override
        public boolean move(double dx, double dy, double dz) {
            return false;
        }

        @Override
        public void updateMovement() {}
    }
}
