package cn.nukkit.block;

import cn.nukkit.GameVersion;
import cn.nukkit.MockServer;
import cn.nukkit.Player;
import cn.nukkit.blockentity.BlockEntity;
import cn.nukkit.blockentity.BlockEntityChest;
import cn.nukkit.lang.BaseLang;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.anvil.Anvil;
import cn.nukkit.level.generator.Flat;
import cn.nukkit.level.generator.Generator;
import cn.nukkit.math.Vector3;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.*;

class BlockRedstoneLampTest {

    @ParameterizedTest
    @CsvSource({"false," + Block.STONE, "false," + Block.DIRT, "false," + Block.REDSTONE_LAMP,
            "false," + Block.AIR, "true," + Block.STONE})
    void trappedChestPowersThroughTheSupportingBlock(boolean paired, int support, @TempDir Path directory) throws IOException {
        var server = MockServer.get();
        when(server.getLanguage()).thenReturn(new BaseLang("eng"));
        Generator.addGenerator(Flat.class, "flat", Generator.TYPE_FLAT);
        String path = directory + "/";
        Anvil.generate(path, "chest", 0, Flat.class);
        Level level = new Level(server, "chest", path, Anvil.class);
        try {
            level.initLevel();
            var chunk = level.getChunk(0, 0, true);
            chunk.setGenerated();
            var chest = placeChest(level, 8, support);
            if (paired) assertTrue(chest.pairWith(placeChest(level, 9, support)));
            var inventory = chest.getInventory();
            Player player = mock(Player.class);
            player.spawned = true;
            player.protocol = GameVersion.V1_26_70.getProtocol();
            when(player.getGameVersion()).thenReturn(GameVersion.V1_26_70);
            when(player.getLevel()).thenReturn(level);
            when(player.getWindowId(any())).thenReturn(2);

            inventory.onOpen(player);
            int expected = support == Block.AIR ? Block.REDSTONE_LAMP : Block.LIT_REDSTONE_LAMP;
            assertEquals(expected, level.getBlockIdAt(8, 64, 8));
            if (support == Block.REDSTONE_LAMP) assertEquals(Block.LIT_REDSTONE_LAMP, level.getBlockIdAt(8, 65, 8));
            if (paired) assertEquals(expected, level.getBlockIdAt(9, 64, 8));
            inventory.onClose(player);
            for (int t = 1; t <= 6; t++) level.doTick(t);
            assertEquals(Block.REDSTONE_LAMP, level.getBlockIdAt(8, 64, 8));
            assertEquals(support, level.getBlockIdAt(8, 65, 8));
            if (paired) assertEquals(Block.REDSTONE_LAMP, level.getBlockIdAt(9, 64, 8));
        } finally {
            level.close();
        }
    }

    private BlockEntityChest placeChest(Level level, int x, int support) {
        var chunk = level.getChunk(0, 0);
        chunk.setBlock(x, 64, 8, Block.REDSTONE_LAMP);
        chunk.setBlock(x, 65, 8, support);
        chunk.setBlock(x, 66, 8, Block.TRAPPED_CHEST);
        return new BlockEntityChest(chunk, BlockEntity.getDefaultCompound(new Vector3(x, 66, 8), BlockEntity.CHEST));
    }

    @ParameterizedTest
    @ValueSource(ints = {Level.BLOCK_UPDATE_NORMAL, Level.BLOCK_UPDATE_REDSTONE})
    void poweringAnExistingLampUpdatesBlockLight(int update, @TempDir Path directory) throws IOException {
        var server = MockServer.get();
        when(server.getLanguage()).thenReturn(new BaseLang("eng"));
        Generator.addGenerator(Flat.class, "flat", Generator.TYPE_FLAT);
        String path = directory + "/";
        Anvil.generate(path, "lamp", 0, Flat.class);
        Level level = new Level(server, "lamp", path, Anvil.class);
        try {
            level.initLevel();
            var chunk = level.getChunk(0, 0, true);
            chunk.setGenerated();
            chunk.setBlock(8, 64, 8, Block.REDSTONE_LAMP);
            chunk.setBlock(8, 63, 8, Block.REDSTONE_BLOCK);
            assertEquals(0, level.getBlockLightAt(8, 64, 8));

            level.getBlock(8, 64, 8).onUpdate(update);
            assertEquals(Block.LIT_REDSTONE_LAMP, level.getBlockIdAt(8, 64, 8));
            level.doTick(1);

            assertEquals(15, level.getBlockLightAt(8, 64, 8));
        } finally {
            level.close();
        }
    }
}
