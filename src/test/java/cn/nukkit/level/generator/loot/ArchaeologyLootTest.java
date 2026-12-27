package cn.nukkit.level.generator.loot;

import cn.nukkit.MockServer;
import cn.nukkit.block.BlockID;
import cn.nukkit.item.Item;
import cn.nukkit.math.NukkitRandom;
import cn.nukkit.nbt.NBTIO;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.HashMap;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ArchaeologyLootTest {
    @BeforeAll
    static void initialize() {
        MockServer.init();
    }

    static Stream<Arguments> tables() {
        return Stream.of(
                Arguments.of("desert_pyramid", Map.of("archer_pottery_sherd", 1, "miner_pottery_sherd", 1,
                        "prize_pottery_sherd", 1, "skull_pottery_sherd", 1, "gunpowder", 1, "tnt", 1,
                        "diamond", 1, "emerald", 1)),
                Arguments.of("desert_well", Map.of("arms_up_pottery_sherd", 2, "brewer_pottery_sherd", 2,
                        "brick", 1, "emerald", 1, "stick", 1, "suspicious_stew", 1)),
                Arguments.of("warm_ocean_ruins", Map.of("snort_pottery_sherd", 1, "angler_pottery_sherd", 1,
                        "shelter_pottery_sherd", 1, "sniffer_egg", 1, "iron_axe", 1, "emerald", 2, "wheat", 2,
                        "wooden_hoe", 2, "coal", 2, "gold_nugget", 2)),
                Arguments.of("cold_ocean_ruins", Map.of("explorer_pottery_sherd", 1, "mourner_pottery_sherd", 1,
                        "plenty_pottery_sherd", 1, "blade_pottery_sherd", 1, "iron_axe", 1, "emerald", 2, "wheat", 2,
                        "wooden_hoe", 2, "coal", 2, "gold_nugget", 2)));
    }

    @ParameterizedTest
    @MethodSource("tables")
    void everyWeightedSlotMatchesBedrockAndSurvivesNbt(String site, Map<String, Integer> weights) {
        ArchaeologyLoot loot = ArchaeologyLoot.byPath("loot_tables/entities/" + site + "_brushable_block.json");
        assertNotNull(loot);
        int total = weights.values().stream().mapToInt(Integer::intValue).sum();
        NukkitRandom random = mock(NukkitRandom.class);
        Map<String, Integer> actual = new HashMap<>();
        for (int slot = 0; slot < total; slot++) {
            when(random.nextBoundedInt(total)).thenReturn(slot);
            Item item = loot.roll(random);
            assertFalse(item.isNull(), "slot " + slot);
            assertEquals(1, item.getCount());
            assertTrue(item.equalsExact(NBTIO.getItemHelper(NBTIO.putItemHelper(item))), item::toString);
            actual.merge(item.getNamespaceId().replace("minecraft:", ""), 1, Integer::sum);
        }
        assertEquals(weights, actual);
        verify(random, times(total)).nextBoundedInt(total);
    }

    @Test
    void desertWellStewPreservesAllSevenAuxValues() {
        NukkitRandom random = mock(NukkitRandom.class);
        when(random.nextBoundedInt(8)).thenReturn(7);
        for (int aux = 0; aux <= 6; aux++) {
            when(random.nextBoundedInt(7)).thenReturn(aux);
            Item item = ArchaeologyLoot.DESERT_WELL.roll(random);
            assertEquals(Item.SUSPICIOUS_STEW, item.getId());
            assertEquals(aux, NBTIO.getItemHelper(NBTIO.putItemHelper(item)).getDamage());
        }
    }

    @Test
    void trailRuinsCommonLootUsesBedrockClayBlocks() {
        NukkitRandom random = mock(NukkitRandom.class);
        when(random.nextBoundedInt(45)).thenReturn(6, 7);
        assertEquals(BlockID.CLAY_BLOCK, TrailRuinsChest.common(random).getId());
        assertEquals(BlockID.CLAY_BLOCK, TrailRuinsChest.common(random).getId());
    }

    @Test
    void warmRuinEggIsPlaceable() {
        NukkitRandom random = mock(NukkitRandom.class);
        when(random.nextBoundedInt(15)).thenReturn(14);
        assertEquals(BlockID.SNIFFER_EGG, ArchaeologyLoot.WARM_OCEAN_RUINS.roll(random).getBlock().getId());
    }
}
