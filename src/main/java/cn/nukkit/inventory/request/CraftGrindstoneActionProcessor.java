package cn.nukkit.inventory.request;

import cn.nukkit.Player;
import cn.nukkit.event.inventory.GrindItemEvent;
import cn.nukkit.inventory.GrindstoneInventory;
import cn.nukkit.item.Item;
import cn.nukkit.level.Position;
import cn.nukkit.network.protocol.types.inventory.itemstack.request.action.CraftGrindstoneAction;
import cn.nukkit.network.protocol.types.inventory.itemstack.request.action.ItemStackRequestActionType;

import java.util.ArrayList;
import java.util.List;

/**
 * Grindstone disenchant/repair handling. Mirrors the logic used by
 * GrindstoneTransaction so grindstone operations work through either path.
 * <p>
 * Adapted from PowerNukkitX (<a href="https://github.com/PowerNukkitX/PowerNukkitX">PowerNukkitX</a>)
 */
public class CraftGrindstoneActionProcessor implements ItemStackRequestActionProcessor<CraftGrindstoneAction> {

    public static final String GRINDSTONE_EXP_KEY = "grindstoneExp";

    @Override
    public ItemStackRequestActionType getType() {
        return ItemStackRequestActionType.CRAFT_REPAIR_AND_DISENCHANT;
    }

    @Override
    public ActionResponse handle(CraftGrindstoneAction action, Player player, ItemStackRequestContext context) {
        if (!(player.getTopWindow().orElse(null) instanceof GrindstoneInventory grindstone)
                || !CraftRecipeActionProcessor.reserveRecipe(context, action)) {
            return context.error();
        }

        Item result = grindstone.getResult();
        if (result.isNull()) {
            return context.error();
        }

        // Validate the consume plan before firing the event so a rejected
        // request never surfaces to plugin handlers as a success.
        List<Item> expectedConsumes = new ArrayList<>(2);
        CraftRecipeActionProcessor.addExpectedConsumeItem(expectedConsumes, grindstone.getEquipment(), 1);
        CraftRecipeActionProcessor.addExpectedConsumeItem(expectedConsumes, grindstone.getIngredient(), 1);
        if (!CraftRecipeActionProcessor.validateExpectedConsumePlan(player, expectedConsumes, context)) {
            return context.error();
        }

        int experience = grindstone.calculateExperience();
        GrindItemEvent event = new GrindItemEvent(
                grindstone,
                grindstone.getEquipment(),
                result,
                grindstone.getIngredient(),
                experience,
                player
        );
        player.getServer().getPluginManager().callEvent(event);
        if (event.isCancelled()) {
            return context.error();
        }
        Item eventOutput = event.getNewItem();
        if (eventOutput == null || eventOutput.isNull()) {
            return context.error();
        }
        result = eventOutput.clone();

        int experienceDropped = event.getExperienceDropped();
        if (experienceDropped > 0) {
            context.onCommit(() -> {
                Position pos = grindstone.getHolder();
                player.getLevel().dropExpOrb(pos.add(0.5, 0.5, 0.5), experienceDropped);
            });
        }

        context.put(GRINDSTONE_EXP_KEY, experienceDropped);
        return CraftRecipeActionProcessor.stageOutput(player, result, context);
    }
}
