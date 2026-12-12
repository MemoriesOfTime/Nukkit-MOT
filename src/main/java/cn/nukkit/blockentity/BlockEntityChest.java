package cn.nukkit.blockentity;

import cn.nukkit.Player;
import cn.nukkit.block.Block;
import cn.nukkit.block.BlockChestCopper;
import cn.nukkit.inventory.BaseInventory;
import cn.nukkit.inventory.ChestInventory;
import cn.nukkit.inventory.DoubleChestInventory;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.math.Vector3;
import cn.nukkit.nbt.tag.CompoundTag;

import java.util.HashSet;

/**
 * author: MagicDroidX
 * Nukkit Project
 */
public class BlockEntityChest extends BlockEntitySpawnableContainer implements BlockEntityNameable {

    protected DoubleChestInventory doubleInventory = null;
    private boolean closingWindows;
    private boolean breaking;
    private boolean closing;
    private boolean closeRequested;

    public BlockEntityChest(FullChunk chunk, CompoundTag nbt) {
        super(chunk, nbt);
    }

    @Override
    protected void initBlockEntity() {
        this.inventory = new ChestInventory(this);
        super.initBlockEntity();
    }

    @Override
    public void close() {
        if (this.closed || this.closing) return;
        if (this.breaking || this.closingWindows) {
            this.closeRequested = true;
            return;
        }
        this.closing = true;
        try {
            this.closePairedWindows();
            this.doubleInventory = null;

            for (Player player : new HashSet<>(this.inventory.getViewers())) {
                player.removeWindow(this.getRealInventory());
            }

            this.inventory.destroyed = true;
            super.close();
        } finally {
            this.closing = false;
        }
    }

    @Override
    public void onBreak() {
        if (this.breaking) return;
        this.breaking = true;
        try {
            this.closePairedWindows();
            this.unpair();
            super.onBreak();
        } finally {
            this.breaking = false;
            this.finishRequestedClose();
        }
    }

    private void finishRequestedClose() {
        if (this.closeRequested && !this.breaking && !this.closingWindows) {
            this.closeRequested = false;
            this.close();
        }
    }

    private void closePairedWindows() {
        if (this.closingWindows) return;
        BlockEntityChest pair = this.getPair();
        DoubleChestInventory primary = this.doubleInventory;
        DoubleChestInventory secondary = pair != null ? pair.doubleInventory : null;
        // A close packet can reenter either half before the viewer is removed.
        boolean reservePair = pair != null && pair != this && !pair.closingWindows;
        this.closingWindows = true;
        if (reservePair) pair.closingWindows = true;
        try {
            closeDoubleChestWindows(primary);
            if (secondary != primary) closeDoubleChestWindows(secondary);
        } finally {
            this.closingWindows = false;
            if (reservePair) {
                pair.closingWindows = false;
                pair.finishRequestedClose();
            }
        }
    }

    private static void closeDoubleChestWindows(DoubleChestInventory inventory) {
        if (inventory == null || inventory.getViewers().isEmpty()) return;
        for (Player player : new HashSet<>(inventory.getViewers())) {
            player.removeWindow(inventory);
        }
    }

    @Override
    public boolean isBlockEntityValid() {
        int blockID = this.getBlock().getId();
        return blockID == Block.CHEST || blockID == Block.TRAPPED_CHEST || blockID == Block.COPPER_CHEST
                || blockID == Block.EXPOSED_COPPER_CHEST || blockID == Block.WEATHERED_COPPER_CHEST
                || blockID == Block.OXIDIZED_COPPER_CHEST || blockID == Block.WAXED_COPPER_CHEST
                || blockID == Block.WAXED_EXPOSED_COPPER_CHEST || blockID == Block.WAXED_WEATHERED_COPPER_CHEST
                || blockID == Block.WAXED_OXIDIZED_COPPER_CHEST;
    }

    @Override
    public int getSize() {
        return 27;
    }

    @Override
    public BaseInventory getInventory() {
        // The parent close path must not recreate the window being closed.
        if (!this.closing && this.doubleInventory == null && this.isPaired()) {
            this.checkPairing();
        }

        return this.doubleInventory != null ? this.doubleInventory : this.inventory;
    }

    public ChestInventory getRealInventory() {
        return (ChestInventory) inventory;
    }

    protected void checkPairing() {
        BlockEntityChest pair = this.getPair();

        if (pair != null) {
            if (!pair.isPaired()) {
                pair.createPair(this);
                pair.checkPairing();
            }

            if (pair.doubleInventory != null) {
                this.doubleInventory = pair.doubleInventory;
            } else if (this.doubleInventory == null) {
                if ((pair.x + ((int) pair.z << 15)) > (this.x + ((int) this.z << 15))) { //Order them correctly
                    this.doubleInventory = new DoubleChestInventory(pair, this);
                } else {
                    this.doubleInventory = new DoubleChestInventory(this, pair);
                }
            }
        } else {
            if (this.namedTag != null && level.isChunkLoaded(this.namedTag.getInt("pairx") >> 4, this.namedTag.getInt("pairz") >> 4)) {
                this.doubleInventory = null;
                this.namedTag.remove("pairx");
                this.namedTag.remove("pairz");
                this.namedTag.remove("pairlead");
            }
        }
    }

    public boolean isPaired() {
        return this.namedTag != null && this.namedTag.contains("pairx") && this.namedTag.contains("pairz");
    }

    public BlockEntityChest getPair() {
        if (!this.isPaired()) {
            return null;
        }

        Level level = this.getLevel();
        if (level != null) {
            BlockEntity blockEntity = level.getBlockEntityIfLoaded(new Vector3(this.namedTag.getInt("pairx"), this.y, this.namedTag.getInt("pairz")));
            if (blockEntity instanceof BlockEntityChest) {
                return (BlockEntityChest) blockEntity;
            }
        }
        return null;
    }

    public boolean pairWith(BlockEntityChest chest) {
        if (this.isPaired() || chest.isPaired()) {
            return false;
        }

        Block thisBlock = this.getBlock();
        Block chestBlock = chest.getBlock();
        if (thisBlock.getId() != chestBlock.getId()) {
            // 允许不同氧化等级/涂蜡状态的铜箱子互相配对（匹配原版行为）
            if (!(thisBlock instanceof BlockChestCopper && chestBlock instanceof BlockChestCopper)) {
                return false;
            }
        }

        this.createPair(chest);

        chest.spawnToAll();
        this.spawnToAll();
        this.checkPairing();

        return true;
    }

    public void createPair(BlockEntityChest chest) {
        this.namedTag.putInt("pairx", (int) chest.x);
        this.namedTag.putInt("pairz", (int) chest.z);
        this.namedTag.putBoolean("pairlead", true);

        chest.namedTag.putInt("pairx", (int) this.x);
        chest.namedTag.putInt("pairz", (int) this.z);
        chest.namedTag.putBoolean("pairlead", false);
    }

    public boolean unpair() {
        if (!this.isPaired()) {
            return false;
        }

        BlockEntityChest chest = this.getPair();

        this.doubleInventory = null;
        this.namedTag.remove("pairx");
        this.namedTag.remove("pairz");
        this.namedTag.remove("pairlead");

        this.spawnToAll();

        if (chest != null) {
            if (chest.namedTag != null) {
                chest.namedTag.remove("pairx");
                chest.namedTag.remove("pairz");
                chest.namedTag.remove("pairlead");
            }
            chest.doubleInventory = null;
            chest.checkPairing();
            chest.spawnToAll();
        }
        this.checkPairing();

        return true;
    }

    @Override
    public CompoundTag getSpawnCompound() {
        CompoundTag c;
        if (this.isPaired()) {
            c = new CompoundTag()
                    .putString("id", BlockEntity.CHEST)
                    .putInt("x", (int) this.x)
                    .putInt("y", (int) this.y)
                    .putInt("z", (int) this.z)
                    .putBoolean("isMovable", this.isMovable())
                    .putBoolean("Findable", false)
                    .putInt("pairx", this.namedTag.getInt("pairx"))
                    .putInt("pairz", this.namedTag.getInt("pairz"));
            if (this.namedTag.contains("pairlead")) {
                c.putBoolean("pairlead", this.namedTag.getBoolean("pairlead"));
            }
        } else {
            c = new CompoundTag()
                    .putString("id", BlockEntity.CHEST)
                    .putInt("x", (int) this.x)
                    .putInt("y", (int) this.y)
                    .putInt("z", (int) this.z)
                    .putBoolean("isMovable", this.isMovable())
                    .putBoolean("Findable", false);
        }

        if (this.hasName()) {
            c.put("CustomName", this.namedTag.get("CustomName"));
        }

        return c;
    }

    @Override
    public String getName() {
        return this.hasName() ? this.namedTag.getString("CustomName") : "Chest";
    }

    @Override
    public boolean hasName() {
        return this.namedTag.contains("CustomName");
    }

    @Override
    public void setName(String name) {
        if (name == null || name.equals("")) {
            this.namedTag.remove("CustomName");
            return;
        }

        this.namedTag.putString("CustomName", name);
    }
}
