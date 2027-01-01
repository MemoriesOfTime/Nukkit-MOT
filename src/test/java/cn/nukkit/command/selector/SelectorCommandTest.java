package cn.nukkit.command.selector;

import cn.nukkit.MockServer;
import cn.nukkit.Player;
import cn.nukkit.command.defaults.ExecuteCommand;
import cn.nukkit.command.defaults.GiveCommand;
import cn.nukkit.command.defaults.ReplaceItemCommand;
import cn.nukkit.command.exceptions.SelectorSyntaxException;
import cn.nukkit.command.utils.CommandLogger;
import cn.nukkit.entity.Entity;
import cn.nukkit.entity.item.EntityArmorStand;
import cn.nukkit.inventory.*;
import cn.nukkit.item.Item;
import cn.nukkit.level.Level;
import cn.nukkit.level.Location;
import cn.nukkit.scoreboard.manager.IScoreboardManager;
import cn.nukkit.scoreboard.scoreboard.IScoreboard;
import cn.nukkit.scoreboard.scoreboard.IScoreboardLine;
import cn.nukkit.scoreboard.scorer.PlayerScorer;
import cn.nukkit.utils.Utils;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SelectorCommandTest {
    private final EntitySelectorAPI selectors = EntitySelectorAPI.getAPI();
    private final Player player = mock(Player.class);
    private final Level level = mock(Level.class);
    private final PlayerInventory inventory = mock(PlayerInventory.class);

    @BeforeAll
    static void init() {
        MockServer.init();
    }

    @BeforeEach
    void setUp() {
        when(player.getLocation()).thenReturn(new Location(0, 64, 0, 0, 0, level));
        when(level.getEntities()).thenReturn(new Entity[]{player});
        when(player.getInventory()).thenReturn(inventory);
        when(inventory.getSize()).thenReturn(36);
    }

    @Test
    void radiusIncludesBothEndpointsAndStillUsesThreeDimensionalDistance() throws SelectorSyntaxException {
        var target = mock(Entity.class);
        when(target.distanceSquared(any())).thenCallRealMethod();
        when(level.getEntities()).thenReturn(new Entity[]{target});
        target.y = 64;
        assertEquals(List.of(target), selectors.matchEntities(player, "@e[rm=0,r=0]"));
        target.x = 2;
        assertEquals(List.of(target), selectors.matchEntities(player, "@e[r=2,rm=2]"));
        target.x = target.z = 1.4;
        assertEquals(List.of(target), selectors.matchEntities(player, "@e[r=2]"));
        assertTrue(selectors.matchEntities(player, "@e[rm=2]").isEmpty());
        target.y += 0.5;
        assertTrue(selectors.matchEntities(player, "@e[r=2]").isEmpty());
        assertEquals(List.of(target), selectors.matchEntities(player, "@e[rm=2]"));
    }

    @Test
    void multiCharacterDelimiterPreservesEmptyBoundsAndLimit() {
        assertEquals(List.of("", "-1"), Utils.fastSplit("..", "..-1"));
        assertEquals(List.of("3", ""), Utils.fastSplit("..", "3.."));
        assertEquals(List.of("a", "b::c"), Utils.fastSplit("::", "a::b::c", 2));
        assertThrows(IllegalArgumentException.class, () -> Utils.fastSplit("", "abc"));
    }

    @Test
    void scoreSelectorsAndExecuteAcceptOpenAndClosedRanges() throws SelectorSyntaxException {
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        var scorer = new PlayerScorer(player);
        var line = mock(IScoreboardLine.class);
        var board = mock(IScoreboard.class);
        var manager = mock(IScoreboardManager.class);
        when(MockServer.get().getScoreboardManager()).thenReturn(manager);
        when(manager.getScoreboard("a")).thenReturn(board);
        when(manager.containScoreboard("a")).thenReturn(true);
        when(manager.getScoreboards()).thenReturn(Map.of("a", board));
        when(board.getLines()).thenReturn(Map.of(scorer, line));
        when(board.containLine(scorer)).thenReturn(true);
        when(board.getLine(scorer)).thenReturn(line);
        when(line.getScore()).thenReturn(3);
        assertEquals(List.of(player), selectors.matchEntities(player, "@a[scores={a=3..}]"));
        assertEquals(List.of(player), selectors.matchEntities(player, "@a[scores={a=3..5}]"));
        assertTrue(selectors.matchEntities(player, "@a[scores={a=!3..5}]").isEmpty());

        assertThrows(SelectorSyntaxException.class, () -> selectors.matchEntities(player, "@a[scores={a=..}]"));
        assertThrows(SelectorSyntaxException.class, () -> selectors.matchEntities(player, "@a[scores={a=1..5..8}]"));

        var execute = new ExecuteCommand("execute");
        String[] args = {"if", "score", "@p", "a", "matches", "1.."};
        var result = execute.getParamTree().matchAndParse(player, "execute", args);
        assertNotNull(result);
        assertEquals(1, execute.execute(player, "execute", result, mock(CommandLogger.class, RETURNS_SELF)));
        when(line.getScore()).thenReturn(-1);
        assertEquals(List.of(player), selectors.matchEntities(player, "@a[scores={a=..-1}]"));
        assertTrue(selectors.matchEntities(player, "@a[scores={a=3..}]").isEmpty());
    }

    @Test
    void giveMatchesTheSlotWrittenByReplaceItem() throws SelectorSyntaxException {
        PlayerInventory contents = new PlayerInventory(player);
        when(player.getInventory()).thenReturn(contents);
        when(player.getName()).thenReturn("Alex");
        var log = mock(CommandLogger.class, RETURNS_SELF);
        var replace = new ReplaceItemCommand("replaceitem");
        String[] put = {"entity", "@a", "slot.inventory", "0", "snowball", "2"};
        var write = replace.getParamTree().matchAndParse(player, "replaceitem", put);
        assertNotNull(write);
        assertEquals(1, replace.execute(player, "replaceitem", write, log));
        assertEquals(2, contents.getItem(9).getCount());
        assertTrue(matches("{item=snowball,location=slot.inventory,slot=0,quantity=2}"));

        var give = new GiveCommand("give");
        String[] args = {"@a[hasitem={item=snowball,quantity=1..}]", "snowball", "1"};
        var result = give.getParamTree().matchAndParse(player, "give", args);
        assertNotNull(result);
        assertEquals(1, give.execute(player, "give", result, log));
        assertTrue(matches("{item=snowball,quantity=3}"));
    }

    @Test
    void countsStacksOnceAndRechecksContentsAfterCaching() throws SelectorSyntaxException {
        var snowballs = Item.get(Item.SNOWBALL, 0, 2);
        when(inventory.getItemFast(0)).thenReturn(snowballs);
        when(inventory.getItemFast(11)).thenReturn(Item.get(Item.SNOWBALL, 0, 3));
        assertTrue(matches("{item=snowball,quantity=1..}"));
        assertTrue(matches("{item=minecraft:snowball,quantity=5}"));
        assertFalse(matches("{item=snowball,quantity=!3..5}"));
        snowballs.setCount(1);
        assertFalse(matches("{item=minecraft:snowball,quantity=5}"));
        assertTrue(matches("{item=apple,quantity=0}"));
    }

    @Test
    void filtersRelativeSlotsDataAndMultipleConditions() throws SelectorSyntaxException {
        when(inventory.getHeldItemIndex()).thenReturn(2);
        when(inventory.getItemFast(2)).thenReturn(Item.get(Item.APPLE));
        when(inventory.getItemFast(9)).thenReturn(Item.get(Item.WOOL, 4));
        assertTrue(matches("{item=apple,location=slot.weapon.mainhand}"));
        assertTrue(matches("{item=apple,location=slot.hotbar,slot=1..2}"));
        assertFalse(matches("{item=apple,location=slot.hotbar,slot=!2}"));
        assertTrue(matches("{item=wool,location=slot.inventory,slot=0,data=4}"));
        assertFalse(matches("{item=wool,data=2}"));
        assertTrue(matches("{item=yellow_wool}"));
        assertFalse(matches("{item=white_wool}"));
        assertFalse(matches("{item=wool}"));
        assertTrue(matches("{item=yellow_wool,data=0}"));
        assertFalse(matches("{item=red_wool,data=4}"));
        assertTrue(matches("[{item=apple},{item=yellow_wool}]"));
        assertFalse(matches("[{item=apple},{item=diamond}]"));
        when(player.containTag("test")).thenReturn(true);
        assertEquals(List.of(player), selectors.matchEntities(player,
                "@a[hasitem=[{item=apple},{item=yellow_wool}],tag=test]"));
    }

    @Test
    void includesEquipmentButOnlySearchesEnderChestExplicitly() throws SelectorSyntaxException {
        var offhand = mock(PlayerOffhandInventory.class);
        var chest = mock(PlayerEnderChestInventory.class);
        when(player.getOffhandInventory()).thenReturn(offhand);
        when(player.getEnderChestInventory()).thenReturn(chest);
        when(offhand.getSize()).thenReturn(1);
        when(chest.getSize()).thenReturn(27);
        when(offhand.getItemFast(0)).thenReturn(Item.get(Item.APPLE));
        when(inventory.getItemFast(36)).thenReturn(Item.get(Item.IRON_HELMET));
        when(chest.getItemFast(26)).thenReturn(Item.get(Item.DIAMOND));
        assertTrue(matches("{item=apple}"));
        assertTrue(matches("{item=apple,location=slot.weapon.offhand}"));
        assertTrue(matches("{item=iron_helmet}"));
        assertTrue(matches("{item=iron_helmet,location=slot.armor.head}"));
        assertFalse(matches("{item=diamond}"));
        assertTrue(matches("{item=diamond,location=slot.enderchest,slot=26}"));
    }

    @Test
    void matchesArmorStandEquipment() throws SelectorSyntaxException {
        var stand = mock(EntityArmorStand.class);
        var equipment = mock(EntityEquipmentInventory.class);
        var armor = mock(EntityArmorInventory.class);
        when(armor.getSize()).thenReturn(5);
        when(stand.getInventory()).thenReturn(armor);
        when(stand.getEquipmentInventory()).thenReturn(equipment);
        when(equipment.getItemFast(EntityEquipmentInventory.OFFHAND)).thenReturn(Item.get(Item.STICK));
        when(equipment.getItemFast(EntityEquipmentInventory.MAINHAND)).thenReturn(Item.get(Item.APPLE));
        when(level.getEntities()).thenReturn(new Entity[]{stand});
        assertEquals(List.of(stand), selectors.matchEntities(player, "@e[hasitem={item=apple,location=slot.weapon.mainhand}]"));
        assertTrue(selectors.matchEntities(player, "@e[hasitem={item=apple}]").isEmpty());
        assertEquals(List.of(stand), selectors.matchEntities(player, "@e[hasitem={item=stick}]"));
        assertEquals(List.of(stand), selectors.matchEntities(player, "@e[hasitem={item=apple,location=slot.hotbar,quantity=0}]"));
    }

    @Test
    void explicitNegativeDataMatchesZeroWhileOmittedDataAcceptsAnyPotion() throws SelectorSyntaxException {
        when(inventory.getItemFast(1)).thenReturn(Item.get(Item.POTION, 5));
        when(inventory.getItemFast(2)).thenReturn(Item.get(Item.SNOWBALL));
        assertTrue(matches("{item=potion}"));
        assertTrue(matches("{item=potion,data=5}"));
        assertFalse(matches("{item=potion,data=-1}"));
        assertFalse(matches("{item=potion,data=0}"));
        assertTrue(matches("{item=snowball,data=-1}"));
    }

    @Test
    void checksZeroQuantityEvenWhenInventoryOrSlotDoesNotExist() throws SelectorSyntaxException {
        Entity entity = mock(Entity.class);
        when(level.getEntities()).thenReturn(new Entity[]{entity});
        assertEquals(List.of(entity), selectors.matchEntities(player, "@e[hasitem={item=apple,quantity=0}]"));
        assertTrue(selectors.matchEntities(player, "@e[hasitem={item=apple}]").isEmpty());
    }

    @Test
    void lastFieldWinsWithinOneObjectButHasitemCannotBeRepeated() throws SelectorSyntaxException {
        when(inventory.getItemFast(0)).thenReturn(Item.get(Item.APPLE));
        assertTrue(matches("{item=diamond,item=apple}"));
        assertFalse(matches("{item=apple,item=diamond}"));
        assertTrue(matches("{item=apple,quantity=2,quantity=1}"));
        assertThrows(SelectorSyntaxException.class, () -> selectors.matchEntities(player,
                "@a[hasitem={item=apple},hasitem={item=diamond}]"));
        assertTrue(matches("{item=apple}"));
        assertThrows(SelectorSyntaxException.class, () -> selectors.matchEntities(player,
                "@a[hasitem={item=apple},hasitem={item=apple}]"));
    }

    @Test
    void descendingRangesAreEmptyAndAirIsNotAStack() throws SelectorSyntaxException {
        when(inventory.getItemFast(0)).thenReturn(Item.get(Item.APPLE, 0, 2));
        assertFalse(matches("{item=apple,quantity=3..1}"));
        assertTrue(matches("{item=apple,quantity=!3..1}"));
        assertFalse(matches("{item=air}"));
        assertTrue(matches("{item=air,quantity=0}"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "[]", "{quantity=1}", "{item=unknown:missing}", "{item=apple,slot=0}",
            "{item=apple,quantity=..}", "{item=apple,quantity=1..2..3}", "{item=apple,location=slot.invalid}",
            "{item=332}", "{item=apple:0}", "{item=apple,typo=1}", "[{item=apple},]"})
    void rejectsInvalidFilters(String filter) {
        assertThrows(SelectorSyntaxException.class, () -> matches(filter));
    }

    private boolean matches(String filter) throws SelectorSyntaxException {
        return selectors.matchEntities(player, "@a[hasitem=" + filter + "]").contains(player);
    }
}
