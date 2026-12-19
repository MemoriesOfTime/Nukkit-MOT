package cn.nukkit.level.generator.structure.data;

import cn.nukkit.block.Block;
import cn.nukkit.block.BlockID;
import cn.nukkit.blockentity.BlockEntity;
import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.generator.structure.StructureRotation;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.utils.Hash;

import java.util.Map;
import java.util.function.Consumer;

/**
 * 把 {@link JigsawTemplate} 写入 {@link ChunkManager}：旋转/镜像、完整度、结构空位与越界裁剪。
 * <p>
 * Writes a {@link JigsawTemplate} into a {@link ChunkManager} with rotation/mirror, integrity,
 * structure-void handling and out-of-bounds clipping. Only the chunk manager's own write path is
 * used, so no extra block updates are issued.
 * <p>
 * 整模板放置、jigsaw 逐件写入与末地城的分段写入共用这一个实现；差异通过
 * {@code skipAir}/{@code placeBlockEntities}/{@code clearPalette} 参数表达，避免复制粘贴后行为分叉。
 * <p>
 * Whole-template placement, jigsaw piece writing and end-city sections share this single
 * implementation; behaviour differences are expressed by the {@code skipAir}, {@code placeBlockEntities}
 * and {@code clearPalette} parameters instead of copy-pasted writers that drift apart.
 */
public final class JigsawTemplatePlacement {

    /**
     * 一次放置的固定参数（原点、旋转/镜像、完整度、方块实体钩子）。
     * <p>
     * Constant parameters of one placement: origin, rotation/mirror, integrity and the block entity hook.
     */
    record Placement(int originX, int originY, int originZ, int rotation, int mirror, float integrity,
                     Consumer<CompoundTag> blockActorProcessor) {
    }

    private JigsawTemplatePlacement() {
    }

    static int place(JigsawTemplate template, ChunkManager level, Placement placement) {
        return write(template, level, placement.originX(), placement.originY(), placement.originZ(),
                placement.rotation(), placement.mirror(), placement.integrity(), false, true, null,
                template.finalStates(), placement.blockActorProcessor());
    }

    /**
     * 写入一个模板并返回写入格数（含被清成空气的 jigsaw 格）。
     * <p>
     * Writes one template and returns the number of written cells (jigsaw cells cleared to air
     * included).
     *
     * @param rotation            顺时针 90° 次数 0..3 / clockwise quarter turns 0..3
     * @param mirror              镜像位 0..3（1=X，2=Z）/ mirror bits 0..3 (1 = X, 2 = Z)
     * @param integrity           保留百分比 0..100 / keep percentage 0..100
     * @param skipAir             是否跳过模板空气（不挖空内部）/ whether to skip template air
     * @param placeBlockEntities  是否创建模板方块实体 / whether to create template block entities
     * @param clearPalette        非空时，该调色板条目写空气（jigsaw 连接点清除）/ palette entries to clear to air
     * @param replacements        模板索引 → 连接点最终方块（{@code -1} 保留原方块）/ connector final states
     * @param blockActorProcessor 方块实体 NBT 改写钩子，可为 {@code null} / block entity NBT hook, may be null
     */
    public static int write(JigsawTemplate template, ChunkManager level, int originX, int originY, int originZ,
                            int rotation, int mirror, float integrity, boolean skipAir,
                            boolean placeBlockEntities, boolean[] clearPalette,
                            Map<Integer, Integer> replacements, Consumer<CompoundTag> blockActorProcessor) {
        int placed = writeBlocks(template, level, originX, originY, originZ, rotation, mirror, integrity,
                skipAir, clearPalette, replacements);
        if (placeBlockEntities) {
            writeBlockEntities(template, level, originX, originY, originZ, rotation, mirror, integrity,
                    skipAir, clearPalette, replacements, blockActorProcessor);
        }
        return placed;
    }

    private static int writeBlocks(JigsawTemplate template, ChunkManager level,
                                   int originX, int originY, int originZ, int rotation, int mirror,
                                   float integrity, boolean skipAir, boolean[] clearPalette,
                                   Map<Integer, Integer> replacements) {
        int rot = rotation & 3;
        int mir = mirror & 3;
        int sizeX = template.getSizeX();
        int sizeY = template.getSizeY();
        int sizeZ = template.getSizeZ();
        int minY = level.getMinBlockY();
        int maxY = level.getMaxBlockY();

        int placed = 0;
        int chunkX = Integer.MIN_VALUE;
        int chunkZ = Integer.MIN_VALUE;
        FullChunk chunk = null;
        int[] targetX = new int[sizeZ];
        int[] targetZ = new int[sizeZ];
        for (int x = 0; x < sizeX; x++) {
            for (int z = 0; z < sizeZ; z++) {
                long offset = StructureRotation.transform(x, z, sizeX, sizeZ, rot, mir);
                targetX[z] = originX + (int) (offset >> 32);
                targetZ[z] = originZ + (int) offset;
            }
            for (int y = 0; y < sizeY; y++) {
                int worldY = originY + y;
                if (worldY < minY || worldY > maxY) {
                    continue;
                }
                int row = template.index(x, y, 0);
                for (int z = 0; z < sizeZ; z++) {
                    int index = row + z;
                    int paletteIndex = template.getBlockIndex(0, index);
                    if (paletteIndex < 0 || !survives(integrity, index)) {
                        continue;
                    }
                    int cx = targetX[z] >> 4;
                    int cz = targetZ[z] >> 4;
                    if (cx != chunkX || cz != chunkZ) {
                        chunkX = cx;
                        chunkZ = cz;
                        chunk = level.getChunk(cx, cz);
                    }
                    if (chunk == null) {
                        continue;
                    }
                    // 连接点按各自 final_state 替换；结构空位保留原方块（原版 JigsawReplacementProcessor）
                    // Each connector is replaced by its own final_state; structure void keeps the
                    // existing block (vanilla JigsawReplacementProcessor)
                    Integer finalState = replacements == null ? null : replacements.get(index);
                    if (finalState != null) {
                        if (finalState == JigsawTemplate.FINAL_STATE_SKIP) {
                            continue;
                        }
                        int id = finalState >> Block.DATA_BITS;
                        if (id == BlockID.STRUCTURE_VOID || id == BlockID.INFO_UPDATE) {
                            continue;
                        }
                        int meta = StructureRotation.mirrorMeta(id, finalState & Block.DATA_MASK, mir);
                        meta = StructureRotation.rotateMeta(id, meta, rot);
                        level.setBlockAt(targetX[z], worldY, targetZ[z], id, meta);
                        placed++;
                        continue;
                    }
                    if (clearPalette != null && paletteIndex < clearPalette.length && clearPalette[paletteIndex]) {
                        // 逐件替换连接点：后写件仍可覆盖该格，因此按件清除而不是事后统一清除
                        // Replace each piece's connector as that piece is placed; later pieces can still
                        // overwrite it, so clearing happens per piece instead of after the whole layout
                        level.setBlockAt(targetX[z], worldY, targetZ[z], BlockID.AIR, 0);
                        placed++;
                        continue;
                    }
                    int legacyId = template.getLegacyId(paletteIndex);
                    int id = legacyId >> Block.DATA_BITS;
                    if (id == BlockID.STRUCTURE_VOID || id == BlockID.INFO_UPDATE) {
                        continue;
                    }
                    // 结构方块只作标记，原版各处理器都跳过它，不能反过来挖掉前序结构
                    // Structure blocks are markers only; every vanilla processor skips them, so they
                    // must never carve out an earlier piece's block
                    if (id == BlockID.STRUCTURE_BLOCK) {
                        continue;
                    }
                    // 保留拼图方块（调试/导出）时两个替换参数都为 null 且不跳空气，此时必须真正写入
                    // When jigsaw blocks are kept (debug/export) both replacement parameters are
                    // null and air is not skipped, so the block must actually be written
                    if (id == BlockID.JIGSAW
                            && (replacements != null || clearPalette != null || skipAir)) {
                        continue;
                    }
                    if (skipAir && id == BlockID.AIR) {
                        continue;
                    }
                    // 坐标先镜像后旋转，带朝向的旧版 meta 按同样顺序变换
                    // Coordinates are mirrored then rotated above, so directional legacy metadata
                    // (stairs, chests, doors, ...) follows the same mirror-then-rotate order
                    int meta = StructureRotation.mirrorMeta(id, legacyId & Block.DATA_MASK, mir);
                    meta = StructureRotation.rotateMeta(id, meta, rot);
                    level.setBlockAt(targetX[z], worldY, targetZ[z], id, meta);
                    placed++;
                }
            }
        }
        return placed;
    }

    private static void writeBlockEntities(JigsawTemplate template, ChunkManager level,
                                           int originX, int originY, int originZ, int rotation, int mirror,
                                           float integrity, boolean skipAir, boolean[] clearPalette,
                                           Map<Integer, Integer> replacements,
                                           Consumer<CompoundTag> blockActorProcessor) {
        Map<Integer, CompoundTag> blockEntities = template.getStructure().getBlockEntities();
        if (blockEntities.isEmpty()) {
            return;
        }
        int sizeY = template.getSizeY();
        int sizeZ = template.getSizeZ();
        int plane = sizeY * sizeZ;
        int rot = rotation & 3;
        int mir = mirror & 3;
        for (Map.Entry<Integer, CompoundTag> entry : blockEntities.entrySet()) {
            int index = entry.getKey();
            int paletteIndex = template.getBlockIndex(0, index);
            if (paletteIndex < 0 || !survives(integrity, index)) {
                continue;
            }
            if (clearPalette != null && paletteIndex < clearPalette.length && clearPalette[paletteIndex]) {
                continue;
            }
            if (replacements != null && replacements.containsKey(index)) {
                continue;
            }
            // 方块写入路径会跳过结构空位/未知状态/空气，方块实体也要跳过，否则会留下漂浮方块实体
            // The block path skips structure void/unknown states/air, so block entities must skip them too
            int id = template.getLegacyId(paletteIndex) >> Block.DATA_BITS;
            if (id == BlockID.STRUCTURE_VOID || id == BlockID.INFO_UPDATE
                    || id == BlockID.JIGSAW
                    && (replacements != null || clearPalette != null || skipAir)
                    || skipAir && id == BlockID.AIR) {
                continue;
            }
            int x = index / plane;
            int y = index % plane / sizeZ;
            int z = index % sizeZ;
            long offset = StructureRotation.transform(x, z, template.getSizeX(), sizeZ, rot, mir);
            int worldX = originX + (int) (offset >> 32);
            int worldY = originY + y;
            int worldZ = originZ + (int) offset;
            if (worldY < level.getMinBlockY() || worldY > level.getMaxBlockY()) {
                continue;
            }
            FullChunk chunk = level.getChunk(worldX >> 4, worldZ >> 4);
            if (chunk == null) {
                continue;
            }
            CompoundTag nbt = entry.getValue().getCompound("block_entity_data").copy()
                    .putInt("x", worldX)
                    .putInt("y", worldY)
                    .putInt("z", worldZ);
            if (blockActorProcessor != null) {
                blockActorProcessor.accept(nbt);
            }
            if (id == BlockID.STRUCTURE_BLOCK || nbt.getString("id").isEmpty()) {
                continue;
            }
            BlockEntity.createBlockEntity(nbt.getString("id"), chunk, nbt);
        }
    }

    /**
     * 逐格确定性筛选：同一模板、同一格子在相同完整度下结果一致，便于复现与回归。
     * <p>
     * Deterministic per-cell integrity roll, so the same template cell always yields the same outcome.
     */
    private static boolean survives(float integrity, int index) {
        if (integrity >= 100f) {
            return true;
        }
        if (integrity <= 0f) {
            return false;
        }
        int hash = Hash.fnv1a_32((byte) index, (byte) (index >>> 8), (byte) (index >>> 16), (byte) (index >>> 24));
        return ((hash >>> 8) / (float) (1 << 24)) * 100f < integrity;
    }
}
