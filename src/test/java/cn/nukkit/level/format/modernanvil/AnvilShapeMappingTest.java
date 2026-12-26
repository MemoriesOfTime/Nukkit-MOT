package cn.nukkit.level.format.modernanvil;

import cn.nukkit.block.BlockID;
import cn.nukkit.level.format.modernanvil.mapping.BlockNeighborhood;
import cn.nukkit.level.format.modernanvil.mapping.JeBlockMapper;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * Java Edition stores shapes that Bedrock leaves to the client; these tests drive the section codec
 * with a neighbourhood backed by the section itself and check both the written palette and the trip
 * back to Bedrock.
 * <p>
 * Java 版把 Bedrock 交给客户端推导的形状写进存档，这里用 section 自身当邻居视图，验证楼梯 shape、
 * 栅栏/铁栏杆连接、栅栏门 in_wall，以及写回 Bedrock 时状态是否还能对上。
 */
class AnvilShapeMappingTest {

    private static ChunkSection section() {
        return new ChunkSection(0, true);
    }

    /** Neighbour view over one section: cells outside it are unknown, as at a chunk border. */
    private static BlockNeighborhood neighborhood(ChunkSection section) {
        return (x, y, z) -> (x < 0 || x > 15 || z < 0 || z > 15)
                ? -1 : section.getFullBlock(x, y & 0x0f, z, 0);
    }

    private static CompoundTag write(ChunkSection section) {
        int[] biomes = new int[ChunkSection.BIOME_CELLS];
        Arrays.fill(biomes, 1);
        return section.toNbt(JeBlockMapper.get(), biomes, neighborhood(section));
    }

    private static ChunkSection read(CompoundTag nbt) {
        return ChunkSection.fromNbt(nbt, JeBlockMapper.get(), true, new int[ChunkSection.BIOME_CELLS]);
    }

    private static ListTag<CompoundTag> palette(CompoundTag nbt) {
        return nbt.getCompound("block_states").getList("palette", CompoundTag.class);
    }

    private static CompoundTag find(ListTag<CompoundTag> palette, String name, String key, String value) {
        for (CompoundTag entry : palette.getAll()) {
            if (!name.equals(entry.getString("id"))) {
                continue;
            }
            CompoundTag properties = entry.getCompound("properties");
            if (key == null || value.equals(properties.getString(key))) {
                return entry;
            }
        }
        return null;
    }

    private static String property(CompoundTag entry, String key) {
        return entry.getCompound("properties").getString(key);
    }

    // ------------------------------------------------------------------
    // stairs
    // ------------------------------------------------------------------

    @Test
    void isolatedStairIsStraight() {
        ChunkSection section = section();
        section.setBlock(1, 0, 1, BlockID.WOODEN_STAIRS, 0); // facing east

        CompoundTag stairs = find(palette(write(section)), "minecraft:oak_stairs", "facing", "east");
        assertEquals("straight", property(stairs, "shape"));
    }

    @Test
    void stairFacingAPerpendicularStairIsOuterCorner() {
        ChunkSection section = section();
        section.setBlock(1, 0, 1, BlockID.WOODEN_STAIRS, 0); // facing east
        section.setBlock(2, 0, 1, BlockID.WOODEN_STAIRS, 3); // facing north, directly in front

        CompoundTag stairs = find(palette(write(section)), "minecraft:oak_stairs", "facing", "east");
        // Vanilla: the stair in front turns north, i.e. counter-clockwise of east → outer_left.
        assertEquals("outer_left", property(stairs, "shape"));
    }

    @Test
    void stairBehindAPerpendicularStairIsInnerCorner() {
        ChunkSection section = section();
        section.setBlock(1, 0, 1, BlockID.WOODEN_STAIRS, 0); // facing east
        section.setBlock(0, 0, 1, BlockID.WOODEN_STAIRS, 3); // facing north, directly behind

        CompoundTag stairs = find(palette(write(section)), "minecraft:oak_stairs", "facing", "east");
        assertEquals("inner_left", property(stairs, "shape"));
    }

    @Test
    void stairsAlongTheSameAxisStayStraight() {
        ChunkSection section = section();
        section.setBlock(1, 0, 1, BlockID.WOODEN_STAIRS, 0); // facing east
        section.setBlock(2, 0, 1, BlockID.WOODEN_STAIRS, 0); // facing east too, not a corner

        CompoundTag stairs = find(palette(write(section)), "minecraft:oak_stairs", "facing", "east");
        assertEquals("straight", property(stairs, "shape"));
    }

    @Test
    void stairShapeSurvivesARoundTrip() {
        ChunkSection section = section();
        section.setBlock(1, 0, 1, BlockID.WOODEN_STAIRS, 0);
        section.setBlock(2, 0, 1, BlockID.WOODEN_STAIRS, 3);

        CompoundTag first = write(section);
        // The written state must map back onto the same Bedrock stair, otherwise the shape would be
        // recomputed from a different block on the next save.
        CompoundTag second = write(read(first));
        assertEquals(first.getCompound("block_states"), second.getCompound("block_states"));
    }

    // ------------------------------------------------------------------
    // fences
    // ------------------------------------------------------------------

    @Test
    void adjacentFencesConnect() {
        ChunkSection section = section();
        section.setBlock(1, 0, 1, BlockID.FENCE);
        section.setBlock(2, 0, 1, BlockID.FENCE);

        ListTag<CompoundTag> palette = palette(write(section));
        CompoundTag western = find(palette, "minecraft:oak_fence", "east", "true");
        assertNotNull(western, "the western fence must connect east");
        assertEquals("false", property(western, "west"));
        assertEquals("false", property(western, "north"));
        assertEquals("false", property(western, "south"));

        CompoundTag eastern = find(palette, "minecraft:oak_fence", "west", "true");
        assertNotNull(eastern, "the eastern fence must connect west");
        assertEquals("false", property(eastern, "east"));
    }

    @Test
    void fenceConnectionsSurviveARoundTrip() {
        ChunkSection section = section();
        section.setBlock(1, 0, 1, BlockID.FENCE);
        section.setBlock(2, 0, 1, BlockID.FENCE);

        CompoundTag first = write(section);
        CompoundTag second = write(read(first));
        assertEquals(first.getCompound("block_states"), second.getCompound("block_states"));
    }

    @Test
    void fenceGateNextToAWallIsInWall() {
        ChunkSection section = section();
        section.setBlock(1, 0, 1, BlockID.FENCE_GATE, 2); // facing north
        section.setBlock(0, 0, 1, BlockID.COBBLESTONE_WALL);

        CompoundTag gate = find(palette(write(section)), "minecraft:oak_fence_gate", null, null);
        assertNotNull(gate);
        assertEquals("true", property(gate, "in_wall"));
    }

    @Test
    void fenceGateAloneIsNotInWall() {
        ChunkSection section = section();
        section.setBlock(1, 0, 1, BlockID.FENCE_GATE, 2);

        CompoundTag gate = find(palette(write(section)), "minecraft:oak_fence_gate", null, null);
        assertEquals("false", property(gate, "in_wall"));
    }

    @Test
    void fenceGateFacingSurvivesARoundTrip() {
        ChunkSection section = section();
        section.setBlock(1, 0, 1, BlockID.FENCE_GATE, 2); // facing north

        int before = section.getFullBlock(1, 0, 1, 0);
        int after = read(write(section)).getFullBlock(1, 0, 1, 0);
        // Bedrock 1.21 spells the gate direction as minecraft:cardinal_direction; a miss here would
        // silently fall back to a different facing.
        assertEquals(before, after);
    }

    // ------------------------------------------------------------------
    // panes / bars
    // ------------------------------------------------------------------

    @Test
    void adjacentPanesConnect() {
        ChunkSection section = section();
        section.setBlock(1, 0, 1, BlockID.GLASS_PANE);
        section.setBlock(2, 0, 1, BlockID.GLASS_PANE);

        assertNotNull(find(palette(write(section)), "minecraft:glass_pane", "east", "true"),
                "the western pane must connect east");
    }

    @Test
    void paneConnectsToAFullBlockButNotToAFenceGate() {
        ChunkSection section = section();
        section.setBlock(1, 0, 1, BlockID.GLASS_PANE);
        section.setBlock(2, 0, 1, BlockID.STONE);
        assertNotNull(find(palette(write(section)), "minecraft:glass_pane", "east", "true"),
                "a pane connects to the full face of stone");

        ChunkSection gateSection = section();
        gateSection.setBlock(1, 0, 1, BlockID.GLASS_PANE);
        gateSection.setBlock(2, 0, 1, BlockID.FENCE_GATE, 2);
        assertNotNull(find(palette(write(gateSection)), "minecraft:glass_pane", "east", "false"),
                "vanilla panes do not attach to fence gates");
    }

    @Test
    void fenceConnectsToAGateAlongItsClosedPlane() {
        ChunkSection section = section();
        section.setBlock(1, 0, 1, BlockID.FENCE);
        section.setBlock(2, 0, 1, BlockID.FENCE_GATE, 2); // facing north

        // A north/south gate joins fences to its east and west, not to its north and south.
        assertNotNull(find(palette(write(section)), "minecraft:oak_fence", "east", "true"));
    }

    @Test
    void paneConnectsToAWall() {
        ChunkSection section = section();
        section.setBlock(1, 0, 1, BlockID.GLASS_PANE);
        section.setBlock(2, 0, 1, BlockID.COBBLESTONE_WALL);

        // Vanilla IronBarsBlock attaches to BlockTags.WALLS even though a wall has no full face.
        assertNotNull(find(palette(write(section)), "minecraft:glass_pane", "east", "true"));
    }

    // ------------------------------------------------------------------
    // states that Bedrock already stores
    // ------------------------------------------------------------------

    @Test
    void wallsKeepTheConnectionsBedrockAlreadyStored() {
        ChunkSection section = section();
        // Bedrock stores wall connections in its own state; nothing is derived from neighbours.
        section.setBlock(1, 0, 1, BlockID.COBBLESTONE_WALL);

        CompoundTag entry = find(palette(write(section)), "minecraft:cobblestone_wall", null, null);
        assertNotNull(entry);
        assertNotNull(property(entry, "north"));
        assertNotNull(property(entry, "up"));
    }

    @Test
    void slabHalvesUseTheNamespacedBedrockState() {
        ChunkSection section = section();
        section.setBlock(1, 0, 1, BlockID.STONE_SLAB, 8); // top half
        section.setBlock(2, 0, 1, BlockID.STONE_SLAB, 0);

        ListTag<CompoundTag> palette = palette(write(section));
        assertNotNull(find(palette, "minecraft:smooth_stone_slab", "type", "top"),
                "Bedrock 1.21 keeps the slab half in minecraft:vertical_half");
        assertNotNull(find(palette, "minecraft:smooth_stone_slab", "type", "bottom"));
    }
}
