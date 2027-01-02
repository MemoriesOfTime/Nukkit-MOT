package cn.nukkit.entity.mob;

import cn.nukkit.MockServer;
import cn.nukkit.Player;
import cn.nukkit.block.Block;
import cn.nukkit.blockentity.BlockEntityChest;
import cn.nukkit.blockentity.BlockEntityShulkerBox;
import cn.nukkit.entity.Entity;
import cn.nukkit.entity.EntityLiving;
import cn.nukkit.entity.item.EntityAreaEffectCloud;
import cn.nukkit.entity.item.EntityEndCrystal;
import cn.nukkit.entity.mob.enderdragon.DragonFlight;
import cn.nukkit.entity.mob.enderdragon.DragonPhase;
import cn.nukkit.entity.mob.enderdragon.EnderDragonFight;
import cn.nukkit.entity.projectile.EntityArrow;
import cn.nukkit.entity.projectile.EntityEnderCharge;
import cn.nukkit.entity.projectile.EntityThrownTrident;
import cn.nukkit.event.entity.*;
import cn.nukkit.inventory.PlayerInventory;
import cn.nukkit.inventory.PlayerOffhandInventory;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemGlassBottle;
import cn.nukkit.item.ItemShield;
import cn.nukkit.level.*;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.particle.DestroyBlockParticle;
import cn.nukkit.level.particle.GenericParticle;
import cn.nukkit.level.vibration.VibrationManager;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.math.SimpleAxisAlignedBB;
import cn.nukkit.math.Vector3;
import cn.nukkit.nbt.NBTIO;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.network.SourceInterface;
import cn.nukkit.network.protocol.*;
import cn.nukkit.potion.Effect;
import cn.nukkit.scheduler.ServerScheduler;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

import java.net.InetSocketAddress;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class EnderDragonTest {
    private BaseFullChunk chunk;
    private Level level;
    private EntityEnderDragon dragon;

    @BeforeAll
    static void boot() {
        MockServer.init();
        Effect.init();
    }

    @BeforeEach
    void spawn() {
        when(MockServer.get().getMobAiEnabled()).thenReturn(false);
        level = mock(Level.class);
        chunk = mock(BaseFullChunk.class);
        when(chunk.isGenerated()).thenReturn(true);
        LevelProvider provider = mock(LevelProvider.class);
        when(chunk.getProvider()).thenReturn(provider);
        when(provider.getLevel()).thenReturn(level);
        when(level.getServer()).thenReturn(MockServer.get());
        when(level.getGameRules()).thenReturn(GameRules.getDefault());
        when(level.getVibrationManager()).thenReturn(mock(VibrationManager.class));
        when(level.getChunk(anyInt(), anyInt())).thenReturn(chunk);
        when(level.getChunk(anyInt(), anyInt(), anyBoolean())).thenReturn(chunk);
        when(level.getChunkIfLoaded(anyInt(), anyInt())).thenReturn(chunk);
        when(level.getNearbyEntities(any(), any())).thenReturn(new Entity[0]);
        when(level.getMaxBlockY()).thenReturn(255);
        level.isBeingConverted = true;
        dragon = new EntityEnderDragon(chunk, Entity.getDefaultNBT(new Vector3(.5, 128, .5)));
    }

    @Test
    void fireballCreatesOneCloudThatOnlyDamagesInsideItsRadius() {
        EntityEnderCharge charge = new EntityEnderCharge(chunk, Entity.getDefaultNBT(new Vector3(1, 64, 0)), dragon);
        EntityLiving victim = mock(EntityLiving.class);
        when(victim.isAlive()).thenReturn(true);
        when(victim.canBeAffected(Effect.INSTANT_DAMAGE)).thenReturn(true);
        victim.x = 2;
        victim.y = 64;
        when(level.getNearbyEntities(any(), eq(charge))).thenReturn(new Entity[]{dragon, victim});
        charge.onCollideWithEntity(dragon);
        assertFalse(charge.isClosed());
        charge.onCollideWithEntity(victim);
        assertTrue(charge.isClosed());
        verify(level).addSound(charge, Sound.RANDOM_EXPLODE);
        verify(level).addParticle(isA(GenericParticle.class));
        var captor = ArgumentCaptor.forClass(EntityAreaEffectCloud.class);
        verify(level).addEntity(captor.capture());
        EntityAreaEffectCloud cloud = captor.getValue();
        assertEquals(2, cloud.x);
        assertEquals(600, cloud.getDuration());
        assertEquals(3, cloud.getRadius());
        assertEquals(20, cloud.getWaitTime());
        EntityLiving outside = mock(EntityLiving.class);
        outside.x = 6;
        outside.y = 64;
        when(outside.isAlive()).thenReturn(true);
        when(outside.canBeAffected(anyInt())).thenReturn(true);
        when(level.getNearbyEntities(any(), eq(cloud))).thenReturn(new Entity[]{outside, victim});
        when(level.getCurrentTick()).thenReturn(120L);
        cloud.setSpawnTick(100);
        cloud.onUpdate(1);
        verify(victim).attack(argThat((EntityDamageEvent e) -> e.isInstantPotionDamage() && e.getDamage() == 6));
        verify(outside, never()).attack(any(EntityDamageEvent.class));
    }

    @Test
    void perchedBreathDamagesOncePerSecondAfterWarmup() {
        var cloud = EntityAreaEffectCloud.spawnDragonBreath(new Position(1, 64, 1, level), dragon, false);
        assertNotNull(cloud);
        EntityLiving victim = mock(EntityLiving.class);
        when(victim.getId()).thenReturn(42L);
        when(victim.isAlive()).thenReturn(true);
        when(victim.canBeAffected(Effect.INSTANT_DAMAGE)).thenReturn(true);
        when(level.getNearbyEntities(any(), eq(cloud))).thenReturn(new Entity[]{victim});
        cloud.setSpawnTick(100);
        for (int tick = 1; tick <= 40; tick++) {
            when(level.getCurrentTick()).thenReturn(100L + tick);
            cloud.onUpdate(tick);
            verify(victim, times(tick / 20)).attack(argThat((EntityDamageEvent e) -> e.isInstantPotionDamage() && e.getDamage() == 3));
        }
    }

    @Test
    void glassBottlesCollectOnlyDragonBreathAndShrinkItOnSuccessfulPickup() {
        Player player = fightPlayer(0, 0);
        PlayerInventory inventory = mock(PlayerInventory.class);
        when(player.getLevel()).thenReturn(level);
        when(player.getInventory()).thenReturn(inventory);
        when(player.getBoundingBox()).thenReturn(new SimpleAxisAlignedBB(0, 128, 0, 1, 130, 1));
        var pos = new Position(.5, 128, .5, level);
        var potion = new EntityAreaEffectCloud(chunk, Entity.getDefaultNBT(pos));
        var breath = EntityAreaEffectCloud.spawnDragonBreath(pos, dragon, false);
        assertNotNull(breath);
        var bottles = new ItemGlassBottle(0, 2);
        when(level.getNearbyEntities(any(), eq(player))).thenReturn(new Entity[]{potion}, new Entity[]{potion, breath});
        when(inventory.setItemInHandIfUnchanged(any(), eq(0L))).thenReturn(false, true);
        assertFalse(bottles.onClickAir(player, new Vector3()));
        assertFalse(bottles.onClickAir(player, new Vector3()));
        assertEquals(2, bottles.getCount());
        assertEquals(0, breath.getPickupCount());
        assertTrue(bottles.onClickAir(player, new Vector3()));
        assertEquals(1, bottles.getCount());
        verify(player).giveItem(argThat((Item item) -> item.getId() == Item.DRAGON_BREATH));
        assertEquals(1, breath.getPickupCount());
        assertEquals(4.5f, breath.getRadius());
        breath.setRadius(.5f);
        assertTrue(bottles.onClickAir(player, new Vector3()));
        verify(inventory).setItemInHandIfUnchanged(argThat(item -> item.getId() == Item.DRAGON_BREATH), eq(0L));
        assertTrue(breath.isClosed());
        assertFalse(bottles.onClickAir(player, new Vector3()));
        assertEquals(0, potion.getPickupCount());
        verify(level, times(2)).addSound(player, Sound.BOTTLE_DRAGONBREATH);
    }

    @Test
    void dragonFireballKeepsItsLaunchVelocityInAir() {
        Vector3 motion = new Vector3(1.3, 0, 0);
        EntityEnderCharge charge = spy(new EntityEnderCharge(chunk, Entity.getDefaultNBT(dragon, motion), dragon));
        doReturn(true).when(charge).entityBaseTick(anyInt());
        doReturn(false).when(charge).isInsideOfWater();
        doReturn(true).when(charge).move(anyDouble(), anyDouble(), anyDouble());
        when(level.getCollidingEntities(any(), eq(charge))).thenReturn(new Entity[0]);
        charge.onUpdate(1);
        assertEquals(0, motion.distanceSquared(charge.getMotion()), 1e-10);
    }

    @Test
    void nearestCrystalHealsOnceAndItsDestructionDealsTenDamage() {
        EntityEnderDragon flying = spy(dragon);
        doReturn(true).when(flying).entityBaseTick(anyInt());
        flying.setPhase(DragonPhase.HOVER);
        flying.setHealth(100);
        EntityEndCrystal near = new EntityEndCrystal(chunk, Entity.getDefaultNBT(new Vector3(8, 128, 0)));
        EntityEndCrystal far = new EntityEndCrystal(chunk, Entity.getDefaultNBT(new Vector3(28, 128, 0)));
        when(level.getNearbyEntities(any(), eq(flying))).thenReturn(new Entity[]{far, near});
        for (int i = 1; i <= 10; i++) {
            flying.onUpdate(i);
        }
        assertEquals(101, flying.getHealth());
        flying.onCrystalDestroyed(far, null);
        assertEquals(101, flying.getHealth());
        flying.onCrystalDestroyed(near, null);
        assertEquals(91, flying.getHealth());
    }

    @Test
    void healingBeamFollowsTheDragonSwitchesCrystalsAndStopsAtDeath() {
        EntityEnderDragon flying = hoveringDragon();
        EntityEndCrystal west = new EntityEndCrystal(chunk, Entity.getDefaultNBT(new Vector3(-8, 128, 0)));
        EntityEndCrystal east = new EntityEndCrystal(chunk, Entity.getDefaultNBT(new Vector3(16, 128, 0)));
        when(level.getNearbyEntities(any(), eq(flying))).thenReturn(new Entity[]{west, east});
        flying.onUpdate(10);
        assertEquals(new Vector3(0, 130, 0), west.getDataPropertyPos(Entity.DATA_BLOCK_TARGET));
        flying.setPosition(new Vector3(-2.5, 129, .5));
        flying.onUpdate(11);
        assertEquals(new Vector3(-3, 131, 0), west.getDataPropertyPos(Entity.DATA_BLOCK_TARGET));
        flying.setPosition(new Vector3(12, 128, 0));
        flying.onUpdate(20);
        assertEquals(new Vector3(), west.getDataPropertyPos(Entity.DATA_BLOCK_TARGET));
        assertEquals(new Vector3(12, 130, 0), east.getDataPropertyPos(Entity.DATA_BLOCK_TARGET));
        flying.setHealth(0);
        assertEquals(new Vector3(), east.getDataPropertyPos(Entity.DATA_BLOCK_TARGET));
    }

    @Test
    void reloadRestoresSittingFlagAndHealth() {
        dragon.setHealth(150);
        dragon.setPhase(DragonPhase.SITTING_SCANNING);
        dragon.saveNBT();
        EntityEnderDragon restored = new EntityEnderDragon(chunk, dragon.namedTag.clone());
        assertEquals(150, restored.getHealth());
        assertEquals(DragonPhase.SITTING_SCANNING, restored.getPhase());
        assertTrue(restored.getDataFlag(Entity.DATA_FLAGS, Entity.DATA_FLAG_SITTING));
    }

    private EntityDamageByEntityEvent meleeHit(double eyeZ, double lookZ, boolean creative) {
        Player player = mock(Player.class);
        when(player.getLevel()).thenReturn(level);
        when(player.getBoundingBox()).thenReturn(dragon.getBoundingBox());
        when(player.isCreative()).thenReturn(creative);
        when(player.getEyePosition()).thenReturn(new Vector3(.5, 130, eyeZ));
        when(player.getDirectionVector()).thenReturn(new Vector3(0, 0, lookZ));
        return new EntityDamageByEntityEvent(player, dragon, EntityDamageEvent.DamageCause.ENTITY_ATTACK, 8);
    }

    @ParameterizedTest
    @CsvSource({"2, 6, 8", "6, 6, 3", "6, -6, 3", "2, 20, 3", "130, 6, 8", "134, 6, 3", "2, -6, 3", "2, 3, 3"})
    void meleeDamageAcceptsRelativeAndWorldHitPositions(double y, double z, float damage) {
        var hit = meleeHit(10, -1, false);
        hit.setHitPosition(new Vector3(0, y, z));
        assertTrue(dragon.attack(hit));
        assertEquals(200 - damage, dragon.getHealth());
    }

    @ParameterizedTest
    @ValueSource(strings = {"missing", "nonFinite", "behind"})
    void meleeRejectsUnconfirmedHeadHits(String state) {
        var hit = meleeHit(10, state.equals("behind") ? 1 : -1, false);
        if (!state.equals("missing")) {
            hit.setHitPosition(new Vector3(0, 2, state.equals("nonFinite") ? Double.NaN : 6));
        }
        assertTrue(dragon.attack(hit));
        assertEquals(197, dragon.getHealth());
    }

    @ParameterizedTest
    @CsvSource({"false, 6.5, 8", "false, 12.5, 8", "false, 13, 3", "true, 13, 8", "true, 15.5, 8", "true, 16, 3"})
    void meleeChecksReachToTheNearFaceOfTheHead(boolean creative, double eyeZ, float damage) {
        var hit = meleeHit(eyeZ, -1, creative);
        hit.setHitPosition(new Vector3(0, 2, 6));
        assertTrue(dragon.attack(hit));
        assertEquals(200 - damage, dragon.getHealth());
    }

    @ParameterizedTest
    @CsvSource({"10, -1, 8", "10, 1, 3", "13, -1, 3"})
    void zeroMeleeClickRequiresTheSwingToReachTheHead(double eyeZ, double lookZ, float damage) {
        dragon.setPhase(DragonPhase.SITTING_FLAMING);
        var hit = meleeHit(eyeZ, lookZ, false);
        hit.setHitPosition(new Vector3());
        assertTrue(dragon.attack(hit));
        assertEquals(200 - damage, dragon.getHealth());
    }

    @ParameterizedTest
    @CsvSource({"1.65, 8", "3.65, 3"})
    void meleeFromBelowCanReportTheOuterPickBox(double clickX, float damage) {
        dragon.setPhase(DragonPhase.SITTING_FLAMING);
        var hit = meleeHit(3.5, 1, false);
        Player player = (Player) hit.getDamager();
        Vector3 eyes = new Vector3(2.355, 126.62, 3.5);
        when(player.getEyePosition()).thenReturn(eyes);
        when(player.getDirectionVector()).thenReturn(dragon.add(0, 2, 6).subtract(eyes).normalize());
        hit.setHitPosition(new Vector3(clickX, 127.9, 4.636));
        assertTrue(dragon.attack(hit));
        assertEquals(200 - damage, dragon.getHealth());
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 90, -90, -180, 179})
    void dragonModelFacesForwardOnSpawnAndMovement(int yaw) {
        dragon.setBothYaw(yaw);
        var spawn = (AddEntityPacket) dragon.createAddEntityPacket();
        assertEquals(0, DragonFlight.wrapDegrees(spawn.yaw - yaw - 180));
        assertEquals(spawn.yaw, spawn.headYaw);
        assertEquals(spawn.yaw, spawn.bodyYaw);

        Player legacy = mock(Player.class);
        legacy.protocol = ProtocolInfo.v1_16_0;
        Player current = mock(Player.class);
        current.protocol = ProtocolInfo.CURRENT_PROTOCOL;
        dragon.getViewers().put(1, legacy);
        dragon.getViewers().put(2, current);
        doCallRealMethod().when(level).addEntityMovement(same(dragon), anyDouble(), anyDouble(), anyDouble(),
                anyDouble(), anyDouble(), anyDouble());
        dragon.lastYaw = dragon.lastHeadYaw = DragonFlight.wrapDegrees(yaw + 180);
        dragon.updateMovement();
        verify(legacy).dataPacket(argThat(packet -> packet instanceof MoveEntityAbsolutePacket move
                && move.yaw == spawn.yaw && move.headYaw == spawn.headYaw));
        int rotations = MoveEntityDeltaPacket.FLAG_HAS_YAW | MoveEntityDeltaPacket.FLAG_HAS_HEAD_YAW;
        verify(current).dataPacket(argThat(packet -> packet instanceof MoveEntityDeltaPacket move
                && (move.flags & rotations) == rotations && move.yawDelta == spawn.yaw && move.headYawDelta == spawn.headYaw));

        clearInvocations(current);
        dragon.z++;
        dragon.updateMovement();
        verify(current).dataPacket(argThat(packet -> packet instanceof MoveEntityDeltaPacket move
                && (move.flags & rotations) == 0));
        assertEquals(yaw, dragon.yaw);
        assertEquals(yaw, dragon.headYaw);
    }

    @Test
    void landingTurnBrakesBackwardsMomentumAndReachesThePortal() {
        EntityEnderDragon flying = hoveringDragon();
        flying.setPhase(DragonPhase.LANDING);
        flying.z = -19.5;
        flying.setBothYaw(160);
        flying.motionZ = -1;
        Vector3 portal = new Vector3(.5, 68, .5);
        flying.y = 82;
        for (int tick = 0; tick < 120 && flying.distanceSquared(portal) >= 1; tick++) {
            Vector3 previous = flying.getPosition();
            double yaw = flying.yaw;
            flying.updateMove(1);
            assertTrue(flying.subtract(previous).dot(flying.getDirectionVector()) >= -1.0E-6, "tick " + tick);
            assertTrue(Math.abs(DragonFlight.wrapDegrees(flying.yaw - yaw)) <= 25, "tick " + tick);
        }
        assertTrue(flying.distanceSquared(portal) < 1);
    }

    @Test
    void finalDescentFacesThePortalAndKeepsHeadingWhenDirectlyAboveIt() {
        EntityEnderDragon flying = hoveringDragon();
        flying.setPhase(DragonPhase.LANDING);
        flying.z = 6.5;
        flying.y = 74;
        flying.updateMove(1);
        assertTrue(flying.getDirectionVector().dot(flying.getMotion()) > 0);
        assertTrue(Math.abs(flying.yaw) <= 25);
        double yaw = flying.yaw;
        flying.x = .5;
        flying.z = .5;
        flying.updateMove(1);
        assertEquals(yaw, flying.yaw);
        assertEquals(0, flying.motionZ);
        assertTrue(flying.motionY < 0);
    }

    @Test
    void strafeCannotGenerateReverseThrustAtPointBlankRange() {
        dragon.setPhase(DragonPhase.STRAFE_PLAYER);
        var step = new DragonFlight().steer(dragon, dragon.add(0, 0, -0.25));
        dragon.setBothYaw(step.yaw());
        assertTrue(step.motion().dot(dragon.getDirectionVector()) >= 0);
    }

    @Test
    void standaloneDragonFacesItsNewFlightDirection() {
        when(MockServer.get().getMobAiEnabled()).thenReturn(true);
        Player target = mock(Player.class);
        when(target.isAlive()).thenReturn(true);
        when(target.canBeFollowed()).thenReturn(true);
        target.x = dragon.x;
        target.y = dragon.y;
        target.z = dragon.z - 25;
        dragon.setTarget(target);
        dragon.updateMove(1);
        assertTrue(dragon.motionZ < 0);
        assertTrue(dragon.getDirectionVector().dot(dragon.getMotion()) > 0);
    }

    @Test
    void restoredDragonTurnsHeadWithBodyInFlightAndWhileSitting() {
        when(MockServer.get().getMobAiEnabled()).thenReturn(true);
        dragon.setBothYaw(45);
        dragon.saveNBT();
        EntityEnderDragon restored = spy(new EntityEnderDragon(chunk, dragon.namedTag.clone()));
        doReturn(true).when(restored).entityBaseTick(anyInt());
        EnderDragonFight fight = mock(EnderDragonFight.class);
        when(fight.isArenaReady()).thenReturn(true);
        restored.setFight(fight);
        restored.onUpdate(1);
        assertNotEquals(45, restored.yaw);
        assertEquals(restored.yaw, restored.headYaw);

        Player target = mock(Player.class);
        target.level = level;
        when(target.isAlive()).thenReturn(true);
        when(target.isSurvival()).thenReturn(true);
        when(level.getPlayers()).thenReturn(Map.of(1L, target));
        target.x = restored.x + 5;
        target.z = restored.z;
        target.y = restored.y;
        restored.setPhase(DragonPhase.SITTING_SCANNING);
        restored.onUpdate(2);
        assertEquals(-90, restored.headYaw);
        target.x = restored.x - 5;
        restored.setPhase(DragonPhase.SITTING_ATTACKING);
        restored.onUpdate(3);
        assertEquals(90, restored.headYaw);
    }

    @ParameterizedTest
    @EnumSource(value = DragonPhase.class, names = {"SITTING_SCANNING", "SITTING_ATTACKING", "SITTING_FLAMING"})
    void perchedDragonIgnitesAndDeflectsArrowsAndTridents(DragonPhase phase) {
        dragon.setPhase(phase);
        Player shooter = mock(Player.class);
        when(shooter.getLevel()).thenReturn(level);
        when(shooter.getBoundingBox()).thenReturn(dragon.getBoundingBox());
        var start = new Vector3(.5, 130, 10);
        var velocity = new Vector3(0, 0, -2);
        EntityArrow arrow = new EntityArrow(chunk, Entity.getDefaultNBT(start, velocity), shooter);
        EntityThrownTrident trident = new EntityThrownTrident(chunk, Entity.getDefaultNBT(start, velocity), shooter);

        arrow.onCollideWithEntity(dragon);
        trident.onCollideWithEntity(dragon);

        assertEquals(200, dragon.getHealth());
        assertFalse(arrow.isClosed());
        assertTrue(arrow.isOnFire());
        assertTrue(arrow.motionZ > 0);
        assertFalse(trident.isClosed());
        assertTrue(trident.isOnFire());
        assertTrue(trident.motionZ > 0);
        assertTrue(dragon.attack(meleeHit(10, -1, false)));
    }

    @ParameterizedTest
    @CsvSource({"10,0.5,3", "0.5,10,8", "0.5,-9,3"})
    void arrowImpactDistinguishesFlankHeadAndRear(double x, double z, float damage) {
        Player shooter = mock(Player.class);
        when(shooter.getLevel()).thenReturn(level);
        when(shooter.getBoundingBox()).thenReturn(dragon.getBoundingBox());
        EntityEnderDragon victim = spy(dragon);
        doReturn(Map.of(victim.getId(), victim)).when(level).getChunkEntities(0, 0, false);
        Vector3 start = new Vector3(x, 130, z);
        Vector3 motion = new Vector3(0.5 - x, 0, 0.5 - z).normalize().multiply(2);
        EntityArrow arrow = spy(new EntityArrow(chunk, Entity.getDefaultNBT(start, motion).putDouble("damage", 4), shooter));
        doReturn(true).when(arrow).entityBaseTick(anyInt());
        doReturn(false).when(arrow).isInsideOfWater();
        arrow.onUpdate(1);
        var hit = ArgumentCaptor.forClass(EntityDamageByChildEntityEvent.class);
        verify(victim).attack(hit.capture());
        Vector3 point = hit.getValue().getHitPosition();
        assertNotNull(point);
        assertTrue(point.distanceSquared(start) < 4);
        assertEquals(200 - damage, victim.getHealth());
    }

    @ParameterizedTest
    @ValueSource(doubles = {4.5, 15.5, -0.5})
    void arrowHitsTheHeadEvenWhenItExtendsIntoAnotherChunk(double z) {
        dragon.setPosition(new Vector3(8.5, 128, z));
        when(level.getChunkEntities(0, dragon.getChunkZ(), false)).thenReturn(Map.of(dragon.getId(), dragon));
        Player shooter = mock(Player.class);
        when(shooter.getLevel()).thenReturn(level);
        when(shooter.getBoundingBox()).thenReturn(dragon.getBoundingBox());
        var nbt = Entity.getDefaultNBT(new Vector3(8.5, 130, z + 9.5), new Vector3(0, 0, -2)).putDouble("damage", 4);
        EntityArrow arrow = spy(new EntityArrow(chunk, nbt, shooter));
        doReturn(true).when(arrow).entityBaseTick(anyInt());
        doReturn(false).when(arrow).isInsideOfWater();

        arrow.onUpdate(1);

        assertTrue(arrow.isClosed());
        assertEquals(192, dragon.getHealth());
        verify(level, never()).getChunkEntities(anyInt(), anyInt(), eq(true));
    }

    @Test
    void spawnListenerCanSaveRestoredPhaseBeforeConstructorReturns() {
        var plugins = MockServer.get().getPluginManager();
        dragon.setPhase(DragonPhase.SITTING_SCANNING);
        dragon.setHealth(76);
        dragon.saveNBT();
        doAnswer(call -> {
            EntitySpawnEvent event = call.getArgument(0);
            event.getEntity().saveNBT();
            assertEquals(DragonPhase.SITTING_SCANNING.getId(), event.getEntity().namedTag.getInt("DragonPhase"));
            return null;
        }).doNothing().when(plugins).callEvent(isA(EntitySpawnEvent.class));
        EntityEnderDragon loaded = new EntityEnderDragon(chunk, dragon.namedTag.clone());
        assertEquals(DragonPhase.SITTING_SCANNING, loaded.getPhase());
        assertEquals(76, loaded.getHealth());
    }

    @Test
    void settledZeroHealthSnapshotDoesNotFireDeathAgain() {
        var snapshot = Entity.getDefaultNBT(dragon).putFloat("Health", 0)
                .putInt("DragonPhase", DragonPhase.DYING.getId()).putInt("DragonDeathTime", 200);
        var loaded = new EntityEnderDragon(chunk, snapshot);
        assertTrue(loaded.isClosed());
        verify(MockServer.get().getPluginManager(), never()).callEvent(
                argThat(event -> event instanceof EntityDeathEvent death && death.getEntity() == loaded));
    }

    @ParameterizedTest
    @CsvSource({"false, false", "true, true"})
    void disabledFlightStopsAttacksButAllowsDeath(boolean ai, boolean immobile) {
        when(MockServer.get().getMobAiEnabled()).thenReturn(ai);
        EntityEnderDragon flying = spy(dragon);
        doReturn(true).when(flying).entityBaseTick(anyInt());
        EnderDragonFight fight = mock(EnderDragonFight.class);
        when(fight.isArenaReady()).thenReturn(true);
        flying.setFight(fight);
        flying.setImmobile(immobile);
        Vector3 start = flying.getPosition();
        assertTrue(flying.onUpdate(1));
        assertEquals(0, flying.distanceSquared(start));
        verify(level, never()).getNearbyEntities(any(), eq(flying));
        Player attacker = mock(Player.class);
        when(attacker.isSurvival()).thenReturn(true);
        var crystal = mock(EntityEndCrystal.class);
        flying.onCrystalDestroyed(crystal, new EntityDamageByEntityEvent(attacker, crystal,
                EntityDamageEvent.DamageCause.ENTITY_ATTACK, 1));
        assertEquals(DragonPhase.HOLDING_PATTERN, flying.getPhase());
        flying.setHealth(0);
        for (int tick = 2; tick <= 201; tick++) {
            flying.onUpdate(tick);
        }
        verify(fight).onDragonKilled(flying);
    }

    @Test
    void lethalHitAtOneHealthSucceedsOnlyOnce() {
        Player player = mock(Player.class);
        when(player.getLevel()).thenReturn(level);
        when(player.getBoundingBox()).thenReturn(dragon.getBoundingBox());
        dragon.setHealth(1);
        var hit = new EntityDamageByEntityEvent(player, dragon, EntityDamageEvent.DamageCause.ENTITY_ATTACK, 8);
        assertTrue(dragon.attack(hit));
        assertEquals(DragonPhase.DYING, dragon.getPhase());
        assertFalse(dragon.attack(hit));
    }

    @Test
    void sittingDeathPaysFirstKillExperienceAcrossTwoHundredTicks() {
        EnderDragonFight fight = mock(EnderDragonFight.class);
        when(fight.isArenaReady()).thenReturn(true);
        dragon.setFight(fight);
        dragon.setPhase(DragonPhase.SITTING_SCANNING);
        dragon.setHealth(0);
        assertEquals(1, dragon.getHealth());
        for (int tick = 1; tick < 200; tick++) {
            assertTrue(dragon.onUpdate(tick));
        }
        assertFalse(dragon.onUpdate(200));
        assertTrue(dragon.isClosed());
        verify(level, times(10)).dropExpOrb(dragon, 960);
        verify(level).dropExpOrb(dragon, 2400);
    }

    @Test
    void fightDragonFollowsItsRouteAndStopsWhenHovering() {
        when(MockServer.get().getMobAiEnabled()).thenReturn(true);
        EntityEnderDragon flying = spy(dragon);
        doReturn(true).when(flying).entityBaseTick(anyInt());
        EnderDragonFight fight = mock(EnderDragonFight.class);
        when(fight.isArenaReady()).thenReturn(true);
        flying.setFight(fight);
        flying.onUpdate(1);
        assertTrue(flying.getMotion().lengthSquared() > 0);
        assertTrue(flying.motionY < 0);
        verify(level, times(24)).getHighestBlockAt(anyInt(), anyInt());

        flying.setPhase(DragonPhase.HOVER);
        flying.onUpdate(2);
        assertEquals(0, flying.getMotion().lengthSquared());
        flying.setPhase(DragonPhase.LANDING_APPROACH);
        flying.onUpdate(3);
        assertTrue(flying.getMotion().lengthSquared() > 0);
        verify(level, times(24)).getHighestBlockAt(anyInt(), anyInt());
    }

    @Test
    void wingPushStaysFiniteNearTheDragonsCenter() {
        EntityEnderDragon flying = hoveringDragon();
        EntityLiving victim = mock(EntityLiving.class);
        victim.x = flying.x + 0.01;
        victim.z = flying.z;
        when(victim.isAlive()).thenReturn(true);
        when(victim.getBoundingBox()).thenReturn(new SimpleAxisAlignedBB(.2, 128, .2, .8, 130, .8));
        when(level.getNearbyEntities(any(), eq(flying))).thenReturn(new Entity[]{victim});

        flying.onUpdate(1);

        var motion = ArgumentCaptor.forClass(Vector3.class);
        verify(victim).setMotion(motion.capture());
        assertEquals(0.4, motion.getValue().x, 0.00001);
        assertEquals(0.2, motion.getValue().y, 0.00001);
    }

    @ParameterizedTest
    @CsvSource({"0,0,0", "1,6,3.5", "2,10,5", "3,15,7.5"})
    void contactDamageScalesWithPlayerDifficulty(int difficulty, float headDamage, float wingDamage) {
        EntityEnderDragon flying = hoveringDragon();
        when(MockServer.get().getDifficulty()).thenReturn(difficulty);
        Player head = fightPlayer(0, 2);
        Player wing = fightPlayer(5, 0);
        when(head.getBoundingBox()).thenReturn(new SimpleAxisAlignedBB(0, 130, 6, 1, 132, 7));
        when(wing.getBoundingBox()).thenReturn(new SimpleAxisAlignedBB(5, 128, 0, 6, 130, 1));
        when(level.getNearbyEntities(any(), eq(flying))).thenReturn(new Entity[]{head, wing});
        try {
            flying.onUpdate(1);
            if (difficulty == 0) {
                verify(head, never()).attack(any(EntityDamageEvent.class));
                verify(wing, never()).attack(any(EntityDamageEvent.class));
            } else {
                verify(head).attack(argThat((EntityDamageEvent e) -> e.getDamage() == headDamage));
                verify(wing).attack(argThat((EntityDamageEvent e) -> e.getDamage() == wingDamage));
            }
        } finally {
            when(MockServer.get().getDifficulty()).thenReturn(2);
        }
    }

    @Test
    void perchedWingsPushWithoutDealingContactDamage() {
        EntityEnderDragon flying = hoveringDragon();
        flying.setPhase(DragonPhase.SITTING_SCANNING);
        EntityLiving victim = mock(EntityLiving.class);
        victim.x = 5;
        when(victim.isAlive()).thenReturn(true);
        when(victim.getBoundingBox()).thenReturn(new SimpleAxisAlignedBB(4, 128, 0, 5, 130, 1));
        when(level.getNearbyEntities(any(), eq(flying))).thenReturn(new Entity[]{victim});

        flying.onUpdate(1);

        verify(victim).setMotion(argThat(motion -> motion.x > 0 && motion.y > 0));
        verify(victim, never()).attack(any(EntityDamageEvent.class));
    }

    @ParameterizedTest
    @EnumSource(value = DragonPhase.class, names = {"SITTING_SCANNING", "SITTING_ATTACKING", "SITTING_FLAMING"})
    void playerCanApproachThePodiumUnderPerchedWings(DragonPhase phase) {
        EntityEnderDragon perched = hoveringDragon();
        perched.setPhase(phase);
        Player player = nearbyPlayer(perched);
        when(level.getPlayers()).thenReturn(Map.of(1L, player));

        for (int tick = 1; tick <= 8; tick++) {
            player.setPosition(perched.add(7 - tick * 0.5, -3, 0));
            perched.onUpdate(tick);
        }

        verify(player, never()).dataPacket(isA(SetEntityMotionPacket.class));
        assertEquals(0, player.getMotion().lengthSquared());
        assertEquals(20, player.getHealth());
    }

    @Test
    void flyingWingOnlySendsOneImpulseWithTheHit() {
        EntityEnderDragon flying = hoveringDragon();
        Player player = nearbyPlayer(flying);
        player.setPosition(flying.add(5, 0, 0));

        for (int tick = 1; tick <= 10; tick++) {
            flying.onUpdate(tick);
        }

        assertEquals(15, player.getHealth());
        var motion = ArgumentCaptor.forClass(SetEntityMotionPacket.class);
        verify(player).dataPacket(motion.capture());
        assertEquals(0.7, motion.getValue().motionX, 0.00001);
    }

    @Test
    void blockingAWingHitPreventsTheMotionPacket() {
        EntityEnderDragon flying = hoveringDragon();
        Player player = nearbyPlayer(flying);
        player.setPosition(flying.add(5, 0, 0));
        doReturn(new Vector3(-1, 0, 0)).when(player).getDirectionVector();
        PlayerOffhandInventory offhand = mock(PlayerOffhandInventory.class);
        when(offhand.getItem(0)).thenReturn(new ItemShield());
        doReturn(offhand).when(player).getOffhandInventory();
        player.setBlocking(true);
        ServerScheduler previous = MockServer.get().getScheduler();
        when(MockServer.get().getScheduler()).thenReturn(mock(ServerScheduler.class));
        try {
            flying.onUpdate(1);
        } finally {
            when(MockServer.get().getScheduler()).thenReturn(previous);
        }

        verify(offhand).setItem(eq(0), isA(ItemShield.class));
        verify(player, never()).dataPacket(isA(SetEntityMotionPacket.class));
        assertEquals(20, player.getHealth());
    }

    @Test
    void perchedHeadStillHitsWhereItOverlapsTheWings() {
        EntityEnderDragon perched = hoveringDragon();
        perched.setPhase(DragonPhase.SITTING_SCANNING);
        Player player = nearbyPlayer(perched);
        player.setPosition(perched.add(0, 2, 6));

        perched.onUpdate(1);

        verify(player).dataPacket(isA(SetEntityMotionPacket.class));
        assertEquals(10, player.getHealth());
    }

    @Test
    void wingContactStartsTwoBlocksBelowTheDragon() {
        EntityEnderDragon flying = hoveringDragon();
        Player player = nearbyPlayer(flying);
        player.setPosition(flying.add(5, -4, 0));
        flying.onUpdate(1);
        verify(player, never()).dataPacket(isA(SetEntityMotionPacket.class));
        assertEquals(20, player.getHealth());

        player.setPosition(flying.add(5, -3, 0));
        flying.onUpdate(2);
        verify(player).dataPacket(isA(SetEntityMotionPacket.class));
        assertEquals(15, player.getHealth());
    }

    @Test
    void hurtDragonPausesContactUntilItRecovers() {
        EntityEnderDragon flying = hoveringDragon();
        doCallRealMethod().when(flying).entityBaseTick(anyInt());
        doReturn(false).when(flying).isInsideOfSolid();
        Player player = nearbyPlayer(flying);
        player.setPosition(flying.add(5, 0, 0));
        assertTrue(flying.attack(meleeHit(10, -1, false)));

        flying.onUpdate(9);
        verify(player, never()).dataPacket(isA(SetEntityMotionPacket.class));
        assertEquals(20, player.getHealth());

        flying.onUpdate(10);
        verify(player).dataPacket(isA(SetEntityMotionPacket.class));
        assertEquals(15, player.getHealth());
    }

    private Player nearbyPlayer(EntityEnderDragon flying) {
        Player player = spy(new Player(mock(SourceInterface.class), 1L, new InetSocketAddress("127.0.0.1", 19132)));
        player.level = level;
        player.chunk = chunk;
        player.spawned = true;
        doReturn(true).when(player).dataPacket(any(DataPacket.class));
        when(level.getNearbyEntities(any(), eq(flying))).thenReturn(new Entity[]{player});
        return player;
    }

    @Test
    void scanningPrefersAnEligibleNearbyPlayerOverOneTooHighAboveThePortal() {
        EntityEnderDragon flying = hoveringDragon();
        flying.setPhase(DragonPhase.SITTING_SCANNING);
        Player high = fightPlayer(0, 11);
        Player nearby = fightPlayer(15, 0);
        when(level.getPlayers()).thenReturn(Map.of(1L, high, 2L, nearby));

        flying.onUpdate(26);

        assertEquals(DragonPhase.SITTING_ATTACKING, flying.getPhase());
        assertEquals(-90, flying.headYaw);
    }

    @Test
    void chargeRequiresLineOfSightFromThePerch() {
        EntityEnderDragon flying = hoveringDragon();
        flying.setPhase(DragonPhase.SITTING_SCANNING);
        Player hidden = fightPlayer(35, 0);
        when(level.getPlayers()).thenReturn(Map.of(1L, hidden));
        doReturn(false).when(flying).hasLineOfSight(hidden);

        flying.onUpdate(100);

        assertEquals(DragonPhase.TAKEOFF, flying.getPhase());
    }

    private Player fightPlayer(double dx, double dy) {
        Player player = mock(Player.class);
        player.level = level;
        player.x = dragon.x + dx;
        player.y = dragon.y + dy;
        player.z = dragon.z;
        when(player.getEyePosition()).thenReturn(new Vector3(player.x, player.y + 1.62, player.z));
        when(player.isAlive()).thenReturn(true);
        when(player.isSurvival()).thenReturn(true);
        return player;
    }

    @Test
    void strafeStopsWhenTargetLeavesTheArena() {
        EntityEnderDragon flying = hoveringDragon();
        flying.x = -60;
        Player target = mock(Player.class);
        target.x = -180;
        target.level = level;
        when(target.isAlive()).thenReturn(true);
        when(target.isSurvival()).thenReturn(true);
        flying.setPhase(DragonPhase.STRAFE_PLAYER);
        flying.setTarget(target);

        flying.onUpdate(1);

        assertEquals(DragonPhase.HOLDING_PATTERN, flying.getPhase());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void wallsSkipMissingAndUngeneratedChunks(boolean missing) {
        EntityEnderDragon flying = hoveringDragon();
        when(chunk.isGenerated()).thenReturn(false);
        if (missing) {
            when(level.getChunkIfLoaded(anyInt(), anyInt())).thenReturn(null);
        }
        flying.onUpdate(1);
        verify(level, never()).getBlockIdAt(anyInt(), anyInt(), anyInt());
    }

    @Test
    void outwardMomentumCannotCarryTheDragonPastTheFlightBoundary() {
        EntityEnderDragon flying = hoveringDragon();
        flying.x = -112;
        flying.motionX = -1;
        flying.setPhase(DragonPhase.DYING);

        flying.onUpdate(1);

        assertEquals(-112, flying.x);
        assertEquals(0, flying.motionX);
        assertEquals(DragonPhase.DYING, flying.getPhase());
    }

    private EntityEnderDragon hoveringDragon() {
        when(MockServer.get().getMobAiEnabled()).thenReturn(true);
        EntityEnderDragon flying = spy(dragon);
        doReturn(true).when(flying).entityBaseTick(anyInt());
        EnderDragonFight fight = mock(EnderDragonFight.class);
        when(fight.isArenaReady()).thenReturn(true);
        flying.setFight(fight);
        flying.setPhase(DragonPhase.HOVER);
        return flying;
    }

    @Test
    void headClearsBothBreakableBlocksWithOneParticleAndPreservesObsidian() {
        EntityEnderDragon flying = hoveringDragon();
        when(level.getBlockIdAt(0, 130, 6)).thenReturn(Block.STONE);
        when(level.getBlockIdAt(0, 130, 7)).thenReturn(Block.STONE);
        when(level.getBlockIdAt(1, 130, 6)).thenReturn(Block.OBSIDIAN);
        when(level.getBlockIdAt(1, 130, 7)).thenReturn(Block.REINFORCED_DEEPSLATE);
        when(level.getBlockIdAt(1, 130, 5)).thenReturn(Block.MOVING_BLOCK);
        when(level.getBlock(0, 130, 6)).thenReturn(Block.get(Block.STONE));
        when(level.setBlock(anyInt(), anyInt(), anyInt(), any(Block.class), eq(false), eq(true))).thenReturn(true);

        flying.onUpdate(1);

        verify(level).setBlock(eq(0), eq(130), eq(6), argThat((Block block) -> block.getId() == Block.AIR), eq(false), eq(true));
        verify(level).setBlock(eq(0), eq(130), eq(7), argThat((Block block) -> block.getId() == Block.AIR), eq(false), eq(true));
        verify(level, never()).setBlock(eq(1), eq(130), eq(6), any(Block.class), anyBoolean(), anyBoolean());
        verify(level, never()).setBlock(eq(1), eq(130), eq(7), any(Block.class), anyBoolean(), anyBoolean());
        verify(level, never()).setBlock(eq(1), eq(130), eq(5), any(Block.class), anyBoolean(), anyBoolean());
        verify(level).addParticle(isA(DestroyBlockParticle.class));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void dragonBreaksAndClosesContainersOnlyWhenGriefingIsAllowed(boolean grief) {
        EntityEnderDragon flying = hoveringDragon();
        level.getGameRules().setGameRule(GameRule.MOB_GRIEFING, grief);
        BlockEntityChest chest = new BlockEntityChest(chunk, new CompoundTag().putInt("y", 130).putInt("z", 7));
        Item diamond = Item.get(Item.DIAMOND);
        chest.getInventory().slots.put(0, diamond);
        when(level.getBlockIdAt(0, 130, 6)).thenReturn(Block.STONE);
        when(level.getBlock(0, 130, 6)).thenReturn(Block.get(Block.STONE));
        when(level.getBlockIdAt(0, 130, 7)).thenReturn(Block.CHEST);
        when(level.getBlockEntity(new BlockVector3(0, 130, 7))).thenReturn(chest);
        when(level.setBlock(anyInt(), anyInt(), anyInt(), any(Block.class), eq(false), eq(true))).thenReturn(true);

        flying.onUpdate(1);

        verify(level, times(grief ? 1 : 0)).dropItem(same(chest), eq(diamond));
        verify(level, times(grief ? 1 : 0)).removeBlockEntity(chest);
        assertEquals(grief, chest.closed);
        assertEquals(grief, chest.getInventory().getContents().isEmpty());
    }

    @Test
    void dragonDropsShulkerBoxWithItsContents() {
        EntityEnderDragon flying = hoveringDragon();
        BlockEntityShulkerBox box = new BlockEntityShulkerBox(chunk, new CompoundTag().putInt("y", 130).putInt("z", 7));
        box.getInventory().slots.put(4, Item.get(Item.DIAMOND));
        Block block = Block.get(Block.SHULKER_BOX, 3, level, 0, 130, 7);
        when(level.getBlockIdAt(0, 130, 7)).thenReturn(Block.SHULKER_BOX);
        when(level.getBlock(0, 130, 7)).thenReturn(block);
        when(level.getBlock(box)).thenReturn(block);
        when(level.getBlockEntity(new BlockVector3(0, 130, 7))).thenReturn(box);
        when(level.getBlockEntity(block)).thenReturn(box);
        when(level.setBlock(anyInt(), anyInt(), anyInt(), any(Block.class), eq(false), eq(true))).thenReturn(true);

        flying.onUpdate(1);

        var drop = ArgumentCaptor.forClass(Item.class);
        verify(level).dropItem(same(box), drop.capture());
        assertEquals(Block.SHULKER_BOX, drop.getValue().getId());
        assertEquals(3, drop.getValue().getDamage());
        var contents = drop.getValue().getNamedTag().getList("Items", CompoundTag.class);
        assertEquals(1, contents.size());
        assertEquals(4, contents.get(0).getByte("Slot"));
        assertEquals(Item.DIAMOND, NBTIO.getItemHelper(contents.get(0)).getId());
        assertTrue(box.closed);
        assertTrue(box.getInventory().isEmpty());
    }

    @Test
    void standaloneBarIsRemovedBeforeTheFightTakesOver() {
        Player viewer = mock(Player.class);
        viewer.protocol = ProtocolInfo.CURRENT_PROTOCOL;
        dragon.sendBossBarShow(viewer);
        dragon.sendBossBarShow(viewer);
        verify(viewer, times(2)).dataPacket(argThat(packet -> packet instanceof BossEventPacket bar
                && bar.type == BossEventPacket.TYPE_SHOW && bar.filteredTitle.equals(bar.title)));
        dragon.setHealth(100);
        verify(viewer).dataPacket(argThat(packet -> packet instanceof BossEventPacket bar
                && bar.type == BossEventPacket.TYPE_HEALTH_PERCENT && bar.healthPercent == 0.5f));
        dragon.setFight(mock(EnderDragonFight.class));
        verify(viewer).dataPacket(argThat(packet -> packet instanceof BossEventPacket bar
                && bar.type == BossEventPacket.TYPE_HIDE));
        dragon.sendBossBarHide(viewer);
        verify(viewer, times(1)).dataPacket(argThat(packet -> packet instanceof BossEventPacket bar
                && bar.type == BossEventPacket.TYPE_HIDE));
    }

    @Test
    void standaloneDragonUsesLocalFlightAndOrdinaryBossRewards() {
        EntityEnderDragon standalone = spy(dragon);
        standalone.x = 10000;
        standalone.z = 10000;
        doReturn(true).when(standalone).entityBaseTick(anyInt());
        standalone.onUpdate(1);
        verify(level, never()).getHighestBlockAt(anyInt(), anyInt());
        Player viewer = mock(Player.class);
        standalone.sendBossBarShow(viewer);
        verify(viewer).dataPacket(argThat(packet -> packet instanceof BossEventPacket bar && bar.type == BossEventPacket.TYPE_SHOW));
        standalone.setHealth(0);
        for (int tick = 2; tick <= 201; tick++) {
            standalone.onUpdate(tick);
        }
        verify(level, times(10)).dropExpOrb(standalone, 40);
        verify(level).dropExpOrb(standalone, 100);
    }

    @Test
    void ignoredDamageReportsFailure() {
        assertFalse(dragon.attack(new EntityDamageEvent(dragon, EntityDamageEvent.DamageCause.MAGIC, 10)));
        var hit = new EntityDamageByEntityEvent(mock(EntityLiving.class), dragon,
                EntityDamageEvent.DamageCause.ENTITY_ATTACK, 10);
        assertFalse(dragon.attack(hit));
        assertEquals(200, dragon.getHealth());
    }

    @Test
    void environmentalDamageIsIgnoredAndKillClosesImmediately() {
        for (var cause : new EntityDamageEvent.DamageCause[]{EntityDamageEvent.DamageCause.VOID,
                EntityDamageEvent.DamageCause.SUFFOCATION, EntityDamageEvent.DamageCause.DROWNING}) {
            assertFalse(dragon.attack(new EntityDamageEvent(dragon, cause, 10)));
        }
        assertEquals(200, dragon.getHealth());
        dragon.kill();
        assertTrue(dragon.isClosed());
        verify(level, never()).dropExpOrb(any(), anyInt());
    }
}
