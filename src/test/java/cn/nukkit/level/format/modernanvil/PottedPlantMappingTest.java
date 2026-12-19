package cn.nukkit.level.format.modernanvil;

import cn.nukkit.MockServer;
import cn.nukkit.block.BlockID;
import cn.nukkit.level.format.modernanvil.mapping.JeBlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The Java {@code potted_*} → Bedrock item table: every 26.4 potted block must round trip through
 * the Bedrock legacy id pair the chunk codec stores in the FlowerPot block entity.
 * <p>
 * Java {@code potted_*} 到 Bedrock 物品的对照表：26.4 的每个盆内植物都必须能经由区块编解码写入
 * FlowerPot 方块实体的 Bedrock 旧 ID 对往返。
 */
class PottedPlantMappingTest {

    private static final Set<String> POTTED = pottedNames();

    @BeforeAll
    static void initServer() {
        // RuntimeItems must be initialized before the mapping tables can be built.
        MockServer.init();
    }

    @Test
    void everyPottedBlockRoundTripsThroughTheBedrockItem() {
        assertEquals(39, POTTED.size(), "26.4 has 39 potted plant blocks");
        Set<Long> keys = new LinkedHashSet<>();
        for (String name : POTTED) {
            assertTrue(PottedPlantMapping.isPotted(name), name);
            String item = PottedPlantMapping.toBedrockItem(name);
            assertNotNull(item, name);
            int[] legacy = PottedPlantMapping.toLegacyItem(item);
            assertNotNull(legacy, item);
            keys.add(((long) legacy[0] << 32) | (legacy[1] & 0xFFFFFFFFL));
            JeBlockState state = PottedPlantMapping.toJavaState(legacy[0], legacy[1]);
            assertNotNull(state, name);
            assertEquals(name, state.getName(), "legacy key of " + item + " must map back to " + name);
        }
        assertEquals(39, keys.size(), "the 39 legacy keys must be unique");
    }

    @Test
    void renamedPlantsUseBedrockSpelling() {
        assertEquals("minecraft:deadbush", PottedPlantMapping.toBedrockItem("minecraft:potted_dead_bush"));
        assertEquals("minecraft:azalea", PottedPlantMapping.toBedrockItem("minecraft:potted_azalea_bush"));
        assertEquals("minecraft:flowering_azalea",
                PottedPlantMapping.toBedrockItem("minecraft:potted_flowering_azalea_bush"));
    }

    @Test
    void nonPottedNamesHaveNoItem() {
        assertFalse(PottedPlantMapping.isPotted("minecraft:flower_pot"));
        assertNull(PottedPlantMapping.toBedrockItem("minecraft:flower_pot"));
        assertNull(PottedPlantMapping.toBedrockItem("minecraft:oak_sapling"));
    }

    @Test
    void emptyPotAndUnmappedPlantsReturnNoState() {
        assertNull(PottedPlantMapping.toJavaState(0, 0), "an empty pot is not a potted_* block");
        assertNull(PottedPlantMapping.toJavaState(BlockID.TALL_GRASS, 3));
    }

    private static Set<String> pottedNames() {
        Set<String> names = new LinkedHashSet<>();
        try (InputStream in = PottedPlantMappingTest.class.getResourceAsStream("/modernanvil/je_26_4_blocks.txt")) {
            assertNotNull(in, "resource modernanvil/je_26_4_blocks.txt");
            BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            String line;
            while ((line = reader.readLine()) != null) {
                if (PottedPlantMapping.isPotted(line)) {
                    names.add(line);
                }
            }
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        return names;
    }
}
