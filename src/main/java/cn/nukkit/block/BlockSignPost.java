package cn.nukkit.block;

import cn.nukkit.Player;
import cn.nukkit.blockentity.BlockEntity;
import cn.nukkit.blockentity.BlockEntitySign;
import cn.nukkit.event.block.SignColorChangeEvent;
import cn.nukkit.event.block.SignGlowEvent;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemDye;
import cn.nukkit.item.ItemSign;
import cn.nukkit.item.ItemTool;
import cn.nukkit.level.Level;
import cn.nukkit.level.Sound;
import cn.nukkit.math.AxisAlignedBB;
import cn.nukkit.math.BlockFace;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.Tag;
import cn.nukkit.network.protocol.LevelEventPacket;
import cn.nukkit.network.protocol.ProtocolInfo;
import cn.nukkit.utils.BlockColor;
import cn.nukkit.utils.DyeColor;
import cn.nukkit.utils.Faceable;
import org.jetbrains.annotations.NotNull;

/**
 * @author Nukkit Project Team
 */
public class BlockSignPost extends BlockTransparentMeta implements Faceable, BlockEntityHolder<BlockEntitySign> {

    public BlockSignPost() {
        this(0);
    }

    public BlockSignPost(int meta) {
        super(meta);
    }

    @Override
    public int getId() {
        return SIGN_POST;
    }

    @NotNull
    @Override
    public Class<? extends BlockEntitySign> getBlockEntityClass() {
        return BlockEntitySign.class;
    }

    @NotNull
    @Override
    public String getBlockEntityType() {
        return BlockEntity.SIGN;
    }

    @Override
    public double getHardness() {
        return 1;
    }

    @Override
    public double getResistance() {
        return 5;
    }

    @Override
    public boolean isSolid() {
        return false;
    }

    @Override
    public String getName() {
        return "Sign Post";
    }

    @Override
    public AxisAlignedBB getBoundingBox() {
        return null;
    }

    @Override
    public WaterloggingType getWaterloggingType() {
        return WaterloggingType.WHEN_PLACED_IN_WATER;
    }

    protected int getPostId() {
        return getId();
    }

    public int getWallId() {
        return WALL_SIGN;
    }

    @Override
    public boolean place(@NotNull Item item, @NotNull Block block, @NotNull Block target, @NotNull BlockFace face, double fx, double fy, double fz, Player player) {
        if (face != BlockFace.DOWN) {
            CompoundTag nbt = new CompoundTag()
                    .putString("id", BlockEntity.SIGN)
                    .putInt("x", (int) block.x)
                    .putInt("y", (int) block.y)
                    .putInt("z", (int) block.z);

            if (face == BlockFace.UP) {
                setDamage((int) Math.floor(((player.yaw + 180) * 16 / 360) + 0.5) & 0x0f);
                getLevel().setBlock(block, Block.get(getPostId(), getDamage()), true);
            } else {
                setDamage(face.getIndex());
                getLevel().setBlock(block, Block.get(getWallId(), getDamage()), true);
            }

            if (player != null) {
                nbt.putString("Creator", player.getUniqueId().toString()); //已不再使用，保留是防止有插件用
            }

            if (item.hasCustomBlockData()) {
                for (Tag aTag : item.getCustomBlockData().getAllTags()) {
                    nbt.put(aTag.getName(), aTag);
                }
            }

            BlockEntity blockEntity = BlockEntity.createBlockEntity(BlockEntity.SIGN, this.level.getChunk(block.getChunkX(), block.getChunkZ()), nbt);
            if (player != null && blockEntity instanceof BlockEntitySign blockEntitySign) {
                blockEntitySign.openEditor(player, true);
            }
            return true;
        }

        return false;
    }

    @Override
    public int onUpdate(int type) {
        if (type == Level.BLOCK_UPDATE_NORMAL) {
            if (down().getId() == Block.AIR) {
                getLevel().useBreakOn(this);

                return Level.BLOCK_UPDATE_NORMAL;
            }
        }

        return 0;
    }

    @Override
    public Item toItem() {
        return new ItemSign();
    }

    @Override
    public int getToolType() {
        return ItemTool.TYPE_AXE;
    }

    @Override
    public BlockColor getColor() {
        return BlockColor.AIR_BLOCK_COLOR;
    }

    @Override
    public BlockFace getBlockFace() {
        return BlockFace.fromIndex(this.getDamage() & 0x07);
    }

    @Override
    public boolean canBeActivated() {
        return true;
    }

    public boolean isHangingSign() {
        return false;
    }

    @Override
    public boolean onActivate(Item item, Player player) {
        if (this.level == null || !(this.level.getBlockEntity(this) instanceof BlockEntitySign sign)) {
            return false;
        }
        if (player != null && (player.isAdventure() || this.level.isDenyProtected(this, player) || sign.isEditedByOther(player))) {
            return false;
        }

        // 斧头去蜡 / Axe scrapes wax off
        if (item.isAxe() && sign.isWaxed() && (player == null || !player.isSneaking())) {
            sign.setEditorEntityRuntimeId(null);
            sign.setWaxed(false);
            sign.spawnToAll();
            this.level.addLevelEvent(this.add(0.5, 0.5, 0.5), LevelEventPacket.EVENT_PARTICLE_WAX_OFF);
            if (player != null && !player.isCreative()) {
                item.useOn(this);
            }
            return true;
        }

        // 蜜脾涂蜡 / Honeycomb waxes the sign
        if (item.getId() == Item.HONEYCOMB) {
            if (!sign.isWaxed()) {
                sign.setEditorEntityRuntimeId(null);
                sign.setWaxed(true);
                sign.spawnToAll();
                this.level.addLevelEvent(this.add(0.5, 0.5, 0.5), LevelEventPacket.EVENT_PARTICLE_WAX_ON);
                if (player != null && !player.isCreative()) {
                    item.count--;
                }
                return true;
            }
            this.level.addSound(this.add(0.5, 0.5, 0.5), Sound.BLOCK_SIGN_WAXED_INTERACT_FAIL);
            return true;
        }

        if (sign.isWaxed()) {
            this.level.addSound(this.add(0.5, 0.5, 0.5), Sound.BLOCK_SIGN_WAXED_INTERACT_FAIL);
            return true;
        }

        if (item.getId() == Item.DYE) {
            // 作用于玩家面对的那一面（1.19.80 以下只有正面）
            final boolean front = player == null || player.protocol < ProtocolInfo.v1_19_80 || isFrontSide(player);

            int meta = item.getDamage();
            if (meta == ItemDye.INK_SAC || meta == ItemDye.GLOW_INK_SAC) {
                boolean glow = meta == ItemDye.GLOW_INK_SAC;
                if (sign.isGlowing(front) == glow) {
                    // 状态未变化：视为普通右键，>=1.19.80 时弹出对应面编辑器
                    return openEditor(player, sign);
                }

                SignGlowEvent event = new SignGlowEvent(this, player, glow);
                this.level.getServer().getPluginManager().callEvent(event);
                if (event.isCancelled()) {
                    if (player != null) {
                        sign.spawnTo(player);
                    }
                    return false;
                }

                // 在实际广播前清掉残留锁，防止 >=1.19.80 客户端因 LockedForEditingBy 等于自己而意外弹窗
                sign.setEditorEntityRuntimeId(null);
                sign.setGlowing(front, glow);
                sign.spawnToAll();

                this.level.addLevelEvent(this, LevelEventPacket.EVENT_SOUND_INK_SACE_USED);

                if (player != null && (player.getGamemode() & 0x01) == 0) {
                    item.count--;
                }

                return true;
            }

            BlockColor color = DyeColor.getByDyeData(meta).getSignColor();
            if (color.equals(sign.getColor(front))) {
                return openEditor(player, sign);
            }

            SignColorChangeEvent event = new SignColorChangeEvent(this, player, color);
            this.level.getServer().getPluginManager().callEvent(event);
            if (event.isCancelled()) {
                if (player != null) {
                    sign.spawnTo(player);
                }
                return false;
            }

            sign.setEditorEntityRuntimeId(null);
            sign.setColor(front, color);
            sign.spawnToAll();

            this.level.addLevelEvent(this, LevelEventPacket.EVENT_SOUND_DYE_USED);

            if (player != null && (player.getGamemode() & 0x01) == 0) {
                item.count--;
            }

            return true;
        }

        return openEditor(player, sign);
    }

    /**
     * 再次右键告示牌时打开编辑器（仅 >=1.19.80 客户端；已涂蜡或被他人编辑中则不打开）。
     * Re-open the sign editor on right click (>=1.19.80 clients only; skipped if waxed or edited by another player).
     */
    protected boolean openEditor(Player player) {
        if (this.level == null || !(this.level.getBlockEntity(this) instanceof BlockEntitySign sign)) {
            return false;
        }
        return openEditor(player, sign);
    }

    protected boolean openEditor(Player player, BlockEntitySign sign) {
        if (player == null || player.isSneaking() || player.protocol < ProtocolInfo.v1_19_80) {
            return false;
        }
        if (sign.isWaxed() || player.isAdventure() || this.level.isDenyProtected(this, player) || sign.isEditedByOther(player)) {
            return false;
        }
        sign.openEditor(player, isFrontSide(player));
        return true;
    }

    protected boolean isFrontSide(Player player) {
        return this.isFrontSide(player, (this.getDamage() & 0x0f) * 22.5, 0.0);
    }

    protected boolean isFrontSide(Player player, double frontYawDegrees, double boardOffset) {
        double yaw = Math.toRadians(frontYawDegrees);
        // 站立/悬挂/墙上告示牌共用角度判断，wall sign 可传入负 boardOffset 对齐靠墙偏移
        return (player.z - this.z - 0.5) * Math.cos(yaw)
                - (player.x - this.x - 0.5) * Math.sin(yaw) >= boardOffset;
    }
}
