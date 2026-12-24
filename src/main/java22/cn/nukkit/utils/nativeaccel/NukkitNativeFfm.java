package cn.nukkit.utils.nativeaccel;

import java.io.IOException;
import java.io.InputStream;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.Locale;

/**
 * Java 22+ Foreign Function &amp; Memory (FFM) binding for {@code libnukkit_native}.
 * Compiled into {@code META-INF/versions/22} with {@code --release 22}.
 */
public final class NukkitNativeFfm extends NukkitNativeBackend {

    private final String libPath;
    private final int abi;
    private final long feat;
    private final long caps;

    private final MethodHandle mhZlibBound;
    private final MethodHandle mhZlibCompress;
    private final MethodHandle mhZlibCompressPrefixed;
    private final MethodHandle mhZlibDecompress;

    private final MethodHandle mhChunkWriteNet;
    private final MethodHandle mhChunkReadWordsLe;
    private final MethodHandle mhChunkFillPairs;
    private final MethodHandle mhChunkRepackWords;
    private final MethodHandle mhChunkCompactSection;
    private final MethodHandle mhChunkSeedBlockLight;
    private final MethodHandle mhChunkPopulateSkyLight;
    private final MethodHandle mhChunkScanHeightMapSection;
    private final MethodHandle mhChunkPopulateBlockLight;
    private final MethodHandle mhChunkPackBiomeColumns2d;
    private final MethodHandle mhChunkWritePalettedSection;
    private final MethodHandle mhChunkScanLeveldbSubchunk;

    private final MethodHandle mhCipherCreate;
    private final MethodHandle mhCipherDestroy;
    private final MethodHandle mhCipherEncrypt;
    private final MethodHandle mhCipherCompressEncrypt;
    private final MethodHandle mhCipherDecrypt;
    private final MethodHandle mhCipherDecryptDecompress;

    private final MethodHandle mhWorldCreate;
    private final MethodHandle mhWorldDestroy;
    private final MethodHandle mhWorldClear;
    private final MethodHandle mhWorldRemoveSection;
    private final MethodHandle mhWorldRemoveChunk;
    private final MethodHandle mhWorldFinalizeChunk;
    private final MethodHandle mhWorldSyncSingleton;
    private final MethodHandle mhWorldSyncPacked;
    private final MethodHandle mhSimClipAabb;
    private final MethodHandle mhSimClearRay;
    private final MethodHandle mhSimStepWalkers;
    private final MethodHandle mhSimStepWalkersV2;
    private final MethodHandle mhSimStepWalkersV3;
    private final MethodHandle mhSimStepPickups;
    private final MethodHandle mhSimStepFallingBlocks;
    private final MethodHandle mhSimStepProjectiles;
    private final MethodHandle mhSimStepTnt;
    private final MethodHandle mhSimStepJumpers;
    private final MethodHandle mhSimSweepSlenderProjectile;
    private final MethodHandle mhSimAstarWalker;
    private final MethodHandle mhSimAstarSafeWalker;
    private final MethodHandle mhSimExplosionRays;
    private final MethodHandle mhWorldgenOctavesD;

    public NukkitNativeFfm() throws Throwable {
        Path resolved = resolveLibraryPath();
        this.libPath = resolved.toString();

        SymbolLookup lookup = SymbolLookup.libraryLookup(resolved, Arena.global());
        Linker linker = Linker.nativeLinker();
        Linker.Option criticalHeap = Linker.Option.critical(true);
        Linker.Option criticalOffHeap = Linker.Option.critical(false);

        MethodHandle mhAbi = bind(linker, lookup, "nukkit_native_abi_version",
                FunctionDescriptor.of(ValueLayout.JAVA_INT), criticalOffHeap);
        MethodHandle mhFeat = bind(linker, lookup, "nukkit_native_features",
                FunctionDescriptor.of(ValueLayout.JAVA_LONG), criticalOffHeap);
        MethodHandle mhCaps = bind(linker, lookup, "nukkit_native_cpu_caps",
                FunctionDescriptor.of(ValueLayout.JAVA_LONG), criticalOffHeap);

        this.abi = (int) mhAbi.invokeExact();
        if (this.abi != EXPECTED_ABI_VERSION) {
            throw new IllegalStateException(
                    "ABI mismatch: got " + this.abi + ", expected " + EXPECTED_ABI_VERSION);
        }
        this.feat = (long) mhFeat.invokeExact();
        this.caps = (long) mhCaps.invokeExact();

        // Zlib
        this.mhZlibBound = bind(linker, lookup, "nukkit_zlib_compress_bound",
                FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT),
                criticalOffHeap);
        this.mhZlibCompress = bind(linker, lookup, "nukkit_zlib_compress",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_INT, ValueLayout.JAVA_INT),
                criticalHeap);
        this.mhZlibCompressPrefixed = bind(linker, lookup, "nukkit_zlib_compress_prefixed",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_INT, ValueLayout.JAVA_INT),
                criticalHeap);
        this.mhZlibDecompress = bind(linker, lookup, "nukkit_zlib_decompress",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_INT),
                criticalHeap);

        // Chunk
        this.mhChunkWriteNet = bind(linker, lookup, "nukkit_chunk_write_network_section",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT),
                criticalHeap);
        this.mhChunkReadWordsLe = bind(linker, lookup, "nukkit_chunk_read_words_le",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_INT),
                criticalHeap);
        this.mhChunkFillPairs = bind(linker, lookup, "nukkit_chunk_fill_pairs_cuboid",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT),
                criticalHeap);
        this.mhChunkRepackWords = bind(linker, lookup, "nukkit_chunk_repack_words",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT),
                criticalHeap);
        this.mhChunkCompactSection = bind(linker, lookup, "nukkit_chunk_compact_section",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT),
                criticalHeap);
        this.mhChunkSeedBlockLight = bind(linker, lookup, "nukkit_chunk_seed_blocklight",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS),
                criticalHeap);
        this.mhChunkPopulateSkyLight = bind(linker, lookup, "nukkit_chunk_populate_skylight",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                        ValueLayout.ADDRESS),
                criticalHeap);
        this.mhChunkScanHeightMapSection = bind(linker, lookup, "nukkit_chunk_scan_heightmap_section",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS),
                criticalHeap);
        this.mhChunkPopulateBlockLight = bind(linker, lookup, "nukkit_chunk_populate_blocklight",
                FunctionDescriptor.of(ValueLayout.JAVA_LONG,
                        ValueLayout.JAVA_INT, ValueLayout.ADDRESS,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT),
                criticalHeap);
        this.mhChunkPackBiomeColumns2d = bind(linker, lookup, "nukkit_chunk_pack_biome_columns_2d",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS),
                criticalHeap);
        this.mhChunkWritePalettedSection = bind(linker, lookup, "nukkit_chunk_write_paletted_section",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT),
                criticalHeap);
        this.mhChunkScanLeveldbSubchunk = bind(linker, lookup, "nukkit_chunk_scan_leveldb_subchunk",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_INT, ValueLayout.ADDRESS,
                        ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS),
                criticalHeap);

        // Crypto
        this.mhCipherCreate = bind(linker, lookup, "nukkit_cipher_create",
                FunctionDescriptor.of(ValueLayout.ADDRESS,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT),
                criticalHeap);
        this.mhCipherDestroy = bind(linker, lookup, "nukkit_cipher_destroy",
                FunctionDescriptor.ofVoid(ValueLayout.ADDRESS));
        this.mhCipherEncrypt = bind(linker, lookup, "nukkit_cipher_encrypt_fused",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG),
                criticalHeap);
        this.mhCipherCompressEncrypt = bind(linker, lookup, "nukkit_cipher_compress_encrypt",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_LONG),
                criticalHeap);
        this.mhCipherDecrypt = bind(linker, lookup, "nukkit_cipher_decrypt_verify_fused",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG),
                criticalHeap);
        this.mhCipherDecryptDecompress = bind(linker, lookup, "nukkit_cipher_decrypt_verify_decompress",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG,
                        ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS),
                criticalHeap);

        // WorldMirror & Sim
        this.mhWorldCreate = bind(linker, lookup, "nukkit_sim_world_create",
                FunctionDescriptor.of(ValueLayout.ADDRESS));
        this.mhWorldDestroy = bind(linker, lookup, "nukkit_sim_world_destroy",
                FunctionDescriptor.ofVoid(ValueLayout.ADDRESS));
        this.mhWorldClear = bind(linker, lookup, "nukkit_sim_world_clear",
                FunctionDescriptor.ofVoid(ValueLayout.ADDRESS));
        this.mhWorldRemoveSection = bind(linker, lookup, "nukkit_sim_world_remove_section",
                FunctionDescriptor.ofVoid(ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT));
        this.mhWorldRemoveChunk = bind(linker, lookup, "nukkit_sim_world_remove_chunk",
                FunctionDescriptor.ofVoid(ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT));
        this.mhWorldFinalizeChunk = bind(linker, lookup, "nukkit_sim_world_finalize_chunk",
                FunctionDescriptor.ofVoid(ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT));
        this.mhWorldSyncSingleton = bind(linker, lookup, "nukkit_sim_world_sync_singleton",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_INT, ValueLayout.JAVA_BYTE));
        this.mhWorldSyncPacked = bind(linker, lookup, "nukkit_sim_world_sync_packed",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT),
                criticalHeap);
        this.mhSimClipAabb = bind(linker, lookup, "nukkit_sim_clip_aabb",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                        ValueLayout.JAVA_DOUBLE, ValueLayout.JAVA_DOUBLE, ValueLayout.JAVA_DOUBLE,
                        ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS),
                criticalHeap);
        this.mhSimClearRay = bind(linker, lookup, "nukkit_sim_clear_ray",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS,
                        ValueLayout.JAVA_DOUBLE, ValueLayout.JAVA_DOUBLE, ValueLayout.JAVA_DOUBLE,
                        ValueLayout.JAVA_DOUBLE, ValueLayout.JAVA_DOUBLE, ValueLayout.JAVA_DOUBLE),
                criticalOffHeap);
        this.mhSimStepWalkers = bind(linker, lookup, "nukkit_sim_step_walkers_batch",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_DOUBLE, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_LONG),
                criticalHeap);
        this.mhSimStepWalkersV2 = bind(linker, lookup, "nukkit_sim_step_walkers_batch_v2",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_LONG,
                        ValueLayout.JAVA_DOUBLE, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_LONG),
                criticalHeap);
        this.mhSimStepWalkersV3 = bind(linker, lookup, "nukkit_sim_step_walkers_batch_v3",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_LONG,
                        ValueLayout.JAVA_DOUBLE, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_LONG),
                criticalHeap);
        this.mhSimStepPickups = bind(linker, lookup, "nukkit_sim_step_pickups_batch",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                        ValueLayout.JAVA_INT, ValueLayout.JAVA_INT),
                criticalHeap);
        this.mhSimStepFallingBlocks = bind(linker, lookup, "nukkit_sim_step_falling_blocks_batch",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                        ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_INT, ValueLayout.JAVA_INT),
                criticalHeap);
        this.mhSimStepProjectiles = bind(linker, lookup, "nukkit_sim_step_projectiles_batch",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                        ValueLayout.JAVA_INT, ValueLayout.JAVA_INT),
                criticalHeap);
        this.mhSimStepTnt = bind(linker, lookup, "nukkit_sim_step_tnt_batch",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                        ValueLayout.JAVA_INT, ValueLayout.JAVA_INT),
                criticalHeap);
        this.mhSimStepJumpers = bind(linker, lookup, "nukkit_sim_step_jumpers_batch",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_LONG,
                        ValueLayout.JAVA_DOUBLE, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_LONG),
                criticalHeap);
        this.mhSimSweepSlenderProjectile = bind(linker, lookup, "nukkit_sim_sweep_slender_projectile",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS,
                        ValueLayout.JAVA_DOUBLE, ValueLayout.JAVA_DOUBLE, ValueLayout.JAVA_DOUBLE,
                        ValueLayout.JAVA_DOUBLE, ValueLayout.JAVA_DOUBLE, ValueLayout.JAVA_DOUBLE,
                        ValueLayout.JAVA_DOUBLE, ValueLayout.JAVA_DOUBLE, ValueLayout.JAVA_DOUBLE,
                        ValueLayout.JAVA_INT, ValueLayout.JAVA_INT),
                criticalOffHeap);
        this.mhSimAstarWalker = bind(linker, lookup, "nukkit_sim_astar_walker",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS,
                        ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT),
                criticalHeap);
        this.mhSimAstarSafeWalker = bind(linker, lookup, "nukkit_sim_astar_safe_walker",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS,
                        ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT),
                criticalHeap);
        this.mhSimExplosionRays = bind(linker, lookup, "nukkit_sim_explosion_rays",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_DOUBLE, ValueLayout.JAVA_DOUBLE, ValueLayout.JAVA_DOUBLE,
                        ValueLayout.JAVA_DOUBLE, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_INT),
                criticalHeap);
        this.mhWorldgenOctavesD = bind(linker, lookup, "nukkit_worldgen_octaves_d",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS,
                        ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_DOUBLE, ValueLayout.JAVA_DOUBLE, ValueLayout.JAVA_DOUBLE),
                criticalHeap);
    }

    private static MethodHandle bind(Linker linker, SymbolLookup lookup, String name,
                                     FunctionDescriptor desc, Linker.Option... options) {
        MemorySegment sym = lookup.find(name)
                .orElseThrow(() -> new UnsatisfiedLinkError("Missing native symbol: " + name));
        return linker.downcallHandle(sym, desc, options);
    }

    private static Path resolveLibraryPath() throws Exception {
        String explicit = System.getProperty("nukkit.native.lib");
        if (explicit != null && !explicit.isBlank()) {
            Path p = Path.of(explicit.trim());
            if (!Files.isRegularFile(p)) {
                throw new IOException("nukkit.native.lib not found: " + p);
            }
            return p;
        }
        String osName = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        String osTag;
        String ext;
        if (osName.contains("linux")) {
            osTag = "linux";
            ext = "so";
        } else if (osName.contains("mac") || osName.contains("darwin")) {
            osTag = "darwin";
            ext = "dylib";
        } else {
            throw new UnsupportedOperationException("Unsupported OS for nukkit-native: " + osName);
        }
        String archName = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);
        String archTag;
        if ("amd64".equals(archName) || "x86_64".equals(archName)) {
            archTag = "x86_64";
        } else if ("aarch64".equals(archName) || "arm64".equals(archName)) {
            archTag = "aarch64";
        } else {
            throw new UnsupportedOperationException("Unsupported arch for nukkit-native: " + archName);
        }
        String fileName = "libnukkit_native." + ext;
        String resource = "META-INF/native/nukkit/" + osTag + "-" + archTag + "/" + fileName;
        byte[] bytes;
        try (InputStream in = NukkitNativeBackend.class.getClassLoader().getResourceAsStream(resource)) {
            if (in == null) {
                throw new IOException("Native resource not found on classpath: " + resource);
            }
            bytes = in.readAllBytes();
        }
        String hashPrefix = sha256HexPrefix(bytes);
        Path cacheDir = Path.of(System.getProperty("java.io.tmpdir"),
                "nukkit-native-" + osTag + "-" + archTag + "-" + hashPrefix);
        return extractAtomic(cacheDir, fileName, bytes);
    }

    private static Path extractAtomic(Path dir, String fileName, byte[] bytes) throws IOException {
        Files.createDirectories(dir);
        Path target = dir.resolve(fileName);
        if (Files.isRegularFile(target) && Files.size(target) == bytes.length) {
            return target;
        }
        Path tmp = Files.createTempFile(dir, "libnukkit-", ".tmp");
        try {
            Files.write(tmp, bytes);
            try {
                Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException atomicUnsupported) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            }
            return target;
        } catch (IOException e) {
            try {
                Files.deleteIfExists(tmp);
            } catch (IOException ignored) {
            }
            throw e;
        }
    }

    private static String sha256HexPrefix(byte[] bytes) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
        char[] hex = new char[16];
        char[] alphabet = "0123456789abcdef".toCharArray();
        for (int i = 0; i < 8; i++) {
            int b = digest[i] & 0xFF;
            hex[i * 2] = alphabet[b >>> 4];
            hex[i * 2 + 1] = alphabet[b & 0x0F];
        }
        return new String(hex);
    }

    private static MemorySegment sliceBytes(byte[] arr, int off, int len) {
        if (arr == null || len == 0) {
            if (arr != null && (off < 0 || off > arr.length)) {
                throw new IndexOutOfBoundsException();
            }
            return MemorySegment.NULL;
        }
        if (len < 0 || off < 0 || off > arr.length - len) {
            throw new IndexOutOfBoundsException();
        }
        MemorySegment seg = MemorySegment.ofArray(arr);
        return off == 0 ? seg : seg.asSlice(off, len);
    }

    private static MemorySegment segOrNull(int[] arr) {
        return arr == null || arr.length == 0 ? MemorySegment.NULL : MemorySegment.ofArray(arr);
    }

    private static MemorySegment segOrNull(long[] arr) {
        return arr == null || arr.length == 0 ? MemorySegment.NULL : MemorySegment.ofArray(arr);
    }

    /**
     * Per-thread heap segment views of the walker batch arrays. The engine reuses its arrays across
     * ticks, so re-wrapping happens only when an array grows; oversized burst arrays (> 512 KiB)
     * are wrapped transiently so {@code endTick()} shrinks are never pinned in ThreadLocal storage.
     */
    private static final class BatchSegments {
        private static final int MAX_RETAINED_SEGMENT_BYTES = 512 * 1024;
        final Object[] arrays = new Object[12];
        final MemorySegment[] segments = new MemorySegment[12];

        BatchSegments() {
            java.util.Arrays.fill(this.segments, MemorySegment.NULL);
        }

        MemorySegment of(int slot, double[] arr) {
            if (arr == null || arr.length == 0) {
                return MemorySegment.NULL;
            }
            if ((long) arr.length * Double.BYTES > MAX_RETAINED_SEGMENT_BYTES) {
                this.arrays[slot] = null;
                this.segments[slot] = MemorySegment.NULL;
                return MemorySegment.ofArray(arr);
            }
            if (this.arrays[slot] != arr) {
                MemorySegment seg = MemorySegment.ofArray(arr);
                this.segments[slot] = seg;
                this.arrays[slot] = arr;
            }
            return this.segments[slot];
        }

        MemorySegment of(int slot, int[] arr) {
            if (arr == null || arr.length == 0) {
                return MemorySegment.NULL;
            }
            if ((long) arr.length * Integer.BYTES > MAX_RETAINED_SEGMENT_BYTES) {
                this.arrays[slot] = null;
                this.segments[slot] = MemorySegment.NULL;
                return MemorySegment.ofArray(arr);
            }
            if (this.arrays[slot] != arr) {
                MemorySegment seg = MemorySegment.ofArray(arr);
                this.segments[slot] = seg;
                this.arrays[slot] = arr;
            }
            return this.segments[slot];
        }
    }

    /**
     * Per-thread identity-matched heap segment cache for high-frequency FFM calls ({@code simClipAabb},
     * {@code simAstarWalker}, {@code zlib*}, and {@code chunkWriteNetworkSection}). Eliminates per-call
     * {@code HeapMemorySegmentImpl} allocations on reusable thread-local scratch arrays while refusing
     * to pin arrays above {@link #MAX_CACHED_BYTES}.
     */
    private static final class CallSegments {
        private static final int MAX_CACHED_BYTES = 256 * 1024;
        static final int SLOT_CLIP_BB = 0;
        static final int SLOT_CLIP_DELTA = 1;
        static final int SLOT_ASTAR_OUT = 2;
        static final int SLOT_ZLIB_HDR = 3;
        static final int SLOT_ZLIB_SRC = 4;
        static final int SLOT_ZLIB_DST = 5;
        static final int SLOT_CHUNK_IDS = 6;
        static final int SLOT_CHUNK_OUT = 7;
        static final int SLOT_CHUNK_WORDS = 8;
        static final int SLOT_CHUNK_BYTES = 9;
        static final int SLOT_CHUNK_PAIRS = 10;
        static final int SLOT_CHUNK_PAIRS_OUT = 11;
        static final int SLOT_SYNC_WORDS = 12;
        static final int SLOT_SYNC_CLASSES = 13;
        static final int SLOT_CIPHER_BUF = 14;
        static final int SLOT_CHUNK_DST_WORDS = 15;
        static final int SLOT_CHUNK_EQUIV = 16;
        static final int SLOT_CHUNK_ORDER = 17;
        static final int SLOT_LIGHT_LUT = 18;
        static final int SLOT_LIGHT_IO = 19;
        static final int SLOT_LIGHT_TOP = 20;
        static final int SLOT_LIGHT_NL = 21;
        static final int SLOT_LIGHT_ND = 22;
        static final int SLOT_LIGHT_ZT = 23;
        static final int SLOT_HM_UNRESOLVED = 24;
        static final int SLOT_HM_HEIGHTS = 25;
        static final int SLOT_BL_SEC_META = 26;
        static final int SLOT_CIPHER_STATUS = 27;
        static final int SLOT_EXP_RES = 28;
        static final int SLOT_EXP_STAMP = 29;
        static final int SLOT_EXP_FORCES = 30;
        static final int SLOT_EXP_HITS = 31;
        static final int SLOT_SCAN_PAIRS = 32;
        static final int SLOT_SCAN_META = 33;
        static final int SLOT_COUNT = 34;

        final Object[] arrays = new Object[SLOT_COUNT];
        final MemorySegment[] segments = new MemorySegment[SLOT_COUNT];

        CallSegments() {
            java.util.Arrays.fill(this.segments, MemorySegment.NULL);
        }

        MemorySegment doubles(int slot, double[] arr, int minLen) {
            if (arr == null || arr.length < minLen) {
                throw new IndexOutOfBoundsException();
            }
            if (arr.length == 0) {
                return MemorySegment.NULL;
            }
            if ((long) arr.length * Double.BYTES > MAX_CACHED_BYTES) {
                return MemorySegment.ofArray(arr);
            }
            if (this.arrays[slot] != arr) {
                MemorySegment seg = MemorySegment.ofArray(arr);
                this.segments[slot] = seg;
                this.arrays[slot] = arr;
            }
            return this.segments[slot];
        }

        MemorySegment ints(int slot, int[] arr, int minLen) {
            if (arr == null || arr.length < minLen) {
                throw new IndexOutOfBoundsException();
            }
            if (arr.length == 0) {
                return MemorySegment.NULL;
            }
            if ((long) arr.length * Integer.BYTES > MAX_CACHED_BYTES) {
                return MemorySegment.ofArray(arr);
            }
            if (this.arrays[slot] != arr) {
                MemorySegment seg = MemorySegment.ofArray(arr);
                this.segments[slot] = seg;
                this.arrays[slot] = arr;
            }
            return this.segments[slot];
        }

        MemorySegment longs(int slot, long[] arr, int minLen) {
            if (arr == null || arr.length < minLen) {
                throw new IndexOutOfBoundsException();
            }
            if (arr.length == 0) {
                return MemorySegment.NULL;
            }
            if ((long) arr.length * Long.BYTES > MAX_CACHED_BYTES) {
                return MemorySegment.ofArray(arr);
            }
            if (this.arrays[slot] != arr) {
                MemorySegment seg = MemorySegment.ofArray(arr);
                this.segments[slot] = seg;
                this.arrays[slot] = arr;
            }
            return this.segments[slot];
        }

        MemorySegment bytes(int slot, byte[] arr, int off, int len) {
            if (arr == null || len == 0) {
                if (arr != null && (off < 0 || off > arr.length)) {
                    throw new IndexOutOfBoundsException();
                }
                return MemorySegment.NULL;
            }
            if (len < 0 || off < 0 || off > arr.length - len) {
                throw new IndexOutOfBoundsException();
            }
            MemorySegment base;
            if (arr.length > MAX_CACHED_BYTES) {
                base = MemorySegment.ofArray(arr);
            } else {
                if (this.arrays[slot] != arr) {
                    MemorySegment seg = MemorySegment.ofArray(arr);
                    this.segments[slot] = seg;
                    this.arrays[slot] = arr;
                }
                base = this.segments[slot];
            }
            return off == 0 ? base : base.asSlice(off, len);
        }
    }

    private static final ThreadLocal<BatchSegments> BATCH_SEGMENTS = ThreadLocal.withInitial(BatchSegments::new);
    private static final ThreadLocal<BatchSegments> PICKUP_SEGMENTS = ThreadLocal.withInitial(BatchSegments::new);
    private static final ThreadLocal<BatchSegments> FALLING_SEGMENTS = ThreadLocal.withInitial(BatchSegments::new);
    private static final ThreadLocal<BatchSegments> PROJ_SEGMENTS = ThreadLocal.withInitial(BatchSegments::new);
    private static final ThreadLocal<BatchSegments> TNT_SEGMENTS = ThreadLocal.withInitial(BatchSegments::new);
    private static final ThreadLocal<BatchSegments> JUMPER_SEGMENTS = ThreadLocal.withInitial(BatchSegments::new);
    private static final ThreadLocal<CallSegments> CALL_SEGMENTS = ThreadLocal.withInitial(CallSegments::new);

    private static MemorySegment segOrNull(double[] arr) {
        return arr == null || arr.length == 0 ? MemorySegment.NULL : MemorySegment.ofArray(arr);
    }

    @Override
    public int abiVersion() {
        return this.abi;
    }

    @Override
    public long features() {
        return this.feat;
    }

    @Override
    public long cpuCaps() {
        return this.caps;
    }

    @Override
    public String libraryPath() {
        return this.libPath;
    }

    // ---------- Zlib ----------

    @Override
    public int zlibCompressBound(int inLen, int format) {
        if (inLen < 0) {
            return ZLIB_ERR_INVALID_ARG;
        }
        int extra;
        switch (format) {
            case ZLIB_FMT_RAW -> extra = 64;
            case ZLIB_FMT_ZLIB -> extra = 80;
            case ZLIB_FMT_GZIP -> extra = 128;
            default -> {
                return ZLIB_ERR_INVALID_ARG;
            }
        }
        long n = inLen;
        long bound = n + (n >> 14) * 5L + extra;
        return bound > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) bound;
    }

    @Override
    public int zlibCompress(byte[] src, int srcOff, int srcLen, byte[] dst, int dstOff, int dstCap, int level, int format) {
        if (src != null && src == dst) {
            return ZLIB_ERR_INVALID_ARG;
        }
        try {
            CallSegments segs = CALL_SEGMENTS.get();
            return (int) this.mhZlibCompress.invokeExact(
                    segs.bytes(CallSegments.SLOT_ZLIB_SRC, src, srcOff, srcLen), srcLen,
                    segs.bytes(CallSegments.SLOT_ZLIB_DST, dst, dstOff, dstCap), dstCap,
                    level, format);
        } catch (Throwable t) {
            return ZLIB_ERR_INVALID_ARG;
        }
    }

    @Override
    public int zlibCompressToAddress(byte[] src, int srcOff, int srcLen, long dstAddr, int dstCap, int level, int format) {
        try {
            CallSegments segs = CALL_SEGMENTS.get();
            return (int) this.mhZlibCompress.invokeExact(
                    segs.bytes(CallSegments.SLOT_ZLIB_SRC, src, srcOff, srcLen), srcLen,
                    MemorySegment.ofAddress(dstAddr), dstCap,
                    level, format);
        } catch (Throwable t) {
            return ZLIB_ERR_INVALID_ARG;
        }
    }

    @Override
    public int zlibCompressPrefixed(byte[] hdr, int hdrLen, byte[] body, int bodyOff, int bodyLen,
                                    byte[] dst, int dstOff, int dstCap, int level, int format) {
        if (dst != null && (hdr == dst || body == dst)) {
            return ZLIB_ERR_INVALID_ARG;
        }
        try {
            CallSegments segs = CALL_SEGMENTS.get();
            return (int) this.mhZlibCompressPrefixed.invokeExact(
                    segs.bytes(CallSegments.SLOT_ZLIB_HDR, hdr, 0, hdrLen), hdrLen,
                    segs.bytes(CallSegments.SLOT_ZLIB_SRC, body, bodyOff, bodyLen), bodyLen,
                    segs.bytes(CallSegments.SLOT_ZLIB_DST, dst, dstOff, dstCap), dstCap,
                    level, format);
        } catch (Throwable t) {
            return ZLIB_ERR_INVALID_ARG;
        }
    }

    @Override
    public int zlibCompressPrefixedToAddress(byte[] hdr, int hdrLen, byte[] body, int bodyOff, int bodyLen,
                                             long dstAddr, int dstCap, int level, int format) {
        try {
            CallSegments segs = CALL_SEGMENTS.get();
            return (int) this.mhZlibCompressPrefixed.invokeExact(
                    segs.bytes(CallSegments.SLOT_ZLIB_HDR, hdr, 0, hdrLen), hdrLen,
                    segs.bytes(CallSegments.SLOT_ZLIB_SRC, body, bodyOff, bodyLen), bodyLen,
                    MemorySegment.ofAddress(dstAddr), dstCap,
                    level, format);
        } catch (Throwable t) {
            return ZLIB_ERR_INVALID_ARG;
        }
    }

    @Override
    public int zlibDecompress(byte[] src, int srcOff, int srcLen, byte[] dst, int dstOff, int dstCap, int format) {
        if (src != null && src == dst) {
            return ZLIB_ERR_INVALID_ARG;
        }
        try {
            CallSegments segs = CALL_SEGMENTS.get();
            return (int) this.mhZlibDecompress.invokeExact(
                    segs.bytes(CallSegments.SLOT_ZLIB_SRC, src, srcOff, srcLen), srcLen,
                    segs.bytes(CallSegments.SLOT_ZLIB_DST, dst, dstOff, dstCap), dstCap,
                    format);
        } catch (Throwable t) {
            return ZLIB_ERR_INVALID_ARG;
        }
    }

    @Override
    public int zlibDecompressFromAddress(long srcAddr, int srcLen, byte[] dst, int dstOff, int dstCap, int format) {
        try {
            CallSegments segs = CALL_SEGMENTS.get();
            return (int) this.mhZlibDecompress.invokeExact(
                    MemorySegment.ofAddress(srcAddr), srcLen,
                    segs.bytes(CallSegments.SLOT_ZLIB_DST, dst, dstOff, dstCap), dstCap,
                    format);
        } catch (Throwable t) {
            return ZLIB_ERR_INVALID_ARG;
        }
    }

    // ---------- Chunk ----------

    @Override
    public int chunkWriteNetworkSection(int[] srcWords, int srcWordsLen, int srcBits,
                                        int[] localNetIds, int paletteLen, int airNetId,
                                        byte[] out, int outOff, int outCap) {
        if (srcWords == null || localNetIds == null || out == null
                || srcWordsLen <= 0 || srcWordsLen > srcWords.length
                || paletteLen <= 0 || paletteLen > localNetIds.length
                || outCap <= 0) {
            return -1;
        }
        try {
            CallSegments segs = CALL_SEGMENTS.get();
            return (int) this.mhChunkWriteNet.invokeExact(
                    segs.ints(CallSegments.SLOT_CHUNK_WORDS, srcWords, srcWordsLen), srcWordsLen, srcBits,
                    segs.ints(CallSegments.SLOT_CHUNK_IDS, localNetIds, paletteLen), paletteLen, airNetId,
                    segs.bytes(CallSegments.SLOT_CHUNK_OUT, out, outOff, outCap), outCap);
        } catch (Throwable t) {
            return -1;
        }
    }

    @Override
    public int chunkReadWordsLeFromAddress(long srcAddr, int[] dstWords, int wordCount) {
        if (srcAddr == 0L || dstWords == null || wordCount < 0 || wordCount > dstWords.length) {
            return -1;
        }
        try {
            CallSegments segs = CALL_SEGMENTS.get();
            return (int) this.mhChunkReadWordsLe.invokeExact(
                    MemorySegment.ofAddress(srcAddr),
                    segs.ints(CallSegments.SLOT_CHUNK_WORDS, dstWords, wordCount),
                    wordCount);
        } catch (Throwable t) {
            return -1;
        }
    }

    @Override
    public int chunkReadWordsLeFromArray(byte[] srcBytes, int srcOff, int[] dstWords, int wordCount) {
        if (srcBytes == null || dstWords == null || wordCount < 0 || wordCount > dstWords.length) {
            return -1;
        }
        long byteLen = (long) wordCount * 4L;
        if (byteLen > Integer.MAX_VALUE) {
            return -1;
        }
        try {
            CallSegments segs = CALL_SEGMENTS.get();
            return (int) this.mhChunkReadWordsLe.invokeExact(
                    segs.bytes(CallSegments.SLOT_CHUNK_BYTES, srcBytes, srcOff, (int) byteLen),
                    segs.ints(CallSegments.SLOT_CHUNK_WORDS, dstWords, wordCount),
                    wordCount);
        } catch (Throwable t) {
            return -1;
        }
    }

    @Override
    public int chunkScanLeveldbSubchunkFromAddress(long srcAddr, int srcLen,
                                                   int expectedWords, int[] dstWords,
                                                   int maxPaletteScan, int[] outEndHashPairs, int[] outMeta2) {
        if (srcAddr == 0L || srcLen < 4 || expectedWords < 0 || maxPaletteScan < 0
                || outMeta2 == null || outMeta2.length < 2
                || (expectedWords > 0 && (dstWords == null || dstWords.length < expectedWords || dstWords == outMeta2))
                || (maxPaletteScan > 0 && (outEndHashPairs == null || outEndHashPairs.length < (long) maxPaletteScan * 2L
                        || outEndHashPairs == outMeta2 || outEndHashPairs == dstWords))) {
            return -1;
        }
        try {
            CallSegments segs = CALL_SEGMENTS.get();
            MemorySegment wordsSeg = expectedWords == 0
                    ? MemorySegment.NULL
                    : segs.ints(CallSegments.SLOT_CHUNK_WORDS, dstWords, expectedWords);
            MemorySegment pairsSeg = maxPaletteScan == 0
                    ? MemorySegment.NULL
                    : segs.ints(CallSegments.SLOT_SCAN_PAIRS, outEndHashPairs, maxPaletteScan * 2);
            return (int) this.mhChunkScanLeveldbSubchunk.invokeExact(
                    MemorySegment.ofAddress(srcAddr), srcLen,
                    expectedWords, wordsSeg,
                    maxPaletteScan, pairsSeg,
                    segs.ints(CallSegments.SLOT_SCAN_META, outMeta2, 2));
        } catch (Throwable t) {
            return -1;
        }
    }

    @Override
    public int chunkScanLeveldbSubchunkFromArray(byte[] srcBytes, int srcOff, int srcLen,
                                                 int expectedWords, int[] dstWords,
                                                 int maxPaletteScan, int[] outEndHashPairs, int[] outMeta2) {
        if (srcBytes == null || srcLen < 4 || expectedWords < 0 || maxPaletteScan < 0
                || outMeta2 == null || outMeta2.length < 2
                || (expectedWords > 0 && (dstWords == null || dstWords.length < expectedWords || dstWords == outMeta2))
                || (maxPaletteScan > 0 && (outEndHashPairs == null || outEndHashPairs.length < (long) maxPaletteScan * 2L
                        || outEndHashPairs == outMeta2 || outEndHashPairs == dstWords))) {
            return -1;
        }
        try {
            CallSegments segs = CALL_SEGMENTS.get();
            MemorySegment wordsSeg = expectedWords == 0
                    ? MemorySegment.NULL
                    : segs.ints(CallSegments.SLOT_CHUNK_WORDS, dstWords, expectedWords);
            MemorySegment pairsSeg = maxPaletteScan == 0
                    ? MemorySegment.NULL
                    : segs.ints(CallSegments.SLOT_SCAN_PAIRS, outEndHashPairs, maxPaletteScan * 2);
            return (int) this.mhChunkScanLeveldbSubchunk.invokeExact(
                    segs.bytes(CallSegments.SLOT_CHUNK_BYTES, srcBytes, srcOff, srcLen), srcLen,
                    expectedWords, wordsSeg,
                    maxPaletteScan, pairsSeg,
                    segs.ints(CallSegments.SLOT_SCAN_META, outMeta2, 2));
        } catch (Throwable t) {
            return -1;
        }
    }

    @Override
    public int chunkFillPairsCuboid(int[] srcWords, int srcWordsLen, int srcBits, boolean isPow2,
                                    long[] palettePairs, int paletteLen,
                                    int x0, int y0, int z0, int x1, int y1, int z1,
                                    long[] out, int base, int strideX, int strideZ) {
        if (srcWords == null || palettePairs == null || out == null || palettePairs == out
                || srcWordsLen <= 0 || srcWordsLen > srcWords.length
                || paletteLen <= 0 || paletteLen > palettePairs.length
                || (x0 | y0 | z0 | x1 | y1 | z1 | base | strideX | strideZ) < 0
                || x1 > 15 || y1 > 15 || z1 > 15
                || x0 > x1 || y0 > y1 || z0 > z1) {
            return -1;
        }
        long maxOutIdx = (long) base + (long) (x1 - x0) * strideX + (long) (z1 - z0) * strideZ + (long) (y1 - y0);
        if (maxOutIdx < 0L || maxOutIdx >= out.length) {
            return -1;
        }
        int requiredOut = (int) (maxOutIdx + 1L);
        try {
            CallSegments segs = CALL_SEGMENTS.get();
            return (int) this.mhChunkFillPairs.invokeExact(
                    segs.ints(CallSegments.SLOT_CHUNK_WORDS, srcWords, srcWordsLen), srcWordsLen, srcBits, isPow2 ? 1 : 0,
                    segs.longs(CallSegments.SLOT_CHUNK_PAIRS, palettePairs, paletteLen), paletteLen,
                    x0, y0, z0, x1, y1, z1,
                    segs.longs(CallSegments.SLOT_CHUNK_PAIRS_OUT, out, requiredOut), out.length, base, strideX, strideZ);
        } catch (Throwable t) {
            return -1;
        }
    }

    @Override
    public int chunkRepackWords(int[] srcWords, int srcWordsLen, int srcBits,
                                int[] dstWords, int dstWordsLen, int dstBits) {
        if (srcWords == null || dstWords == null || srcWords == dstWords
                || srcWordsLen <= 0 || srcWordsLen > srcWords.length
                || dstWordsLen <= 0 || dstWordsLen > dstWords.length) {
            return -1;
        }
        try {
            CallSegments segs = CALL_SEGMENTS.get();
            return (int) this.mhChunkRepackWords.invokeExact(
                    segs.ints(CallSegments.SLOT_CHUNK_WORDS, srcWords, srcWordsLen), srcWordsLen, srcBits,
                    segs.ints(CallSegments.SLOT_CHUNK_DST_WORDS, dstWords, dstWordsLen), dstWordsLen, dstBits);
        } catch (Throwable t) {
            return -1;
        }
    }

    @Override
    public int chunkCompactSection(int[] srcWords, int srcWordsLen, int srcBits,
                                   int[] equivalence, int paletteLen,
                                   int[] dstWords, int dstWordsCap,
                                   int[] dstOrder, int dstOrderCap) {
        if (srcWords == null || equivalence == null || dstWords == null || dstOrder == null
                || srcWords == dstWords || srcWords == dstOrder || equivalence == dstWords
                || equivalence == dstOrder || dstWords == dstOrder
                || srcWordsLen <= 0 || srcWordsLen > srcWords.length
                || paletteLen <= 0 || paletteLen > equivalence.length
                || dstWordsCap < 2048 || dstWordsCap > dstWords.length
                || dstOrderCap < Math.min(paletteLen, 4097) || dstOrderCap > dstOrder.length) {
            return -1;
        }
        try {
            CallSegments segs = CALL_SEGMENTS.get();
            return (int) this.mhChunkCompactSection.invokeExact(
                    segs.ints(CallSegments.SLOT_CHUNK_WORDS, srcWords, srcWordsLen), srcWordsLen, srcBits,
                    segs.ints(CallSegments.SLOT_CHUNK_EQUIV, equivalence, paletteLen), paletteLen,
                    segs.ints(CallSegments.SLOT_CHUNK_DST_WORDS, dstWords, dstWordsCap), dstWordsCap,
                    segs.ints(CallSegments.SLOT_CHUNK_ORDER, dstOrder, dstOrderCap), dstOrderCap);
        } catch (Throwable t) {
            return -1;
        }
    }

    @Override
    public int chunkSeedBlockLight(int[] srcWords, int srcWordsLen, int srcBits, int singletonIdx,
                                   byte[] palEmission, int palLen,
                                   int lyLo, int lyHi, int yOffsetFromMin, boolean hasExistingBl,
                                   byte[] blIo2048, int[] outQueue4096, int[] outMeta2) {
        if (palEmission == null || blIo2048 == null || outQueue4096 == null || outMeta2 == null
                || palEmission == blIo2048 || outQueue4096 == outMeta2
                || (srcWords != null && (srcWords == outQueue4096 || srcWords == outMeta2))
                || palLen <= 0 || palLen > palEmission.length
                || blIo2048.length < 2048 || outQueue4096.length < 4096 || outMeta2.length < 2
                || lyLo < 0 || lyHi > 15 || lyLo > lyHi) {
            return -1;
        }
        if (srcBits != 0 && (srcWords == null || srcWordsLen <= 0 || srcWordsLen > srcWords.length)) {
            return -1;
        }
        try {
            CallSegments segs = CALL_SEGMENTS.get();
            MemorySegment wordsSeg = srcBits == 0
                    ? MemorySegment.NULL
                    : segs.ints(CallSegments.SLOT_CHUNK_WORDS, srcWords, srcWordsLen);
            return (int) this.mhChunkSeedBlockLight.invokeExact(
                    wordsSeg, srcBits == 0 ? 0 : srcWordsLen, srcBits, singletonIdx,
                    segs.bytes(CallSegments.SLOT_LIGHT_LUT, palEmission, 0, palLen), palLen,
                    lyLo, lyHi, yOffsetFromMin, hasExistingBl ? 1 : 0,
                    segs.bytes(CallSegments.SLOT_LIGHT_IO, blIo2048, 0, 2048),
                    segs.ints(CallSegments.SLOT_CHUNK_ORDER, outQueue4096, 4096),
                    segs.ints(CallSegments.SLOT_CHUNK_IDS, outMeta2, 2));
        } catch (Throwable t) {
            return -1;
        }
    }

    @Override
    public int chunkPopulateSkyLight(int[] srcWords, int srcWordsLen, int srcBits, int singletonIdx,
                                     boolean skipAboveTop, boolean isEmptySection,
                                     byte[] palAttenuation, int palLen,
                                     int[] top256, int secBottom, int localLo, int localHi,
                                     int[] nextLight256, int[] nextDecrease256, int[] zeroTop256,
                                     byte[] skyIo2048) {
        if (top256 == null || nextLight256 == null || nextDecrease256 == null || zeroTop256 == null || skyIo2048 == null
                || top256.length < 256 || nextLight256.length < 256 || nextDecrease256.length < 256
                || zeroTop256.length < 256 || skyIo2048.length < 2048
                || localLo < 0 || localHi > 15 || localLo > localHi
                || top256 == nextLight256 || top256 == nextDecrease256 || top256 == zeroTop256
                || nextLight256 == nextDecrease256 || nextLight256 == zeroTop256
                || nextDecrease256 == zeroTop256
                || (palAttenuation != null && palAttenuation == skyIo2048)
                || (srcWords != null && (srcWords == top256 || srcWords == nextLight256
                        || srcWords == nextDecrease256 || srcWords == zeroTop256))) {
            return -1;
        }
        if (palAttenuation == null || palLen <= 0 || palLen > palAttenuation.length) {
            return -1;
        }
        if (!isEmptySection && srcBits != 0
                && (srcWords == null || srcWordsLen <= 0 || srcWordsLen > srcWords.length)) {
            return -1;
        }
        try {
            CallSegments segs = CALL_SEGMENTS.get();
            MemorySegment wordsSeg = (isEmptySection || srcBits == 0)
                    ? MemorySegment.NULL
                    : segs.ints(CallSegments.SLOT_CHUNK_WORDS, srcWords, srcWordsLen);
            MemorySegment palSeg = segs.bytes(CallSegments.SLOT_LIGHT_LUT, palAttenuation, 0, palLen);
            return (int) this.mhChunkPopulateSkyLight.invokeExact(
                    wordsSeg, (isEmptySection || srcBits == 0) ? 0 : srcWordsLen, srcBits, singletonIdx,
                    skipAboveTop ? 1 : 0, isEmptySection ? 1 : 0,
                    palSeg, palLen,
                    segs.ints(CallSegments.SLOT_LIGHT_TOP, top256, 256),
                    secBottom, localLo, localHi,
                    segs.ints(CallSegments.SLOT_LIGHT_NL, nextLight256, 256),
                    segs.ints(CallSegments.SLOT_LIGHT_ND, nextDecrease256, 256),
                    segs.ints(CallSegments.SLOT_LIGHT_ZT, zeroTop256, 256),
                    segs.bytes(CallSegments.SLOT_LIGHT_IO, skyIo2048, 0, 2048));
        } catch (Throwable t) {
            return -1;
        }
    }

    @Override
    public int chunkScanHeightMapSection(int[] srcWords, int srcWordsLen, int srcBits, int singletonIdx,
                                         byte[] palNonAir, int palLen,
                                         int secBaseY, int loY, int hiY,
                                         long[] unresolvedIo4, int[] heightsOut256) {
        if (palNonAir == null || unresolvedIo4 == null || heightsOut256 == null
                || palLen <= 0 || palLen > palNonAir.length
                || unresolvedIo4.length < 4 || heightsOut256.length < 256
                || loY < 0 || hiY > 15 || loY > hiY
                || (srcWords != null && srcWords == heightsOut256)) {
            return -1;
        }
        if (srcBits != 0 && (srcWords == null || srcWordsLen <= 0 || srcWordsLen > srcWords.length)) {
            return -1;
        }
        try {
            CallSegments segs = CALL_SEGMENTS.get();
            MemorySegment wordsSeg = srcBits == 0
                    ? MemorySegment.NULL
                    : segs.ints(CallSegments.SLOT_CHUNK_WORDS, srcWords, srcWordsLen);
            return (int) this.mhChunkScanHeightMapSection.invokeExact(
                    wordsSeg, srcBits == 0 ? 0 : srcWordsLen, srcBits, singletonIdx,
                    segs.bytes(CallSegments.SLOT_LIGHT_LUT, palNonAir, 0, palLen), palLen,
                    secBaseY, loY, hiY,
                    segs.longs(CallSegments.SLOT_HM_UNRESOLVED, unresolvedIo4, 4),
                    segs.ints(CallSegments.SLOT_HM_HEIGHTS, heightsOut256, 256));
        } catch (Throwable t) {
            return -1;
        }
    }

    @Override
    public long chunkPopulateBlockLight(int secCount, int[] secMeta,
                                        int[] allWords, int allWordsLen,
                                        byte[] allPal, int allPalLen,
                                        int airFilter,
                                        byte[] blIo, int blIoLen) {
        if (secCount <= 0 || secCount > 64 || secMeta == null || blIo == null
                || secMeta.length < secCount * 7
                || allWordsLen < 0 || (allWordsLen > 0 && (allWords == null || allWordsLen > allWords.length))
                || allPalLen < 0 || (allPalLen > 0 && (allPal == null || allPalLen > allPal.length))
                || blIoLen < secCount * 2048 || blIoLen > blIo.length
                || (allWords != null && allWords == secMeta)
                || (allPal != null && allPal == blIo)) {
            return -1L;
        }
        try {
            CallSegments segs = CALL_SEGMENTS.get();
            MemorySegment wordsSeg = allWordsLen == 0
                    ? MemorySegment.NULL
                    : segs.ints(CallSegments.SLOT_CHUNK_WORDS, allWords, allWordsLen);
            MemorySegment palSeg = allPalLen == 0
                    ? MemorySegment.NULL
                    : segs.bytes(CallSegments.SLOT_LIGHT_LUT, allPal, 0, allPalLen);
            return (long) this.mhChunkPopulateBlockLight.invokeExact(
                    secCount,
                    segs.ints(CallSegments.SLOT_BL_SEC_META, secMeta, secCount * 7),
                    wordsSeg, allWordsLen,
                    palSeg, allPalLen,
                    airFilter,
                    segs.bytes(CallSegments.SLOT_LIGHT_IO, blIo, 0, blIoLen), blIoLen);
        } catch (Throwable t) {
            return -1L;
        }
    }

    @Override
    public int chunkPackBiomeColumns2d(byte[] cols256,
                                       int[] dstWords, int dstWordsCap,
                                       int[] dstPal, int dstPalCap,
                                       int[] outMeta3) {
        if (cols256 == null || cols256.length < 256
                || dstPal == null || dstPalCap < 256 || dstPalCap > dstPal.length
                || outMeta3 == null || outMeta3.length < 3
                || dstPal == outMeta3
                || dstWordsCap < 0
                || (dstWordsCap > 0 && (dstWords == null || dstWordsCap > dstWords.length
                        || dstWords == dstPal || dstWords == outMeta3))) {
            return -1;
        }
        try {
            CallSegments segs = CALL_SEGMENTS.get();
            MemorySegment wordsSeg = dstWordsCap == 0
                    ? MemorySegment.NULL
                    : segs.ints(CallSegments.SLOT_CHUNK_DST_WORDS, dstWords, dstWordsCap);
            return (int) this.mhChunkPackBiomeColumns2d.invokeExact(
                    segs.bytes(CallSegments.SLOT_CHUNK_BYTES, cols256, 0, 256),
                    wordsSeg, dstWordsCap,
                    segs.ints(CallSegments.SLOT_CHUNK_ORDER, dstPal, dstPalCap), dstPalCap,
                    segs.ints(CallSegments.SLOT_CHUNK_IDS, outMeta3, 3));
        } catch (Throwable t) {
            return -1;
        }
    }

    @Override
    public int chunkWritePalettedSection(int headerByte,
                                         int[] words, int wordsLen,
                                         int[] palette, int paletteLen,
                                         byte[] dst, int dstOff, int dstCap) {
        if (dst == null || dstCap <= 0 || wordsLen < 0 || paletteLen < 0
                || (wordsLen > 0 && (words == null || wordsLen > words.length))
                || (paletteLen > 0 && (palette == null || paletteLen > palette.length))
                || (wordsLen > 0 && paletteLen > 0 && words == palette)) {
            return -1;
        }
        try {
            CallSegments segs = CALL_SEGMENTS.get();
            MemorySegment wordsSeg = wordsLen == 0
                    ? MemorySegment.NULL
                    : segs.ints(CallSegments.SLOT_CHUNK_WORDS, words, wordsLen);
            MemorySegment palSeg = paletteLen == 0
                    ? MemorySegment.NULL
                    : segs.ints(CallSegments.SLOT_CHUNK_IDS, palette, paletteLen);
            return (int) this.mhChunkWritePalettedSection.invokeExact(
                    headerByte,
                    wordsSeg, wordsLen,
                    palSeg, paletteLen,
                    segs.bytes(CallSegments.SLOT_CHUNK_OUT, dst, dstOff, dstCap), dstCap);
        } catch (Throwable t) {
            return -1;
        }
    }

    // ---------- Crypto ----------

    @Override
    public long cipherCreate(byte[] key32, boolean useCtr, boolean encrypt) {
        try {
            MemorySegment ptr = (MemorySegment) this.mhCipherCreate.invokeExact(
                    sliceBytes(key32, 0, key32 == null ? 0 : key32.length),
                    key32 == null ? 0 : key32.length,
                    useCtr ? 1 : 0,
                    encrypt ? 1 : 0);
            return ptr.address();
        } catch (Throwable t) {
            return 0L;
        }
    }

    @Override
    public void cipherDestroy(long handle) {
        if (handle == 0L) return;
        try {
            this.mhCipherDestroy.invokeExact(MemorySegment.ofAddress(handle));
        } catch (Throwable ignored) {
        }
    }

    @Override
    public int cipherEncryptFusedAddress(long handle, long bufAddr, int plaintextLen, long counter) {
        try {
            return (int) this.mhCipherEncrypt.invokeExact(
                    MemorySegment.ofAddress(handle),
                    MemorySegment.ofAddress(bufAddr),
                    plaintextLen, counter);
        } catch (Throwable t) {
            return -1;
        }
    }

    @Override
    public int cipherEncryptFusedArray(long handle, byte[] buf, int off, int plaintextLen, long counter) {
        if (buf == null || off < 0 || plaintextLen < 0 || plaintextLen > buf.length - 8 - off) {
            return -1;
        }
        try {
            CallSegments segs = CALL_SEGMENTS.get();
            return (int) this.mhCipherEncrypt.invokeExact(
                    MemorySegment.ofAddress(handle),
                    segs.bytes(CallSegments.SLOT_CIPHER_BUF, buf, off, plaintextLen + 8),
                    plaintextLen, counter);
        } catch (Throwable t) {
            return -1;
        }
    }

    @Override
    public int cipherCompressEncryptToAddress(long encHandle,
                                              byte[] hdr, int hdrLen,
                                              byte[] src, int srcOff, int srcLen,
                                              long dstAddr, int dstCap,
                                              int level, int format, int prefix, long counter) {
        if (encHandle == 0L || dstAddr == 0L || dstCap <= 0
                || hdrLen < 0 || (hdrLen > 0 && (hdr == null || hdrLen > hdr.length))
                || src == null || srcOff < 0 || srcLen < 0 || srcOff > src.length - srcLen) {
            return CIPHER_ERR_INVALID_ARG;
        }
        try {
            CallSegments segs = CALL_SEGMENTS.get();
            MemorySegment hdrSeg = hdrLen == 0
                    ? MemorySegment.NULL
                    : segs.bytes(CallSegments.SLOT_ZLIB_HDR, hdr, 0, hdrLen);
            MemorySegment srcSeg = segs.bytes(CallSegments.SLOT_ZLIB_SRC, src, srcOff, srcLen);
            return (int) this.mhCipherCompressEncrypt.invokeExact(
                    MemorySegment.ofAddress(encHandle),
                    hdrSeg, hdrLen,
                    srcSeg, srcLen,
                    MemorySegment.ofAddress(dstAddr), dstCap,
                    level, format, prefix, counter);
        } catch (Throwable t) {
            return CIPHER_ERR_INVALID_ARG;
        }
    }

    @Override
    public int cipherCompressEncryptToArray(long encHandle,
                                            byte[] hdr, int hdrLen,
                                            byte[] src, int srcOff, int srcLen,
                                            byte[] dst, int dstOff, int dstCap,
                                            int level, int format, int prefix, long counter) {
        if (encHandle == 0L || dst == null || dstOff < 0 || dstCap <= 0 || dstOff > dst.length - dstCap
                || hdrLen < 0 || (hdrLen > 0 && (hdr == null || hdrLen > hdr.length))
                || src == null || srcOff < 0 || srcLen < 0 || srcOff > src.length - srcLen
                || hdr == dst || src == dst) {
            return CIPHER_ERR_INVALID_ARG;
        }
        try {
            CallSegments segs = CALL_SEGMENTS.get();
            MemorySegment hdrSeg = hdrLen == 0
                    ? MemorySegment.NULL
                    : segs.bytes(CallSegments.SLOT_ZLIB_HDR, hdr, 0, hdrLen);
            MemorySegment srcSeg = segs.bytes(CallSegments.SLOT_ZLIB_SRC, src, srcOff, srcLen);
            return (int) this.mhCipherCompressEncrypt.invokeExact(
                    MemorySegment.ofAddress(encHandle),
                    hdrSeg, hdrLen,
                    srcSeg, srcLen,
                    segs.bytes(CallSegments.SLOT_CIPHER_BUF, dst, dstOff, dstCap), dstCap,
                    level, format, prefix, counter);
        } catch (Throwable t) {
            return CIPHER_ERR_INVALID_ARG;
        }
    }

    @Override
    public int cipherDecryptVerifyFusedAddress(long handle, long bufAddr, int totalLen, long counter) {
        try {
            return (int) this.mhCipherDecrypt.invokeExact(
                    MemorySegment.ofAddress(handle),
                    MemorySegment.ofAddress(bufAddr),
                    totalLen, counter);
        } catch (Throwable t) {
            return -1;
        }
    }

    @Override
    public int cipherDecryptVerifyFusedArray(long handle, byte[] buf, int off, int totalLen, long counter) {
        if (buf == null || off < 0 || totalLen < 0 || off > buf.length - totalLen) {
            return -1;
        }
        try {
            CallSegments segs = CALL_SEGMENTS.get();
            return (int) this.mhCipherDecrypt.invokeExact(
                    MemorySegment.ofAddress(handle),
                    segs.bytes(CallSegments.SLOT_CIPHER_BUF, buf, off, totalLen),
                    totalLen, counter);
        } catch (Throwable t) {
            return -1;
        }
    }

    @Override
    public int cipherDecryptVerifyDecompressAddress(long decHandle, long bufAddr, int totalLen, long counter,
                                                    boolean prefixed, int defaultFmt,
                                                    byte[] dst, int dstOff, int dstCap,
                                                    int[] outStatus2) {
        if (decHandle == 0L || bufAddr == 0L || totalLen < 8 || outStatus2 == null || outStatus2.length < 2
                || dst == null || dstOff < 0 || dstCap < 0 || dstOff > dst.length - dstCap) {
            return CIPHER_ERR_INVALID_ARG;
        }
        try {
            CallSegments segs = CALL_SEGMENTS.get();
            MemorySegment dstSeg = segs.bytes(CallSegments.SLOT_ZLIB_DST, dst, dstOff, dstCap);
            return (int) this.mhCipherDecryptDecompress.invokeExact(
                    MemorySegment.ofAddress(decHandle),
                    MemorySegment.ofAddress(bufAddr), totalLen, counter,
                    prefixed ? 1 : 0, defaultFmt,
                    dstSeg, dstCap,
                    segs.ints(CallSegments.SLOT_CIPHER_STATUS, outStatus2, 2));
        } catch (Throwable t) {
            return CIPHER_ERR_INVALID_ARG;
        }
    }

    @Override
    public int cipherDecryptVerifyDecompressArray(long decHandle, byte[] buf, int bufOff, int totalLen, long counter,
                                                  boolean prefixed, int defaultFmt,
                                                  byte[] dst, int dstOff, int dstCap,
                                                  int[] outStatus2) {
        if (decHandle == 0L || buf == null || bufOff < 0 || totalLen < 8 || bufOff > buf.length - totalLen
                || outStatus2 == null || outStatus2.length < 2
                || dst == null || dstOff < 0 || dstCap < 0 || dstOff > dst.length - dstCap
                || buf == dst) {
            return CIPHER_ERR_INVALID_ARG;
        }
        try {
            CallSegments segs = CALL_SEGMENTS.get();
            MemorySegment bufSeg = segs.bytes(CallSegments.SLOT_CIPHER_BUF, buf, bufOff, totalLen);
            MemorySegment dstSeg = segs.bytes(CallSegments.SLOT_ZLIB_DST, dst, dstOff, dstCap);
            return (int) this.mhCipherDecryptDecompress.invokeExact(
                    MemorySegment.ofAddress(decHandle),
                    bufSeg, totalLen, counter,
                    prefixed ? 1 : 0, defaultFmt,
                    dstSeg, dstCap,
                    segs.ints(CallSegments.SLOT_CIPHER_STATUS, outStatus2, 2));
        } catch (Throwable t) {
            return CIPHER_ERR_INVALID_ARG;
        }
    }

    // ---------- WorldMirror & Sim ----------

    @Override
    public long simWorldCreate() {
        try {
            MemorySegment ptr = (MemorySegment) this.mhWorldCreate.invokeExact();
            return ptr.address();
        } catch (Throwable t) {
            return 0L;
        }
    }

    @Override
    public void simWorldDestroy(long world) {
        if (world == 0L) return;
        try {
            this.mhWorldDestroy.invokeExact(MemorySegment.ofAddress(world));
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void simWorldClear(long world) {
        if (world == 0L) return;
        try {
            this.mhWorldClear.invokeExact(MemorySegment.ofAddress(world));
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void simWorldRemoveSection(long world, int cx, int cz, int sy) {
        if (world == 0L) return;
        try {
            this.mhWorldRemoveSection.invokeExact(MemorySegment.ofAddress(world), cx, cz, sy);
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void simWorldRemoveChunk(long world, int cx, int cz, int minSy, int maxSy) {
        if (world == 0L) return;
        try {
            this.mhWorldRemoveChunk.invokeExact(MemorySegment.ofAddress(world), cx, cz, minSy, maxSy);
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void simWorldFinalizeChunk(long world, int cx, int cz) {
        if (world == 0L) return;
        try {
            this.mhWorldFinalizeChunk.invokeExact(MemorySegment.ofAddress(world), cx, cz);
        } catch (Throwable ignored) {
        }
    }

    @Override
    public int simWorldSyncSingleton(long world, int cx, int cz, int sy, int version, byte cellClass) {
        if (world == 0L) return -1;
        try {
            return (int) this.mhWorldSyncSingleton.invokeExact(
                    MemorySegment.ofAddress(world), cx, cz, sy, version, cellClass);
        } catch (Throwable t) {
            return -1;
        }
    }

    @Override
    public int simWorldSyncPacked(long world, int cx, int cz, int sy, int version,
                                  int[] words, int wordsLen, int bits, boolean isPow2,
                                  byte[] palClasses, int palLen) {
        if (world == 0L || words == null || palClasses == null
                || wordsLen <= 0 || wordsLen > words.length
                || palLen <= 0 || palLen > palClasses.length) {
            return -1;
        }
        try {
            CallSegments segs = CALL_SEGMENTS.get();
            return (int) this.mhWorldSyncPacked.invokeExact(
                    MemorySegment.ofAddress(world), cx, cz, sy, version,
                    segs.ints(CallSegments.SLOT_SYNC_WORDS, words, wordsLen), wordsLen, bits, isPow2 ? 1 : 0,
                    segs.bytes(CallSegments.SLOT_SYNC_CLASSES, palClasses, 0, palLen), palLen);
        } catch (Throwable t) {
            return -1;
        }
    }

    @Override
    public int simClipAabb(long world, double[] bbIo6, double dx, double dy, double dz,
                           boolean yFirst, int worldMinY, int worldMaxY, double[] outDeltas3) {
        if (world == 0L || bbIo6 == null || bbIo6.length < 6
                || outDeltas3 == null || outDeltas3.length < 3
                || bbIo6 == outDeltas3) {
            return -1;
        }
        try {
            CallSegments segs = CALL_SEGMENTS.get();
            return (int) this.mhSimClipAabb.invokeExact(
                    MemorySegment.ofAddress(world),
                    segs.doubles(CallSegments.SLOT_CLIP_BB, bbIo6, 6),
                    dx, dy, dz, yFirst ? 1 : 0, worldMinY, worldMaxY,
                    segs.doubles(CallSegments.SLOT_CLIP_DELTA, outDeltas3, 3));
        } catch (Throwable t) {
            return -1;
        }
    }

    @Override
    public int simClearRay(long world, double fx, double fy, double fz, double tx, double ty, double tz) {
        if (world == 0L) return -1;
        try {
            return (int) this.mhSimClearRay.invokeExact(
                    MemorySegment.ofAddress(world), fx, fy, fz, tx, ty, tz);
        } catch (Throwable t) {
            return -1;
        }
    }

    private static boolean validWalkerBatchArrays(int first, int n, int yawStride,
                                                  double[] pos, double[] mot, double[] bb,
                                                  double[] target, double[] followPos, double[] params, double[] yaw,
                                                  int[] stayMove, int[] inFlags, int[] outFlags,
                                                  double[] players, int[] playerFlags, int nPlayers) {
        if (first < 0 || n < 0 || nPlayers < 0) {
            return false;
        }
        if (n > 0) {
            long end = (long) first + (long) n;
            if (pos == null || mot == null || bb == null || target == null || yaw == null
                    || stayMove == null || inFlags == null || outFlags == null) {
                return false;
            }
            if (pos.length < end * 3L || mot.length < end * 3L || bb.length < end * 6L
                    || target.length < end * 3L || yaw.length < end * (long) yawStride
                    || stayMove.length < end * 2L || inFlags.length < end || outFlags.length < end) {
                return false;
            }
            if (followPos != null && followPos.length < end * 3L) {
                return false;
            }
            if (params != null && params.length < end * 5L) {
                return false;
            }
            // Reject aliasing across mutable Rust &mut slices (and against shared & slices) to uphold Rust aliasing invariants.
            if (pos == mot || pos == bb || pos == target || pos == yaw || pos == followPos || pos == params || pos == players
                    || mot == bb || mot == target || mot == yaw || mot == followPos || mot == params || mot == players
                    || bb == target || bb == yaw || bb == followPos || bb == params || bb == players
                    || target == yaw || target == followPos || target == params || target == players
                    || yaw == followPos || yaw == params || yaw == players) {
                return false;
            }
            if (stayMove == inFlags || stayMove == outFlags || stayMove == playerFlags
                    || inFlags == outFlags || outFlags == playerFlags) {
                return false;
            }
        }
        if (nPlayers > 0) {
            if (players == null || playerFlags == null
                    || players.length < (long) nPlayers * 3L || playerFlags.length < nPlayers) {
                return false;
            }
        }
        return true;
    }

    @Override
    public int simStepWalkersBatch(long world, int first, int n,
                                   double[] pos, double[] mot, double[] bb,
                                   double[] target, double[] params, double[] yaw,
                                   int[] stayMove, int[] inFlags, int[] outFlags,
                                   double[] players, int[] playerFlags, int nPlayers,
                                   double activationRangeSq, int worldMinY, int worldMaxY,
                                   long tickRngSeed) {
        if (world == 0L || (n > 0 && params == null)
                || !validWalkerBatchArrays(first, n, 1, pos, mot, bb, target, null, params, yaw,
                        stayMove, inFlags, outFlags, players, playerFlags, nPlayers)) {
            return -1;
        }
        try {
            BatchSegments segs = BATCH_SEGMENTS.get();
            return (int) this.mhSimStepWalkers.invokeExact(
                    MemorySegment.ofAddress(world), first, n,
                    segs.of(0, pos), segs.of(1, mot), segs.of(2, bb),
                    segs.of(3, target), segs.of(4, params), segs.of(5, yaw),
                    segs.of(6, stayMove), segs.of(7, inFlags), segs.of(8, outFlags),
                    segs.of(9, players), segs.of(10, playerFlags), nPlayers,
                    activationRangeSq, worldMinY, worldMaxY, tickRngSeed);
        } catch (Throwable t) {
            return -1;
        }
    }

    @Override
    public int simStepWalkersBatchV2(long world, int first, int n,
                                     double[] pos, double[] mot, double[] bb,
                                     double[] target, double[] yaw,
                                     int[] stayMove, int[] inFlags, int[] outFlags,
                                     double[] players, int[] playerFlags, int nPlayers,
                                     long playersEpoch,
                                     double activationRangeSq, int worldMinY, int worldMaxY,
                                     long tickRngSeed) {
        if (world == 0L || !validWalkerBatchArrays(first, n, 3, pos, mot, bb, target, null, null, yaw,
                stayMove, inFlags, outFlags, players, playerFlags, nPlayers)) {
            return -1;
        }
        try {
            BatchSegments segs = BATCH_SEGMENTS.get();
            return (int) this.mhSimStepWalkersV2.invokeExact(
                    MemorySegment.ofAddress(world), first, n,
                    segs.of(0, pos), segs.of(1, mot), segs.of(2, bb),
                    segs.of(3, target), segs.of(4, yaw),
                    segs.of(5, stayMove), segs.of(6, inFlags), segs.of(7, outFlags),
                    segs.of(8, players), segs.of(9, playerFlags), nPlayers,
                    playersEpoch,
                    activationRangeSq, worldMinY, worldMaxY, tickRngSeed);
        } catch (Throwable t) {
            return -1;
        }
    }

    @Override
    public int simStepWalkersBatchV3(long world, int first, int n,
                                     double[] pos, double[] mot, double[] bb,
                                     double[] target, double[] followPos, double[] yaw,
                                     int[] stayMove, int[] inFlags, int[] outFlags,
                                     double[] players, int[] playerFlags, int nPlayers,
                                     long playersEpoch,
                                     double activationRangeSq, int worldMinY, int worldMaxY,
                                     long tickRngSeed) {
        if (world == 0L || !validWalkerBatchArrays(first, n, 3, pos, mot, bb, target, followPos, null, yaw,
                stayMove, inFlags, outFlags, players, playerFlags, nPlayers)) {
            return -1;
        }
        try {
            BatchSegments segs = BATCH_SEGMENTS.get();
            MemorySegment followSeg = followPos == null ? MemorySegment.NULL : segs.of(11, followPos);
            return (int) this.mhSimStepWalkersV3.invokeExact(
                    MemorySegment.ofAddress(world), first, n,
                    segs.of(0, pos), segs.of(1, mot), segs.of(2, bb),
                    segs.of(3, target), followSeg, segs.of(4, yaw),
                    segs.of(5, stayMove), segs.of(6, inFlags), segs.of(7, outFlags),
                    segs.of(8, players), segs.of(9, playerFlags), nPlayers,
                    playersEpoch,
                    activationRangeSq, worldMinY, worldMaxY, tickRngSeed);
        } catch (Throwable t) {
            return -1;
        }
    }

    @Override
    public int simStepPickupsBatch(long world, int first, int n,
                                   double[] pos, double[] mot, double[] bb,
                                   double[] ySize, double[] attract,
                                   int[] inFlags, int[] outFlags,
                                   int worldMinY, int worldMaxY) {
        if (world == 0L || first < 0 || n < 0) {
            return -1;
        }
        if (n > 0) {
            long end = (long) first + (long) n;
            if (pos == null || mot == null || bb == null || ySize == null || inFlags == null || outFlags == null
                    || pos.length < end * 3L || mot.length < end * 3L || bb.length < end * 6L
                    || ySize.length < end || inFlags.length < end || outFlags.length < end
                    || (attract != null && attract.length < end * 3L)) {
                return -1;
            }
            if (pos == mot || pos == bb || pos == ySize || pos == attract
                    || mot == bb || mot == ySize || mot == attract
                    || bb == ySize || bb == attract
                    || ySize == attract
                    || inFlags == outFlags) {
                return -1;
            }
        }
        try {
            BatchSegments segs = PICKUP_SEGMENTS.get();
            MemorySegment attractSeg = attract == null ? MemorySegment.NULL : segs.of(4, attract);
            return (int) this.mhSimStepPickups.invokeExact(
                    MemorySegment.ofAddress(world), first, n,
                    segs.of(0, pos), segs.of(1, mot), segs.of(2, bb),
                    segs.of(3, ySize), attractSeg,
                    segs.of(5, inFlags), segs.of(6, outFlags),
                    worldMinY, worldMaxY);
        } catch (Throwable t) {
            return -1;
        }
    }

    @Override
    public int simStepFallingBlocksBatch(long world, int first, int n,
                                         double[] pos, double[] mot, double[] bb,
                                         double[] ySize, double[] clippedOut,
                                         int[] aliveTime, int[] inFlags, int[] outFlags,
                                         int worldMinY, int worldMaxY,
                                         int dimMinHeight, int dimMaxHeight) {
        if (world == 0L || first < 0 || n < 0) {
            return -1;
        }
        if (n > 0) {
            long end = (long) first + (long) n;
            if (pos == null || mot == null || bb == null || ySize == null || clippedOut == null
                    || aliveTime == null || inFlags == null || outFlags == null
                    || pos.length < end * 3L || mot.length < end * 3L || bb.length < end * 6L
                    || ySize.length < end || clippedOut.length < end * 3L
                    || aliveTime.length < end || inFlags.length < end || outFlags.length < end) {
                return -1;
            }
            if (pos == mot || pos == bb || pos == ySize || pos == clippedOut
                    || mot == bb || mot == ySize || mot == clippedOut
                    || bb == ySize || bb == clippedOut
                    || ySize == clippedOut
                    || aliveTime == outFlags || inFlags == outFlags) {
                return -1;
            }
        }
        try {
            BatchSegments segs = FALLING_SEGMENTS.get();
            return (int) this.mhSimStepFallingBlocks.invokeExact(
                    MemorySegment.ofAddress(world), first, n,
                    segs.of(0, pos), segs.of(1, mot), segs.of(2, bb),
                    segs.of(3, ySize), segs.of(4, clippedOut),
                    segs.of(5, aliveTime), segs.of(6, inFlags), segs.of(7, outFlags),
                    worldMinY, worldMaxY, dimMinHeight, dimMaxHeight);
        } catch (Throwable t) {
            return -1;
        }
    }

    @Override
    public int simStepProjectilesBatch(long world, int first, int n,
                                       double[] pos, double[] mot, double[] bb,
                                       double[] ySize, double[] rot,
                                       int[] hitBlock, int[] inFlags, int[] outFlags,
                                       int worldMinY, int worldMaxY) {
        if (world == 0L || first < 0 || n < 0) {
            return -1;
        }
        if (n > 0) {
            long end = (long) first + (long) n;
            if (pos == null || mot == null || bb == null || ySize == null || rot == null
                    || inFlags == null || outFlags == null
                    || pos.length < end * 3L || mot.length < end * 3L || bb.length < end * 6L
                    || ySize.length < end || rot.length < end * 2L
                    || inFlags.length < end || outFlags.length < end
                    || (hitBlock != null && hitBlock.length < end * 3L)) {
                return -1;
            }
            if (pos == mot || pos == bb || pos == ySize || pos == rot
                    || mot == bb || mot == ySize || mot == rot
                    || bb == ySize || bb == rot
                    || ySize == rot
                    || hitBlock == outFlags || inFlags == outFlags) {
                return -1;
            }
        }
        try {
            BatchSegments segs = PROJ_SEGMENTS.get();
            MemorySegment hitSeg = hitBlock == null ? MemorySegment.NULL : segs.of(5, hitBlock);
            return (int) this.mhSimStepProjectiles.invokeExact(
                    MemorySegment.ofAddress(world), first, n,
                    segs.of(0, pos), segs.of(1, mot), segs.of(2, bb),
                    segs.of(3, ySize), segs.of(4, rot),
                    hitSeg, segs.of(6, inFlags), segs.of(7, outFlags),
                    worldMinY, worldMaxY);
        } catch (Throwable t) {
            return -1;
        }
    }

    @Override
    public int simStepTntBatch(long world, int first, int n,
                               double[] pos, double[] mot, double[] bb,
                               double[] ySize, double[] clippedOut,
                               int[] inFlags, int[] outFlags,
                               int worldMinY, int worldMaxY) {
        if (world == 0L || first < 0 || n < 0) {
            return -1;
        }
        if (n > 0) {
            long end = (long) first + (long) n;
            if (pos == null || mot == null || bb == null || ySize == null || clippedOut == null
                    || inFlags == null || outFlags == null
                    || pos.length < end * 3L || mot.length < end * 3L || bb.length < end * 6L
                    || ySize.length < end || clippedOut.length < end * 3L
                    || inFlags.length < end || outFlags.length < end) {
                return -1;
            }
            if (pos == mot || pos == bb || pos == ySize || pos == clippedOut
                    || mot == bb || mot == ySize || mot == clippedOut
                    || bb == ySize || bb == clippedOut
                    || ySize == clippedOut
                    || inFlags == outFlags) {
                return -1;
            }
        }
        try {
            BatchSegments segs = TNT_SEGMENTS.get();
            return (int) this.mhSimStepTnt.invokeExact(
                    MemorySegment.ofAddress(world), first, n,
                    segs.of(0, pos), segs.of(1, mot), segs.of(2, bb),
                    segs.of(3, ySize), segs.of(4, clippedOut),
                    segs.of(5, inFlags), segs.of(6, outFlags),
                    worldMinY, worldMaxY);
        } catch (Throwable t) {
            return -1;
        }
    }

    @Override
    public int simStepJumpersBatch(long world, int first, int n,
                                   double[] pos, double[] mot, double[] bb,
                                   double[] target, double[] followPos, double[] yaw,
                                   int[] stayMove, int[] inFlags, int[] outFlags,
                                   double[] players, int[] playerFlags, int nPlayers,
                                   long playersEpoch,
                                   double activationRangeSq, int worldMinY, int worldMaxY,
                                   long tickRngSeed) {
        if (world == 0L || !validWalkerBatchArrays(first, n, 1, pos, mot, bb, target, followPos, null, yaw,
                stayMove, inFlags, outFlags, players, playerFlags, nPlayers)) {
            return -1;
        }
        try {
            BatchSegments segs = JUMPER_SEGMENTS.get();
            MemorySegment followSeg = followPos == null ? MemorySegment.NULL : segs.of(11, followPos);
            return (int) this.mhSimStepJumpers.invokeExact(
                    MemorySegment.ofAddress(world), first, n,
                    segs.of(0, pos), segs.of(1, mot), segs.of(2, bb),
                    segs.of(3, target), followSeg, segs.of(4, yaw),
                    segs.of(5, stayMove), segs.of(6, inFlags), segs.of(7, outFlags),
                    segs.of(8, players), segs.of(9, playerFlags), nPlayers,
                    playersEpoch,
                    activationRangeSq, worldMinY, worldMaxY, tickRngSeed);
        } catch (Throwable t) {
            return -1;
        }
    }

    @Override
    public int simSweepSlenderProjectile(long world,
                                         double origMinX, double origMinY, double origMinZ,
                                         double origMaxX, double origMaxY, double origMaxZ,
                                         double stepX, double stepY, double stepZ,
                                         int worldMinY, int worldMaxY) {
        if (world == 0L) {
            return -1;
        }
        try {
            return (int) this.mhSimSweepSlenderProjectile.invokeExact(
                    MemorySegment.ofAddress(world),
                    origMinX, origMinY, origMinZ,
                    origMaxX, origMaxY, origMaxZ,
                    stepX, stepY, stepZ,
                    worldMinY, worldMaxY);
        } catch (Throwable t) {
            return -1;
        }
    }

    @Override
    public int simAstarWalker(long world, int sx, int sy, int sz, int gx, int gy, int gz,
                              int maxSearchNodes, int[] outXyz, int maxWaypoints) {
        if (world == 0L || outXyz == null || maxWaypoints <= 0 || outXyz.length < (long) maxWaypoints * 3L) {
            return -1;
        }
        try {
            CallSegments segs = CALL_SEGMENTS.get();
            return (int) this.mhSimAstarWalker.invokeExact(
                    MemorySegment.ofAddress(world),
                    sx, sy, sz, gx, gy, gz,
                    maxSearchNodes,
                    segs.ints(CallSegments.SLOT_ASTAR_OUT, outXyz, maxWaypoints * 3),
                    maxWaypoints);
        } catch (Throwable t) {
            return -1;
        }
    }

    @Override
    public int simAstarSafeWalker(long world, int sx, int sy, int sz, int gx, int gy, int gz,
                                  int needTwoHigh, int maxSearchNodes, int[] outXyz, int maxWaypoints) {
        if (world == 0L || outXyz == null || maxWaypoints <= 0 || outXyz.length < (long) maxWaypoints * 3L) {
            return -1;
        }
        try {
            CallSegments segs = CALL_SEGMENTS.get();
            return (int) this.mhSimAstarSafeWalker.invokeExact(
                    MemorySegment.ofAddress(world),
                    sx, sy, sz, gx, gy, gz,
                    needTwoHigh, maxSearchNodes,
                    segs.ints(CallSegments.SLOT_ASTAR_OUT, outXyz, maxWaypoints * 3),
                    maxWaypoints);
        } catch (Throwable t) {
            return -1;
        }
    }

    @Override
    public int simExplosionRays(double sourceX, double sourceY, double sourceZ,
                                double rayDecay, int minBlockY, int maxBlockY,
                                int originX, int originY, int originZ, int genId,
                                double[] denseRes32768, int[] hitStamp32768,
                                double[] rayForces1352, int[] outHits, int outHitsCap) {
        if (denseRes32768 == null || denseRes32768.length < 32768
                || hitStamp32768 == null || hitStamp32768.length < 32768
                || rayForces1352 == null || rayForces1352.length < 1352
                || outHits == null || outHitsCap <= 0 || outHitsCap > outHits.length
                || denseRes32768 == rayForces1352 || hitStamp32768 == outHits) {
            return -1;
        }
        try {
            CallSegments segs = CALL_SEGMENTS.get();
            return (int) this.mhSimExplosionRays.invokeExact(
                    sourceX, sourceY, sourceZ,
                    rayDecay, minBlockY, maxBlockY,
                    originX, originY, originZ, genId,
                    segs.doubles(CallSegments.SLOT_EXP_RES, denseRes32768, 32768),
                    segs.ints(CallSegments.SLOT_EXP_STAMP, hitStamp32768, 32768),
                    segs.doubles(CallSegments.SLOT_EXP_FORCES, rayForces1352, 1352),
                    segs.ints(CallSegments.SLOT_EXP_HITS, outHits, outHitsCap),
                    outHitsCap);
        } catch (Throwable t) {
            return -1;
        }
    }

    @Override
    public int worldgenOctavesD(int[] perms, double[] coords, int octaves,
                                double[] out,
                                int xOffset, int yOffset, int zOffset,
                                int xSize, int ySize, int zSize,
                                double xScale, double yScale, double zScale) {
        if (perms == null || coords == null || out == null || coords == out
                || octaves <= 0 || octaves > 64
                || xSize <= 0 || ySize <= 0 || zSize <= 0
                || xSize > 65536 || ySize > 65536 || zSize > 65536) {
            return -1;
        }
        long xy = (long) xSize * (long) ySize;
        if (xy > 65536L) {
            return -1;
        }
        long total = xy * (long) zSize;
        if (total <= 0L || total > 65536L
                || perms.length < (long) octaves * 512L
                || coords.length < (long) octaves * 3L
                || out.length < total) {
            return -1;
        }
        try {
            return (int) this.mhWorldgenOctavesD.invokeExact(
                    segOrNull(perms), segOrNull(coords), octaves,
                    segOrNull(out),
                    xOffset, yOffset, zOffset,
                    xSize, ySize, zSize,
                    xScale, yScale, zScale);
        } catch (Throwable t) {
            return -1;
        }
    }
}
