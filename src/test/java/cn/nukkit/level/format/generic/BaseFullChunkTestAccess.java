package cn.nukkit.level.format.generic;

import cn.nukkit.nbt.tag.CompoundTag;

import java.util.List;

/** Package-local access to protected {@link BaseFullChunk} test state without private reflection. */
public final class BaseFullChunkTestAccess {
    private BaseFullChunkTestAccess() {}

    public static void markInitialized(BaseFullChunk chunk) {
        chunk.isInit = true;
    }

    public static List<CompoundTag> getBlockEntityNbt(BaseFullChunk chunk) {
        return chunk.NBTtiles;
    }
}
