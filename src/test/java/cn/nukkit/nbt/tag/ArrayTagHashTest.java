package cn.nukkit.nbt.tag;

import cn.nukkit.level.persistence.ImmutableCompoundTag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.HashSet;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ArrayTagHashTest {

    @Test
    void copiesOfPrimitiveArraysMatchHashKeys() {
        assertCopyMatches(new ByteArrayTag("data", new byte[]{1, -2}));
        assertCopyMatches(new IntArrayTag("ids", new int[]{42, 1000}));
    }

    @ParameterizedTest
    @MethodSource("tagsWithOverriddenNames")
    void overridingGetNameKeepsEqualTagsInterchangeable(Tag plain, Tag aliased) {
        assertMatchesHashKey(plain, aliased);
        assertMatchesHashKey(aliased, plain);
    }

    private static Stream<Arguments> tagsWithOverriddenNames() {
        return Stream.of(
                Arguments.of(new ByteArrayTag("raw", new byte[]{1}), new ByteArrayTag("raw", new byte[]{1}) {
                    @Override public String getName() { return "alias"; }
                }),
                Arguments.of(new IntArrayTag("raw", new int[]{2}), new IntArrayTag("raw", new int[]{2}) {
                    @Override public String getName() { return "alias"; }
                }),
                Arguments.of(new LongArrayTag("raw", new long[]{3}), new LongArrayTag("raw", new long[]{3}) {
                    @Override public String getName() { return "alias"; }
                }),
                Arguments.of(new ListTag<>("raw"), new ListTag<Tag>("raw") {
                    @Override public String getName() { return "alias"; }
                }),
                Arguments.of(new CompoundTag("raw"), new CompoundTag("raw") {
                    @Override public String getName() { return "alias"; }
                }));
    }

    @Test
    void nestedArraysKeepTheirContentHashThroughContainers() {
        ListTag<LongArrayTag> lists = new ListTag<>("positions");
        lists.add(new LongArrayTag(new long[]{1, 2, 3}));
        assertCopyMatches(lists);
        assertCopyMatches(new CompoundTag().putLongArray("positions", new long[]{1, 2, 3}));
        assertCopyMatches(new CompoundTag().put("positions", lists));
    }

    @Test
    void immutableCompoundsMatchHashKeysUnderDifferentNames() {
        CompoundTag data = new CompoundTag().putByteArray("payload", new byte[]{1});
        CompoundTag left = ImmutableCompoundTag.of(data);
        CompoundTag right = ImmutableCompoundTag.of(data.copy());
        new CompoundTag().putCompound("left", left).putCompound("right", right);

        assertMatchesHashKey(left, right);
        assertEquals(data.hashCode(), left.hashCode());
    }

    @Test
    void mutableAndImmutableCompoundsMatchHashKeysInEitherOrder() {
        CompoundTag data = new CompoundTag().putByteArray("payload", new byte[]{1});
        CompoundTag wrapped = ImmutableCompoundTag.of(data.copy());

        assertMatchesHashKey(data, wrapped);
        assertMatchesHashKey(wrapped, data);
        assertNotEquals(new CompoundTag(), wrapped);
    }

    @Test
    void nestedImmutableCompoundUsesDelegateNameForEquality() {
        CompoundTag plain = new CompoundTag().putCompound("child", new CompoundTag());
        CompoundTag named = ImmutableCompoundTag.of(new CompoundTag("child"));
        CompoundTag unnamed = ImmutableCompoundTag.of(new CompoundTag());
        CompoundTag matching = new CompoundTag().putCompound("child", named);
        CompoundTag different = new CompoundTag().putCompound("child", unnamed);

        assertMatchesHashKey(plain, matching);
        assertMatchesHashKey(matching, plain);
        assertNotEquals(plain, different);
        assertNotEquals(different, plain);
    }

    private static void assertCopyMatches(Tag original) {
        Tag copy = original.copy();
        assertMatchesHashKey(original, copy);
        assertMatchesHashKey(copy, original);
    }

    private static void assertMatchesHashKey(Tag stored, Tag lookup) {
        assertEquals(stored, lookup);
        assertEquals(stored.hashCode(), lookup.hashCode());
        Set<Tag> keys = new HashSet<>();
        keys.add(stored);
        assertTrue(keys.contains(lookup), stored.getClass().getSimpleName());
        assertFalse(keys.add(lookup));
    }
}
