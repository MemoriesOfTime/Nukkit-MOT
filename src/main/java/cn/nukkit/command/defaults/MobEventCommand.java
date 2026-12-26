package cn.nukkit.command.defaults;

import cn.nukkit.command.CommandSender;
import cn.nukkit.command.data.CommandEnum;
import cn.nukkit.command.data.CommandParameter;
import cn.nukkit.command.tree.ParamList;
import cn.nukkit.command.utils.CommandLogger;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.generic.BaseLevelProvider;
import cn.nukkit.level.format.leveldb.LevelDBProvider;
import cn.nukkit.nbt.NBTIO;
import cn.nukkit.nbt.tag.CompoundTag;

import org.iq80.leveldb.DBException;

import java.io.IOException;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * 原版 /mobevent：查询或设置世界级生物事件开关。LevelDB 世界按原版布局存进顶层键 {@code mobevents}，
 * Anvil 世界退回 level.dat 的 {@code mobevents} 复合标签。
 * <p>
 * Vanilla /mobevent: queries or sets the world-level mob event switches. LevelDB worlds keep them in the
 * top-level {@code mobevents} key like vanilla; Anvil worlds fall back to the {@code mobevents} compound of level.dat.
 */
public class MobEventCommand extends VanillaCommand {

    private static final String EVENTS_ENABLED = "events_enabled";
    private static final String MOB_EVENTS_TAG = "mobevents";
    private static final byte[] MOB_EVENTS_KEY = MOB_EVENTS_TAG.getBytes(StandardCharsets.UTF_8);
    private static final Map<String, String> EVENT_NAMES = Map.of(
            "minecraft:ender_dragon_event", "Ender Dragon Event",
            "minecraft:pillager_patrols_event", "Pillager Patrols Event",
            "minecraft:wandering_trader_event", "Wandering Trader Event");

    // 内置 provider 之外的实现拿不到持久化状态，退回内存态，至少保证本次运行内查询与设置一致。
    // Providers other than the built-in two expose no persistent state, so keep an in-memory copy for this run.
    private static final Map<Level, CompoundTag> MEMORY_EVENTS = new WeakHashMap<>();

    public MobEventCommand(String name) {
        super(name, "commands.mobevent.description", "commands.mobevent.usage");
        this.setPermission("nukkit.command.mobevent");
        this.commandParameters.clear();
        this.commandParameters.put("default", new CommandParameter[]{
                CommandParameter.newEnum("event", new CommandEnum("MobEvent", List.of(
                        "minecraft:ender_dragon_event",
                        "minecraft:pillager_patrols_event",
                        "minecraft:wandering_trader_event",
                        EVENTS_ENABLED))),
                CommandParameter.newEnum("value", true, CommandEnum.ENUM_BOOLEAN)
        });
        this.enableParamTree();
    }

    @Override
    public int execute(CommandSender sender, String commandLabel, Map.Entry<String, ParamList> result, CommandLogger log) {
        var list = result.getValue();
        String event = list.getResult(0);
        boolean valueWasSet = list.hasResult(1);

        Level level = sender.getPosition().getLevel();
        if (level == null) level = sender.getServer().getDefaultLevel();
        if (level == null) {
            log.addError("commands.generic.exception").output();
            return 0;
        }

        LevelProvider provider = level.getProvider();
        CompoundTag events;
        try {
            events = eventsOf(provider);
        } catch (IOException | DBException e) {
            log.addError("commands.generic.exception").output();
            return 0;
        }
        if (events == null) events = MEMORY_EVENTS.computeIfAbsent(level, ignored -> new CompoundTag());

        boolean value = valueWasSet ? list.getResult(1) : events.getBoolean(event, true);
        boolean eventsEnabled = events.getBoolean(EVENTS_ENABLED, true);
        if (valueWasSet) {
            events.putBoolean(event, value);
            fillVanillaDefaults(events);
            try {
                saveEvents(provider, events);
            } catch (IOException | DBException e) {
                log.addError("commands.generic.exception").output();
                return 0;
            }
        }

        report(log, event, valueWasSet, value, eventsEnabled);
        log.output();
        return 1;
    }

    private static void report(CommandLogger log, String event, boolean valueWasSet, boolean value, boolean eventsEnabled) {
        if (EVENTS_ENABLED.equals(event)) {
            if (valueWasSet) {
                log.addSuccess(value ? "commands.mobevent.eventsEnabledSetToTrue" : "commands.mobevent.eventsEnabledSetToFalse");
            } else {
                log.addSuccess(value ? "commands.mobevent.eventsEnabledIsTrue" : "commands.mobevent.eventsEnabledIsFalse");
            }
            return;
        }
        String name = EVENT_NAMES.get(event);
        if (valueWasSet) {
            if (value && !eventsEnabled) {
                log.addSuccess("commands.mobevent.eventSetToTrueButEventsDisabled", name, event);
            } else {
                log.addSuccess(value ? "commands.mobevent.eventSetToTrue" : "commands.mobevent.eventSetToFalse", name, event);
            }
        } else if (value && !eventsEnabled) {
            log.addSuccess("commands.mobevent.eventIsTrueButEventsDisabled", name, event);
        } else {
            log.addSuccess(value ? "commands.mobevent.eventIsTrue" : "commands.mobevent.eventIsFalse", name, event);
        }
    }

    /**
     * 读取持久化的 mobevents 复合标签；内置 provider 之外返回 null，由调用方退回内存态。
     * <p>
     * Reads the persisted {@code mobevents} compound; null for other providers, so the caller falls back.
     */
    private static CompoundTag eventsOf(LevelProvider provider) throws IOException {
        if (provider instanceof LevelDBProvider levelDBProvider) {
            byte[] data = levelDBProvider.readWorldKey(MOB_EVENTS_KEY);
            return data == null ? new CompoundTag() : NBTIO.read(data, ByteOrder.LITTLE_ENDIAN);
        }
        if (provider instanceof BaseLevelProvider baseLevelProvider) {
            CompoundTag levelData = baseLevelProvider.getLevelData();
            return levelData.containsCompound(MOB_EVENTS_TAG) ? levelData.getCompound(MOB_EVENTS_TAG) : new CompoundTag();
        }
        return null;
    }

    /**
     * 写回 mobevents 复合标签：LevelDB 直接写世界级键，Anvil 写 level.dat。整体写回读到的标签，
     * 因此原版写入的未知事件键不会被丢弃。
     * <p>
     * Writes the {@code mobevents} compound: the LevelDB world key for LevelDB worlds, level.dat for Anvil.
     * The whole read compound is written back, so unknown event keys written by vanilla survive.
     */
    private static void saveEvents(LevelProvider provider, CompoundTag events) throws IOException {
        if (provider instanceof LevelDBProvider levelDBProvider) {
            levelDBProvider.writeWorldKey(MOB_EVENTS_KEY, NBTIO.write(events, ByteOrder.LITTLE_ENDIAN));
        } else if (provider instanceof BaseLevelProvider baseLevelProvider) {
            baseLevelProvider.getLevelData().putCompound(MOB_EVENTS_TAG, events);
            provider.saveLevelData();
        }
    }

    private static void fillVanillaDefaults(CompoundTag events) {
        events.putBooleanIfAbsent(EVENTS_ENABLED, true);
        for (String event : EVENT_NAMES.keySet()) {
            events.putBooleanIfAbsent(event, true);
        }
    }
}
