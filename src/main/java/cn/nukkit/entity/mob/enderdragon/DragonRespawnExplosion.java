package cn.nukkit.entity.mob.enderdragon;

import cn.nukkit.Player;
import cn.nukkit.block.Block;
import cn.nukkit.entity.item.EntityEndCrystal;
import cn.nukkit.level.Explosion;
import cn.nukkit.level.Position;
import cn.nukkit.level.particle.HugeExplodeSeedParticle;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.network.protocol.LevelEventGenericPacket;
import cn.nukkit.network.protocol.LevelEventPacket;
import cn.nukkit.network.protocol.LevelSoundEventPacket;
import cn.nukkit.network.protocol.ProtocolInfo;

final class DragonRespawnExplosion extends Explosion {

    DragonRespawnExplosion(Position center, Block cap) {
        super(center, 5, cap);
    }

    DragonRespawnExplosion(Position center, EntityEndCrystal crystal) {
        super(center, 6, crystal);
    }

    @Override
    protected void sendExplosionEffects(Position center, CompoundTag data) {
        var level = center.getLevel();
        Player[] viewers = level.getChunkPlayers(center.getChunkX(), center.getChunkZ()).values().toArray(Player.EMPTY_ARRAY);
        if (viewers.length == 0) {
            return;
        }

        var blast = new LevelEventPacket();
        blast.evid = LevelEventPacket.EVENT_PARTICLE_EXPLOSION;
        blast.x = (float) center.x;
        blast.y = (float) center.y;
        blast.z = (float) center.z;
        blast.data = Math.round(data.getFloat("radius"));
        var debris = new LevelEventGenericPacket();
        debris.eventId = LevelEventPacket.EVENT_PARTICLE_BLOCK_EXPLOSION;
        debris.tag = data;

        // 区块队列在新水晶生成后才刷新，原版先发爆炸。
        // The chunk queue flushes after crystal spawn. Bedrock sends the blast first.
        for (Player viewer : viewers) {
            if (viewer.protocol < ProtocolInfo.v1_13_0) {
                level.addParticle(new HugeExplodeSeedParticle(center), viewer);
                continue;
            }
            viewer.dataPacket(blast);
            viewer.dataPacket(debris);
        }
        level.addLevelSoundEvent(center, LevelSoundEventPacket.SOUND_EXPLODE, -1, "", false, false, viewers);
    }
}
