package cn.nukkit.level.format.leveldb.structure;

import cn.nukkit.GameVersion;
import cn.nukkit.block.Block;
import cn.nukkit.level.format.leveldb.BlockStateMapping;
import cn.nukkit.math.BlockFace;
import cn.nukkit.nbt.tag.CompoundTag;
import lombok.Builder;
import lombok.Getter;
import lombok.ToString;
import org.cloudburstmc.nbt.NbtMap;

@Getter
@Builder(toBuilder = true)
@ToString
public class BlockStateSnapshot {

    private final NbtMap vanillaState;
    private final int runtimeId;
    private final GameVersion version;

    @Builder.Default
    private boolean custom = false;

    @Builder.Default
    private int legacyId = -1;
    @Builder.Default
    private int legacyData = -1;

    public int getLegacyId() {
        if (this.legacyId != -1) {
            return this.legacyId;
        }

        int id = BlockStateMapping.get().getLegacyId(this.runtimeId);
        if (this.version == BlockStateMapping.get().getVersion()) {
            this.legacyId = id;
        }
        return id;
    }

    public int getLegacyData() {
        if (this.legacyData != -1) {
            return this.legacyData;
        }

        int meta = BlockStateMapping.get().getLegacyData(this.runtimeId);
        if (this.version == BlockStateMapping.get().getVersion()) {
            this.legacyData = meta;
        }
        return meta;
    }

    public int getChorusConnections() {
        NbtMap states = vanillaState.getCompound("states");
        int mask = 0;
        for (BlockFace face : BlockFace.values()) {
            if (states.getBoolean("minecraft:connection_" + face.getName())) {
                mask |= 1 << face.getIndex();
            }
        }
        return mask;
    }

    public CompoundTag toCompoundTag() {
        CompoundTag states = new CompoundTag();
        for (var entry : vanillaState.getCompound("states").entrySet()) {
            Object value = entry.getValue();
            if (value instanceof Byte number) {
                states.putByte(entry.getKey(), number);
            } else if (value instanceof Integer number) {
                states.putInt(entry.getKey(), number);
            } else if (value instanceof String string) {
                states.putString(entry.getKey(), string);
            } else {
                throw new IllegalArgumentException("Unsupported block state property: " + entry.getKey());
            }
        }
        return new CompoundTag()
                .putString("name", vanillaState.getString("name"))
                .putCompound("states", states);
    }

    @Deprecated
    public Block getBlock() {
        return Block.get(this.getLegacyId(), this.getLegacyData());
    }
}
