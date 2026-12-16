package cn.nukkit.level.format.modernanvil.mapping;

import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;
import cn.nukkit.nbt.tag.StringTag;
import cn.nukkit.nbt.tag.Tag;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * A Java Edition block state: the block name plus its string-valued property map, exactly as
 * serialized inside a {@code block_states} palette entry.
 * <p>
 * Java 版方块状态：方块名 + 字符串属性表，即 {@code block_states} 调色板条目的形式。
 */
public final class JeBlockState {

    public static final JeBlockState AIR = new JeBlockState("minecraft:air", Collections.emptyMap());

    private final String name;
    private final Map<String, String> properties;

    public JeBlockState(String name, Map<String, String> properties) {
        this.name = Objects.requireNonNull(name, "name");
        this.properties = properties.isEmpty()
                ? Collections.emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<>(properties));
    }

    public String getName() {
        return name;
    }

    public Map<String, String> getProperties() {
        return properties;
    }

    public String getProperty(String key) {
        return this.properties.get(key);
    }

    /** Same block with {@code key} added or replaced. */
    public JeBlockState with(String key, String value) {
        Map<String, String> updated = new LinkedHashMap<>(this.properties);
        updated.put(key, value);
        return new JeBlockState(this.name, updated);
    }

    /** Same block without {@code key}; returns {@code this} when the property is absent. */
    public JeBlockState without(String key) {
        if (!this.properties.containsKey(key)) {
            return this;
        }
        Map<String, String> updated = new LinkedHashMap<>(this.properties);
        updated.remove(key);
        return new JeBlockState(this.name, updated);
    }

    public boolean isAir() {
        return "minecraft:air".equals(this.name)
                || "minecraft:cave_air".equals(this.name)
                || "minecraft:void_air".equals(this.name);
    }

    /**
     * Reads one palette entry. Up to 26.2 the fields are {@code Name/Properties}, 26.3 renamed them
     * to {@code id/properties}, and a default state may be a bare block name (a mixed-type palette
     * list wraps such strings in a compound under the empty name).
     * <p>
     * 读取一个调色板条目：26.2 及以前用 {@code Name/Properties}，26.3 起改名 {@code id/properties}，
     * 默认状态还可能直接写成方块名（混型列表会用空名 compound 包一层）。
     */
    public static JeBlockState fromNbt(Tag tag) {
        if (tag instanceof StringTag stringTag) {
            return withName(stringTag.data);
        }
        if (!(tag instanceof CompoundTag compoundTag)) {
            return AIR;
        }
        Tag wrapped = compoundTag.getTags().size() == 1 ? compoundTag.get("") : null;
        if (wrapped instanceof StringTag stringTag) {
            return withName(stringTag.data);
        }
        String name = compoundTag.getString("Name");
        if (name.isEmpty()) {
            name = compoundTag.getString("id");
        }
        return new JeBlockState(name, readProperties(compoundTag));
    }

    private static JeBlockState withName(String name) {
        return name == null || name.isEmpty() ? AIR : new JeBlockState(name, Collections.emptyMap());
    }

    /** Reads the {@code properties} map, accepting both the pre-26.3 and the renamed field. */
    private static Map<String, String> readProperties(CompoundTag tag) {
        CompoundTag propertiesTag = tag.getCompound("Properties");
        if (propertiesTag.getTags().isEmpty()) {
            propertiesTag = tag.getCompound("properties");
        }
        Map<String, String> properties = new LinkedHashMap<>();
        for (Map.Entry<String, Tag> entry : propertiesTag.getTags().entrySet()) {
            if (entry.getValue() instanceof StringTag stringTag) {
                properties.put(entry.getKey(), stringTag.data);
            }
        }
        return properties;
    }

    public CompoundTag toNbt() {
        return toNbt(false);
    }

    /**
     * One palette entry. 26.3+ renamed {@code Name}/{@code Properties} to {@code id}/{@code properties};
     * a default state may also be written as just the block name.
     * <p>
     * 调色板条目。26.3 起 {@code Name}/{@code Properties} 改名为 {@code id}/{@code properties}；
     * 默认状态也可以只写方块名。
     */
    public CompoundTag toNbt(boolean renamedFields) {
        CompoundTag tag = new CompoundTag().putString(renamedFields ? "id" : "Name", this.name);
        if (!this.properties.isEmpty()) {
            CompoundTag propertiesTag = new CompoundTag();
            for (Map.Entry<String, String> entry : this.properties.entrySet()) {
                propertiesTag.putString(entry.getKey(), entry.getValue());
            }
            tag.putCompound(renamedFields ? "properties" : "Properties", propertiesTag);
        }
        return tag;
    }

    /**
     * Palette serialization: a {@code ListTag} of {@link #toNbt(boolean)} entries.
     */
    public static ListTag<CompoundTag> writePalette(JeBlockState[] palette) {
        return writePalette(palette, false);
    }

    public static ListTag<CompoundTag> writePalette(JeBlockState[] palette, boolean renamedFields) {
        ListTag<CompoundTag> list = new ListTag<>("palette");
        for (JeBlockState state : palette) {
            list.add(state.toNbt(renamedFields));
        }
        return list;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof JeBlockState other)) {
            return false;
        }
        return this.name.equals(other.name) && this.properties.equals(other.properties);
    }

    @Override
    public int hashCode() {
        return 31 * this.name.hashCode() + this.properties.hashCode();
    }

    @Override
    public String toString() {
        return this.properties.isEmpty() ? this.name : this.name + this.properties;
    }
}
