package cn.nukkit.entity.passive;

import cn.nukkit.MockServer;
import cn.nukkit.entity.Entity;
import cn.nukkit.level.GameRules;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.DoubleTag;
import cn.nukkit.nbt.tag.FloatTag;
import cn.nukkit.nbt.tag.ListTag;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Collections;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.*;

/**
 * 硫磺立方的桶装生命值、幼年标志与持久化。
 * <p>
 * Bucket health, baby flag and persistence of the sulfur cube.
 */
class EntitySulfurCubeTest {

    @BeforeAll
    static void initServer() {
        MockServer.init();
    }

    @Test
    void bucketHealthSurvivesConstructionAndReload() {
        EntitySulfurCube cube = newCube(nbt().putInt("Size", EntitySulfurCube.SIZE_SMALL).putFloat("Health", 2f));

        assertEquals(4, cube.getMaxHealth());
        assertEquals(2f, cube.getHealth());

        cube.saveNBT();
        EntitySulfurCube reloaded = newCube(cube.namedTag.clone());

        assertEquals(4, reloaded.getMaxHealth());
        assertEquals(2f, reloaded.getHealth());
    }

    @Test
    void newCubesStartAtFullHealth() {
        assertEquals(4f, newCube(nbt().putInt("Size", EntitySulfurCube.SIZE_SMALL)).getHealth());
        assertEquals(8f, newCube(nbt()).getHealth());
    }

    @Test
    void smallCubeSetsBabyFlag() {
        EntitySulfurCube small = newCube(nbt().putInt("Size", EntitySulfurCube.SIZE_SMALL));
        EntitySulfurCube large = newCube(nbt().putInt("Size", EntitySulfurCube.SIZE_LARGE));

        assertTrue(small.getDataFlag(Entity.DATA_FLAGS, Entity.DATA_FLAG_BABY));
        assertFalse(large.getDataFlag(Entity.DATA_FLAGS, Entity.DATA_FLAG_BABY));
    }

    @Test
    void bucketCubeDoesNotDespawn() {
        assertTrue(newCube(nbt().putBoolean("FromBucket", true)).isPersistent());
        assertFalse(newCube(nbt()).isPersistent());
    }

    private static EntitySulfurCube newCube(CompoundTag nbt) {
        FullChunk chunk = mock(FullChunk.class);
        LevelProvider provider = mock(LevelProvider.class);
        Level level = mock(Level.class);
        lenient().when(level.getServer()).thenReturn(MockServer.get());
        lenient().when(level.getMinBlockY()).thenReturn(-64);
        lenient().when(level.getMaxBlockY()).thenReturn(319);
        lenient().when(level.getGameRules()).thenReturn(GameRules.getDefault());
        lenient().when(level.getChunkPlayers(0, 0)).thenReturn(Collections.emptyMap());
        lenient().when(level.getNearbyEntities(any(), any())).thenReturn(new Entity[0]);
        lenient().when(level.getNearbyEntities(any(), any(), anyBoolean(), anyBoolean())).thenReturn(new Entity[0]);
        level.isBeingConverted = true;
        when(chunk.getProvider()).thenReturn(provider);
        when(provider.getLevel()).thenReturn(level);
        return new EntitySulfurCube(chunk, nbt);
    }

    private static CompoundTag nbt() {
        return new CompoundTag()
                .putList(new ListTag<>("Pos")
                        .add(new DoubleTag("", 0.5))
                        .add(new DoubleTag("", 64.0))
                        .add(new DoubleTag("", 0.5)))
                .putList(new ListTag<>("Motion")
                        .add(new DoubleTag("", 0))
                        .add(new DoubleTag("", 0))
                        .add(new DoubleTag("", 0)))
                .putList(new ListTag<>("Rotation")
                        .add(new FloatTag("", 0))
                        .add(new FloatTag("", 0)));
    }
}
