package cn.nukkit;

import cn.nukkit.block.Block;
import cn.nukkit.blockentity.BlockEntity;
import cn.nukkit.blockentity.BlockEntityBrushableBlock;
import cn.nukkit.event.entity.EntityInventoryChangeEvent;
import cn.nukkit.event.player.PlayerInteractEvent;
import cn.nukkit.event.player.PlayerItemConsumeEvent;
import cn.nukkit.event.player.PlayerItemHeldEvent;
import cn.nukkit.inventory.Inventory;
import cn.nukkit.inventory.PlayerInventory;
import cn.nukkit.inventory.PlayerOffhandInventory;
import cn.nukkit.inventory.PlayerUIInventory;
import cn.nukkit.inventory.transaction.data.ReleaseItemData;
import cn.nukkit.inventory.transaction.data.UseItemData;
import cn.nukkit.item.*;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.math.BlockFace;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.math.Vector3;
import cn.nukkit.math.Vector3f;
import cn.nukkit.network.SourceInterface;
import cn.nukkit.network.process.processor.common.MobEquipmentProcessor;
import cn.nukkit.network.protocol.*;
import cn.nukkit.network.protocol.types.AuthInputAction;
import cn.nukkit.network.protocol.types.NetworkInventoryAction;
import cn.nukkit.network.session.NetworkPlayerSession;
import cn.nukkit.potion.Effect;
import cn.nukkit.potion.Potion;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.InetSocketAddress;
import java.util.EnumSet;

import static cn.nukkit.network.protocol.InventoryTransactionPacket.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PlayerUseItemTransactionTest {
    private int tick = 100;
    private Server server;
    private TestPlayer player;
    private boolean previousLimit;
    private boolean previousAuthoritativeInventory;

    @BeforeEach
    void setUp() {
        MockServer.reset();
        server = MockServer.get();
        previousLimit = server.doNotLimitInteractions;
        previousAuthoritativeInventory = server.serverAuthoritativeInventory;
        server.doNotLimitInteractions = false;
        when(server.getTick()).thenAnswer(call -> tick);
        when(server.getDefaultLevel().getServer()).thenReturn(server);
        SourceInterface source = mock(SourceInterface.class);
        when(source.getSession(any(InetSocketAddress.class))).thenReturn(mock(NetworkPlayerSession.class));
        player = new TestPlayer(source);
        assertTrue(player.getInventory().setItem(0, new HoldItem()));
        assertTrue(player.getInventory().setItem(1, new HoldItem()));
    }

    @AfterEach
    void tearDown() {
        server.doNotLimitInteractions = previousLimit;
        server.serverAuthoritativeInventory = previousAuthoritativeInventory;
        MockServer.reset();
    }

    @Test
    void releaseWinsOverDelayedStartsAndIdleIsConfirmedToTheOwner() {
        click();
        release();
        auth(false, null);
        auth(false, null);
        tick += 20;
        auth(true, null);
        assertFalse(player.isUsingItem());
        assertEquals(tick, player.lastFlags.frame);
        assertEquals(0, player.lastFlags.metadata.getLong(Player.DATA_FLAGS) & (1L << Player.DATA_FLAG_ACTION));
        actionStart();
        assertFalse(player.isUsingItem());
        verify(server.getPluginManager(), times(1)).callEvent(any(PlayerInteractEvent.class));
    }

    @Test
    void missedSwingDoesNotReleaseOrRestartTheHold() {
        click();
        int start = player.getStartActionTick();
        tick += 6;
        PlayerActionPacket action = new PlayerActionPacket();
        action.action = PlayerActionPacket.ACTION_MISSED_SWING;
        player.handleDataPacket(action);
        assertTrue(player.isUsingItem());
        assertEquals(start, player.getStartActionTick());

        PlayerAuthInputPacket input = new PlayerAuthInputPacket();
        input.setPosition(new Vector3f(0, 65.62f, 0));
        input.setTick(++tick);
        input.setInputData(EnumSet.of(AuthInputAction.MISSED_SWING));
        player.handleDataPacket(input);
        assertTrue(player.isUsingItem());
        assertEquals(start, player.getStartActionTick());
        release();
        auth(true, null);
        assertFalse(player.isUsingItem());
        verify(server.getPluginManager(), times(1)).callEvent(any(PlayerInteractEvent.class));
    }

    private InventoryTransactionPacket brushClick() {
        InventoryTransactionPacket tx = press();
        tx.gameVersion = player.getGameVersion();
        tx.protocol = player.protocol;
        UseItemData data = (UseItemData) tx.transactionData;
        if (tx.protocol < ProtocolInfo.v1_21_20) {
            data.hasTriggerType = false;
            data.triggerType = UseItemData.TRIGGER_UNKNOWN;
        }
        data.actionType = USE_ITEM_ACTION_CLICK_BLOCK;
        data.blockPos = new BlockVector3(0, 63, 0);
        data.clickPos = new Vector3f(0.5f, 1, 0.5f);
        data.face = BlockFace.UP;
        return tx;
    }

    private void sendBrushClick(InventoryTransactionPacket tx, boolean embedded, boolean start) {
        if (embedded) {
            auth(start, tx);
        } else {
            player.handleInventoryTransactionPacket(tx);
        }
    }

    @ParameterizedTest
    @CsvSource({"V1_20_0,false", "V1_21_20,true", "V1_26_70,true", "V1_26_70,false"})
    void defaultInteractionLimitLetsTheBlockPaceContinuousBrushing(GameVersion version, boolean embedded) {
        assertFalse(server.doNotLimitInteractions);
        server.serverAuthoritativeInventory = true;
        player.playerUIInventory = new PlayerUIInventory(player);
        player.gameVersion = version;
        player.protocol = version.getProtocol();
        player.getInventory().setItem(0, new ItemBrush());
        var level = player.level;
        var chunk = mock(FullChunk.class);
        var provider = mock(LevelProvider.class);
        when(chunk.getProvider()).thenReturn(provider);
        when(provider.getLevel()).thenReturn(level);
        when(level.getCurrentTick()).thenAnswer(call -> (long) tick);
        Block sand = Block.get(Block.SUSPICIOUS_SAND, 0, level, 0, 63, 0);
        when(level.getBlock(any(Vector3.class))).thenReturn(sand);
        when(level.getBlock(0, 63, 0, false)).thenReturn(sand);
        var tile = new BlockEntityBrushableBlock(chunk, BlockEntity.getDefaultCompound(sand, BlockEntity.BRUSHABLE_BLOCK));
        when(level.getBlockEntity(any(Vector3.class))).thenReturn(tile);
        when(level.useItemOn(any(Vector3.class), any(ItemBrush.class), eq(BlockFace.UP),
                anyFloat(), anyFloat(), anyFloat(), eq(player))).thenAnswer(call -> {
            Item held = call.getArgument(1);
            assertTrue(held.onActivate(level, player, Block.get(Block.AIR), sand, BlockFace.UP, 0.5, 1, 0.5));
            return held;
        });

        InventoryTransactionPacket tx = brushClick();
        sendBrushClick(tx, embedded, true);
        player.resetPacketCounters();
        UseItemData data = (UseItemData) tx.transactionData;
        if (data.hasTriggerType) {
            data.triggerType = UseItemData.TRIGGER_SIMULATION_TICK;
        }
        for (int elapsed = 1; elapsed <= 20; elapsed++) {
            tick++;
            sendBrushClick(tx, embedded, false);
            player.resetPacketCounters();
            assertEquals(1 + elapsed / 10, tile.getBrushCount());
        }
        assertEquals(100, player.getStartActionTick());
        assertEquals(embedded ? 0 : 21, player.inventoryRefreshes);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void brushWearDoesNotOverwriteAnInventoryListenersReplacement(boolean embedded) {
        PlayerInventory inventory = player.getInventory();
        inventory.setItem(0, new ItemBrush());
        Item diamonds = Item.get(Item.DIAMOND, 0, 32);
        when(player.level.useItemOn(any(Vector3.class), any(ItemBrush.class), eq(BlockFace.UP),
                anyFloat(), anyFloat(), anyFloat(), eq(player))).thenAnswer(call -> {
            Item held = call.getArgument(1);
            held.setDamage(1);
            return held;
        });
        var plugins = server.getPluginManager();
        doAnswer(call -> {
            EntityInventoryChangeEvent event = call.getArgument(0);
            if (event.getNewItem() instanceof ItemBrush) {
                inventory.setItem(0, diamonds);
            }
            return null;
        }).when(plugins).callEvent(any(EntityInventoryChangeEvent.class));

        sendBrushClick(brushClick(), embedded, true);
        assertTrue(diamonds.equalsExact(inventory.getItemInHand()));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void heldBrushProcessesRepeatedClicksUntilReleaseOrSlotChange(boolean embedded) {
        server.doNotLimitInteractions = true;
        player.getInventory().setItem(0, new ItemBrush());
        Block stone = Block.get(Block.STONE);
        when(player.level.useItemOn(any(Vector3.class), any(ItemBrush.class), eq(BlockFace.UP),
                anyFloat(), anyFloat(), anyFloat(), eq(player))).thenAnswer(call -> {
            Item held = call.getArgument(1);
            assertTrue(held.onActivate(player.level, player, Block.get(Block.AIR), stone, BlockFace.UP, 0.5, 1, 0.5));
            return held;
        });
        InventoryTransactionPacket tx = brushClick();
        UseItemData data = (UseItemData) tx.transactionData;
        sendBrushClick(tx, embedded, true);
        assertTrue(player.isUsingItem());
        tick += 10;
        data.triggerType = UseItemData.TRIGGER_SIMULATION_TICK;
        sendBrushClick(tx, embedded, false);
        assertEquals(100, player.getStartActionTick());
        verify(player.level, times(2)).useItemOn(any(Vector3.class), any(ItemBrush.class), eq(BlockFace.UP),
                anyFloat(), anyFloat(), anyFloat(), eq(player));
        release();
        tick += 10;
        sendBrushClick(tx, embedded, false);
        assertFalse(player.isUsingItem());
        verify(player.level, times(2)).useItemOn(any(Vector3.class), any(ItemBrush.class), eq(BlockFace.UP),
                anyFloat(), anyFloat(), anyFloat(), eq(player));
        data.triggerType = UseItemData.TRIGGER_PLAYER_INPUT;
        player.handleInventoryTransactionPacket(tx);
        assertEquals(tick, player.getStartActionTick());
        equipment(1);
        assertFalse(player.isUsingItem());
        auth(false, tx);
        assertEquals(1, player.getInventory().getHeldItemIndex());
        assertFalse(player.isUsingItem());
        data.triggerType = UseItemData.TRIGGER_SIMULATION_TICK;
        player.handleInventoryTransactionPacket(tx);
        assertEquals(1, player.getInventory().getHeldItemIndex());
        assertFalse(player.isUsingItem());
    }

    @Test
    void twoRealPressesInTheSameTickAreIndependent() {
        assertFalse(server.doNotLimitInteractions);
        click();
        release();
        click();
        auth(true, null);
        assertTrue(player.isUsingItem());
        release();
        verify(server.getPluginManager(), times(2)).callEvent(any(PlayerInteractEvent.class));
    }

    @Test
    void fullSimulationTransactionsCanStartUseAndRepeatWithoutResettingTheTimer() {
        click();
        tick += 40;
        player.handleInventoryTransactionPacket(simulation());
        assertTrue(player.isUsingItem());
        assertEquals(100, player.getStartActionTick());
        release();

        tick += 3;
        player.handleInventoryTransactionPacket(simulation());
        assertTrue(player.isUsingItem());
        assertEquals(tick, player.getStartActionTick());
        release();
        auth(false, simulation());
        assertTrue(player.isUsingItem());
        release();
        auth(true, simulation());
        assertTrue(player.isUsingItem());
        int start = tick;
        tick++;
        auth(true, simulation());
        assertEquals(start, player.getStartActionTick());
        release();
        verify(server.getPluginManager(), times(6)).callEvent(any(PlayerInteractEvent.class));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 12})
    void timedClicksRepeatInteractionWithoutRestartingTheHold(int gap) {
        int[] calls = new int[2];
        player.getInventory().setItem(0, new HoldItem() {
            @Override public int getUseDuration() { return 72000; }
            @Override public boolean onClickAir(Player player, Vector3 direction) {
                assertEquals(calls[0] != 0, player.isUsingItem());
                calls[0]++;
                return true;
            }
            @Override public boolean onRelease(Player player, int ticksUsed) {
                assertEquals(gap + 12, ticksUsed);
                calls[1]++;
                return true;
            }
            @Override public boolean onUse(Player player, int ticksUsed) {
                return fail("a repeated click cannot finish a timed hold early");
            }
        });
        click();
        tick += gap;
        click();
        auth(true, null);
        assertEquals(100, player.getStartActionTick());
        tick += 12;
        release();
        assertArrayEquals(new int[]{2, 1}, calls);
        verify(server.getPluginManager(), times(2)).callEvent(any(PlayerInteractEvent.class));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 2, 12})
    void releaseAllowsAnImmediateNewPressFromEitherTransport(int gap) {
        click();
        release();
        tick += gap;
        auth(true, press());
        assertTrue(player.isUsingItem());
        release();
        tick += gap;
        click();
        release();
        verify(server.getPluginManager(), times(3)).callEvent(any(PlayerInteractEvent.class));
    }

    @Test
    void embeddedClickWhileHoldingDispatchesOnceEvenWithAStartFlag() {
        click();
        tick += 12;
        auth(true, press());
        assertTrue(player.isUsingItem());
        assertEquals(100, player.getStartActionTick());
        release();
        verify(server.getPluginManager(), times(2)).callEvent(any(PlayerInteractEvent.class));
    }

    @Test
    void slotChangeDuringSecondClickAbortsTheHoldWithoutCompletingIt() {
        player.getInventory().setItem(0, new HoldItem() {
            @Override public int getUseDuration() { return 12; }
            @Override public boolean onUse(Player player, int ticksUsed) {
                return fail("interrupted hold");
            }
        });
        click();
        tick += 12;
        var plugins = server.getPluginManager();
        doAnswer(call -> {
            player.getInventory().setHeldItemIndex(1);
            return null;
        }).when(plugins).callEvent(any(PlayerInteractEvent.class));
        player.handleInventoryTransactionPacket(press());
        assertEquals(1, player.getInventory().getHeldItemIndex());
        assertFalse(player.isUsingItem());
    }

    @Test
    void secondExplicitClickCompletesUntimedItemExactlyOnce() {
        int[] calls = new int[2];
        player.getInventory().setItem(0, new HoldItem() {
            @Override public boolean onClickAir(Player player, Vector3 direction) {
                calls[0]++;
                return true;
            }
            @Override public boolean onUse(Player player, int ticksUsed) {
                assertFalse(player.isUsingItem());
                assertEquals(12, ticksUsed);
                calls[1]++;
                return true;
            }
        });
        click();
        click();
        tick += 12;
        assertFalse(player.processAutoCompletion());
        assertTrue(player.isUsingItem());
        assertArrayEquals(new int[]{2, 0}, calls);
        player.handleInventoryTransactionPacket(press());
        assertFalse(player.isUsingItem());
        release();
        assertArrayEquals(new int[]{3, 1}, calls);
        verify(server.getPluginManager(), times(3)).callEvent(any(PlayerInteractEvent.class));
    }

    @Test
    void cancelledSecondClickLeavesTheOriginalHoldIntact() {
        player.getInventory().setItem(0, new HoldItem() {
            @Override public boolean onUse(Player player, int ticksUsed) {
                fail("cancelled input must not complete use");
                return false;
            }
        });
        click();
        tick += 10;
        var plugins = server.getPluginManager();
        doAnswer(call -> {
            ((PlayerInteractEvent) call.getArgument(0)).setCancelled();
            return null;
        }).when(plugins).callEvent(any(PlayerInteractEvent.class));
        click();
        assertEquals(100, player.getStartActionTick());
        release();
    }

    @Test
    void sameTickHotbarRoundTripKeepsTheTimerAndFiresBothEvents() {
        click();
        tick += 5;
        SetEntityDataPacket previous = player.lastFlags;
        equipment(1);
        assertFalse(player.isUsingItem());
        auth(true, null);
        equipment(0);
        assertTrue(player.isUsingItem());
        assertSame(previous, player.lastFlags);
        assertEquals(100, player.getStartActionTick());
        verify(server.getPluginManager(), times(2)).callEvent(any(PlayerItemHeldEvent.class));
        verify(server.getPluginManager(), times(1)).callEvent(any(PlayerInteractEvent.class));
        release();
    }

    @Test
    void sameSlotConfirmationKeepsHoldingButReturningNextTickEndsUse() {
        click();
        equipment(0);
        assertTrue(player.isUsingItem());
        equipment(1);
        assertFalse(player.isUsingItem());
        tick++;
        auth(true, null);
        assertFalse(player.isUsingItem());
        equipment(0);
        actionStart();
        auth(true, null);
        assertFalse(player.isUsingItem());
        click();
    }

    @Test
    void sameTickHotbarReturnCannotUndoAnInterruption() {
        click();
        equipment(1);
        player.setUsingItem(false);
        equipment(0);
        assertFalse(player.isUsingItem());
    }

    @Test
    void releaseFromTheSelectedSlotPreventsSameTickResumption() {
        click();
        equipment(1);
        finish(RELEASE_ITEM_ACTION_RELEASE, 0, 1);
        equipment(0);
        assertFalse(player.isUsingItem());
    }

    @Test
    void sameTickHotbarReturnCannotReviveAReplacedStack() {
        click();
        equipment(1);
        assertTrue(player.getInventory().setItem(0, Item.get(Item.STICK)));
        assertTrue(player.getInventory().setItem(0, new HoldItem()));
        equipment(0);
        assertFalse(player.isUsingItem());
    }

    @Test
    void cancelledEquipmentChangeKeepsHolding() {
        click();
        var plugins = server.getPluginManager();
        doAnswer(call -> {
            ((PlayerItemHeldEvent) call.getArgument(0)).setCancelled();
            return null;
        }).when(plugins).callEvent(any(PlayerItemHeldEvent.class));
        MobEquipmentPacket packet = new MobEquipmentPacket();
        packet.hotbarSlot = packet.inventorySlot = 1;
        packet.item = player.getInventory().getItem(1);
        MobEquipmentProcessor.INSTANCE.handle(new PlayerHandle(player), packet);
        assertEquals(0, player.getInventory().getHeldItemIndex());
        assertTrue(player.isUsingItem());
    }

    @Test
    void stalePressCannotEquipAnotherSlot() {
        click();
        InventoryTransactionPacket stale = press();
        player.getInventory().setHeldItemIndex(2);
        assertFalse(player.isUsingItem());
        player.handleInventoryTransactionPacket(stale);
        assertEquals(2, player.getInventory().getHeldItemIndex());
        assertFalse(player.isUsingItem());
    }

    @Test
    void sameSlotDurabilityUpdateKeepsTheHoldButChangingNamespaceEndsIt() {
        assertTrue(player.getInventory().setItemInHand(new HoldTool("test:one")));
        click();
        Item worn = player.getInventory().getItemInHand();
        worn.setDamage(3);
        assertTrue(player.getInventory().setItemInHand(worn));
        assertTrue(player.isUsingItem());
        assertTrue(player.getInventory().setItemInHand(new HoldTool("test:two")));
        assertFalse(player.isUsingItem());
        auth(true, null);
        assertFalse(player.isUsingItem());
    }

    @Test
    void releaseAndConsumeOnlyEndUseFromTheSelectedMainHandSlot() {
        click();
        finish(RELEASE_ITEM_ACTION_RELEASE, 1, 0);
        finish(RELEASE_ITEM_ACTION_CONSUME, 0, 1);
        assertTrue(player.isUsingItem());
        finish(RELEASE_ITEM_ACTION_CONSUME, 0, 0);
        auth(true, null);
        assertFalse(player.isUsingItem());
    }

    @Test
    void wrongHandSlotOrStackCannotStartUse() {
        InventoryTransactionPacket tx = press();
        UseItemData data = (UseItemData) tx.transactionData;
        data.hand = 1;
        player.handleInventoryTransactionPacket(tx);
        data.hand = 0;
        data.hotbarSlot = 1;
        player.handleInventoryTransactionPacket(tx);
        data.hotbarSlot = 0;
        data.itemInHand = Item.get(Item.STICK);
        player.handleInventoryTransactionPacket(tx);
        verify(server.getPluginManager(), never()).callEvent(any(PlayerInteractEvent.class));
        assertEquals(0, player.getInventory().getHeldItemIndex());
        auth(true, press());
        assertTrue(player.isUsingItem());
    }

    @Test
    void cancelledClickAllowsAFollowingEmbeddedPress() {
        var plugins = server.getPluginManager();
        doAnswer(call -> {
            ((PlayerInteractEvent) call.getArgument(0)).setCancelled();
            return null;
        }).doNothing().when(plugins).callEvent(any(PlayerInteractEvent.class));
        player.handleInventoryTransactionPacket(press());
        assertFalse(player.isUsingItem());
        auth(true, press());
        assertTrue(player.isUsingItem());
    }

    @Test
    void swappingDuringInteractionAbortsThePressEvenWhenBothItemsMatch() {
        var plugins = server.getPluginManager();
        doAnswer(call -> {
            player.getInventory().setHeldItemIndex(1);
            return null;
        }).when(plugins).callEvent(any(PlayerInteractEvent.class));
        player.handleInventoryTransactionPacket(press());
        assertFalse(player.isUsingItem());
    }

    @Test
    void onlyViaProxyCanStartWithJustAFlag() {
        auth(true, null);
        actionStart();
        assertFalse(player.isUsingItem());
        player.javaClient = true;
        auth(true, null);
        assertTrue(player.isUsingItem());
        release();
        actionStart();
        assertTrue(player.isUsingItem());
        release();
    }

    @ParameterizedTest
    @ValueSource(ints = {Item.APPLE, Item.BOW, Item.TRIDENT, Item.SPYGLASS, Item.POTION, Item.HONEY_BOTTLE,
            Item.BUCKET, Item.CROSSBOW})
    void vanillaHoldsCannotRestartAfterRelease(int id) {
        Item item = Item.get(id, id == Item.BUCKET ? ItemBucket.MILK_BUCKET : 0, 1);
        assertTrue(item.canRelease());
        assertTrue(player.getInventory().setItem(0, item));
        assertTrue(player.getInventory().setItem(2, Item.get(Item.ARROW, 0, 3)));
        click();
        finish(RELEASE_ITEM_ACTION_CONSUME, 0, 0);
        assertFalse(player.isUsingItem());
        tick += 50;
        auth(true, null);
        actionStart();
        assertFalse(player.isUsingItem());
        assertEquals(-1, player.getStartActionTick());
        verify(server.getPluginManager(), times(1)).callEvent(any(PlayerInteractEvent.class));
    }

    @Test
    void slotRoundTripAndWorldChangeCannotTurnAFlagIntoAPress() {
        click();
        equipment(1);
        equipment(0);
        player.preSwitchLevel();
        auth(true, null);
        assertFalse(player.isUsingItem());
        auth(true, press());
        assertTrue(player.isUsingItem());
        release();
    }

    @Test
    void changingWorldDuringInteractionAbortsThePress() {
        var plugins = server.getPluginManager();
        doAnswer(call -> {
            player.preSwitchLevel();
            return null;
        }).when(plugins).callEvent(any(PlayerInteractEvent.class));
        player.handleInventoryTransactionPacket(press());
        assertFalse(player.isUsingItem());
        assertEquals(-1, player.getStartActionTick());
    }

    @Test
    void explicitInterruptionDuringItemCallbackWins() {
        player.getInventory().setItem(0, new HoldItem() {
            @Override public boolean onClickAir(Player player, Vector3 direction) {
                player.setUsingItem(false);
                return true;
            }
        });
        player.handleInventoryTransactionPacket(press());
        assertFalse(player.isUsingItem());
    }

    @Test
    void inventoryListenerCanReplaceTheHeldStackDuringWriteBack() {
        var plugins = server.getPluginManager();
        player.getInventory().setItem(0, new HoldItem() {
            @Override public boolean onClickAir(Player player, Vector3 direction) {
                setDamage(1);
                return true;
            }
        });
        doAnswer(call -> {
            ((EntityInventoryChangeEvent) call.getArgument(0)).setNewItem(Item.get(Item.STICK));
            return null;
        }).when(plugins).callEvent(any(EntityInventoryChangeEvent.class));
        player.handleInventoryTransactionPacket(press());
        assertEquals(Item.STICK, player.getInventory().getItemInHand().getId());
        assertFalse(player.isUsingItem());
    }

    @ParameterizedTest
    @ValueSource(ints = {Item.POTION, Item.BUCKET, Item.STRING_IDENTIFIED_ITEM})
    void drinksAcceptAnExplicitFinishTwoTicksEarlyButNeverASimulation(int id) {
        Effect.init();
        Potion.init();
        Item drink = switch (id) {
            case Item.POTION -> new ItemPotion();
            case Item.BUCKET -> Item.get(Item.BUCKET, ItemBucket.MILK_BUCKET, 1);
            default -> new ItemOminousBottle();
        };
        assertTrue(player.getInventory().setItem(0, drink));
        click();
        tick += 29;
        click();
        tick++;
        assertFalse(player.processAutoCompletion());
        player.handleInventoryTransactionPacket(simulation());
        assertTrue(player.isUsingItem());
        verify(server.getPluginManager(), never()).callEvent(any(PlayerItemConsumeEvent.class));
        player.handleInventoryTransactionPacket(press());
        assertFalse(player.isUsingItem());
        release();
        verify(server.getPluginManager(), times(1)).callEvent(any(PlayerItemConsumeEvent.class));
        assertFalse(drink.equalsFast(player.getInventory().getItemInHand()));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void spearContinuationMayConfirmAPressFromTheOtherTransport(boolean embeddedPress) {
        assertTrue(player.getInventory().setItem(0, new ItemSpearIron()));
        if (embeddedPress) auth(false, press());
        else player.handleInventoryTransactionPacket(press());
        assertFalse(player.isUsingItem());

        InventoryTransactionPacket continuation = simulation();
        if (embeddedPress) player.handleInventoryTransactionPacket(continuation);
        else auth(false, continuation);
        assertTrue(player.isUsingItem());
        release();
        if (embeddedPress) player.handleInventoryTransactionPacket(continuation);
        else auth(false, continuation);
        assertFalse(player.isUsingItem());
        verify(server.getPluginManager(), times(1)).callEvent(any(PlayerInteractEvent.class));
    }

    @Test
    void spearCanStartAgainImmediatelyAfterReleaseInTheSameTick() {
        assertFalse(server.doNotLimitInteractions);
        assertTrue(player.getInventory().setItem(0, new ItemSpearIron()));
        player.handleInventoryTransactionPacket(press());
        auth(true, null);
        assertTrue(player.isUsingItem());
        release();
        player.handleInventoryTransactionPacket(press());
        assertFalse(player.isUsingItem());
        auth(true, null);
        assertTrue(player.isUsingItem());
        release();
        verify(server.getPluginManager(), times(2)).callEvent(any(PlayerInteractEvent.class));
    }

    @Test
    void cancelledSpearPressCannotBeConfirmedByTheOtherTransport() {
        assertTrue(player.getInventory().setItem(0, new ItemSpearIron()));
        var plugins = server.getPluginManager();
        doAnswer(call -> {
            ((PlayerInteractEvent) call.getArgument(0)).setCancelled();
            return null;
        }).when(plugins).callEvent(any(PlayerInteractEvent.class));
        player.handleInventoryTransactionPacket(press());
        auth(false, simulation());
        assertFalse(player.isUsingItem());
        auth(true, null);
        assertFalse(player.isUsingItem());
        verify(plugins, times(1)).callEvent(any(PlayerInteractEvent.class));
    }

    @Test
    void spearPressIsInvalidatedWhenSwitchingBeforeCharge() {
        assertTrue(player.getInventory().setItem(0, new ItemSpearIron()));
        player.handleInventoryTransactionPacket(press());
        equipment(1);
        equipment(0);
        auth(true, null);
        assertFalse(player.isUsingItem());
        actionStart();
        assertFalse(player.isUsingItem());
        verify(server.getPluginManager(), times(1)).callEvent(any(PlayerInteractEvent.class));
    }

    @Test
    void spearStartNeedsAPendingPress() {
        assertTrue(player.getInventory().setItem(0, new ItemSpearIron()));
        auth(true, null);
        actionStart();
        assertFalse(player.isUsingItem());
        player.handleInventoryTransactionPacket(press());
        assertFalse(player.isUsingItem());
        auth(true, null);
        assertTrue(player.isUsingItem());
        release();
        actionStart();
        auth(true, null);
        assertFalse(player.isUsingItem());
        verify(server.getPluginManager(), times(1)).callEvent(any(PlayerInteractEvent.class));
    }

    @Test
    void oneEmbeddedSpearPressAndStartProduceOneInteraction() {
        assertTrue(player.getInventory().setItem(0, new ItemSpearIron()));
        auth(true, press());
        assertTrue(player.isUsingItem());
        release();
        verify(server.getPluginManager(), times(1)).callEvent(any(PlayerInteractEvent.class));
    }

    @Test
    void switchingWorldEndsAHold() {
        click();
        player.preSwitchLevel();
        assertFalse(player.isUsingItem());
        auth(true, null);
        assertFalse(player.isUsingItem());
    }

    @Test
    void timedHoldCompletesOnceEvenWhenRepeated() {
        int[] completions = {0};
        player.getInventory().setItem(0, new HoldItem() {
            @Override public int getUseDuration() { return 32; }
            @Override public boolean onUse(Player player, int ticksUsed) {
                completions[0]++;
                return true;
            }
        });
        click();
        tick += 31;
        click();
        assertEquals(0, completions[0]);
        tick++;
        player.handleInventoryTransactionPacket(press());
        assertFalse(player.isUsingItem());
        auth(true, null);
        actionStart();
        assertFalse(player.isUsingItem());
        assertEquals(1, completions[0]);
        verify(server.getPluginManager(), times(3)).callEvent(any(PlayerInteractEvent.class));
    }

    private InventoryTransactionPacket press() {
        UseItemData data = new UseItemData();
        data.actionType = USE_ITEM_ACTION_CLICK_AIR;
        data.hasTriggerType = true;
        data.triggerType = UseItemData.TRIGGER_PLAYER_INPUT;
        data.hotbarSlot = player.getInventory().getHeldItemIndex();
        data.itemInHand = player.getInventory().getItemInHand();
        data.face = BlockFace.DOWN;
        InventoryTransactionPacket tx = new InventoryTransactionPacket();
        tx.transactionType = TYPE_USE_ITEM;
        tx.actions = new NetworkInventoryAction[0];
        tx.transactionData = data;
        return tx;
    }

    private InventoryTransactionPacket simulation() {
        InventoryTransactionPacket tx = press();
        ((UseItemData) tx.transactionData).triggerType = UseItemData.TRIGGER_SIMULATION_TICK;
        return tx;
    }

    private void click() {
        player.handleInventoryTransactionPacket(press());
        assertTrue(player.isUsingItem());
    }

    private void release() {
        finish(RELEASE_ITEM_ACTION_RELEASE, 0, 0);
        assertFalse(player.isUsingItem());
    }

    private void finish(int action, int hand, int slot) {
        ReleaseItemData data = new ReleaseItemData();
        data.actionType = action;
        data.hand = hand;
        data.hotbarSlot = slot;
        data.itemInHand = player.getInventory().getItemInHand();
        InventoryTransactionPacket tx = new InventoryTransactionPacket();
        tx.transactionType = TYPE_RELEASE_ITEM;
        tx.actions = new NetworkInventoryAction[0];
        tx.transactionData = data;
        player.handleInventoryTransactionPacket(tx);
    }

    private void auth(boolean start, InventoryTransactionPacket use) {
        PlayerAuthInputPacket packet = new PlayerAuthInputPacket();
        packet.gameVersion = player.getGameVersion();
        packet.protocol = player.protocol;
        packet.setPosition(new Vector3f(0, 65.62f, 0));
        packet.setTick(tick);
        if (start) packet.setInputData(EnumSet.of(AuthInputAction.START_USING_ITEM));
        packet.setItemUseTransaction(use);
        player.handleDataPacket(packet);
    }

    private void actionStart() {
        PlayerActionPacket packet = new PlayerActionPacket();
        packet.action = PlayerActionPacket.ACTION_START_USING_ITEM;
        player.handleDataPacket(packet);
    }

    private void equipment(int slot) {
        MobEquipmentPacket packet = new MobEquipmentPacket();
        packet.hotbarSlot = packet.inventorySlot = slot;
        packet.item = player.getInventory().getItem(slot);
        MobEquipmentProcessor.INSTANCE.handle(new PlayerHandle(player), packet);
        assertEquals(slot, player.getInventory().getHeldItemIndex());
    }

    private static class HoldItem extends Item {
        HoldItem() {
            super(Item.APPLE, 0, 1, "hold");
        }

        @Override public boolean canRelease() { return true; }
        @Override public boolean onClickAir(Player player, Vector3 direction) { return true; }
        @Override public boolean onRelease(Player player, int ticksUsed) { return true; }
    }

    private static final class HoldTool extends StringItemToolBase {
        HoldTool(String id) { super(id, "hold"); }
        @Override public boolean canRelease() { return true; }
        @Override public boolean onClickAir(Player player, Vector3 direction) { return true; }
    }

    private static final class TestPlayer extends Player {
        private SetEntityDataPacket lastFlags;
        private boolean javaClient;
        private int inventoryRefreshes;

        TestPlayer(SourceInterface source) {
            super(source, 1L, new InetSocketAddress("127.0.0.1", 19132));
            gameVersion = GameVersion.V1_26_60;
            protocol = gameVersion.getProtocol();
            spawned = loggedIn = loginVerified = true;
            gamemode = SURVIVAL;
            health = 20;
            level = MockServer.get().getDefaultLevel();
            y = 64;
            temporalVector = new Vector3();
            inventory = new PlayerInventory(this);
            offhandInventory = new PlayerOffhandInventory(this);
            adventureSettings = new AdventureSettings(this);
        }

        @Override public boolean isJavaClient() { return javaClient; }
        @Override public void sendAllInventories() { inventoryRefreshes++; }
        @Override public boolean canEat(boolean update) { return true; }
        @Override public Inventory getWindowById(int id) { return id == 0 ? inventory : super.getWindowById(id); }
        @Override public boolean dataPacket(DataPacket packet) {
            if (packet instanceof SetEntityDataPacket data && data.metadata.exists(DATA_FLAGS)) lastFlags = data;
            return true;
        }
    }
}
