package cn.nukkit.level.format.modernanvil;

import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;
import cn.nukkit.utils.DyeColor;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Converts Java Edition banner patterns to Bedrock's legacy short codes and dye names.
 * <p>
 * 在 Java 版旗帜图案与 Bedrock 的旧版短代码、染料名之间转换。
 */
final class BannerMapping {

    private static final String PREFIX = "minecraft:";

    /** Java pattern id without namespace to the Bedrock code stored in {@code Patterns}. */
    private static final Map<String, String> CODE_BY_JAVA = new HashMap<>();
    private static final Map<String, String> JAVA_BY_CODE = new HashMap<>();
    private static final Map<String, DyeColor> COLOR_BY_NAME = new HashMap<>();

    static {
        java("square_bottom_left", "bl");
        java("square_bottom_right", "br");
        java("square_top_left", "tl");
        java("square_top_right", "tr");
        java("stripe_bottom", "bs");
        java("stripe_top", "ts");
        java("stripe_left", "ls");
        java("stripe_right", "rs");
        java("stripe_center", "cs");
        java("stripe_middle", "ms");
        java("stripe_downright", "drs");
        java("stripe_downleft", "dls");
        java("small_stripes", "ss");
        java("cross", "cr");
        java("straight_cross", "sc");
        java("triangle_bottom", "bt");
        java("triangle_top", "tt");
        java("triangles_bottom", "bts");
        java("triangles_top", "tts");
        // Bedrock's loom names for the diagonals are swapped relative to Java's; these pairs are
        // the official datafixer mapping, which also matches the vanilla banner textures.
        // Bedrock 的织布机名称把四个斜纹与 Java 版对调了；这里采用官方 datafixer 的配对，
        // 与原版旗帜贴图也一致。
        java("diagonal_left", "ld");
        java("diagonal_up_left", "lud");
        java("diagonal_right", "rud");
        java("diagonal_up_right", "rd");
        java("circle", "mc");
        java("rhombus", "mr");
        java("half_vertical", "vh");
        java("half_vertical_right", "vhr");
        java("half_horizontal", "hh");
        java("half_horizontal_bottom", "hhb");
        java("border", "bo");
        java("curly_border", "cbo");
        java("gradient", "gra");
        java("gradient_up", "gru");
        java("bricks", "bri");
        java("globe", "glb");
        java("creeper", "cre");
        java("skull", "sku");
        java("flower", "flo");
        java("mojang", "moj");
        java("piglin", "pig");
        java("flow", "flw");
        java("guster", "gus");

        for (DyeColor color : DyeColor.values()) {
            COLOR_BY_NAME.put(colorName(color), color);
        }
    }

    private BannerMapping() {
    }

    private static void java(String javaName, String code) {
        CODE_BY_JAVA.put(javaName, code);
        JAVA_BY_CODE.put(code, javaName);
    }

    /** Java's lowercase dye name, e.g. {@code light_blue}. */
    static String colorName(DyeColor color) {
        return color.getName().toLowerCase(Locale.ROOT).replace(' ', '_');
    }

    static DyeColor dyeColor(String name) {
        return name == null ? null : COLOR_BY_NAME.get(name);
    }

    /**
     * Dye color of a Java banner block, or null. Both {@code red_banner} and its wall form yield
     * {@code red}.
     * <p>
     * Java 旗帜方块的染料颜色；墙挂形式也返回同一颜色，非旗帜方块返回 null。
     */
    static String colorOf(String javaName) {
        if (javaName == null || !javaName.startsWith(PREFIX)) {
            return null;
        }
        String rest = javaName.substring(PREFIX.length());
        String color;
        if (rest.endsWith("_wall_banner")) {
            color = rest.substring(0, rest.length() - "_wall_banner".length());
        } else if (rest.endsWith("_banner")) {
            color = rest.substring(0, rest.length() - "_banner".length());
        } else {
            return null;
        }
        return COLOR_BY_NAME.containsKey(color) ? color : null;
    }

    /** Translates a Java {@code patterns} list into Nukkit's {@code Patterns} entries. */
    static ListTag<CompoundTag> toBedrockPatterns(ListTag<CompoundTag> javaPatterns) {
        ListTag<CompoundTag> patterns = new ListTag<>("Patterns");
        if (javaPatterns == null) {
            return patterns;
        }
        for (CompoundTag layer : javaPatterns.getAll()) {
            String name = layer.getString("pattern");
            if (name.startsWith(PREFIX)) {
                name = name.substring(PREFIX.length());
            }
            String code = CODE_BY_JAVA.get(name);
            DyeColor color = dyeColor(layer.getString("color"));
            if (code == null || color == null) {
                continue;
            }
            patterns.add(new CompoundTag()
                    .putString("Pattern", code)
                    .putInt("Color", color.getDyeData() & 0x0f));
        }
        return patterns;
    }

    /** Translates Nukkit's {@code Patterns} entries into a Java {@code patterns} list. */
    static ListTag<CompoundTag> toJavaPatterns(ListTag<CompoundTag> bedrockPatterns) {
        ListTag<CompoundTag> patterns = new ListTag<>("patterns");
        if (bedrockPatterns == null) {
            return patterns;
        }
        for (CompoundTag layer : bedrockPatterns.getAll()) {
            String name = JAVA_BY_CODE.get(layer.getString("Pattern"));
            DyeColor color = DyeColor.getByDyeData(layer.getInt("Color") & 0x0f);
            if (name == null || color == null) {
                continue;
            }
            patterns.add(new CompoundTag()
                    .putString("pattern", PREFIX + name)
                    .putString("color", colorName(color)));
        }
        return patterns;
    }
}
