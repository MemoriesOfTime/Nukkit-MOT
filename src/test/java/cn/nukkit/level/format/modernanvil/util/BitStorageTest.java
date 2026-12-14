package cn.nukkit.level.format.modernanvil.util;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class BitStorageTest {

    @Test
    void lengthMatchesJavaEditionPacking() {
        // 4096 cells, 12 values per long at 5 bits.
        assertEquals(342, BitStorage.length(5, 4096));
        // 4096 cells, 7 values per long at 9 bits.
        assertEquals(586, BitStorage.length(9, 4096));
        // Heightmaps: 256 cells at 9 bits.
        assertEquals(37, BitStorage.length(9, 256));
        // Biomes: 64 cells at 6 bits.
        assertEquals(7, BitStorage.length(6, 64));
    }

    @Test
    void bitsNeverGoBelowTheRequestedMinimum() {
        assertEquals(4, BitStorage.bitsFor(1, 4));
        assertEquals(4, BitStorage.bitsFor(16, 4));
        assertEquals(5, BitStorage.bitsFor(17, 4));
        assertEquals(1, BitStorage.bitsFor(2, 1));
        assertEquals(6, BitStorage.bitsFor(64, 1));
    }

    @Test
    void valuesRoundTripWithoutSpanningLongs() {
        BitStorage storage = new BitStorage(5, 4096);
        for (int i = 0; i < 4096; i++) {
            storage.set(i, i & 0x1F);
        }
        for (int i = 0; i < 4096; i++) {
            assertEquals(i & 0x1F, storage.get(i), "cell " + i);
        }
    }

    @Test
    void packedLayoutPutsValuesInTheLowBitsFirst() {
        BitStorage storage = new BitStorage(4, 20);
        storage.set(0, 0x1);
        storage.set(1, 0x2);
        storage.set(15, 0xF);
        assertEquals(0xF000_0000_0000_0021L, storage.getData()[0]);
        assertEquals(2, storage.getData().length);
    }

    @Test
    void rejectsWrongBackingLength() {
        assertThrows(IllegalArgumentException.class, () -> new BitStorage(5, 4096, new long[10]));
    }
}
