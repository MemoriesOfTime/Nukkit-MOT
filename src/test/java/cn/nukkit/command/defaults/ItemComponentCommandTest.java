package cn.nukkit.command.defaults;

import cn.nukkit.AdventureSettings;
import cn.nukkit.GameVersion;
import cn.nukkit.MockServer;
import cn.nukkit.Player;
import cn.nukkit.command.SimpleCommandMap;
import cn.nukkit.command.utils.CommandLogger;
import cn.nukkit.inventory.PlayerInventory;
import cn.nukkit.inventory.PlayerOffhandInventory;
import cn.nukkit.inventory.PlayerUIInventory;
import cn.nukkit.item.Item;
import cn.nukkit.level.GameRule;
import cn.nukkit.level.GameRules;
import cn.nukkit.level.Level;
import cn.nukkit.level.Position;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.StringTag;
import cn.nukkit.network.SourceInterface;
import cn.nukkit.network.protocol.DataPacket;
import cn.nukkit.network.session.NetworkPlayerSession;
import cn.nukkit.utils.BinaryStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

import java.net.InetSocketAddress;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ItemComponentCommandTest {
    private final CommandLogger log = mock(CommandLogger.class, RETURNS_SELF);
    private Level level;
    private Player player;

    @BeforeEach
    void setUp() {
        MockServer.reset();
        level = MockServer.get().getDefaultLevel();
        level.gameRules = GameRules.getDefault();
        level.gameRules.setGameRule(GameRule.SHOW_DEATH_MESSAGES, false);
        when(level.getGameRules()).thenReturn(level.gameRules);
        when(level.getSafeSpawn()).thenReturn(new Position(0, 64, 0, level));
        SourceInterface source = mock(SourceInterface.class);
        when(source.getSession(any())).thenReturn(mock(NetworkPlayerSession.class));
        player = new TestPlayer(source);
    }

    private int run(VanillaCommand command, String arguments) {
        String label = command.getName();
        var args = SimpleCommandMap.parseArguments(arguments).toArray(String[]::new);
        var result = command.getParamTree().matchAndParse(player, label, args);
        assertNotNull(result, arguments);
        return command.execute(player, label, result, log);
    }

    private Set<String> blockNames(String key) {
        var tag = player.getInventory().getItemInHand().getNamedTag();
        return tag.getList(key, StringTag.class).getAll().stream().map(t -> t.data).collect(Collectors.toSet());
    }

    @Test
    void snowballDataSurvivesTheBedrockHandItemRoundTrip() {
        assertEquals(1, run(new GiveCommand("give"), "@s snowball 16 1"));
        Item held = player.getInventory().getItemInHand();
        assertEquals(1, held.getDamage());
        BinaryStream stream = new BinaryStream();
        stream.putNetworkItemStackDescriptor(GameVersion.V1_26_70, held);
        Item returned = new BinaryStream(stream.getBuffer()).getNetworkItemStackDescriptor(GameVersion.V1_26_70);
        assertEquals(1, returned.getDamage());
        assertTrue(held.equalsExact(returned));
    }

    @Test
    void adventureKeepsTheBaseAbilitiesNeededForItemSpecificEdits() {
        assertTrue(player.setGamemode(Player.ADVENTURE));
        assertFalse(player.getAdventureSettings().get(AdventureSettings.Type.WORLD_IMMUTABLE));
        assertTrue(player.getAdventureSettings().get(AdventureSettings.Type.MINE));
        assertTrue(player.getAdventureSettings().get(AdventureSettings.Type.BUILD));
        assertFalse(player.getAdventureSettings().get(AdventureSettings.Type.PRIVILEGED_BUILDER));
    }

    @Test
    void adventureComponentsAcceptBlocksWithoutMatchingInventoryItems() {
        String components = """
                {"minecraft:can_destroy":{"blocks":["wheat","minecraft:lit_furnace","water","pale_oak_door","STONE"]}}
                """.trim();
        assertEquals(1, run(new GiveCommand("give"), "@s iron_pickaxe 1 0 " + components));
        assertTrue(blockNames("CanDestroy").containsAll(Set.of("minecraft:wheat", "minecraft:lit_furnace", "minecraft:water",
                "minecraft:pale_oak_door", "minecraft:stone", "minecraft:granite")));
    }

    @Test
    void adventureBlockAliasesFollowBedrockEvenWhenTheItemNamesDiffer() {
        String components = """
                {"minecraft:can_place_on":{"blocks":["anvil","tnt","brown_mushroom_block","chain","skull"]}}
                """.trim();
        assertEquals(1, run(new GiveCommand("give"), "@s glass 1 0 " + components));
        assertEquals(Set.of("minecraft:anvil", "minecraft:chipped_anvil", "minecraft:damaged_anvil",
                        "minecraft:deprecated_anvil", "minecraft:tnt", "minecraft:underwater_tnt",
                        "minecraft:brown_mushroom_block", "minecraft:iron_chain", "minecraft:skeleton_skull",
                        "minecraft:wither_skeleton_skull", "minecraft:zombie_head", "minecraft:player_head",
                        "minecraft:creeper_head", "minecraft:dragon_head", "minecraft:piglin_head"),
                blockNames("CanPlaceOn"));
    }

    @Test
    void giveCombinesComponentsAndNormalizesBlockNames() {
        String components = """
                {"minecraft:item_lock":{"mode":"lock_in_inventory"}, "minecraft:keep_on_death":{},
                 "minecraft:can_place_on":{"blocks":["stone"]}, "minecraft:can_destroy":{"blocks":["minecraft:dirt"]}}
                """.replace("\n", "");
        assertEquals(1, run(new GiveCommand("give"), "@s snowball 16 1 " + components));
        Item held = player.getInventory().getItemInHand();
        assertEquals(Item.ItemLockMode.LOCK_IN_INVENTORY, held.getItemLockMode());
        assertEquals(1, held.getNamedTag().getByte("minecraft:keep_on_death"));
        assertEquals(Set.of("minecraft:stone", "minecraft:granite", "minecraft:polished_granite", "minecraft:diorite",
                        "minecraft:polished_diorite", "minecraft:andesite", "minecraft:polished_andesite"),
                blockNames("CanPlaceOn"));
        assertEquals(Set.of("minecraft:dirt", "minecraft:coarse_dirt"), blockNames("CanDestroy"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{", "[]", "{\"unknown\":{}}", "{\"minecraft:item_lock\":{\"mode\":\"bad\"}}",
            "{\"minecraft:item_lock\":{\"mode\":\"none\"}}", "{\"minecraft:item_lock\":{\"mode\":\"LOCK_IN_SLOT\"}}",
            "{\"minecraft:can_destroy\":{\"blocks\":[]}}", "{\"minecraft:can_place_on\":{\"blocks\":[\"not_a_block\"]}}",
            "{\"minecraft:can_destroy\":{\"blocks\":[\"minecraft:stone:1\"]}}", "{\"minecraft:can_destroy\":{\"blocks\":[\"stone \"]}}",
            "{\"minecraft:can_destroy\":{\"blocks\":[\"diamond_pickaxe\"]}}", "{\"minecraft:can_destroy\":{\"blocks\":[\"bucket\"]}}",
            "{\"minecraft:keep_on_death\":true}", "{\"minecraft:keep_on_death\":{\"value\":1}}"})
    void invalidComponentsNeverGiveAnUnrestrictedItem(String components) {
        assertEquals(0, run(new GiveCommand("give"), "@s snowball 16 1 " + components));
        assertTrue(player.getInventory().getContents().isEmpty());
    }

    @Test
    void deathRetainsTaggedSlotsAndDropsOnlyOrdinaryStacks() {
        String components = "{\"minecraft:keep_on_death\":{},\"minecraft:item_lock\":{\"mode\":\"lock_in_slot\"}}";
        assertEquals(1, run(new ReplaceItemCommand("replaceitem"), "entity @s slot.hotbar 3 snowball 7 1 " + components));
        var inventory = player.getInventory();
        Item kept = inventory.getItem(3);
        assertEquals(Item.ItemLockMode.LOCK_IN_SLOT, kept.getItemLockMode());
        inventory.setItemForce(0, Item.get(Item.APPLE, 0, 2));
        inventory.setItemForce(inventory.getSize(), Item.get(Item.IRON_HELMET).setNamedTag(kept.getNamedTag()));
        player.getOffhandInventory().setItemForce(0, kept);
        assertEquals(1, player.getDrops().length);
        player.kill();
        assertTrue(inventory.getItem(0).isNull());
        assertTrue(kept.equalsExact(inventory.getItem(3)));
        assertTrue(kept.equalsExact(player.getOffhandInventory().getItem(0)));
        assertEquals(Item.IRON_HELMET, inventory.getHelmet().getId());
        var drop = ArgumentCaptor.forClass(Item.class);
        verify(level).dropItem(eq(player), drop.capture(), isNull(), eq(true), eq(40));
        assertEquals(Item.APPLE, drop.getValue().getId());
        assertEquals(2, drop.getValue().getCount());
    }

    private static final class TestPlayer extends Player {
        TestPlayer(SourceInterface source) {
            super(source, 1L, new InetSocketAddress("127.0.0.1", 19132));
            gameVersion = GameVersion.V1_26_70;
            protocol = gameVersion.getProtocol();
            username = displayName = "Alex";
            spawned = loggedIn = loginVerified = true;
            gamemode = SURVIVAL;
            health = 20;
            namedTag = new CompoundTag();
            inventory = new PlayerInventory(this);
            offhandInventory = new PlayerOffhandInventory(this);
            playerUIInventory = new PlayerUIInventory(this);
            adventureSettings = new AdventureSettings(this);
        }

        @Override
        public boolean dataPacket(DataPacket packet) {
            return true;
        }
    }
}
