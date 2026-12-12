package cn.nukkit.block;

import cn.nukkit.Player;
import cn.nukkit.blockentity.BlockEntityJigsaw;
import cn.nukkit.item.Item;
import cn.nukkit.math.BlockFace;
import cn.nukkit.utils.BlockColor;
import cn.nukkit.utils.Faceable;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * 拼图方块：facing_direction 占 meta 低 3 位，标准调色板另用 bit3-4 表示 rotation，data 6/7 不存在；
 * 本类只暴露朝向。NetEase 819/860 的 26 个槽按 6 个朝向连续排布，与本布局不同。
 * <p>
 * Jigsaw block: facing_direction occupies the low three meta bits and bits 3-4 are rotation in the
 * standard palettes; only facing is exposed here. NetEase 819/860 pack their slots differently.
 */
public class BlockJigsaw extends BlockSolidMeta implements Faceable, BlockEntityHolder<BlockEntityJigsaw> {

    private static final int FACING_MASK = 0x07;
    private static final int FACING_COUNT = 6;

    public BlockJigsaw() {
        this(0);
    }

    public BlockJigsaw(int meta) {
        super(meta);
    }

    @Override
    public int getId() {
        return JIGSAW;
    }

    @Override
    public String getName() {
        return "Jigsaw";
    }

    public int getFacingDirection() {
        int data = this.getDamage() & FACING_MASK;
        return data < FACING_COUNT ? data : 0;
    }

    public void setFacingDirection(int direction) {
        this.setDamage(direction & FACING_MASK);
    }

    @Override
    public BlockFace getBlockFace() {
        return BlockFace.fromIndex(this.getFacingDirection());
    }

    @Override
    public void setBlockFace(BlockFace face) {
        this.setFacingDirection(face.getIndex());
    }

    // BDS 数据：硬度 -1 只阻止生存破坏，创造仍可移除；抗爆 3600000。
    // BDS data: hardness -1 blocks survival breaks only; blast resistance 3600000.
    @Override
    public double getHardness() {
        return -1;
    }

    @Override
    public double getResistance() {
        return 3600000;
    }

    @Override
    public boolean isBreakable(Item item) {
        return false;
    }

    @Override
    public boolean canHarvestWithHand() {
        return false;
    }

    @Override
    public boolean canBePushed() {
        return false;
    }

    @Override
    public boolean canBePulled() {
        return false;
    }

    @Override
    public BlockColor getColor() {
        return BlockColor.LIGHT_GRAY_BLOCK_COLOR;
    }

    @Override
    public @NotNull Class<? extends BlockEntityJigsaw> getBlockEntityClass() {
        return BlockEntityJigsaw.class;
    }

    @Override
    public @NotNull String getBlockEntityType() {
        return BlockEntityJigsaw.TYPE;
    }

    @Override
    public boolean place(@NotNull Item item, @NotNull Block block, @NotNull Block target, @NotNull BlockFace face,
                         double fx, double fy, double fz, @Nullable Player player) {
        if (player == null) {
            return BlockEntityHolder.setBlockAndCreateEntity(this, true, true) != null;
        }
        // 与允许/拒绝方块一致：生存玩家不能放置无法破坏的方块。
        // Same as allow/deny: survival players must not place unbreakable blocks.
        if (!player.isCreative() || !player.isOp()) {
            return false;
        }
        if (Math.abs(player.x - this.x) < 2 && Math.abs(player.z - this.z) < 2) {
            double eyeY = player.y + player.getEyeHeight();
            if (eyeY - this.y > 2) {
                this.setBlockFace(BlockFace.UP);
            } else if (this.y - eyeY > 0) {
                this.setBlockFace(BlockFace.DOWN);
            } else {
                this.setBlockFace(player.getHorizontalFacing().getOpposite());
            }
        } else {
            this.setBlockFace(player.getHorizontalFacing().getOpposite());
        }
        return BlockEntityHolder.setBlockAndCreateEntity(this, true, true) != null;
    }
}
