package cn.nukkit.item;

import cn.nukkit.GameVersion;
import cn.nukkit.Player;
import cn.nukkit.block.Block;
import cn.nukkit.block.BlockBrushable;
import cn.nukkit.level.Level;
import cn.nukkit.level.Sound;
import cn.nukkit.level.particle.ItemBreakParticle;
import cn.nukkit.math.BlockFace;
import cn.nukkit.network.protocol.CompletedUsingItemPacket;
import cn.nukkit.network.protocol.ProtocolInfo;

/**
 * @author glorydark
 */
public class ItemBrush extends StringItemToolBase {

    public ItemBrush() {
        super("minecraft:brush", "Brush");
    }

    @Override
    public boolean isSupportedOn(GameVersion protocolId) {
        return protocolId.getProtocol() >= ProtocolInfo.v1_20_0;
    }

    @Override
    public int getMaxDurability() {
        return ItemTool.DURABILITY_BRUSH;
    }

    @Override
    public boolean noDamageOnBreak() {
        return true;
    }

    @Override
    public boolean noDamageOnAttack() {
        return true;
    }

    @Override
    public boolean canBeActivated() {
        return true;
    }

    @Override
    public boolean canRelease() {
        return true;
    }

    @Override
    public int getUseDuration() {
        return 200;
    }

    @Override
    public boolean onRelease(Player player, int ticksUsed) {
        return true;
    }

    @Override
    public boolean onActivate(Level level, Player player, Block block, Block target, BlockFace face, double fx, double fy, double fz) {
        if (player == null || player.isSpectator() || player.protocol < ProtocolInfo.v1_20_0
                || face == null || target.isAir() || getDamage() >= getMaxDurability()) {
            return false;
        }
        if (!player.isUsingItem()) {
            player.setUsingItem(true);
        }
        if (!(target instanceof BlockBrushable brushable)) {
            if (player.isItemCoolDownEnd("brush")) {
                level.addSoundToViewers(target, Sound.BRUSH_GENERIC);
                player.setItemCoolDown(10, "brush");
            }
            return true;
        }
        if (level.getBlock(target).getId() != target.getId()) {
            return false;
        }
        if (brushable.getOrCreateBlockEntity().brush(face)) {
            complete(player);
        }
        return true;
    }

    private void complete(Player player) {
        if (player.protocol >= ProtocolInfo.v1_20_10) {
            CompletedUsingItemPacket packet = new CompletedUsingItemPacket();
            packet.itemId = getNetworkId(player.getGameVersion());
            packet.action = CompletedUsingItemPacket.ACTION_BRUSHING_COMPLETED;
            player.dataPacket(packet);
        }
        if (player.isCreative() || isUnbreakable() || isDurable()) {
            return;
        }
        setDamage(getDamage() + 1);
        if (getDamage() >= getMaxDurability()) {
            player.setUsingItem(false);
            player.level.addSoundToViewers(player, Sound.RANDOM_BREAK);
            player.level.addParticle(new ItemBreakParticle(player, this));
            setCount(0);
        }
    }
}
