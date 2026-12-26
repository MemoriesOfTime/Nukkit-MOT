package cn.nukkit.level.generator.structure.jigsaw;

import cn.nukkit.math.BlockFace;

/**
 * 连接点匹配：正面相对、接头/顶部兼容、源连接点的 target 与目标连接点的 name 相等。
 * <p>
 * Connector matching: opposite fronts, compatible joint/top, and the source connector's target equal
 * to the target connector's name.
 * <p>
 * 与原版一致，只检查 {@code source.target == target.name}，不检查反向：池数据里目标连接点的
 * {@code target} 指向它自己的下一个池，而不是回指父连接点。空串只匹配空串。
 * <p>
 * As in vanilla, only {@code source.target == target.name} is checked, not the reverse: in the pool
 * data a target connector's {@code target} points at its own next pool, not back at its parent. Empty
 * names only match empty names.
 */
final class JigsawMatcher {

    private JigsawMatcher() {
    }

    static boolean canAttach(JigsawConnector source, BlockFace sourceFace,
                             JigsawConnector target, BlockFace targetFace) {
        if (targetFace != sourceFace.getOpposite()) {
            return false;
        }
        if (source.jointFor(sourceFace) == JigsawJoint.ALIGNED
                && source.topFor(sourceFace) != target.topFor(targetFace)) {
            return false;
        }
        return accepts(source.target(), target.name());
    }

    private static boolean accepts(String required, String offered) {
        return required.equals(offered);
    }
}
