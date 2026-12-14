package cn.nukkit;

import cn.nukkit.event.player.PlayerInteractEvent;
import cn.nukkit.inventory.PlayerInventory;
import cn.nukkit.inventory.transaction.data.ReleaseItemData;
import cn.nukkit.inventory.transaction.data.UseItemData;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemDurable;
import cn.nukkit.item.ItemSpearIron;
import cn.nukkit.level.Level;
import cn.nukkit.math.BlockFace;
import cn.nukkit.math.Vector3;
import cn.nukkit.math.Vector3f;
import cn.nukkit.network.SourceInterface;
import cn.nukkit.network.protocol.DataPacket;
import cn.nukkit.network.protocol.InventoryTransactionPacket;
import cn.nukkit.network.protocol.PlayerAuthInputPacket;
import cn.nukkit.network.protocol.types.AuthInputAction;
import cn.nukkit.network.protocol.types.NetworkInventoryAction;
import cn.nukkit.network.session.NetworkPlayerSession;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.util.EnumSet;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.*;

class PlayerItemUseReleaseTest {
    private int tick = 100;
    private Server server;
    private TestPlayer player;

    @BeforeEach
    void setUp() {
        MockServer.reset();
        server = MockServer.get();
        when(server.getTick()).thenAnswer(call -> tick);
        SourceInterface source = mock(SourceInterface.class);
        when(source.getSession(any(InetSocketAddress.class))).thenReturn(mock(NetworkPlayerSession.class));
        player = new TestPlayer(source);
        assertTrue(player.getInventory().setItem(0, new HoldItem()));
    }

    @AfterEach
    void tearDown() {
        MockServer.reset();
    }

    @Test
    void releaseBeforeAuthStartDoesNotReplayTheClick() {
        clickAir();
        release();
        authStart();
        assertFalse(player.isUsingItem());
        tick++;
        authStart();
        assertFalse(player.isUsingItem());
        verify(server.getPluginManager(), times(1)).callEvent(any(PlayerInteractEvent.class));
        clickAir();
    }

    @Test
    void startBeforeReleaseCannotReopenTheHoldOnTheNextTick() {
        clickAir();
        authStart();
        release();
        tick++;
        assertStartRequiresClick();
    }

    @Test
    void anotherAcceptedClickCanStartImmediately() {
        boolean previous = server.doNotLimitInteractions;
        try {
            server.doNotLimitInteractions = true;
            clickAir();
            release();
            clickAir();
            authStart();
            assertTrue(player.isUsingItem());
        } finally {
            server.doNotLimitInteractions = previous;
        }
    }

    @Test
    void viaProxyCanStartAgainWithOnlyAnAuthFlag() {
        player.javaClient = true;
        authStart();
        release();
        authStart();
        assertTrue(player.isUsingItem());
        verify(server.getPluginManager(), times(2)).callEvent(any(PlayerInteractEvent.class));
    }

    @Test
    void switchingSlotsRequiresAClickInTheNewSlot() {
        clickAir();
        release();
        assertTrue(player.getInventory().setItem(1, new HoldItem()));
        player.getInventory().setHeldItemIndex(1);
        assertStartRequiresClick();
        release();
    }

    @Test
    void replacingTheStackInTheSameSlotRequiresANewClick() {
        clickAir();
        release();
        HoldItem replacement = new HoldItem();
        replacement.setCount(2);
        assertTrue(player.getInventory().setItem(0, replacement));
        assertStartRequiresClick();
    }

    @Test
    void repeatedDelayedStartFlagsCannotReplaceAClick() {
        clickAir();
        release();
        tick += 3;
        authStart();
        assertFalse(player.isUsingItem());
        tick++;
        authStart();
        assertFalse(player.isUsingItem());
        tick++;
        assertStartRequiresClick();
    }

    @Test
    void ordinaryMovementDoesNotTurnALateFlagIntoAClick() {
        clickAir();
        release();
        movement(false);
        movement(false);
        assertStartRequiresClick();
    }

    @Test
    void aLongPauseStillRequiresANewClick() {
        clickAir();
        release();
        tick += 20;
        assertStartRequiresClick();
    }

    @Test
    void interruptBeforeReleaseCannotReopenTheHold() {
        clickAir();
        player.setUsingItem(false); // An entity attack clears use before the damage event.
        sendRelease();
        authStart();
        assertFalse(player.isUsingItem());
        verify(server.getPluginManager(), times(1)).callEvent(any(PlayerInteractEvent.class));
        clickAir();
    }

    @Test
    void sameSlotDurabilityWritesDoNotTurnAnEchoIntoANewPress() {
        clickAir();
        player.setUsingItem(false);
        Item worn = player.getInventory().getItemInHand();
        worn.setDamage(1);
        assertTrue(player.getInventory().setItemInHand(worn));
        sendRelease();
        worn.setDamage(2);
        assertTrue(player.getInventory().setItemInHand(worn));
        assertStartRequiresClick();
    }

    @Test
    void duplicateReleaseDoesNotBlockTheNextClick() {
        clickAir();
        release();
        movement(false);
        sendRelease();
        movement(false);
        assertStartRequiresClick();
    }

    @Test
    void aLateSpearStartAfterReleaseDoesNotRestartTheCharge() {
        player.level = mock(Level.class);
        assertTrue(player.getInventory().setItem(0, new ItemSpearIron()));

        sendClickAir();
        assertFalse(player.isUsingItem(), "The click only registers the spear press");
        authStart();
        assertTrue(player.isUsingItem());

        release();
        authStart();

        assertFalse(player.isUsingItem());
        verify(server.getPluginManager(), times(1)).callEvent(any(PlayerInteractEvent.class));
    }

    @Test
    void aFreshSpearPressCanChargeImmediatelyAfterRelease() {
        boolean previous = server.doNotLimitInteractions;
        try {
            server.doNotLimitInteractions = true;
            player.level = mock(Level.class);
            assertTrue(player.getInventory().setItem(0, new ItemSpearIron()));

            sendClickAir();
            authStart();
            assertTrue(player.isUsingItem());
            release();

            sendClickAir();
            assertFalse(player.isUsingItem());
            authStart();

            assertTrue(player.isUsingItem());
        } finally {
            server.doNotLimitInteractions = previous;
        }
    }

    @Test
    void aSpearClickCarriedByTheStartPacketStillCharges() {
        player.level = mock(Level.class);
        assertTrue(player.getInventory().setItem(0, new ItemSpearIron()));
        sendClickAir();
        authStart();
        assertTrue(player.isUsingItem());
        release();

        sendSpearPressWithStart();

        assertTrue(player.isUsingItem());
    }

    @Test
    void aSamePacketSpearPressEchoDoesNotRestartTheCharge() {
        player.level = mock(Level.class);
        assertTrue(player.getInventory().setItem(0, new ItemSpearIron()));
        sendClickAir();
        authStart();
        assertTrue(player.isUsingItem());
        release();

        sendSpearPressWithStart();
        assertTrue(player.isUsingItem());
        release();
        authStart();

        assertFalse(player.isUsingItem());
    }

    private void sendSpearPressWithStart() {
        PlayerAuthInputPacket packet = new PlayerAuthInputPacket();
        packet.setPosition(new Vector3f(0, 65.62f, 0));
        packet.setInputData(EnumSet.of(AuthInputAction.START_USING_ITEM));
        packet.setItemUseTransaction(clickAirPacket());
        player.handleDataPacket(packet);
    }

    private void clickAir() {
        sendClickAir();
        assertTrue(player.isUsingItem());
    }

    private void assertStartRequiresClick() {
        authStart();
        assertFalse(player.isUsingItem());
        clickAir();
    }

    private void sendClickAir() {
        player.handleInventoryTransactionPacket(clickAirPacket());
    }

    private InventoryTransactionPacket clickAirPacket() {
        UseItemData data = new UseItemData();
        data.actionType = InventoryTransactionPacket.USE_ITEM_ACTION_CLICK_AIR;
        data.hotbarSlot = player.getInventory().getHeldItemIndex();
        data.itemInHand = player.getInventory().getItemInHand();
        data.face = BlockFace.DOWN;
        InventoryTransactionPacket packet = new InventoryTransactionPacket();
        packet.transactionType = InventoryTransactionPacket.TYPE_USE_ITEM;
        packet.actions = new NetworkInventoryAction[0];
        packet.transactionData = data;
        return packet;
    }

    private void release() {
        assertTrue(player.isUsingItem());
        sendRelease();
    }

    private void sendRelease() {
        ReleaseItemData data = new ReleaseItemData();
        data.actionType = InventoryTransactionPacket.RELEASE_ITEM_ACTION_RELEASE;
        data.hotbarSlot = player.getInventory().getHeldItemIndex();
        data.itemInHand = player.getInventory().getItemInHand();
        InventoryTransactionPacket packet = new InventoryTransactionPacket();
        packet.transactionType = InventoryTransactionPacket.TYPE_RELEASE_ITEM;
        packet.actions = new NetworkInventoryAction[0];
        packet.transactionData = data;
        player.handleInventoryTransactionPacket(packet);
        assertFalse(player.isUsingItem());
    }

    private void authStart() {
        movement(true);
    }

    private void movement(boolean start) {
        PlayerAuthInputPacket packet = new PlayerAuthInputPacket();
        packet.setPosition(new Vector3f(0, 65.62f, 0));
        if (start) packet.setInputData(EnumSet.of(AuthInputAction.START_USING_ITEM));
        player.handleDataPacket(packet);
    }

    private static final class HoldItem extends Item implements ItemDurable {
        HoldItem() { super(Item.APPLE, 0, 1, "hold"); }
        @Override public boolean canRelease() { return true; }
        @Override public boolean onClickAir(Player player, Vector3 direction) { return true; }
        @Override public boolean onRelease(Player player, int ticksUsed) { return true; }
    }

    private static final class TestPlayer extends Player {
        private boolean javaClient;

        TestPlayer(SourceInterface source) {
            super(source, 1L, new InetSocketAddress("127.0.0.1", 19132));
            gameVersion = GameVersion.V1_26_60;
            protocol = gameVersion.getProtocol();
            spawned = loggedIn = loginVerified = true;
            gamemode = SURVIVAL;
            health = 20;
            y = 64;
            temporalVector = new Vector3();
            inventory = new PlayerInventory(this);
            adventureSettings = new AdventureSettings(this);
        }

        @Override public boolean isJavaClient() { return javaClient; }
        @Override public boolean dataPacket(DataPacket packet) { return true; }
    }
}
