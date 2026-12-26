package cn.nukkit.level.format.modernanvil;

import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;
import cn.nukkit.utils.BannerPattern;
import cn.nukkit.utils.DyeColor;
import org.junit.jupiter.api.Test;

import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Java banner pattern ids and Bedrock short codes are not always spelled alike (the four diagonals
 * are swapped); every Nukkit code must survive a Java round trip.
 * <p>
 * Java 旗帜图案 ID 与 Bedrock 短代码并非总是一致（四个斜纹是对调的）；每个 Nukkit 代码都必须能
 * 经 Java 往返。
 */
class BannerMappingTest {

    @Test
    void everyBedrockCodeRoundTripsThroughJava() {
        for (BannerPattern.Type type : BannerPattern.Type.values()) {
            ListTag<CompoundTag> bedrock = bedrockPattern(type.getName(), 3);
            ListTag<CompoundTag> java = BannerMapping.toJavaPatterns(bedrock);
            assertEquals(1, java.size(), type.getName());
            assertTrue(java.get(0).getString("pattern").startsWith("minecraft:"), type.getName());

            ListTag<CompoundTag> back = BannerMapping.toBedrockPatterns(java);
            assertEquals(1, back.size(), type.getName());
            assertEquals(type.getName(), back.get(0).getString("Pattern"), type.getName());
            assertEquals(3, back.get(0).getInt("Color"), type.getName());
        }
    }

    @Test
    void diagonalsUseTheDatafixerPairing() {
        assertEquals("minecraft:diagonal_left", javaName("ld"));
        assertEquals("minecraft:diagonal_up_left", javaName("lud"));
        assertEquals("minecraft:diagonal_right", javaName("rud"));
        assertEquals("minecraft:diagonal_up_right", javaName("rd"));
    }

    @Test
    void newPatternsAreMapped() {
        assertEquals("minecraft:globe", javaName("glb"));
        assertEquals("minecraft:piglin", javaName("pig"));
        assertEquals("glb", bedrockCode("minecraft:globe"));
        assertEquals("pig", bedrockCode("minecraft:piglin"));
    }

    @Test
    void colorsCoverBothBannerForms() {
        for (DyeColor color : DyeColor.values()) {
            String name = color.getName().toLowerCase(Locale.ROOT).replace(' ', '_');
            assertEquals(name, BannerMapping.colorOf("minecraft:" + name + "_banner"));
            assertEquals(name, BannerMapping.colorOf("minecraft:" + name + "_wall_banner"));
        }
        assertNull(BannerMapping.colorOf("minecraft:white_bed"));
        assertNull(BannerMapping.colorOf("minecraft:oak_banner"));
        assertNull(BannerMapping.colorOf(null));
    }

    @Test
    void unknownPatternsAreDropped() {
        ListTag<CompoundTag> java = javaPattern("minecraft:not_a_pattern", "white");
        assertTrue(BannerMapping.toBedrockPatterns(java).isEmpty());
        ListTag<CompoundTag> bedrock = bedrockPattern("zzz", 3);
        assertTrue(BannerMapping.toJavaPatterns(bedrock).isEmpty());
    }

    private static ListTag<CompoundTag> javaPattern(String id, String color) {
        ListTag<CompoundTag> patterns = new ListTag<>("patterns");
        patterns.add(new CompoundTag().putString("pattern", id).putString("color", color));
        return patterns;
    }

    private static ListTag<CompoundTag> bedrockPattern(String code, int color) {
        ListTag<CompoundTag> patterns = new ListTag<>("Patterns");
        patterns.add(new CompoundTag().putString("Pattern", code).putInt("Color", color));
        return patterns;
    }

    private static String javaName(String code) {
        return BannerMapping.toJavaPatterns(bedrockPattern(code, 0)).get(0).getString("pattern");
    }

    private static String bedrockCode(String javaName) {
        return BannerMapping.toBedrockPatterns(javaPattern(javaName, "white")).get(0).getString("Pattern");
    }
}
