package cn.nukkit.nbt.tag;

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

    private static void assertCopyMatches(Tag original) {
        Tag copy = original.copy();
        assertEquals(original, copy);
        Set<Tag> keys = new HashSet<>();
        keys.add(original);
        assertTrue(keys.contains(copy), original.getClass().getSimpleName());
    }
}
