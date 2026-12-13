/*
 * https://PowerNukkit.org - The Nukkit you know but Powerful!
 * Copyright (C) 2021  José Roberto de Araújo Júnior
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */

package cn.nukkit.inventory.transaction;

import cn.nukkit.Player;
import cn.nukkit.event.inventory.SmithingTableEvent;
import cn.nukkit.inventory.Inventory;
import cn.nukkit.inventory.SmithingInventory;
import cn.nukkit.inventory.transaction.action.CreativeInventoryAction;
import cn.nukkit.inventory.transaction.action.InventoryAction;
import cn.nukkit.inventory.transaction.action.SlotChangeAction;
import cn.nukkit.inventory.transaction.action.SmithingItemAction;
import cn.nukkit.item.Item;

import java.util.ArrayList;
import java.util.List;

/**
 * @author joserobjr
 * @since 2021-05-16
 */
public class SmithingTransaction extends InventoryTransaction {

    private Item equipmentItem;
    private Item ingredientItem;
    private Item templateItem;
    private Item outputItem;
    private final List<Item> outputItemCheck = new ArrayList<>();

    public SmithingTransaction(Player source, List<InventoryAction> actions) {
        super(source, actions);

        for (InventoryAction action : actions) {
            if (action instanceof SlotChangeAction slotChangeAction) {
                if (!(slotChangeAction.getInventory() instanceof SmithingInventory)) {
                    this.outputItemCheck.add(slotChangeAction.getTargetItemUnsafe());
                }
            }
        }
    }

    @Override
    public void addAction(InventoryAction action) {
        super.addAction(action);
        if (action instanceof SmithingItemAction) {
            switch (((SmithingItemAction) action).getType()) {
                case 0 -> // input
                    this.equipmentItem = action.getTargetItem();
                case 1 -> // ingredient
                    this.ingredientItem = action.getTargetItem();
                case 2 -> // result
                    this.outputItem = action.getSourceItem();
                case 3 -> // template
                    this.templateItem = action.getTargetItem();
            }
        } else if (action instanceof CreativeInventoryAction creativeAction && this.source.isCreative()) {
            switch (creativeAction.getActionType()) {
                case CreativeInventoryAction.TYPE_DELETE_ITEM -> {
                    if (actions.size() == 7) {
                        this.equipmentItem = action.getTargetItem();
                    }
                }
                case CreativeInventoryAction.TYPE_CREATE_ITEM -> {
                    if (actions.size() == 8) {
                        this.outputItem = action.getSourceItem();
                    }
                }
            }
        }
    }

    @Override
    public boolean canExecute() {
        if (!(matchItems(true, false) && !this.invalid && !this.actions.isEmpty())) {
            return false;
        }

        Inventory inventory = getSource().getWindowById(Player.SMITHING_WINDOW_ID);
        if (!(inventory instanceof SmithingInventory smithingInventory)) {
            return false;
        }
        if (outputItem == null || outputItem.isNull() ||
                ((equipmentItem == null || equipmentItem.isNull()) && (ingredientItem == null || ingredientItem.isNull()) && (templateItem == null || templateItem.isNull()))) {
            return false;
        }

        for (Item check : this.outputItemCheck) {
            if (check != null && !check.isNull() && !this.outputItem.equals(check)) {
                source.getServer().getLogger().debug("Illegal output");
                return false;
            }
        }

        Item air = Item.get(0);
        Item ingredient = ingredientItem != null ? ingredientItem : air;
        Item template = templateItem != null ? templateItem : air;

        return equipmentItem.equals(smithingInventory.getEquipment(), true, true)
                && ingredient.equals(smithingInventory.getIngredient(), true, true)
                && template.equals(smithingInventory.getTemplate(), true, true)
                && outputItem.equals(smithingInventory.getResult(), true, true);
    }

    @Override
    public boolean execute() {
        if (this.invalid || this.hasExecuted() || !this.canExecute()) {
            this.source.removeAllWindows(false);
            this.sendInventories();
            return false;
        }
        SmithingInventory inventory = (SmithingInventory) getSource().getWindowById(Player.SMITHING_WINDOW_ID);
        Item air = Item.get(0);
        Item equipment = equipmentItem != null? equipmentItem : air;
        Item ingredient = ingredientItem != null? ingredientItem : air;
        Item template = templateItem != null? templateItem : air;
        Item originalOutput = this.outputItem.clone();
        SmithingTableEvent event = new SmithingTableEvent(inventory, equipment, outputItem, ingredient, template, source);
        this.source.getServer().getPluginManager().callEvent(event);
        if (event.isCancelled()) {
            this.sendInventories();
            source.setNeedSendInventory(true);
            return true;
        }
        Item authoritativeOutput = applyEventOutputToActions(originalOutput, event.getResultItem());
        if (authoritativeOutput == null) {
            this.sendInventories();
            source.setNeedSendInventory(true);
            return true;
        }
        this.outputItem = authoritativeOutput;

        for (InventoryAction action : this.actions) {
            if (action.execute(this.source)) {
                action.onExecuteSuccess(this.source);
            } else {
                action.onExecuteFail(this.source);
            }
        }
        if (!source.isCreative()) {
            source.sendAllInventories();
            source.getCursorInventory().sendContents(source);
        }
        return true;
    }

    public Item getEquipmentItem() {
        return equipmentItem == null? null : equipmentItem.clone();
    }

    public Item getIngredientItem() {
        return ingredientItem == null? null : ingredientItem.clone();
    }

    public Item getOutputItem() {
        return outputItem == null? null : outputItem.clone();
    }

    public static boolean isIn(List<InventoryAction> actions) {
        return actions.stream().anyMatch(it-> it instanceof SmithingItemAction);
    }

    @Override
    public boolean checkForItemPart(List<InventoryAction> actions) {
        return isIn(actions);
    }
}
