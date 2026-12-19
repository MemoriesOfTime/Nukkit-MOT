package cn.nukkit.entity.passive;

import cn.nukkit.MockServer;
import cn.nukkit.Player;
import cn.nukkit.block.Block;
import cn.nukkit.block.BlockID;
import cn.nukkit.entity.Entity;
import cn.nukkit.inventory.PlayerInventory;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemNautilusArmor;
import cn.nukkit.item.ItemNautilusArmorCopper;
import cn.nukkit.level.GameRules;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.math.Vector3;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.DoubleTag;
import cn.nukkit.nbt.tag.FloatTag;
import cn.nukkit.nbt.tag.ListTag;
import cn.nukkit.network.protocol.SetEntityLinkPacket;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.*;

/**
 * 鹦鹉螺剪毛交互必须同时归还盔甲与鞍，且坐骑松开输入后要停下、已驯服/装备的个体不能被清除。
 * <p>
 * Shearing must return both the armor and the saddle; the mount must stop after input stops and tamed/equipped
 * individuals must not be despawned.
 */
class EntityNautilusTest {

    @BeforeAll
    static void initServer() {
        MockServer.init();
    }

    @Test
    void shearsReturnArmorAndSaddleThenClearEquipment() {
        EntityNautilus nautilus = newNautilus();
        nautilus.setTamed(true);
        nautilus.setSaddled(true);
        nautilus.setArmor(new ItemNautilusArmorCopper());

        Player player = mock(Player.class);
        PlayerInventory inventory = mock(PlayerInventory.class);
        List<Item> returned = new ArrayList<>();
        when(player.getInventory()).thenReturn(inventory);
        when(inventory.canAddItem(any(Item.class))).thenReturn(true);
        doAnswer(invocation -> {
            for (Object argument : invocation.getArguments()) {
                returned.add((Item) argument);
            }
            return Item.EMPTY_ARRAY;
        }).when(inventory).addItem(any(Item[].class));

        boolean consumed = nautilus.onInteract(player, Item.get(Item.SHEARS), new Vector3());

        assertFalse(consumed, "shearing keeps the existing non-consuming interaction convention");
        assertTrue(returned.stream().anyMatch(item -> item instanceof ItemNautilusArmor),
                "shears must return the equipped nautilus armor");
        assertTrue(returned.stream().anyMatch(item -> item.getId() == Item.SADDLE),
                "shears must return the saddle instead of deleting it");
        assertTrue(nautilus.getArmor().isNull());
        assertFalse(nautilus.isSaddled());
    }

    @Test
    void releasingInputDecaysTheStoredMotion() {
        EntityNautilus nautilus = newNautilus();
        nautilus.setTamed(true);
        nautilus.setSaddled(true);

        Player player = mountedPlayer();
        nautilus.mountEntity(player, SetEntityLinkPacket.TYPE_RIDE);

        nautilus.onPlayerInput(player, 0, 1);
        nautilus.onUpdate(1);
        double startZ = nautilus.z;
        assertTrue(startZ > 0.5, "the first input tick must move the mount forward");

        for (int tick = 2; tick <= 100; tick++) {
            nautilus.onUpdate(tick);
        }

        double settledZ = nautilus.z;
        nautilus.onUpdate(101);
        nautilus.onUpdate(102);

        assertEquals(settledZ, nautilus.z, 1.0e-6, "the mount must stop after the input stops");
    }

    @Test
    void tamedOrEquippedNautilusIgnoresDespawnRules() {
        EntityNautilus nautilus = newNautilus();
        nautilus.y = -200;
        assertTrue(nautilus.canDespawn(), "an untouched nautilus keeps the base despawn rules");

        nautilus.setTamed(true);
        assertFalse(nautilus.canDespawn());

        nautilus.setTamed(false);
        nautilus.setSaddled(true);
        assertFalse(nautilus.canDespawn());

        nautilus.setSaddled(false);
        nautilus.setArmor(new ItemNautilusArmorCopper());
        assertFalse(nautilus.canDespawn());
    }

    @Test
    void mountedOffsetCarriesThePlayerRidingHeight() {
        EntityNautilus nautilus = newNautilus();

        assertEquals(2.14501f, nautilus.getMountedOffset(mock(Player.class)).getY(), 1.0e-5f);
        assertEquals(0.925f, nautilus.getMountedOffset(mock(Entity.class)).getY(), 1.0e-5f);
    }

    private static Player mountedPlayer() {
        Player player = mock(Player.class);
        player.yaw = 0;
        player.pitch = 0;
        when(player.isSleeping()).thenReturn(false);
        when(player.isAlive()).thenReturn(true);
        doAnswer(invocation -> {
            when(player.getSeatPosition()).thenReturn(invocation.getArgument(0));
            return null;
        }).when(player).setSeatPosition(any());
        return player;
    }

    private static EntityNautilus newNautilus() {
        Level level = mock(Level.class);
        lenient().when(level.getServer()).thenReturn(MockServer.get());
        lenient().when(level.getMinBlockY()).thenReturn(-64);
        lenient().when(level.getMaxBlockY()).thenReturn(319);
        lenient().when(level.getGameRules()).thenReturn(GameRules.getDefault());
        lenient().when(level.getChunkPlayers(0, 0)).thenReturn(Collections.emptyMap());
        lenient().when(level.getNearbyEntities(any(), any())).thenReturn(new Entity[0]);
        lenient().when(level.getNearbyEntities(any(), any(), anyBoolean(), anyBoolean())).thenReturn(new Entity[0]);
        lenient().when(level.getBlock(any(Vector3.class))).thenReturn(Block.get(BlockID.AIR));
        lenient().when(level.getNearbyRideables(any(), any())).thenReturn(new Entity[0]);
        lenient().when(level.getCollidingEntities(any(), any())).thenReturn(new Entity[0]);
        level.isBeingConverted = true;

        FullChunk chunk = mock(FullChunk.class);
        LevelProvider provider = mock(LevelProvider.class);
        when(chunk.getProvider()).thenReturn(provider);
        when(provider.getLevel()).thenReturn(level);
        return new EntityNautilus(chunk, baseNbt());
    }

    private static CompoundTag baseNbt() {
        return new CompoundTag()
                .putList(new ListTag<>("Pos")
                        .add(new DoubleTag("", 0.5))
                        .add(new DoubleTag("", 64.0))
                        .add(new DoubleTag("", 0.5)))
                .putList(new ListTag<>("Motion")
                        .add(new DoubleTag("", 0))
                        .add(new DoubleTag("", 0))
                        .add(new DoubleTag("", 0)))
                .putList(new ListTag<>("Rotation")
                        .add(new FloatTag("", 0))
                        .add(new FloatTag("", 0)));
    }
}
