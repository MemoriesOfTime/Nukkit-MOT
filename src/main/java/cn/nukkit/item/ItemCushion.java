package cn.nukkit.item;

import cn.nukkit.GameVersion;
import cn.nukkit.Player;
import cn.nukkit.block.Block;
import cn.nukkit.entity.Entity;
import cn.nukkit.entity.item.EntityCushion;
import cn.nukkit.level.Level;
import cn.nukkit.math.AxisAlignedBB;
import cn.nukkit.math.BlockFace;
import cn.nukkit.math.SimpleAxisAlignedBB;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.network.protocol.ProtocolInfo;
import cn.nukkit.utils.DyeColor;

/**
 * 垫子物品的公共实现，放下后生成 {@link EntityCushion}；每种颜色由子类提供标识符。
 * <p>
 * Shared cushion item that places an {@link EntityCushion}; each color supplies its identifier through a subclass.
 */
public abstract class ItemCushion extends StringItemBase {

    private final DyeColor color;

    protected ItemCushion(String namespaceId, String name, DyeColor color) {
        super(namespaceId, name);
        this.color = color;
    }

    public static Item of(DyeColor color) {
        return switch (color) {
            case WHITE -> new ItemCushionWhite();
            case LIGHT_GRAY -> new ItemCushionLightGray();
            case GRAY -> new ItemCushionGray();
            case BLACK -> new ItemCushionBlack();
            case BROWN -> new ItemCushionBrown();
            case RED -> new ItemCushionRed();
            case ORANGE -> new ItemCushionOrange();
            case YELLOW -> new ItemCushionYellow();
            case LIME -> new ItemCushionLime();
            case GREEN -> new ItemCushionGreen();
            case CYAN -> new ItemCushionCyan();
            case LIGHT_BLUE -> new ItemCushionLightBlue();
            case BLUE -> new ItemCushionBlue();
            case PURPLE -> new ItemCushionPurple();
            case MAGENTA -> new ItemCushionMagenta();
            case PINK -> new ItemCushionPink();
        };
    }

    public DyeColor getColor() {
        return this.color;
    }

    @Override
    public int getMaxStackSize() {
        return 16;
    }

    @Override
    public boolean isSupportedOn(GameVersion protocolId) {
        return protocolId.getProtocol() >= ProtocolInfo.v1_26_40;
    }

    @Override
    public boolean canBeActivated() {
        return true;
    }

    @Override
    public boolean onActivate(Level level, Player player, Block block, Block target, BlockFace face, double fx, double fy, double fz) {
        if (player.isAdventure() || face != BlockFace.UP) {
            return false;
        }

        double placementY = getPlacementY(target, block);
        SimpleAxisAlignedBB space = new SimpleAxisAlignedBB(block.x, placementY, block.z,
                block.x + 1, placementY + 1, block.z + 1);
        for (Entity nearby : level.getNearbyEntities(space)) {
            if (nearby instanceof EntityCushion) {
                return false;
            }
        }

        CompoundTag nbt = Entity.getDefaultNBT(block.add(0.5, placementY - block.getY(), 0.5), null, 0f, 0f)
                .putByte("Color", this.color.getDyeData());

        Entity entity = Entity.createEntity(EntityCushion.NETWORK_ID, block.getChunk(), nbt);
        if (entity == null) {
            return false;
        }

        entity.spawnToAll();

        if (!player.isCreative()) {
            player.getInventory().decreaseCount(player.getInventory().getHeldItemIndex());
        }
        return true;
    }

    /**
     * 垫子放在点击方块的实际顶面上，半砖/楼梯等非满方块不能按邻块底部计算。
     * <p>
     * The cushion sits on the clicked block's real top surface; partial blocks must not use the adjacent block's base.
     */
    static double getPlacementY(Block target, Block block) {
        AxisAlignedBB bounds = target.getBoundingBox();
        return bounds == null ? block.getY() : bounds.getMaxY();
    }
}
