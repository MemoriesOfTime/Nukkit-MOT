package cn.nukkit.level.format.modernanvil;

import cn.nukkit.nbt.NBTIO;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.IntArrayTag;
import cn.nukkit.nbt.tag.ListTag;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.util.Collections;
import java.util.List;

/**
 * Read-only reader for a Java Edition 1.18+ {@code entities/r.x.z.mca}. The file is never created,
 * truncated or rewritten; a missing or damaged entity region simply yields no entities.
 * <p>
 * Java 版 1.18+ {@code entities/r.x.z.mca} 的只读读取器；不创建、截断或覆盖实体区域文件。
 */
final class EntityRegionReader {

    private static final int SECTOR = 4096;
    private static final int EXTERNAL = 0x80;

    private EntityRegionReader() {
    }

    static List<CompoundTag> read(String storagePath, int chunkX, int chunkZ) throws IOException {
        int regionX = chunkX >> 5;
        int regionZ = chunkZ >> 5;
        int localIndex = (chunkX & 31) + ((chunkZ & 31) << 5);
        File dir = new File(storagePath, "entities");
        File region = new File(dir, "r." + regionX + "." + regionZ + ".mca");
        if (!region.isFile()) {
            return Collections.emptyList();
        }

        try (RandomAccessFile raf = new RandomAccessFile(region, "r")) {
            if (raf.length() < SECTOR * 2) {
                return Collections.emptyList();
            }
            raf.seek((long) localIndex * 4);
            int entry = raf.readInt();
            long offset = (entry >>> 8) & 0xFFFFFFL;
            if (offset < 2) {
                return Collections.emptyList();
            }
            raf.seek(offset * SECTOR);
            int length = raf.readInt();
            int compression = raf.readUnsignedByte();
            byte[] payload;
            if ((compression & EXTERNAL) != 0) {
                File external = new File(dir, "c." + chunkX + "." + chunkZ + ".mcc");
                if (!external.isFile()) {
                    return Collections.emptyList();
                }
                payload = Files.readAllBytes(external.toPath());
                compression &= ~EXTERNAL;
            } else {
                if (length <= 1) {
                    return Collections.emptyList();
                }
                payload = new byte[length - 1];
                raf.readFully(payload);
            }

            byte[] nbt = RegionLoader.decompress((byte) compression, payload);
            if (nbt == null) {
                return Collections.emptyList();
            }
            CompoundTag root = NBTIO.read(new ByteArrayInputStream(nbt), ByteOrder.BIG_ENDIAN);
            if (root.get("Position") instanceof IntArrayTag position
                    && position.data.length >= 2
                    && (position.data[0] != chunkX || position.data[1] != chunkZ)) {
                return Collections.emptyList();
            }
            ListTag<CompoundTag> entities = root.getList("Entities", CompoundTag.class);
            return entities.isEmpty() ? Collections.emptyList() : entities.getAll();
        }
    }
}
