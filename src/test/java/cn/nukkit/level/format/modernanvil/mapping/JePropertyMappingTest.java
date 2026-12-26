package cn.nukkit.level.format.modernanvil.mapping;

import cn.nukkit.nbt.tag.CompoundTag;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class JePropertyMappingTest {

    private static CompoundTag states(String key, int value) {
        return new CompoundTag().putByte(key, value);
    }

    private static CompoundTag intStates(String key, int value) {
        return new CompoundTag().putInt(key, value);
    }

    @Test
    void wallHeadsFoldOntoTheSingleBedrockBlock() {
        String[][] pairs = {
                {"minecraft:creeper_wall_head", "minecraft:creeper_head"},
                {"minecraft:dragon_wall_head", "minecraft:dragon_head"},
                {"minecraft:piglin_wall_head", "minecraft:piglin_head"},
                {"minecraft:player_wall_head", "minecraft:player_head"},
                {"minecraft:zombie_wall_head", "minecraft:zombie_head"},
                {"minecraft:skeleton_wall_skull", "minecraft:skeleton_skull"},
                {"minecraft:wither_skeleton_wall_skull", "minecraft:wither_skeleton_skull"},
        };
        for (String[] pair : pairs) {
            assertEquals(pair[1], JePropertyMapping.renameToBedrock(pair[0]), pair[0]);
            assertEquals(pair[1], JePropertyMapping.toBedrockName(pair[0], Map.of()), pair[0]);
        }
        // piston_head also ends in "_head" but is a different Bedrock block (arm collision).
        assertEquals("minecraft:piston_arm_collision",
                JePropertyMapping.toBedrockName("minecraft:piston_head", Map.of()));
    }

    @Test
    void wallHeadWritesHorizontalFacingDirectionAsInt() {
        CompoundTag back = new CompoundTag();
        JePropertyMapping.toBedrock("minecraft:player_wall_head",
                Map.of("facing", "west", "powered", "false"), back);
        assertEquals(4, back.getInt("facing_direction"));
        assertFalse(back.contains("powered_bit"));
        assertFalse(back.contains("ground_sign_direction"));

        String[] facings = {"north", "south", "west", "east"};
        for (int fd = 2; fd <= 5; fd++) {
            CompoundTag tag = new CompoundTag();
            JePropertyMapping.toBedrock("minecraft:skeleton_wall_skull",
                    Map.of("facing", facings[fd - 2], "powered", "false"), tag);
            assertEquals(fd, tag.getInt("facing_direction"), facings[fd - 2]);
        }
        // A facing outside the horizontal set must not fall through to a floor head.
        CompoundTag unusual = new CompoundTag();
        JePropertyMapping.toBedrock("minecraft:player_wall_head",
                Map.of("facing", "up", "powered", "false"), unusual);
        assertEquals(2, unusual.getInt("facing_direction"));
    }

    @Test
    void floorHeadWritesUpFacingDirectionAsInt() {
        CompoundTag back = new CompoundTag();
        JePropertyMapping.toBedrock("minecraft:player_head",
                Map.of("rotation", "3", "powered", "false"), back);
        assertEquals(1, back.getInt("facing_direction"));
        assertFalse(back.contains("ground_sign_direction"));
    }

    @Test
    void bedrockHeadFacingDirectionSplitsWallAndFloor() {
        String[] facings = {"north", "south", "west", "east"};
        for (int fd = 2; fd <= 5; fd++) {
            JeBlockState state = JePropertyMapping.toJavaState("minecraft:player_head",
                    intStates("facing_direction", fd));
            assertEquals("minecraft:player_wall_head", state.getName(), "fd " + fd);
            assertEquals(facings[fd - 2], state.getProperty("facing"));
            assertEquals("false", state.getProperty("powered"));
        }

        JeBlockState skull = JePropertyMapping.toJavaState("minecraft:skeleton_skull",
                intStates("facing_direction", 3));
        assertEquals("minecraft:skeleton_wall_skull", skull.getName());
        assertEquals("south", skull.getProperty("facing"));

        for (int fd = 0; fd <= 1; fd++) {
            JeBlockState floor = JePropertyMapping.toJavaState("minecraft:player_head",
                    intStates("facing_direction", fd));
            assertEquals("minecraft:player_head", floor.getName(), "fd " + fd);
            assertEquals("0", floor.getProperty("rotation"));
            assertEquals("false", floor.getProperty("powered"));
            assertNull(floor.getProperty("facing"));
        }

        JeBlockState outOfRange = assertDoesNotThrow(() ->
                JePropertyMapping.toJavaState("minecraft:player_head", intStates("facing_direction", 7)));
        assertEquals("minecraft:player_wall_head", outOfRange.getName());
        assertEquals("east", outOfRange.getProperty("facing"));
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

    @Test
    void snapshotOnlyNamesAreNormalised() {
        // 1.15–1.17 snapshot spellings that no modern block uses.
        // 1.15–1.17 快照使用、现代方块不再使用的旧名。
        assertEquals("minecraft:beehive", JePropertyMapping.normalizeJavaName("minecraft:bee_hive"));
        assertEquals("minecraft:soul_torch", JePropertyMapping.normalizeJavaName("minecraft:soul_fire_torch"));
        assertEquals("minecraft:soul_wall_torch",
                JePropertyMapping.normalizeJavaName("minecraft:soul_fire_wall_torch"));
        assertEquals("minecraft:soul_lantern", JePropertyMapping.normalizeJavaName("minecraft:soul_fire_lantern"));
        assertEquals("minecraft:warped_fungus", JePropertyMapping.normalizeJavaName("minecraft:warped_fungi"));
        assertEquals("minecraft:crimson_fungus", JePropertyMapping.normalizeJavaName("minecraft:crimson_fungi"));
        assertEquals("minecraft:cave_vines", JePropertyMapping.normalizeJavaName("minecraft:cave_vines_head"));
        assertEquals("minecraft:cave_vines_plant", JePropertyMapping.normalizeJavaName("minecraft:cave_vines_body"));
        assertEquals("minecraft:flowering_azalea_leaves",
                JePropertyMapping.normalizeJavaName("minecraft:azalea_leaves_flowers"));
        assertEquals("minecraft:deepslate", JePropertyMapping.normalizeJavaName("minecraft:grimstone"));
        assertEquals("minecraft:cobbled_deepslate_slab",
                JePropertyMapping.normalizeJavaName("minecraft:grimstone_slab"));
        assertEquals("minecraft:deepslate_tiles", JePropertyMapping.normalizeJavaName("minecraft:grimstone_tiles"));
        assertEquals("minecraft:chiseled_deepslate",
                JePropertyMapping.normalizeJavaName("minecraft:chiseled_grimstone"));
        // weathered_copper_block is modern, so the ambiguous copper snapshot names stay untouched.
        // weathered_copper_block 是现代方块名，因此有歧义的铜快照名保持原样。
        assertEquals("minecraft:weathered_copper_block",
                JePropertyMapping.normalizeJavaName("minecraft:weathered_copper_block"));
    }

    @Test
    void tntUnstableMapsToExplodeBit() {
        // Bedrock 1.26.70 keeps TNT only as underwater_tnt with explode_bit.
        assertEquals("minecraft:underwater_tnt", JePropertyMapping.renameToBedrock("minecraft:tnt"));
        assertEquals("true", JePropertyMapping.toJava("minecraft:underwater_tnt",
                states("explode_bit", 1)).get("unstable"));
        assertEquals("false", JePropertyMapping.toJava("minecraft:underwater_tnt",
                states("explode_bit", 0)).get("unstable"));

        CompoundTag back = new CompoundTag();
        JePropertyMapping.toBedrock("minecraft:tnt", Map.of("unstable", "true"), back);
        assertEquals(1, back.getByte("explode_bit"));
    }
}
