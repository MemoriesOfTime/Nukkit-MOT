package cn.nukkit.level.generator.structure.jigsaw;

import cn.nukkit.math.BlockFace;
import cn.nukkit.math.BlockVector3;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 连接点名字匹配：与原版一致，只比较源 target 与目标 name，空串不是通配符。
 * <p>
 * Connector name matching follows vanilla: only the source target is compared with the target name,
 * and an empty string is not a wildcard.
 */
class JigsawMatcherTest {

    @Test
    void emptyNamesOnlyMatchEmptyNames() {
        JigsawConnector openSource = connector("", "", JigsawJoint.ALIGNED, BlockFace.UP);
        JigsawConnector openTarget = connector("", "", JigsawJoint.ALIGNED, BlockFace.UP);
        assertTrue(JigsawMatcher.canAttach(openSource, BlockFace.SOUTH, openTarget, BlockFace.NORTH),
                "two unnamed connectors must attach");

        JigsawConnector named = connector("minecraft:in_connector", "", JigsawJoint.ALIGNED, BlockFace.UP);
        assertFalse(JigsawMatcher.canAttach(openSource, BlockFace.SOUTH, named, BlockFace.NORTH),
                "an empty target must not wildcard-match a named connector");
    }

    @Test
    void targetMustEqualTheTargetName() {
        JigsawConnector source = connector("", "minecraft:in_connector", JigsawJoint.ALIGNED, BlockFace.UP);
        JigsawConnector matching = connector("minecraft:in_connector", "", JigsawJoint.ALIGNED, BlockFace.UP);
        JigsawConnector other = connector("minecraft:empty", "", JigsawJoint.ALIGNED, BlockFace.UP);

        assertTrue(JigsawMatcher.canAttach(source, BlockFace.SOUTH, matching, BlockFace.NORTH));
        assertFalse(JigsawMatcher.canAttach(source, BlockFace.SOUTH, other, BlockFace.NORTH));
    }

    @Test
    void alignedConnectorsRequireTheSameTop() {
        JigsawConnector source = connector("", "", JigsawJoint.ALIGNED, BlockFace.UP);
        JigsawConnector wrongTop = connector("", "", JigsawJoint.ALIGNED, BlockFace.EAST);
        assertFalse(JigsawMatcher.canAttach(source, BlockFace.SOUTH, wrongTop, BlockFace.NORTH));

        JigsawConnector rollableSource = connector("", "", JigsawJoint.ROLLABLE, BlockFace.UP);
        assertTrue(JigsawMatcher.canAttach(rollableSource, BlockFace.SOUTH, wrongTop, BlockFace.NORTH),
                "rollable connectors ignore the top");
    }

    private static JigsawConnector connector(String name, String target, JigsawJoint joint, BlockFace top) {
        LocalConnector local = new LocalConnector(0, 0, 0, 0, 0, 0, List.of(), top, joint, name, target, "");
        return new JigsawConnector(local, new BlockVector3(0, 0, 0));
    }
}
