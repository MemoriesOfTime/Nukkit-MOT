package cn.nukkit.level;

import cn.nukkit.MockServer;
import cn.nukkit.block.Block;
import cn.nukkit.block.BlockLightningRodBase;
import cn.nukkit.entity.Entity;
import cn.nukkit.entity.passive.EntityCow;
import cn.nukkit.entity.projectile.EntityThrownTrident;
import cn.nukkit.entity.weather.EntityLightning;
import cn.nukkit.event.weather.LightningStrikeEvent;
import cn.nukkit.item.ItemTrident;
import cn.nukkit.item.enchantment.Enchantment;
import cn.nukkit.lang.BaseLang;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.format.anvil.Anvil;
import cn.nukkit.level.generator.Flat;
import cn.nukkit.level.generator.Generator;
import cn.nukkit.math.BlockFace;
import cn.nukkit.math.Vector3;
import cn.nukkit.network.protocol.LevelSoundEventPacket;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class LevelLightningTest {
    private Level level;
    private FullChunk chunk;
    private final Vector3 target = new Vector3(8, 65, 8);

    @BeforeEach
    void setUp(@TempDir Path directory) throws IOException {
        var server = MockServer.get();
        when(server.getLanguage()).thenReturn(new BaseLang("eng"));
        Generator.addGenerator(Flat.class, "flat", Generator.TYPE_FLAT);
        String path = directory + "/";
        Anvil.generate(path, "storm", 0, Flat.class);
        level = new Level(server, "storm", path, Anvil.class);
        level.initLevel();
        chunk = level.getChunk(0, 0, true);
        chunk.setGenerated();
        chunk.setBlock(8, 64, 8, Block.STONE);
        level.getGameRules().setGameRule(GameRule.DO_WEATHER_CYCLE, false);
        level.getGameRules().setGameRule(GameRule.DO_FIRE_TICK, false);
        level.setThundering(true);
    }

    @AfterEach
    void tearDown() {
        level.close();
        MockServer.reset();
    }

    @Test
    void naturalLightningMakesOneThunderSoundInALoadedChunk() {
        for (var face : BlockFace.HORIZONTALS) {
            level.getChunk(face.getXOffset(), face.getZOffset(), true).setGenerated();
        }
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                chunk.setBiomeId(x, z, 1);
                chunk.setBlock(x, 64, z, Block.STONE);
            }
        }
        AtomicInteger thunder = new AtomicInteger();
        level.addCallbackChunkPacketSend((index, packet) -> {
            if (packet instanceof LevelSoundEventPacket sound && sound.sound == LevelSoundEventPacket.SOUND_THUNDER) {
                thunder.incrementAndGet();
            }
        });

        level.performThunder(Level.chunkHash(0, 0), chunk, 0);
        assertEquals(1, bolts().size());
        bolts().get(0).onUpdate(MockServer.get().getTick() + 1);
        assertEquals(1, thunder.get());
    }

    @Test
    void channelingChecksTheHitColumnAndPowersARodForEightTicks() {
        chunk.setBlock(8, 65, 8, Block.LIGHTNING_ROD, 1);
        chunk.setBlock(8, 70, 8, Block.STONE);
        chunk.setHeightMap(8, 8, 66);
        trident(true).onHitGround(target);
        assertTrue(bolts().isEmpty());
        assertFalse(rod().isPowered());

        chunk.setBlock(8, 70, 8, Block.AIR);
        var projectile = trident(true);
        projectile.onHitGround(target);
        projectile.onHitGround(target);
        assertEquals(1, bolts().size());
        assertEquals(0, bolts().get(0).distanceSquared(target));
        assertTrue(rod().isPowered());
        for (int tick = 1; tick < 8; tick++) level.doTick(tick);
        assertTrue(rod().isPowered());
        level.doTick(8);
        assertFalse(rod().isPowered());
    }

    @Test
    void ordinaryBlocksClearWeatherAndUnenchantedTridentsDoNotChannel() {
        chunk.setBlock(8, 65, 8, Block.STONE);
        trident(true).onHitGround(target);
        chunk.setBlock(8, 65, 8, Block.LIGHTNING_ROD, 1);
        trident(false).onHitGround(target);
        level.setThundering(false);
        trident(true).onHitGround(target);
        assertTrue(bolts().isEmpty());
        assertFalse(rod().isPowered());
    }

    @Test
    void cancelledStrikeDoesNotPowerTheRod() {
        chunk.setBlock(8, 65, 8, Block.LIGHTNING_ROD, 1);
        var plugins = level.getServer().getPluginManager();
        doAnswer(call -> {
            call.<LightningStrikeEvent>getArgument(0).setCancelled();
            return null;
        }).when(plugins).callEvent(any(LightningStrikeEvent.class));
        trident(true).onHitGround(target);
        verify(plugins).callEvent(any(LightningStrikeEvent.class));
        assertTrue(bolts().isEmpty());
        assertFalse(rod().isPowered());
    }

    @Test
    void channelingUsesTheVictimsSkyAccessAndPosition() {
        var cow = new EntityCow(chunk, Entity.getDefaultNBT(target));
        chunk.setBlock(8, 70, 8, Block.STONE);
        trident(true).onCollideWithEntity(cow);
        assertTrue(bolts().isEmpty());
        chunk.setBlock(8, 70, 8, Block.AIR);
        chunk.setBlock(7, 70, 8, Block.STONE);
        trident(true).onCollideWithEntity(cow);
        assertEquals(1, bolts().size());
        assertEquals(0, bolts().get(0).distanceSquared(cow));
    }

    private EntityThrownTrident trident(boolean enchanted) {
        var item = new ItemTrident();
        if (enchanted) item.addEnchantment(Enchantment.getEnchantment(Enchantment.ID_TRIDENT_CHANNELING).setLevel(1));
        var projectile = new EntityThrownTrident(chunk, Entity.getDefaultNBT(new Vector3(7, 66, 8)));
        projectile.setItem(item);
        return projectile;
    }

    private List<EntityLightning> bolts() {
        return Arrays.stream(level.getEntities()).filter(EntityLightning.class::isInstance)
                .map(EntityLightning.class::cast).toList();
    }

    private BlockLightningRodBase rod() {
        return assertInstanceOf(BlockLightningRodBase.class, level.getBlock(target));
    }
}
