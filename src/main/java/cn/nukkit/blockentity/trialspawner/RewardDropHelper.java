package cn.nukkit.blockentity.trialspawner;

import cn.nukkit.item.Item;
import cn.nukkit.level.Level;
import cn.nukkit.math.Vector3;
import cn.nukkit.network.protocol.LevelEventPacket;

/**
 * 奖励投放：在方块上方抛出物品，并播放对应的弹出音效与粒子事件。
 * <p>
 * Reward ejection: throws an item above the block and plays the matching eject sound and particle event.
 */
public final class RewardDropHelper {

    private final int soundId;
    private final int levelEventId;

    public RewardDropHelper(int soundId, int levelEventId) {
        this.soundId = soundId;
        this.levelEventId = levelEventId;
    }

    public void drop(Level level, Vector3 pos, Item item) {
        Vector3 target = new Vector3(pos.getX() + 0.5, pos.getY() + 1.2, pos.getZ() + 0.5);
        level.dropItem(target, item, new Vector3(0, 0.2, 0));
        level.addLevelSoundEvent(pos, this.soundId, 0);

        LevelEventPacket packet = new LevelEventPacket();
        packet.evid = this.levelEventId;
        packet.x = (float) (pos.getX() + 0.5);
        packet.y = (float) (pos.getY() + 0.5);
        packet.z = (float) (pos.getZ() + 0.5);
        level.addChunkPacket(pos.getFloorX() >> 4, pos.getFloorZ() >> 4, packet);
    }
}
