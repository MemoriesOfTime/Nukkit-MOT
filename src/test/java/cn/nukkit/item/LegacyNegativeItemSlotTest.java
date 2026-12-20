package cn.nukkit.item;

import cn.nukkit.GameVersion;
import cn.nukkit.MockServer;
import cn.nukkit.utils.BinaryStream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LegacyNegativeItemSlotTest {

    @BeforeAll
    static void init() {
        MockServer.init();
    }

    @Test
    void negativeLegacyIdsAreHiddenAndSerializedAsAirBefore1213() {
        Item item = new Item(-1, 0, 1);

        assertFalse(item.isSupportedOn(GameVersion.V1_2_0));
        assertFalse(item.isSupportedOn(GameVersion.V1_2_10));

        BinaryStream stream = new BinaryStream();
        stream.putSlot(GameVersion.V1_2_10, item);

        BinaryStream reader = new BinaryStream(stream.getBuffer());
        assertEquals(0, reader.getVarInt(), "negative item ids must be encoded as air");
        assertEquals(0, reader.readableBytes());
    }

    @Test
    void shieldAndCampfireStayHiddenOn110ForInventoryCrashWorkaround() {
        assertFalse(new ItemShield().isSupportedOn(GameVersion.V1_10_0));
        assertFalse(new ItemCampfire().isSupportedOn(GameVersion.V1_10_0));
        assertTrue(new ItemShield().isSupportedOn(GameVersion.V1_11_0));
        assertTrue(new ItemCampfire().isSupportedOn(GameVersion.V1_11_0));
    }
}
