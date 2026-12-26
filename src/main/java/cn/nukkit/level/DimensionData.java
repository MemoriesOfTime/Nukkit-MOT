package cn.nukkit.level;

import lombok.Data;

@Data
public class DimensionData {

    public static final DimensionData LEGACY_DIMENSION = new LegacyDimensionData();

    private final int dimensionId;
    private final int minHeight;
    private final int maxHeight;
    private final int height;

    public DimensionData(int dimensionId, int minHeight, int maxHeight) {
        this.dimensionId = dimensionId;
        this.minHeight = minHeight;
        this.maxHeight = maxHeight;

        this.height = maxHeight - minHeight + 1;
    }

    public int getSectionOffset() {
        return -this.getMinSectionY();
    }

    public int getMinSectionY() {
        return this.minHeight >> 4;
    }

    /**
     * Anvil 存档从 0 开始，网络列仍包含主世界的负高度空层。
     * <p>
     * Anvil storage starts at zero, but network columns include the Overworld's negative air sections.
     */
    public static int networkMinSectionY(DimensionData dimension) {
        return (dimension == LEGACY_DIMENSION ? DimensionEnum.OVERWORLD.getDimensionData() : dimension).getMinSectionY();
    }

    public int getMaxSectionY() {
        return this.maxHeight >> 4;
    }

    private static class LegacyDimensionData extends DimensionData {
        public LegacyDimensionData() {
            super(0, 0, 255);
        }

        @Override
        public int getHeight() {
            return DimensionEnum.OVERWORLD.getDimensionData().getHeight();
        }
    }
}
