package cn.nukkit.item;

import cn.nukkit.GameVersion;
import cn.nukkit.MockServer;
import cn.nukkit.entity.Entity;
import cn.nukkit.level.GlobalBlockPalette;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;
import cn.nukkit.network.protocol.BiomeDefinitionListPacket;
import cn.nukkit.network.protocol.ProtocolInfo;
import cn.nukkit.potion.Potion;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 1.26.70（2259）专属资源必须真正接入运行时锚点，而不是静默回落到 1.26.60。
 * <p>
 * The dedicated 1.26.70 (2259) resources must be wired into the runtime anchors instead of
 * silently falling back to 1.26.60.
 */
class V2259ResourceCoverageTest {

    @BeforeAll
    static void setup() {
        MockServer.init();
    }

    @Test
    void itemMappingUsesDedicated2259Palette() {
        RuntimeItemMapping mapping = RuntimeItems.getMapping(GameVersion.V1_26_70);
        assertEquals(ProtocolInfo.v1_26_70, mapping.getProtocolId());
        assertEquals(887, mapping.getNetworkIdByNamespaceId("minecraft:apple").orElse(-1));
        assertEquals(854, mapping.getNetworkIdByNamespaceId("minecraft:ice_ball").orElse(-1));
        assertTrue(mapping.getVanillaItemDefinitions().stream()
                        .anyMatch(definition -> "minecraft:music_disc_flurry".equals(definition.getIdentifier())),
                "1.26.70 item component definitions must be loaded");
    }

    @Test
    void blockPaletteUsesDedicated2259File() {
        assertEquals(ProtocolInfo.v1_26_70,
                GlobalBlockPalette.getPaletteByProtocol(GameVersion.V1_26_70).getProtocol());
    }

    @Test
    void entityIdentifiersContainFrostbiteAndIceBall() {
        CompoundTag identifiers = Entity.getEntityIdentifiers(ProtocolInfo.v1_26_70);
        assertNotNull(identifiers);
        ListTag<CompoundTag> idList = identifiers.getList("idlist", CompoundTag.class);
        assertTrue(idList.getAll().stream()
                        .anyMatch(tag -> "minecraft:frostbite".equals(tag.getString("id"))),
                "1.26.70 entity identifier list must contain minecraft:frostbite");
        assertTrue(idList.getAll().stream()
                        .anyMatch(tag -> "minecraft:ice_ball".equals(tag.getString("id"))),
                "1.26.70 entity identifier list must contain minecraft:ice_ball");
    }

    @Test
    void biomeCacheExistsFor2259() {
        assertNotNull(BiomeDefinitionListPacket.getCachedPacket(GameVersion.V1_26_70));
    }

    @Test
    void creativeItemsLoadWith2259Resources() {
        Item.initCreativeItems();
        assertFalse(Item.getCreativeItems().isEmpty());
        assertTrue(Item.getCreativeItems().stream()
                        .anyMatch(item -> "minecraft:apple".equals(item.getNamespaceId())),
                "creative items must resolve through the 2259 mapping");
    }

    @Test
    void creativeItemsFollowPotionSupportByVersion() {
        Item.initCreativeItems();
        for (GameVersion version : List.of(GameVersion.V1_21_0, GameVersion.V1_26_60)) {
            List<Integer> arrowVariants = Item.getCreativeItems(version).stream()
                    .filter(ItemArrow.class::isInstance)
                    .map(Item::getDamage)
                    .toList();
            assertTrue(arrowVariants.contains(Potion.INFESTED + ItemArrow.TIPPED_ARROW), version.toString());
            assertFalse(arrowVariants.contains(Potion.FREEZING + ItemArrow.TIPPED_ARROW), version.toString());
            assertFalse(arrowVariants.contains(Potion.FREEZING_LONG + ItemArrow.TIPPED_ARROW), version.toString());
        }

        List<Item> latestItems = Item.getCreativeItems(GameVersion.V1_26_70);
        List<Integer> latestArrows = latestItems.stream()
                .filter(ItemArrow.class::isInstance)
                .map(Item::getDamage)
                .toList();
        assertTrue(latestArrows.contains(Potion.FREEZING + ItemArrow.TIPPED_ARROW));
        assertTrue(latestArrows.contains(Potion.FREEZING_LONG + ItemArrow.TIPPED_ARROW));
        List<Integer> latestPotions = latestItems.stream()
                .filter(ItemPotion.class::isInstance)
                .map(Item::getDamage)
                .toList();
        assertTrue(latestPotions.contains(Potion.FREEZING));
        assertTrue(latestPotions.contains(Potion.FREEZING_LONG));
    }
}
