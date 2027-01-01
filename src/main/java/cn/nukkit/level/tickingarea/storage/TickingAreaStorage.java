
package cn.nukkit.level.tickingarea.storage;

import cn.nukkit.level.Level;
import cn.nukkit.level.tickingarea.TickingArea;
import org.jetbrains.annotations.NotNull;

import java.util.Map;

/**
 * @author PowerNukkitX Project Team
 */
public interface TickingAreaStorage {
    /** 同名世界可能位于不同目录。<p>Worlds with the same name can have different directories. */
    default boolean supportsLevel(Level level) {
        return true;
    }

    void addTickingArea(TickingArea area);

    default void addTickingArea(@NotNull TickingArea... areas) {
        for (var area : areas) {
            addTickingArea(area);
        }
    }

    Map<String, TickingArea> readTickingArea();

    /** @throws AmbiguousNameException 多个世界拥有该名称 / Multiple worlds own this name. */
    void removeTickingArea(String name);

    final class AmbiguousNameException extends IllegalStateException {
        public AmbiguousNameException(String name) {
            super("Multiple worlds contain a ticking area named " + name);
        }
    }

    void removeAllTickingArea();

    /** 包括超限停用的区域。<p>Includes areas disabled by the limit. */
    default boolean isEmpty() {
        return readTickingArea().isEmpty();
    }

    boolean containTickingArea(String name);
}
