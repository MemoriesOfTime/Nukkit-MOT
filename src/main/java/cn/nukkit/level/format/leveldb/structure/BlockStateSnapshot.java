package cn.nukkit.level.format.leveldb.structure;

import cn.nukkit.GameVersion;
import cn.nukkit.block.Block;
import cn.nukkit.level.format.leveldb.BlockStateMapping;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.ToString;
import org.cloudburstmc.nbt.NBTOutputStream;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.nbt.NbtUtils;

import java.io.ByteArrayOutputStream;
import java.io.IOException;

@Getter
@ToString
public class BlockStateSnapshot {

    private final NbtMap vanillaState;
    private final int runtimeId;
    private final GameVersion version;

    private boolean custom;

    private int legacyId;
    private int legacyData;

    @Builder(toBuilder = true)
    public BlockStateSnapshot(NbtMap vanillaState, int runtimeId, GameVersion version,
                              boolean custom, int legacyId, int legacyData) {
        this.vanillaState = vanillaState;
        this.runtimeId = runtimeId;
        this.version = version;
        this.custom = custom;
        this.legacyId = legacyId;
        this.legacyData = legacyData;
    }

    public static class BlockStateSnapshotBuilder {
        private boolean custom = false;
        private int legacyId = -1;
        private int legacyData = -1;
    }

    private static final class EncodedNbtCache {
        final NbtMap source;
        final byte[] bytes;

        EncodedNbtCache(NbtMap source, byte[] bytes) {
            this.source = source;
            this.bytes = bytes;
        }
    }

    @ToString.Exclude
    @Getter(AccessLevel.NONE)
    private transient volatile EncodedNbtCache encodedVanillaStateLE;

    @org.jetbrains.annotations.ApiStatus.Internal
    public byte[] getEncodedVanillaStateLE() {
        NbtMap state = this.getVanillaState();
        if (state == null) {
            return null;
        }
        EncodedNbtCache cache = this.encodedVanillaStateLE;
        if (cache != null && cache.source == state) {
            return cache.bytes;
        }
        ByteArrayOutputStream baos = new ByteArrayOutputStream(64);
        try (NBTOutputStream out = NbtUtils.createWriterLE(baos)) {
            out.writeTag(state);
        } catch (IOException e) {
            return null;
        }
        byte[] encoded = baos.toByteArray();
        this.encodedVanillaStateLE = new EncodedNbtCache(state, encoded);
        return encoded;
    }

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

    @Deprecated
    public Block getBlock() {
        return Block.get(this.getLegacyId(), this.getLegacyData());
    }
}
