package cn.nukkit.command.defaults;

import cn.nukkit.blockentity.BlockEntity;
import cn.nukkit.blockentity.BlockEntityContainer;
import cn.nukkit.command.CommandSender;
import cn.nukkit.command.data.CommandEnum;
import cn.nukkit.command.data.CommandParamType;
import cn.nukkit.command.data.CommandParameter;
import cn.nukkit.command.data.GenericParameter;
import cn.nukkit.command.tree.ParamList;
import cn.nukkit.command.tree.node.RemainStringNode;
import cn.nukkit.command.utils.CommandLogger;
import cn.nukkit.entity.Entity;
import cn.nukkit.entity.EntityHumanType;
import cn.nukkit.entity.item.EntityArmorStand;
import cn.nukkit.entity.passive.EntityHorseBase;
import cn.nukkit.inventory.*;
import cn.nukkit.item.Item;
import cn.nukkit.level.Level;
import cn.nukkit.level.Position;
import cn.nukkit.math.Vector3;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;
import cn.nukkit.nbt.tag.StringTag;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 基岩版 /replaceitem：把方块容器或实体槽位中的物品替换为指定物品。
 * <p>
 * slot.chest 只在实体真有 chest 容器时可用（MOT 仅带箱的 EntityDonkey 有 15 格）；骡、羊驼与普通马没有，
 * 原版骡 15 格、羊驼按 strength 取 3/6/9/12/15 格均未实现，这些实体上的 slot.chest 报 noChestSlot。
 * <p>
 * Bedrock /replaceitem: replaces the item in a block container slot or an entity slot.
 * <p>
 * slot.chest needs a real chest container (in MOT only a chested EntityDonkey has one, 15 slots); mules, llamas
 * and plain horses have none because the vanilla sizes are unimplemented, so slot.chest reports noChestSlot.
 */
public class ReplaceItemCommand extends VanillaCommand {

    private static final int MAX_AMOUNT = 64;
    private static final int MAX_HOTBAR_SLOT = 8;
    private static final int MAX_MAIN_INVENTORY_SLOT = 26;
    private static final int MAX_ENDER_CHEST_SLOT = 26;
    private static final String SLOT_CONTAINER = "slot.container";

    private static final List<String> SLOT_TYPES = List.of(
            "slot.weapon.mainhand", "slot.weapon.offhand",
            "slot.armor.head", "slot.armor.chest", "slot.armor.legs", "slot.armor.feet", "slot.armor.body",
            "slot.hotbar", "slot.inventory", "slot.enderchest",
            "slot.saddle", "slot.armor", "slot.chest", "slot.equippable");

    public ReplaceItemCommand(String name) {
        super(name, "commands.replaceitem.description", "commands.replaceitem.usage");
        this.setPermission("nukkit.command.replaceitem");
        CommandEnum slotTypes = new CommandEnum("EntityEquipmentSlot", SLOT_TYPES);
        this.commandParameters.clear();
        this.commandParameters.put("block", blockParameters(false));
        this.commandParameters.put("block-oldItemHandling", blockParameters(true));
        this.commandParameters.put("entity", entityParameters(slotTypes, false));
        this.commandParameters.put("entity-oldItemHandling", entityParameters(slotTypes, true));
        this.enableParamTree();
    }

    private static CommandParameter[] blockParameters(boolean withOldItemHandling) {
        List<CommandParameter> parameters = new ArrayList<>();
        parameters.add(CommandParameter.newEnum("block", new CommandEnum("ReplaceItemBlock", "block")));
        parameters.add(CommandParameter.newType("position", CommandParamType.POSITION));
        parameters.add(CommandParameter.newEnum(SLOT_CONTAINER, new CommandEnum("ReplaceItemSlotContainer", SLOT_CONTAINER)));
        parameters.add(CommandParameter.newType("slotId", CommandParamType.INT));
        if (withOldItemHandling) {
            parameters.add(oldItemHandlingParameter());
        }
        parameters.add(GenericParameter.ITEM_NAME.get(false));
        parameters.add(CommandParameter.newType("amount", true, CommandParamType.INT));
        parameters.add(CommandParameter.newType("data", true, CommandParamType.INT));
        parameters.add(CommandParameter.newType("components", true, CommandParamType.JSON, new RemainStringNode()));
        return parameters.toArray(new CommandParameter[0]);
    }

    private static CommandParameter[] entityParameters(CommandEnum slotTypes, boolean withOldItemHandling) {
        List<CommandParameter> parameters = new ArrayList<>();
        parameters.add(CommandParameter.newEnum("entity", new CommandEnum("ReplaceItemEntity", "entity")));
        parameters.add(CommandParameter.newType("target", CommandParamType.TARGET));
        parameters.add(CommandParameter.newEnum("slotType", slotTypes));
        parameters.add(CommandParameter.newType("slotId", CommandParamType.INT));
        if (withOldItemHandling) {
            parameters.add(oldItemHandlingParameter());
        }
        parameters.add(GenericParameter.ITEM_NAME.get(false));
        parameters.add(CommandParameter.newType("amount", true, CommandParamType.INT));
        parameters.add(CommandParameter.newType("data", true, CommandParamType.INT));
        parameters.add(CommandParameter.newType("components", true, CommandParamType.JSON, new RemainStringNode()));
        return parameters.toArray(new CommandParameter[0]);
    }

    private static CommandParameter oldItemHandlingParameter() {
        return CommandParameter.newEnum("oldItemHandling", new CommandEnum("ReplaceMode", "destroy", "keep"));
    }

    @Override
    public int execute(CommandSender sender, String commandLabel, Map.Entry<String, ParamList> result, CommandLogger log) {
        ParamList list = result.getValue();
        String overload = result.getKey();
        boolean blockForm = overload.startsWith("block");
        boolean withOldItemHandling = overload.endsWith("-oldItemHandling");
        int itemIndex = withOldItemHandling ? 5 : 4;

        Item item = list.getResult(itemIndex);
        if (list.hasResult(itemIndex + 1)) {
            int amount = list.getResult(itemIndex + 1);
            // position 参数占 3 个 token，使 amount 的原始 token 下标随重载偏移
            // The position parameter occupies three tokens, shifting the raw amount token index per overload
            int amountArgIndex = itemIndex + (blockForm ? 3 : 1);
            if (amount < 1) {
                log.addNumTooSmall(amountArgIndex, 1).output();
                return 0;
            }
            if (amount > MAX_AMOUNT) {
                log.addError("commands.generic.num.tooBig", log.args()[amountArgIndex], " " + MAX_AMOUNT).output();
                return 0;
            }
            item.setCount(amount);
        }
        if (list.hasResult(itemIndex + 2)) {
            item.setDamage(Math.max(0, list.getResult(itemIndex + 2)));
        }
        if (list.hasResult(itemIndex + 3)) {
            String error = applyComponents(item, list.getResult(itemIndex + 3));
            if (error != null) {
                log.addError("commands.replaceitem.tagError", error).output();
                return 0;
            }
        }

        int slotId = list.getResult(3);
        boolean keep = withOldItemHandling && "keep".equals(list.getResult(4));
        if (blockForm) {
            return replaceInBlock(list.getResult(1), new Replacement(SLOT_CONTAINER, slotId, item, keep), log);
        }
        return replaceInEntities(list.getResult(1), new Replacement(list.getResult(2), slotId, item, keep), log);
    }

    private int replaceInBlock(Position position, Replacement replacement, CommandLogger log) {
        Level level = position.getLevel();
        if (level == null || !level.isYInRange(position.getFloorY())) {
            log.addOutOfWorld().output();
            return 0;
        }
        int x = position.getFloorX();
        int y = position.getFloorY();
        int z = position.getFloorZ();
        BlockEntity blockEntity = level.getBlockEntityIfLoaded(new Vector3(x, y, z));
        // 命令方块和结构方块也暴露服务端库存，但它们不是容器
        // Command and structure blocks expose server-side inventories but are not containers
        Inventory inventory = blockEntity instanceof BlockEntityContainer && blockEntity instanceof InventoryHolder holder
                ? holder.getInventory() : null;
        if (inventory == null) {
            log.addError("commands.replaceitem.noContainer", x + ", " + y + ", " + z).output();
            return 0;
        }
        if (replacement.slotId() < 0 || replacement.slotId() >= inventory.getSize()) {
            log.addError("commands.replaceitem.badSlotNumber", String.valueOf(replacement.slotId()),
                    "0", String.valueOf(inventory.getSize() - 1)).output();
            return 0;
        }
        if (!write(new SlotRef(inventory, replacement.slotId()), replacement, log)) {
            log.output();
            return 0;
        }
        log.addSuccess("commands.replaceitem.success", replacement.slotType(), String.valueOf(replacement.slotId()),
                String.valueOf(replacement.item().getCount()), replacement.item().getDisplayName()).output();
        return 1;
    }

    private int replaceInEntities(List<Entity> targets, Replacement replacement, CommandLogger log) {
        if (targets.isEmpty()) {
            log.addNoTargetMatch().output();
            return 0;
        }
        int success = 0;
        for (Entity entity : targets) {
            if (replaceEntitySlot(entity, replacement, log)) {
                success++;
            }
        }
        log.successCount(success).output();
        return success;
    }

    private static boolean replaceEntitySlot(Entity entity, Replacement replacement, CommandLogger log) {
        if (!checkSlotNumber(entity, replacement, log)) {
            return false;
        }
        SlotRef slot = resolveSlot(entity, replacement.slotType(), replacement.slotId());
        if (slot == null) {
            logReplacementFailure(replacement, log);
            return false;
        }
        if (!write(slot, replacement, log)) {
            return false;
        }
        log.addSuccess("commands.replaceitem.success.entity", replacement.slotType(), String.valueOf(replacement.slotId()),
                entity.getName(), String.valueOf(replacement.item().getCount()), replacement.item().getDisplayName());
        return true;
    }

    private static boolean checkSlotNumber(Entity entity, Replacement replacement, CommandLogger log) {
        int slotId = replacement.slotId();
        if ("slot.chest".equals(replacement.slotType())) {
            int chestSize = chestSize(entity);
            // 没有 chest 容器就没有可写入的槽位，这与 slotId 越界是两回事
            // Without a chest container there is no slot to write, which is not the same as an out-of-range slotId
            if (chestSize == 0) {
                log.addError("commands.replaceitem.noChestSlot", entity.getName());
                return false;
            }
            return checkRange(slotId, chestSize - 1, log);
        }
        Integer maxSlot = maxSlotId(replacement.slotType());
        return maxSlot == null || checkRange(slotId, maxSlot, log);
    }

    private static boolean checkRange(int slotId, int maxSlot, CommandLogger log) {
        if (slotId >= 0 && slotId <= maxSlot) {
            return true;
        }
        log.addError("commands.replaceitem.badSlotNumber", String.valueOf(slotId), "0", String.valueOf(maxSlot));
        return false;
    }

    private static int chestSize(Entity entity) {
        if (entity instanceof EntityHorseBase horse && horse.getInventory() != null) {
            return horse.getInventory().getChestSize();
        }
        return 0;
    }

    /**
     * 固定格数类型（hotbar/inventory/enderchest）的 slotId 上限；单槽类型返回 null，原版忽略其 slotId。
     * <p>
     * slotId bound for the fixed-size types; single-slot types return null because vanilla ignores their slotId.
     */
    private static Integer maxSlotId(String slotType) {
        return switch (slotType) {
            case "slot.hotbar" -> MAX_HOTBAR_SLOT;
            case "slot.inventory" -> MAX_MAIN_INVENTORY_SLOT;
            case "slot.enderchest" -> MAX_ENDER_CHEST_SLOT;
            default -> null;
        };
    }

    private static SlotRef resolveSlot(Entity entity, String slotType, int slotId) {
        if (entity instanceof EntityHumanType human) {
            return resolveHumanSlot(human, slotType, slotId);
        }
        if (entity instanceof EntityArmorStand stand) {
            return resolveArmorStandSlot(stand, slotType);
        }
        if (entity instanceof EntityHorseBase horse) {
            return resolveHorseSlot(horse, slotType, slotId);
        }
        // 狼铠与快乐恶魂挽具共用 body 槽；MOT 没有 minecraft:equippable 组件模型，映射到同一槽位
        // Wolf armor and happy ghast harness share the body slot; MOT has no minecraft:equippable component model, so slot.equippable maps here
        if (entity instanceof InventoryHolder holder && holder.getInventory() instanceof EntityArmorInventory armor
                && ("slot.armor.body".equals(slotType) || "slot.equippable".equals(slotType))) {
            return new SlotRef(armor, EntityArmorInventory.SLOT_BODY);
        }
        return null;
    }

    private static SlotRef resolveHumanSlot(EntityHumanType human, String slotType, int slotId) {
        PlayerInventory inventory = human.getInventory();
        if (inventory == null) {
            return null;
        }
        // 玩家背包 36-39 依次为头盔、胸甲、护腿、靴子，与 EntityArmorInventory 的槽位顺序一致
        // Player inventory 36-39 hold helmet, chestplate, leggings and boots, matching EntityArmorInventory order
        return switch (slotType) {
            case "slot.weapon.mainhand" -> new SlotRef(inventory, inventory.getHeldItemIndex());
            case "slot.weapon.offhand" -> new SlotRef(human.getOffhandInventory(), 0);
            case "slot.armor.head" -> new SlotRef(inventory, inventory.getSize() + EntityArmorInventory.SLOT_HEAD);
            case "slot.armor.chest" -> new SlotRef(inventory, inventory.getSize() + EntityArmorInventory.SLOT_CHEST);
            case "slot.armor.legs" -> new SlotRef(inventory, inventory.getSize() + EntityArmorInventory.SLOT_LEGS);
            case "slot.armor.feet" -> new SlotRef(inventory, inventory.getSize() + EntityArmorInventory.SLOT_FEET);
            case "slot.hotbar" -> new SlotRef(inventory, slotId);
            case "slot.inventory" -> new SlotRef(inventory, 9 + slotId);
            case "slot.enderchest" -> new SlotRef(human.getEnderChestInventory(), slotId);
            default -> null;
        };
    }

    private static SlotRef resolveArmorStandSlot(EntityArmorStand stand, String slotType) {
        return switch (slotType) {
            case "slot.weapon.mainhand" -> new SlotRef(stand.getEquipmentInventory(), EntityEquipmentInventory.MAINHAND);
            case "slot.weapon.offhand" -> new SlotRef(stand.getEquipmentInventory(), EntityEquipmentInventory.OFFHAND);
            case "slot.armor.head" -> new SlotRef(stand.getInventory(), EntityArmorInventory.SLOT_HEAD);
            case "slot.armor.chest" -> new SlotRef(stand.getInventory(), EntityArmorInventory.SLOT_CHEST);
            case "slot.armor.legs" -> new SlotRef(stand.getInventory(), EntityArmorInventory.SLOT_LEGS);
            case "slot.armor.feet" -> new SlotRef(stand.getInventory(), EntityArmorInventory.SLOT_FEET);
            default -> null;
        };
    }

    private static SlotRef resolveHorseSlot(EntityHorseBase horse, String slotType, int slotId) {
        HorseInventory inventory = horse.getInventory();
        if (inventory == null) {
            return null;
        }
        return switch (slotType) {
            case "slot.saddle" -> new SlotRef(inventory, HorseInventory.SLOT_SADDLE);
            case "slot.armor" -> new SlotRef(inventory, HorseInventory.SLOT_ARMOR);
            case "slot.chest" -> new SlotRef(inventory, HorseInventory.SLOT_CHEST_BASE + slotId);
            default -> null;
        };
    }

    private static boolean write(SlotRef slot, Replacement replacement, CommandLogger log) {
        if (replacement.keep() && !slot.inventory().getItem(slot.index()).isNull()) {
            log.addError("commands.replaceitem.keepFailed", replacement.slotType(), String.valueOf(replacement.slotId()));
            return false;
        }
        if (!slot.inventory().setItem(slot.index(), replacement.item().clone())) {
            logReplacementFailure(replacement, log);
            return false;
        }
        return true;
    }

    private static void logReplacementFailure(Replacement replacement, CommandLogger log) {
        log.addError("commands.replaceitem.failed", replacement.slotType(), String.valueOf(replacement.slotId()),
                String.valueOf(replacement.item().getCount()), replacement.item().getDisplayName());
    }

    private static String applyComponents(Item item, String json) {
        JsonObject components;
        try {
            JsonElement parsed = JsonParser.parseString(json);
            if (!parsed.isJsonObject()) {
                return "expected a JSON object";
            }
            components = parsed.getAsJsonObject();
        } catch (JsonParseException e) {
            return e.getMessage() == null ? "invalid JSON" : e.getMessage();
        }
        for (Map.Entry<String, JsonElement> component : components.entrySet()) {
            String key = component.getKey();
            String name = key.startsWith("minecraft:") ? key.substring("minecraft:".length()) : key;
            String error = switch (name) {
                case "can_place_on" -> applyBlockList(item, component.getValue(), "CanPlaceOn");
                case "can_destroy" -> applyBlockList(item, component.getValue(), "CanDestroy");
                case "item_lock" -> applyItemLock(item, component.getValue());
                // MOT 没有 keep_on_death 模型，写入标签也不会生效，因此明确报错而不是静默丢弃
                // MOT has no keep_on_death model, so the tag would have no effect; fail loudly instead of dropping it
                case "keep_on_death" -> "minecraft:keep_on_death is not supported by this server";
                default -> "unknown component " + key;
            };
            if (error != null) {
                return error;
            }
        }
        return null;
    }

    private static String applyBlockList(Item item, JsonElement component, String nbtKey) {
        if (!component.isJsonObject()) {
            return nbtKey + " needs an object with a blocks array";
        }
        JsonElement blocks = component.getAsJsonObject().get("blocks");
        if (blocks == null || !blocks.isJsonArray()) {
            return nbtKey + " needs an object with a blocks array";
        }
        ListTag<StringTag> list = new ListTag<>(nbtKey);
        for (JsonElement block : blocks.getAsJsonArray()) {
            if (!block.isJsonPrimitive() || !block.getAsJsonPrimitive().isString()) {
                return nbtKey + " blocks must be identifiers";
            }
            String id = block.getAsString();
            list.add(new StringTag("", id.indexOf(':') < 0 ? "minecraft:" + id : id));
        }
        CompoundTag namedTag = item.getNamedTag();
        if (namedTag == null) {
            namedTag = new CompoundTag();
        }
        namedTag.put(nbtKey, list);
        item.setNamedTag(namedTag);
        return null;
    }

    private static String applyItemLock(Item item, JsonElement component) {
        if (!component.isJsonObject()) {
            return "minecraft:item_lock needs a mode";
        }
        JsonElement mode = component.getAsJsonObject().get("mode");
        if (mode == null || !mode.isJsonPrimitive()) {
            return "minecraft:item_lock needs a mode";
        }
        switch (mode.getAsString().toLowerCase(Locale.ROOT)) {
            case "lock_in_slot" -> item.setItemLockMode(Item.ItemLockMode.LOCK_IN_SLOT);
            case "lock_in_inventory" -> item.setItemLockMode(Item.ItemLockMode.LOCK_IN_INVENTORY);
            case "none" -> item.setItemLockMode(Item.ItemLockMode.NONE);
            default -> {
                return "unknown minecraft:item_lock mode " + mode.getAsString();
            }
        }
        return null;
    }

    private record SlotRef(Inventory inventory, int index) {
    }

    private record Replacement(String slotType, int slotId, Item item, boolean keep) {
    }
}
