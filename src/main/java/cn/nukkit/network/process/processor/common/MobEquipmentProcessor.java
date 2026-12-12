package cn.nukkit.network.process.processor.common;

import cn.nukkit.GameVersion;
import cn.nukkit.Player;
import cn.nukkit.PlayerHandle;
import cn.nukkit.inventory.Inventory;
import cn.nukkit.inventory.PlayerInventory;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemSpear;
import cn.nukkit.network.process.DataPacketProcessor;
import cn.nukkit.network.process.UsingItemReceive;
import cn.nukkit.network.protocol.DataPacket;
import cn.nukkit.network.protocol.MobEquipmentPacket;
import cn.nukkit.network.protocol.ProtocolInfo;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.jetbrains.annotations.NotNull;

/**
 * @author LT_Name
 */
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MobEquipmentProcessor extends DataPacketProcessor<MobEquipmentPacket> {

    public static final MobEquipmentProcessor INSTANCE = new MobEquipmentProcessor();

    @Override
    public void handle(@NotNull PlayerHandle playerHandle, @NotNull MobEquipmentPacket pk) {
        Player player = playerHandle.player;

        if (!player.spawned || !player.isAlive()) {
            return;
        }

        Inventory inv = player.getWindowById(pk.windowId);

        if (inv == null) {
            player.getServer().getLogger().debug(player.getName() + " has no open container with window ID " + pk.windowId);
            // A reply can arrive after its window closed. It cannot change an inventory.
            return;
        }

        Item item = inv.getItem(pk.hotbarSlot);

        if (!item.equals(pk.item, false, true)) {
            Item fixItem = Item.get(item.getId(), item.getDamage(), item.getCount(), item.getCompoundTag());
            if (fixItem.equals(pk.item, false, true)) {
                inv.setItem(pk.hotbarSlot, fixItem);
            } else {
                player.getServer().getLogger().debug("Tried to equip " + pk.item + " but have " + fixItem + " in target slot");
                inv.sendContents(player);
            }
        }

        if (inv instanceof PlayerInventory) {
            PlayerInventory playerInventory = (PlayerInventory) inv;
            int previousHeldIndex = playerInventory.getHeldItemIndex();
            if (previousHeldIndex != pk.hotbarSlot) {
                player.recordClientInput();
            }
            playerInventory.equipItem(pk.hotbarSlot);
            boolean sameSpearSlot = previousHeldIndex == pk.hotbarSlot
                    && playerInventory.getItemInHandFast() instanceof ItemSpear;
            if (!sameSpearSlot && UsingItemReceive.shouldClearUsingOnMobEquipment(player.isJavaClient(),
                    player.isUsingItem(), previousHeldIndex, pk.hotbarSlot)) {
                player.setUsingItem(false);
            }
        } else {
            player.recordClientInput();
            player.setUsingItem(false);
        }
    }

    @Override
    public int getPacketId() {
        return ProtocolInfo.toNewProtocolID(ProtocolInfo.MOB_EQUIPMENT_PACKET);
    }

    @Override
    public Class<? extends DataPacket> getPacketClass() {
        return MobEquipmentPacket.class;
    }

    @Override
    public boolean isSupported(GameVersion gameVersion) {
        return gameVersion.getProtocol() >= ProtocolInfo.v1_1_0;
    }
}
