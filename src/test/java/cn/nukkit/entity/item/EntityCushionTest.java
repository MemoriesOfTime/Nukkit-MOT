package cn.nukkit.entity.item;

import cn.nukkit.MockServer;
import cn.nukkit.Player;
import cn.nukkit.block.Block;
import cn.nukkit.entity.Entity;
import cn.nukkit.event.entity.EntityDamageByEntityEvent;
import cn.nukkit.event.entity.EntityDamageEvent.DamageCause;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemCushion;
import cn.nukkit.level.GameRule;
import cn.nukkit.level.GameRules;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.math.AxisAlignedBB;
import cn.nukkit.math.Vector3;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.DoubleTag;
import cn.nukkit.nbt.tag.FloatTag;
import cn.nukkit.nbt.tag.ListTag;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Collections;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 垫子被破坏与失去支撑时的掉落/销毁语义。
 * <p>
 * Drop and despawn semantics for a destroyed or unsupported cushion.
 */
class EntityCushionTest {

    @BeforeAll
    static void initServer() {
        MockServer.init();
    }

    @Test
    void killDropsCushionWhenEntityDropsAllowed() {
        Level level = newLevel(GameRules.getDefault());
        EntityCushion cushion = newCushion(level);

        cushion.kill();

        ArgumentCaptor<Item> drop = ArgumentCaptor.forClass(Item.class);
        verify(level).dropItem(same(cushion), drop.capture());
        assertEquals(cushion.getColor(), ((ItemCushion) drop.getValue()).getColor());
    }

    @Test
    void mountedOffsetCarriesThePlayerRidingHeight() {
        Level level = newLevel(GameRules.getDefault());
        EntityCushion cushion = newCushion(level);

        assertEquals(1.28251f, cushion.getMountedOffset(mock(Player.class)).getY(), 1.0e-5f);
        assertEquals(0.0625f, cushion.getMountedOffset(mock(Entity.class)).getY(), 1.0e-5f);
    }

    @Test
    void killByCreativePlayerDoesNotDrop() {
        Level level = newLevel(GameRules.getDefault());
        EntityCushion cushion = newCushion(level);
        Player player = mock(Player.class);
        when(player.isCreative()).thenReturn(true);
        cushion.setLastDamageCause(new EntityDamageByEntityEvent(player, cushion, DamageCause.ENTITY_ATTACK, 1));

        cushion.kill();

        verify(level, never()).dropItem(any(Vector3.class), any(Item.class));
    }

    @Test
    void killDoesNotDropWhenEntityDropsDisabled() {
        GameRules rules = GameRules.getDefault();
        rules.setGameRule(GameRule.DO_ENTITY_DROPS, false);
        Level level = newLevel(rules);
        EntityCushion cushion = newCushion(level);

        cushion.kill();

        verify(level, never()).dropItem(any(Vector3.class), any(Item.class));
    }

    @Test
    void supportLossKeepsEntityScheduledUntilBaseUpdateClosesIt() {
        Level level = newLevel(GameRules.getDefault());
        EntityCushion cushion = newCushion(level);

        boolean last = true;
        for (int tick = 1; tick <= 100; tick++) {
            last = cushion.onUpdate(tick);
        }

        assertTrue(last, "support-loss tick must stay scheduled so the base update can despawn and close");
        assertFalse(cushion.isAlive());
        assertFalse(cushion.isClosed());

        for (int tick = 101; tick < 109; tick++) {
            assertTrue(cushion.onUpdate(tick), "dead tick " + tick + " must keep the entity scheduled");
        }
        assertFalse(cushion.onUpdate(109), "the tenth dead tick closes the entity");
        assertTrue(cushion.isClosed());
        assertFalse(cushion.onUpdate(110));

        verify(level, times(1)).dropItem(same(cushion), any(Item.class));
    }

    @Test
    void supportLossStillDropsWhenEntityDropsEnabled() {
        Level level = newLevel(GameRules.getDefault());
        EntityCushion cushion = newCushion(level);

        for (int tick = 1; tick <= 100; tick++) {
            cushion.onUpdate(tick);
        }

        ArgumentCaptor<Item> drop = ArgumentCaptor.forClass(Item.class);
        verify(level).dropItem(same(cushion), drop.capture());
        assertEquals(cushion.getColor(), ((ItemCushion) drop.getValue()).getColor());
    }

    @Test
    void supportLossDoesNotDropWhenEntityDropsDisabled() {
        GameRules rules = GameRules.getDefault();
        rules.setGameRule(GameRule.DO_ENTITY_DROPS, false);
        Level level = newLevel(rules);
        EntityCushion cushion = newCushion(level);

        for (int tick = 1; tick <= 100; tick++) {
            cushion.onUpdate(tick);
        }

        assertFalse(cushion.isAlive());
        verify(level, never()).dropItem(any(Vector3.class), any(Item.class));
    }

    @Test
    void supportedCushionSurvivesSupportCheck() {
        Level level = newLevel(GameRules.getDefault(), mock(Block.class));
        EntityCushion cushion = newCushion(level);

        for (int tick = 1; tick <= 100; tick++) {
            cushion.onUpdate(tick);
        }

        assertTrue(cushion.isAlive());
        verify(level, never()).dropItem(any(Vector3.class), any(Item.class));
    }

    private static Level newLevel(GameRules rules, Block... support) {
        Level level = mock(Level.class);
        lenient().when(level.getServer()).thenReturn(MockServer.get());
        lenient().when(level.getChunkPlayers(anyInt(), anyInt())).thenReturn(Collections.emptyMap());
        lenient().when(level.getGameRules()).thenReturn(rules);
        lenient().when(level.getMinBlockY()).thenReturn(-64);
        lenient().when(level.getCollisionBlocks(any(AxisAlignedBB.class))).thenReturn(support);
        level.isBeingConverted = true;
        return level;
    }

    private static EntityCushion newCushion(Level level) {
        FullChunk chunk = mock(FullChunk.class);
        LevelProvider provider = mock(LevelProvider.class);
        when(chunk.getProvider()).thenReturn(provider);
        when(provider.getLevel()).thenReturn(level);
        return new EntityCushion(chunk, baseNbt());
    }

    private static CompoundTag baseNbt() {
        return new CompoundTag()
                .putByte("Color", 14)
                .putList(new ListTag<>("Pos")
                        .add(new DoubleTag("", 0.5))
                        .add(new DoubleTag("", 64.0))
                        .add(new DoubleTag("", 0.5)))
                .putList(new ListTag<>("Motion")
                        .add(new DoubleTag("", 0))
                        .add(new DoubleTag("", 0))
                        .add(new DoubleTag("", 0)))
                .putList(new ListTag<>("Rotation")
                        .add(new FloatTag("", 0))
                        .add(new FloatTag("", 0)));
    }
}
