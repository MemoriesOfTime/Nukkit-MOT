package cn.nukkit.command.tree;

import cn.nukkit.MockServer;
import cn.nukkit.command.Command;
import cn.nukkit.command.CommandSender;
import cn.nukkit.command.SimpleCommandMap;
import cn.nukkit.command.data.CommandParamType;
import cn.nukkit.command.data.CommandParameter;
import cn.nukkit.command.defaults.*;
import cn.nukkit.command.tree.node.IntPositionNode;
import cn.nukkit.lang.BaseLang;
import cn.nukkit.level.Location;
import cn.nukkit.level.Position;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AdjacentPositionTest {
    private final CommandSender sender = mock(CommandSender.class);

    @BeforeAll
    static void init() {
        when(MockServer.get().getLanguage()).thenReturn(new BaseLang("eng"));
    }

    @BeforeEach
    void setUp() {
        var origin = new Location(10, 64, -20, 0, 0);
        when(sender.getLocation()).thenReturn(origin);
        when(sender.getPosition()).thenReturn(origin);
    }

    private ParamList parse(Command command, String line) {
        var args = SimpleCommandMap.parseArguments(line).toArray(String[]::new);
        var match = command.getParamTree().matchAndParse(sender, command.getName(), args);
        assertNotNull(match, command.getName() + " " + line);
        return match.getValue();
    }

    @Test
    void adjacentBlockPositionsKeepTheirOwnOffsetsAndTrailingArguments() {
        var command = new CloneCommand("clone");
        var list = parse(command, "~1~2~3~4~5~6~7~8~9 replace force");
        assertEquals(new Position(11, 66, -17), list.getResult(0));
        assertEquals(new Position(14, 69, -14), list.getResult(1));
        assertEquals(new Position(17, 72, -11), list.getResult(2));
        assertEquals("force", list.getResult(4));

        parse(command, "~~~~~~~~~");
        parse(new FillCommand("fill"), "~~~~~~ stone");
        parse(new StructureCommand("structure"), "save a ~~~~~~");
        parse(new TestForBlocksCommand("testforblocks"), "~~~~~~~~~");
        var execute = new ExecuteCommand("execute");
        var chained = parse(execute, "if blocks ~~~~~~~~~ all run say ~~~~~~");
        assertEquals("execute run say ~~~~~~", chained.getResult(6));
        parse(execute, "unless blocks ~~~~~~~~~ masked");
    }

    @Test
    void adjacentPositionsUseTheCustomNodesOwnParserAndIndex() {
        var command = new Command("custom") {};
        var shifted = new IntPositionNode() {
            @Override
            public void fill(String arg) {
                assertEquals(1, getParamList().getNodeIndex());
                super.fill(arg);
                if (hasResult()) value.x += 10;
            }
        };
        command.getCommandParameters().clear();
        command.addCommandParameters("custom", new CommandParameter[]{
                CommandParameter.newType("first", CommandParamType.BLOCK_POSITION),
                CommandParameter.newType("second", CommandParamType.BLOCK_POSITION, shifted),
                CommandParameter.newType("third", CommandParamType.BLOCK_POSITION)
        });
        command.enableParamTree();
        for (String input : new String[]{"~~~ ~~~ ~~~", "~~~~~~~~~", "~~~~ ~~~~~"}) {
            var list = parse(command, input);
            assertEquals(new Position(20, 64, -20), list.getResult(1));
            assertEquals(new Position(10, 64, -20), list.getResult(2));
        }
    }

    @Test
    void tokenCanStartAndEndInsideDifferentPositions() {
        var command = new TickingAreaCommand("tickingarea");
        var list = parse(command, "add ~1 ~2~3.5~-4.5~5 ~6 ~~~~~~");
        assertEquals(new Position(11, 66, -16.5), list.getResult(1));
        assertEquals(new Position(5.5, 69, -14), list.getResult(2));
        assertEquals("~~~~~~", list.getResult(3));
        parse(command, "add ~~~~~~");
        parse(command, "add ~~~ ~~~");
        parse(command, "add ^^^^^^");
    }

    @Test
    void rejectsExtraMissingAndMalformedAxesWithoutLeakingIntoNextParse() {
        var command = new FillCommand("fill");
        for (String bad : new String[]{"~~~~~", "~~~~~~~", "~~~x~~~", "~~~1.5~~"}) {
            assertNull(command.getParamTree().matchAndParse(sender, "fill", new String[]{bad, "stone"}), bad);
        }
        parse(command, "~~ ~~~ ~ stone");
        var single = new SetBlockCommand("setblock");
        assertNull(single.getParamTree().matchAndParse(sender, "setblock", new String[]{"~~~~", "stone"}));
        parse(single, "~~~ stone");
    }
}
