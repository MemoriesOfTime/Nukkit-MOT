package cn.nukkit.entity;

import cn.nukkit.MockServer;
import cn.nukkit.Player;
import cn.nukkit.entity.mob.EntitySkeleton;
import cn.nukkit.entity.mob.EntityStray;
import cn.nukkit.entity.mob.EntityZombie;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.EntityPresenceIndex;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.anvil.Chunk;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.math.AxisAlignedBB;
import cn.nukkit.math.SimpleAxisAlignedBB;
import cn.nukkit.math.Vector3;
import cn.nukkit.nbt.tag.CompoundTag;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class WalkingHostileTargetTest {
    private Level level;
    private int originalInterval;

    @BeforeEach
    void open(@TempDir Path directory) throws Exception {
        level = WalkingHostileTargetProbe.world(directory);
        originalInterval = MockServer.get().entityTargetSearchInterval;
        MockServer.get().entityTargetSearchInterval = 1;
    }

    @AfterEach
    void close() {
        if (level != null) {
            MockServer.get().entityTargetSearchInterval = originalInterval;
            level.getProvider().close();
        }
    }

    @Test
    void nativeTypesInheritThePlayerOnlyPredicate() throws Exception {
        for (Class<?> type : WalkingMobTargets.PLAYER_ONLY) {
            assertSame(BaseEntity.class, type.getMethod("canTarget", Entity.class).getDeclaringClass(), type.getName());
        }
    }

    @Test
    void keepsLastCandidateInLegacyOrderAcrossNegativeChunksAndWithinOneChunk() {
        EntityWalking mob = zombie(-0.5);
        player(70001, -3);
        player(70003, 1);
        player(70007, 2);
        zombie(2);
        AxisAlignedBB box = EntityRanges.createTargetSearchBox(mob);
        Entity[] full = level.getNearbyEntities(box, mob, false);
        Entity[] expected = Arrays.stream(full).filter(Player.class::isInstance).toArray(Entity[]::new);
        assertEquals(3, expected.length);
        assertArrayEquals(expected, WalkingMobTargets.nearby(mob));
        mob.stayTime = 40;
        mob.setRoute(null);
        mob.checkTarget();
        assertSame(expected[2], mob.followTarget);
        assertSame(expected[2], mob.target);
        assertEquals(0, mob.stayTime);
        assertEquals(2, level.getProvider().getLoadedChunks().size(), "cold chunks stay cold");
        assertArrayEquals(full, level.getNearbyEntities(box, mob, false, true),
                "player-only results must never replace a full query");
    }

    @Test
    void skipsOtherMobBoundsEvenOnColdSearch() {
        EntityWalking mob = zombie(0);
        EntityWalking neighbor = zombie(1);
        AxisAlignedBB original = neighbor.boundingBox;
        AxisAlignedBB unvisited = mock(AxisAlignedBB.class);
        neighbor.boundingBox = unvisited;
        try {
            assertEquals(0, WalkingMobTargets.nearby(mob).length);
            verifyNoInteractions(unvisited);
        } finally {
            neighbor.boundingBox = original;
        }
    }

    @Test
    void liveMembershipAndBoundsIgnoreAlreadyWarmFullQuery() {
        EntityWalking mob = zombie(0);
        EntityWalking other = zombie(1);
        Player player = player(70005, 15);
        AxisAlignedBB box = EntityRanges.createTargetSearchBox(mob);
        assertArrayEquals(new Entity[]{other}, level.getNearbyEntities(box, mob, false, true));
        assertEquals(0, WalkingMobTargets.nearby(mob).length);
        move(player, 2);
        assertArrayEquals(new Entity[]{player}, WalkingMobTargets.nearby(mob));
        move(player, 15);
        assertEquals(0, WalkingMobTargets.nearby(mob).length);
        move(player, 3);
        assertArrayEquals(new Entity[]{player}, WalkingMobTargets.nearby(mob));
        chunk(0).removeEntity(player);
        assertEquals(0, WalkingMobTargets.nearby(mob).length);
    }

    @Test
    void rejectedRangedCandidateStillResetsMetadataAndStayTime() {
        Player accepted = player(70006, -2);
        player(70007, 15);
        for (EntityWalking mob : new EntityWalking[]{
                new EntitySkeleton(chunk(0), pos(0)), new EntityStray(chunk(0), pos(0))}) {
            mob.checkTarget();
            assertSame(accepted, mob.followTarget);
            assertEquals(100, mob.stayTime);
            assertEquals(0, mob.getDataPropertyLong(Entity.DATA_TARGET_EID));
        }
    }

    @Test
    void customWalkersAndLevelsRetainTheGenericQuery() {
        EntityWalking neighbor = zombie(2);
        EntityWalking custom = new CustomZombie(chunk(0), pos(0));
        assertArrayEquals(new Entity[]{neighbor}, WalkingMobTargets.nearby(custom));

        EntityWalking nativeMob = zombie(1);
        Level customLevel = mock(CustomLevel.class);
        nativeMob.level = customLevel;
        Entity[] expected = {neighbor};
        when(customLevel.getNearbyEntities(any(), same(nativeMob), eq(false), eq(true))).thenReturn(expected);
        assertSame(expected, WalkingMobTargets.nearby(nativeMob));
        verify(customLevel, never()).getProvider();
    }

    @Test
    void partialIndexScanFallsBackBeforeVisitingAnyCandidate() {
        Player candidate = player(70008, -2);
        EntityWalking mob = zombie(0);
        Level nativeLevel = mock(Level.class);
        LevelProvider provider = mock(LevelProvider.class);
        when(nativeLevel.getProvider()).thenReturn(provider);
        when(provider.getLoadedChunk(Level.chunkHash(-1, 0))).thenReturn(chunk(-1));
        BaseFullChunk changing = mock(BaseFullChunk.class);
        when(provider.getLoadedChunk(Level.chunkHash(0, 0))).thenReturn(changing);
        mob.level = nativeLevel;
        when(nativeLevel.getNearbyEntities(any(), same(mob), eq(false), eq(true))).thenReturn(new Entity[0]);
        when(changing.getEntities()).thenReturn(Map.of(70008L, candidate));
        mob.stayTime = 40;
        mob.checkTarget();
        assertNull(mob.followTarget);
        ChangingMap inFlight = mock(ChangingMap.class);
        when(inFlight.playersInIterationOrder()).thenReturn(null);
        when(changing.getEntities()).thenReturn(inFlight);
        mob.checkTarget();
        assertNull(mob.followTarget);
        verify(nativeLevel, times(2)).getNearbyEntities(any(), same(mob), eq(false), eq(true));
        verify(candidate, never()).canBeFollowed();
    }

    private interface ChangingMap extends Map<Long, Entity>, EntityPresenceIndex {
    }

    private static class CustomZombie extends EntityZombie {
        CustomZombie(FullChunk chunk, CompoundTag nbt) { super(chunk, nbt); }
        @Override public boolean canTarget(Entity entity) { return entity instanceof EntityWalking; }
    }

    private static class CustomLevel extends Level {
        CustomLevel() { super(null, "custom", "custom", null); }
        @Override public Entity[] getNearbyEntities(AxisAlignedBB box, Entity entity, boolean load, boolean ai) {
            return super.getNearbyEntities(box, entity, load);
        }
    }

    private BaseFullChunk chunk(int x) {
        BaseFullChunk chunk = level.getChunkIfLoaded(x, 0);
        if (chunk == null) {
            chunk = Chunk.getEmptyChunk(x, 0);
            level.getProvider().setChunk(x, 0, chunk);
        }
        return chunk;
    }

    private CompoundTag pos(double x) {
        return Entity.getDefaultNBT(new Vector3(x, 64, 3));
    }

    private EntityWalking zombie(double x) {
        return new EntityZombie(chunk((int) Math.floor(x) >> 4), pos(x));
    }

    private Player player(long id, double x) {
        Player player = mock(Player.class);
        when(player.getId()).thenReturn(id);
        when(player.isAlive()).thenReturn(true);
        when(player.canBeFollowed()).thenReturn(true);
        when(player.isSurvival()).thenReturn(true);
        player.spawned = true;
        player.level = level;
        move(player, x);
        chunk((int) Math.floor(x) >> 4).addEntity(player);
        return player;
    }

    private void move(Player player, double x) {
        player.x = x;
        player.y = 64;
        player.z = 3;
        player.boundingBox = new SimpleAxisAlignedBB(x - 0.3, 64, 2.7, x + 0.3, 65.8, 3.3);
    }
}
