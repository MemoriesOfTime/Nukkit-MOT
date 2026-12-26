package cn.nukkit.entity;

import cn.nukkit.MockServer;
import cn.nukkit.Player;
import cn.nukkit.entity.mob.EntityParched;
import cn.nukkit.entity.passive.EntityTraderLlama;
import cn.nukkit.event.entity.EntityDamageByChildEntityEvent;
import cn.nukkit.event.entity.EntityDamageByEntityEvent;
import cn.nukkit.event.entity.EntityDamageEvent;
import cn.nukkit.item.Item;
import cn.nukkit.level.GameRules;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.math.Vector3;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.utils.Utils;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.*;

class ParchedTraderLlamaTest {

    @BeforeAll
    static void initServer() {
        MockServer.init();
    }

    @Test
    void newParchedStartsAtItsIntendedFullHealth() {
        EntityParched parched = new EntityParched(chunk(), nbt());

        assertEquals(16, parched.getMaxHealth());
        assertEquals(16f, parched.getHealth());
    }

    @Test
    void damagedParchedHealthSurvivesConstructionAndSaveReload() {
        EntityParched parched = new EntityParched(chunk(), nbt().putFloat("Health", 7.5f));

        assertEquals(16, parched.getMaxHealth());
        assertEquals(7.5f, parched.getHealth());

        parched.saveNBT();
        EntityParched reloaded = new EntityParched(chunk(), parched.namedTag.clone());

        assertEquals(16, reloaded.getMaxHealth());
        assertEquals(7.5f, reloaded.getHealth());
    }

    @Test
    void legacyHealFRestoresParchedHealth() {
        EntityParched parched = new EntityParched(chunk(), nbt().putShort("HealF", 5));

        assertEquals(16, parched.getMaxHealth());
        assertEquals(5f, parched.getHealth());
        assertFalse(parched.namedTag.contains("HealF"));
        assertEquals(5f, parched.namedTag.getFloat("Health"));
    }

    @Test
    void newTraderLlamaStartsAtItsIntendedFullHealth() {
        EntityTraderLlama llama = new EntityTraderLlama(chunk(), nbt());

        assertEquals(20, llama.getMaxHealth());
        assertEquals(20f, llama.getHealth());
    }

    @Test
    void damagedTraderLlamaHealthSurvivesConstructionAndSaveReload() {
        EntityTraderLlama llama = new EntityTraderLlama(chunk(), nbt().putFloat("Health", 7.5f));

        assertEquals(20, llama.getMaxHealth());
        assertEquals(7.5f, llama.getHealth());

        llama.saveNBT();
        EntityTraderLlama reloaded = new EntityTraderLlama(chunk(), llama.namedTag.clone());

        assertEquals(20, reloaded.getMaxHealth());
        assertEquals(7.5f, reloaded.getHealth());
    }

    @Test
    void legacyHealFRestoresTraderLlamaHealth() {
        EntityTraderLlama llama = new EntityTraderLlama(chunk(), nbt().putShort("HealF", 5));

        assertEquals(20, llama.getMaxHealth());
        assertEquals(5f, llama.getHealth());
        assertFalse(llama.namedTag.contains("HealF"));
        assertEquals(5f, llama.namedTag.getFloat("Health"));
    }

    @Test
    void playerKillsDropWeaknessArrowsAlongsideTheRegularLoot() {
        EntityParched parched = new EntityParched(chunk(), nbt());
        parched.setLastDamageCause(new EntityDamageByEntityEvent(mock(Player.class), parched,
                EntityDamageEvent.DamageCause.ENTITY_ATTACK, 1f));

        Item[] drops = dropsWithRolls(parched, 1, 0, 2);

        assertEquals(1, countOf(drops, Item.BONE, 0));
        assertEquals(0, countOf(drops, Item.ARROW, 0));
        assertEquals(2, countOf(drops, Item.ARROW, 35));
    }

    @Test
    void playerProjectileKillsAlsoDropWeaknessArrows() {
        EntityParched parched = new EntityParched(chunk(), nbt());
        Player player = mock(Player.class);
        parched.setLastDamageCause(new EntityDamageByChildEntityEvent(player, mock(Entity.class), parched,
                EntityDamageEvent.DamageCause.PROJECTILE, 1f));

        Item[] drops = dropsWithRolls(parched, 0, 0, 1);

        assertEquals(1, countOf(drops, Item.ARROW, 35));
    }

    @Test
    void zeroWeaknessArrowRollDropsNoTippedArrows() {
        EntityParched parched = new EntityParched(chunk(), nbt());
        parched.setLastDamageCause(new EntityDamageByEntityEvent(mock(Player.class), parched,
                EntityDamageEvent.DamageCause.ENTITY_ATTACK, 1f));

        Item[] drops = dropsWithRolls(parched, 1, 0, 0);

        assertEquals(1, countOf(drops, Item.BONE, 0));
        assertEquals(0, countOf(drops, Item.ARROW, 35));
    }

    @Test
    void nonPlayerKillsDoNotDropWeaknessArrows() {
        EntityParched parched = new EntityParched(chunk(), nbt());
        parched.setLastDamageCause(new EntityDamageByEntityEvent(mock(Entity.class), parched,
                EntityDamageEvent.DamageCause.PROJECTILE, 1f));

        Item[] drops = dropsWithRolls(parched, 0, 1, 2);

        assertEquals(1, countOf(drops, Item.ARROW, 0));
        assertEquals(0, countOf(drops, Item.ARROW, 35));
    }

    @Test
    void naturalDeathsDoNotDropWeaknessArrows() {
        EntityParched parched = new EntityParched(chunk(), nbt());
        parched.setLastDamageCause(new EntityDamageEvent(parched, EntityDamageEvent.DamageCause.FIRE, 1f));

        Item[] drops = dropsWithRolls(parched, 0, 1, 2);

        assertEquals(1, countOf(drops, Item.ARROW, 0));
        assertEquals(0, countOf(drops, Item.ARROW, 35));
    }

    private static Item[] dropsWithRolls(EntityParched parched, int bones, int arrows, int weaknessArrows) {
        try (MockedStatic<Utils> random = mockStatic(Utils.class)) {
            random.when(() -> Utils.rand(0, 2)).thenReturn(bones, arrows, weaknessArrows);
            random.when(() -> Utils.rand(0, 99)).thenReturn(99);
            return parched.getDrops();
        }
    }

    private static int countOf(Item[] drops, int id, int damage) {
        int count = 0;
        for (Item item : drops) {
            if (item.getId() == id && item.getDamage() == damage) {
                count += item.getCount();
            }
        }
        return count;
    }

    private static CompoundTag nbt() {
        return Entity.getDefaultNBT(new Vector3(0.5, 64, 0.5));
    }

    private static FullChunk chunk() {
        Level level = mock(Level.class);
        when(level.getServer()).thenReturn(MockServer.get());
        when(level.getGameRules()).thenReturn(GameRules.getDefault());
        when(level.getChunkPlayers(0, 0)).thenReturn(Collections.emptyMap());
        level.isBeingConverted = true;
        FullChunk chunk = mock(FullChunk.class);
        LevelProvider provider = mock(LevelProvider.class);
        when(chunk.getProvider()).thenReturn(provider);
        when(provider.getLevel()).thenReturn(level);
        return chunk;
    }
}
