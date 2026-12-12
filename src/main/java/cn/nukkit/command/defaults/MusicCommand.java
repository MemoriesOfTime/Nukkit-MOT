package cn.nukkit.command.defaults;

import cn.nukkit.Player;
import cn.nukkit.Server;
import cn.nukkit.command.CommandSender;
import cn.nukkit.command.data.CommandEnum;
import cn.nukkit.command.data.CommandParamType;
import cn.nukkit.command.data.CommandParameter;
import cn.nukkit.command.tree.ParamList;
import cn.nukkit.command.utils.CommandLogger;
import cn.nukkit.level.Level;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.network.protocol.LevelEventGenericPacket;
import cn.nukkit.network.protocol.ProtocolInfo;

import java.util.List;
import java.util.Map;

/**
 * 原版 /music：为执行者所在维度的玩家播放、排队、停止自定义音乐并调整其音量。
 * <p>
 * Vanilla /music: plays, queues and stops custom music, and adjusts its volume, for the players of the executor's dimension.
 * <p>
 * 与原版 result 表的偏差：无音乐时 `stop`、loop 曲目上 `queue` 仍返回 1（原版为 0）——客户端曲目结束无回执、
 * 服务端不记录 repeatMode，两种状态都无从判定。
 * <p>
 * Known deviation from the vanilla result table: `stop` with no music and `queue` on a looping track return 1
 * here (vanilla 0); clients never acknowledge a track's end and no repeatMode state is kept, so neither is decidable.
 * <p>
 * Adapted from PowerNukkitX (<a href="https://github.com/PowerNukkitX/PowerNukkitX">PowerNukkitX</a>)
 *
 * @author PowerNukkitX Project Team
 */
public class MusicCommand extends VanillaCommand {
    private static final int EVENT_QUEUE_CUSTOM_MUSIC = 1900;
    private static final int EVENT_PLAY_CUSTOM_MUSIC = 1901;
    private static final int EVENT_STOP_CUSTOM_MUSIC = 1902;
    private static final int EVENT_SET_MUSIC_VOLUME = 1903;

    private static final CommandEnum REPEAT_MODES = new CommandEnum("MusicRepeatMode", List.of("play_once", "loop"));

    public MusicCommand(String name) {
        super(name, "commands.music.description", "commands.music.usage");
        this.setPermission("nukkit.command.music");
        this.commandParameters.clear();
        this.commandParameters.put("play", new CommandParameter[]{
                CommandParameter.newEnum("action", false, new CommandEnum("MusicPlayAction", "play")),
                CommandParameter.newType("trackName", CommandParamType.STRING),
                CommandParameter.newType("volume", true, CommandParamType.FLOAT),
                CommandParameter.newType("fadeSeconds", true, CommandParamType.FLOAT),
                CommandParameter.newEnum("repeatMode", true, REPEAT_MODES)
        });
        this.commandParameters.put("queue", new CommandParameter[]{
                CommandParameter.newEnum("action", false, new CommandEnum("MusicQueueAction", "queue")),
                CommandParameter.newType("trackName", CommandParamType.STRING),
                CommandParameter.newType("volume", true, CommandParamType.FLOAT),
                CommandParameter.newType("fadeSeconds", true, CommandParamType.FLOAT),
                CommandParameter.newEnum("repeatMode", true, REPEAT_MODES)
        });
        this.commandParameters.put("stop", new CommandParameter[]{
                CommandParameter.newEnum("action", false, new CommandEnum("MusicStopAction", "stop")),
                CommandParameter.newType("fadeSeconds", true, CommandParamType.FLOAT)
        });
        this.commandParameters.put("volume", new CommandParameter[]{
                CommandParameter.newEnum("action", false, new CommandEnum("MusicVolumeAction", "volume")),
                CommandParameter.newType("volume", CommandParamType.FLOAT)
        });
        this.enableParamTree();
    }

    @Override
    public int execute(CommandSender sender, String commandLabel, Map.Entry<String, ParamList> result, CommandLogger log) {
        var list = result.getValue();
        Level level = sender.getPosition().getLevel();
        switch (result.getKey()) {
            case "play", "queue" -> {
                String trackName = list.getResult(1);
                if (trackName.isEmpty()) {
                    log.addError("commands.music.failure.emptyTrackName").output();
                    return 0;
                }
                float volume = 1;
                float fadeSeconds = 0;
                boolean loop = false;
                if (list.hasResult(2)) volume = list.getResult(2);
                if (list.hasResult(3)) fadeSeconds = list.getResult(3);
                if (list.hasResult(4)) loop = "loop".equals(list.getResult(4));
                if (!this.checkVolume(volume, 2, log) || !this.checkFadeSeconds(fadeSeconds, 3, log)) {
                    return 0;
                }

                CompoundTag data = new CompoundTag()
                        .putString("trackName", trackName)
                        .putFloat("volume", volume)
                        .putFloat("fadeSeconds", fadeSeconds)
                        .putBoolean("repeatMode", loop);
                if ("play".equals(result.getKey())) {
                    this.broadcastMusic(level, EVENT_PLAY_CUSTOM_MUSIC, data);
                    log.addSuccess("commands.music.success.playAction", trackName).output();
                } else {
                    this.broadcastMusic(level, EVENT_QUEUE_CUSTOM_MUSIC, data);
                    log.addSuccess("commands.music.success.queueAction", trackName).output();
                }
                return 1;
            }
            case "stop" -> {
                float fadeSeconds = 0;
                if (list.hasResult(1)) fadeSeconds = list.getResult(1);
                if (!this.checkFadeSeconds(fadeSeconds, 1, log)) {
                    return 0;
                }

                this.broadcastMusic(level, EVENT_STOP_CUSTOM_MUSIC, new CompoundTag().putFloat("fadeSeconds", fadeSeconds));
                log.addSuccess("commands.music.success.stopAction").output();
                return 1;
            }
            case "volume" -> {
                float volume = list.getResult(1);
                if (!this.checkVolume(volume, 1, log)) {
                    return 0;
                }

                this.broadcastMusic(level, EVENT_SET_MUSIC_VOLUME, new CompoundTag().putFloat("volume", volume));
                log.addSuccess("commands.music.success.volumeAction", String.valueOf(Math.round(volume * 100))).output();
                return 1;
            }
            default -> {
                return 0;
            }
        }
    }

    /**
     * 层事件包不携带坐标，服务端必须自行限定接收者，这里取执行者所在维度的玩家。
     * <p>
     * Generic level events carry no position, so the server has to scope the receivers itself; use the executor's dimension.
     */
    private void broadcastMusic(Level level, int eventId, CompoundTag data) {
        // 更老的客户端会把该包 id 解析成别的包，只能跳过，不能冒险下发
        // Older clients decode this packet id as a different packet, so they must be skipped
        List<Player> viewers = level.getPlayers().values().stream()
                .filter(player -> player.protocol >= ProtocolInfo.v1_16_100)
                .toList();
        if (viewers.isEmpty()) {
            return;
        }

        LevelEventGenericPacket packet = new LevelEventGenericPacket();
        packet.eventId = eventId;
        packet.tag = data;
        Server.broadcastPacket(viewers, packet);
    }

    // 原版边界：音量 0~1、淡入淡出 0~10 秒，均含端点，越界直接失败而不钳制
    // Vanilla bounds: volume 0..1 and fade 0..10 seconds, both inclusive; out-of-range fails instead of clamping
    private boolean checkVolume(float volume, int errorIndex, CommandLogger log) {
        if (volume < 0) {
            log.addDoubleTooSmall(errorIndex, 0).output();
            return false;
        }
        if (volume > 1) {
            log.addDoubleTooBig(errorIndex, 1).output();
            return false;
        }
        return true;
    }

    private boolean checkFadeSeconds(float fadeSeconds, int errorIndex, CommandLogger log) {
        if (fadeSeconds < 0) {
            log.addDoubleTooSmall(errorIndex, 0).output();
            return false;
        }
        if (fadeSeconds > 10) {
            log.addDoubleTooBig(errorIndex, 10).output();
            return false;
        }
        return true;
    }
}
