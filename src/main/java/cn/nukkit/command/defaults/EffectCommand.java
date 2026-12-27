
package cn.nukkit.command.defaults;

import cn.nukkit.command.CommandSender;
import cn.nukkit.command.data.CommandEnum;
import cn.nukkit.command.data.CommandParamType;
import cn.nukkit.command.data.CommandParameter;
import cn.nukkit.command.tree.ParamList;
import cn.nukkit.command.utils.CommandLogger;
import cn.nukkit.entity.Entity;
import cn.nukkit.entity.item.EntityItem;
import cn.nukkit.event.entity.EntityPotionEffectEvent;
import cn.nukkit.potion.Effect;
import cn.nukkit.potion.InstantEffect;

import java.util.List;
import java.util.Map;

/**
 * @author Snake1999 and Pub4Game
 * @since 2016/1/23
 */
public class EffectCommand extends VanillaCommand {
    // Bounds taken from vanilla /effect: 1,000,000s duration cap (introduced in BE 1.16.200), amplifier 0-255.
    // Out-of-range values are rejected like Java Edition does; vanilla Bedrock clamps duration to the cap instead.
    // Duration stays overflow-safe: 1000000s * 20 ticks < Integer.MAX_VALUE.
    public static final int MAX_DURATION_SECONDS = 1_000_000;
    public static final int MAX_AMPLIFIER = 255;

    public EffectCommand(String name) {
        super(name, "commands.effect.description", "nukkit.command.effect.usage");
        this.setPermission("nukkit.command.effect");
        this.commandParameters.clear();
        this.commandParameters.put("default", new CommandParameter[]{
                CommandParameter.newType("player", CommandParamType.TARGET),
                CommandParameter.newEnum("effect", CommandEnum.ENUM_EFFECT),
                CommandParameter.newType("seconds", true, CommandParamType.INT),
                CommandParameter.newType("amplifier", true, CommandParamType.INT),
                CommandParameter.newEnum("hideParticle", true, CommandEnum.ENUM_BOOLEAN)
        });
        this.commandParameters.put("infinite", new CommandParameter[]{
                CommandParameter.newType("player", CommandParamType.TARGET),
                CommandParameter.newEnum("effect", CommandEnum.ENUM_EFFECT),
                CommandParameter.newEnum("duration", new CommandEnum("EffectInfinite", "infinite")),
                CommandParameter.newType("amplifier", true, CommandParamType.INT),
                CommandParameter.newEnum("hideParticle", true, CommandEnum.ENUM_BOOLEAN)
        });
        this.commandParameters.put("default-number-effect", new CommandParameter[]{
                CommandParameter.newType("player", CommandParamType.TARGET),
                CommandParameter.newType("effect", CommandParamType.INT),
                CommandParameter.newType("seconds", true, CommandParamType.INT),
                CommandParameter.newType("amplifier", true, CommandParamType.INT),
                CommandParameter.newEnum("hideParticle", true, CommandEnum.ENUM_BOOLEAN)
        });
        this.commandParameters.put("clear", new CommandParameter[]{
                CommandParameter.newType("player", CommandParamType.TARGET),
                CommandParameter.newEnum("clear", new CommandEnum("ClearEffects", "clear")),
                CommandParameter.newEnum("effect", true, CommandEnum.ENUM_EFFECT)
        });
        this.enableParamTree();
    }

    @Override
    public int execute(CommandSender sender, String commandLabel, Map.Entry<String, ParamList> result, CommandLogger log) {
        var list = result.getValue();
        List<Entity> entities = list.getResult(0);
        entities = entities.stream().filter(e -> !(e instanceof EntityItem)).toList();
        if (entities.isEmpty()) {
            log.addNoTargetMatch().output();
            return 0;
        }
        boolean clear = result.getKey().equals("clear");
        if (clear && !list.hasResult(2)) {
            int success = 0;
            for (Entity entity : entities) {
                if (entity.getEffects().isEmpty()) {
                    log.addError("commands.effect.failure.notActive.all", entity.getName());
                    continue;
                }
                for (Effect effect : entity.getEffects().values()) {
                    entity.removeEffect(effect.getId(), EntityPotionEffectEvent.Cause.COMMAND);
                }
                success++;
                log.addSuccess("commands.effect.success.removed.all", entity.getName());
            }
            log.successCount(success).output();
            return success;
        }

        Object key = list.getResult(clear ? 2 : 1);
        Effect effect = key instanceof Integer id ? Effect.getEffect(id) : Effect.getEffectByName((String) key);
        if (effect == null) {
            log.addError("commands.effect.notFound", String.valueOf(key)).output();
            return 0;
        }
        if (!clear && !configureEffect(effect, list, log)) return 0;

        if (clear || effect.getDuration() == 0) {
            int success = 0;
            for (Entity entity : entities) {
                if (!entity.hasEffect(effect.getId())) {
                    log.addError("commands.effect.failure.notActive", effect.getName(), entity.getName());
                    continue;
                }
                entity.removeEffect(effect.getId(), EntityPotionEffectEvent.Cause.COMMAND);
                log.addSuccess("commands.effect.success.removed", effect.getName(), entity.getName());
                success++;
            }
            log.successCount(success).output();
            return success;
        }

        for (Entity entity : entities) {
            entity.addEffect(effect.clone(), EntityPotionEffectEvent.Cause.COMMAND);
            String amplifier = String.valueOf(effect.getAmplifier());
            if (effect.isInfinite()) {
                log.addSuccess("%commands.effect.success.infinite", effect.getName(), amplifier, entity.getName()).output(true);
            } else {
                log.addSuccess("%commands.effect.success", effect.getName(), amplifier, entity.getName(),
                        String.valueOf(effect.getDuration() / 20)).output(true);
            }
        }
        return entities.size();
    }

    private static boolean configureEffect(Effect effect, ParamList list, CommandLogger log) {
        if (!list.hasResult(2)) {
            effect.setDuration(effect instanceof InstantEffect ? 1 : 300);
        } else if ("infinite".equals(list.getResult(2))) {
            effect.setDuration(-1);
        } else {
            int seconds = list.getResult(2);
            if (!isSafeDurationSeconds(seconds)) {
                if (seconds < 0) {
                    log.addNumTooSmall(2, 0).output();
                } else {
                    log.addError("commands.generic.double.tooBig", String.valueOf(seconds), String.valueOf(MAX_DURATION_SECONDS)).output();
                }
                return false;
            }
            effect.setDuration(effect instanceof InstantEffect ? seconds : seconds * 20);
        }

        int amplifier = list.getResult(3, 0);
        if (!isSafeAmplifier(amplifier)) {
            if (amplifier < 0) {
                log.addNumTooSmall(3, 0).output();
            } else {
                log.addError("commands.generic.double.tooBig", String.valueOf(amplifier), String.valueOf(MAX_AMPLIFIER)).output();
            }
            return false;
        }
        effect.setAmplifier(amplifier);
        if (list.hasResult(4)) effect.setVisible(!list.<Boolean>getResult(4));
        return true;
    }

    static boolean isSafeDurationSeconds(int durationSeconds) {
        return durationSeconds >= 0 && durationSeconds <= MAX_DURATION_SECONDS;
    }

    static boolean isSafeAmplifier(int amplifier) {
        return amplifier >= 0 && amplifier <= MAX_AMPLIFIER;
    }
}
