package cn.nukkit.item;

import cn.nukkit.GameVersion;
import cn.nukkit.MockServer;
import cn.nukkit.block.BlockID;
import cn.nukkit.inventory.Inventory;
import cn.nukkit.inventory.transaction.action.SlotChangeAction;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.utils.BinaryStream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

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
    void shieldAndCampfireAreAllowedOn110() {
        assertTrue(new ItemShield().isSupportedOn(GameVersion.V1_10_0));
        assertTrue(new ItemCampfire().isSupportedOn(GameVersion.V1_10_0));
        assertTrue(new ItemShield().isSupportedOn(GameVersion.V1_11_0));
        assertTrue(new ItemCampfire().isSupportedOn(GameVersion.V1_11_0));
    }

    @Test
    void shieldWritesBlockingTickOn110() {
        BinaryStream stream = new BinaryStream();
        stream.putSlot(GameVersion.V1_10_0, new ItemShield());

        BinaryStream reader = new BinaryStream(stream.getBuffer());
        assertEquals(ItemID.SHIELD, reader.getVarInt());
        reader.getVarInt(); // aux value
        assertEquals(0, reader.getLShort()); // no NBT
        assertEquals(0, reader.getVarInt()); // CanPlaceOn count
        assertEquals(0, reader.getVarInt()); // CanDestroy count
        assertEquals(1, reader.readableBytes());
        assertEquals(0L, reader.getVarLong());
    }

    @Test
    void campfireUsesBlockAliasOn110AndItemIdOn111() {
        BinaryStream oldStream = new BinaryStream();
        oldStream.putSlot(GameVersion.V1_10_0, new ItemCampfire());
        BinaryStream oldReader = new BinaryStream(oldStream.getBuffer());
        assertEquals(255 - BlockID.CAMPFIRE_BLOCK, oldReader.getVarInt());

        BinaryStream newStream = new BinaryStream();
        newStream.putSlot(GameVersion.V1_11_0, new ItemCampfire());
        BinaryStream newReader = new BinaryStream(newStream.getBuffer());
        assertEquals(Item.CAMPFIRE, newReader.getVarInt());
    }

    @Test
    void unsupportedCampfireStillUsesPlaceholderOn109() {
        BinaryStream wire = new BinaryStream();
        wire.putSlot(GameVersion.V1_9_0, new ItemCampfire());
        assertEquals(Item.INFO_UPDATE, new BinaryStream(wire.getBuffer()).getVarInt());
        assertEquals(Item.CAMPFIRE, new BinaryStream(wire.getBuffer()).getSlot(GameVersion.V1_9_0).getId());
    }

    @Test
    void campfireTransactionsKeepBothServerIdsOn110() {
        for (Item original : new Item[]{Item.getBlockItem(BlockID.CAMPFIRE_BLOCK), new ItemCampfire()}) {
            assertCampfireTransaction(original);
            original.setCount(3);
            original.setCustomName("camp");
            assertCampfireTransaction(original);
        }
    }

    @Test
    void campfireTransactionsPreservePluginTagsWithTheSameName() {
        for (Item item : new Item[]{Item.getBlockItem(BlockID.CAMPFIRE_BLOCK), new ItemCampfire()}) {
            assertCampfireTransaction(item.setNamedTag(new CompoundTag().putBoolean("mv_campfire_block", true)));
            assertCampfireTransaction(item.setNamedTag(new CompoundTag().putString("mv_campfire_block", "custom")));
            assertCampfireTransaction(item.setNamedTag(new CompoundTag()
                    .putCompound("mv_campfire_block", new CompoundTag().putBoolean("block", true))));
            assertCampfireTransaction(item.setNamedTag(new CompoundTag()
                    .putInt("mv_origin_id", 42).putInt("mv_origin_meta", 0).putString("custom", "keep")));
        }
    }

    private static void assertCampfireTransaction(Item original) {
        Item snapshot = original.clone();
        BinaryStream wire = new BinaryStream();
        wire.putSlot(GameVersion.V1_10_0, original);
        assertEquals(-209, new BinaryStream(wire.getBuffer()).getVarInt());
        assertTrue(snapshot.equalsExact(original));

        BinaryStream reader = new BinaryStream(wire.getBuffer());
        Item decoded = reader.getSlot(GameVersion.V1_10_0);
        assertEquals(0, reader.readableBytes());
        assertEquals(snapshot.getId(), decoded.getId());
        Inventory inventory = mock(Inventory.class);
        when(inventory.getItem(0)).thenReturn(snapshot);
        assertTrue(new SlotChangeAction(inventory, 0, decoded, Item.AIR_ITEM).isValid(null));
    }

    @Test
    void campfireBlockAliasDecodesBackToCampfireItemOn110() {
        BinaryStream wire = new BinaryStream();
        wire.putSlot(GameVersion.V1_10_0, new ItemCampfire());

        Item decoded = new BinaryStream(wire.getBuffer()).getSlot(GameVersion.V1_10_0);
        assertEquals(Item.CAMPFIRE, decoded.getId());
    }
}
