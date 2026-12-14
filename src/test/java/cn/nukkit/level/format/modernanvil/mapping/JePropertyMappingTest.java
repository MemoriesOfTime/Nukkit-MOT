package cn.nukkit.level.format.modernanvil.mapping;

import cn.nukkit.nbt.tag.CompoundTag;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class JePropertyMappingTest {

    private static CompoundTag states(String key, int value) {
        return new CompoundTag().putByte(key, value);
    }

    @Test
    void stairsFacingUsesBedrockWeirdoOrder() {
        // Bedrock 0 = east, 1 = west, 2 = south, 3 = north.
        assertEquals("east", JePropertyMapping.toJava("minecraft:oak_stairs", states("weirdo_direction", 0)).get("facing"));
        assertEquals("south", JePropertyMapping.toJava("minecraft:oak_stairs", states("weirdo_direction", 2)).get("facing"));

        CompoundTag back = new CompoundTag();
        JePropertyMapping.toBedrock("minecraft:oak_stairs", Map.of("facing", "north"), back);
        assertEquals(3, back.getByte("weirdo_direction"));
    }

    @Test
    void upsideDownBitMapsToHalf() {
        assertEquals("top", JePropertyMapping.toJava("minecraft:oak_slab", states("upside_down_bit", 1)).get("half"));

        CompoundTag back = new CompoundTag();
        JePropertyMapping.toBedrock("minecraft:oak_slab", Map.of("half", "top"), back);
        assertEquals(1, back.getByte("upside_down_bit"));
    }

    @Test
    void doorDirectionMapsToFacing() {
        // Bedrock door direction 0 = east, 1 = south, 2 = west, 3 = north.
        CompoundTag tag = states("direction", 1).putByte("upper_block_bit", 1).putByte("door_hinge_bit", 1);
        Map<String, String> java = JePropertyMapping.toJava("minecraft:oak_door", tag);
        assertEquals("south", java.get("facing"));
        assertEquals("upper", java.get("half"));
        assertEquals("right", java.get("hinge"));

        CompoundTag back = new CompoundTag();
        JePropertyMapping.toBedrock("minecraft:oak_door", java, back);
        assertEquals(1, back.getInt("direction"));
        assertEquals(1, back.getByte("upper_block_bit"));
        assertEquals(1, back.getByte("door_hinge_bit"));
    }

    @Test
    void buttonFacingSplitsIntoFaceAndFacing() {
        // Bedrock 0 = down (ceiling), 4 = west (wall).
        Map<String, String> floor = JePropertyMapping.toJava("minecraft:oak_button", states("facing_direction", 0));
        assertEquals("ceiling", floor.get("face"));

        Map<String, String> wall = JePropertyMapping.toJava("minecraft:oak_button", states("facing_direction", 4));
        assertEquals("wall", wall.get("face"));
        assertEquals("west", wall.get("facing"));

        CompoundTag back = new CompoundTag();
        JePropertyMapping.toBedrock("minecraft:oak_button", wall, back);
        assertEquals(4, back.getInt("facing_direction"));
    }

    @Test
    void unknownBedrockPropertyIsDroppedInsteadOfLeaking() {
        CompoundTag tag = new CompoundTag().putByte("some_future_bit", 1);
        assertTrue(JePropertyMapping.toJava("minecraft:stone", tag).isEmpty());
    }

    @Test
    void wallConnectionShortIsJavaLow() {
        CompoundTag tag = new CompoundTag()
                .putString("wall_connection_type_east", "short")
                .putString("wall_connection_type_west", "tall");
        Map<String, String> java = JePropertyMapping.toJava("minecraft:cobblestone_wall", tag);
        assertEquals("low", java.get("east"));
        assertEquals("tall", java.get("west"));

        CompoundTag back = new CompoundTag();
        JePropertyMapping.toBedrock("minecraft:cobblestone_wall", java, back);
        assertEquals("short", back.getString("wall_connection_type_east"));
    }

    @Test
    void bedrockOnlyLegacyNamesAreRenamed() {
        // Bedrock still calls dirt path "grass_path"; Java Edition renamed it in 1.17.
        assertEquals("minecraft:dirt_path", JePropertyMapping.renameToJava("minecraft:grass_path"));
        assertEquals("minecraft:grass_path", JePropertyMapping.renameToBedrock("minecraft:dirt_path"));
        // Modern Bedrock already uses "short_grass", so that rename must not apply in either direction.
        assertEquals("minecraft:short_grass", JePropertyMapping.renameToJava("minecraft:short_grass"));
        assertEquals("minecraft:short_grass", JePropertyMapping.renameToBedrock("minecraft:short_grass"));
        assertFalse(JePropertyMapping.renameToBedrock("minecraft:stone_bricks").equals("minecraft:stonebrick"));
    }

    @Test
    void legacyJavaNamesAreNormalisedForPre113Upgrades() {
        // 1.13–1.20 worlds use "grass"; we always save with a modern DataVersion.
        assertEquals("minecraft:short_grass", JePropertyMapping.normalizeJavaName("minecraft:grass"));
        assertEquals("minecraft:dirt_path", JePropertyMapping.normalizeJavaName("minecraft:grass_path"));
        assertEquals("minecraft:oak_slab", JePropertyMapping.normalizeJavaName("minecraft:wooden_slab"));
        assertEquals("minecraft:oak_sign", JePropertyMapping.normalizeJavaName("minecraft:sign"));
        assertEquals("minecraft:stone", JePropertyMapping.normalizeJavaName("minecraft:stone"));
    }
}
