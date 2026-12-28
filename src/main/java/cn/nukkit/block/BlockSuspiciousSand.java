package cn.nukkit.block;

import cn.nukkit.utils.BlockColor;

public class BlockSuspiciousSand extends BlockBrushable {

    public BlockSuspiciousSand() {
        this(0);
    }

    protected BlockSuspiciousSand(int meta) {
        super(meta);
    }

    @Override
    public int getId() {
        return Block.SUSPICIOUS_SAND;
    }

    @Override
    public String getName() {
        return "Suspicious Sand";
    }

    @Override
    public double getResistance() {
        return 1.25;
    }

    @Override
    public BlockColor getColor() {
        return BlockColor.SAND_BLOCK_COLOR;
    }
}
