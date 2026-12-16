package cn.nukkit.level.format.modernanvil;

import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.generic.BaseRegionLoader;
import cn.nukkit.nbt.NBTIO;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;
import cn.nukkit.utils.Zlib;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mockito;

import java.io.File;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Region reader/writer support for Java Edition's external {@code .mcc} chunks and the 255-sector
 * in-region limit.
 * <p>
 * region 读写对 Java 版外置 {@code .mcc} 区块与 region 内 255 sector 上限的支持。
 */
class AnvilRegionLoaderExternalChunkTest {

    private static final int SECTOR = 4096;
    private static final int EXTERNAL_FLAG = 0x80;

    @TempDir
    Path tempDir;

    private Path regionDir;
    private Path regionFile;
    private LevelProvider provider;

    @BeforeEach
    void setUp() throws Exception {
        this.regionDir = this.tempDir.resolve("region");
        Files.createDirectories(this.regionDir);
        this.regionFile = this.regionDir.resolve("r.0.0.mca");
        this.provider = Mockito.mock(LevelProvider.class);
        Mockito.when(this.provider.getPath()).thenReturn(this.tempDir + File.separator);
        Mockito.when(this.provider.getRegionPath()).thenReturn(this.tempDir + File.separator);
    }

    @Test
    void externalChunkStubIsReadFromTheMccSidecar() throws Exception {
        byte[] payload = chunkPayload(1, 1);
        Files.write(this.regionDir.resolve("c.1.1.mcc"), payload);
        writeStub(1, 1, 2, (byte) (EXTERNAL_FLAG | RegionLoader.COMPRESSION_ZLIB));

        RegionLoader loader = new RegionLoader(this.provider, 0, 0);
        try {
            assertTrue(loader.chunkExists(1, 1));
            Chunk chunk = loader.readChunk(1, 1);
            assertNotNull(chunk);
            assertEquals(1, chunk.getX());
            assertEquals(1, chunk.getZ());
            assertTrue(chunk.isPopulated());
        } finally {
            loader.close();
        }
    }

    @Test
    void stubWithoutItsMccSidecarIsNotReportedAsPresent() throws Exception {
        writeStub(1, 1, 2, (byte) (EXTERNAL_FLAG | RegionLoader.COMPRESSION_ZLIB));

        RegionLoader loader = new RegionLoader(this.provider, 0, 0);
        try {
            assertFalse(loader.chunkExists(1, 1));
            assertNull(loader.readChunk(1, 1));
        } finally {
            loader.close();
        }
    }

    @Test
    void chunkAtThe255SectorLimitStaysInsideTheRegionFile() throws Exception {
        int payloadLength = 255 * SECTOR - 5;
        byte[] chunkData = deflatedBytes(payloadLength);
        assertEquals(255, sectorsFor(payloadLength));

        RegionLoader loader = new RegionLoader(this.provider, 0, 0);
        try {
            loader.saveChunk(4, 4, chunkData);

            assertFalse(Files.exists(this.regionDir.resolve("c.4.4.mcc")),
                    "255 sectors still fit in the region file");
            int[] location = locationEntry(4, 4);
            assertEquals(2, location[0]);
            assertEquals(255, location[1]);
            assertEquals((2L + 255) << 12, Files.size(this.regionFile));
        } finally {
            loader.close();
        }
    }

    @Test
    void chunkAboveThe255SectorLimitIsWrittenToTheMccSidecar() throws Exception {
        int payloadLength = 255 * SECTOR - 4;
        byte[] chunkData = deflatedBytes(payloadLength);
        assertEquals(256, sectorsFor(payloadLength));

        RegionLoader loader = new RegionLoader(this.provider, 0, 0);
        try {
            loader.saveChunk(5, 5, chunkData);

            Path sidecar = this.regionDir.resolve("c.5.5.mcc");
            assertTrue(Files.exists(sidecar), "256 sectors must be externalised");
            assertEquals(payloadLength, Files.size(sidecar));

            int[] location = locationEntry(5, 5);
            assertEquals(1, location[1], "the stub occupies a single sector");
            try (RandomAccessFile raf = new RandomAccessFile(this.regionFile.toFile(), "r")) {
                raf.seek((long) location[0] << 12);
                assertEquals(1, raf.readInt());
                assertEquals(EXTERNAL_FLAG | RegionLoader.COMPRESSION_ZLIB, raf.readUnsignedByte());
            }
            assertArrayEquals(chunkData, Zlib.inflate(Files.readAllBytes(sidecar)));
        } finally {
            loader.close();
        }
    }

    @Test
    void lz4ExternalChunkIsDecoded() throws Exception {
        byte[] nbt = NBTIO.write(new CompoundTag()
                .putInt("DataVersion", Chunk.DATA_VERSION)
                .putInt("xPos", 1).putInt("zPos", 1)
                .putString("status", "minecraft:full"), ByteOrder.BIG_ENDIAN);
        Files.write(this.regionDir.resolve("c.1.1.mcc"), lz4RawBlock(nbt));
        writeStub(1, 1, 2, (byte) (EXTERNAL_FLAG | 4));

        RegionLoader loader = new RegionLoader(this.provider, 0, 0);
        try {
            Chunk chunk = loader.readChunk(1, 1);
            assertNotNull(chunk, "LZ4 payload must decode");
            assertEquals(1, chunk.getX());
        } finally {
            loader.close();
        }
    }

    @Test
    void unreadableChunkIsNotOverwritten() throws Exception {
        // A stub whose sidecar is missing: readChunk fails, and saving must fail instead of
        // silently discarding the caller's changes.
        writeStub(2, 2, 3, (byte) (EXTERNAL_FLAG | 4));
        byte[] before = Files.readAllBytes(this.regionFile);

        RegionLoader loader = new RegionLoader(this.provider, 0, 0);
        try {
            assertNull(loader.readChunk(2, 2));
            assertThrows(java.io.IOException.class, () -> loader.saveChunk(2, 2, new byte[]{1, 2, 3}));
            assertArrayEquals(before, Files.readAllBytes(this.regionFile));
        } finally {
            loader.close();
        }

        // The marker must survive the provider closing and reopening the region file.
        RegionLoader reopened = new RegionLoader(this.provider, 0, 0);
        try {
            assertThrows(java.io.IOException.class, () -> reopened.saveChunk(2, 2, new byte[]{1, 2, 3}));
        } finally {
            reopened.close();
        }
    }

    @Test
    void lz4BlockWithHugeOriginalLengthIsRejected() throws Exception {
        byte[] payload = lz4RawBlock(new byte[]{1, 2, 3});
        // Patch the block header: originalLen just above the 64 MiB cap, one-byte payload.
        int originalLenOffset = 8 + 1 + 4;
        java.nio.ByteBuffer.wrap(payload).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                .putInt(originalLenOffset, (64 << 20) + 1);
        Files.write(this.regionDir.resolve("c.3.3.mcc"), payload);
        writeStub(3, 3, 4, (byte) (EXTERNAL_FLAG | 4));

        RegionLoader loader = new RegionLoader(this.provider, 0, 0);
        try {
            assertNull(loader.readChunk(3, 3), "a huge original length must be rejected, not allocated");
        } finally {
            loader.close();
        }
    }

    @Test
    void emptyAllocatedSlotCanBeRegenerated() throws Exception {
        writeStub(4, 4, 5, (byte) 2);
        // A crash can leave the header allocated with length 0; that slot has no data to protect.
        try (RandomAccessFile raf = new RandomAccessFile(this.regionFile.toFile(), "rw")) {
            raf.seek(5L << 12);
            raf.writeInt(0);
        }

        RegionLoader loader = new RegionLoader(this.provider, 0, 0);
        try {
            assertNull(loader.readChunk(4, 4));
            loader.saveChunk(4, 4, new byte[]{1, 2, 3});
            assertTrue(loader.chunkExists(4, 4));
        } finally {
            loader.close();
        }
    }

    @Test
    void numericSectionsInUpgradedWorldCannotBeOverwritten() throws Exception {
        byte[] blocks = new byte[4096];
        blocks[0] = 1;
        CompoundTag section = new CompoundTag().putByte("Y", 0)
                .putByteArray("Blocks", blocks).putByteArray("Data", new byte[2048]);
        CompoundTag level = new CompoundTag().putBoolean("TerrainPopulated", true)
                .putList(new ListTag<CompoundTag>("Sections").add(section));
        byte[] raw = NBTIO.write(new CompoundTag().putInt("DataVersion", 1343).putCompound("Level", level));
        RegionLoader loader = new RegionLoader(this.provider, 0, 0);
        try {
            loader.saveChunk(0, 0, raw);
            byte[] before = Files.readAllBytes(this.regionFile);
            assertNull(loader.readChunk(0, 0));
            assertThrows(java.io.IOException.class, () -> loader.saveChunk(0, 0, new byte[1]));
            assertArrayEquals(before, Files.readAllBytes(this.regionFile));
        } finally {
            loader.close();
        }
    }

    @Test
    void truncatedNonZeroCountDoesNotAllowOverwritingThePayloadTail() throws Exception {
        byte[] raw = NBTIO.write(new CompoundTag().putInt("DataVersion", Chunk.DATA_VERSION)
                .putInt("xPos", 1).putInt("zPos", 1).putByteArray("padding", new byte[256 * SECTOR]));
        try (RandomAccessFile raf = new RandomAccessFile(this.regionFile.toFile(), "rw")) {
            raf.setLength(259L * SECTOR);
            raf.seek(RegionLoader.getChunkOffset(1, 1) * 4L);
            raf.writeInt((2 << 8) | 1);
            raf.seek(2L * SECTOR);
            raf.writeInt(raw.length + 1);
            raf.writeByte(RegionLoader.COMPRESSION_NONE);
            raf.write(raw);
        }
        RegionLoader loader = new RegionLoader(this.provider, 0, 0);
        try {
            loader.saveChunk(2, 2, Zlib.inflate(chunkPayload(2, 2)));
            assertEquals(259, locationEntry(2, 2)[0]);
            byte[] before = Files.readAllBytes(this.regionFile);
            loader.doSlowCleanUp();
            assertArrayEquals(before, Files.readAllBytes(this.regionFile));
            assertEquals(1, loader.readChunk(1, 1).getX());
        } finally {
            loader.close();
        }
    }

    @Test
    void zeroSectorCountWithAPayloadIsStillReadable() throws Exception {
        // Chunker can write a zero sector count for a chunk that needs exactly 256 sectors. The
        // 4-byte length is authoritative, so the chunk is readable and a later save repairs the
        // header instead of replacing the data with a freshly generated chunk.
        // Chunker 对恰好需要 256 个扇区的区块可能写出扇区数 0。4 字节 length 才是权威大小，
        // 因此区块仍可读取，后续保存会修复头部，而不是用重新生成的区块替换原数据。
        byte[] data = chunkPayload(1, 1);
        try (RandomAccessFile raf = new RandomAccessFile(this.regionFile.toFile(), "rw")) {
            raf.setLength(0);
            byte[] header = new byte[2 * SECTOR];
            int index = RegionLoader.getChunkOffset(1, 1);
            ByteBuffer.wrap(header).putInt(index * 4, 2 << 8); // offset 2, count 0
            raf.write(header);
            raf.seek(2L << 12);
            raf.writeInt(data.length + 1);
            raf.writeByte(RegionLoader.COMPRESSION_ZLIB);
            raf.write(data);
        }

        RegionLoader loader = new RegionLoader(this.provider, 0, 0);
        try {
            assertTrue(loader.chunkExists(1, 1), "a non-zero offset still means the slot is allocated");
            Chunk chunk = loader.readChunk(1, 1);
            assertNotNull(chunk, "the payload is read by its length field");
            assertEquals(1, chunk.getX());
            assertEquals(1, chunk.getZ());

            loader.saveChunk(2, 2, Zlib.inflate(chunkPayload(2, 2)));
            assertTrue(locationEntry(2, 2)[0] >= 3);
            loader.doSlowCleanUp();
            assertEquals(1, loader.readChunk(1, 1).getX());
            assertEquals(2, loader.readChunk(2, 2).getX());

            loader.saveChunk(1, 1, Zlib.inflate(chunkPayload(1, 1)));
            assertEquals(1, locationEntry(1, 1)[1], "saving repairs the sector count");
        } finally {
            loader.close();
        }
    }

    @Test
    void truncatedRegionHeaderIsInitializedInsteadOfFailing() throws Exception {
        // A crash can leave an existing but empty region file behind; opening it must not abort the
        // whole level load. Java Edition zero-fills such a header and continues.
        // 崩溃可能留下已存在但为空的 region 文件；打开它不能让整个世界加载失败。Java 版会补零后继续。
        Files.write(this.regionFile, new byte[0]);

        RegionLoader loader = new RegionLoader(this.provider, 0, 0);
        try {
            assertFalse(loader.chunkExists(0, 0));
            loader.saveChunk(0, 0, new byte[]{1, 2, 3});
            assertTrue(loader.chunkExists(0, 0));
        } finally {
            loader.close();
        }
    }

    @Test
    void externalChunkSavedInlineDropsTheSidecarAfterTheHeaderUpdate() throws Exception {
        byte[] payload = chunkPayload(1, 1);
        Files.write(this.regionDir.resolve("c.1.1.mcc"), payload);
        writeStub(1, 1, 2, (byte) (EXTERNAL_FLAG | RegionLoader.COMPRESSION_ZLIB));

        RegionLoader loader = new RegionLoader(this.provider, 0, 0);
        try {
            assertNotNull(loader.readChunk(1, 1));
            loader.saveChunk(1, 1, NBTIO.write(new CompoundTag()
                    .putInt("DataVersion", Chunk.DATA_VERSION)
                    .putInt("xPos", 1).putInt("zPos", 1)
                    .putString("status", "minecraft:full"), ByteOrder.BIG_ENDIAN));
            assertFalse(Files.exists(this.regionDir.resolve("c.1.1.mcc")),
                    "the sidecar must be gone once the chunk is stored inline");
            assertTrue(loader.chunkExists(1, 1));
        } finally {
            loader.close();
        }
    }

    /** One raw LZ4 block plus the end marker, in the 21-byte-header framing lz4-java writes. */
    private static byte[] lz4RawBlock(byte[] data) throws Exception {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] magic = "LZ4Block".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        out.write(magic);
        out.write(0x10); // raw method, compression level 0
        writeIntLE(out, data.length);
        writeIntLE(out, data.length);
        writeIntLE(out, 0); // checksum (not verified by the reader)
        out.write(data);
        out.write(magic);
        out.write(0x10);
        writeIntLE(out, 0);
        writeIntLE(out, 0);
        writeIntLE(out, 0);
        return out.toByteArray();
    }

    private static void writeIntLE(java.io.ByteArrayOutputStream out, int value) {
        out.write(value);
        out.write(value >>> 8);
        out.write(value >>> 16);
        out.write(value >>> 24);
    }

    private static int sectorsFor(int deflatedLength) {
        return (int) Math.ceil((deflatedLength + 1 + 4) / (double) SECTOR);
    }

    /**
     * Incompressible bytes whose zlib payload has exactly {@code wantedPayload} bytes, so the sector
     * count around Java Edition's 255-sector limit can be asserted exactly.
     * <p>
     * 生成不可压缩字节，使其 zlib 载荷恰好为 {@code wantedPayload} 字节，从而精确断言 255 sector 边界。
     */
    private static byte[] deflatedBytes(int wantedPayload) throws Exception {
        int length = wantedPayload - 64;
        for (int attempt = 0; attempt < 32; attempt++) {
            byte[] data = new byte[length];
            new Random(12345L).nextBytes(data);
            int actual = Zlib.deflate(data, BaseRegionLoader.COMPRESSION_LEVEL).length;
            if (actual == wantedPayload) {
                return data;
            }
            length += wantedPayload - actual;
        }
        return fail("could not build data with a " + wantedPayload + "-byte zlib payload");
    }

    private static byte[] chunkPayload(int x, int z) throws Exception {
        CompoundTag root = new CompoundTag()
                .putInt("DataVersion", Chunk.DATA_VERSION)
                .putInt("xPos", x)
                .putInt("zPos", z)
                .putString("status", "minecraft:full");
        return Zlib.deflate(NBTIO.write(root, ByteOrder.BIG_ENDIAN), BaseRegionLoader.COMPRESSION_LEVEL);
    }

    private void writeStub(int x, int z, int sector, byte compression) throws Exception {
        try (RandomAccessFile raf = new RandomAccessFile(this.regionFile.toFile(), "rw")) {
            raf.setLength(0);
            byte[] header = new byte[2 * SECTOR];
            int index = RegionLoader.getChunkOffset(x, z);
            ByteBuffer.wrap(header).putInt(index * 4, (sector << 8) | 1);
            raf.write(header);
            raf.seek((long) sector << 12);
            raf.writeInt(1);
            raf.writeByte(compression);
        }
    }

    private int[] locationEntry(int x, int z) throws Exception {
        int index = RegionLoader.getChunkOffset(x, z);
        try (RandomAccessFile raf = new RandomAccessFile(this.regionFile.toFile(), "r")) {
            raf.seek(index * 4L);
            int value = raf.readInt();
            return new int[]{value >>> 8, value & 0xff};
        }
    }
}
