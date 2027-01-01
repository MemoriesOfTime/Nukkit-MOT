package cn.nukkit.command.defaults;

import cn.nukkit.Server;
import cn.nukkit.command.CommandSender;
import cn.nukkit.command.data.CommandParamType;
import cn.nukkit.command.data.CommandParameter;
import cn.nukkit.command.tree.ParamList;
import cn.nukkit.command.utils.CommandLogger;
import cn.nukkit.level.Level;
import cn.nukkit.level.Position;
import cn.nukkit.level.tickingarea.TickingArea;
import cn.nukkit.level.tickingarea.manager.TickingAreaManager;
import cn.nukkit.level.tickingarea.storage.TickingAreaStorage;
import cn.nukkit.utils.TextFormat;

import java.io.UncheckedIOException;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * @author PowerNukkitX Project Team
 */
public class TickingAreaCommand extends VanillaCommand {
    private static final int MAX_CIRCLE_RADIUS = 4;

    public TickingAreaCommand(String name) {
        super(name, "commands.tickingarea.description");
        this.setPermission("nukkit.command.tickingarea");
        this.commandParameters.clear();
        this.commandParameters.put("add-pos", new CommandParameter[]{
                CommandParameter.newEnum("add", new String[]{"add"}),
                CommandParameter.newType("from", CommandParamType.POSITION),
                CommandParameter.newType("to", CommandParamType.POSITION),
                CommandParameter.newType("name", true, CommandParamType.STRING)
        });
        this.commandParameters.put("add-circle", new CommandParameter[]{
                CommandParameter.newEnum("add", new String[]{"add"}),
                CommandParameter.newEnum("circle", new String[]{"circle"}),
                CommandParameter.newType("center", CommandParamType.POSITION),
                CommandParameter.newType("radius", CommandParamType.INT),
                CommandParameter.newType("name", true, CommandParamType.STRING)
        });
        this.commandParameters.put("remove-pos", new CommandParameter[]{
                CommandParameter.newEnum("remove", new String[]{"remove"}),
                CommandParameter.newType("position", CommandParamType.POSITION)
        });
        this.commandParameters.put("remove-name", new CommandParameter[]{
                CommandParameter.newEnum("remove", new String[]{"remove"}),
                CommandParameter.newType("name", CommandParamType.STRING)
        });
        this.commandParameters.put("remove-all", new CommandParameter[]{
                CommandParameter.newEnum("remove-all", new String[]{"remove-all"})
        });
        this.commandParameters.put("list", new CommandParameter[]{
                CommandParameter.newEnum("list", new String[]{"list"}),
                CommandParameter.newEnum("all-dimensions", true, new String[]{"all-dimensions"})
        });
        this.enableParamTree();
    }

    private int addRectangle(TickingAreaManager manager, ParamList list, CommandLogger log) {
        Position from = list.getResult(1);
        Position to = list.getResult(2);
        int minX = Math.min(from.getChunkX(), to.getChunkX());
        int minZ = Math.min(from.getChunkZ(), to.getChunkZ());
        int maxX = Math.max(from.getChunkX(), to.getChunkX());
        int maxZ = Math.max(from.getChunkZ(), to.getChunkZ());
        long chunks = (maxX - minX + 1L) * (maxZ - minZ + 1L);
        if (chunks > TickingAreaManager.MAX_CHUNKS_PER_AREA) {
            log.addError("commands.tickingarea-add.chunkfailure", String.valueOf(TickingAreaManager.MAX_CHUNKS_PER_AREA)).output();
            return 0;
        }
        String name = list.getResult(3, "");
        if (manager.isNameInUse(name)) {
            log.addError("commands.tickingarea-add.conflictingname", name).output();
            return 0;
        }
        TickingArea area = new TickingArea(name, from.getLevelName());
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                area.addChunk(new TickingArea.ChunkPos(x, z));
            }
        }
        manager.addTickingArea(area);
        log.addSuccess("commands.tickingarea-add-bounds.success", (int) from.x + "," + (int) from.y + "," + (int) from.z,
                (int) to.x + "," + (int) to.y + "," + (int) to.z).output();
        return 1;
    }

    private int addCircle(TickingAreaManager manager, ParamList list, CommandLogger log) {
        Position center = list.getResult(2);
        int radius = list.getResult(3);
        if (radius < 0) {
            log.addError("commands.generic.num.tooSmall", String.valueOf(radius), "0").output();
            return 0;
        }
        if (radius > MAX_CIRCLE_RADIUS) {
            log.addError("commands.tickingarea-add.radiusfailure", String.valueOf(MAX_CIRCLE_RADIUS)).output();
            return 0;
        }
        String name = list.getResult(4, "");
        if (manager.isNameInUse(name)) {
            log.addError("commands.tickingarea-add.conflictingname", name).output();
            return 0;
        }
        TickingArea area = new TickingArea(name, center.getLevelName());
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                if (dx * dx + dz * dz <= radius * radius) {
                    area.addChunk(new TickingArea.ChunkPos(center.getChunkX() + dx, center.getChunkZ() + dz));
                }
            }
        }
        manager.addTickingArea(area);
        log.addSuccess("commands.tickingarea-add-circle.success", (int) center.x + "," + (int) center.y + "," + (int) center.z,
                String.valueOf(radius)).output();
        return 1;
    }

    @Override
    public int execute(CommandSender sender, String commandLabel, Map.Entry<String, ParamList> result, CommandLogger log) {
        var list = result.getValue();
        TickingAreaManager manager = Server.getInstance().getTickingAreaManager();
        Level level = sender.getPosition().getLevel();
        if (!manager.getStorage().supportsLevel(level)) {
            log.addError("commands.tickingarea.unsupportedWorld").output();
            return 0;
        }
        switch (result.getKey()) {
            case "add-pos", "add-circle" -> {
                if (!manager.canAddTickingArea(level.getName())) {
                    log.addError("commands.tickingarea-add.failure", String.valueOf(TickingAreaManager.MAX_AREAS_PER_LEVEL)).output();
                    return 0;
                }
                return result.getKey().equals("add-circle") ? addCircle(manager, list, log) : addRectangle(manager, list, log);
            }
            case "remove-pos" -> {
                Position pos = list.getResult(1);
                TickingArea area = manager.getTickingAreaByPos(pos);
                if (area == null) {
                    log.addError("commands.tickingarea-remove.failure", String.valueOf((int) pos.x), String.valueOf((int) pos.y), String.valueOf((int) pos.z)).output();
                    return 0;
                }
                manager.removeTickingArea(area.getName());
                log.addSuccess("commands.tickingarea-remove.success").output();
                return 1;
            }
            case "remove-name" -> {
                String name = list.getResult(1);
                if (!manager.isNameInUse(name)) {
                    log.addError("commands.tickingarea-remove.byname.failure", name).output();
                    return 0;
                }
                try {
                    manager.removeTickingArea(name);
                } catch (TickingAreaStorage.AmbiguousNameException e) {
                    log.addError("commands.tickingarea-remove.ambiguous", name).output();
                    return 0;
                }
                log.addSuccess("commands.tickingarea-remove.success").output();
                return 1;
            }
            case "remove-all" -> {
                if (manager.getAllTickingArea().isEmpty() && manager.getStorage().isEmpty()) {
                    log.addError("commands.tickingarea-list.failure.allDimensions").output();
                    return 0;
                }
                try {
                    manager.removeAllTickingArea();
                } catch (UncheckedIOException e) {
                    Server.getInstance().getLogger().error("Failed to remove all ticking areas", e);
                    log.addError("commands.tickingarea-remove_all.incomplete").output();
                    return 0;
                }
                log.addSuccess("commands.tickingarea-remove_all.success").output();
                return 1;
            }
            case "list" -> {
                var areas = manager.getAllTickingArea();
                boolean showAll = list.hasResult(1);
                if (!showAll) {
                    areas = areas.stream().filter(area -> area.getLevelName().equals(level.getName())).collect(Collectors.toSet());
                }
                return listAreas(areas, showAll, log);
            }
            default -> {
                return 0;
            }
        }
    }

    private int listAreas(Set<TickingArea> areas, boolean showAll, CommandLogger log) {
        if (areas.isEmpty()) {
            log.addError(showAll ? "commands.tickingarea-list.failure.allDimensions" : "commands.tickingarea-remove_all.failure").output();
            return 0;
        }
        String header = showAll ? "%commands.tickingarea-list.success.allDimensions" : "%commands.tickingarea-list.success.currentDimension";
        log.addSuccess(TextFormat.GREEN + header).output();
        for (TickingArea area : areas) {
            var bounds = area.minAndMaxChunkPos();
            var min = bounds.get(0);
            var max = bounds.get(1);
            log.addSuccess(" - " + area.getName() + ": " + min.x + " " + min.z + " %commands.tickingarea-list.to " + max.x + " " + max.z).output();
        }
        String maximum = showAll ? "∞" : String.valueOf(TickingAreaManager.MAX_AREAS_PER_LEVEL);
        log.addSuccess("commands.tickingarea.inuse", String.valueOf(areas.size()), maximum).output();
        return 1;
    }
}
