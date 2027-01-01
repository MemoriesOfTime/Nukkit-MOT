package cn.nukkit.entity.item;

import cn.nukkit.item.ItemFirework;
import cn.nukkit.level.Level;
import cn.nukkit.network.protocol.EntityEventPacket;
import cn.nukkit.network.protocol.LevelSoundEventPacket;
import cn.nukkit.utils.DyeColor;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.mockito.Mockito.*;

class EntityFireworkExplosionTest {
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void expiryRequiresAStarForExplosionPacketsAndDamage(boolean star) {
        var item = new ItemFirework();
        item.setFlight(1);
        if (star) item.addExplosion(new ItemFirework.FireworkExplosion().addColor(DyeColor.RED));

        var rocket = mock(EntityElytraFirework.class, CALLS_REAL_METHODS);
        rocket.level = mock(Level.class);
        rocket.firework = item;
        doNothing().when(rocket).dealExplosionDamage();
        doNothing().when(rocket).kill();
        rocket.explode();

        var expected = times(star ? 1 : 0);
        verify(rocket.level, expected).addChunkPacket(anyInt(), anyInt(),
                argThat(packet -> packet instanceof EntityEventPacket event && event.event == EntityEventPacket.FIREWORK_EXPLOSION));
        verify(rocket.level, expected).addLevelSoundEvent(rocket, LevelSoundEventPacket.SOUND_LARGE_BLAST,
                -1, EntityFirework.NETWORK_ID);
        verify(rocket, expected).dealExplosionDamage();
        verify(rocket).kill();
    }
}
