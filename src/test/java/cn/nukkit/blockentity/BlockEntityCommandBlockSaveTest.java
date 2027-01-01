package cn.nukkit.blockentity;

import cn.nukkit.Player;
import cn.nukkit.Server;
import cn.nukkit.block.Block;
import cn.nukkit.block.BlockCommandBlock;
import cn.nukkit.command.ExecutorCommandSender;
import cn.nukkit.command.defaults.GiveCommand;
import cn.nukkit.command.utils.CommandLogger;
import cn.nukkit.item.Item;
import cn.nukkit.lang.BaseLang;
import cn.nukkit.lang.TextContainer;
import cn.nukkit.level.GameRule;
import cn.nukkit.level.GameRules;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.math.BlockFace;
import cn.nukkit.nbt.NBTIO;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.network.protocol.BlockEntityDataPacket;
import cn.nukkit.plugin.PluginManager;
import cn.nukkit.scheduler.ServerScheduler;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.ByteOrder;
import java.util.Collections;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.*;

/**
 * Verifies that the command block entity persists its {@code command} (and name)
 * across a {@code saveNBT()} -> reconstruct -> {@code initBlockEntity()} round-trip.
 * <p>
 * Regression guard for the same field-initialization-order trap that affected
 * {@link cn.nukkit.entity.item.EntityMinecartCommandBlock}: {@link BlockEntity}'s
 * constructor calls {@code initBlockEntity()} up the {@code super()} chain, which
 * runs <em>before</em> the subclass's field initializers (e.g. {@code command = ""}).
 * Those initializers therefore executed <em>after</em> {@code initBlockEntity()} had
 * loaded the persisted values from NBT, silently clobbering them with defaults.
 */
public class BlockEntityCommandBlockSaveTest {

    private static Server serverMock;
    private static PluginManager pluginManagerMock;

    @BeforeAll
    static void init() throws Exception {
        Block.init();
        // Required so BlockEntity.saveNBT() can resolve the save id via getSaveId().
        BlockEntity.registerBlockEntity(BlockEntity.COMMAND_BLOCK, BlockEntityCommandBlock.class);
        serverMock = mock(Server.class);
        doCallRealMethod().when(serverMock).dispatchCommandAndWait(any(BlockEntityCommandBlock.class), anyString(), eq(10_000L));
        pluginManagerMock = mock(PluginManager.class);
        lenient().when(serverMock.getPluginManager()).thenReturn(pluginManagerMock);
        Field instanceField = Server.class.getDeclaredField("instance");
        instanceField.setAccessible(true);
        instanceField.set(null, serverMock);
    }

    @AfterAll
    static void cleanup() throws Exception {
        Field instanceField = Server.class.getDeclaredField("instance");
        instanceField.setAccessible(true);
        instanceField.set(null, null);
    }

    private static Level newMockLevel() {
        Level level = mock(Level.class);
        lenient().when(level.getChunkPlayers(0, 0)).thenReturn(Collections.emptyMap());
        lenient().when(level.getServer()).thenReturn(serverMock);
        GameRules gameRules = mock(GameRules.class);
        lenient().when(level.getGameRules()).thenReturn(gameRules);
        lenient().when(gameRules.getBoolean(GameRule.COMMAND_BLOCKS_ENABLED)).thenReturn(true);
        // saveNBT()/getLevelBlock() resolve the backing block; return a command block
        // so isBlockEntityValid() and mode lookups don't NPE.
        lenient().when(level.getBlock(anyVector())).thenReturn(Block.get(Block.COMMAND_BLOCK));
        lenient().when(level.getBlockDataAt(0, 64, 0)).thenReturn(Block.COMMAND_BLOCK);
        return level;
    }

    private static cn.nukkit.math.Vector3 anyVector() {
        return org.mockito.ArgumentMatchers.any(cn.nukkit.math.Vector3.class);
    }

    private static FullChunk newMockChunk(Level level) {
        FullChunk chunk = mock(FullChunk.class);
        LevelProvider provider = mock(LevelProvider.class);
        lenient().when(chunk.getProvider()).thenReturn(provider);
        lenient().doNothing().when(chunk).addBlockEntity(org.mockito.ArgumentMatchers.any());
        lenient().when(level.getProvider()).thenReturn(provider);
        lenient().when(provider.getLevel()).thenReturn(level);
        return chunk;
    }

    private static CompoundTag baseNbt() {
        return new CompoundTag()
                .putString("id", BlockEntity.COMMAND_BLOCK)
                .putInt("x", 0)
                .putInt("y", 64)
                .putInt("z", 0)
                .putBoolean("isMovable", true);
    }

    private static CompoundTag cloneCompound(CompoundTag tag) {
        return tag.clone();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void commandBlockIsTheOnlyBroadcasterEvenThroughExecute(boolean enabled) {
        Level level = newMockLevel();
        when(level.getGameRules().getBoolean(GameRule.COMMAND_BLOCK_OUTPUT)).thenReturn(enabled);
        when(serverMock.getLanguage()).thenReturn(new BaseLang("eng"));
        var admin = mock(Player.class);
        when(pluginManagerMock.getPermissionSubscriptions(Server.BROADCAST_CHANNEL_ADMINISTRATIVE))
                .thenAnswer(call -> new HashSet<>(Set.of(admin)));
        var block = new BlockEntityCommandBlock(newMockChunk(level), baseNbt());
        var sender = new ExecutorCommandSender(block, admin, block.getLocation());
        var command = new GiveCommand("give");
        clearInvocations(serverMock);

        new CommandLogger(command, block, "give", new String[0]).addSuccess("direct").output(true);
        new CommandLogger(command, sender, "give", new String[0]).addSuccess("wrapped").successCount(3).output(true);

        verify(admin, never()).sendMessage(any(TextContainer.class));
        verify(serverMock, times(enabled ? 2 : 0)).broadcast(anyString(), eq(Server.BROADCAST_CHANNEL_ADMINISTRATIVE));
        assertEquals(3, block.getSuccessCount());
        assertEquals("§fwrapped", block.lastOutput);

        var player = mock(Player.class);
        when(player.getServer()).thenReturn(serverMock);
        new CommandLogger(command, player, "give", new String[0]).addSuccess("player").output(true);
        verify(admin).sendMessage(any(TextContainer.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {"say hello", "/say hello", "  / say hello"})
    void dispatchesWithoutSlashAndPreservesEditorText(String command) {
        Level level = newMockLevel();
        lenient().when(level.getCurrentTick()).thenReturn(10L);
        var block = new BlockEntityCommandBlock(newMockChunk(level), baseNbt());
        block.setCommand(command);
        block.setPowered(true);
        block.execute(0);
        verify(serverMock).dispatchCommand(block, "say hello");
        assertEquals(command, block.getCommand());
    }

    private static Runnable scheduleCommand(BlockEntityCommandBlock block) {
        var scheduler = mock(ServerScheduler.class);
        when(serverMock.getScheduler()).thenReturn(scheduler);
        block.setAuto(true);
        block.setCommand("say delayed");
        block.setTickDelay(4);

        assertFalse(block.trigger());
        var task = ArgumentCaptor.forClass(Runnable.class);
        verify(scheduler).scheduleDelayedTask(task.capture(), eq(4));
        verify(serverMock, never()).dispatchCommand(block, "say delayed");
        return task.getValue();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void delayedTriggerOnlyRunsWhileTheBlockIsOpen(boolean closeBeforeExecution) {
        Level level = newMockLevel();
        when(level.getCurrentTick()).thenReturn(10L);
        var block = new BlockEntityCommandBlock(newMockChunk(level), baseNbt());
        when(level.getBlockEntityIfLoaded(block)).thenReturn(block);
        var task = scheduleCommand(block);
        if (closeBeforeExecution) block.close();
        task.run();

        verify(serverMock, times(closeBeforeExecution ? 0 : 1)).dispatchCommand(block, "say delayed");
        assertEquals(closeBeforeExecution ? 0L : 10L, block.getLastExecution());
    }

    @Test
    void delayedTriggerDoesNotQueryAnUnloadedLevel() {
        Level level = newMockLevel();
        var block = new BlockEntityCommandBlock(newMockChunk(level), baseNbt());
        var task = scheduleCommand(block);
        when(level.getProvider()).thenReturn(null);

        task.run();

        verify(level, never()).getBlockEntityIfLoaded(block);
        verify(serverMock, never()).dispatchCommand(eq(block), anyString());
    }

    @Test
    void delayedTriggerIgnoresARebuiltCommandBlockAtTheSamePosition() {
        Level level = newMockLevel();
        when(level.getCurrentTick()).thenReturn(10L);
        var chunk = newMockChunk(level);
        var original = new BlockEntityCommandBlock(chunk, baseNbt());
        var task = scheduleCommand(original);
        var replacement = new BlockEntityCommandBlock(chunk, baseNbt());
        replacement.setAuto(true);
        replacement.setCommand("say new");
        when(level.getBlockEntityIfLoaded(original)).thenReturn(replacement);

        task.run();

        verify(serverMock, never()).dispatchCommand(eq(original), anyString());
        verify(serverMock, never()).dispatchCommand(eq(replacement), anyString());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void runningChainOnlySendsLatestOutputWhenEditorOpens(boolean auto) throws IOException {
        Level level = newMockLevel();
        FullChunk chunk = newMockChunk(level);
        var repeating = (BlockCommandBlock) Block.get(Block.REPEATING_COMMAND_BLOCK, 0, level, 0, 64, 0);
        repeating.setBlockFace(BlockFace.EAST);
        var chain = (BlockCommandBlock) Block.get(Block.CHAIN_COMMAND_BLOCK, 0, level, 1, 64, 0);
        when(level.getBlock(repeating)).thenReturn(repeating);
        when(level.getBlock(chain)).thenReturn(chain);
        when(level.getGameRules().getInteger(GameRule.MAX_COMMAND_CHAIN_LENGTH)).thenReturn(1);

        var first = new BlockEntityCommandBlock(chunk, baseNbt());
        first.setAuto(auto);
        first.setPowered(!auto);
        first.setExecutingOnFirstTick(true);
        first.setCommand("time query");
        var next = new BlockEntityCommandBlock(chunk, baseNbt().putInt("x", 1));
        next.setAuto(true);
        next.setCommand("time query");
        when(level.getBlockEntity(chain)).thenReturn(next);
        when(serverMock.dispatchCommand(any(BlockEntityCommandBlock.class), eq("time query"))).thenAnswer(call -> {
            BlockEntityCommandBlock sender = call.getArgument(0);
            sender.sendMessage("Tick " + level.getCurrentTick());
            return true;
        });

        Player player = mock(Player.class);
        player.spawned = true;
        when(player.isCreative()).thenReturn(true);
        when(player.isOp()).thenReturn(true);
        when(player.addWindow(next.getInventory())).thenAnswer(call -> {
            next.getInventory().onOpen(player);
            return 1;
        });
        when(level.getChunkPlayers(0, 0)).thenReturn(Map.of(1, player));
        when(level.getCurrentTick()).thenReturn(10L);
        first.onUpdate();
        when(level.getCurrentTick()).thenReturn(11L);
        first.onUpdate();

        verify(serverMock, times(2)).dispatchCommand(first, "time query");
        verify(serverMock, times(2)).dispatchCommand(next, "time query");
        verify(player, never()).dataPacket(any(BlockEntityDataPacket.class));

        chain.onActivate(Item.AIR_ITEM, player);
        when(level.getCurrentTick()).thenReturn(12L);
        first.onUpdate();
        assertEquals(12L, next.getLastExecution());

        var packet = ArgumentCaptor.forClass(BlockEntityDataPacket.class);
        verify(player).dataPacket(packet.capture());
        var data = NBTIO.read(packet.getValue().namedTag, ByteOrder.LITTLE_ENDIAN, true);
        assertEquals("time query", data.getString(ICommandBlock.TAG_COMMAND));
        assertEquals("Tick 11", data.getString(ICommandBlock.TAG_LAST_OUTPUT));
    }

    @Test
    void commandSurvivesSaveLoadRoundTrip() {
        Level level = newMockLevel();
        FullChunk chunk = newMockChunk(level);

        BlockEntityCommandBlock original = new BlockEntityCommandBlock(chunk, baseNbt());
        original.setCommand("say hello");

        // Simulate a true disk round-trip via a fresh NBT tree (no shared state).
        // The constructor triggers initBlockEntity(), the same path createBlockEntity()
        // takes on load.
        original.saveNBT();
        BlockEntityCommandBlock reloaded = new BlockEntityCommandBlock(chunk, cloneCompound(original.namedTag));

        assertEquals("say hello", reloaded.getCommand(),
                "Command must survive save/load round-trip");
    }

    @Test
    void nameSurvivesSaveLoadRoundTrip() {
        Level level = newMockLevel();
        FullChunk chunk = newMockChunk(level);

        BlockEntityCommandBlock original = new BlockEntityCommandBlock(chunk, baseNbt());
        original.setName("MyName");

        original.saveNBT();
        BlockEntityCommandBlock reloaded = new BlockEntityCommandBlock(chunk, cloneCompound(original.namedTag));

        assertEquals("MyName", reloaded.getName(),
                "CommandSender name must survive save/load round-trip");
    }

    @Test
    void spawnCompoundCarriesCommandAfterLoad() {
        // Regression for "command executes but GUI shows it blank": the editor reads
        // the Command field from getSpawnCompound()'s BlockEntityDataPacket. The loaded
        // command must reach it, otherwise the input box is empty.
        Level level = newMockLevel();
        FullChunk chunk = newMockChunk(level);

        BlockEntityCommandBlock original = new BlockEntityCommandBlock(chunk, baseNbt());
        original.setCommand("say hello");
        original.saveNBT();

        BlockEntityCommandBlock reloaded = new BlockEntityCommandBlock(chunk, cloneCompound(original.namedTag));
        CompoundTag spawnNbt = reloaded.getSpawnCompound();

        assertEquals("say hello", spawnNbt.getString(ICommandBlock.TAG_COMMAND),
                "getSpawnCompound must carry the loaded command so the client GUI can show it");
    }
}
