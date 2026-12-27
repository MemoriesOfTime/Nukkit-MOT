package cn.nukkit;

import cn.nukkit.entity.Entity;
import cn.nukkit.entity.data.IntEntityData;
import cn.nukkit.entity.passive.EntityMooshroom;
import cn.nukkit.event.Cancellable;
import cn.nukkit.event.entity.EntityInventoryChangeEvent;
import cn.nukkit.event.player.PlayerEatFoodEvent;
import cn.nukkit.event.player.PlayerInteractEntityEvent;
import cn.nukkit.event.player.PlayerItemConsumeEvent;
import cn.nukkit.inventory.PlayerInventory;
import cn.nukkit.inventory.PlayerOffhandInventory;
import cn.nukkit.inventory.PlayerUIInventory;
import cn.nukkit.inventory.transaction.data.UseItemOnEntityData;
import cn.nukkit.item.Item;
import cn.nukkit.item.food.Food;
import cn.nukkit.item.food.FoodEffectiveInBow;
import cn.nukkit.item.food.FoodNormal;
import cn.nukkit.level.GameRules;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.vibration.VibrationManager;
import cn.nukkit.math.SimpleAxisAlignedBB;
import cn.nukkit.math.Vector3;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.network.SourceInterface;
import cn.nukkit.network.protocol.DataPacket;
import cn.nukkit.network.protocol.InventoryTransactionPacket;
import cn.nukkit.network.protocol.types.NetworkInventoryAction;
import cn.nukkit.network.session.NetworkPlayerSession;
import cn.nukkit.potion.Effect;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.InetSocketAddress;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** Goes through Player's real USE_ITEM_ON_ENTITY dispatch, including its automatic debit. */
class PlayerMooshroomInteractionTest {
    private Level level;
    private cn.nukkit.plugin.PluginManager plugins;
    private EntityMooshroom cow;

    @BeforeEach
    void setUp() {
        MockServer.init();
        MockServer.reset();
        plugins = MockServer.get().getPluginManager();
        level = mock(Level.class);
        when(level.getServer()).thenReturn(MockServer.get());
        when(level.getGameRules()).thenReturn(GameRules.getDefault());
        when(level.getChunkPlayers(0, 0)).thenReturn(Map.of());
        level.isBeingConverted = true;
        when(MockServer.get().getDefaultLevel()).thenReturn(level);
        FullChunk chunk = mock(FullChunk.class);
        LevelProvider provider = mock(LevelProvider.class);
        when(chunk.getProvider()).thenReturn(provider);
        when(level.getProvider()).thenReturn(provider);
        when(provider.getLevel()).thenReturn(level);
        cow = new EntityMooshroom(chunk, Entity.getDefaultNBT(new Vector3(0.5, 64, 0.5)).putInt("Variant", 1));
        when(level.getEntity(cow.getId())).thenReturn(cow);
    }

    @ParameterizedTest
    @ValueSource(ints = {589, 766, 2193})
    void cancelledInteractEventCannotConsumeOrChangeCow(int protocol) {
        TestPlayer player = player(protocol, Player.SURVIVAL);
        Item flower = Item.fromString("minecraft:poppy");
        flower.setCount(2);
        player.getInventory().setItemInHand(flower);
        doAnswer(invocation -> {
            if (invocation.getArgument(0) instanceof PlayerInteractEntityEvent event) event.setCancelled();
            return null;
        }).when(plugins).callEvent(any());

        interact(player);

        assertEquals(2, player.getInventory().getItemInHand().getCount());
        assertEquals(-1, cow.getDataPropertyInt(Entity.DATA_MARK_VARIANT));
    }

    @Test
    void disconnectDuringFlowerInteractionLeavesCowAndInventoryUntouched() {
        TestPlayer player = player(GameVersion.V1_26_70.getProtocol(), Player.SURVIVAL);
        PlayerInventory inventory = player.getInventory();
        Item poppy = Item.fromString("minecraft:poppy");
        inventory.setItemInHand(poppy);
        doAnswer(call -> {
            player.connected = false;
            player.close();
            return null;
        }).when(plugins).callEvent(any(PlayerInteractEntityEvent.class));

        interact(player);

        assertTrue(poppy.equalsExact(inventory.getItemInHand()));
        assertEquals(-1, cow.getDataPropertyInt(Entity.DATA_MARK_VARIANT));
    }

    @Test
    void undamagedCrossbowIsNotMistakenForWitherRose() {
        TestPlayer player = player(GameVersion.V1_26_50.getProtocol(), Player.SURVIVAL);
        Item crossbow = Item.get(Item.CROSSBOW, 0, 1);
        player.getInventory().setItemInHand(crossbow);

        interact(player);

        assertTrue(crossbow.equalsExact(player.getInventory().getItemInHand()));
        assertEquals(-1, cow.getDataPropertyInt(Entity.DATA_MARK_VARIANT));
    }

    @ParameterizedTest
    @CsvSource({"0,20,true", "2,8,true", "0,8,false"})
    void drinkingMilkedStewReturnsOneBowlInHand(int mode, int hunger, boolean full) {
        TestPlayer player = eatingPlayer(mode, hunger);
        PlayerInventory inventory = player.getInventory();
        if (full) {
            for (int i = 1; i < inventory.getSize(); i++) {
                inventory.setItemForce(i, Item.get(Item.STONE, 0, 64));
            }
        }
        inventory.setItemInHand(Item.fromString("minecraft:dandelion"));
        interact(player);
        inventory.setItemInHand(Item.get(Item.BOWL));
        interact(player);
        Item stew = inventory.getItemInHand();
        assertEquals(Item.SUSPICIOUS_STEW, stew.getId());
        assertEquals(5, stew.getDamage());
        assertTrue(stew.onClickAir(player, new Vector3()));
        assertFalse(stew.onUse(player, 31));
        assertTrue(stew.onUse(player, 32));
        assertEquals(Item.BOWL, inventory.getItemInHand().getId());
        assertEquals(1, inventory.getContents().values().stream()
                .filter(item -> item.getId() == Item.BOWL).mapToInt(Item::getCount).sum());
        assertEquals(Math.min(20, hunger + 6), player.getFoodData().getLevel());
        assertTrue(player.hasEffect(Effect.SATURATION));
    }

    @Test
    void creativeEatingKeepsStewWithoutAddingBowls() {
        TestPlayer player = eatingPlayer(Player.CREATIVE, 20);
        Item stew = Item.get(Item.SUSPICIOUS_STEW, 0, 1);
        player.getInventory().setItemInHand(stew);
        assertTrue(player.getInventory().getItemInHand().onUse(player, 32));
        assertTrue(stew.equalsExact(player.getInventory().getItemInHand()));
        assertFalse(player.getInventory().contains(Item.get(Item.BOWL)));
        assertTrue(player.hasEffect(Effect.NIGHT_VISION));
    }

    @ParameterizedTest
    @ValueSource(classes = {PlayerItemConsumeEvent.class, PlayerEatFoodEvent.class, EntityInventoryChangeEvent.class})
    void cancelledStewConsumptionKeepsStewAndAppliesNothing(Class<? extends Cancellable> cancelledEvent) {
        TestPlayer player = eatingPlayer(Player.SURVIVAL, 8);
        Item stew = Item.get(Item.SUSPICIOUS_STEW, 0, 1);
        player.getInventory().setItemInHand(stew);
        doAnswer(call -> {
            if (cancelledEvent.isInstance(call.getArgument(0))) {
                cancelledEvent.cast(call.getArgument(0)).setCancelled();
            }
            return null;
        }).when(plugins).callEvent(any());

        assertFalse(player.getInventory().getItemInHand().onUse(player, 32));
        assertTrue(stew.equalsExact(player.getInventory().getItemInHand()));
        assertFalse(player.getInventory().contains(Item.get(Item.BOWL)));
        assertFalse(player.hasEffect(Effect.NIGHT_VISION));
        assertEquals(8, player.getFoodData().getLevel());
    }

    @Test
    void rejectingReplacementFoodKeepsStew() {
        assertRejectedFood(new FoodNormal(1, 0) {
            @Override
            protected boolean onEatenBy(Player player) {
                return false;
            }
        });
    }

    @Test
    void rejectingBowlSubclassKeepsStew() {
        assertRejectedFood(new FoodEffectiveInBow(1, 0) {
            @Override
            protected boolean onEatenBy(Player player) {
                return false;
            }
        });
    }

    private void assertRejectedFood(Food replacement) {
        TestPlayer player = eatingPlayer(Player.SURVIVAL, 8);
        PlayerInventory inventory = player.getInventory();
        inventory.setItemInHand(Item.get(Item.SUSPICIOUS_STEW));
        Item stew = inventory.getItemInHand();
        doAnswer(call -> {
            call.getArgument(0, PlayerEatFoodEvent.class).setFood(replacement);
            return null;
        }).when(plugins).callEvent(any(PlayerEatFoodEvent.class));

        assertFalse(stew.onUse(player, 32));
        assertTrue(stew.equalsExact(inventory.getItemInHand()));
        assertFalse(inventory.contains(Item.get(Item.BOWL)));
        assertEquals(8, player.getFoodData().getLevel());
        assertFalse(player.hasEffect(Effect.NIGHT_VISION));
    }

    @ParameterizedTest
    @CsvSource({"5,true", "6,true", "5,false", "6,false"})
    void saturationTicksSixTimesOnBothCompletionPaths(int meta, boolean automatic) {
        TestPlayer player = eatingPlayer(Player.SURVIVAL, 0);
        player.setFoodEnabled(true);
        player.temporalVector = new Vector3();
        player.boundingBox = new SimpleAxisAlignedBB(0.2, 64, 0.2, 0.8, 65.8, 0.8);
        player.onGround = true;
        when(level.getBlock(any(Vector3.class))).thenReturn(cn.nukkit.block.Block.get(Item.AIR));
        player.getInventory().setItemInHand(Item.get(Item.SUSPICIOUS_STEW, meta, 1));
        when(MockServer.get().getTick()).thenReturn(100);
        player.lastUpdate = 131;
        if (automatic) {
            player.setUsingItem(true);
        } else {
            assertTrue(player.getInventory().getItemInHand().onUse(player, 32));
        }
        for (int tick = 132; tick <= 137; tick++) {
            when(MockServer.get().getTick()).thenReturn(tick);
            player.onUpdate(tick);
            assertEquals(7 + tick - 132, player.getFoodData().getLevel());
        }
        assertFalse(player.hasEffect(Effect.SATURATION));
        assertEquals(Item.BOWL, player.getInventory().getItemInHand().getId());
    }

    @Test
    void regularSoupReplacementLeavesTheBowlToTheStewExchange() {
        TestPlayer player = eatingPlayer(Player.SURVIVAL, 8);
        PlayerInventory inventory = player.getInventory();
        inventory.setItemInHand(Item.get(Item.SUSPICIOUS_STEW));
        doAnswer(call -> {
            call.getArgument(0, PlayerEatFoodEvent.class).setFood(Food.mushroom_stew);
            return null;
        }).when(plugins).callEvent(any(PlayerEatFoodEvent.class));

        assertTrue(inventory.getItemInHand().onUse(player, 32));
        assertEquals(14, player.getFoodData().getLevel());
        assertEquals(Item.BOWL, inventory.getItemInHand().getId());
        assertEquals(1, inventory.getContents().size());
        assertFalse(player.hasEffect(Effect.NIGHT_VISION));
    }

    @Test
    void foodCallbackCannotOverwriteAnItemItPutInHand() {
        TestPlayer player = eatingPlayer(Player.SURVIVAL, 8);
        PlayerInventory inventory = player.getInventory();
        inventory.setItemInHand(Item.get(Item.SUSPICIOUS_STEW));
        Food replacement = new FoodEffectiveInBow(1, 0) {
            @Override
            protected boolean onEatenBy(Player player) {
                return player.getInventory().setItemInHand(Item.get(Item.DIAMOND));
            }
        };
        doAnswer(call -> {
            call.getArgument(0, PlayerEatFoodEvent.class).setFood(replacement);
            return null;
        }).when(plugins).callEvent(any(PlayerEatFoodEvent.class));

        assertFalse(inventory.getItemInHand().onUse(player, 32));
        assertEquals(Item.DIAMOND, inventory.getItemInHand().getId());
        assertFalse(inventory.contains(Item.get(Item.BOWL)));
        assertEquals(8, player.getFoodData().getLevel());
    }

    @Test
    void replacingStewEffectAppliesSelectedFoodAndReturnsOnlyOneBowl() {
        TestPlayer player = eatingPlayer(Player.SURVIVAL, 8);
        PlayerInventory inventory = player.getInventory();
        inventory.setItemInHand(Item.get(Item.SUSPICIOUS_STEW, 0, 1));
        doAnswer(call -> {
            call.getArgument(0, PlayerEatFoodEvent.class).setFood(Food.suspicious_stew_jump);
            return null;
        }).when(plugins).callEvent(any(PlayerEatFoodEvent.class));

        assertTrue(inventory.getItemInHand().onUse(player, 32));
        assertTrue(player.hasEffect(Effect.JUMP));
        assertFalse(player.hasEffect(Effect.NIGHT_VISION));
        assertEquals(14, player.getFoodData().getLevel());
        assertEquals(Item.BOWL, inventory.getItemInHand().getId());
        assertEquals(1, inventory.getItemInHand().getCount());
        assertEquals(1, inventory.getContents().size());
        verify(plugins).callEvent(any(PlayerEatFoodEvent.class));
    }

    @ParameterizedTest
    @ValueSource(classes = {PlayerItemConsumeEvent.class, PlayerEatFoodEvent.class})
    void replacingStewDuringConsumptionDoesNotConsumeIdenticalReplacement(Class<?> eventType) {
        TestPlayer player = eatingPlayer(Player.SURVIVAL, 8);
        PlayerInventory inventory = player.getInventory();
        Item stew = Item.get(Item.SUSPICIOUS_STEW, 0, 1);
        inventory.setItemInHand(stew);
        doAnswer(call -> {
            if (eventType.isInstance(call.getArgument(0))) inventory.setItemForce(0, stew);
            return null;
        }).when(plugins).callEvent(any());

        assertFalse(stew.onUse(player, 32));
        assertTrue(stew.equalsExact(inventory.getItemInHand()));
        assertFalse(inventory.contains(Item.get(Item.BOWL)));
        assertFalse(player.hasEffect(Effect.NIGHT_VISION));
        assertEquals(8, player.getFoodData().getLevel());
    }

    private TestPlayer eatingPlayer(int mode, int hunger) {
        Effect.init();
        when(level.getVibrationManager()).thenReturn(mock(VibrationManager.class));
        TestPlayer player = player(GameVersion.V1_26_50.getProtocol(), mode);
        player.foodData = new PlayerFood(player, hunger, 0);
        return player;
    }

    @ParameterizedTest
    @CsvSource({"589,0", "766,0", "2193,0", "589,2", "766,2", "2193,2"})
    void dispatchConsumesFlowerAndStackedBowlExactlyOnce(int protocol, int mode) {
        TestPlayer player = player(protocol, mode);
        Item flower = Item.fromString("minecraft:poppy");
        flower.setCount(2);
        player.getInventory().setItemInHand(flower);
        interact(player);
        assertEquals(1, player.getInventory().getItemInHand().getCount());
        assertEquals(0, cow.getDataPropertyInt(Entity.DATA_MARK_VARIANT));

        player.getInventory().setItemInHand(Item.get(Item.BOWL, 0, 2));
        interact(player);
        assertEquals(Item.BOWL, player.getInventory().getItemInHand().getId());
        assertEquals(1, player.getInventory().getItemInHand().getCount());
        assertEquals(1, player.getInventory().getContents().values().stream()
                .filter(item -> item.getId() == Item.SUSPICIOUS_STEW && item.getDamage() == 0)
                .mapToInt(Item::getCount).sum());
        assertEquals(-1, cow.getDataPropertyInt(Entity.DATA_MARK_VARIANT));
    }

    @ParameterizedTest
    @ValueSource(ints = {589, 766, 2193})
    void dispatchDoesNotDeleteInPlaceStewAfterSingleBowlConversion(int protocol) {
        TestPlayer player = player(protocol, Player.SURVIVAL);
        cow.setDataProperty(new IntEntityData(Entity.DATA_MARK_VARIANT, 9));
        player.getInventory().setItemInHand(Item.get(Item.BOWL, 0, 1));
        interact(player);
        assertEquals(Item.SUSPICIOUS_STEW, player.getInventory().getItemInHand().getId());
        assertEquals(9, player.getInventory().getItemInHand().getDamage());
        assertEquals(1, player.getInventory().getItemInHand().getCount());
    }

    @ParameterizedTest
    @ValueSource(ints = {589, 766, 2193})
    void spectatorDispatchNeverFeedsOrMilksCow(int protocol) {
        TestPlayer player = player(protocol, Player.SPECTATOR);
        cow.setDataProperty(new IntEntityData(Entity.DATA_MARK_VARIANT, 9));
        player.getInventory().setItemInHand(Item.get(Item.BOWL, 0, 1));
        interact(player);
        assertEquals(Item.BOWL, player.getInventory().getItemInHand().getId());
        assertEquals(9, cow.getDataPropertyInt(Entity.DATA_MARK_VARIANT));
    }

    @ParameterizedTest
    @ValueSource(ints = {589, 766, 2193})
    void creativeDispatchKeepsInputsAndProducesExactlyOneStew(int protocol) {
        TestPlayer player = player(protocol, Player.CREATIVE);
        player.getInventory().setItemInHand(Item.fromString("minecraft:poppy"));
        interact(player);
        assertEquals(1, player.getInventory().getItemInHand().getCount());
        assertEquals(0, cow.getDataPropertyInt(Entity.DATA_MARK_VARIANT));
        player.getInventory().setItemInHand(Item.get(Item.BOWL, 0, 1));
        interact(player);
        assertEquals(Item.BOWL, player.getInventory().getItemInHand().getId());
        assertEquals(1, player.getInventory().getItemInHand().getCount());
        assertEquals(1, player.getInventory().getContents().values().stream()
                .filter(item -> item.getId() == Item.SUSPICIOUS_STEW).mapToInt(Item::getCount).sum());
        assertEquals(-1, cow.getDataPropertyInt(Entity.DATA_MARK_VARIANT));
    }

    private void interact(TestPlayer player) {
        UseItemOnEntityData data = new UseItemOnEntityData();
        data.entityRuntimeId = cow.getId();
        data.actionType = InventoryTransactionPacket.USE_ITEM_ON_ENTITY_ACTION_INTERACT;
        data.hotbarSlot = 0;
        data.itemInHand = player.getInventory().getItemInHand();
        data.playerPos = new Vector3(player.x, player.y, player.z);
        data.clickPos = new Vector3();
        InventoryTransactionPacket packet = new InventoryTransactionPacket();
        packet.transactionType = InventoryTransactionPacket.TYPE_USE_ITEM_ON_ENTITY;
        packet.transactionData = data;
        packet.actions = new NetworkInventoryAction[0];
        player.handleInventoryTransactionPacket(packet);
    }

    private TestPlayer player(int protocol, int mode) {
        SourceInterface source = mock(SourceInterface.class);
        when(source.getSession(any(InetSocketAddress.class))).thenReturn(mock(NetworkPlayerSession.class));
        return new TestPlayer(source, protocol, mode);
    }

    private final class TestPlayer extends Player {
        TestPlayer(SourceInterface source, int protocol, int mode) {
            super(source, 1L, new InetSocketAddress("127.0.0.1", 1));
            this.level = PlayerMooshroomInteractionTest.this.level;
            this.protocol = protocol;
            this.gameVersion = GameVersion.byProtocol(protocol, false);
            this.gamemode = mode;
            this.x = 0.5;
            this.y = 64;
            this.z = 0.5;
            this.spawned = true;
            this.loggedIn = true;
            this.inventory = new PlayerInventory(this);
            this.offhandInventory = new PlayerOffhandInventory(this);
            this.namedTag = new CompoundTag();
            this.adventureSettings = new AdventureSettings(this);
            this.playerUIInventory = new PlayerUIInventory(this);
            this.craftingGrid = this.playerUIInventory.getCraftingGrid();
        }

        @Override
        public boolean dataPacket(DataPacket packet) {
            return true;
        }
    }
}
