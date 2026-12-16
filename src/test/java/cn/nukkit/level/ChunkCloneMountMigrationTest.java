package cn.nukkit.level;

import cn.nukkit.Player;
import cn.nukkit.blockentity.BlockEntity;
import cn.nukkit.entity.Entity;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunk;
import cn.nukkit.level.persistence.PersistentDataContainer;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.utils.collection.nb.Long2ObjectNonBlockingMap;
import org.junit.jupiter.api.Test;

import java.util.List;

import static cn.nukkit.level.ChunkLifecycleFixture.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 光照副本挂载迁移必须保留实体与方块实体，且不得让新旧区块共享可变容器。
 * <p>
 * Mounting a light copy must keep its entities and block entities, and the old and new chunk
 * must not share mutable containers.
 */
class ChunkCloneMountMigrationTest {

    @Test
    void replacingAPopulatedChunkKeepsEntitiesUniqueToTheReplacement() throws Exception {
        LevelDBChunk old = chunk();
        LevelDBChunk replacement = chunk();
        Entity added = entity(7L);
        BlockEntity chest = tile(99L);
        replacement.addEntity(added);
        replacement.addBlockEntity(chest);

        mountingLevel(old).setChunk(CHUNK_X, CHUNK_Z, replacement, false);

        assertSame(added, replacement.getEntities().get(7L));
        assertSame(chest, replacement.getBlockEntities().get(99L));
        assertSame(chest, replacement.getTile(1, 64, 1));
    }

    @Test
    void mountingTheLitCopyMigratesEntitiesAndBlockEntitiesWithoutSharingMaps() throws Exception {
        LevelDBChunk source = chunk();
        Entity entity = entity(7L);
        BlockEntity tile = tile(99L);
        source.addEntity(entity);
        source.addBlockEntity(tile);
        Long2ObjectNonBlockingMap<CompoundTag> unknownTiles = new Long2ObjectNonBlockingMap<>();
        unknownTiles.put(999L, new CompoundTag().putString("id", "Chest"));
        set(source, "unknownTiles", unknownTiles);
        Level level = mountingLevel(source);

        BaseFullChunk snapshot = source.clone();
        snapshot.setLightPopulated();
        BaseFullChunk mounted = snapshot.clone();
        mounted.detachRuntimeContainers();

        level.setChunk(CHUNK_X, CHUNK_Z, mounted, false);

        assertSame(entity, mounted.getEntities().get(7L));
        assertSame(tile, mounted.getBlockEntities().get(99L));
        assertEquals(List.of(tile), mounted.getBlockEntitiesOfSection(4));
        assertEquals(1, mounted.getUnknownTiles().size());

        assertTrue(source.getEntities().isEmpty());
        assertTrue(source.getBlockEntities().isEmpty());
        assertNotSame(get(source, "entities"), get(mounted, "entities"));
        assertNotSame(source.getBlockEntities(), mounted.getBlockEntities());
        assertNotSame(get(source, "tileList"), get(mounted, "tileList"));
        assertNotSame(get(source, "unknownTiles"), get(mounted, "unknownTiles"));

        source.addEntity(entity(8L));
        assertFalse(mounted.getEntities().containsKey(8L),
                "a later entity added to the old chunk must not leak into the mounted copy");
    }

    @Test
    void playersThatLeaveDuringTheAsyncWindowArePrunedOnMount() throws Exception {
        LevelDBChunk source = chunk();
        Entity walker = entity(7L);
        Player stays = player(21L);
        Player leaves = player(22L);
        source.addEntity(walker);
        source.addEntity(stays);
        source.addEntity(leaves);
        Level level = mountingLevel(source);

        BaseFullChunk snapshot = source.clone();
        snapshot.setLightPopulated();
        BaseFullChunk mounted = snapshot.clone();
        mounted.detachRuntimeContainers();
        source.removeEntity(leaves);

        level.setChunk(CHUNK_X, CHUNK_Z, mounted, false);

        assertSame(walker, mounted.getEntities().get(7L));
        assertSame(stays, mounted.getEntities().get(21L));
        assertFalse(mounted.getEntities().containsKey(22L),
                "a player that left during the async window must not remain in the mounted copy");
    }

    @Test
    void playersThatLeaveAnOtherwiseEmptyChunkArePrunedOnMount() throws Exception {
        LevelDBChunk source = chunk();
        Player only = player(21L);
        source.addEntity(only);
        Level level = mountingLevel(source);

        BaseFullChunk snapshot = source.clone();
        snapshot.setLightPopulated();
        BaseFullChunk mounted = snapshot.clone();
        mounted.detachRuntimeContainers();
        source.removeEntity(only);

        level.setChunk(CHUNK_X, CHUNK_Z, mounted, false);

        assertTrue(mounted.getEntities().isEmpty(),
                "a player that left a chunk with no remaining entities must not survive mounting");
    }

    @Test
    void pdcCarryingBlockEntityMovesWithItsDataInsteadOfCreatingAReplacement() throws Exception {
        LevelDBChunk source = chunk();
        BlockEntity chest = tile(99L);
        PersistentDataContainer container = mock(PersistentDataContainer.class);
        CompoundTag storage = new CompoundTag().putString("marker", "kept");
        when(container.getStorage()).thenReturn(storage);
        when(container.isEmpty()).thenReturn(false);
        when(chest.hasPersistentDataContainer()).thenReturn(true);
        when(chest.getPersistentDataContainer()).thenReturn(container);
        source.addBlockEntity(chest);
        Level level = mountingLevel(source);

        BaseFullChunk mounted = source.clone();
        mounted.detachRuntimeContainers();

        level.setChunk(CHUNK_X, CHUNK_Z, mounted, false);

        assertSame(chest, mounted.getBlockEntities().get(99L));
        assertEquals(1, mounted.getBlockEntities().size(),
                "no PersistentContainer replacement may be created during migration");
        assertSame(mounted, get(chest, "chunk"), "the migrated tile must be owned by the new chunk");
        assertEquals(storage, container.getStorage(), "the persistent data must survive migration");
        assertTrue(source.getBlockEntities().isEmpty());
        verify(chest, never()).close();
    }

    @Test
    void blockEntitiesRemovedDuringTheAsyncWindowArePrunedOnMount() throws Exception {
        LevelDBChunk source = chunk();
        BlockEntity chest = tile(99L);
        source.addBlockEntity(chest);
        Level level = mountingLevel(source);

        BaseFullChunk snapshot = source.clone();
        snapshot.setLightPopulated();
        BaseFullChunk mounted = snapshot.clone();
        mounted.detachRuntimeContainers();
        source.removeBlockEntity(chest);

        level.setChunk(CHUNK_X, CHUNK_Z, mounted, false);

        assertTrue(mounted.getBlockEntities().isEmpty(),
                "a block entity removed during the async window must not survive mounting");
    }

    @Test
    void blockEntitiesCreatedDuringTheAsyncWindowAreMigrated() throws Exception {
        LevelDBChunk source = chunk();
        BlockEntity original = tile(99L);
        source.addBlockEntity(original);
        Level level = mountingLevel(source);

        BaseFullChunk mounted = source.clone();
        mounted.detachRuntimeContainers();
        BlockEntity created = tile(100L);
        source.addBlockEntity(created);

        level.setChunk(CHUNK_X, CHUNK_Z, mounted, false);

        assertSame(original, mounted.getBlockEntities().get(99L));
        assertSame(created, mounted.getBlockEntities().get(100L),
                "a chest created after the light snapshot must survive mounting");
        assertTrue(source.getBlockEntities().isEmpty());
    }
}
