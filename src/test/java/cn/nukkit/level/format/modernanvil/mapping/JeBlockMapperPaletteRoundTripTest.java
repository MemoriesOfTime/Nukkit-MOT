package cn.nukkit.level.format.modernanvil.mapping;

import cn.nukkit.block.Block;
import cn.nukkit.block.BlockID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Full-id round trips through the server block palette: Java state → Bedrock full id → Java state.
 * <p>
 * 通过服务器方块调色板的 full id 往返：Java 状态 → Bedrock full id → Java 状态。
 */
class JeBlockMapperPaletteRoundTripTest {

    private JeBlockMapper mapper;

    @BeforeEach
    void setUp() {
        // Resolved per test, after MockServerExtension installed Server.instance.
        // 每个测试方法内再解析，此时 MockServerExtension 已安装 Server.instance。
        this.mapper = JeBlockMapper.get();
    }

    @Test
    void wallTorchKeepsItsFacing() {
        assertRoundTrip(new JeBlockState("minecraft:wall_torch", Map.of("facing", "east")));
        assertRoundTrip(new JeBlockState("minecraft:wall_torch", Map.of("facing", "north")));
    }

    @Test
    void pillarAxisSurvivesTheStringState() {
        assertRoundTrip(new JeBlockState("minecraft:oak_log", Map.of("axis", "x")));
        assertRoundTrip(new JeBlockState("minecraft:oak_log", Map.of("axis", "z")));
    }

    @Test
    void redstoneWirePowerSurvivesTheLegacyId() {
        // Bedrock derives the connection sides on the client, so the legacy id only carries the
        // signal strength; the side strings are checked at the property-mapping layer instead.
        // Bedrock 客户端自行推导连接方向，legacy id 只携带信号强度；连接字符串在属性映射层测试。
        JeBlockState wire = new JeBlockState("minecraft:redstone_wire", Map.of("power", "15"));
        int fullId = this.mapper.toFullId(wire);
        assertNotEquals(0, fullId);
        JeBlockState back = this.mapper.toJava(fullId);
        assertEquals("minecraft:redstone_wire", back.getName());
        assertEquals("15", back.getProperty("power"));
    }

    @Test
    void comparatorModesAndPowerSurvive() {
        assertRoundTrip(new JeBlockState("minecraft:comparator", Map.of(
                "mode", "subtract", "powered", "true", "facing", "north")));
        assertRoundTrip(new JeBlockState("minecraft:comparator", Map.of(
                "mode", "compare", "powered", "false", "facing", "east")));
    }

    @Test
    void repeaterDelayAndPowerSurviveTheLegacyId() {
        JeBlockState repeater = new JeBlockState("minecraft:repeater", Map.of(
                "powered", "true", "delay", "3", "facing", "north"));
        int fullId = this.mapper.toFullId(repeater);
        assertNotEquals(0, fullId);
        JeBlockState back = this.mapper.toJava(fullId);
        assertEquals("minecraft:repeater", back.getName());
        assertEquals("3", back.getProperty("delay"));
        assertEquals("true", back.getProperty("powered"));
        // The palette state also carries "locked" and picks one of the four directions when the
        // legacy id falls back to the closest state, so only the meta-bearing properties are asserted.
        // 调色板状态还带 "locked"，回退到最近状态时会任选一个方向，因此这里只断言进入 meta 的属性。
    }

    @Test
    void cauldronLevelSurvives() {
        assertRoundTrip(new JeBlockState("minecraft:water_cauldron", Map.of("level", "2")));
        assertRoundTrip(new JeBlockState("minecraft:lava_cauldron", Map.of()));
    }

    @Test
    void campfireAndCandleStatesSurvive() {
        assertRoundTrip(new JeBlockState("minecraft:campfire", Map.of("lit", "false", "facing", "north")));
        assertRoundTrip(new JeBlockState("minecraft:soul_campfire", Map.of("lit", "true", "facing", "south")));
        assertRoundTrip(new JeBlockState("minecraft:candle", Map.of("candles", "4", "lit", "true")));
        assertRoundTrip(new JeBlockState("minecraft:blue_candle", Map.of("candles", "1", "lit", "false")));
    }

    @Test
    void legacySimpleRenamesResolveToTheBedrockSpelling() {
        assertRoundTrip(new JeBlockState("minecraft:beetroots", Map.of("age", "2")));
        assertRoundTrip(new JeBlockState("minecraft:dead_bush", Map.of()));
        assertRoundTrip(new JeBlockState("minecraft:rooted_dirt", Map.of()));
    }

    @Test
    void copperDoubleSlabMapsToTheDedicatedBedrockBlock() {
        JeBlockState doubleSlab = new JeBlockState("minecraft:cut_copper_slab", Map.of("type", "double"));
        assertRoundTrip(doubleSlab);
        assertRoundTrip(new JeBlockState("minecraft:waxed_cut_copper_slab", Map.of("type", "double")));

        int fullId = this.mapper.toFullId(doubleSlab);
        assertNotEquals(0, fullId);
        assertEquals("minecraft:cut_copper_slab", this.mapper.toJava(fullId).getName());
        assertEquals("double", this.mapper.toJava(fullId).getProperty("type"));
    }

    @Test
    void lightBlockLevelIsEncodedInTheBedrockName() {
        JeBlockState light = new JeBlockState("minecraft:light", Map.of("level", "15"));
        assertRoundTrip(light);
        assertEquals("minecraft:light", this.mapper.toJava(this.mapper.toFullId(light)).getName());

        assertRoundTrip(new JeBlockState("minecraft:light", Map.of("level", "0")));
    }

    @Test
    void bareDefaultStatesResolveToTheJavaDefault() {
        // 26.3+ writes only the block name for a default state; the Java defaults must be restored
        // before looking the state up in the Bedrock palette.
        assertDefault("minecraft:oak_stairs", "facing", "north");
        assertDefault("minecraft:oak_stairs", "half", "bottom");
        assertDefault("minecraft:oak_log", "axis", "y");
        assertDefault("minecraft:water", "level", "0");
        assertDefault("minecraft:oak_door", "facing", "north");
        assertDefault("minecraft:oak_fence_gate", "facing", "north");
        assertDefault("minecraft:repeater", "facing", "north");
        assertDefault("minecraft:repeater", "delay", "1");
    }

    @Test
    void collidingStateHashDoesNotPickAnotherBlock() {
        // This state's 32-bit palette hash collides with redstone_wire; the lookup must verify the
        // state it received instead of trusting the hash.
        JeBlockState sensor = new JeBlockState("minecraft:calibrated_sculk_sensor", Map.of(
                "facing", "north", "power", "11", "sculk_sensor_phase", "inactive"));
        int fullId = this.mapper.toFullId(sensor);
        assertNotEquals(0, fullId);
        assertEquals("minecraft:calibrated_sculk_sensor", this.mapper.toJava(fullId).getName());
    }

    @Test
    void defaultStateTableMatchesTwentySixFour() {
        // The table ships with the provider, so a stale copy would silently decode bare 26.3+
        // palette names into the wrong state. These entries only exist in 26.2+ / 26.4 data.
        // 默认状态表随 provider 一起发布，过期副本会把 26.3+ 的裸方块名解码成错误状态；以下条目
        // 只在 26.2+ / 26.4 数据中存在。
        assertEquals(Map.of("axis", "y"), JePropertyMapping.defaultProperties("minecraft:calcite_pillar"));
        assertEquals(Map.of("has_record", "false", "playlist_mode", "false"),
                JePropertyMapping.defaultProperties("minecraft:jukebox"));
        assertEquals(Map.of("attached", "false", "thickness", "tip",
                        "vertical_direction", "up", "waterlogged", "false"),
                JePropertyMapping.defaultProperties("minecraft:icicle"));
        assertEquals(Map.of("axis", "y", "waterlogged", "false"),
                JePropertyMapping.defaultProperties("minecraft:iron_chain"));
        // 26.3 renamed chain to iron_chain; keeping the old row would leave a dead entry behind.
        // 26.3 已把 chain 改名为 iron_chain，保留旧行只会留下无效条目。
        assertTrue(JePropertyMapping.defaultProperties("minecraft:chain").isEmpty());
    }

    @Test
    void ironChainUsesThe26_4Name() {
        JeBlockState state = new JeBlockState("minecraft:iron_chain", Map.of("axis", "y"));
        int fullId = this.mapper.toFullId(state);
        assertNotEquals(0, fullId, "26.4 renamed chain to iron_chain");
        assertEquals("minecraft:iron_chain", this.mapper.toJava(fullId).getName());
        assertEquals("y", this.mapper.toJava(fullId).getProperty("axis"));

        // A 1.21 chunk still spells it "chain"; reading normalises to the 26.4 name.
        assertEquals(fullId, this.mapper.toFullId(new JeBlockState("minecraft:chain", Map.of("axis", "y"))));
    }

    @Test
    void wallHeadsShareOneBedrockBlockAndEncodeFacingInMeta() {
        String[] walls = {
                "minecraft:player_wall_head", "minecraft:skeleton_wall_skull",
                "minecraft:wither_skeleton_wall_skull", "minecraft:zombie_wall_head",
                "minecraft:creeper_wall_head", "minecraft:dragon_wall_head",
                "minecraft:piglin_wall_head",
        };
        int[] ids = {
                BlockID.PLAYER_HEAD, BlockID.SKULL_BLOCK, BlockID.WITHER_SKELETON_SKULL,
                BlockID.ZOMBIE_HEAD, BlockID.CREEPER_HEAD, BlockID.DRAGON_HEAD, BlockID.PIGLIN_HEAD,
        };
        String[] facings = {"north", "south", "west", "east"};
        for (int i = 0; i < walls.length; i++) {
            for (int fd = 2; fd <= 5; fd++) {
                JeBlockState wall = new JeBlockState(walls[i],
                        Map.of("facing", facings[fd - 2], "powered", "false"));
                int fullId = this.mapper.toFullId(wall);
                assertNotEquals(0, fullId, "no Bedrock state for " + wall);
                assertEquals(ids[i], fullId >> Block.DATA_BITS, wall.toString());
                assertEquals(fd, fullId & Block.DATA_MASK, wall.toString());

                JeBlockState back = this.mapper.toJava(fullId);
                assertEquals(walls[i], back.getName(), wall.toString());
                assertEquals(facings[fd - 2], back.getProperty("facing"), wall.toString());
                assertEquals("false", back.getProperty("powered"), wall.toString());
            }

            // 26.3+ writes the bare name for a default state; the wall default is north, fd 2.
            int defaultId = this.mapper.toFullId(new JeBlockState(walls[i], Map.of()));
            assertNotEquals(0, defaultId, "no default Bedrock state for " + walls[i]);
            assertEquals(ids[i], defaultId >> Block.DATA_BITS);
            assertEquals(2, defaultId & Block.DATA_MASK);
            assertEquals(walls[i], this.mapper.toJava(defaultId).getName());
        }
    }

    @Test
    void floorHeadsUseTheSameBedrockBlockWithUpFacing() {
        String[] bases = {
                "minecraft:player_head", "minecraft:skeleton_skull",
                "minecraft:wither_skeleton_skull", "minecraft:zombie_head",
                "minecraft:creeper_head", "minecraft:dragon_head",
                "minecraft:piglin_head",
        };
        int[] ids = {
                BlockID.PLAYER_HEAD, BlockID.SKULL_BLOCK, BlockID.WITHER_SKELETON_SKULL,
                BlockID.ZOMBIE_HEAD, BlockID.CREEPER_HEAD, BlockID.DRAGON_HEAD, BlockID.PIGLIN_HEAD,
        };
        for (int i = 0; i < bases.length; i++) {
            // Java's rotation does not survive: every floor head folds onto facing_direction 1 (up).
            JeBlockState floor = new JeBlockState(bases[i], Map.of("rotation", "3", "powered", "false"));
            int fullId = this.mapper.toFullId(floor);
            assertNotEquals(0, fullId, "no Bedrock state for " + floor);
            assertEquals(ids[i], fullId >> Block.DATA_BITS, floor.toString());
            assertEquals(1, fullId & Block.DATA_MASK, floor.toString());

            JeBlockState back = this.mapper.toJava(fullId);
            assertEquals(bases[i], back.getName(), floor.toString());
            assertEquals("0", back.getProperty("rotation"), floor.toString());
            assertEquals("false", back.getProperty("powered"), floor.toString());
            assertNull(back.getProperty("facing"), floor.toString());

            int defaultId = this.mapper.toFullId(new JeBlockState(bases[i], Map.of()));
            assertEquals(1, defaultId & Block.DATA_MASK, bases[i]);
        }
    }

    @Test
    void modernStateKeysRoundTripThroughThePalette() {
        assertRoundTrip(new JeBlockState("minecraft:scaffolding", Map.of(
                "distance", "3", "bottom", "true")));
        assertRoundTrip(new JeBlockState("minecraft:suspicious_sand", Map.of("dusted", "2")));
        assertRoundTrip(new JeBlockState("minecraft:suspicious_gravel", Map.of("dusted", "3")));
        assertRoundTrip(new JeBlockState("minecraft:mangrove_propagule", Map.of(
                "age", "3", "hanging", "true")));
        assertRoundTrip(new JeBlockState("minecraft:bubble_column", Map.of("drag", "true")));
        assertRoundTrip(new JeBlockState("minecraft:pale_hanging_moss", Map.of("tip", "false")));
        assertRoundTrip(new JeBlockState("minecraft:structure_block", Map.of("mode", "corner")));
        assertRoundTrip(new JeBlockState("minecraft:trial_spawner", Map.of(
                "trial_spawner_state", "cooldown", "ominous", "true")));
        assertRoundTrip(new JeBlockState("minecraft:vault", Map.of(
                "vault_state", "unlocking", "facing", "east", "ominous", "true")));
        assertRoundTrip(new JeBlockState("minecraft:crafter", Map.of(
                "orientation", "north_up", "crafting", "false", "triggered", "false")));
        assertRoundTrip(new JeBlockState("minecraft:oak_shelf", Map.of(
                "side_chain", "center", "powered", "true", "facing", "east")));
        assertRoundTrip(new JeBlockState("minecraft:chiseled_bookshelf", Map.of(
                "facing", "north",
                "slot_0_occupied", "true", "slot_1_occupied", "false",
                "slot_2_occupied", "true", "slot_3_occupied", "false",
                "slot_4_occupied", "false", "slot_5_occupied", "true")));
        assertRoundTrip(new JeBlockState("minecraft:quartz_pillar", Map.of("axis", "x")));
        assertRoundTrip(new JeBlockState("minecraft:purpur_pillar", Map.of("axis", "z")));
        assertRoundTrip(new JeBlockState("minecraft:leaf_litter", Map.of(
                "facing", "north", "segment_amount", "4")));
        assertRoundTrip(new JeBlockState("minecraft:pink_petals", Map.of(
                "facing", "east", "flower_amount", "3")));
        assertRoundTrip(new JeBlockState("minecraft:wildflowers", Map.of(
                "facing", "west", "flower_amount", "4")));
        assertRoundTrip(new JeBlockState("minecraft:sweet_berry_bush", Map.of("age", "3")));
    }

    @Test
    void tntUnstableSurvivesThePalette() {
        assertRoundTrip(new JeBlockState("minecraft:tnt", Map.of("unstable", "false")));
        assertRoundTrip(new JeBlockState("minecraft:tnt", Map.of("unstable", "true")));
    }

    private void assertDefault(String name, String property, String expected) {
        int fullId = this.mapper.toFullId(new JeBlockState(name, Map.of()));
        assertNotEquals(0, fullId, "no Bedrock state for " + name);
        JeBlockState back = this.mapper.toJava(fullId);
        assertEquals(name, back.getName());
        assertEquals(expected, back.getProperty(property), name + "." + property);
    }

    private void assertRoundTrip(JeBlockState state) {
        int fullId = this.mapper.toFullId(state);
        assertNotEquals(0, fullId, "no Bedrock block state for " + state);
        assertEquals(state, this.mapper.toJava(fullId), "round trip changed " + state);
    }
}
