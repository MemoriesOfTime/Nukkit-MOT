package cn.nukkit.entity.passive;

import cn.nukkit.entity.EntitySmite;
import cn.nukkit.item.Item;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.utils.Utils;

/**
 * 干尸骆驼，骆驼的亡灵变种。
 * <p>
 * The Camel Husk, an undead camel variant.
 */
public class EntityCamelHusk extends EntityCamel implements EntitySmite {

    public static final int NETWORK_ID = 152;

    public EntityCamelHusk(FullChunk chunk, CompoundTag nbt) {
        super(chunk, nbt);
    }

    @Override
    public int getNetworkId() {
        return NETWORK_ID;
    }

    @Override
    public String getName() {
        return this.hasCustomName() ? this.getNameTag() : "Camel Husk";
    }

    @Override
    public Item[] getDrops() {
        int rottenFlesh = Utils.rand(0, 2);
        if (rottenFlesh > 0) {
            return new Item[]{Item.get(Item.ROTTEN_FLESH, 0, rottenFlesh)};
        }
        return Item.EMPTY_ARRAY;
    }
}
