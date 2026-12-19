package cn.nukkit.item;


import cn.nukkit.Player;
import cn.nukkit.block.Block;
import cn.nukkit.entity.Entity;
import cn.nukkit.entity.item.EntityAreaEffectCloud;
import cn.nukkit.level.Level;
import cn.nukkit.level.Sound;
import cn.nukkit.math.BlockFace;
import cn.nukkit.math.Vector3;

public class ItemGlassBottle extends Item {

    public ItemGlassBottle() {
        this(0, 1);
    }

    public ItemGlassBottle(Integer meta) {
        this(meta, 1);
    }

    public ItemGlassBottle(Integer meta, int count) {
        super(GLASS_BOTTLE, meta, count, "Glass Bottle");
    }

    @Override
    public boolean canBeActivated() {
        return true;
    }

    @Override
    public boolean onClickAir(Player player, Vector3 directionVector) {
        return this.collectDragonBreath(player);
    }

    private boolean collectDragonBreath(Player player) {
        if (player.isSpectator() || this.count <= 0) {
            return false;
        }
        Level level = player.getLevel();
        // 火球云团最大半径为 7，玩家可在云团边缘外两格取样。
        // Fireball clouds grow to radius seven and can be bottled within two blocks of the edge.
        for (Entity entity : level.getNearbyEntities(player.getBoundingBox().grow(9, 2, 9), player)) {
            if (!(entity instanceof EntityAreaEffectCloud cloud) || !cloud.isDragonBreath() || cloud.isClosed()) {
                continue;
            }
            if (Math.hypot(player.x - cloud.x, player.z - cloud.z) > cloud.getRadius() + 2) {
                continue;
            }
            if (!this.fillWithBreath(player)) {
                return false;
            }
            cloud.setPickupCount(cloud.getPickupCount() + 1);
            cloud.setRadius(cloud.getRadius() + cloud.getRadiusChangeOnPickup());
            if (cloud.getRadius() < 0.5f) {
                cloud.close();
            }
            level.addSound(player, Sound.BOTTLE_DRAGONBREATH);
            return true;
        }
        return false;
    }

    private boolean fillWithBreath(Player player) {
        Item breath = new ItemDragonBreath();
        var inventory = player.getInventory();
        if (player.isCreative()) {
            if (!inventory.contains(breath)) {
                player.giveItem(breath);
            }
            return true;
        }
        Item replacement = this.count == 1 ? breath : this.decrement(1);
        if (!inventory.setItemInHandIfUnchanged(replacement, inventory.getHeldItemRevision())) {
            return false;
        }
        if (this.count > 1) {
            this.count--;
            player.giveItem(breath);
        }
        return true;
    }

    @Override
    public boolean onActivate(Level level, Player player, Block block, Block target, BlockFace face, double fx, double fy, double fz) {
        if (this.collectDragonBreath(player)) {
            return true;
        }
        if (target.getId() == WATER || target.getId() == STILL_WATER) {
            Item potion = new ItemPotion();

            if (this.count == 1) {
                player.getInventory().setItemInHand(potion);
            } else if (this.count > 1) {
                this.count--;
                player.getInventory().setItemInHand(this);
                if (player.getInventory().canAddItem(potion)) {
                    player.getInventory().addItem(potion);
                } else {
                    player.getLevel().dropItem(player.add(0, 1.3, 0), potion, player.getDirectionVector().multiply(0.4));
                }
            }
        }
        return false;
    }
}
