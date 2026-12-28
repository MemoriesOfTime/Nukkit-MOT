package cn.nukkit.command.utils;

import cn.nukkit.Player;
import cn.nukkit.Server;
import cn.nukkit.command.CommandSender;
import cn.nukkit.command.selector.EntitySelectorAPI;
import cn.nukkit.entity.Entity;
import cn.nukkit.scoreboard.scorer.EntityScorer;
import cn.nukkit.scoreboard.scorer.FakeScorer;
import cn.nukkit.scoreboard.scorer.IScorer;
import cn.nukkit.scoreboard.scorer.PlayerScorer;
import com.google.gson.Gson;
import com.google.gson.annotations.SerializedName;
import lombok.Getter;
import lombok.Setter;
import lombok.SneakyThrows;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;

/**
 * @author PowerNukkitX Project Team
 */
@Getter
public class RawText {

    private static final Gson gson = new Gson();
    private Component base = null;

    private RawText(Component base){
        this.base = base;
    }

    public static RawText fromRawText(String rawText){
        Component base = gson.fromJson(rawText,Component.class);
        return new RawText(base);
    }

    public void preParse(CommandSender sender) {
        base = resolve(base, sender, score -> preParseScore(score, sender));
    }

    /**
     * 选择器相对于执行者解析，通配符分数则取决于每个接收者。
     * <p>
     * Selectors use the executor, but wildcard scores belong to the recipient.
     */
    public Function<Player, RawText> prepareForPlayers(CommandSender sender) {
        var shared = new RawText(resolve(base, sender, UnaryOperator.identity()));
        if (!hasWildcardScore(shared.base)) return player -> shared;
        return player -> new RawText(resolve(shared.base, player, wildcard -> {
            var score = preParseScore(wildcard, player);
            return score != null ? score : wildcard;
        }));
    }

    private static boolean hasWildcardScore(Component component) {
        if (component == null) return false;
        if (component.component_translate_with instanceof Component arguments) return hasWildcardScore(arguments);
        if (component.component_rawtext != null) {
            return component.component_rawtext.stream().anyMatch(RawText::hasWildcardScore);
        }
        return component.component_score != null && "*".equals(component.component_score.name);
    }

    private static Component resolve(Component component, CommandSender sender, UnaryOperator<Component> resolveWildcard) {
        if (component == null) return null;
        var type = component.getType();
        if (type == Component.ComponentType.SELECTOR) {
            return preParseSelector(component, sender);
        }
        if (type == Component.ComponentType.SCORE) {
            return "*".equals(component.component_score.name)
                    ? resolveWildcard.apply(component) : preParseScore(component, sender);
        }
        if (type == Component.ComponentType.RAWTEXT) {
            var result = new Component();
            result.component_rawtext = new ArrayList<>(component.component_rawtext.size());
            for (Component child : component.component_rawtext) {
                var resolved = resolve(child, sender, resolveWildcard);
                if (resolved != null) result.component_rawtext.add(resolved);
            }
            return result;
        }
        if (type != Component.ComponentType.TRANSLATE_WITH) return component;
        Object with = component.component_translate_with;
        if (with instanceof Map<?, ?>) with = gson.fromJson(gson.toJsonTree(with), Component.class);
        if (with instanceof Component arguments) {
            var result = new Component();
            result.component_translate = component.component_translate;
            result.component_translate_with = resolve(arguments, sender, resolveWildcard);
            return result;
        }
        return component;
    }

    @SneakyThrows
    private static Component preParseScore(Component component, CommandSender sender){
        var scoreboard = Server.getInstance().getScoreboardManager().getScoreboard(component.component_score.objective);
        if (scoreboard == null)
            return null;
        String name_str = component.component_score.name;
        IScorer scorer = null;
        Integer value = component.component_score.value;

        if (name_str.equals("*")) {
            if (!sender.isEntity())
                return null;
            scorer = sender.isPlayer() ? new PlayerScorer(sender.asPlayer()) : new EntityScorer(sender.asEntity());
        } else if (EntitySelectorAPI.getAPI().checkValid(name_str)) {
            List<IScorer> scorers = EntitySelectorAPI.getAPI().matchEntities(sender, name_str).stream().map(t -> t instanceof Player ? new PlayerScorer((Player) t) : new EntityScorer(t)).toList();
            if (scorers.isEmpty())
                return null;
            scorer = scorers.get(0);
        } else if (Server.getInstance().getPlayer(name_str) != null) {
            scorer = new PlayerScorer(Server.getInstance().getPlayer(name_str));
        } else {
            scorer = new FakeScorer(name_str);
        }

        if(scorer == null)
            return null;
        if (value == null) {
            var line = scoreboard.getLine(scorer);
            if (line == null) return null;
            value = line.getScore();
        }
        Component newComponent = new Component();
        newComponent.setComponent_text(String.valueOf(value));
        return newComponent;
    }

    private static Component preParseSelector(Component component,CommandSender sender){
        List<Entity> entities;
        try {
            entities = EntitySelectorAPI.getAPI().matchEntities(sender, component.component_selector);
        }catch (Exception e){
            return null;
        }
        if (entities.isEmpty())
            return null;
        String entities_str = entities.stream().map(Entity::getName).collect(Collectors.joining(", "));
        Component newComponent = new Component();
        newComponent.setComponent_text(entities_str);
        return newComponent;
    }

    public String toRawText(){
        return gson.toJson(base);
    }

    @Getter
    @Setter
    public static class Component {

        @SerializedName("text")
        private String component_text;

        @SerializedName("selector")
        private String component_selector;

        @SerializedName("translate")
        private String component_translate;

        @SerializedName("with")
        private Object component_translate_with;

        @SerializedName("score")
        private ScoreComponent component_score;

        @SerializedName("rawtext")
        private List<Component> component_rawtext;

        private static class ScoreComponent{
            @SerializedName("name")
            private String name;
            @SerializedName("objective")
            private String objective;
            @SerializedName("value")
            private Integer value;
        }

        public enum ComponentType {
            TEXT,
            SELECTOR,
            TRANSLATE,
            TRANSLATE_WITH,
            SCORE,
            RAWTEXT
        }

        public ComponentType getType(){
            if(component_text != null){
                return ComponentType.TEXT;
            }
            if(component_selector != null){
                return ComponentType.SELECTOR;
            }
            if(component_translate != null){
                if(component_translate_with != null){
                    return ComponentType.TRANSLATE_WITH;
                }
                return ComponentType.TRANSLATE;
            }
            if(component_score != null){
                if (component_score.name != null && component_score.objective != null) {
                    return ComponentType.SCORE;
                }
            }
            if(component_rawtext != null){
                return ComponentType.RAWTEXT;
            }
            return null;
        }
    }

    @Override
    public String toString() {
        return gson.toJson(this.base);
    }
}