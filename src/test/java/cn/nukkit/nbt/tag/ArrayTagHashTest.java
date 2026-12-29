package cn.nukkit.nbt.tag;

import cn.nukkit.level.persistence.ImmutableCompoundTag;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ArrayTagHashTest {

    @Test
    void copiesOfPrimitiveArraysMatchHashKeys() {
        assertCopyMatches(new ByteArrayTag("data", new byte[]{1, -2}));
        assertCopyMatches(new IntArrayTag("ids", new int[]{42, 1000}));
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

        assertEquals(left, right);
        Set<Tag> keys = new HashSet<>();
        keys.add(left);
        assertTrue(keys.contains(right));
        assertEquals(data.hashCode(), left.hashCode());
    }

    private static void assertCopyMatches(Tag original) {
        Tag copy = original.copy();
        assertEquals(original, copy);
        Set<Tag> keys = new HashSet<>();
        keys.add(original);
        assertTrue(keys.contains(copy), original.getClass().getSimpleName());
    }
}
