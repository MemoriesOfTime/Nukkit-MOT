package cn.nukkit.command.defaults;

import cn.nukkit.command.CommandSender;
import cn.nukkit.command.data.CommandEnum;
import cn.nukkit.command.data.CommandParamType;
import cn.nukkit.command.data.CommandParameter;
import cn.nukkit.command.tree.ParamList;
import cn.nukkit.command.utils.CommandLogger;
import cn.nukkit.level.Level;
import cn.nukkit.level.Position;
import cn.nukkit.level.structure.*;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.nbt.tag.CompoundTag;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 原版 /structure：把世界区域保存成模板，或把模板加载回世界；模板存为 {@code structures/} 下的 .mcstructure 文件。
 * <p>
 * Vanilla /structure: captures a world region into a template and loads templates back into the world;
 * MOT keeps templates as .mcstructure files under {@code structures/} instead of the level database.
 */
public class StructureCommand extends VanillaCommand {

    private static final String DEFAULT_NAMESPACE = "mystructure:";
    private static final String[] ROTATIONS = {"0_degrees", "90_degrees", "180_degrees", "270_degrees"};
    private static final String[] MIRRORS = {"none", "x", "z", "xz"};
    private static final String[] ANIMATION_MODES = {"block_by_block", "layer_by_layer"};

    public StructureCommand(String name) {
        super(name, "commands.structure.description", "commands.structure.usage");
        this.setPermission("nukkit.command.structure");
        this.commandParameters.clear();
        this.commandParameters.put("save-basic", new CommandParameter[]{
                CommandParameter.newEnum("save", new String[]{"save"}),
                CommandParameter.newType("name", CommandParamType.STRING),
                CommandParameter.newType("from", CommandParamType.BLOCK_POSITION),
                CommandParameter.newType("to", CommandParamType.BLOCK_POSITION),
                CommandParameter.newEnum("saveMode", true, new String[]{"memory", "disk"})
        });
        this.commandParameters.put("save-full", new CommandParameter[]{
                CommandParameter.newEnum("save", new String[]{"save"}),
                CommandParameter.newType("name", CommandParamType.STRING),
                CommandParameter.newType("from", CommandParamType.BLOCK_POSITION),
                CommandParameter.newType("to", CommandParamType.BLOCK_POSITION),
                CommandParameter.newEnum("includeEntities", true, CommandEnum.ENUM_BOOLEAN),
                CommandParameter.newEnum("saveMode", true, new String[]{"memory", "disk"}),
                CommandParameter.newEnum("includeBlocks", true, CommandEnum.ENUM_BOOLEAN)
        });
        this.commandParameters.put("load", new CommandParameter[]{
                CommandParameter.newEnum("load", new String[]{"load"}),
                CommandParameter.newType("name", CommandParamType.STRING),
                CommandParameter.newType("to", CommandParamType.BLOCK_POSITION),
                CommandParameter.newEnum("rotation", true, ROTATIONS),
                CommandParameter.newEnum("mirror", true, MIRRORS),
                CommandParameter.newEnum("includeEntities", true, CommandEnum.ENUM_BOOLEAN),
                CommandParameter.newEnum("includeBlocks", true, CommandEnum.ENUM_BOOLEAN),
                CommandParameter.newEnum("waterlogged", true, CommandEnum.ENUM_BOOLEAN),
                CommandParameter.newType("integrity", true, CommandParamType.FLOAT),
                CommandParameter.newType("seed", true, CommandParamType.STRING)
        });
        this.commandParameters.put("load-animated", new CommandParameter[]{
                CommandParameter.newEnum("load", new String[]{"load"}),
                CommandParameter.newType("name", CommandParamType.STRING),
                CommandParameter.newType("to", CommandParamType.BLOCK_POSITION),
                CommandParameter.newEnum("rotation", true, ROTATIONS),
                CommandParameter.newEnum("mirror", true, MIRRORS),
                CommandParameter.newEnum("animationMode", true, ANIMATION_MODES),
                CommandParameter.newType("animationSeconds", true, CommandParamType.FLOAT),
                CommandParameter.newEnum("includeEntities", true, CommandEnum.ENUM_BOOLEAN),
                CommandParameter.newEnum("includeBlocks", true, CommandEnum.ENUM_BOOLEAN),
                CommandParameter.newEnum("waterlogged", true, CommandEnum.ENUM_BOOLEAN),
                CommandParameter.newType("integrity", true, CommandParamType.FLOAT),
                CommandParameter.newType("seed", true, CommandParamType.STRING)
        });
        this.commandParameters.put("delete", new CommandParameter[]{
                CommandParameter.newEnum("delete", new String[]{"delete"}),
                CommandParameter.newType("name", CommandParamType.STRING)
        });
        this.enableParamTree();
    }

    @Override
    public int execute(CommandSender sender, String commandLabel, Map.Entry<String, ParamList> result, CommandLogger log) {
        Request request = new Request(sender, result, log);
        if (!StructureAPI.isValidName(request.name())) {
            log.addError("commands.structure.invalid.name").output();
            return 0;
        }
        return switch (request.key()) {
            case "save-basic", "save-full" -> this.save(request);
            case "load", "load-animated" -> this.load(request);
            case "delete" -> this.delete(request);
            default -> 0;
        };
    }

    private int save(Request request) {
        ParamList list = request.list();
        boolean full = "save-full".equals(request.key());
        boolean includeEntities = !full || flag(list, 4, true);
        boolean includeBlocks = !full || flag(list, 6, true);
        if (!includeEntities && !includeBlocks) {
            request.log().addError("commands.structure.empty.save").output();
            return 0;
        }
        int[] bounds = bounds(list.getResult(2), list.getResult(3));
        int[] size = checkedSize(request.log(), bounds);
        if (size == null) {
            return 0;
        }
        if (!accessible(request.level(), bounds, request.log())) {
            return 0;
        }
        Structure template = StructureCapture.capture(request.level(),
                new StructureBox(new BlockVector3(bounds[0], bounds[1], bounds[2]),
                        new BlockVector3(size[0], size[1], size[2])), includeEntities);
        if (!includeBlocks) {
            template = withoutBlocks(template);
        }
        return store(request, template, list.getResult(full ? 5 : 4, "memory"));
    }

    private static int store(Request request, Structure template, String saveMode) {
        String name = request.name();
        if ("disk".equals(saveMode)) {
            if (!StructureAPI.save(template, name)) {
                request.log().addError("commands.structure.error").output();
                return 0;
            }
        } else {
            StructureAPI.saveMemory(template, name);
        }
        request.log().addSuccess("commands.structure.save.success", name).output();
        return 1;
    }

    private int load(Request request) {
        Structure template = StructureAPI.load(request.name());
        if (template == null) {
            request.log().addError("commands.structure.notFound", request.name()).output();
            return 0;
        }
        StructurePlacementOptions options = placementOptions(request, template);
        if (options == null) {
            return 0;
        }
        try {
            if (!loadDestinationChunks(request.level(), template, options)) {
                request.log().addError("commands.structure.error").output();
                return 0;
            }
        } catch (IllegalStateException e) {
            request.log().addError("commands.structure.error").output();
            return 0;
        }
        StructurePlacement.place(template, request.level(), options);
        request.log().addSuccess("commands.structure.load.success", request.name()).output();
        return 1;
    }

    private int delete(Request request) {
        if (!StructureAPI.exists(request.name())) {
            request.log().addError("commands.structure.notFound", request.name()).output();
            return 0;
        }
        if (!StructureAPI.delete(request.name())) {
            request.log().addError("commands.structure.error").output();
            return 0;
        }
        request.log().addSuccess("commands.structure.delete.success", request.name()).output();
        return 1;
    }

    /**
     * 放置前同步加载目标区域区块：纯实体、全结构空位或完整度为 0 的模板不写方块，不会由 setBlock 被动生成，
     * 区块缺失会静默丢实体。放置本就必须在主线程，因此阻塞可以接受。
     * <p>
     * Loads the destination chunks synchronously: entity-only, all-void or zero-integrity templates write no
     * block and never trigger loading, and a missing chunk silently drops entities. Placement runs on the
     * main thread anyway, so the block is acceptable.
     */
    private static boolean loadDestinationChunks(Level level, Structure template, StructurePlacementOptions options) {
        boolean rotated = options.rotation == 1 || options.rotation == 3;
        int widthX = rotated ? template.getSizeZ() : template.getSizeX();
        int widthZ = rotated ? template.getSizeX() : template.getSizeZ();
        int lastChunkX = (options.position.x + widthX - 1) >> 4;
        int lastChunkZ = (options.position.z + widthZ - 1) >> 4;
        boolean writesBlocks = writesBlocks(template, options);
        for (int chunkX = options.position.x >> 4; chunkX <= lastChunkX; chunkX++) {
            for (int chunkZ = options.position.z >> 4; chunkZ <= lastChunkZ; chunkZ++) {
                if (!level.loadChunk(chunkX, chunkZ, !writesBlocks)) return false;
                if (writesBlocks && !isChunkReady(level, chunkX, chunkZ)) return false;
            }
        }
        return true;
    }

    private static boolean writesBlocks(Structure template, StructurePlacementOptions options) {
        if (options.ignoringBlocks || options.integrity <= 0) return false;
        for (int i = 0; i < template.getVolume(); i++) {
            if (template.getBlockIndex(0, i) != Structure.VOID) return true;
        }
        return false;
    }

    /**
     * 组装放置选项并做全部前置校验，失败时输出报文并返回 {@code null}。
     * <p>
     * Builds the placement options and runs the pre-checks; returns null after reporting a failure.
     */
    private static StructurePlacementOptions placementOptions(Request request, Structure template) {
        ParamList list = request.list();
        CommandLogger log = request.log();
        boolean animated = "load-animated".equals(request.key());
        int offset = animated ? 2 : 0;
        boolean includeEntities = flag(list, 5 + offset, true);
        boolean includeBlocks = flag(list, 6 + offset, true);
        if (!includeEntities && !includeBlocks) {
            log.addError("commands.structure.empty.load").output();
            return null;
        }
        float integrity = list.getResult(8 + offset, 100f);
        if (integrity < 0f || integrity > 100f) {
            log.addError("commands.structure.invalid.integrity").output();
            return null;
        }
        StructurePlacementOptions options = new StructurePlacementOptions(blockPosition(list.getResult(2)));
        options.rotation = rotation(list);
        options.mirror = mirror(list);
        options.integrity = integrity;
        options.integritySeed = seed(list.<String>getResult(9 + offset, null));
        options.includeEntities = includeEntities;
        options.ignoringBlocks = !includeBlocks;
        options.waterlogged = flag(list, 7 + offset, false);
        if (animated && !applyAnimation(list, options, log)) {
            return null;
        }
        return fitsWorld(request, options.position.y, template.getSizeY()) ? options : null;
    }

    private static boolean applyAnimation(ParamList list, StructurePlacementOptions options, CommandLogger log) {
        if (list.hasResult(5)) {
            options.animationMode = ANIMATION_MODES[1].equals(list.<String>getResult(5)) ? 1 : 2;
        }
        options.animationSeconds = list.getResult(6, 0f);
        if (options.animationSeconds < 0f) {
            log.addError("commands.structure.invalid.animationTime").output();
            return false;
        }
        return true;
    }

    /**
     * 目标区域必须整块落在世界高度内；越界报文给出的是仍能放下的 Y 值（原版格式）。
     * <p>
     * The destination must lie inside the world height; the messages carry a Y that would fit, like vanilla.
     */
    private static boolean fitsWorld(Request request, int y, int sizeY) {
        Level level = request.level();
        if (y + sizeY - 1 > level.getMaxBlockY()) {
            request.log().addError("commands.structure.y.tooHigh",
                    String.valueOf(level.getMaxBlockY() - sizeY + 1)).output();
            return false;
        }
        if (y < level.getMinBlockY()) {
            request.log().addError("commands.structure.y.tooLow", String.valueOf(level.getMinBlockY() - 1)).output();
            return false;
        }
        return true;
    }

    /**
     * 区块生成完成前抓取会把临时空气写入模板。
     * <p>
     * Capturing before population completes would save temporary air into the template.
     */
    private static boolean accessible(Level level, int[] bounds, CommandLogger log) {
        if (bounds[1] < level.getMinBlockY() || bounds[4] > level.getMaxBlockY()) {
            log.addOutOfWorld().output();
            return false;
        }
        for (int chunkX = bounds[0] >> 4; chunkX <= bounds[3] >> 4; chunkX++) {
            for (int chunkZ = bounds[2] >> 4; chunkZ <= bounds[5] >> 4; chunkZ++) {
                if (!isChunkReady(level, chunkX, chunkZ)) {
                    log.addOutOfWorld().output();
                    return false;
                }
            }
        }
        return true;
    }

    /**
     * 逐轴校验 64x384x64 上限；用 long 计算，极端坐标相减不会溢出后绕过校验。
     * <p>
     * Validates the per-axis 64x384x64 limits; long arithmetic keeps extreme coordinates from overflowing.
     */
    private static int[] checkedSize(CommandLogger log, int[] bounds) {
        long sizeX = (long) bounds[3] - bounds[0] + 1;
        long sizeY = (long) bounds[4] - bounds[1] + 1;
        long sizeZ = (long) bounds[5] - bounds[2] + 1;
        if (sizeX <= StructureIO.MAX_SIZE_X && sizeY <= StructureIO.MAX_SIZE_Y && sizeZ <= StructureIO.MAX_SIZE_Z) {
            return new int[]{(int) sizeX, (int) sizeY, (int) sizeZ};
        }
        log.addError("commands.structure.size.tooBig",
                String.valueOf(StructureIO.MAX_SIZE_X), String.valueOf(StructureIO.MAX_SIZE_Y),
                String.valueOf(StructureIO.MAX_SIZE_Z),
                String.valueOf(sizeX), String.valueOf(sizeY), String.valueOf(sizeZ)).output();
        return null;
    }

    private static int[] bounds(Position from, Position to) {
        return new int[]{
                Math.min(from.getFloorX(), to.getFloorX()), Math.min(from.getFloorY(), to.getFloorY()),
                Math.min(from.getFloorZ(), to.getFloorZ()), Math.max(from.getFloorX(), to.getFloorX()),
                Math.max(from.getFloorY(), to.getFloorY()), Math.max(from.getFloorZ(), to.getFloorZ())};
    }

    /**
     * includeBlocks=false 的模板：方块层全为结构空位，加载时不动任何方块（而不是清空区域）。
     * <p>
     * Template for includeBlocks=false: both layers are structure voids, so loading changes no block
     * instead of clearing the area.
     */
    private static Structure withoutBlocks(Structure source) {
        int[] voids = new int[source.getVolume()];
        Arrays.fill(voids, Structure.VOID);
        List<CompoundTag> palette = source.getPalette();
        int[] legacyIds = new int[palette.size()];
        for (int i = 0; i < legacyIds.length; i++) {
            legacyIds[i] = source.getLegacyId(i);
        }
        return new Structure(source.getSizeX(), source.getSizeY(), source.getSizeZ(), palette, legacyIds,
                voids, voids, Map.of(), source.getEntities(), source.getOrigin());
    }

    private static String normalizeName(String name) {
        return name.indexOf(':') < 0 ? DEFAULT_NAMESPACE + name : name;
    }

    /**
     * 种子：能解析为整数就用数值，否则用字符串哈希（原版算法未公开）。
     * <p>
     * Seed: the integer when parseable, otherwise the string hash (vanilla's algorithm is not public).
     */
    private static int seed(String seed) {
        if (seed == null) {
            return ThreadLocalRandom.current().nextInt();
        }
        try {
            return Integer.parseInt(seed);
        } catch (NumberFormatException e) {
            return seed.hashCode();
        }
    }

    private static int rotation(ParamList list) {
        return list.hasResult(3) ? List.of(ROTATIONS).indexOf(list.<String>getResult(3)) : 0;
    }

    private static int mirror(ParamList list) {
        return list.hasResult(4) ? List.of(MIRRORS).indexOf(list.<String>getResult(4)) : 0;
    }

    private static BlockVector3 blockPosition(Position position) {
        return new BlockVector3(position.getFloorX(), position.getFloorY(), position.getFloorZ());
    }

    private static boolean flag(ParamList list, int index, boolean fallback) {
        return list.hasResult(index) ? list.<Boolean>getResult(index) : fallback;
    }

    private record Request(CommandSender sender, Map.Entry<String, ParamList> result, CommandLogger log) {

        private ParamList list() {
            return this.result.getValue();
        }

        private String key() {
            return this.result.getKey();
        }

        private Level level() {
            return this.sender.getPosition().getLevel();
        }

        private String name() {
            return normalizeName(this.list().getResult(1));
        }
    }
}
