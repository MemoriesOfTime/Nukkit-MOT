package cn.nukkit.inventory;

import cn.nukkit.MockServer;
import cn.nukkit.Player;
import cn.nukkit.Server;
import cn.nukkit.event.Event;
import cn.nukkit.event.entity.EntityInventoryChangeEvent;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemBundle;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mockito;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 复合操作并发压力：addItem/setItem 多线程并发写同一背包不丢不复制物品
 * 回调期间允许访问其他背包。
 * <p>
 * Concurrency stress for the compound operations: concurrent addItem/setItem on one
 * inventory must neither lose nor duplicate items. Callbacks may access other inventories.
 */
class BaseInventoryConcurrencyTest {

    @BeforeAll
    static void init() {
        MockServer.init();
    }

    @BeforeEach
    void resetServer() {
        MockServer.reset();
    }

    private static final class TestInventory extends BaseInventory {

        TestInventory() {
            super(Mockito.mock(InventoryHolder.class), InventoryType.CHEST);
        }
    }

    @Test
    void sparseInventoryReadsKeepThePublicSlotMapAndAirConsistent() {
        TestInventory inventory = new TestInventory();
        inventory.slots.put(0, null);
        assertTrue(inventory.getItemFast(0).isNull());
        Item stack = Item.get(Item.STONE, 0, 63);
        inventory.slots.put(26, stack);
        assertSame(stack, inventory.getItemFast(26));
        Item input = Item.get(Item.STONE, 0, 3);
        assertEquals(0, inventory.addItem(input).length);
        assertEquals(3, input.getCount());
        assertEquals(64, inventory.slots.get(26).getCount());
        assertEquals(2, inventory.slots.get(0).getCount());
        assertEquals(0, inventory.removeItem(input).length);
        assertEquals(63, inventory.slots.get(26).getCount());
        assertTrue(inventory.getItemFast(0).isNull());
        inventory.slots.clear();
        assertTrue(inventory.getItemFast(26).isNull());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void compoundUpdatesRespectDelegatedStorage(boolean copyOnWrite) {
        var backing = new TestInventory();
        backing.setItem(2, Item.get(Item.STONE, 0, 10));
        var view = new BaseInventory(null, InventoryType.CHEST, Map.of(), 1) {
            int writes;

            @Override
            public Item getItem(int index) {
                return backing.getItem(index + 2);
            }

            @Override
            public boolean setItem(int index, Item item, boolean send) {
                assertTrue(++writes <= 4, "a delegated write must not retry indefinitely");
                return backing.setItem(index + 2, copyOnWrite ? item.clone() : item, send);
            }
        };

        assertEquals(0, view.addItem(Item.get(Item.STONE, 0, 3)).length);
        assertEquals(13, backing.getItem(2).getCount());
        assertEquals(1, view.writes);
        Item[] leftover = view.addItem(Item.get(Item.DIRT));
        assertEquals(1, leftover.length);
        assertEquals(Item.DIRT, leftover[0].getId());
        assertEquals(Item.STONE, view.getItem(0).getId());
        assertEquals(0, view.removeItem(Item.get(Item.STONE, 0, 2)).length);
        assertEquals(11, view.getItem(0).getCount());
        view.decreaseCount(0);
        assertEquals(10, view.getItem(0).getCount());
        assertEquals(0, view.removeItem(Item.get(Item.STONE, 0, 10)).length);
        assertTrue(backing.getItem(2).isNull());
        assertEquals(4, view.writes);
    }

    @Test
    void aPluginWritingTheSameStackElsewhereDoesNotConsumeTheOriginalSlotCheck() {
        var mirror = new TestInventory();
        var inventory = new BaseInventory(null, InventoryType.CHEST) {
            @Override
            public boolean setItem(int index, Item item, boolean send) {
                assertTrue(mirror.setItem(3, item, false));
                return super.setItem(index, item, send);
            }
        };
        inventory.setItemForce(0, Item.get(Item.STONE, 0, 10));
        assertEquals(0, inventory.addItem(Item.get(Item.STONE)).length);
        assertEquals(11, mirror.getItem(3).getCount());
        assertEquals(11, inventory.getItem(0).getCount());
    }

    @Test
    void aCustomReadStillDetectsAConcurrentChangeInLocalStorage() {
        var inventory = new BaseInventory(null, InventoryType.CHEST, Map.of(), 1) {
            boolean replaced;

            @Override
            public Item getItem(int index) {
                Item snapshot = super.getItem(index);
                if (!replaced) {
                    replaced = true;
                    this.setItemForce(index, Item.get(Item.DIRT));
                }
                return snapshot;
            }
        };
        inventory.setItemForce(0, Item.get(Item.STONE, 0, 10));
        Item[] leftover = inventory.addItem(Item.get(Item.STONE));
        assertEquals(1, leftover.length);
        assertEquals(Item.STONE, leftover[0].getId());
        assertEquals(Item.DIRT, inventory.getItem(0).getId());
    }

    @Test
    void compoundUpdatesTolerateFastReadsReturningCopies() {
        var inventory = new BaseInventory(null, InventoryType.CHEST) {
            private int reads;
            private int writes;

            @Override
            public Item getItemFast(int index) {
                assertTrue(++reads <= 2, "a retry must use the actual stack");
                return this.getItem(index);
            }

            @Override
            public boolean setItem(int index, Item item, boolean send) {
                writes++;
                return super.setItem(index, item, send);
            }
        };
        assertTrue(inventory.setItem(0, Item.get(Item.STONE, 0, 10), false));
        assertEquals(0, inventory.addItem(Item.get(Item.STONE, 0, 3)).length);
        assertEquals(13, inventory.getItem(0).getCount());
        assertEquals(2, inventory.writes);
        assertEquals(0, inventory.removeItem(Item.get(Item.STONE, 0, 2)).length);
        assertEquals(11, inventory.getItem(0).getCount());
        assertEquals(3, inventory.writes);
    }

    @Test
    void concurrentListenersCanReadTheOtherInventory() throws Exception {
        Player a = Mockito.mock(Player.class);
        Player b = Mockito.mock(Player.class);
        PlayerInventory first = new PlayerInventory(a);
        PlayerInventory second = new PlayerInventory(b);
        CyclicBarrier entered = new CyclicBarrier(2);
        var plugins = Server.getInstance().getPluginManager();
        Mockito.doAnswer(call -> {
            EntityInventoryChangeEvent event = call.getArgument(0);
            entered.await(5, TimeUnit.SECONDS);
            BaseInventory own = event.getEntity() == a ? first : second;
            assertFalse(Thread.holdsLock(own.slots));
            (own == first ? second : first).getItem(1);
            return null;
        }).when(plugins).callEvent(Mockito.any(EntityInventoryChangeEvent.class));

        CompletableFuture<Boolean> left = CompletableFuture.supplyAsync(() -> first.setItem(1, Item.get(Item.STONE)));
        CompletableFuture<Boolean> right = CompletableFuture.supplyAsync(() -> second.setItem(1, Item.get(Item.DIRT)));
        assertTrue(left.get(10, TimeUnit.SECONDS));
        assertTrue(right.get(10, TimeUnit.SECONDS));
    }

    @Test
    void concurrentWritesCannotBothCommitTheSameSnapshot() throws Exception {
        PlayerInventory inventory = new PlayerInventory(Mockito.mock(Player.class));
        CyclicBarrier entered = new CyclicBarrier(2);
        var plugins = Server.getInstance().getPluginManager();
        Mockito.doAnswer(call -> {
            entered.await(5, TimeUnit.SECONDS);
            return null;
        }).when(plugins).callEvent(Mockito.any(EntityInventoryChangeEvent.class));
        CompletableFuture<Boolean> left = CompletableFuture.supplyAsync(() -> inventory.setItem(1, Item.get(Item.STONE)));
        CompletableFuture<Boolean> right = CompletableFuture.supplyAsync(() -> inventory.setItem(1, Item.get(Item.DIRT)));
        boolean stone = left.get(10, TimeUnit.SECONDS);
        assertNotEquals(stone, right.get(10, TimeUnit.SECONDS));
        assertEquals(stone ? Item.STONE : Item.DIRT, inventory.getItem(1).getId());
    }

    @Test
    void compoundUpdatesReleaseTheMonitorAndRespectCancellation() {
        PlayerInventory inventory = new PlayerInventory(Mockito.mock(Player.class));
        inventory.setItemForce(1, Item.get(Item.STONE, 0, 2));
        var plugins = Server.getInstance().getPluginManager();
        Mockito.doAnswer(call -> {
            assertFalse(Thread.holdsLock(inventory.slots));
            call.<Event>getArgument(0).setCancelled();
            return null;
        }).when(plugins).callEvent(Mockito.any(EntityInventoryChangeEvent.class));
        assertEquals(1, inventory.addItem(Item.get(Item.STONE)).length);
        assertEquals(1, inventory.removeItem(Item.get(Item.STONE)).length);
        inventory.decreaseCount(1);
        assertFalse(inventory.clear(1));
        assertEquals(2, inventory.getItem(1).getCount());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void cancelledUnitsAreReturnedInsteadOfMovingToAnotherSlot(boolean delegated) {
        PlayerInventory backing = new PlayerInventory(Mockito.mock(Player.class));
        BaseInventory inventory = delegated ? new BaseInventory(null, InventoryType.CHEST, Map.of(), 2) {
            @Override
            public Item getItem(int index) {
                return backing.getItem(index);
            }

            @Override
            public boolean setItem(int index, Item item, boolean send) {
                return backing.setItem(index, item.clone(), send);
            }
        } : backing;
        backing.setItemForce(0, Item.get(Item.STONE, 0, 10));
        List<Integer> attempts = new ArrayList<>();
        var plugins = Server.getInstance().getPluginManager();
        Mockito.doAnswer(call -> {
            EntityInventoryChangeEvent event = call.getArgument(0);
            attempts.add(event.getSlot());
            if (event.getSlot() == 0) event.setCancelled();
            return null;
        }).when(plugins).callEvent(Mockito.any(EntityInventoryChangeEvent.class));

        Item[] rejected = inventory.addItem(Item.get(Item.STONE, 0, 3));
        assertEquals(List.of(0), attempts);
        assertEquals(1, rejected.length);
        assertEquals(3, rejected[0].getCount());
        assertTrue(inventory.getItem(1).isNull());

        backing.setItemForce(1, Item.get(Item.STONE, 0, 5));
        attempts.clear();
        Item[] missing = inventory.removeItem(Item.get(Item.STONE, 0, 2));
        assertEquals(List.of(0), attempts);
        assertEquals(1, missing.length);
        assertEquals(2, missing[0].getCount());
        assertEquals(5, inventory.getItem(1).getCount());
        assertEquals(10, inventory.getItem(0).getCount());
    }

    @Test
    void copyingTheStackInAPlayerSetterDoesNotBypassCancellation() {
        var inventory = new PlayerInventory(Mockito.mock(Player.class)) {
            Item forwarded;

            @Override
            public boolean setItem(int index, Item item, boolean send) {
                forwarded = item.clone();
                return super.setItem(index, forwarded, send);
            }
        };
        inventory.setItemForce(0, Item.get(Item.STONE, 0, 10));
        var plugins = Server.getInstance().getPluginManager();
        Mockito.doAnswer(call -> {
            EntityInventoryChangeEvent event = call.getArgument(0);
            assertSame(inventory.forwarded, event.getNewItem());
            if (event.getSlot() == 0) event.setCancelled();
            return null;
        }).when(plugins).callEvent(Mockito.any(EntityInventoryChangeEvent.class));

        Item[] rejected = inventory.addItem(Item.get(Item.STONE));
        assertTrue(inventory.getItem(1).isNull());
        assertEquals(10, inventory.getItem(0).getCount());
        assertEquals(1, rejected.length);
        assertTrue(rejected[0].equalsExact(Item.get(Item.STONE)));
        Mockito.verify(plugins).callEvent(Mockito.any(EntityInventoryChangeEvent.class));
    }

    @Test
    void craftingGridCancellationIsBoundToTheOffsetPlayerSlot() {
        PlayerUIInventory ui = new PlayerUIInventory(Mockito.mock(Player.class));
        ui.setItemForce(28, Item.get(Item.STONE, 0, 10));
        var plugins = Server.getInstance().getPluginManager();
        Mockito.doAnswer(call -> {
            EntityInventoryChangeEvent event = call.getArgument(0);
            assertEquals(28, event.getSlot());
            event.setCancelled();
            return null;
        }).when(plugins).callEvent(Mockito.any(EntityInventoryChangeEvent.class));

        Item[] rejected = ui.getCraftingGrid().addItem(Item.get(Item.STONE));
        assertEquals(1, rejected.length);
        assertEquals(10, ui.getItem(28).getCount());
        assertTrue(ui.getItem(29).isNull());
    }

    @Test
    void cancellationOnlyAppliesToTheAmountOfferedToThatSlot() {
        PlayerInventory inventory = new PlayerInventory(Mockito.mock(Player.class));
        inventory.setItemForce(0, Item.get(Item.STONE, 0, 63));
        var plugins = Server.getInstance().getPluginManager();
        Mockito.doAnswer(call -> {
            EntityInventoryChangeEvent event = call.getArgument(0);
            if (event.getSlot() == 0) event.setCancelled();
            return null;
        }).when(plugins).callEvent(Mockito.any(EntityInventoryChangeEvent.class));

        Item[] rejected = inventory.addItem(Item.get(Item.STONE, 0, 3), Item.get(Item.DIRT));
        assertEquals(1, rejected.length);
        assertTrue(rejected[0].equalsExact(Item.get(Item.STONE)));
        assertEquals(63, inventory.getItem(0).getCount());
        assertEquals(2, inventory.getItem(1).getCount());
        assertEquals(Item.DIRT, inventory.getItem(2).getId());

        Item[] missing = inventory.removeItem(Item.get(Item.STONE, 0, 64), Item.get(Item.DIRT));
        assertEquals(1, missing.length);
        assertEquals(63, missing[0].getCount());
        assertEquals(1, inventory.getItem(1).getCount());
        assertTrue(inventory.getItem(2).isNull());
    }

    @Test
    void slotNotificationsReceiveTheReplacedStackAfterCommit() {
        List<Integer> previous = new ArrayList<>();
        List<Integer> current = new ArrayList<>();
        PlayerInventory inventory = new PlayerInventory(Mockito.mock(Player.class)) {
            @Override
            public void onSlotChange(int index, Item before, boolean send) {
                assertFalse(Thread.holdsLock(slots));
                previous.add(before.getCount());
                current.add(this.getItemFast(index).getCount());
            }
        };
        assertTrue(inventory.setItem(0, Item.get(Item.STONE, 0, 3), false));
        assertEquals(0, inventory.addItem(Item.get(Item.STONE, 0, 2)).length);
        assertEquals(0, inventory.removeItem(Item.get(Item.STONE, 0, 5)).length);
        inventory.setItemForce(0, Item.get(Item.DIRT, 0, 4));
        inventory.setItemForce(0, Item.get(Item.STONE));
        assertEquals(List.of(0, 3, 5, 0, 4), previous);
        assertEquals(List.of(3, 5, 0, 4, 1), current);
    }

    @Test
    void eventAndDirtyNotificationRespectOverriddenHolderOutsideTheLock() {
        Player player = Mockito.mock(Player.class);
        var block = Mockito.mock(cn.nukkit.blockentity.BlockEntityChest.class);
        BaseInventory inventory = new BaseInventory(null, InventoryType.CHEST) {
            @Override
            public InventoryHolder getHolder() {
                assertFalse(Thread.holdsLock(slots));
                return player;
            }
        };
        var plugins = Server.getInstance().getPluginManager();
        Mockito.doAnswer(call -> {
            EntityInventoryChangeEvent event = call.getArgument(0);
            assertSame(player, event.getEntity());
            event.setCancelled();
            return null;
        }).when(plugins).callEvent(Mockito.any(EntityInventoryChangeEvent.class));
        assertFalse(inventory.setItem(1, Item.get(Item.STONE), false));
        assertTrue(inventory.getItem(1).isNull());
        inventory.setItemForce(1, Item.get(Item.DIRT));
        assertFalse(inventory.clear(1));
        assertEquals(Item.DIRT, inventory.getItem(1).getId());

        BaseInventory chest = new BaseInventory(null, InventoryType.CHEST) {
            @Override public InventoryHolder getHolder() { return block; }
        };
        assertTrue(chest.setItem(1, Item.get(Item.STONE), false));
        chest.setItemForce(1, Item.get(Item.DIRT));
        assertTrue(chest.clear(1));
        Mockito.verify(block, Mockito.times(3)).setDirty();
    }

    @Test
    void reentrantWriteSurvivesTheOuterCallback() {
        PlayerInventory inventory = new PlayerInventory(Mockito.mock(Player.class));
        AtomicBoolean entered = new AtomicBoolean();
        var plugins = Server.getInstance().getPluginManager();
        Mockito.doAnswer(call -> {
            if (entered.compareAndSet(false, true)) {
                assertTrue(inventory.setItem(1, Item.get(Item.DIRT)));
            }
            return null;
        }).when(plugins).callEvent(Mockito.any(EntityInventoryChangeEvent.class));
        assertFalse(inventory.setItem(1, Item.get(Item.STONE)));
        assertEquals(Item.DIRT, inventory.getItem(1).getId());
    }

    @Test
    void setContentsDoesNotClearAListenersReplacement() {
        PlayerInventory inventory = new PlayerInventory(Mockito.mock(Player.class));
        AtomicBoolean entered = new AtomicBoolean();
        var plugins = Server.getInstance().getPluginManager();
        Mockito.doAnswer(call -> {
            if (entered.compareAndSet(false, true)) inventory.setItem(1, Item.get(Item.DIRT));
            return null;
        }).when(plugins).callEvent(Mockito.any(EntityInventoryChangeEvent.class));
        inventory.setContents(Map.of(1, Item.get(Item.STONE)));
        assertEquals(Item.DIRT, inventory.getItem(1).getId());
    }

    @Test
    void concurrentBundleInsertionsDoNotReuseTheSameIdentity() throws Exception {
        CyclicBarrier checked = new CyclicBarrier(2);
        BaseInventory inventory = new BaseInventory(Mockito.mock(InventoryHolder.class), InventoryType.CHEST) {
            @Override
            protected void ensureUniqueBundleId(int index, ItemBundle bundle) {
                super.ensureUniqueBundleId(index, bundle);
                assertFalse(Thread.holdsLock(slots));
                if (!slots.isEmpty()) return;
                try {
                    checked.await(5, TimeUnit.SECONDS);
                } catch (Exception e) {
                    throw new AssertionError(e);
                }
            }
        };
        ItemBundle first = new ItemBundle();
        first.getBundleId();
        ItemBundle second = first.clone();
        var saved = CompletableFuture.supplyAsync(() -> inventory.setItem(0, first));
        assertTrue(inventory.setItem(1, second));
        assertTrue(saved.get(10, TimeUnit.SECONDS));
        assertNotEquals(((ItemBundle) inventory.getItem(0)).getBundleId(),
                ((ItemBundle) inventory.getItem(1)).getBundleId());
    }

    @Test
    void forcedOverflowScansBundlesWithoutTheSlotMonitor() {
        BaseInventory inventory = new BaseInventory(Mockito.mock(InventoryHolder.class), InventoryType.CHEST) {
            @Override
            protected void ensureUniqueBundleId(int index, ItemBundle bundle) {
                assertFalse(Thread.holdsLock(slots));
                super.ensureUniqueBundleId(index, bundle);
            }
        };
        ItemBundle pair = new ItemBundle();
        pair.setCount(2);
        inventory.setItemForce(0, pair);
        assertNotEquals(((ItemBundle) inventory.getItem(0)).getBundleId(),
                ((ItemBundle) inventory.getItem(1)).getBundleId());
    }

    @Test
    void checkingWeightDoesNotNestTwoBundleMonitors() {
        BundleInventory outer = new ItemBundle().getInventory();
        ItemBundle inner = new ItemBundle() {
            @Override
            public BundleInventory getInventory() {
                assertFalse(Thread.holdsLock(outer.slots));
                return super.getInventory();
            }
        };
        assertTrue(outer.setItem(0, inner));
        assertEquals(4, outer.getWeight());
    }

    @Test
    void concurrentAddItemNeverLosesOrDuplicatesItems() throws Exception {
        TestInventory inventory = new TestInventory();
        int threads = 4;
        int perThread = 200;
        // 27 槽 × 64 = 1728 ≥ 800，全部应装入，leftover 恒 0
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Item[]>> futures = new ArrayList<>();
        for (int t = 0; t < threads; t++) {
            futures.add(pool.submit(() -> {
                start.await();
                Item[] leftover = Item.EMPTY_ARRAY;
                for (int i = 0; i < perThread; i++) {
                    leftover = inventory.addItem(Item.get(Item.STONE, 0, 1));
                }
                return leftover;
            }));
        }
        start.countDown();

        int leftoverCount = 0;
        for (Future<Item[]> future : futures) {
            for (Item item : future.get(60, TimeUnit.SECONDS)) {
                if (item != null) {
                    leftoverCount += item.getCount();
                }
            }
        }
        pool.shutdown();

        int inInventory = 0;
        for (Item item : inventory.getContents().values()) {
            inInventory += item.getCount();
        }
        assertEquals(threads * perThread, inInventory + leftoverCount,
                "concurrent addItem must not lose or duplicate items");
    }

    @Test
    void concurrentDecreaseCountNeverLosesADecrement() throws Exception {
        TestInventory inventory = new TestInventory();
        int decrements = 64;
        inventory.setItemForce(5, Item.get(Item.STONE, 0, decrements));
        // 修复前两线程交错会丢一次递减（计数偏大）/ interleaved calls used to lose a decrement
        ExecutorService pool = Executors.newFixedThreadPool(4);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();
        for (int i = 0; i < decrements; i++) {
            futures.add(pool.submit(() -> {
                start.await();
                inventory.decreaseCount(5);
                return null;
            }));
        }
        start.countDown();
        for (Future<?> future : futures) {
            future.get(60, TimeUnit.SECONDS);
        }
        pool.shutdown();
        assertEquals(0, inventory.getItem(5).getCount(),
                "every concurrent decrement must land exactly once");
    }

    @Test
    void concurrentRemoveItemNeverLosesARemoval() throws Exception {
        TestInventory inventory = new TestInventory();
        int removals = 64;
        inventory.setItemForce(5, Item.get(Item.STONE, 0, removals));
        // 修复前两线程读到同一 count 各写回，丢一次扣减 / interleaved calls both read
        // the same count and lose one decrement
        int leftoverCount = 0;
        ExecutorService pool = Executors.newFixedThreadPool(4);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Item[]>> futures = new ArrayList<>();
        for (int i = 0; i < removals; i++) {
            futures.add(pool.submit(() -> {
                start.await();
                return inventory.removeItem(Item.get(Item.STONE, 0, 1));
            }));
        }
        start.countDown();
        for (Future<Item[]> future : futures) {
            for (Item item : future.get(60, TimeUnit.SECONDS)) {
                if (item != null) {
                    leftoverCount += item.getCount();
                }
            }
        }
        pool.shutdown();
        assertEquals(0, leftoverCount, "every removal is satisfiable, none may be returned un-removed");
        assertEquals(0, inventory.getItem(5).getCount(),
                "every concurrent removal must land exactly once");
    }

    @Test
    void concurrentAddAndRemoveKeepItemAccounting() throws Exception {
        TestInventory inventory = new TestInventory();
        int adders = 2;
        int removers = 2;
        int perThread = 300;
        // 容量 27x64 >= 600，adder 侧必然全装入；两侧以"装入-移除=终态"闭环记账，锁缺失则破坏等式
        // Capacity fits all adds; added - removed == final holds only when both compounds are atomic
        ExecutorService pool = Executors.newFixedThreadPool(adders + removers);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> futures = new ArrayList<>();
        for (int t = 0; t < adders; t++) {
            futures.add(pool.submit(() -> {
                start.await();
                int unplaced = 0;
                for (int i = 0; i < perThread; i++) {
                    // 逐次累加：只留最后一次返回会丢中途未装入的堆 / accumulate per call:
                    // keeping only the last return loses mid-run unplaced stacks
                    for (Item item : inventory.addItem(Item.get(Item.STONE, 0, 1))) {
                        if (item != null) {
                            unplaced += item.getCount();
                        }
                    }
                }
                return unplaced;
            }));
        }
        for (int t = 0; t < removers; t++) {
            futures.add(pool.submit(() -> {
                start.await();
                int unremoved = 0;
                for (int i = 0; i < perThread; i++) {
                    for (Item item : inventory.removeItem(Item.get(Item.STONE, 0, 1))) {
                        if (item != null) {
                            unremoved += item.getCount();
                        }
                    }
                }
                return unremoved;
            }));
        }
        start.countDown();

        int addLeftover = 0;
        int removeLeftover = 0;
        for (int i = 0; i < futures.size(); i++) {
            int leftover = futures.get(i).get(60, TimeUnit.SECONDS);
            if (i < adders) {
                addLeftover += leftover;
            } else {
                removeLeftover += leftover;
            }
        }
        pool.shutdown();

        int added = adders * perThread - addLeftover;
        int removed = removers * perThread - removeLeftover;
        int inInventory = 0;
        for (Item item : inventory.getContents().values()) {
            inInventory += item.getCount();
        }
        assertEquals(added, removed + inInventory,
                "concurrent addItem/removeItem must keep item accounting closed");
    }
}
