package cn.nukkit.dispenser;

import cn.nukkit.block.*;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemDye;
import cn.nukkit.math.BlockFace;

public class DyeDispenseBehavior extends DefaultDispenseBehavior {

    @Override
    public Item dispense(BlockDispenser block, BlockFace face, Item item) {
        if (item.getDamage() != ItemDye.BONE_MEAL) {
            return super.dispense(block, face, item);
        }

        Block target = block.getSide(face);
        this.success = target instanceof BlockCrops || target instanceof BlockSapling || target instanceof BlockTallGrass
                || target instanceof BlockDoublePlant || target instanceof BlockMushroom || target instanceof BlockFungus;
        if (!this.success) return item;

        // BDS consumes a meal on a fungus even when its support or height prevents growth.
        target.onActivate(item);
        return null;
    }
}
