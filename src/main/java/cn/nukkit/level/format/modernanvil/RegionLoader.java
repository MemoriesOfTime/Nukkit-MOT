package cn.nukkit.level.format.modernanvil;

import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.generic.BaseRegionLoader;
import cn.nukkit.utils.Binary;
import cn.nukkit.utils.BinaryStream;
import cn.nukkit.utils.Zlib;
import lombok.extern.log4j.Log4j2;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Region file ({@code r.x.z.mca}) reader/writer for the modern anvil ({@code modernanvil}) provider.
 * <p>
 * 现代 anvil 的 region 读写：8 KiB 头部 + 4 KiB sector 布局，读取支持 gzip/zlib/未压缩/LZ4，写入固定 zlib；
 * 并支持 Java 版把需要 256 个以上 sector 的区块外置到 {@code c.<chunkX>.<chunkZ>.mcc} 的机制。
 *
 * @author Nukkit-MOT
 */
@Log4j2
public class RegionLoader extends BaseRegionLoader {

    /** Java Edition compression ids. */
    public static final byte COMPRESSION_NONE = 3;
    /** LZ4 (id 4), as written by {@code region-file-compression=lz4}. */
    private static final byte COMPRESSION_LZ4 = 4;
    /** High bit of the compression byte: the payload lives in the {@code .mcc} sidecar. */
    private static final int EXTERNAL_STREAM_FLAG = 0x80;
    /** JE moves 256+ sector chunks to a sidecar file, so 255 is the largest in-region sector count. */
    private static final int MAX_INTERNAL_SECTORS = 255;

    /** lz4-java's block-stream framing, used by Java Edition for LZ4 region chunks. */
    private static final byte[] LZ4_MAGIC = "LZ4Block".getBytes(StandardCharsets.US_ASCII);
    private static final int LZ4_HEADER_LENGTH = LZ4_MAGIC.length + 1 + 4 + 4 + 4;
    private static final int LZ4_METHOD_RAW = 0x10;
    private static final int LZ4_METHOD_LZ4 = 0x20;
    /** Upper bound for one decoded chunk; a corrupt frame must not allocate unbounded memory. */
    private static final int MAX_INFLATED_BYTES = 64 << 20;

    /**
     * Chunk slots whose payload exists but could not be decoded. They must never be overwritten:
     * Nukkit would otherwise replace the original data with a freshly generated chunk. The markers
     * live outside the loader because the provider closes idle regions and later opens a new
     * instance for the same file.
     * <p>
     * 存在但无法解码的区块槽位；这些槽位绝不能被覆盖，否则原数据会被重新生成的区块取代。
     * 标记按 region 文件保存在 loader 之外，因为 provider 会关闭空闲 region 并在之后新建实例。
     */
    private static final Map<String, Set<Integer>> UNREADABLE_REGIONS = new ConcurrentHashMap<>();
    private final Set<Integer> unreadableChunks;

    public RegionLoader(LevelProvider level, int regionX, int regionZ) throws IOException {
        super(level, regionX, regionZ, "mca");
        String key = new File(level.getRegionPath() + "region/r." + regionX + "." + regionZ + ".mca")
                .getAbsolutePath();
        this.unreadableChunks = UNREADABLE_REGIONS.computeIfAbsent(key, ignored -> ConcurrentHashMap.newKeySet());
    }

    @Override
    protected boolean isChunkGenerated(int index) {
        Integer[] table = this.locationTable.get(index);
        // Only a zero offset means "empty slot". A zero sector count with a non-zero offset is a
        // malformed entry (Chunker can write one when a chunk needs exactly 256 sectors); it must be
        // treated as existing so readChunk can recover the payload by its length field instead of
        // letting a freshly generated chunk overwrite it. Offsets below 2 point into the 8 KiB
        // header, which Java Edition treats as empty.
        // 只有 offset 为 0 才表示空槽位。offset 非 0 而扇区数为 0 是畸形条目（Chunker 在恰好需要
        // 256 个扇区时会写出这种值）；必须当成"已存在"，让 readChunk 按 length 字段恢复 payload，
        // 而不是让新生成的区块覆盖它。offset 小于 2 指向 8 KiB 头部之内，按 Java 版的处理视为空槽位。
        return table != null && table[0] >= 2;
    }

    @Override
    public Chunk readChunk(int x, int z) throws IOException {
        int index = getChunkOffset(x, z);
        if (index < 0 || index >= 4096 || !this.isChunkGenerated(index)) {
            return null;
        }
        this.lastUsed = System.currentTimeMillis();
        try {
            Integer[] table = this.locationTable.get(index);
            RandomAccessFile raf = this.getRandomAccessFile();
            raf.seek((long) table[0] << 12);
            int length = raf.readInt();
            byte compression = raf.readByte();
            if (length == 0) {
                // The header reserved the sector but the payload was never written (usually a crash);
                // there is nothing to protect, so let the caller generate the chunk again.
                this.unreadableChunks.remove(index);
                return null;
            }
            if (length < 0) {
                log.error("Corrupted chunk header at region {},{} pos {},{}", this.x, this.z, x, z);
                this.unreadableChunks.add(index);
                return null;
            }
            boolean external = (compression & EXTERNAL_STREAM_FLAG) != 0;
            byte version = (byte) (compression & 0x7F);
            byte[] raw;
            if (external) {
                // 外置区块的整个 .mcc 文件就是压缩后的 payload，stub 里的 length 固定为 1。
                // The sidecar holds the compressed payload only; the stub's length is always 1.
                byte[] payload = this.readExternalChunk(x, z);
                if (payload == null) {
                    this.unreadableChunks.add(index);
                    return null;
                }
                try {
                    raw = decompress(version, payload);
                } catch (IOException e) {
                    log.error("Unable to decompress external chunk at region {},{} pos {},{}", this.x, this.z, x, z);
                    this.unreadableChunks.add(index);
                    return null;
                }
            } else {
                // The 4-byte length is the authoritative payload size; the sector count is only
                // allocation bookkeeping. Chunker writes a zero or truncated count for chunks at
                // exactly 256/257 sectors, so bound by the file instead of the declared sectors to
                // keep those readable. A corrupt length still fails decompression/NBT parsing and is
                // protected as unreadable.
                // 4 字节 length 才是 payload 大小的权威来源，扇区数只是分配信息。Chunker 对恰好
                // 256/257 扇区的区块会写出 0 或被截断的扇区数，因此用文件剩余长度而不是声明扇区数
                // 做上界，保证这些区块仍可读取；真正损坏的 length 仍会在解压/NBT 解析阶段被拒绝。
                long available = raf.length() - ((long) table[0] << 12);
                if (length <= 1 || length > available - 4) {
                    log.error("Corrupted chunk header at region {},{} pos {},{}", this.x, this.z, x, z);
                    this.unreadableChunks.add(index);
                    return null;
                }
                byte[] data = new byte[length - 1];
                raf.readFully(data);
                try {
                    raw = decompress(version, data);
                } catch (IOException e) {
                    log.error("Unable to decompress chunk at region {},{} pos {},{}", this.x, this.z, x, z);
                    this.unreadableChunks.add(index);
                    return null;
                }
            }
            if (raw == null) {
                log.error("Invalid compression type {} at region {},{} pos {},{}", version, this.x, this.z, x, z);
                this.unreadableChunks.add(index);
                return null;
            }
            Chunk chunk = this.unserializeChunk(raw);
            if (chunk == null) {
                log.error("Corrupted chunk at region {},{} pos {},{}", this.x, this.z, x, z);
                this.unreadableChunks.add(index);
            } else {
                this.unreadableChunks.remove(index);
            }
            return chunk;
        } catch (EOFException e) {
            log.error("Truncated region file {},{} pos {},{}", this.x, this.z, x, z);
            this.unreadableChunks.add(index);
            return null;
        }
    }

    static byte[] decompress(byte version, byte[] data) throws IOException {
        return switch (version) {
            case COMPRESSION_GZIP -> inflateGzip(data);
            case COMPRESSION_ZLIB -> Zlib.inflate(data);
            case COMPRESSION_NONE -> data;
            case COMPRESSION_LZ4 -> inflateLz4(data);
            default -> null;
        };
    }

    /**
     * Decodes lz4-java's {@code LZ4BlockOutputStream} framing (8-byte "LZ4Block" magic, then a
     * 13-byte header per block), the format Java Edition writes for {@code region-file-compression=lz4}.
     * The checksum is not verified: a corrupt payload still fails the length checks below.
     * <p>
     * 解码 lz4-java 的 {@code LZ4BlockOutputStream} 分块格式（8 字节 "LZ4Block" magic + 每块 13 字节头），
     * 即 Java 版 {@code region-file-compression=lz4} 写出的格式。这里不校验 checksum，长度校验仍能发现损坏。
     */
    private static byte[] inflateLz4(byte[] data) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(Math.max(data.length, 8192));
        int pos = 0;
        while (pos + LZ4_HEADER_LENGTH <= data.length) {
            for (int i = 0; i < LZ4_MAGIC.length; i++) {
                if (data[pos + i] != LZ4_MAGIC[i]) {
                    throw new IOException("Not an LZ4 block stream");
                }
            }
            int token = data[pos + LZ4_MAGIC.length] & 0xFF;
            int compressedLength = readIntLE(data, pos + LZ4_MAGIC.length + 1);
            int originalLength = readIntLE(data, pos + LZ4_MAGIC.length + 5);
            pos += LZ4_HEADER_LENGTH;
            // Use subtraction so a near-Integer.MAX_VALUE length cannot overflow the bound check.
            if (compressedLength < 0 || originalLength < 0 || compressedLength > data.length - pos
                    || originalLength > MAX_INFLATED_BYTES
                    || out.size() > MAX_INFLATED_BYTES - originalLength) {
                throw new IOException("Corrupt LZ4 block header");
            }
            if (compressedLength == 0 && originalLength == 0) {
                break; // end-of-stream marker written by LZ4BlockOutputStream
            }
            int method = token & 0xF0;
            if (method == LZ4_METHOD_RAW) {
                if (compressedLength != originalLength) {
                    throw new IOException("Corrupt raw LZ4 block");
                }
                out.write(data, pos, originalLength);
            } else if (method == LZ4_METHOD_LZ4) {
                out.write(inflateLz4Block(data, pos, compressedLength, originalLength));
            } else {
                throw new IOException("Unknown LZ4 compression method " + method);
            }
            pos += compressedLength;
        }
        return out.toByteArray();
    }

    /** One raw LZ4 block (the LZ4 block format, no framing) decoded to {@code originalLength} bytes. */
    private static byte[] inflateLz4Block(byte[] input, int offset, int length, int originalLength)
            throws IOException {
        byte[] block = new byte[originalLength];
        int ip = offset;
        int end = offset + length;
        int op = 0;
        while (ip < end) {
            int token = input[ip++] & 0xFF;
            int literalLength = token >>> 4;
            if (literalLength == 15) {
                int value;
                do {
                    if (ip >= end) {
                        throw new IOException("Truncated LZ4 literal length");
                    }
                    value = input[ip++] & 0xFF;
                    literalLength += value;
                } while (value == 255);
            }
            if (literalLength < 0 || literalLength > end - ip || literalLength > block.length - op) {
                throw new IOException("Corrupt LZ4 literals");
            }
            System.arraycopy(input, ip, block, op, literalLength);
            ip += literalLength;
            op += literalLength;
            if (ip >= end) {
                break; // the last sequence carries literals only
            }
            if (ip + 2 > end) {
                throw new IOException("Truncated LZ4 match offset");
            }
            int matchOffset = (input[ip] & 0xFF) | ((input[ip + 1] & 0xFF) << 8);
            ip += 2;
            if (matchOffset == 0 || matchOffset > op) {
                throw new IOException("Invalid LZ4 match offset");
            }
            int matchLength = token & 0x0F;
            if (matchLength == 15) {
                int value;
                do {
                    if (ip >= end) {
                        throw new IOException("Truncated LZ4 match length");
                    }
                    value = input[ip++] & 0xFF;
                    matchLength += value;
                } while (value == 255);
            }
            matchLength += 4;
            if (matchLength < 0 || matchLength > block.length - op) {
                throw new IOException("Corrupt LZ4 match");
            }
            int matchPos = op - matchOffset;
            for (int i = 0; i < matchLength; i++) {
                block[op++] = block[matchPos + i];
            }
        }
        if (op != originalLength) {
            throw new IOException("LZ4 block decoded to " + op + " bytes, expected " + originalLength);
        }
        return block;
    }

    private static int readIntLE(byte[] data, int offset) {
        return (data[offset] & 0xFF) | ((data[offset + 1] & 0xFF) << 8)
                | ((data[offset + 2] & 0xFF) << 16) | ((data[offset + 3] & 0xFF) << 24);
    }

    private static byte[] inflateGzip(byte[] data) throws IOException {
        try (java.util.zip.GZIPInputStream in =
                     new java.util.zip.GZIPInputStream(new java.io.ByteArrayInputStream(data))) {
            return in.readAllBytes();
        }
    }

    private File getExternalChunkFile(int x, int z) {
        int chunkX = (this.x << 5) | (x & 0x1f);
        int chunkZ = (this.z << 5) | (z & 0x1f);
        return new File(this.levelProvider.getRegionPath() + "region/", "c." + chunkX + "." + chunkZ + ".mcc");
    }

    private byte[] readExternalChunk(int x, int z) {
        File file = this.getExternalChunkFile(x, z);
        if (!file.isFile()) {
            log.error("External chunk file {} is missing", file);
            return null;
        }
        try {
            return Files.readAllBytes(file.toPath());
        } catch (IOException e) {
            log.error("Unable to read external chunk file {}", file, e);
            return null;
        }
    }

    private void writeExternalChunk(int x, int z, byte[] payload) throws IOException {
        File file = this.getExternalChunkFile(x, z);
        File tmp = File.createTempFile("tmp", ".mcc", file.getParentFile());
        try {
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(payload);
            }
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(tmp.toPath());
        }
    }

    private void deleteExternalChunk(int x, int z) {
        File file = this.getExternalChunkFile(x, z);
        try {
            Files.deleteIfExists(file.toPath());
        } catch (IOException e) {
            log.error("Unable to delete stale external chunk file {}", file, e);
        }
    }

    @Override
    protected Chunk unserializeChunk(byte[] data) {
        return Chunk.fromFastBinary(data, this.levelProvider);
    }

    @Override
    public boolean chunkExists(int x, int z) {
        int index = getChunkOffset(x, z);
        if (!this.isChunkGenerated(index)) {
            return false;
        }
        Integer[] table = this.locationTable.get(index);
        try {
            RandomAccessFile raf = this.getRandomAccessFile();
            raf.seek((long) table[0] << 12);
            if (raf.readInt() <= 0) {
                return false;
            }
            return (raf.readByte() & EXTERNAL_STREAM_FLAG) == 0 || this.getExternalChunkFile(x, z).isFile();
        } catch (IOException e) {
            return false;
        }
    }

    /**
     * Compresses the chunk NBT with zlib and writes it, either inside the region file or, when it
     * needs more than 255 sectors, into the {@code .mcc} sidecar with a 5-byte stub left behind.
     * <p>
     * 把区块 NBT 先 zlib 压缩再写入；超过 255 个 sector 时外置到 {@code .mcc}，region 内只留 5 字节 stub。
     */
    @Override
    protected void saveChunk(int x, int z, byte[] chunkData) throws IOException {
        int index = getChunkOffset(x, z);
        if (this.unreadableChunks.contains(index)) {
            // The original payload could not be decoded; writing the regenerated chunk here would
            // destroy it. Fail the save instead of silently clearing the caller's dirty flag.
            throw new IOException("Refusing to overwrite unreadable chunk " + x + "," + z
                    + " in region " + this.x + "," + this.z);
        }
        byte[] payload;
        try {
            payload = Zlib.deflate(chunkData, COMPRESSION_LEVEL);
        } catch (Exception e) {
            throw new IOException("Unable to compress chunk " + x + ", " + z, e);
        }
        int length = payload.length + 1;
        int sectors = (int) Math.ceil((length + 4) / 4096d);
        boolean external = sectors > MAX_INTERNAL_SECTORS;
        if (external) {
            // 先落外置文件，避免 stub 指向缺失的 sidecar。
            // Write the payload before the stub so a crash cannot leave a dangling stub.
            this.writeExternalChunk(x, z, payload);
        }
        boolean indexChanged = false;
        Integer[] table = this.locationTable.get(index);
        int storedSectors = external ? 1 : sectors;

        if (table[0] < 2 || table[1] < storedSectors) {
            // Reusing a slot whose offset points into the 8 KiB header would overwrite it.
            // 复用 offset 指向 8 KiB 头部之内的槽位会覆盖头部，因此同样必须重新分配。
            table[0] = this.lastSector + 1;
            table[1] = storedSectors;
            this.locationTable.put(index, table);
            this.lastSector += storedSectors;
            indexChanged = true;
        } else if (table[1] != storedSectors) {
            indexChanged = true;
        }

        table[1] = storedSectors;
        table[2] = (int) (System.currentTimeMillis() / 1000d);
        this.locationTable.put(index, table);

        RandomAccessFile raf = this.getRandomAccessFile();
        raf.seek((long) table[0] << 12);
        if (external) {
            ByteBuffer stub = ByteBuffer.allocate(4096);
            stub.putInt(1);
            stub.put((byte) (COMPRESSION_ZLIB | EXTERNAL_STREAM_FLAG));
            raf.write(stub.array());
        } else {
            BinaryStream stream = new BinaryStream();
            stream.put(Binary.writeInt(length));
            stream.putByte(COMPRESSION_ZLIB);
            stream.put(payload);
            byte[] data = stream.getBuffer();
            if (data.length < sectors << 12) {
                byte[] padded = new byte[sectors << 12];
                System.arraycopy(data, 0, padded, 0, data.length);
                data = padded;
            }
            raf.write(data);
        }

        if (indexChanged) {
            this.writeLocationIndex(index);
        }
        if (!external) {
            // Delete the sidecar only after the header no longer points at the stub, so a crash in
            // between cannot leave a stub referencing a missing .mcc.
            // 头部不再指向 stub 后才删除 sidecar，避免崩溃后 stub 指向缺失的 .mcc。
            this.deleteExternalChunk(x, z);
        }
    }

    @Override
    public void removeChunk(int x, int z) {
        int index = getChunkOffset(x, z);
        this.unreadableChunks.remove(index);
        this.locationTable.put(index, new Integer[]{0, 0, 0});
        boolean cleared = false;
        try {
            // Persist the empty slot before deleting the sidecar; a crash in between must not leave
            // a stub pointing at a missing .mcc.
            // 先持久化空槽位再删除 sidecar，崩溃时不会留下指向缺失 .mcc 的 stub。
            this.writeLocationIndex(index);
            cleared = true;
        } catch (IOException e) {
            log.error("Unable to clear the location entry for chunk {},{} in region {},{}", x, z, this.x, this.z, e);
        }
        if (cleared) {
            this.deleteExternalChunk(x, z);
        }
    }

    @Override
    public void writeChunk(FullChunk chunk) throws Exception {
        this.lastUsed = System.currentTimeMillis();
        this.saveChunk(chunk.getX() & 0x1f, chunk.getZ() & 0x1f, chunk.toFastBinary());
    }

    protected static int getChunkOffset(int x, int z) {
        return x | (z << 5);
    }

    @Override
    public void close() throws IOException {
        try {
            this.writeLocationTable();
        } finally {
            // Even when persisting the header fails, the file handle must be released.
            this.levelProvider = null;
            super.close();
        }
    }

    @Override
    public int doSlowCleanUp() throws Exception {
        RandomAccessFile raf = this.getRandomAccessFile();
        int unsupportedLz4 = 0;
        for (int i = 0; i < 1024; i++) {
            if (this.unreadableChunks.contains(i)) {
                // doSlowCleanUp must not discard a payload the reader could not decode.
                continue;
            }
            Integer[] table = this.locationTable.get(i);
            if (table[0] == 0 || table[1] == 0) {
                continue;
            }
            raf.seek((long) table[0] << 12);
            byte[] chunk = new byte[table[1] << 12];
            raf.readFully(chunk);
            byte compression = chunk[4];
            if ((compression & EXTERNAL_STREAM_FLAG) != 0) {
                // 外部区块在 region 里只是 stub，payload 已在 .mcc 中压缩存放，无需 compact。
                // An external chunk is only a stub here; its compressed payload already lives in the sidecar.
                continue;
            }
            if (compression == COMPRESSION_LZ4) {
                unsupportedLz4++;
                continue;
            }
            int length = Binary.readInt(Arrays.copyOfRange(chunk, 0, 4));
            if (length <= 1) {
                this.locationTable.put(i, new Integer[]{0, 0, 0});
                continue;
            }
            byte[] payload = Arrays.copyOfRange(chunk, 5, Math.min(chunk.length, length + 4));
            byte[] raw;
            try {
                raw = decompress(compression, payload);
            } catch (Exception e) {
                this.locationTable.put(i, new Integer[]{0, 0, 0});
                continue;
            }
            if (raw == null) {
                this.locationTable.put(i, new Integer[]{0, 0, 0});
                continue;
            }
            byte[] deflated = Zlib.deflate(raw, 9);
            ByteBuffer buffer = ByteBuffer.allocate(4 + 1 + deflated.length);
            buffer.put(Binary.writeInt(deflated.length + 1));
            buffer.put(COMPRESSION_ZLIB);
            buffer.put(deflated);
            byte[] packed = buffer.array();
            int sectors = (int) Math.ceil(packed.length / 4096d);
            if (sectors > MAX_INTERNAL_SECTORS) {
                continue;
            }
            if (sectors > table[1]) {
                table[0] = this.lastSector + 1;
                this.lastSector += sectors;
            }
            // The recompressed chunk may be smaller; the header must claim the new sector count
            // or cleanGarbage would keep the tail allocated and the writer could overwrite it.
            table[1] = sectors;
            this.locationTable.put(i, table);
            raf.seek((long) table[0] << 12);
            byte[] bytes = new byte[sectors << 12];
            System.arraycopy(packed, 0, bytes, 0, packed.length);
            raf.write(bytes);
        }
        if (unsupportedLz4 > 0) {
            log.warn("Left {} LZ4-compressed chunk(s) untouched in region {},{} during cleanup",
                    unsupportedLz4, this.x, this.z);
        }
        this.writeLocationTable();
        int n = this.cleanGarbage();
        this.writeLocationTable();
        return n;
    }

    @Override
    protected void loadLocationTable() throws IOException {
        RandomAccessFile raf = this.getRandomAccessFile();
        if (raf.length() < 8192) {
            // An existing but truncated header has no usable entries. Java Edition zero-fills a
            // short header and keeps going; treat it as a fresh region instead of failing the world.
            // 已存在但不足 8 KiB 的头部没有可用条目。Java 版会把短头部补零后继续，这里按新 region 处理，避免整个世界加载失败。
            this.createBlank();
            return;
        }
        raf.seek(0);
        this.lastSector = 1;
        int[] data = new int[2048];
        for (int i = 0; i < 2048; i++) {
            data[i] = raf.readInt();
        }
        for (int i = 0; i < 1024; ++i) {
            int index = data[i];
            this.locationTable.put(i, new Integer[]{index >> 8, index & 0xff, data[1024 + i]});
            int value = this.locationTable.get(i)[0] + this.locationTable.get(i)[1] - 1;
            if (value > this.lastSector) {
                this.lastSector = value;
            }
        }
    }

    private void writeLocationTable() throws IOException {
        RandomAccessFile raf = this.getRandomAccessFile();
        raf.seek(0);
        for (int i = 0; i < 1024; ++i) {
            Integer[] array = this.locationTable.get(i);
            raf.writeInt((array[0] << 8) | array[1]);
        }
        for (int i = 0; i < 1024; ++i) {
            Integer[] array = this.locationTable.get(i);
            raf.writeInt(array[2]);
        }
    }

    private int cleanGarbage() throws IOException {
        RandomAccessFile raf = this.getRandomAccessFile();
        Map<Integer, Integer> sectors = new TreeMap<>();
        for (Map.Entry<Integer, Integer[]> entry : this.locationTable.entrySet()) {
            Integer index = entry.getKey();
            Integer[] data = entry.getValue();
            if (data[0] == 0 || data[1] == 0) {
                this.locationTable.put(index, new Integer[]{0, 0, 0});
                continue;
            }
            sectors.put(data[0], index);
        }
        if (sectors.isEmpty()) {
            return 0;
        }
        int shift = 0;
        int lastEnd = 1; // the two header sectors end at sector 1
        for (Map.Entry<Integer, Integer> entry : sectors.entrySet()) {
            int start = entry.getKey();
            Integer[] table = this.locationTable.get(entry.getValue());
            int count = table[1];
            int gap = start - lastEnd - 1;
            if (gap > 0) {
                shift += gap;
            }
            if (shift > 0) {
                // Move every sector of the chunk, not just the first one.
                byte[] data = new byte[count << 12];
                raf.seek((long) start << 12);
                raf.readFully(data);
                raf.seek((long) (start - shift) << 12);
                raf.write(data);
                table[0] = start - shift;
                this.locationTable.put(entry.getValue(), table);
            }
            lastEnd = start + count - 1;
        }
        raf.setLength((long) (lastEnd - shift + 1) << 12);
        this.lastSector = lastEnd - shift;
        return shift;
    }

    @Override
    protected void writeLocationIndex(int index) throws IOException {
        RandomAccessFile raf = this.getRandomAccessFile();
        Integer[] array = this.locationTable.get(index);
        raf.seek((long) index << 2);
        raf.writeInt((array[0] << 8) | array[1]);
        raf.seek(4096L + ((long) index << 2));
        raf.writeInt(array[2]);
    }

    @Override
    protected void createBlank() throws IOException {
        RandomAccessFile raf = this.getRandomAccessFile();
        raf.seek(0);
        raf.setLength(0);
        this.lastSector = 1;
        int time = (int) (System.currentTimeMillis() / 1000d);
        for (int i = 0; i < 1024; ++i) {
            this.locationTable.put(i, new Integer[]{0, 0, time});
            raf.writeInt(0);
        }
        for (int i = 0; i < 1024; ++i) {
            raf.writeInt(time);
        }
    }

    @Override
    public int getX() {
        return this.x;
    }

    @Override
    public int getZ() {
        return this.z;
    }
}
