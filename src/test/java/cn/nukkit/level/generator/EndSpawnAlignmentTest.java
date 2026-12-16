package cn.nukkit.level.generator;

import cn.nukkit.block.BlockID;
import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.generator.populator.impl.PopulatorEndGateway;
import cn.nukkit.level.generator.populator.impl.PopulatorEndPlatform;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.math.Vector3;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

/**
 * 末地出生点、出生平台与折跃门出口必须与原版对齐。
 * <p>
 * The End spawn point, spawn platform and gateway exit portal must match vanilla.
 */
class EndSpawnAlignmentTest {

    @Test
    void spawnPointIsVanillaEndSpawnAndFreshPerCall() {
        Vector3 spawn = End.spawnPoint();
        assertVanillaSpawn(spawn);

        spawn.x = -1;
        spawn.y = -1;
        spawn.z = -1;

        assertNotSame(spawn, End.spawnPoint());
        assertVanillaSpawn(End.spawnPoint());
        assertVanillaSpawn(new End().getSpawn());
    }

    @Test
    void gatewayExitsAtSpawnPoint() {
        BlockVector3 exit = new PopulatorEndGateway(new End()).getExitPortalPosition();
        assertEquals(100, exit.getX());
        assertEquals(50, exit.getY());
        assertEquals(0, exit.getZ());
    }

    @Test
    void platformWritesObsidianAt48AndClears49To51() {
        Map<Cell, Integer> writes = new HashMap<>();
        ChunkManager level = mock(ChunkManager.class);
        doAnswer(invocation -> {
            writes.put(new Cell(invocation.getArgument(0), invocation.getArgument(1), invocation.getArgument(2)),
                    invocation.getArgument(3));
            return null;
        }).when(level).setBlockAt(anyInt(), anyInt(), anyInt(), anyInt());

        new PopulatorEndPlatform().place(level);

        for (int x = 98; x <= 102; x++) {
            for (int z = -2; z <= 2; z++) {
                assertWrite(writes, x, 48, z, BlockID.OBSIDIAN);
                for (int y = 49; y <= 51; y++) {
                    assertWrite(writes, x, y, z, BlockID.AIR);
                }
            }
        }
        assertEquals(25 * 4, writes.size(), "platform must write exactly 5x5x4 blocks");
        assertTrue(writes.keySet().stream().noneMatch(cell -> cell.y() == 47 || cell.y() == 52),
                "platform must not touch y=47 or y=52");
    }

    private static void assertVanillaSpawn(Vector3 spawn) {
        assertEquals(100d, spawn.getX());
        assertEquals(50d, spawn.getY());
        assertEquals(0d, spawn.getZ());
    }

    private static void assertWrite(Map<Cell, Integer> writes, int x, int y, int z, int expected) {
        Integer id = writes.get(new Cell(x, y, z));
        assertNotNull(id, "no write at " + x + "," + y + "," + z);
        assertEquals(expected, id.intValue(), "block at " + x + "," + y + "," + z);
    }

    private record Cell(int x, int y, int z) {
    }
}
