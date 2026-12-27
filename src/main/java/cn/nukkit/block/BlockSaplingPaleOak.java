package cn.nukkit.block;

import cn.nukkit.event.block.BlockGrowEvent;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemBlock;
import cn.nukkit.level.Level;
import cn.nukkit.level.generator.object.tree.ObjectPaleOakTree;
import cn.nukkit.math.NukkitRandom;
import cn.nukkit.math.Vector3;
import cn.nukkit.utils.BlockColor;

public class BlockSaplingPaleOak extends BlockSapling {

    public BlockSaplingPaleOak() {
        this(0);
    }

    public BlockSaplingPaleOak(int meta) {
        super(meta);
    }

    @Override
    public int getId() {
        return PALE_OAK_SAPLING;
    }

    @Override
    public String getName() {
        return "Pale Oak Sapling";
    }

    @Override
    public boolean isAged() {
        // 旧存档沿用普通树苗的位 3，苍白树苗的调色板只使用位 0。
        return (getDamage() & (AGED_BIT | 1)) != 0;
    }

    @Override
    public void setAged(boolean aged) {
        setDamage(aged ? 1 : 0);
    }

    @Override
    public int onUpdate(int type) {
        if (type == Level.BLOCK_UPDATE_NORMAL) {
            if (isSupportInvalid()) {
                this.getLevel().useBreakOn(this);
                return Level.BLOCK_UPDATE_NORMAL;
            }
        } else if (type == Level.BLOCK_UPDATE_RANDOM) {
            if (getLevel().getFullLight(add(0, 1, 0)) >= BlockCrops.MINIMUM_LIGHT_LEVEL) {
                if (isAged()) {
                    this.grow();
                } else {
                    setAged(true);
                    this.getLevel().setBlock(this, this, true);
                    return Level.BLOCK_UPDATE_RANDOM;
                }
            } else {
                return Level.BLOCK_UPDATE_RANDOM;
            }
        }
        return Level.BLOCK_UPDATE_NORMAL;
    }

    @Override
    public boolean grow() {
        for (int x = 0; x >= -1; --x) {
            for (int z = 0; z >= -1; --z) {
                if (this.findSaplings(x, z)) {
                    return growSquare(this.add(x, 0, z));
                }
            }
        }
        return false;
    }

    private boolean growSquare(Vector3 origin) {
        BlockGrowEvent event = new BlockGrowEvent(this, Block.get(PALE_OAK_LOG));
        event.call();
        if (event.isCancelled()) return false;

        // setBlock 会更新方块对象的坐标，四株树苗也可能处于不同生长阶段。
        Block[] saplings = {level.getBlock(origin), level.getBlock(origin.add(1, 0, 0)),
                level.getBlock(origin.add(0, 0, 1)), level.getBlock(origin.add(1, 0, 1))};
        for (Block sapling : saplings) {
            level.setBlock(sapling, Block.get(AIR), true, false);
        }
        if (!new ObjectPaleOakTree().generate(level, new NukkitRandom(), origin)) {
            for (Block sapling : saplings) {
                level.setBlock(sapling, sapling, true, false);
            }
        }
        return true;
    }

    private boolean findSaplings(int x, int z) {
        return this.isSameType(this.add(x, 0, z), 0)
                && this.isSameType(this.add(x + 1, 0, z), 0)
                && this.isSameType(this.add(x, 0, z + 1), 0)
                && this.isSameType(this.add(x + 1, 0, z + 1), 0);
    }

    @Override
    public boolean isSameType(Vector3 pos, int type) {
        Block block = this.level.getBlock(pos);
        return block.getId() == PALE_OAK_SAPLING;
    }

    @Override
    public Item toItem() {
        return new ItemBlock(Block.get(PALE_OAK_SAPLING));
    }

    @Override
    public BlockColor getColor() {
        return BlockColor.QUARTZ_BLOCK_COLOR;
    }
}
