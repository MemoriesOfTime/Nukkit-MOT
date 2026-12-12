package cn.nukkit.entity.passive;

import cn.nukkit.Player;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemSulfurCubeBucket;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.math.Vector3;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.FloatTag;
import cn.nukkit.utils.Utils;

/**
 * 硫磺立方，可被空桶舀起的小型方块生物。
 * <p>
 * The Sulfur Cube, a small block-like creature that can be scooped into an empty bucket.
 */
public class EntitySulfurCube extends EntityWalkingAnimal {

    public static final int NETWORK_ID = 153;

    public static final int SIZE_SMALL = 1;
    public static final int SIZE_LARGE = 2;

    private static final String TAG_SIZE = "Size";
    private static final String TAG_FROM_BUCKET = "FromBucket";

    // 存档生命值，0 表示新实体；BaseEntity 构造器会在 initEntity 后补满生命。
    // Saved health, zero for a new entity; BaseEntity's constructor heals to full after initEntity.
    private float savedHealth;

    public EntitySulfurCube(FullChunk chunk, CompoundTag nbt) {
        super(chunk, nbt);

        if (this.savedHealth >= 1) {
            this.setHealth(this.savedHealth);
        }
    }

    @Override
    public int getNetworkId() {
        return NETWORK_ID;
    }

    @Override
    public float getWidth() {
        return 0.98f;
    }

    @Override
    public float getHeight() {
        return 0.98f;
    }

    @Override
    protected void initEntity() {
        int size = this.namedTag.getInt(TAG_SIZE);
        this.setSize(size == SIZE_SMALL ? SIZE_SMALL : SIZE_LARGE);

        // EntityLiving 会为新实体补写父类的最大生命值，需在 super 之前判断是否已有存档生命。
        // EntityLiving fills in the superclass maximum for new entities, so check for a saved value first.
        boolean hasSavedHealth = this.namedTag.get("Health") instanceof FloatTag || this.namedTag.contains("HealF");

        this.setMaxHealth(getSize() == SIZE_LARGE ? 8 : 4);

        super.initEntity();

        if (hasSavedHealth) {
            this.savedHealth = this.getHealth();
        } else {
            this.setHealth(this.getMaxHealth());
        }

        if (this.isFromBucket()) {
            this.setPersistent(true);
        }
    }

    @Override
    public void saveNBT() {
        super.saveNBT();
        this.namedTag.putInt(TAG_SIZE, this.getSize());
    }

    public int getSize() {
        return this.namedTag.getInt(TAG_SIZE) == SIZE_SMALL ? SIZE_SMALL : SIZE_LARGE;
    }

    public void setSize(int size) {
        int normalized = size == SIZE_SMALL ? SIZE_SMALL : SIZE_LARGE;
        this.namedTag.putInt(TAG_SIZE, normalized);
        // 小立方是幼年形态，客户端按 BABY 标志缩放；不能调用 setBaby，那会顺带改年龄和 scale。
        // Small cubes are the baby form and the client scales them from the BABY flag; setBaby would also alter age and scale.
        this.setDataFlag(DATA_FLAGS, DATA_FLAG_BABY, normalized == SIZE_SMALL);
    }

    public boolean isFromBucket() {
        return this.namedTag.getBoolean(TAG_FROM_BUCKET);
    }

    public void setFromBucket(boolean fromBucket) {
        this.namedTag.putBoolean(TAG_FROM_BUCKET, fromBucket);
    }

    @Override
    public boolean onInteract(Player player, Item item, Vector3 clickedPos) {
        if (item.getId() == Item.BUCKET && item.getDamage() == 0) {
            ItemSulfurCubeBucket bucket = new ItemSulfurCubeBucket();
            bucket.setCompoundTag(new CompoundTag()
                    .putInt(TAG_SIZE, this.getSize())
                    .putFloat("Health", this.getHealth()));

            if (!player.isCreative()) {
                player.getInventory().decreaseCount(player.getInventory().getHeldItemIndex());
            }
            for (Item leftover : player.getInventory().addItem(bucket)) {
                player.dropItem(leftover);
            }
            this.close();
            return false;
        }
        return super.onInteract(player, item, clickedPos);
    }

    @Override
    public Item[] getDrops() {
        return Item.EMPTY_ARRAY;
    }

    @Override
    public int getKillExperience() {
        return this.getSize() == SIZE_SMALL ? 0 : Utils.rand(1, 2);
    }

    @Override
    public String getName() {
        return this.hasCustomName() ? this.getNameTag() : "Sulfur Cube";
    }
}
