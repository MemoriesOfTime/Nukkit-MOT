package cn.nukkit.block;

public enum BlockLayer {
    NORMAL,
    WATERLOGGED;

    public static BlockLayer fromOrdinal(int layer) {
        return switch (layer) {
            case 0 -> NORMAL;
            case 1 -> WATERLOGGED;
            default -> throw new IllegalArgumentException("Unknown block layer: " + layer);
        };
    }
}
