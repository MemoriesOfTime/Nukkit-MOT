package cn.nukkit.command.utils;

import cn.nukkit.entity.Entity;
import cn.nukkit.entity.EntityHumanType;
import cn.nukkit.entity.item.EntityArmorStand;
import cn.nukkit.entity.passive.EntityHorseBase;
import cn.nukkit.inventory.*;

import java.util.List;

public record EntitySlot(Inventory inventory, int index) {
    public static final List<String> TYPES = List.of(
            "slot.weapon.mainhand", "slot.weapon.offhand",
            "slot.armor.head", "slot.armor.chest", "slot.armor.legs", "slot.armor.feet", "slot.armor.body",
            "slot.hotbar", "slot.inventory", "slot.enderchest",
            "slot.saddle", "slot.armor", "slot.chest", "slot.equippable");

    public static EntitySlot resolve(Entity entity, String slotType, int slotId) {
        if (entity instanceof EntityHumanType human) {
            return resolveHumanSlot(human, slotType, slotId);
        }
        if (entity instanceof EntityArmorStand stand) {
            return resolveArmorStandSlot(stand, slotType);
        }
        if (entity instanceof EntityHorseBase horse) {
            return resolveHorseSlot(horse, slotType, slotId);
        }
        // MOT 尚未实现 minecraft:equippable，暂用 body 槽。
        if (entity instanceof InventoryHolder holder && holder.getInventory() instanceof EntityArmorInventory armor
                && ("slot.armor.body".equals(slotType) || "slot.equippable".equals(slotType))) {
            return new EntitySlot(armor, EntityArmorInventory.SLOT_BODY);
        }
        return null;
    }

    private static EntitySlot resolveHumanSlot(EntityHumanType human, String slotType, int slotId) {
        PlayerInventory inventory = human.getInventory();
        if (inventory == null) {
            return null;
        }
        return switch (slotType) {
            case "slot.weapon.mainhand" -> new EntitySlot(inventory, inventory.getHeldItemIndex());
            case "slot.weapon.offhand" -> new EntitySlot(human.getOffhandInventory(), 0);
            case "slot.armor.head" -> new EntitySlot(inventory, inventory.getSize() + EntityArmorInventory.SLOT_HEAD);
            case "slot.armor.chest" -> new EntitySlot(inventory, inventory.getSize() + EntityArmorInventory.SLOT_CHEST);
            case "slot.armor.legs" -> new EntitySlot(inventory, inventory.getSize() + EntityArmorInventory.SLOT_LEGS);
            case "slot.armor.feet" -> new EntitySlot(inventory, inventory.getSize() + EntityArmorInventory.SLOT_FEET);
            case "slot.hotbar" -> new EntitySlot(inventory, slotId);
            case "slot.inventory" -> new EntitySlot(inventory, 9 + slotId);
            case "slot.enderchest" -> new EntitySlot(human.getEnderChestInventory(), slotId);
            default -> null;
        };
    }

    private static EntitySlot resolveArmorStandSlot(EntityArmorStand stand, String slotType) {
        return switch (slotType) {
            case "slot.weapon.mainhand" -> new EntitySlot(stand.getEquipmentInventory(), EntityEquipmentInventory.MAINHAND);
            case "slot.weapon.offhand" -> new EntitySlot(stand.getEquipmentInventory(), EntityEquipmentInventory.OFFHAND);
            case "slot.armor.head" -> new EntitySlot(stand.getInventory(), EntityArmorInventory.SLOT_HEAD);
            case "slot.armor.chest" -> new EntitySlot(stand.getInventory(), EntityArmorInventory.SLOT_CHEST);
            case "slot.armor.legs" -> new EntitySlot(stand.getInventory(), EntityArmorInventory.SLOT_LEGS);
            case "slot.armor.feet" -> new EntitySlot(stand.getInventory(), EntityArmorInventory.SLOT_FEET);
            default -> null;
        };
    }

    private static EntitySlot resolveHorseSlot(EntityHorseBase horse, String slotType, int slotId) {
        HorseInventory inventory = horse.getInventory();
        if (inventory == null) {
            return null;
        }
        return switch (slotType) {
            case "slot.saddle" -> new EntitySlot(inventory, HorseInventory.SLOT_SADDLE);
            case "slot.armor" -> new EntitySlot(inventory, HorseInventory.SLOT_ARMOR);
            case "slot.chest" -> new EntitySlot(inventory, HorseInventory.SLOT_CHEST_BASE + slotId);
            default -> null;
        };
    }
}
