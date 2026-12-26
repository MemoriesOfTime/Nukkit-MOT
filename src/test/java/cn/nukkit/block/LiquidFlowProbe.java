package cn.nukkit.block;

public final class LiquidFlowProbe {
    private LiquidFlowProbe() {
    }

    public static int directions(BlockLiquid liquid) {
        return liquid.getOptimalFlowDirections();
    }
}
