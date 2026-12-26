package cn.nukkit.command.selector.args.impl;

import cn.nukkit.command.CommandSender;
import cn.nukkit.command.exceptions.SelectorSyntaxException;
import cn.nukkit.command.selector.ParseUtils;
import cn.nukkit.command.selector.SelectorType;
import cn.nukkit.command.selector.args.CachedSimpleSelectorArgument;
import cn.nukkit.command.utils.EntitySlot;
import cn.nukkit.entity.Entity;
import cn.nukkit.entity.EntityHumanType;
import cn.nukkit.entity.item.EntityArmorStand;
import cn.nukkit.inventory.EntityEquipmentInventory;
import cn.nukkit.inventory.Inventory;
import cn.nukkit.inventory.InventoryHolder;
import cn.nukkit.item.Item;
import cn.nukkit.item.RuntimeItems;
import cn.nukkit.level.Location;
import cn.nukkit.utils.Utils;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Locale;
import java.util.Set;
import java.util.function.IntPredicate;
import java.util.function.Predicate;

public final class HasItem extends CachedSimpleSelectorArgument {
    private static final Set<String> FIELDS = Set.of("item", "quantity", "data", "location", "slot");

    @Override
    public String getKeyName() {
        return "hasitem";
    }

    @Override
    public int getPriority() {
        return 2;
    }

    @Override
    protected Predicate<Entity> cache(SelectorType selectorType, CommandSender sender, Location basePos,
                                      String... arguments) throws SelectorSyntaxException {
        ParseUtils.singleArgument(arguments, getKeyName());
        String value = arguments[0];
        if (!value.startsWith("[") || !value.endsWith("]")) {
            return new Condition(value)::matches;
        }
        var conditions = new ArrayList<Condition>();
        for (String entry : value.substring(1, value.length() - 1).split("(?<=\\}),", -1)) {
            conditions.add(new Condition(entry.trim()));
        }
        return entity -> {
            for (Condition condition : conditions) {
                if (!condition.matches(entity)) return false;
            }
            return true;
        };
    }

    private static IntPredicate range(String text) throws SelectorSyntaxException {
        boolean reversed = text.startsWith("!");
        String value = reversed ? text.substring(1) : text;
        if (value.isEmpty() || value.equals("..")) {
            throw new SelectorSyntaxException("Empty hasitem range");
        }
        var bounds = Utils.fastSplit("..", value, 2);
        String lower = bounds.get(0);
        String upper = bounds.size() == 1 ? lower : bounds.get(1);
        int min = lower.isEmpty() ? Integer.MIN_VALUE : Integer.parseInt(lower);
        int max = upper.isEmpty() ? Integer.MAX_VALUE : Integer.parseInt(upper);
        return n -> (n >= min && n <= max) != reversed;
    }

    private static final class Condition {
        private final Item item;
        private final int data;
        private final IntPredicate quantity;
        private final String location;
        private final IntPredicate slot;

        Condition(String text) throws SelectorSyntaxException {
            if (!text.startsWith("{") || !text.endsWith("}")) {
                throw new SelectorSyntaxException("Expected a hasitem object");
            }
            var fields = new HashMap<String, String>();
            for (String field : text.substring(1, text.length() - 1).split(",", -1)) {
                int join = field.indexOf('=');
                if (join < 1) throw new SelectorSyntaxException("Invalid hasitem field: " + field);
                String key = field.substring(0, join).trim();
                String value = field.substring(join + 1).trim();
                if (!FIELDS.contains(key) || value.isEmpty()) {
                    throw new SelectorSyntaxException("Invalid hasitem field: " + key);
                }
                fields.put(key, value);
            }
            String name = fields.get("item");
            if (name == null) throw new SelectorSyntaxException("Missing hasitem item");
            String id = (name.contains(":") ? name : "minecraft:" + name).toLowerCase(Locale.ROOT);
            if (!id.matches("[a-z_][a-z0-9_.]*:[a-z_][a-z0-9_.]*")) {
                throw new SelectorSyntaxException("Invalid item identifier: " + name);
            }
            item = Item.fromString(id);
            if (item.isNull() && !id.equals("minecraft:air")) {
                throw new SelectorSyntaxException("Unknown item: " + name);
            }
            data = resolveData(item, fields.get("data"));
            quantity = range(fields.getOrDefault("quantity", "1.."));
            location = fields.get("location");
            if (location != null && !EntitySlot.TYPES.contains(location)) {
                throw new SelectorSyntaxException("Unknown hasitem location: " + location);
            }
            if (location == null && fields.containsKey("slot")) {
                throw new SelectorSyntaxException("hasitem slot requires location");
            }
            slot = fields.containsKey("slot") ? range(fields.get("slot")) : index -> true;
        }

        private static int resolveData(Item item, String value) {
            // BDS 中只有省略 data 才能匹配所有药水。
            int requested = value == null ? -1 : Math.max(0, Integer.parseInt(value));
            int[] variant = RuntimeItems.getLegacyFromFlattenedId(item.getNamespaceId());
            if (variant == null) return requested;
            // 物品名指定的非零变种值优先于 data。
            return variant[1] == 0 ? Math.max(0, requested) : variant[1];
        }

        boolean matches(Entity entity) {
            if (location != null) {
                EntitySlot first = EntitySlot.resolve(entity, location, 0);
                if (first == null || first.inventory() == null) return quantity.test(0);
                int size = switch (location) {
                    case "slot.hotbar" -> 9;
                    case "slot.inventory", "slot.chest", "slot.enderchest" -> first.inventory().getSize() - first.index();
                    default -> 1;
                };
                return quantity.test(count(first.inventory(), first.index(), size));
            }
            if (!(entity instanceof InventoryHolder holder) || holder.getInventory() == null) return quantity.test(0);
            Inventory inventory = holder.getInventory();
            int total = count(inventory, 0, inventory.getSize());
            if (entity instanceof EntityHumanType human) {
                total += count(inventory, inventory.getSize(), 4);
                total += count(human.getOffhandInventory(), 0, 1);
            } else if (entity instanceof EntityArmorStand stand) {
                // BDS 默认跳过盔甲架主手。
                total += count(stand.getEquipmentInventory(), EntityEquipmentInventory.OFFHAND, 1);
            }
            return quantity.test(total);
        }

        private int count(Inventory inventory, int start, int size) {
            if (inventory == null) return 0;
            int total = 0;
            for (int i = 0; i < size; i++) {
                if (!slot.test(i)) continue;
                Item stack = inventory.getItemFast(start + i);
                if (stack != null && !stack.isNull() && item.equals(stack, false, false)
                        && (data == -1 || stack.getDamage() == data)) {
                    total += stack.getCount();
                }
            }
            return total;
        }
    }
}
