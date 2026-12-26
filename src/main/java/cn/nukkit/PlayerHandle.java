package cn.nukkit;

import cn.nukkit.event.player.PlayerJumpEvent;
import cn.nukkit.form.window.FormWindow;
import cn.nukkit.form.window.FormWindowDialog;
import cn.nukkit.inventory.Inventory;
import cn.nukkit.inventory.PlayerUIInventory;
import cn.nukkit.inventory.transaction.*;
import cn.nukkit.level.Location;
import cn.nukkit.level.PlayerBlobCacheState;
import cn.nukkit.level.PlayerSubChunkRequestState;
import cn.nukkit.level.Position;
import cn.nukkit.math.Vector3;
import cn.nukkit.network.SourceInterface;
import cn.nukkit.network.protocol.PlayerFogPacket;
import cn.nukkit.network.protocol.ProtocolInfo;
import cn.nukkit.network.session.NetworkPlayerSession;
import cn.nukkit.network.session.login.NetworkSessionState;
import cn.nukkit.resourcepacks.ResourcePack;
import cn.nukkit.scheduler.AsyncTask;
import cn.nukkit.utils.DummyBossBar;
import cn.nukkit.utils.LoginChainData;
import com.google.common.base.Preconditions;
import com.google.common.cache.Cache;
import com.google.common.collect.BiMap;
import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;
import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * A PlayerHandle is used to access a player's protected data.
 */
@SuppressWarnings("ClassCanBeRecord")
public final class PlayerHandle {
    public final @NotNull Player player;

    public PlayerHandle(@NotNull Player player) {
        this.player = player;
    }

    public int getProtocol() {
        NetworkSessionState state = getSessionState();
        if (state != null && state.getProtocol().getGameVersion() != null) {
            return state.getProtocol().getGameVersion().getProtocol();
        }
        return player.protocol;
    }

    public void setGameVersion(GameVersion gameVersion) {
        player.gameVersion = gameVersion;
        player.protocol = gameVersion.getProtocol();
        NetworkSessionState state = getSessionState();
        if (state != null) {
            state.getProtocol().setGameVersion(gameVersion);
        }
    }

    public GameVersion getGameVersion() {
        NetworkSessionState state = getSessionState();
        if (state != null && state.getProtocol().getGameVersion() != null) {
            return state.getProtocol().getGameVersion();
        }
        return player.gameVersion;
    }

    public NetworkPlayerSession getNetworkSession() {
        return player.networkSession;
    }

    public PlayerBlobCacheState getBlobCacheState() {
        return player.blobCacheState;
    }

    public PlayerSubChunkRequestState getSubChunkRequestState() {
        return player.subChunkRequestState;
    }

    public void queueResourcePackChunk(ResourcePack resourcePack, int chunkIndex) {
        player.queueResourcePackChunk(resourcePack, chunkIndex);
    }


    public void sendPlayStatus(int status) {
        player.sendPlayStatus(status);
    }

    public void sendPlayStatus(int status, boolean immediate) {
        player.sendPlayStatus(status, immediate);
    }

    public boolean handleRespawnRequest() {
        return player.handleRespawnRequest();
    }

    /*public long getBreakingBlockTime() {
        return player.breakingBlockTime;
    }

    public void setBreakingBlockTime(long breakingBlockTime) {
        player.breakingBlockTime = breakingBlockTime;
    }

    public double getBlockBreakProgress() {
        return player.blockBreakProgress;
    }

    public void setBlockBreakProgress(double blockBreakProgress) {
        player.blockBreakProgress = blockBreakProgress;
    }*/

    public SourceInterface getInterfaz() {
        return player.interfaz;
    }

    public BiMap<Inventory, Integer> getWindows() {
        return player.windows;
    }

    public BiMap<Integer, Inventory> getWindowIndex() {
        return player.windowIndex;
    }

    public Set<Integer> getPermanentWindows() {
        return player.permanentWindows;
    }

    /**
     * 仅主线程可访问原始可变队列 / Raw mutable queue, main thread only.
     *
     * @deprecated 使用 {@link #getLoadQueueSnapshot()} 或 {@link #requestChunkRetry(long)} / Use the snapshot or the semantic retry API.
     */
    @Deprecated
    public LongLinkedOpenHashSet getLoadQueue() {
        Preconditions.checkState(player.getServer().isPrimaryThread(), "loadQueue is main-thread only");
        return player.loadQueue;
    }

    /** 返回主线程队列快照 / Return a main-thread snapshot of the queue. */
    public LongLinkedOpenHashSet getLoadQueueSnapshot() {
        Preconditions.checkState(player.getServer().isPrimaryThread(), "loadQueue is main-thread only");
        return new LongLinkedOpenHashSet(player.loadQueue);
    }

    /** 可从任意线程请求重试，由主线程校验并应用 / Thread-safe retry request, validated and applied on the main thread. */
    public void requestChunkRetry(long index) {
        player.requestChunkRetry(index);
    }

    public Map<UUID, Player> getHiddenPlayers() {
        return player.hiddenPlayers;
    }

    /*public int getChunksPerTick() {
        return player.chunksPerTick;
    }

    public int getSpawnThreshold() {
        return player.spawnThreshold;
    }*/

    public int getWindowCnt() {
        return player.windowCnt;
    }

    public void setWindowCnt(int windowCnt) {
        player.windowCnt = windowCnt;
    }

    public void setClosingWindowId(int closingWindowId) {
        player.closingWindowId = closingWindowId;
    }

    /*public int getMessageCounter() {
        return player.messageCounter;
    }

    public void setMessageCounter(int messageCounter) {
        player.messageCounter = messageCounter;
    }*/

    public PlayerUIInventory getPlayerUIInventory() {
        return player.playerUIInventory;
    }

    public void setPlayerUIInventory(PlayerUIInventory playerUIInventory) {
        player.playerUIInventory = playerUIInventory;
    }

    public CraftingTransaction getCraftingTransaction() {
        return player.craftingTransaction;
    }

    public void setCraftingTransaction(CraftingTransaction craftingTransaction) {
        player.craftingTransaction = craftingTransaction;
    }

    public EnchantTransaction getEnchantTransaction() {
        return player.enchantTransaction;
    }

    public void setEnchantTransaction(EnchantTransaction enchantTransaction) {
        player.enchantTransaction = enchantTransaction;
    }

    public RepairItemTransaction getRepairItemTransaction() {
        return player.repairItemTransaction;
    }

    public void setRepairItemTransaction(RepairItemTransaction repairItemTransaction) {
        player.repairItemTransaction = repairItemTransaction;
    }

    /*public GrindstoneTransaction getGrindstoneTransaction() {
        return player.grindstoneTransaction;
    }

    public void setGrindstoneTransaction(GrindstoneTransaction grindstoneTransaction) {
        player.grindstoneTransaction = grindstoneTransaction;
    }*/

    public SmithingTransaction getSmithingTransaction() {
        return player.smithingTransaction;
    }

    public void setSmithingTransaction(SmithingTransaction smithingTransaction) {
        player.smithingTransaction = smithingTransaction;
    }

    public TradingTransaction getTradingTransaction() {
        return player.tradingTransaction;
    }

    public void setTradingTransaction(TradingTransaction tradingTransaction) {
        player.tradingTransaction = tradingTransaction;
    }

    public long getRandomClientId() {
        return player.randomClientId;
    }

    public void setRandomClientId(long randomClientId) {
        player.randomClientId = randomClientId;
    }

    public Location getForceMovement() {
        return player.forceMovement;
    }

    public void setForceMovement(Location forceMovement) {
        player.forceMovement = forceMovement;
    }

    public Location getTeleportPosition() {
        return player.teleportPosition;
    }

    public void setTeleportPosition(Location teleportPosition) {
        player.teleportPosition = teleportPosition;
    }

    public void setConnected(boolean connected) {
        player.connected = connected;
    }

    /*public void setSocketAddress(InetSocketAddress socketAddress) {
        player.socketAddress = socketAddress;
    }*/

    public boolean isRemoveFormat() {
        return player.removeFormat;
    }

    public String getUsername() {
        return player.username;
    }

    public void setUsername(String username) {
        player.username = username;
    }

    public String getIusername() {
        return player.iusername;
    }

    public void setIusername(String iusername) {
        player.iusername = iusername;
    }

    public String getDisplayName() {
        return player.displayName;
    }

    public void setDisplayName(String displayName) {
        player.displayName = displayName;
    }

    public int getStartAction() {
        return player.startAction;
    }

    public void setStartAction(int startAction) {
        player.startAction = startAction;
    }

    public Vector3 getSleeping() {
        return player.sleeping;
    }

    public void setSleeping(Vector3 sleeping) {
        player.sleeping = sleeping;
    }

    /*public Long getClientID() {
        return player.clientID;
    }

    public void setClientID(Long clientID) {
        player.clientID = clientID;
    }

    public int getChunkLoadCount() {
        return player.chunkLoadCount;
    }

    public void setChunkLoadCount(int chunkLoadCount) {
        player.chunkLoadCount = chunkLoadCount;
    }*/

    public int getNextChunkOrderRun() {
        return player.nextChunkOrderRun;
    }

    public void setNextChunkOrderRun(int nextChunkOrderRun) {
        player.nextChunkOrderRun = nextChunkOrderRun;
    }

    public Vector3 getNewPosition() {
        return player.newPosition;
    }

    public void setNewPosition(Vector3 newPosition) {
        player.newPosition = newPosition;
    }

    public void handleLegacyJump() {
        player.pendingJumpTick = player.getServer().getTick();
        if (getProtocol() >= ProtocolInfo.v1_2_0) {
            player.getServer().getPluginManager().callEvent(new PlayerJumpEvent(player));
        }
    }

    public int getChunkRadius() {
        return player.chunkRadius;
    }

    public void setChunkRadius(int chunkRadius) {
        if (player.chunkRadius != chunkRadius) {
            player.nextChunkOrderRun = 0;
        }
        player.chunkRadius = chunkRadius;
    }

    public Position getSpawnPosition() {
        return player.spawnPosition;
    }

    public void setSpawnPosition(Position spawnPosition) {
        player.spawnPosition = spawnPosition;
    }

    /*public Position getSpawnBlockPosition() {
        return player.spawnBlockPosition;
    }

    public void setSpawnBlockPosition(Position spawnBlockPosition) {
        player.spawnBlockPosition = spawnBlockPosition;
    }*/

    public void setInAirTicks(int inAirTicks) {
        player.inAirTicks = inAirTicks;
    }

    public int getStartAirTicks() {
        return player.startAirTicks;
    }

    public void setStartAirTicks(int startAirTicks) {
        player.startAirTicks = startAirTicks;
    }

    public boolean isCheckMovement() {
        return player.checkMovement;
    }

    public void setFoodData(PlayerFood foodData) {
        player.foodData = foodData;
    }

    /*public int getLastEnderPearl() {
        return player.lastEnderPearl;
    }

    public void setLastEnderPearl(int lastEnderPearl) {
        player.lastEnderPearl = lastEnderPearl;
    }

    public void setLastChorusFruitTeleport(int lastChorusFruitTeleport) {
        player.lastChorusFruitTeleport = lastChorusFruitTeleport;
    }*/

    public int getFormWindowCount() {
        return player.formWindowCount;
    }

    public void setFormWindowCount(int formWindowCount) {
        player.formWindowCount = formWindowCount;
    }

    public Map<Integer, FormWindow> getFormWindows() {
        return player.formWindows;
    }

    public void setFormWindows(Map<Integer, FormWindow> formWindows) {
        player.formWindows = formWindows;
    }

    public Map<Integer, FormWindow> getServerSettings() {
        return player.serverSettings;
    }

    public void setServerSettings(Map<Integer, FormWindow> serverSettings) {
        player.serverSettings = serverSettings;
    }

    public Cache<String, FormWindowDialog> getDialogWindows() {
        return player.dialogWindows;
    }

    public void setDialogWindows(Cache<String, FormWindowDialog> dialogWindows) {
        player.dialogWindows = dialogWindows;
    }

    public void setDummyBossBars(Map<Long, DummyBossBar> dummyBossBars) {
        player.dummyBossBars = dummyBossBars;
    }

    public boolean isShouldLogin() {
        NetworkSessionState state = getSessionState();
        if (state != null) {
            return state.getLogin().isShouldLogin();
        }
        return player.shouldLogin;
    }

    public void setShouldLogin(boolean shouldLogin) {
        player.shouldLogin = shouldLogin;
        NetworkSessionState state = getSessionState();
        if (state != null) {
            state.getLogin().setShouldLogin(shouldLogin);
        }
    }

    /*public double getLastRightClickTime() {
        return player.lastRightClickTime;
    }

    public void setLastRightClickTime(double lastRightClickTime) {
        player.lastRightClickTime = lastRightClickTime;
    }

    public Vector3 getLastRightClickPos() {
        return player.lastRightClickPos;
    }

    public void setLastRightClickPos(Vector3 lastRightClickPos) {
        player.lastRightClickPos = lastRightClickPos;
    }

    public void setLastInAirTick(int lastInAirTick) {
        player.lastInAirTick = lastInAirTick;
    }

    public int getLastPlayerdLevelUpSoundTime() {
        return player.lastPlayerdLevelUpSoundTime;
    }

    public void setLastPlayerdLevelUpSoundTime(int lastPlayerdLevelUpSoundTime) {
        player.lastPlayerdLevelUpSoundTime = lastPlayerdLevelUpSoundTime;
    }

    public void setLastAttackEntity(Entity lastAttackEntity) {
        player.lastAttackEntity = lastAttackEntity;
    }*/

    public List<PlayerFogPacket.Fog> getFogStack() {
        return player.fogStack;
    }

    public void setFogStack(List<PlayerFogPacket.Fog> fogStack) {
        player.fogStack = fogStack;
    }

    /*public void setLastBeAttackEntity(Entity lastBeAttackEntity) {
        player.lastBeAttackEntity = lastBeAttackEntity;
    }*/

    public void setLoginChainData(LoginChainData loginChainData) {
        player.loginChainData = loginChainData;
    }

    public LoginChainData getLoginChainData() {
        return player.loginChainData;
    }

    public boolean isVerified() {
        NetworkSessionState state = getSessionState();
        if (state != null) {
            return state.getLogin().isLoginVerified();
        }
        return player.loginVerified;
    }

    public void setVerified(boolean verified) {
        player.loginVerified = verified;
        NetworkSessionState state = getSessionState();
        if (state != null) {
            state.getLogin().setLoginVerified(verified);
        }
    }

    public boolean isAwaitingEncryptionHandshake() {
        NetworkSessionState state = getSessionState();
        if (state != null) {
            return state.getLogin().isAwaitingEncryptionHandshake();
        }
        return player.awaitingEncryptionHandshake;
    }

    public void setAwaitingEncryptionHandshake(boolean awaitingEncryptionHandshake) {
        player.awaitingEncryptionHandshake = awaitingEncryptionHandshake;
        NetworkSessionState state = getSessionState();
        if (state != null) {
            state.getLogin().setAwaitingEncryptionHandshake(awaitingEncryptionHandshake);
        }
    }

    public AsyncTask getPreLoginEventTask() {
        return player.preLoginEventTask;
    }

    public void setPreLoginEventTask(AsyncTask preLoginEventTask) {
        player.preLoginEventTask = preLoginEventTask;
    }

    public void completeLoginSequence() {
        player.completeLoginSequence();
    }

    public void processLogin() {
        player.processLogin();
    }

    public void processPreLogin() {
        player.processPreLogin();
    }

    public void doFirstSpawn() {
        player.doFirstSpawn();
    }

    public boolean isLoginPacketReceived() {
        NetworkSessionState state = getSessionState();
        if (state != null) {
            return state.getLogin().isLoginPacketReceived();
        }
        return player.loginPacketReceived;
    }

    private NetworkSessionState getSessionState() {
        return player.networkSession != null ? player.networkSession.getState() : null;
    }
}
