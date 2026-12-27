package cn.nukkit.block;

import cn.nukkit.utils.BlockColor;

public class BlockSuspiciousGravel extends BlockBrushable {

    public BlockSuspiciousGravel() {
        this(0);
    }

    protected BlockSuspiciousGravel(int meta) {
        super(meta);
    }

    @Override
    public int getId() {
        return Block.SUSPICIOUS_GRAVEL;
    }

    @Override
    public String getName() {
        return "Suspicious Gravel";
    }

    @Override
    public double getResistance() {
        return 2.5;
    }

    @Override
    public BlockColor getColor() {
        return BlockColor.GRAY_BLOCK_COLOR;
    }
}
