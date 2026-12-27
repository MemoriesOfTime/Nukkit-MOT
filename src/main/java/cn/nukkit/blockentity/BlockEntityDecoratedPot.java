package cn.nukkit.blockentity;

import cn.nukkit.block.Block;
import cn.nukkit.inventory.DecoratedPotInventory;
import cn.nukkit.inventory.InventoryHolder;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemPotterySherd;
import cn.nukkit.level.GameRule;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.nbt.NBTIO;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;
import cn.nukkit.nbt.tag.StringTag;
import lombok.Getter;

@Getter
public class BlockEntityDecoratedPot extends BlockEntitySpawnable implements InventoryHolder, BlockEntityContainer {

    private int animation;
    private DecoratedPotInventory inventory;

    public BlockEntityDecoratedPot(FullChunk chunk, CompoundTag nbt) {
        super(chunk, nbt);
    }

    @Override
    protected void initBlockEntity() {
        // 基岩版陶罐使用单个 item，不能按普通容器的 Items 列表加载。
        Item stored = namedTag.containsCompound("item") ? NBTIO.getItemHelper(namedTag.getCompound("item")) : Item.AIR_ITEM;
        inventory = new DecoratedPotInventory(this, stored);
        ListTag<StringTag> sides = new ListTag<>("sherds");
        ListTag<?> saved = namedTag.get("sherds") instanceof ListTag<?> list ? list : new ListTag<>();
        for (int i = 0; i < 4; i++) {
            String name = i < saved.size() && saved.get(i) instanceof StringTag side ? side.data : "minecraft:brick";
            sides.add(decoration(name));
        }
        namedTag.putList(sides);
        namedTag.remove("animation");
        // 旧版 MOT 直接保存 display.Name，迁移后不能让它恢复已删除的名称。
        if (namedTag.get("display") instanceof CompoundTag display && display.containsString("Name")) {
            if (!namedTag.containsString("CustomName")) {
                namedTag.putString("CustomName", display.getString("Name"));
            }
            if (display.remove("Name").isEmpty()) {
                namedTag.remove("display");
            }
        }
        super.initBlockEntity();
    }

    private static StringTag decoration(String name) {
        if (name != null && name.endsWith("_pottery_sherd") && Item.fromString(name) instanceof ItemPotterySherd sherd) {
            return new StringTag("", sherd.getNamespaceId());
        }
        return new StringTag("", "minecraft:brick");
    }

    @Override
    public void saveNBT() {
        super.saveNBT();
        // NBTIO 会复用物品的标签，保存和发包必须使用槽位副本。
        namedTag.putCompound("item", NBTIO.putItemHelper(getItem(0)));
    }

    @Override
    public boolean isBlockEntityValid() {
        return getBlock().getId() == Block.DECORATED_POT;
    }

    @Override
    public CompoundTag getSpawnCompound() {
        return getDefaultCompound(this, DECORATED_POT)
                .putByte("animation", animation)
                .putCompound("item", NBTIO.putItemHelper(getItem(0)))
                .put("sherds", namedTag.getList("sherds").copy());
    }

    public void setAnimation(int animation) {
        this.animation = animation;
    }

    @Override
    public int getSize() {
        return inventory.getSize();
    }

    @Override
    public Item getItem(int index) {
        return inventory.getItem(index);
    }

    @Override
    public void setItem(int index, Item item) {
        inventory.setItem(index, item);
    }

    /**
     * 兼容旧插件，返回槽内物品的引用。需要通知漏斗和比较器时请调用 setItem。
     * <p>
     * Returns the live stack for legacy plugins. Use setItem to notify hoppers and comparators.
     */
    public Item getItem() {
        return inventory.getUnclonedItem(0);
    }

    public void setItem(Item item) {
        inventory.setLegacyItem(item);
    }

    public void setDecoration(DecoratedFace face, ItemPotterySherd itemPotterySherd) {
        this.setDecoration(face, itemPotterySherd.getNamespaceId());
    }

    public void setDecoration(DecoratedFace face, String potterySherd) {
        namedTag.getList("sherds", StringTag.class).add(face.index, decoration(potterySherd));
        setDirty();
        spawnToAll();
    }

    public void playInsertAnimation() {
        this.setAnimation(2);
        this.spawnToAll();
        this.setAnimation(0);
    }

    public void playInsertFailAnimation() {
        this.setAnimation(1);
        this.spawnToAll();
        this.setAnimation(0);
    }

    @Override
    public void onBreak() {
        Item stored = getItem(0);
        if (stored.isNull()) {
            return;
        }
        inventory.clear(0);
        if (level.getGameRules().getBoolean(GameRule.DO_TILE_DROPS)) {
            level.dropItem(add(0.5), stored);
        }
    }

    // 保留插件可见的枚举顺序。基岩版 sherds 按合成台的上、左、右、下四格排列。
    public enum DecoratedFace {
        BACK(0),
        RIGHT(2),
        LEFT(1),
        FRONT(3);

        private final int index;

        DecoratedFace(int index) {
            this.index = index;
        }
    }
}
