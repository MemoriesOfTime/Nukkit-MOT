package cn.nukkit.block;

import cn.nukkit.MockServer;
import cn.nukkit.lang.BaseLang;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.anvil.Anvil;
import cn.nukkit.level.generator.Flat;
import cn.nukkit.level.generator.Generator;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.when;

class BlockRedstoneLampTest {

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
