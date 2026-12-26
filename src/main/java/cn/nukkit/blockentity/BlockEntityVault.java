package cn.nukkit.blockentity;

import cn.nukkit.Player;
import cn.nukkit.block.Block;
import cn.nukkit.block.BlockVault;
import cn.nukkit.block.properties.enums.VaultState;
import cn.nukkit.blockentity.reward.RewardLedger;
import cn.nukkit.blockentity.reward.RewardPlayerDetector;
import cn.nukkit.blockentity.reward.TrialChamberLoot;
import cn.nukkit.inventory.PlayerInventory;
import cn.nukkit.item.Item;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.math.Vector3;
import cn.nukkit.nbt.NBTIO;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;
import cn.nukkit.nbt.tag.LongTag;
import cn.nukkit.network.protocol.LevelEventPacket;
import cn.nukkit.network.protocol.LevelSoundEventPacket;
import org.jetbrains.annotations.NotNull;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 宝库方块实体：激活 / 插钥匙 / 解锁 / 逐件弹出战利品的状态机，以及配置与领取记录的持久化。
 * <p>
 * Vault block entity: the activate / insert-key / unlock / eject state machine plus persistence for
 * its config and per-player reward records.
 */
public final class BlockEntityVault extends BlockEntitySpawnable {

    public static final String BLOCK_ENTITY_ID = "Vault";

    public static final String TAG_CONFIG = "config";
    public static final String TAG_LOOT_TABLE = "loot_table";
    public static final String TAG_OVERRIDE_LOOT_TABLE_TO_DISPLAY = "override_loot_table_to_display";
    public static final String TAG_ACTIVATION_RANGE = "activation_range";
    public static final String TAG_DEACTIVATION_RANGE = "deactivation_range";
    public static final String TAG_KEY_ITEM = "key_item";
    public static final String TAG_DATA = "data";
    public static final String TAG_DISPLAY_ITEM = "display_item";
    public static final String TAG_ITEMS_TO_EJECT = "items_to_eject";
    public static final String TAG_REWARDED_PLAYERS = "rewarded_players";
    public static final String TAG_STATE_UPDATING_RESUMES_AT = "state_updating_resumes_at";
    public static final String TAG_TOTAL_EJECTIONS_NEEDED = "total_ejections_needed";
    public static final String TAG_CONNECTED_PLAYERS = "connected_players";
    public static final String TAG_CONNECTED_PARTICLE_RANGE = "connected_particle_range";

    public static final String DEFAULT_LOOT_TABLE = "loot_tables/chests/trial_chambers/reward.json";
    public static final double DEFAULT_ACTIVATION_RANGE = 4.0;
    public static final double DEFAULT_DEACTIVATION_RANGE = 4.5;

    private static final int STATE_UPDATE_INTERVAL = 20;
    /**
     * 插钥匙后原版先暂停 14 tick，加上进入 EJECTING 的 20 tick，首件战利品在 +34 tick 弹出。
     * <p>
     * Vanilla pauses 14 ticks after a key, so the first item pops at +34 ticks with the 20-tick EJECTING pause.
     */
    private static final int UNLOCKING_DELAY = 14;
    private static final int EJECTION_INTERVAL = 20;
    private static final int DISPLAY_CYCLE_INTERVAL = 20;
    private static final int INSERT_FAIL_SOUND_INTERVAL = 15;

    private String lootTable = DEFAULT_LOOT_TABLE;
    private String overrideLootTableToDisplay = "";
    private double activationRange = DEFAULT_ACTIVATION_RANGE;
    private double deactivationRange = DEFAULT_DEACTIVATION_RANGE;
    private Item keyItem = Item.fromString("minecraft:trial_key");

    private final RewardLedger rewardedPlayers = new RewardLedger();
    private long stateUpdatingResumesAt;
    private final List<Item> itemsToEject = new ArrayList<>();
    private int totalEjectionsNeeded;
    private Item displayItem = Item.get(0);
    private final Set<Long> connectedPlayers = new LinkedHashSet<>();
    private double connectedParticleRange = DEFAULT_DEACTIVATION_RANGE;
    private long lastInsertFailAt;

    public BlockEntityVault(FullChunk chunk, CompoundTag nbt) {
        super(chunk, nbt);
        this.loadNbt();
        this.spawnToAll();
    }

    /**
     * 只调度 tick，不调用 super：父类会在构造期间广播 spawn 包，那时本类字段尚未加载。
     * <p>
     * Schedules the tick only and skips super, which would broadcast a spawn packet before fields load.
     */
    @Override
    protected void initBlockEntity() {
        this.scheduleUpdate();
    }

    @Override
    public boolean isBlockEntityValid() {
        return this.getLevelBlock() instanceof BlockVault;
    }

    @Override
    public boolean onUpdate() {
        if (this.closed) {
            return false;
        }
        Block block = this.getLevelBlock();
        if (!(block instanceof BlockVault vault)) {
            this.close();
            return false;
        }

        long now = this.level.getCurrentTick();
        VaultState state = vault.getVaultState();

        if (state == VaultState.ACTIVE && now % DISPLAY_CYCLE_INTERVAL == 0) {
            this.cycleDisplayItem();
        }

        if (now >= this.stateUpdatingResumesAt) {
            this.tickState(vault, state, now);
        }
        return true;
    }

    /**
     * 仅在 ACTIVE 接受钥匙：物品与组件一致、数量够、该玩家未领过且战利品非空，才扣钥匙并解锁。
     * <p>
     * Accepts a key only in ACTIVE with matching item/components, enough count, an unrewarded player
     * and a non-empty loot roll.
     */
    public void tryInsertKey(@NotNull Player player, @NotNull Item stack) {
        BlockVault vault = this.resolveVaultBlock();
        if (vault == null || this.keyItem.isNull()) {
            return;
        }
        if (!stack.equals(this.keyItem, true, true) || stack.getCount() < this.keyItem.getCount()) {
            this.playInsertFailSound(LevelSoundEventPacket.SOUND_VAULT_INSERT_ITEM_FAIL);
            return;
        }
        if (this.rewardedPlayers.contains(RewardPlayerDetector.actorId(player))) {
            this.playInsertFailSound(LevelSoundEventPacket.SOUND_VAULT_REJECT_REWARDED_PLAYER);
            return;
        }

        List<Item> loot = TrialChamberLoot.roll(this.lootTable, ThreadLocalRandom.current());
        if (loot.isEmpty()) {
            return;
        }

        this.itemsToEject.clear();
        this.itemsToEject.addAll(loot);
        this.totalEjectionsNeeded = loot.size();
        this.setDisplayItem(this.nextItemToEject());
        this.consumeKey(player);
        this.rewardedPlayers.add(RewardPlayerDetector.actorId(player));
        this.connectedPlayers.remove(player.getId());
        // 原版先暂停 14 tick 再切入 UNLOCKING，闸门打开后隔 20 tick 弹第一件。
        // Vanilla pauses 14 ticks before UNLOCKING and waits 20 more ticks before the first item.
        this.stateUpdatingResumesAt = this.level.getCurrentTick() + UNLOCKING_DELAY;
        this.setVaultState(vault, VaultState.UNLOCKING);
        this.setDirty();
        this.spawnToAll();
    }

    private void tickState(BlockVault vault, VaultState state, long now) {
        switch (state) {
            case INACTIVE -> this.updateConnectedPlayers(vault, this.activationRange, now);
            case ACTIVE -> this.updateConnectedPlayers(vault, this.deactivationRange, now);
            case UNLOCKING -> {
                this.stateUpdatingResumesAt = now + STATE_UPDATE_INTERVAL;
                this.setVaultState(vault, VaultState.EJECTING);
            }
            case EJECTING -> this.ejectNext(vault, now);
        }
    }

    private void updateConnectedPlayers(BlockVault vault, double range, long now) {
        Set<Long> connected = new LinkedHashSet<>();
        for (Player player : RewardPlayerDetector.detect(this.level, this, range, false, true)) {
            if (this.rewardedPlayers.contains(RewardPlayerDetector.actorId(player))) {
                continue;
            }
            connected.add(player.getId());
        }

        if (!connected.equals(this.connectedPlayers)) {
            this.connectedPlayers.clear();
            this.connectedPlayers.addAll(connected);
            this.setDirty();
            this.spawnToAll();
        }

        this.stateUpdatingResumesAt = now + STATE_UPDATE_INTERVAL;
        this.setVaultState(vault, connected.isEmpty() ? VaultState.INACTIVE : VaultState.ACTIVE);
    }

    private void ejectNext(BlockVault vault, long now) {
        if (this.itemsToEject.isEmpty()) {
            this.totalEjectionsNeeded = 0;
            this.updateConnectedPlayers(vault, this.deactivationRange, now);
            return;
        }

        Item item = this.itemsToEject.remove(this.itemsToEject.size() - 1);
        this.dropLoot(item);
        this.setDisplayItem(this.nextItemToEject());
        this.stateUpdatingResumesAt = now + EJECTION_INTERVAL;
        this.setDirty();
    }

    private void dropLoot(Item item) {
        this.level.dropItem(this.add(0.5, 1.2, 0.5), item, new Vector3(0, 0.2, 0));
        this.playSound(LevelSoundEventPacket.SOUND_VAULT_EJECT_ITEM);
        this.sendLevelEvent(LevelEventPacket.ANIMATION_VAULT_EJECT_ITEM, 0);
    }

    private void setVaultState(BlockVault vault, VaultState next) {
        VaultState previous = vault.getVaultState();
        if (previous == next) {
            return;
        }
        if (previous == VaultState.EJECTING) {
            this.playSound(LevelSoundEventPacket.SOUND_VAULT_CLOSE_SHUTTER);
        }

        vault.setVaultState(next);
        this.level.setBlock(vault, vault, true, true);

        boolean ominous = vault.isOminous();
        switch (next) {
            case INACTIVE -> {
                this.setDisplayItem(Item.get(0));
                this.sendLevelEvent(LevelEventPacket.ANIMATION_VAULT_DEACTIVATE, ominous ? 1 : 0);
                this.playSound(LevelSoundEventPacket.SOUND_VAULT_DEACTIVATE);
            }
            case ACTIVE -> {
                if (this.displayItem.isNull()) {
                    this.cycleDisplayItem();
                }
                this.sendLevelEvent(LevelEventPacket.EVENT_ANIMATION_VAULT_ACTIVATE, ominous ? 1 : 0);
                this.playSound(LevelSoundEventPacket.SOUND_VAULT_ACTIVATE);
            }
            case UNLOCKING -> this.playSound(LevelSoundEventPacket.SOUND_VAULT_INSERT_ITEM);
            case EJECTING -> this.playSound(LevelSoundEventPacket.SOUND_VAULT_OPEN_SHUTTER);
        }
        this.setDirty();
    }

    private void cycleDisplayItem() {
        if (this.keyItem.isNull()) {
            this.setDisplayItem(Item.get(0));
            return;
        }
        String table = this.overrideLootTableToDisplay.isEmpty() ? this.lootTable : this.overrideLootTableToDisplay;
        Random random = ThreadLocalRandom.current();
        List<Item> rolled = TrialChamberLoot.roll(table, random);
        this.setDisplayItem(rolled.isEmpty() ? Item.get(0) : rolled.get(random.nextInt(rolled.size())));
    }

    private void setDisplayItem(Item item) {
        // ACTIVE 每 20 tick 都会重掷展示物品，展示内容没变时不必再推一次方块实体数据。
        // ACTIVE re-rolls the display item every 20 ticks; skip the resync when nothing changed.
        if (this.displayItem.equals(item, true, true)) {
            return;
        }
        this.displayItem = item;
        this.setDirty();
        this.spawnToAll();
    }

    private Item nextItemToEject() {
        return this.itemsToEject.isEmpty()
                ? Item.get(0)
                : this.itemsToEject.get(this.itemsToEject.size() - 1);
    }

    private void consumeKey(Player player) {
        // 创造模式保留钥匙，与原版 hasInfiniteMaterials 一致。
        // Creative players keep the key, matching vanilla's hasInfiniteMaterials.
        if (player.isCreative()) {
            return;
        }
        int cost = Math.max(1, this.keyItem.getCount());
        PlayerInventory inventory = player.getInventory();
        Item held = inventory.getItemInHand();
        if (held.getCount() > cost) {
            held.setCount(held.getCount() - cost);
            inventory.setItemInHand(held);
        } else {
            inventory.setItemInHand(Item.get(0));
        }
    }

    private void playInsertFailSound(int soundId) {
        long now = this.level.getCurrentTick();
        if (now < this.lastInsertFailAt + INSERT_FAIL_SOUND_INTERVAL) {
            return;
        }
        this.lastInsertFailAt = now;
        this.playSound(soundId);
    }

    private void playSound(int soundId) {
        this.level.addLevelSoundEvent(this.add(0.5, 0.5, 0.5), soundId, -1);
    }

    private void sendLevelEvent(int eventId, int data) {
        LevelEventPacket packet = new LevelEventPacket();
        packet.evid = eventId;
        packet.x = (float) (this.x + 0.5);
        packet.y = (float) (this.y + 0.5);
        packet.z = (float) (this.z + 0.5);
        packet.data = data;
        this.level.addChunkPacket(this.getFloorX() >> 4, this.getFloorZ() >> 4, packet);
    }

    private BlockVault resolveVaultBlock() {
        Block block = this.getLevelBlock();
        return block instanceof BlockVault vault ? vault : null;
    }

    private void loadNbt() {
        CompoundTag config = this.namedTag.getCompound(TAG_CONFIG);
        if (config.contains(TAG_LOOT_TABLE)) {
            this.lootTable = config.getString(TAG_LOOT_TABLE);
        }
        this.overrideLootTableToDisplay = config.getString(TAG_OVERRIDE_LOOT_TABLE_TO_DISPLAY);
        if (config.contains(TAG_ACTIVATION_RANGE)) {
            this.activationRange = config.getFloat(TAG_ACTIVATION_RANGE);
        }
        if (config.contains(TAG_DEACTIVATION_RANGE)) {
            this.deactivationRange = config.getFloat(TAG_DEACTIVATION_RANGE);
        }
        // 停用半径不得小于激活半径，否则方块会在同一 tick 反复进出 ACTIVE。
        // The deactivation range must not be smaller than the activation range.
        if (this.deactivationRange < this.activationRange) {
            this.deactivationRange = this.activationRange;
        }
        if (config.containsCompound(TAG_KEY_ITEM)) {
            Item key = NBTIO.getItemHelper(config.getCompound(TAG_KEY_ITEM));
            if (!key.isNull()) {
                this.keyItem = key;
            }
        }

        CompoundTag data = this.namedTag.getCompound(TAG_DATA);
        this.rewardedPlayers.readFrom(data, TAG_REWARDED_PLAYERS);
        // 世界时钟跨重启持久，时间戳可直接读回；只有超出状态机正常延迟的未来值（BDS 导入或其他时钟）才钳回当前刻。
        // The world clock survives restarts, so the stamp is read back; only values beyond the normal
        // state-machine delays are clamped to now.
        this.stateUpdatingResumesAt = data.getLong(TAG_STATE_UPDATING_RESUMES_AT);
        this.itemsToEject.clear();
        for (CompoundTag entry : data.getList(TAG_ITEMS_TO_EJECT, CompoundTag.class).getAll()) {
            Item item = NBTIO.getItemHelper(entry);
            if (!item.isNull()) {
                this.itemsToEject.add(item);
            }
        }
        this.totalEjectionsNeeded = data.contains(TAG_TOTAL_EJECTIONS_NEEDED)
                ? data.getInt(TAG_TOTAL_EJECTIONS_NEEDED)
                : this.itemsToEject.size();
        long now = this.level.getCurrentTick();
        long maxDelay = UNLOCKING_DELAY + EJECTION_INTERVAL * (this.itemsToEject.size() + 2L);
        if (this.stateUpdatingResumesAt > now + maxDelay) {
            this.stateUpdatingResumesAt = now;
        }
        if (data.containsCompound(TAG_DISPLAY_ITEM)) {
            Item display = NBTIO.getItemHelper(data.getCompound(TAG_DISPLAY_ITEM));
            if (!display.isNull()) {
                this.displayItem = display;
            }
        }
        this.connectedParticleRange = this.deactivationRange;
    }

    @Override
    public void saveNBT() {
        super.saveNBT();
        this.namedTag.putCompound(TAG_CONFIG, this.writeConfig());
        this.namedTag.putCompound(TAG_DATA, this.writeData());
    }

    private CompoundTag writeConfig() {
        return new CompoundTag()
                .putString(TAG_LOOT_TABLE, this.lootTable)
                .putString(TAG_OVERRIDE_LOOT_TABLE_TO_DISPLAY, this.overrideLootTableToDisplay)
                .putFloat(TAG_ACTIVATION_RANGE, (float) this.activationRange)
                .putFloat(TAG_DEACTIVATION_RANGE, (float) this.deactivationRange)
                .putCompound(TAG_KEY_ITEM, NBTIO.putItemHelper(this.keyItem));
    }

    private CompoundTag writeData() {
        CompoundTag data = new CompoundTag()
                .putCompound(TAG_DISPLAY_ITEM, NBTIO.putItemHelper(this.displayItem))
                .putLong(TAG_STATE_UPDATING_RESUMES_AT, this.stateUpdatingResumesAt)
                .putInt(TAG_TOTAL_EJECTIONS_NEEDED, this.totalEjectionsNeeded);

        ListTag<CompoundTag> eject = new ListTag<>(TAG_ITEMS_TO_EJECT);
        for (Item item : this.itemsToEject) {
            eject.add(NBTIO.putItemHelper(item));
        }
        data.putList(eject);
        this.rewardedPlayers.writeTo(data, TAG_REWARDED_PLAYERS);
        return data;
    }

    @Override
    public CompoundTag getSpawnCompound() {
        ListTag<LongTag> connected = new ListTag<>(TAG_CONNECTED_PLAYERS);
        for (long playerId : this.connectedPlayers) {
            connected.add(new LongTag(playerId));
        }

        return new CompoundTag()
                .putString("id", BLOCK_ENTITY_ID)
                .putInt("x", (int) this.x)
                .putInt("y", (int) this.y)
                .putInt("z", (int) this.z)
                .putBoolean("isMovable", this.movable)
                .putCompound(TAG_DISPLAY_ITEM, NBTIO.putItemHelper(this.displayItem))
                .putList(connected)
                .putFloat(TAG_CONNECTED_PARTICLE_RANGE, (float) this.connectedParticleRange);
    }
}
