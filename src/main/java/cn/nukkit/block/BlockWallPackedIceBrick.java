package cn.nukkit.block;

import cn.nukkit.utils.BlockColor;

/**
 * 浮冰砖墙；连接 meta 由 {@link BlockWallIndependentID} 承载，硬度必须覆盖，因为
 * {@link BlockWall#getHardness()} 依赖独立 ID 墙没有的 wall_type 属性。
 * <p>
 * Packed ice brick wall; {@link BlockWallIndependentID} owns the connection meta and hardness must be
 * overridden because {@link BlockWall#getHardness()} reads the absent wall_type property.
 */
public class BlockWallPackedIceBrick extends BlockWallIndependentID {

    public BlockWallPackedIceBrick() {
        this(0);
    }

    public BlockWallPackedIceBrick(int meta) {
        super(meta);
    }

    @Override
    public int getId() {
        return PACKED_ICE_BRICK_WALL;
    }

    @Override
    public String getIdentifier() {
        return "minecraft:packed_ice_brick_wall";
    }

    @Override
    public String getName() {
        return "Packed Ice Brick Wall";
    }

    @Override
    public double getHardness() {
        return 0.5;
    }

    @Override
    public double getResistance() {
        return 2.5;
    }

    @Override
    public BlockColor getColor() {
        return BlockColor.ICE_BLOCK_COLOR;
    }
}
