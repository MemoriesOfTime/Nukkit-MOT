package cn.nukkit.inventory.request;

import cn.nukkit.GameVersion;
import cn.nukkit.MockServer;
import cn.nukkit.Player;
import cn.nukkit.blockentity.BlockEntityFurnace;
import cn.nukkit.event.inventory.ItemStackRequestActionEvent;
import cn.nukkit.inventory.PlayerInventory;
import cn.nukkit.inventory.PlayerOffhandInventory;
import cn.nukkit.inventory.PlayerUIInventory;
import cn.nukkit.item.Item;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.network.protocol.ItemStackResponsePacket;
import cn.nukkit.network.protocol.types.inventory.ContainerSlotType;
import cn.nukkit.network.protocol.types.inventory.itemstack.request.ItemStackRequest;
import cn.nukkit.network.protocol.types.inventory.itemstack.request.ItemStackRequestSlotData;
import cn.nukkit.network.protocol.types.inventory.itemstack.request.action.*;
import cn.nukkit.network.protocol.types.inventory.itemstack.response.ItemStackResponseStatus;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.*;

class FurnaceExperienceRequestTest {
    private static final ItemStackRequestSlotData CURSOR = new ItemStackRequestSlotData(ContainerSlotType.CURSOR, 0, 0, null);
    private static final ItemStackRequestSlotData HOTBAR = new ItemStackRequestSlotData(ContainerSlotType.HOTBAR, 0, 0, null);

    private Player player;
    private Level level;
    private BlockEntityFurnace furnace;

    @BeforeAll
    static void init() {
        MockServer.init();
    }

    @BeforeEach
    void setUp() {
        MockServer.reset();
        level = MockServer.get().getDefaultLevel();
        FullChunk chunk = mock(FullChunk.class);
        LevelProvider provider = mock(LevelProvider.class);
        when(chunk.getProvider()).thenReturn(provider);
        when(provider.getLevel()).thenReturn(level);
        furnace = new BlockEntityFurnace(chunk, new CompoundTag());
        furnace.getInventory().setResult(Item.get(Item.COAL, 1, 8));
        furnace.setExperience(1.2f);

        player = mock(Player.class);
        player.protocol = GameVersion.V1_26_70.getProtocol();
        when(player.getGameVersion()).thenReturn(GameVersion.V1_26_70);
        when(player.getServer()).thenReturn(MockServer.get());
        when(player.getTopWindow()).thenReturn(Optional.of(furnace.getInventory()));
        PlayerUIInventory ui = new PlayerUIInventory(player);
        when(player.getUIInventory()).thenReturn(ui);
        when(player.getCursorInventory()).thenReturn(ui.getCursorInventory());
        when(player.getInventory()).thenReturn(new PlayerInventory(player));
        when(player.getOffhandInventory()).thenReturn(new PlayerOffhandInventory(player));
    }

    @Test
    void collectingCharcoalReleasesStoredExperienceOnlyOnce() {
        request(new TakeAction(8, resultSlot(), CURSOR));

        assertTrue(player.getCursorInventory().getItem(0).equalsExact(Item.get(Item.COAL, 1, 8)));
        assertTrue(furnace.getInventory().getResult().isNull());
        assertEquals(0f, furnace.getExperience());
        verify(level).dropExpOrb(furnace, 1);
        furnace.onBreak();
        verify(level).dropExpOrb(furnace, 1);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void splitResultReleasesExperienceOnceWhenMergedIntoTheHotbar(boolean throughCursor) {
        request(new TakeAction(4, resultSlot(), CURSOR), new PlaceAction(4, CURSOR, HOTBAR));

        assertEquals(4, furnace.getInventory().getResult().getCount());
        Item firstHalf = player.getInventory().getItem(0);
        assertTrue(firstHalf.equalsExact(Item.get(Item.COAL, 1, 4)));
        assertEquals(1.2f, furnace.getExperience());
        verify(level, never()).dropExpOrb(any(), anyInt());

        var occupied = new ItemStackRequestSlotData(ContainerSlotType.HOTBAR, 0, firstHalf.getStackNetId(), null);
        if (throughCursor) {
            request(new TakeAction(4, resultSlot(), CURSOR));
            int cursorId = player.getCursorInventory().getItem(0).getStackNetId();
            var cursor = new ItemStackRequestSlotData(ContainerSlotType.CURSOR, 0, cursorId, null);
            request(new PlaceAction(4, cursor, occupied));
        } else {
            request(new PlaceAction(4, resultSlot(), occupied));
        }
        assertTrue(player.getCursorInventory().getItem(0).isNull());
        assertTrue(furnace.getInventory().getResult().isNull());
        assertTrue(player.getInventory().getItem(0).equalsExact(Item.get(Item.COAL, 1, 8)));
        assertEquals(0f, furnace.getExperience());
        verify(level).dropExpOrb(furnace, 1);
    }

    @Test
    void droppingTheResultFromTheFurnaceReleasesExperience() {
        request(new DropAction(8, resultSlot(), false));

        verify(player).dropItem(argThat(item -> item.equalsExact(Item.get(Item.COAL, 1, 8))));
        assertTrue(furnace.getInventory().getResult().isNull());
        assertEquals(0f, furnace.getExperience());
        verify(level).dropExpOrb(furnace, 1);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void swappingTheResultIntoAnEmptyHotbarSlotReleasesExperience(boolean resultFirst) {
        request(resultFirst ? new SwapAction(resultSlot(), HOTBAR) : new SwapAction(HOTBAR, resultSlot()));

        assertTrue(player.getInventory().getItem(0).equalsExact(Item.get(Item.COAL, 1, 8)));
        assertTrue(furnace.getInventory().getResult().isNull());
        assertEquals(0f, furnace.getExperience());
        verify(level).dropExpOrb(furnace, 1);
    }

    @Test
    void takingFuelDoesNotReleaseExperience() {
        furnace.getInventory().setFuel(Item.get(Item.COAL));
        int fuelId = furnace.getInventory().getFuel().getStackNetId();
        var fuel = new ItemStackRequestSlotData(ContainerSlotType.FURNACE_FUEL, 1, fuelId, null);

        request(new TakeAction(1, fuel, CURSOR));

        assertTrue(furnace.getInventory().getFuel().isNull());
        assertEquals(1.2f, furnace.getExperience());
        verify(level, never()).dropExpOrb(any(), anyInt());
    }

    @Test
    void puttingTheResultBackInTheSameRequestKeepsExperience() {
        var emptyResult = new ItemStackRequestSlotData(ContainerSlotType.FURNACE_RESULT, 2, 0, null);
        request(new TakeAction(8, resultSlot(), CURSOR), new PlaceAction(8, CURSOR, emptyResult));

        verify(player).dataPacket(argThat(packet -> packet instanceof ItemStackResponsePacket response
                && response.entries.get(0).getResult() == ItemStackResponseStatus.OK));
        assertTrue(furnace.getInventory().getResult().equalsExact(Item.get(Item.COAL, 1, 8)));
        assertTrue(player.getCursorInventory().getItem(0).isNull());
        assertEquals(1.2f, furnace.getExperience());
        verify(level, never()).dropExpOrb(any(), anyInt());
    }

    @Test
    void cancellingThePlaceAfterTakingCharcoalRestoresTheResultAndKeepsExperience() {
        var plugins = MockServer.get().getPluginManager();
        PlaceAction place = new PlaceAction(8, CURSOR, HOTBAR);
        doAnswer(invocation -> {
            ItemStackRequestActionEvent event = invocation.getArgument(0);
            if (event.getAction() == place) {
                event.setCancelled();
            }
            return null;
        }).when(plugins).callEvent(isA(ItemStackRequestActionEvent.class));

        request(new TakeAction(8, resultSlot(), CURSOR), place);

        verify(player).dataPacket(argThat(packet -> packet instanceof ItemStackResponsePacket response
                && response.entries.get(0).getResult() == ItemStackResponseStatus.ERROR));
        assertTrue(player.getCursorInventory().getItem(0).isNull());
        assertTrue(player.getInventory().getItem(0).isNull());
        assertTrue(furnace.getInventory().getResult().equalsExact(Item.get(Item.COAL, 1, 8)));
        assertEquals(1.2f, furnace.getExperience());
        verify(level, never()).dropExpOrb(any(), anyInt());
    }

    private ItemStackRequestSlotData resultSlot() {
        int stackId = furnace.getInventory().getResult().getStackNetId();
        return new ItemStackRequestSlotData(ContainerSlotType.FURNACE_RESULT, 2, stackId, null);
    }

    private void request(ItemStackRequestAction... actions) {
        ItemStackRequestHandler.handleRequests(player, List.of(new ItemStackRequest(1, actions, new String[0])));
    }
}
