package cn.nukkit.entity;

import cn.nukkit.GameVersion;
import cn.nukkit.entity.item.*;
import cn.nukkit.entity.mob.EntityElderGuardianGhost;
import cn.nukkit.entity.mob.EntityParched;
import cn.nukkit.entity.passive.*;
import cn.nukkit.entity.projectile.EntityIceBomb;
import cn.nukkit.item.ItemCushionLightGray;
import cn.nukkit.item.ItemCushionWhite;
import cn.nukkit.item.ItemSpawnEgg;
import cn.nukkit.item.ItemSulfurCubeBucket;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.network.protocol.AddEntityPacket;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class MissingEntityRegistrationTest {

    @Test
    void entityClassesExposeNetworkIdAndChunkConstructor() {
        assertEntity(EntityTraderLlama.class, EntityTraderLlama.NETWORK_ID, 157);
        assertEntity(EntityNautilus.class, EntityNautilus.NETWORK_ID, 149);
        assertEntity(EntityZombieNautilus.class, EntityZombieNautilus.NETWORK_ID, 150);
        assertEntity(EntityParched.class, EntityParched.NETWORK_ID, 151);
        assertEntity(EntityCamelHusk.class, EntityCamelHusk.NETWORK_ID, 152);
        assertEntity(EntitySulfurCube.class, EntitySulfurCube.NETWORK_ID, 153);
        assertEntity(EntityCushion.class, EntityCushion.NETWORK_ID, 154);
        assertEntity(EntityOminousItemSpawner.class, EntityOminousItemSpawner.NETWORK_ID, 145);
        assertEntity(EntityElderGuardianGhost.class, EntityElderGuardianGhost.NETWORK_ID, 120);
        assertEntity(EntityLeashKnot.class, EntityLeashKnot.NETWORK_ID, 88);
        assertEntity(EntityAgent.class, EntityAgent.NETWORK_ID, 56);
        assertEntity(EntityTripodCamera.class, EntityTripodCamera.NETWORK_ID, 62);
        assertEntity(EntityIceBomb.class, EntityIceBomb.NETWORK_ID, 106);
        assertEntity(EntityBalloon.class, EntityBalloon.NETWORK_ID, 107);
    }

    private static void assertEntity(Class<? extends Entity> type, int networkId, int expected) {
        assertEquals(expected, networkId, type.getSimpleName());
        assertNotNull(findChunkConstructor(type), type.getSimpleName() + " must expose (FullChunk, CompoundTag)");
    }

    private static Object findChunkConstructor(Class<? extends Entity> type) {
        try {
            return type.getConstructor(FullChunk.class, CompoundTag.class);
        } catch (NoSuchMethodException e) {
            return null;
        }
    }

    @Test
    void addEntityPacketMapsMissingEntities() {
        Map<Integer, String> mapping = new HashMap<>();
        AddEntityPacket.setupLegacyIdentifiers(mapping);

        assertEquals("minecraft:nautilus", mapping.get(149));
        assertEquals("minecraft:zombie_nautilus", mapping.get(150));
        assertEquals("minecraft:parched", mapping.get(151));
        assertEquals("minecraft:camel_husk", mapping.get(152));
        assertEquals("minecraft:sulfur_cube", mapping.get(153));
        assertEquals("minecraft:cushion", mapping.get(154));
        assertEquals("minecraft:trader_llama", mapping.get(157));
        assertEquals("minecraft:ominous_item_spawner", mapping.get(145));
        assertEquals("minecraft:elder_guardian_ghost", mapping.get(120));
        assertEquals("minecraft:leash_knot", mapping.get(88));
        assertEquals("minecraft:agent", mapping.get(56));
        assertEquals("minecraft:tripod_camera", mapping.get(62));
        assertEquals("minecraft:ice_bomb", mapping.get(106));
        assertEquals("minecraft:balloon", mapping.get(107));
    }

    @Test
    void spawnEggsAreGatedByProtocol() {
        assertTrue(new ItemSpawnEgg(149).isSupportedOn(GameVersion.V1_21_130));
        assertTrue(new ItemSpawnEgg(152).isSupportedOn(GameVersion.V1_21_130));
        assertTrue(new ItemSpawnEgg(153).isSupportedOn(GameVersion.V1_26_20));
        assertTrue(new ItemSpawnEgg(157).isSupportedOn(GameVersion.V1_19_10));

        assertFalse(new ItemSpawnEgg(149).isSupportedOn(GameVersion.V1_21_120));
        assertFalse(new ItemSpawnEgg(153).isSupportedOn(GameVersion.V1_26_0));
        assertFalse(new ItemSpawnEgg(157).isSupportedOn(GameVersion.V1_19_0));
    }

    @Test
    void cushionAndSulfurBucketItemsExposeNamespaceIds() {
        assertEquals("minecraft:white_cushion", new ItemCushionWhite().getNamespaceId());
        assertEquals("minecraft:light_gray_cushion", new ItemCushionLightGray().getNamespaceId());
        assertEquals(16, new ItemCushionWhite().getMaxStackSize());
        assertEquals("minecraft:sulfur_cube_bucket", new ItemSulfurCubeBucket().getNamespaceId());
        assertEquals(1, new ItemSulfurCubeBucket().getMaxStackSize());
    }
}
