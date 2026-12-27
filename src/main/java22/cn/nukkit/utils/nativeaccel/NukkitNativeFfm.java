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
final class NukkitNativeFfm extends NukkitNativeBackend {

    private final String libPath;
    private final int abi;
    private final long feat;
    private final long caps;

    private final MethodHandle mhZlibCompress;
    private final MethodHandle mhZlibCompressPrefixed;
    private final MethodHandle mhZlibDecompress;

    private final MethodHandle mhChunkWriteNet;
    private final MethodHandle mhChunkReadWordsLe;
    private final MethodHandle mhChunkRepackWords;
    private final MethodHandle mhChunkCompactSection;
    private final MethodHandle mhChunkPopulateSkyLight;
    private final MethodHandle mhChunkScanHeightMapSection;
    private final MethodHandle mhChunkPackBiomeColumns2d;
    private final MethodHandle mhChunkWritePalettedSection;

    private final MethodHandle mhCipherCreate;
    private final MethodHandle mhCipherDestroy;
    private final MethodHandle mhCipherEncrypt;
    private final MethodHandle mhCipherCompressEncrypt;
    private final MethodHandle mhCipherDecrypt;

    private final MethodHandle mhWorldCreate;
    private final MethodHandle mhWorldDestroy;
    private final MethodHandle mhWorldRemoveChunk;
    private final MethodHandle mhWorldFinalizeChunk;
    private final MethodHandle mhWorldSyncSingleton;
    private final MethodHandle mhWorldSyncPacked;
    private final MethodHandle mhSimClipAabb;
    private final MethodHandle mhSimSweepSlenderProjectile;
    private final MethodHandle mhSimAstarWalker;
    private final MethodHandle mhSimExplosionRays;
    private final MethodHandle mhWorldgenOctavesD;
    private final MethodHandle mhChunkComputeHiddenOresMask64;
    private final MethodHandle mhChunkWriteNetXray64;
    private final MethodHandle mhChunkWriteBiomes3dBatch;
    private final MethodHandle mhWorldgenOverworldTerrain;
    private final MethodHandle mhSimSpatialCollidePairs;
    private final MethodHandle mhSimFilterCollidingBoxes;
    private final MethodHandle mhSimRaycastAabbBatch;
    private final MethodHandle mhSimAmanatidesWooWall;
    private final MethodHandle mhNetEncodeMoveDeltaBatch;
    private final MethodHandle mhNetEncodeMoveAbsBatch;
    private final MethodHandle mhNetEncodeMotionBatch;
    private final MethodHandle mhNetFrameVaruintSlices;
    private final MethodHandle mhNbtTranscode;
    private final MethodHandle mhVoxelBuildTerrainProfile;
    private final MethodHandle mhWorldgenOverworldClimateSamples;
    private final MethodHandle mhWorldgenOverworldBiomes3d;
    private final MethodHandle mhWorldgenCarveCaves;
    private final MethodHandle mhWorldgenOreVeinCoords;
    private final MethodHandle mhWorldgenNetherChunk;
    private final MethodHandle mhChunkUnpackBlastResistances;
    private final MethodHandle mhSimLiquidFlowDirections;
    private final MethodHandle mhSimMatchInventorySlots;
    private final MethodHandle mhSnappyUncompressedLen;
    private final MethodHandle mhHashXxh64;
    private final MethodHandle mhChunkProjectSubchunkHeightmap;
    private final MethodHandle mhChunkWriteStorageWords;
    private final MethodHandle mhChunkWriteData3dBatch;
    private final MethodHandle mhChunkReadData3dBatch;
    private final MethodHandle mhWorldSyncChunkBatch;
    private final MethodHandle mhNetEncodeEntityMetadata;
    private final MethodHandle mhGzipUncompressedLen;
    private final MethodHandle mhNetDecodePlayerAuthInputBatch;
    private final MethodHandle mhNetScanVaruintBatch;
    private final MethodHandle mhCipherDecryptDecompressScan;
    private final MethodHandle mhCryptoEs384Verify;
    private final MethodHandle mhCryptoEs384Sign;
    private final MethodHandle mhCryptoP384EcdhSha256;
    private final MethodHandle mhCryptoSkinFingerprintSha256;
    private final MethodHandle mhRgbaIsFullyTransparent;
    private final MethodHandle mhChunkUpdateBlockLightLocal;
    private final MethodHandle mhChunkOrderPlayerView;
    private final MethodHandle mhNbtParseTape;
    private final MethodHandle mhChunkCheckPaletteMaskBox;

    NukkitNativeFfm() throws Throwable {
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
        this.mhChunkWriteNet = bind(linker, lookup, "nukkit_chunk_write_network_section_at",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT),
                criticalHeap);
        this.mhChunkReadWordsLe = bind(linker, lookup, "nukkit_chunk_read_words_le",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_INT),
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

        // WorldMirror & Sim
        this.mhWorldCreate = bind(linker, lookup, "nukkit_sim_world_create",
                FunctionDescriptor.of(ValueLayout.ADDRESS));
        this.mhWorldDestroy = bind(linker, lookup, "nukkit_sim_world_destroy",
                FunctionDescriptor.ofVoid(ValueLayout.ADDRESS));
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

        // ABI v11: 3D Anti-Xray64, 3D Biomes Batch, Fused OverworldTerrain, Spatial SAP & Raycast, Network Batch, NBT, Voxel
        this.mhChunkComputeHiddenOresMask64 = bind(linker, lookup, "nukkit_chunk_compute_hidden_ores_mask64",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS),
                criticalHeap);
        this.mhChunkWriteNetXray64 = bind(linker, lookup, "nukkit_chunk_write_network_section_xray64_at",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT),
                criticalHeap);
        this.mhChunkWriteBiomes3dBatch = bind(linker, lookup, "nukkit_chunk_write_biomes_3d_batch_at",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_INT, ValueLayout.ADDRESS,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT),
                criticalHeap);
        this.mhWorldgenOverworldTerrain = bind(linker, lookup, "nukkit_worldgen_overworld_terrain",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS),
                criticalHeap);
        this.mhSimSpatialCollidePairs = bind(linker, lookup, "nukkit_sim_spatial_collide_pairs",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_DOUBLE,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT),
                criticalHeap);
        this.mhSimFilterCollidingBoxes = bind(linker, lookup, "nukkit_sim_filter_colliding_boxes",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_DOUBLE, ValueLayout.JAVA_DOUBLE, ValueLayout.JAVA_DOUBLE,
                        ValueLayout.JAVA_DOUBLE, ValueLayout.JAVA_DOUBLE, ValueLayout.JAVA_DOUBLE,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_DOUBLE,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT),
                criticalHeap);
        this.mhSimRaycastAabbBatch = bind(linker, lookup, "nukkit_sim_raycast_aabb_batch",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_DOUBLE, ValueLayout.JAVA_DOUBLE, ValueLayout.JAVA_DOUBLE,
                        ValueLayout.JAVA_DOUBLE, ValueLayout.JAVA_DOUBLE, ValueLayout.JAVA_DOUBLE,
                        ValueLayout.JAVA_DOUBLE, ValueLayout.JAVA_DOUBLE,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT),
                criticalHeap);
        this.mhSimAmanatidesWooWall = bind(linker, lookup, "nukkit_sim_amanatides_woo_wall",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS,
                        ValueLayout.JAVA_DOUBLE, ValueLayout.JAVA_DOUBLE, ValueLayout.JAVA_DOUBLE,
                        ValueLayout.JAVA_DOUBLE, ValueLayout.JAVA_DOUBLE, ValueLayout.JAVA_DOUBLE,
                        ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS),
                criticalHeap);
        this.mhNetEncodeMoveDeltaBatch = bind(linker, lookup, "nukkit_net_encode_move_delta_batch",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                        ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS),
                criticalHeap);
        this.mhNetEncodeMoveAbsBatch = bind(linker, lookup, "nukkit_net_encode_move_abs_batch",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                        ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS),
                criticalHeap);
        this.mhNetEncodeMotionBatch = bind(linker, lookup, "nukkit_net_encode_motion_batch",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                        ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS),
                criticalHeap);
        this.mhNetFrameVaruintSlices = bind(linker, lookup, "nukkit_net_frame_varuint_slices",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT),
                criticalHeap);
        this.mhNbtTranscode = bind(linker, lookup, "nukkit_nbt_transcode",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS),
                criticalHeap);
        this.mhVoxelBuildTerrainProfile = bind(linker, lookup, "nukkit_voxel_build_terrain_profile",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                        ValueLayout.ADDRESS),
                criticalHeap);

        // ABI v12: OverworldClimate + 3D Cave Biomes + Caves + Ores + Nether + Liquid Flow + Explosion Unpack + Hopper Match
        this.mhWorldgenOverworldClimateSamples = bind(linker, lookup, "nukkit_worldgen_overworld_climate_samples",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS),
                criticalHeap);
        this.mhWorldgenOverworldBiomes3d = bind(linker, lookup, "nukkit_worldgen_overworld_biomes_3d",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT),
                criticalHeap);
        this.mhWorldgenCarveCaves = bind(linker, lookup, "nukkit_worldgen_carve_caves",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT),
                criticalHeap);
        this.mhWorldgenOreVeinCoords = bind(linker, lookup, "nukkit_worldgen_ore_vein_coords",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS),
                criticalHeap);
        this.mhWorldgenNetherChunk = bind(linker, lookup, "nukkit_worldgen_nether_chunk",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS),
                criticalHeap);
        this.mhChunkUnpackBlastResistances = bind(linker, lookup, "nukkit_chunk_unpack_blast_resistances",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS),
                criticalHeap);
        this.mhSimLiquidFlowDirections = bind(linker, lookup, "nukkit_sim_liquid_flow_directions",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT),
                criticalHeap);
        this.mhSimMatchInventorySlots = bind(linker, lookup, "nukkit_sim_match_inventory_slots",
                FunctionDescriptor.of(ValueLayout.JAVA_LONG,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT),
                criticalHeap);

        // ABI v13: Pure-Rust Snappy, xxHash64, SubChunk HeightMap, LevelDB Storage Words & Data3d, WorldMirror Chunk Batch, EntityMetadata
        this.mhSnappyUncompressedLen = bind(linker, lookup, "nukkit_snappy_uncompressed_len",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT),
                criticalHeap);
        this.mhHashXxh64 = bind(linker, lookup, "nukkit_hash_xxh64",
                FunctionDescriptor.of(ValueLayout.JAVA_LONG,
                        ValueLayout.JAVA_LONG, ValueLayout.ADDRESS, ValueLayout.JAVA_INT),
                criticalHeap);
        this.mhChunkProjectSubchunkHeightmap = bind(linker, lookup, "nukkit_chunk_project_subchunk_heightmap",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.ADDRESS),
                criticalHeap);
        this.mhChunkWriteStorageWords = bind(linker, lookup, "nukkit_chunk_write_storage_words",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT),
                criticalHeap);
        this.mhChunkWriteData3dBatch = bind(linker, lookup, "nukkit_chunk_write_data3d_batch",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS,
                        ValueLayout.JAVA_INT, ValueLayout.ADDRESS,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT),
                criticalHeap);
        this.mhChunkReadData3dBatch = bind(linker, lookup, "nukkit_chunk_read_data3d_batch",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT),
                criticalHeap);
        this.mhWorldSyncChunkBatch = bind(linker, lookup, "nukkit_sim_world_sync_chunk_batch",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_INT, ValueLayout.ADDRESS,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_INT),
                criticalHeap);
        this.mhNetEncodeEntityMetadata = bind(linker, lookup, "nukkit_net_encode_entity_metadata",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT),
                criticalHeap);

        // ABI v14: Zero-Slice RFC 1952 GZIP Inspector, Batch PlayerAuthInput & BatchPacket Decoders
        this.mhGzipUncompressedLen = bind(linker, lookup, "nukkit_gzip_uncompressed_len",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT),
                criticalHeap);
        this.mhNetDecodePlayerAuthInputBatch = bind(linker, lookup, "nukkit_net_decode_player_auth_input_batch",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_INT, ValueLayout.ADDRESS,
                        ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS),
                criticalHeap);
        this.mhNetScanVaruintBatch = bind(linker, lookup, "nukkit_net_scan_varuint_batch",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_INT, ValueLayout.ADDRESS),
                criticalHeap);

        // ABI v15: Fused Inbound Decrypt+Decompress+Scan, NIST P-384 ES384/ECDH & Skin SHA-256/RGBA
        this.mhCipherDecryptDecompressScan = bind(linker, lookup, "nukkit_cipher_decrypt_verify_decompress_scan",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS),
                criticalHeap);
        this.mhCryptoEs384Verify = bind(linker, lookup, "nukkit_crypto_es384_verify",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT),
                criticalHeap);
        this.mhCryptoEs384Sign = bind(linker, lookup, "nukkit_crypto_es384_sign",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS),
                criticalHeap);
        this.mhCryptoP384EcdhSha256 = bind(linker, lookup, "nukkit_crypto_p384_ecdh_sha256",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS),
                criticalHeap);
        this.mhCryptoSkinFingerprintSha256 = bind(linker, lookup, "nukkit_crypto_skin_fingerprint_sha256",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS),
                criticalHeap);
        this.mhRgbaIsFullyTransparent = bind(linker, lookup, "nukkit_rgba_is_fully_transparent",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT),
                criticalHeap);
        this.mhChunkUpdateBlockLightLocal = bind(linker, lookup, "nukkit_chunk_update_block_light_local",
                FunctionDescriptor.of(ValueLayout.JAVA_LONG,
                        ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT),
                criticalHeap);
        this.mhChunkOrderPlayerView = bind(linker, lookup, "nukkit_chunk_order_player_view",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_INT, ValueLayout.JAVA_DOUBLE, ValueLayout.JAVA_DOUBLE, ValueLayout.JAVA_DOUBLE,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS),
                criticalHeap);
        this.mhNbtParseTape = bind(linker, lookup, "nukkit_nbt_parse_tape_at",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS),
                criticalHeap);
        this.mhChunkCheckPaletteMaskBox = bind(linker, lookup, "nukkit_chunk_check_palette_mask_box",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_LONG,
                        ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT),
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
            if (Files.isSymbolicLink(p) || !Files.isRegularFile(p, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                throw new IOException("nukkit.native.lib is missing or a symlink: " + p);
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
        byte[] expectedDigest = MessageDigest.getInstance("SHA-256").digest(bytes);
        String fullHash = toHex(expectedDigest);
        Path baseRoot = resolvePrivateCacheRoot();
        Path cacheDir = baseRoot.resolve("nukkit-native-" + osTag + "-" + archTag + "-" + fullHash);
        return extractVerifiedPrivate(cacheDir, fileName, bytes, expectedDigest);
    }

    private static Path resolvePrivateCacheRoot() throws IOException {
        String customDir = System.getProperty("nukkit.native.cacheDir");
        Path root = null;
        if (customDir != null && !customDir.isBlank()) {
            root = Path.of(customDir.trim());
        } else {
            String userHome = System.getProperty("user.home");
            if (userHome != null && !userHome.isBlank()) {
                root = Path.of(userHome, ".cache", "nukkit-native");
            }
        }
        if (root != null) {
            try {
                ensurePrivateDirectory(root);
                return root;
            } catch (IOException ignored) {
                // Fall back to a freshly created 0700 private directory when user.home is read-only.
            }
        }
        try {
            java.nio.file.attribute.FileAttribute<?> attr =
                    java.nio.file.attribute.PosixFilePermissions.asFileAttribute(
                            java.nio.file.attribute.PosixFilePermissions.fromString("rwx------"));
            return Files.createTempDirectory("nukkit-native-", attr);
        } catch (UnsupportedOperationException nonPosix) {
            return Files.createTempDirectory("nukkit-native-");
        }
    }

    private static void ensurePrivateDirectory(Path dir) throws IOException {
        Path abs = dir.toAbsolutePath().normalize();
        if (Files.exists(abs, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            if (Files.isSymbolicLink(abs) || !Files.isDirectory(abs, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                throw new IOException("Refusing symlink or non-directory native cache path: " + abs);
            }
        } else {
            try {
                java.nio.file.attribute.FileAttribute<?> attr =
                        java.nio.file.attribute.PosixFilePermissions.asFileAttribute(
                                java.nio.file.attribute.PosixFilePermissions.fromString("rwx------"));
                Files.createDirectories(abs, attr);
            } catch (UnsupportedOperationException nonPosix) {
                Files.createDirectories(abs);
            }
        }
        if (Files.isSymbolicLink(abs) || !Files.isDirectory(abs, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Invalid native cache directory: " + abs);
        }
        try {
            Files.setPosixFilePermissions(abs, java.nio.file.attribute.PosixFilePermissions.fromString("rwx------"));
        } catch (UnsupportedOperationException ignored) {
        }
    }

    private static Path extractVerifiedPrivate(Path dir, String fileName, byte[] bytes, byte[] expectedDigest) throws Exception {
        ensurePrivateDirectory(dir);
        Path target = dir.resolve(fileName);
        if (Files.exists(target, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            if (!Files.isSymbolicLink(target)
                    && Files.isRegularFile(target, java.nio.file.LinkOption.NOFOLLOW_LINKS)
                    && Files.size(target) == bytes.length) {
                byte[] actual = MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(target));
                if (MessageDigest.isEqual(actual, expectedDigest)) {
                    return target;
                }
            }
            Files.deleteIfExists(target);
        }
        Path tmp = Files.createTempFile(dir, "libnukkit-", ".tmp");
        try {
            Files.write(tmp, bytes);
            try {
                Files.setPosixFilePermissions(tmp, java.nio.file.attribute.PosixFilePermissions.fromString("rwx------"));
            } catch (UnsupportedOperationException ignored) {
            }
            try {
                Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException atomicUnsupported) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            }
            if (Files.isSymbolicLink(target) || !Files.isRegularFile(target, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                throw new IOException("Extracted native library is not a regular non-symlink file: " + target);
            }
            byte[] verify = MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(target));
            if (!MessageDigest.isEqual(verify, expectedDigest)) {
                throw new IOException("SHA-256 mismatch after extracting native library: " + target);
            }
            return target;
        } catch (Exception e) {
            try {
                Files.deleteIfExists(tmp);
            } catch (IOException ignored) {
            }
            throw e;
        }
    }

    private static String toHex(byte[] digest) {
        char[] hex = new char[digest.length * 2];
        char[] alphabet = "0123456789abcdef".toCharArray();
        for (int i = 0; i < digest.length; i++) {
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

    private static class WorldAddress {
        private MemorySegment worldAddress = MemorySegment.NULL;

        // Non-owning address wrapper; the caller still locks and validates the mirror.
        MemorySegment world(long address) {
            if (worldAddress.address() != address) {
                worldAddress = MemorySegment.ofAddress(address);
            }
            return worldAddress;
        }
    }

    /**
     * Per-thread heap segment views of the walker batch arrays. The engine reuses its arrays across
     * ticks, so re-wrapping happens only when an array grows; oversized burst arrays (> 512 KiB)
     * are wrapped transiently so {@code endTick()} shrinks are never pinned in ThreadLocal storage.
     */
    private static final class BatchSegments extends WorldAddress {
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
    private static final class CallSegments extends WorldAddress {
        private static final int MAX_CACHED_BYTES = 512 * 1024;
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
        static final int SLOT_SIN_TABLE = 34;
        static final int SLOT_LIQUID_STATUS = 35;
        static final int SLOT_INV_SRC = 36;
        static final int SLOT_INV_DST = 37;
        static final int SLOT_BLAST_PAL = 38;
        static final int SLOT_BLAST_OUT = 39;
        static final int SLOT_ORE_XYZ = 40;
        static final int SLOT_ORE_SEED = 41;
        static final int SLOT_CAVE_CFG = 42;
        static final int SLOT_CAVE_BIOME_INFO = 43;
        static final int SLOT_CAVE_LUTS = 44;
        static final int SLOT_CAVE_BIOMES = 45;
        static final int SLOT_CAVE_CELLS = 46;
        static final int SLOT_CAVE_DIRTY = 47;
        static final int SLOT_HM_SHORTS = 48;
        static final int SLOT_SYNC_DESC = 49;
        static final int SLOT_META_KT = 50;
        static final int SLOT_META_VALS = 51;
        static final int SLOT_META_AUX = 52;
        static final int SLOT_META_STR = 53;
        static final int SLOT_AUTH_SRC = 54;
        static final int SLOT_AUTH_FBITS = 55;
        static final int SLOT_AUTH_LONGS = 56;
        static final int SLOT_AUTH_INTS = 57;
        static final int SLOT_BATCH_QUADS = 58;
        static final int SLOT_AUTH_RANGES = 59;
        static final int SLOT_SKIN_A = 60;
        static final int SLOT_SKIN_B = 61;
        static final int SLOT_SKIN_C = 62;
        static final int SLOT_COUNT = 63;

        final Object[] arrays = new Object[SLOT_COUNT];
        final MemorySegment[] segments = new MemorySegment[SLOT_COUNT];

        CallSegments() {
            java.util.Arrays.fill(this.segments, MemorySegment.NULL);
        }

        MemorySegment doubles(int slot, double[] arr, int minLen) {
            if (arr == null || minLen < 0 || arr.length < minLen) {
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

        MemorySegment floats(int slot, float[] arr, int minLen) {
            if (arr == null || minLen < 0 || arr.length < minLen) {
                throw new IndexOutOfBoundsException();
            }
            if (arr.length == 0) {
                return MemorySegment.NULL;
            }
            if ((long) arr.length * Float.BYTES > MAX_CACHED_BYTES) {
                return MemorySegment.ofArray(arr);
            }
            if (this.arrays[slot] != arr) {
                MemorySegment seg = MemorySegment.ofArray(arr);
                this.segments[slot] = seg;
                this.arrays[slot] = arr;
            }
            return this.segments[slot];
        }

        MemorySegment shorts(int slot, short[] arr, int minLen) {
            if (arr == null || minLen < 0 || arr.length < minLen) {
                throw new IndexOutOfBoundsException();
            }
            if (arr.length == 0) {
                return MemorySegment.NULL;
            }
            if ((long) arr.length * Short.BYTES > MAX_CACHED_BYTES) {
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
            if (arr == null || minLen < 0 || arr.length < minLen) {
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
            if (arr == null || minLen < 0 || arr.length < minLen) {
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

        MemorySegment bytesBase(int slot, byte[] arr, int off, int len) {
            if (arr == null || len == 0) {
                if (arr != null && (off < 0 || off > arr.length)) {
                    throw new IndexOutOfBoundsException();
                }
                return MemorySegment.NULL;
            }
            if (len < 0 || off < 0 || off > arr.length - len) {
                throw new IndexOutOfBoundsException();
            }
            if (arr.length > MAX_CACHED_BYTES) {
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

    private static MemorySegment segOrNull(float[] arr) {
        return arr == null || arr.length == 0 ? MemorySegment.NULL : MemorySegment.ofArray(arr);
    }

    private static MemorySegment segOrNull(short[] arr) {
        return arr == null || arr.length == 0 ? MemorySegment.NULL : MemorySegment.ofArray(arr);
    }

    private static MemorySegment segOrNull(byte[] arr) {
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
            case ZLIB_FMT_SNAPPY -> {
                long b = 32L + inLen + (inLen / 6L);
                return b > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) b;
            }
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
    public int zlibCompressPrefixed(byte[] hdr, int hdrLen,
                                    byte[] src, int srcOff, int srcLen,
                                    byte[] dst, int dstOff, int dstCap,
                                    int level, int format) {
        if (dst == null || dstCap <= 0
                || hdrLen < 0 || (hdrLen > 0 && (hdr == null || hdrLen > hdr.length || hdr == dst))
                || src == null || src == dst || srcOff < 0 || srcLen < 0 || srcOff > src.length - srcLen) {
            return ZLIB_ERR_INVALID_ARG;
        }
        try {
            CallSegments segs = CALL_SEGMENTS.get();
            MemorySegment hdrSeg = hdrLen == 0
                    ? MemorySegment.NULL
                    : segs.bytes(CallSegments.SLOT_ZLIB_HDR, hdr, 0, hdrLen);
            return (int) this.mhZlibCompressPrefixed.invokeExact(
                    hdrSeg, hdrLen,
                    segs.bytes(CallSegments.SLOT_ZLIB_SRC, src, srcOff, srcLen), srcLen,
                    segs.bytes(CallSegments.SLOT_ZLIB_DST, dst, dstOff, dstCap), dstCap,
                    level, format);
        } catch (Throwable t) {
            return ZLIB_ERR_INVALID_ARG;
        }
    }

    @Override
    public int zlibCompressToAddress(byte[] src, int srcOff, int srcLen, long dstAddr, int dstCap, int level, int format) {
        if (dstAddr == 0L || dstCap <= 0 || srcLen < 0 || src == null
                || srcOff < 0 || srcOff > src.length - srcLen) {
            return ZLIB_ERR_INVALID_ARG;
        }
        try {
            CallSegments segs = CALL_SEGMENTS.get();
            MemorySegment dstSeg = MemorySegment.ofAddress(dstAddr).reinterpret(dstCap);
            return (int) this.mhZlibCompress.invokeExact(
                    segs.bytes(CallSegments.SLOT_ZLIB_SRC, src, srcOff, srcLen), srcLen,
                    dstSeg, dstCap,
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


    // ---------- Chunk ----------

    @Override
    public int chunkWriteNetworkSection(int[] srcWords, int srcWordsLen, int srcBits,
                                        int[] localNetIds, int paletteLen, int airNetId,
                                        byte[] out, int outOff, int outCap) {
        if (srcWords == null || localNetIds == null || out == null
                || srcWordsLen <= 0 || srcWordsLen > srcWords.length
                || paletteLen <= 0 || paletteLen > localNetIds.length
                || outCap <= 0 || outOff < 0 || outOff > out.length - outCap) {
            return -1;
        }
        try {
            CallSegments segs = CALL_SEGMENTS.get();
            return (int) this.mhChunkWriteNet.invokeExact(
                    segs.ints(CallSegments.SLOT_CHUNK_WORDS, srcWords, srcWordsLen), srcWordsLen, srcBits,
                    segs.ints(CallSegments.SLOT_CHUNK_IDS, localNetIds, paletteLen), paletteLen, airNetId,
                    segs.bytesBase(CallSegments.SLOT_CHUNK_OUT, out, outOff, outCap), outOff, outCap);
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
    public void simWorldRemoveChunk(long world, int cx, int cz, int minSy, int maxSy) {
        if (world == 0L) return;
        try {
            this.mhWorldRemoveChunk.invokeExact(CALL_SEGMENTS.get().world(world), cx, cz, minSy, maxSy);
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void simWorldFinalizeChunk(long world, int cx, int cz) {
        if (world == 0L) return;
        try {
            this.mhWorldFinalizeChunk.invokeExact(CALL_SEGMENTS.get().world(world), cx, cz);
        } catch (Throwable ignored) {
        }
    }

    @Override
    public int simWorldSyncSingleton(long world, int cx, int cz, int sy, int version, byte cellClass) {
        if (world == 0L) return -1;
        try {
            return (int) this.mhWorldSyncSingleton.invokeExact(
                    CALL_SEGMENTS.get().world(world), cx, cz, sy, version, cellClass);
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
                    segs.world(world), cx, cz, sy, version,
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
                    segs.world(world),
                    segs.doubles(CallSegments.SLOT_CLIP_BB, bbIo6, 6),
                    dx, dy, dz, yFirst ? 1 : 0, worldMinY, worldMaxY,
                    segs.doubles(CallSegments.SLOT_CLIP_DELTA, outDeltas3, 3));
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
                    CALL_SEGMENTS.get().world(world),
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
                    segs.world(world),
                    sx, sy, sz, gx, gy, gz,
                    maxSearchNodes,
                    segs.ints(CallSegments.SLOT_ASTAR_OUT, outXyz, maxWaypoints * 3),
                    maxWaypoints);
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

    // ---------- ABI v11: 3D Anti-Xray64 & 3D Biomes Batch ----------

    @Override
    public int chunkComputeHiddenOresMask64(int[] srcWords, int srcWordsLen, int srcBits,
                                            byte[] palFlags, int paletteLen,
                                            short[] boundaryPlanes96, boolean borderOpaqueDefault,
                                            long[] outHidden64) {
        if (srcWords == null || palFlags == null || outHidden64 == null
                || srcWordsLen <= 0 || srcWordsLen > srcWords.length
                || paletteLen <= 0 || paletteLen > palFlags.length
                || outHidden64.length < 64
                || (boundaryPlanes96 != null && boundaryPlanes96.length < 96)) {
            return -1;
        }
        try {
            MemorySegment bpSeg = boundaryPlanes96 == null ? MemorySegment.NULL : MemorySegment.ofArray(boundaryPlanes96);
            return (int) this.mhChunkComputeHiddenOresMask64.invokeExact(
                    MemorySegment.ofArray(srcWords), srcWordsLen, srcBits,
                    MemorySegment.ofArray(palFlags), paletteLen,
                    bpSeg, borderOpaqueDefault ? 1 : 0,
                    MemorySegment.ofArray(outHidden64));
        } catch (Throwable t) {
            return -1;
        }
    }

    @Override
    public int chunkWriteNetworkSectionXray64(int[] srcWords, int srcWordsLen, int srcBits,
                                              int[] localNetIds, byte[] palFlags, int paletteLen,
                                              int airNetId, int replacementNetId,
                                              short[] boundaryPlanes96, boolean borderOpaqueDefault,
                                              byte[] out, int outOff, int outCap) {
        if (srcWords == null || localNetIds == null || palFlags == null || out == null
                || palFlags == out
                || srcWordsLen <= 0 || srcWordsLen > srcWords.length
                || paletteLen <= 0 || paletteLen > localNetIds.length || paletteLen > palFlags.length
                || outCap <= 0 || outOff < 0 || outOff > out.length - outCap
                || (boundaryPlanes96 != null && boundaryPlanes96.length < 96)) {
            return -1;
        }
        try {
            CallSegments segs = CALL_SEGMENTS.get();
            MemorySegment bpSeg = boundaryPlanes96 == null ? MemorySegment.NULL : MemorySegment.ofArray(boundaryPlanes96);
            return (int) this.mhChunkWriteNetXray64.invokeExact(
                    segs.ints(CallSegments.SLOT_CHUNK_WORDS, srcWords, srcWordsLen), srcWordsLen, srcBits,
                    segs.ints(CallSegments.SLOT_CHUNK_IDS, localNetIds, paletteLen),
                    segs.bytesBase(CallSegments.SLOT_LIGHT_LUT, palFlags, 0, paletteLen), paletteLen,
                    airNetId, replacementNetId,
                    bpSeg, borderOpaqueDefault ? 1 : 0,
                    segs.bytesBase(CallSegments.SLOT_CHUNK_OUT, out, outOff, outCap), outOff, outCap);
        } catch (Throwable t) {
            return -1;
        }
    }

    @Override
    public int chunkWriteBiomes3dBatch(int secCount, int[] secDesc5x,
                                       int[] allWords, int allWordsLen,
                                       int[] allPal, int allPalLen,
                                       byte[] dst, int dstOff, int dstCap) {
        if (secCount < 0 || secCount > 32 || dstCap < 0 || allWordsLen < 0 || allPalLen < 0) {
            return -1;
        }
        if (secCount == 0) {
            return 0;
        }
        if (secDesc5x == null || secDesc5x.length < secCount * 5
                || dst == null || dstCap <= 0 || dstOff < 0 || dstOff > dst.length - dstCap
                || (allWordsLen > 0 && (allWords == null || allWordsLen > allWords.length))
                || (allPalLen > 0 && (allPal == null || allPalLen > allPal.length))) {
            return -1;
        }
        try {
            CallSegments segs = CALL_SEGMENTS.get();
            MemorySegment wordsSeg = allWordsLen == 0
                    ? MemorySegment.NULL
                    : segs.ints(CallSegments.SLOT_CHUNK_WORDS, allWords, allWordsLen);
            MemorySegment palSeg = allPalLen == 0
                    ? MemorySegment.NULL
                    : segs.ints(CallSegments.SLOT_CHUNK_IDS, allPal, allPalLen);
            return (int) this.mhChunkWriteBiomes3dBatch.invokeExact(
                    secCount,
                    segs.ints(CallSegments.SLOT_BL_SEC_META, secDesc5x, secCount * 5),
                    wordsSeg, allWordsLen,
                    palSeg, allPalLen,
                    segs.bytesBase(CallSegments.SLOT_CHUNK_OUT, dst, dstOff, dstCap), dstOff, dstCap);
        } catch (Throwable t) {
            return -1;
        }
    }

    // ---------- ABI v11: Fused OverworldTerrain ----------

    @Override
    public int worldgenOverworldTerrain(int chunkX, int chunkZ, int seaHeight,
                                        int[] depthPerms, float[] depthCoords, int depthOctaves,
                                        float[] depth25Override,
                                        int[] mainPerms, double[] mainCoords, int mainOctaves,
                                        int[] minPerms, double[] minCoords, int minOctaves,
                                        int[] maxPerms, double[] maxCoords, int maxOctaves,
                                        float[] samples162,
                                        int[] outWords4096, int[] outSecKinds16, int[] outTopY256) {
        if (mainOctaves <= 0 || mainOctaves > 64
                || minOctaves <= 0 || minOctaves > 64
                || maxOctaves <= 0 || maxOctaves > 64
                || mainPerms == null || mainPerms.length < mainOctaves * 512
                || mainCoords == null || mainCoords.length < mainOctaves * 3
                || minPerms == null || minPerms.length < minOctaves * 512
                || minCoords == null || minCoords.length < minOctaves * 3
                || maxPerms == null || maxPerms.length < maxOctaves * 512
                || maxCoords == null || maxCoords.length < maxOctaves * 3
                || samples162 == null || samples162.length < 162
                || outWords4096 == null || outWords4096.length < 4096
                || outSecKinds16 == null || outSecKinds16.length < 16
                || outTopY256 == null || outTopY256.length < 256
                || outWords4096 == outSecKinds16 || outWords4096 == outTopY256 || outSecKinds16 == outTopY256
                || outWords4096 == mainPerms || outWords4096 == minPerms || outWords4096 == maxPerms || outWords4096 == depthPerms
                || outSecKinds16 == mainPerms || outSecKinds16 == minPerms || outSecKinds16 == maxPerms || outSecKinds16 == depthPerms
                || outTopY256 == mainPerms || outTopY256 == minPerms || outTopY256 == maxPerms || outTopY256 == depthPerms) {
            return -1;
        }
        MemorySegment depthPermsSeg;
        MemorySegment depthCoordsSeg;
        MemorySegment depthOverrideSeg;
        if (depthPerms != null) {
            if (depthCoords == null || depthOctaves <= 0 || depthOctaves > 64
                    || depthPerms.length < depthOctaves * 512
                    || depthCoords.length < depthOctaves * 3) {
                return -1;
            }
            depthPermsSeg = MemorySegment.ofArray(depthPerms);
            depthCoordsSeg = MemorySegment.ofArray(depthCoords);
            depthOverrideSeg = MemorySegment.NULL;
        } else if (depth25Override != null && depth25Override.length >= 25) {
            depthPermsSeg = MemorySegment.NULL;
            depthCoordsSeg = MemorySegment.NULL;
            depthOverrideSeg = MemorySegment.ofArray(depth25Override);
        } else {
            return -1;
        }
        try {
            return (int) this.mhWorldgenOverworldTerrain.invokeExact(
                    chunkX, chunkZ, seaHeight,
                    depthPermsSeg, depthCoordsSeg, depthOctaves,
                    depthOverrideSeg,
                    MemorySegment.ofArray(mainPerms), MemorySegment.ofArray(mainCoords), mainOctaves,
                    MemorySegment.ofArray(minPerms), MemorySegment.ofArray(minCoords), minOctaves,
                    MemorySegment.ofArray(maxPerms), MemorySegment.ofArray(maxCoords), maxOctaves,
                    MemorySegment.ofArray(samples162),
                    MemorySegment.ofArray(outWords4096),
                    MemorySegment.ofArray(outSecKinds16),
                    MemorySegment.ofArray(outTopY256));
        } catch (Throwable t) {
            return -1;
        }
    }

    // ---------- ABI v11: Spatial SAP & Batch Raycast / LOS ----------

    @Override
    public int simSpatialCollidePairs(double[] bbs, int n, double eps, int[] outPairs, int maxPairs) {
        if (n < 0 || maxPairs < 0 || !Double.isFinite(eps)) {
            return -1;
        }
        if (n <= 1) {
            return 0;
        }
        if (bbs == null || bbs.length < (long) n * 6L
                || (maxPairs > 0 && (outPairs == null || outPairs.length < (long) maxPairs * 2L))) {
            return -1;
        }
        try {
            MemorySegment outSeg = maxPairs == 0 ? MemorySegment.NULL : MemorySegment.ofArray(outPairs);
            return (int) this.mhSimSpatialCollidePairs.invokeExact(
                    MemorySegment.ofArray(bbs), n, eps, outSeg, maxPairs);
        } catch (Throwable t) {
            return -1;
        }
    }

    @Override
    public int simFilterCollidingBoxes(double qMinX, double qMinY, double qMinZ,
                                       double qMaxX, double qMaxY, double qMaxZ,
                                       double[] candBbs, int n, double eps,
                                       int[] outIndices, int outCap) {
        if (n < 0 || outCap < 0 || !Double.isFinite(eps)) {
            return -1;
        }
        if (n == 0) {
            return 0;
        }
        if (candBbs == null || candBbs.length < (long) n * 6L
                || (outCap > 0 && (outIndices == null || outIndices.length < outCap))) {
            return -1;
        }
        try {
            MemorySegment outSeg = outCap == 0 ? MemorySegment.NULL : MemorySegment.ofArray(outIndices);
            return (int) this.mhSimFilterCollidingBoxes.invokeExact(
                    qMinX, qMinY, qMinZ, qMaxX, qMaxY, qMaxZ,
                    MemorySegment.ofArray(candBbs), n, eps,
                    outSeg, outCap);
        } catch (Throwable t) {
            return -1;
        }
    }

    @Override
    public int simRaycastAabbBatch(double startX, double startY, double startZ,
                                   double dirX, double dirY, double dirZ,
                                   double length, double eps,
                                   double[] boxes, int n, boolean stopOnFirst,
                                   int[] outHits, int outCap) {
        if (n < 0 || !Double.isFinite(eps) || eps < 0.0) {
            return -2;
        }
        if (n > 0 && (boxes == null || boxes.length < (long) n * 6L)) {
            return -2;
        }
        if (!stopOnFirst && (outCap < 0 || (outCap > 0 && (outHits == null || outHits.length < outCap)))) {
            return -2;
        }
        if (n == 0 || !(length > 0.0)) {
            return stopOnFirst ? -1 : 0;
        }
        try {
            MemorySegment outSeg = (stopOnFirst || outCap == 0) ? MemorySegment.NULL : MemorySegment.ofArray(outHits);
            return (int) this.mhSimRaycastAabbBatch.invokeExact(
                    startX, startY, startZ, dirX, dirY, dirZ,
                    length, eps,
                    MemorySegment.ofArray(boxes), n, stopOnFirst ? 1 : 0,
                    outSeg, stopOnFirst ? 0 : outCap);
        } catch (Throwable t) {
            return -2;
        }
    }

    @Override
    public int simAmanatidesWooWall(long world,
                                    double startX, double startY, double startZ,
                                    double endX, double endY, double endZ,
                                    int worldMinY, int worldMaxY,
                                    int[] outWall3) {
        if (world == 0L || (outWall3 != null && outWall3.length < 3)) {
            return -1;
        }
        try {
            CallSegments segs = CALL_SEGMENTS.get();
            MemorySegment outSeg = outWall3 == null ? MemorySegment.NULL : segs.ints(CallSegments.SLOT_SCAN_META, outWall3, 3);
            return (int) this.mhSimAmanatidesWooWall.invokeExact(
                    segs.world(world),
                    startX, startY, startZ, endX, endY, endZ,
                    worldMinY, worldMaxY, outSeg);
        } catch (Throwable t) {
            return -1;
        }
    }

    // ---------- ABI v11: Network Packet Batch Encoders & Framers ----------

    @Override
    public int netEncodeMoveDeltaBatch(int pid, int n,
                                       long[] eids, int[] flags, byte[] boolMasks,
                                       int[] xyzBits, double[] rotDeg,
                                       int bucket, boolean withVaruintFrame,
                                       byte[] out, int outOff, int outCap,
                                       int[] outEndOffsets) {
        if (n < 0 || outCap < 0 || bucket < 0 || bucket > 2) {
            return -1;
        }
        if (n == 0) {
            return 0;
        }
        if (eids == null || eids.length < n
                || flags == null || flags.length < n
                || boolMasks == null || boolMasks.length < n
                || xyzBits == null || xyzBits.length < (long) n * 3L
                || rotDeg == null || rotDeg.length < (long) n * 3L
                || out == null || outCap == 0 || outOff < 0 || outOff > out.length - outCap
                || boolMasks == out
                || (outEndOffsets != null && (outEndOffsets.length < n || outEndOffsets == flags || outEndOffsets == xyzBits))) {
            return -1;
        }
        try {
            MemorySegment endSeg = outEndOffsets == null ? MemorySegment.NULL : MemorySegment.ofArray(outEndOffsets);
            return (int) this.mhNetEncodeMoveDeltaBatch.invokeExact(
                    pid, n,
                    MemorySegment.ofArray(eids),
                    MemorySegment.ofArray(flags),
                    MemorySegment.ofArray(boolMasks),
                    MemorySegment.ofArray(xyzBits),
                    MemorySegment.ofArray(rotDeg),
                    bucket, withVaruintFrame ? 1 : 0,
                    sliceBytes(out, outOff, outCap), outCap,
                    endSeg);
        } catch (Throwable t) {
            return -1;
        }
    }

    @Override
    public int netEncodeMoveAbsBatch(int pid, int n,
                                     long[] eids, byte[] moveFlags,
                                     int[] xyzBits, double[] rotDeg,
                                     boolean withVaruintFrame,
                                     byte[] out, int outOff, int outCap,
                                     int[] outEndOffsets) {
        if (n < 0 || outCap < 0) {
            return -1;
        }
        if (n == 0) {
            return 0;
        }
        if (eids == null || eids.length < n
                || moveFlags == null || moveFlags.length < n
                || xyzBits == null || xyzBits.length < (long) n * 3L
                || rotDeg == null || rotDeg.length < (long) n * 3L
                || out == null || outCap == 0 || outOff < 0 || outOff > out.length - outCap
                || moveFlags == out
                || (outEndOffsets != null && (outEndOffsets.length < n || outEndOffsets == xyzBits))) {
            return -1;
        }
        try {
            MemorySegment endSeg = outEndOffsets == null ? MemorySegment.NULL : MemorySegment.ofArray(outEndOffsets);
            return (int) this.mhNetEncodeMoveAbsBatch.invokeExact(
                    pid, n,
                    MemorySegment.ofArray(eids),
                    MemorySegment.ofArray(moveFlags),
                    MemorySegment.ofArray(xyzBits),
                    MemorySegment.ofArray(rotDeg),
                    withVaruintFrame ? 1 : 0,
                    sliceBytes(out, outOff, outCap), outCap,
                    endSeg);
        } catch (Throwable t) {
            return -1;
        }
    }

    @Override
    public int netEncodeMotionBatch(int pid, int n,
                                    long[] eids, int[] motionBits, long[] ticks,
                                    int bucket, boolean withVaruintFrame,
                                    byte[] out, int outOff, int outCap,
                                    int[] outEndOffsets) {
        if (n < 0 || outCap < 0 || (bucket != 0 && bucket != 1)) {
            return -1;
        }
        if (n == 0) {
            return 0;
        }
        if (eids == null || eids.length < n
                || motionBits == null || motionBits.length < (long) n * 3L
                || (bucket == 1 && (ticks == null || ticks.length < n))
                || out == null || outCap == 0 || outOff < 0 || outOff > out.length - outCap
                || (outEndOffsets != null && (outEndOffsets.length < n || outEndOffsets == motionBits))) {
            return -1;
        }
        try {
            MemorySegment ticksSeg = (bucket == 0 || ticks == null) ? MemorySegment.NULL : MemorySegment.ofArray(ticks);
            MemorySegment endSeg = outEndOffsets == null ? MemorySegment.NULL : MemorySegment.ofArray(outEndOffsets);
            return (int) this.mhNetEncodeMotionBatch.invokeExact(
                    pid, n,
                    MemorySegment.ofArray(eids),
                    MemorySegment.ofArray(motionBits),
                    ticksSeg,
                    bucket, withVaruintFrame ? 1 : 0,
                    sliceBytes(out, outOff, outCap), outCap,
                    endSeg);
        } catch (Throwable t) {
            return -1;
        }
    }

    @Override
    public int netFrameVaruintSlices(byte[] src, int srcOff, int srcLen,
                                     int[] offsets, int[] lengths, int count,
                                     byte[] dst, int dstOff, int dstCap) {
        if (count < 0 || srcLen < 0 || dstCap < 0) {
            return -1;
        }
        if (count == 0) {
            return 0;
        }
        if (src == dst
                || offsets == null || offsets.length < count
                || lengths == null || lengths.length < count
                || dst == null || dstCap == 0 || dstOff < 0 || dstOff > dst.length - dstCap
                || (srcLen > 0 && (src == null || srcOff < 0 || srcOff > src.length - srcLen))) {
            return -1;
        }
        try {
            MemorySegment srcSeg = srcLen == 0 ? MemorySegment.NULL : sliceBytes(src, srcOff, srcLen);
            return (int) this.mhNetFrameVaruintSlices.invokeExact(
                    srcSeg, srcLen,
                    MemorySegment.ofArray(offsets),
                    MemorySegment.ofArray(lengths),
                    count,
                    sliceBytes(dst, dstOff, dstCap), dstCap);
        } catch (Throwable t) {
            return -1;
        }
    }

    // ---------- ABI v11: Binary NBT Transcoder ----------

    @Override
    public int nbtTranscode(byte[] src, int srcOff, int srcLen, int srcFmt,
                            byte[] dst, int dstOff, int dstCap, int dstFmt,
                            boolean allowMultiRoot, int maxDepth,
                            int[] outConsumed1) {
        if (src == null || srcOff < 0 || srcLen < 0 || srcOff > src.length - srcLen
                || srcFmt < NBT_FMT_LE || srcFmt > NBT_FMT_NETWORK_BE
                || dstFmt < NBT_FMT_LE || dstFmt > NBT_FMT_NETWORK_BE
                || maxDepth <= 0 || maxDepth > 512
                || (outConsumed1 != null && outConsumed1.length < 1)) {
            return -1;
        }
        MemorySegment dstSeg;
        if (dst == null) {
            if (dstOff != 0 || dstCap != 0) {
                return -1;
            }
            dstSeg = MemorySegment.NULL;
        } else {
            if (src == dst || dstOff < 0 || dstCap < 0 || dstOff > dst.length - dstCap) {
                return -1;
            }
            dstSeg = dstCap == 0 ? MemorySegment.ofAddress(1L) : sliceBytes(dst, dstOff, dstCap);
        }
        try {
            MemorySegment srcSeg = srcLen == 0 ? MemorySegment.ofAddress(1L) : sliceBytes(src, srcOff, srcLen);
            MemorySegment consumedSeg = outConsumed1 == null ? MemorySegment.NULL : MemorySegment.ofArray(outConsumed1);
            return (int) this.mhNbtTranscode.invokeExact(
                    srcSeg, srcLen, srcFmt,
                    dstSeg, dstCap, dstFmt,
                    allowMultiRoot ? 1 : 0, maxDepth,
                    consumedSeg);
        } catch (Throwable t) {
            return -1;
        }
    }

    // ---------- ABI v11: 3D Voxel Flood-Fill & Morphology ----------

    @Override
    public int voxelBuildTerrainProfile(int sx, int sy, int sz, int groundSliceY,
                                        byte[] cellStates,
                                        byte[] outCellKind,
                                        byte[] outHasArch,
                                        int[] outArchMinDy,
                                        int[] outGroundSupportDy,
                                        int[] outDistBlocks,
                                        byte[] outHasOpenBorderWater) {
        if (sx <= 0 || sy <= 0 || sz <= 0) {
            return -1;
        }
        long area = (long) sx * (long) sz;
        long total = area * (long) sy;
        if (area <= 0L || total <= 0L || total > 16L * 1024L * 1024L
                || cellStates == null || cellStates.length < total
                || outCellKind == null || outCellKind.length < total
                || outHasArch == null || outHasArch.length < area
                || outArchMinDy == null || outArchMinDy.length < area
                || outGroundSupportDy == null || outGroundSupportDy.length < area
                || outDistBlocks == null || outDistBlocks.length < area
                || outHasOpenBorderWater == null || outHasOpenBorderWater.length < area
                || cellStates == outCellKind || cellStates == outHasArch || cellStates == outHasOpenBorderWater
                || outCellKind == outHasArch || outCellKind == outHasOpenBorderWater
                || outHasArch == outHasOpenBorderWater
                || outArchMinDy == outGroundSupportDy || outArchMinDy == outDistBlocks
                || outGroundSupportDy == outDistBlocks) {
            return -1;
        }
        try {
            return (int) this.mhVoxelBuildTerrainProfile.invokeExact(
                    sx, sy, sz, groundSliceY,
                    MemorySegment.ofArray(cellStates),
                    MemorySegment.ofArray(outCellKind),
                    MemorySegment.ofArray(outHasArch),
                    MemorySegment.ofArray(outArchMinDy),
                    MemorySegment.ofArray(outGroundSupportDy),
                    MemorySegment.ofArray(outDistBlocks),
                    MemorySegment.ofArray(outHasOpenBorderWater));
        } catch (Throwable t) {
            return -1;
        }
    }

    // ---------- ABI v12: Overworld 2nd Half, Nether, Liquid Flow, Explosion Unpack, Hopper Match ----------

    @Override
    public int worldgenOverworldClimateSamples(int gridX, int gridZ, int seaHeight,
                                               byte[] climatePerms23552, double[] climateParams184,
                                               float[] biomeMods768, float[] outSamples162) {
        if (climatePerms23552 == null || climatePerms23552.length < 23 * 1024
                || climateParams184 == null || climateParams184.length < 23 * 8
                || biomeMods768 == null || biomeMods768.length < 256 * 3
                || outSamples162 == null || outSamples162.length < 162
                || biomeMods768 == outSamples162) {
            return -1;
        }
        try {
            return (int) this.mhWorldgenOverworldClimateSamples.invokeExact(
                    gridX, gridZ, seaHeight,
                    MemorySegment.ofArray(climatePerms23552),
                    MemorySegment.ofArray(climateParams184),
                    MemorySegment.ofArray(biomeMods768),
                    MemorySegment.ofArray(outSamples162));
        } catch (Throwable t) {
            return -1;
        }
    }

    @Override
    public int worldgenOverworldBiomes3d(int baseX, int baseZ, int seaHeight,
                                         int minY, int secOffset, int secCount,
                                         byte[] climatePerms23552, double[] climateParams184,
                                         float[] biomeMods768, int[] maxCaveY256,
                                         byte[] outSurface256, int[] outSecDesc,
                                         int[] outWords, int outWordsCap,
                                         int[] outPal, int outPalCap) {
        if (climatePerms23552 == null || climatePerms23552.length < 23 * 1024
                || climateParams184 == null || climateParams184.length < 23 * 8
                || biomeMods768 == null || biomeMods768.length < 256 * 3
                || outSurface256 == null || outSurface256.length < 256
                || climatePerms23552 == outSurface256
                || secCount < 0 || secCount > 32) {
            return -1;
        }
        MemorySegment maxCaveSeg = MemorySegment.NULL;
        MemorySegment descSeg = MemorySegment.NULL;
        MemorySegment wordsSeg = MemorySegment.NULL;
        MemorySegment palSeg = MemorySegment.NULL;
        if (secCount > 0) {
            if (maxCaveY256 == null || maxCaveY256.length < 256
                    || outSecDesc == null || outSecDesc.length < secCount * 5
                    || outWordsCap < 0 || outPalCap < 0
                    || (outWordsCap > 0 && (outWords == null || outWords.length < outWordsCap))
                    || (outPalCap > 0 && (outPal == null || outPal.length < outPalCap))
                    || maxCaveY256 == outSecDesc || maxCaveY256 == outWords || maxCaveY256 == outPal
                    || outSecDesc == outWords || outSecDesc == outPal
                    || (outWords != null && outWords == outPal)) {
                return -1;
            }
            maxCaveSeg = MemorySegment.ofArray(maxCaveY256);
            descSeg = MemorySegment.ofArray(outSecDesc);
            wordsSeg = outWordsCap == 0 ? MemorySegment.NULL : MemorySegment.ofArray(outWords);
            palSeg = outPalCap == 0 ? MemorySegment.NULL : MemorySegment.ofArray(outPal);
        }
        try {
            return (int) this.mhWorldgenOverworldBiomes3d.invokeExact(
                    baseX, baseZ, seaHeight,
                    minY, secOffset, secCount,
                    MemorySegment.ofArray(climatePerms23552),
                    MemorySegment.ofArray(climateParams184),
                    MemorySegment.ofArray(biomeMods768),
                    maxCaveSeg,
                    MemorySegment.ofArray(outSurface256),
                    descSeg,
                    wordsSeg, secCount > 0 ? outWordsCap : 0,
                    palSeg, secCount > 0 ? outPalCap : 0);
        } catch (Throwable t) {
            return -1;
        }
    }

    @Override
    public int worldgenCarveCaves(long levelSeed, int chunkX, int chunkZ,
                                  int yBase, int yLen,
                                  int[] cfg13, float[] sinTable65536,
                                  int[] biomeInfo256, int[] xzLuts, int xzLutsLen,
                                  byte[] biomes, int[] cells,
                                  int[] outDirtyIndices, int outDirtyCap) {
        if (yLen <= 0 || yLen > 384 || xzLutsLen < 0 || outDirtyCap < 0) {
            return -1;
        }
        int totalCells = yLen * 256;
        if (cfg13 == null || cfg13.length < 13 || cfg13[1] < 0 || cfg13[1] > 64
                || sinTable65536 == null || sinTable65536.length < 65536
                || biomeInfo256 == null || biomeInfo256.length < 256
                || (xzLutsLen > 0 && (xzLuts == null || xzLuts.length < xzLutsLen))
                || biomes == null || biomes.length < totalCells
                || cells == null || cells.length < totalCells
                || cells == cfg13 || cells == biomeInfo256 || cells == xzLuts
                || (outDirtyCap > 0 && (outDirtyIndices == null || outDirtyIndices.length < outDirtyCap
                    || outDirtyIndices == cells || outDirtyIndices == cfg13
                    || outDirtyIndices == biomeInfo256 || outDirtyIndices == xzLuts))) {
            return -1;
        }
        try {
            CallSegments segs = CALL_SEGMENTS.get();
            MemorySegment lutSeg = xzLutsLen == 0
                    ? MemorySegment.NULL
                    : segs.ints(CallSegments.SLOT_CAVE_LUTS, xzLuts, xzLutsLen);
            MemorySegment dirtySeg = outDirtyCap == 0
                    ? MemorySegment.NULL
                    : segs.ints(CallSegments.SLOT_CAVE_DIRTY, outDirtyIndices, outDirtyCap);
            return (int) this.mhWorldgenCarveCaves.invokeExact(
                    levelSeed, chunkX, chunkZ,
                    yBase, yLen,
                    segs.ints(CallSegments.SLOT_CAVE_CFG, cfg13, 13),
                    segs.floats(CallSegments.SLOT_SIN_TABLE, sinTable65536, 65536),
                    segs.ints(CallSegments.SLOT_CAVE_BIOME_INFO, biomeInfo256, 256),
                    lutSeg, xzLutsLen,
                    segs.bytes(CallSegments.SLOT_CAVE_BIOMES, biomes, 0, totalCells),
                    segs.ints(CallSegments.SLOT_CAVE_CELLS, cells, totalCells),
                    dirtySeg, outDirtyCap);
        } catch (Throwable t) {
            return -1;
        }
    }

    @Override
    public int worldgenOreVeinCoords(long initialSeed, int clusterSize,
                                     int x, int y, int z,
                                     int levelMinY, int levelMaxY,
                                     float[] sinTable65536,
                                     int[] outXyz, int outCoordsCap,
                                     long[] outSeed1) {
        if (clusterSize < 0 || outCoordsCap <= 0
                || sinTable65536 == null || sinTable65536.length < 65536
                || outXyz == null || outXyz.length < (long) outCoordsCap * 3L
                || outSeed1 == null || outSeed1.length < 1) {
            return -1;
        }
        try {
            CallSegments segs = CALL_SEGMENTS.get();
            return (int) this.mhWorldgenOreVeinCoords.invokeExact(
                    initialSeed, clusterSize,
                    x, y, z, levelMinY, levelMaxY,
                    segs.floats(CallSegments.SLOT_SIN_TABLE, sinTable65536, 65536),
                    segs.ints(CallSegments.SLOT_ORE_XYZ, outXyz, outCoordsCap * 3), outCoordsCap,
                    segs.longs(CallSegments.SLOT_ORE_SEED, outSeed1, 1));
        } catch (Throwable t) {
            return -1;
        }
    }

    @Override
    public int worldgenNetherChunk(int chunkX, int chunkZ, int lavaHeight, long initialRngSeed,
                                   byte[] tempPerms, double[] tempParams, int tempOctaves,
                                   byte[] humPerms, double[] humParams, int humOctaves,
                                   int[] simplexPerms1536, float[] simplexParams18,
                                   byte[] outBiomes256, int[] outSecDesc40,
                                   int[] outWords4096, int[] outPal128,
                                   byte[] outLight6144, long[] outRngSeed1) {
        if (tempOctaves <= 0 || tempOctaves > 16
                || humOctaves <= 0 || humOctaves > 16
                || lavaHeight < 0 || lavaHeight > 46
                || tempPerms == null || tempPerms.length < tempOctaves * 1024
                || tempParams == null || tempParams.length < tempOctaves * 8
                || humPerms == null || humPerms.length < humOctaves * 1024
                || humParams == null || humParams.length < humOctaves * 8
                || simplexPerms1536 == null || simplexPerms1536.length < 3 * 512
                || simplexParams18 == null || simplexParams18.length < 18
                || outBiomes256 == null || outBiomes256.length < 256
                || outSecDesc40 == null || outSecDesc40.length < 40
                || outWords4096 == null || outWords4096.length < 4096
                || outPal128 == null || outPal128.length < 128
                || outLight6144 == null || outLight6144.length < 6144
                || outRngSeed1 == null || outRngSeed1.length < 1
                || outBiomes256 == outLight6144 || outBiomes256 == tempPerms || outBiomes256 == humPerms
                || outLight6144 == tempPerms || outLight6144 == humPerms
                || outSecDesc40 == outWords4096 || outSecDesc40 == outPal128 || outSecDesc40 == simplexPerms1536
                || outWords4096 == outPal128 || outWords4096 == simplexPerms1536
                || outPal128 == simplexPerms1536) {
            return -1;
        }
        for (int s = 0; s < 3; s++) {
            float oct = simplexParams18[s * 6 + 3];
            if (!Float.isFinite(oct) || oct < 0.0f || oct > 64.0f) {
                return -1;
            }
        }
        try {
            return (int) this.mhWorldgenNetherChunk.invokeExact(
                    chunkX, chunkZ, lavaHeight, initialRngSeed,
                    MemorySegment.ofArray(tempPerms), MemorySegment.ofArray(tempParams), tempOctaves,
                    MemorySegment.ofArray(humPerms), MemorySegment.ofArray(humParams), humOctaves,
                    MemorySegment.ofArray(simplexPerms1536), MemorySegment.ofArray(simplexParams18),
                    MemorySegment.ofArray(outBiomes256), MemorySegment.ofArray(outSecDesc40),
                    MemorySegment.ofArray(outWords4096), MemorySegment.ofArray(outPal128),
                    MemorySegment.ofArray(outLight6144), MemorySegment.ofArray(outRngSeed1));
        } catch (Throwable t) {
            return -1;
        }
    }

    @Override
    public int chunkUnpackBlastResistances(int[] words, int wordsLen, int bitsPerEntry,
                                           double[] palRes, int palLen,
                                           double[] outRes4096) {
        if (words == null || wordsLen <= 0 || wordsLen > words.length
                || palRes == null || palLen <= 0 || palLen > palRes.length
                || outRes4096 == null || outRes4096.length < 4096
                || palRes == outRes4096) {
            return -1;
        }
        try {
            CallSegments segs = CALL_SEGMENTS.get();
            return (int) this.mhChunkUnpackBlastResistances.invokeExact(
                    segs.ints(CallSegments.SLOT_CHUNK_WORDS, words, wordsLen), wordsLen, bitsPerEntry,
                    segs.doubles(CallSegments.SLOT_BLAST_PAL, palRes, palLen), palLen,
                    segs.doubles(CallSegments.SLOT_BLAST_OUT, outRes4096, 4096));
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
                || hitStamp32768 == outHits
                || denseRes32768 == rayForces1352) {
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
    public int simLiquidFlowDirections(byte[] status121, int maxCost, boolean skipAllBlocked) {
        if (status121 == null || status121.length < 121 || maxCost < 0 || maxCost > 4) {
            return -1;
        }
        try {
            CallSegments segs = CALL_SEGMENTS.get();
            return (int) this.mhSimLiquidFlowDirections.invokeExact(
                    segs.bytes(CallSegments.SLOT_LIQUID_STATUS, status121, 0, 121),
                    maxCost,
                    skipAllBlocked ? 1 : 0);
        } catch (Throwable t) {
            return -1;
        }
    }

    @Override
    public long simMatchInventorySlots(long[] srcSlots64, int srcLen,
                                       long[] dstSlots64, int dstLen) {
        if (srcSlots64 == null || dstSlots64 == null
                || srcLen <= 0 || srcLen > 64 || srcLen > srcSlots64.length
                || dstLen <= 0 || dstLen > 64 || dstLen > dstSlots64.length) {
            return 0L;
        }
        try {
            CallSegments segs = CALL_SEGMENTS.get();
            return (long) this.mhSimMatchInventorySlots.invokeExact(
                    segs.longs(CallSegments.SLOT_INV_SRC, srcSlots64, srcLen), srcLen,
                    segs.longs(CallSegments.SLOT_INV_DST, dstSlots64, dstLen), dstLen);
        } catch (Throwable t) {
            return -1L; // All slots remain eligible for the Java scan.
        }
    }

    // ---------- ABI v13: Snappy, xxHash64, SubChunk HeightMap, Storage Words, Data3d, WorldMirror Batch, EntityMetadata ----------

    @Override
    public int snappyUncompressedLen(byte[] src, int srcOff, int srcLen) {
        if (src == null || srcLen <= 0) {
            return ZLIB_ERR_BAD_DATA;
        }
        try {
            CallSegments segs = CALL_SEGMENTS.get();
            return (int) this.mhSnappyUncompressedLen.invokeExact(
                    segs.bytes(CallSegments.SLOT_ZLIB_SRC, src, srcOff, srcLen), srcLen);
        } catch (Throwable t) {
            return ZLIB_ERR_INVALID_ARG;
        }
    }

    @Override
    public long hashXxh64(long seed, byte[] data, int off, int len) {
        if (data == null || off < 0 || len < 0 || off > data.length - len) {
            throw new IndexOutOfBoundsException();
        }
        try {
            CallSegments segs = CALL_SEGMENTS.get();
            MemorySegment seg = len == 0
                    ? MemorySegment.NULL
                    : segs.bytes(CallSegments.SLOT_CHUNK_BYTES, data, off, len);
            return (long) this.mhHashXxh64.invokeExact(seed, seg, len);
        } catch (Throwable t) {
            throw new IllegalStateException("nukkit_hash_xxh64 failed", t);
        }
    }

    @Override
    public int chunkProjectSubchunkHeightmap(short[] heights256, int minBlockY, int subWorldY, byte[] outMap256) {
        if (heights256 == null || heights256.length < 256 || outMap256 == null || outMap256.length < 256) {
            return -1;
        }
        try {
            CallSegments segs = CALL_SEGMENTS.get();
            return (int) this.mhChunkProjectSubchunkHeightmap.invokeExact(
                    segs.shorts(CallSegments.SLOT_HM_SHORTS, heights256, 256),
                    minBlockY,
                    subWorldY,
                    segs.bytes(CallSegments.SLOT_CHUNK_OUT, outMap256, 0, 256));
        } catch (Throwable t) {
            return -1;
        }
    }

    @Override
    public int chunkWriteStorageWordsToAddress(int headerByte,
                                               int[] words, int wordsLen,
                                               boolean writePalHeader, int palHeaderCount,
                                               int[] palInts, int palIntsLen,
                                               long dstAddr, int dstCap) {
        if (dstAddr == 0L || dstCap <= 0 || wordsLen < 0 || palIntsLen < 0
                || (wordsLen > 0 && (words == null || wordsLen > words.length))
                || (palIntsLen > 0 && (palInts == null || palIntsLen > palInts.length))) {
            return -1;
        }
        try {
            CallSegments segs = CALL_SEGMENTS.get();
            MemorySegment wordsSeg = wordsLen == 0
                    ? MemorySegment.NULL
                    : segs.ints(CallSegments.SLOT_CHUNK_WORDS, words, wordsLen);
            MemorySegment palSeg = palIntsLen == 0
                    ? MemorySegment.NULL
                    : segs.ints(CallSegments.SLOT_CHUNK_IDS, palInts, palIntsLen);
            return (int) this.mhChunkWriteStorageWords.invokeExact(
                    headerByte,
                    wordsSeg, wordsLen,
                    writePalHeader ? 1 : 0, palHeaderCount,
                    palSeg, palIntsLen,
                    MemorySegment.ofAddress(dstAddr), dstCap);
        } catch (Throwable t) {
            return -1;
        }
    }

    @Override
    public int chunkWriteStorageWordsToArray(int headerByte,
                                             int[] words, int wordsLen,
                                             boolean writePalHeader, int palHeaderCount,
                                             int[] palInts, int palIntsLen,
                                             byte[] dst, int dstOff, int dstCap) {
        if (dst == null || dstCap <= 0 || wordsLen < 0 || palIntsLen < 0
                || (wordsLen > 0 && (words == null || wordsLen > words.length))
                || (palIntsLen > 0 && (palInts == null || palIntsLen > palInts.length))) {
            return -1;
        }
        try {
            CallSegments segs = CALL_SEGMENTS.get();
            MemorySegment wordsSeg = wordsLen == 0
                    ? MemorySegment.NULL
                    : segs.ints(CallSegments.SLOT_CHUNK_WORDS, words, wordsLen);
            MemorySegment palSeg = palIntsLen == 0
                    ? MemorySegment.NULL
                    : segs.ints(CallSegments.SLOT_CHUNK_IDS, palInts, palIntsLen);
            return (int) this.mhChunkWriteStorageWords.invokeExact(
                    headerByte,
                    wordsSeg, wordsLen,
                    writePalHeader ? 1 : 0, palHeaderCount,
                    palSeg, palIntsLen,
                    segs.bytes(CallSegments.SLOT_CHUNK_OUT, dst, dstOff, dstCap), dstCap);
        } catch (Throwable t) {
            return -1;
        }
    }

    @Override
    public int chunkWriteData3dBatchToArray(short[] heights256,
                                            int secCount, int[] secDesc5x,
                                            int[] allWords, int allWordsLen,
                                            int[] allPal, int allPalLen,
                                            byte[] dst, int dstOff, int dstCap) {
        if (heights256 == null || heights256.length < 256
                || dst == null || dstOff < 0 || dstCap < 512 || dstOff > dst.length - dstCap
                || secCount < 0 || secCount > 32 || allWordsLen < 0 || allPalLen < 0
                || (secCount > 0 && (secDesc5x == null || secDesc5x.length < secCount * 5))
                || (allWordsLen > 0 && (allWords == null || allWordsLen > allWords.length))
                || (allPalLen > 0 && (allPal == null || allPalLen > allPal.length))
                || (secDesc5x != null && (secDesc5x == allWords || secDesc5x == allPal))
                || (allWords != null && allWords == allPal)) {
            return -1;
        }
        try {
            CallSegments segs = CALL_SEGMENTS.get();
            MemorySegment descSeg = secCount == 0
                    ? MemorySegment.NULL
                    : segs.ints(CallSegments.SLOT_CHUNK_ORDER, secDesc5x, secCount * 5);
            MemorySegment wordsSeg = allWordsLen == 0
                    ? MemorySegment.NULL
                    : segs.ints(CallSegments.SLOT_CHUNK_WORDS, allWords, allWordsLen);
            MemorySegment palSeg = allPalLen == 0
                    ? MemorySegment.NULL
                    : segs.ints(CallSegments.SLOT_CHUNK_IDS, allPal, allPalLen);
            return (int) this.mhChunkWriteData3dBatch.invokeExact(
                    segs.shorts(CallSegments.SLOT_HM_SHORTS, heights256, 256),
                    secCount, descSeg,
                    wordsSeg, allWordsLen,
                    palSeg, allPalLen,
                    segs.bytes(CallSegments.SLOT_CHUNK_OUT, dst, dstOff, dstCap), dstCap);
        } catch (Throwable t) {
            return -1;
        }
    }

    @Override
    public int chunkReadData3dBatch(byte[] src, int srcOff, int srcLen,
                                    int secCount,
                                    short[] outHeights256, int[] outSecDesc5x,
                                    int[] outWords, int outWordsCap,
                                    int[] outPal, int outPalCap) {
        if (src == null || srcLen < 512 || secCount < 0 || secCount > 32
                || outHeights256 == null || outHeights256.length < 256
                || (secCount > 0 && (outSecDesc5x == null || outSecDesc5x.length < secCount * 5))
                || outWordsCap < 0 || outPalCap < 0
                || (outWordsCap > 0 && (outWords == null || outWordsCap > outWords.length))
                || (outPalCap > 0 && (outPal == null || outPalCap > outPal.length))
                || (outSecDesc5x != null && (outSecDesc5x == outWords || outSecDesc5x == outPal))
                || (outWords != null && outWords == outPal)) {
            return -1;
        }
        try {
            CallSegments segs = CALL_SEGMENTS.get();
            MemorySegment descSeg = secCount == 0
                    ? MemorySegment.NULL
                    : segs.ints(CallSegments.SLOT_CHUNK_ORDER, outSecDesc5x, secCount * 5);
            MemorySegment wordsSeg = outWordsCap == 0
                    ? MemorySegment.NULL
                    : segs.ints(CallSegments.SLOT_CHUNK_DST_WORDS, outWords, outWordsCap);
            MemorySegment palSeg = outPalCap == 0
                    ? MemorySegment.NULL
                    : segs.ints(CallSegments.SLOT_CHUNK_IDS, outPal, outPalCap);
            return (int) this.mhChunkReadData3dBatch.invokeExact(
                    segs.bytes(CallSegments.SLOT_CHUNK_BYTES, src, srcOff, srcLen), srcLen,
                    secCount,
                    segs.shorts(CallSegments.SLOT_HM_SHORTS, outHeights256, 256),
                    descSeg,
                    wordsSeg, outWordsCap,
                    palSeg, outPalCap);
        } catch (Throwable t) {
            return -1;
        }
    }

    @Override
    public int simWorldSyncChunkBatch(long world, int cx, int cz,
                                      int secCount, int[] secDesc7x,
                                      int[] allWords, int allWordsLen,
                                      byte[] allPal, int allPalLen,
                                      boolean finalize) {
        if (world == 0L || secCount < 0 || secCount > 32 || allWordsLen < 0 || allPalLen < 0
                || (secCount > 0 && (secDesc7x == null || secDesc7x.length < secCount * 7))
                || (allWordsLen > 0 && (allWords == null || allWordsLen > allWords.length))
                || (allPalLen > 0 && (allPal == null || allPalLen > allPal.length))
                || (secDesc7x != null && secDesc7x == allWords)) {
            return -1;
        }
        try {
            CallSegments segs = CALL_SEGMENTS.get();
            MemorySegment descSeg = secCount == 0
                    ? MemorySegment.NULL
                    : segs.ints(CallSegments.SLOT_SYNC_DESC, secDesc7x, secCount * 7);
            MemorySegment wordsSeg = allWordsLen == 0
                    ? MemorySegment.NULL
                    : segs.ints(CallSegments.SLOT_SYNC_WORDS, allWords, allWordsLen);
            MemorySegment palSeg = allPalLen == 0
                    ? MemorySegment.NULL
                    : segs.bytes(CallSegments.SLOT_SYNC_CLASSES, allPal, 0, allPalLen);
            return (int) this.mhWorldSyncChunkBatch.invokeExact(
                    segs.world(world), cx, cz,
                    secCount, descSeg,
                    wordsSeg, allWordsLen,
                    palSeg, allPalLen,
                    finalize ? 1 : 0);
        } catch (Throwable t) {
            return -1;
        }
    }

    @Override
    public int netEncodeEntityMetadata(int count,
                                       int[] keysTypes2x, long[] vals, int[] aux3x,
                                       byte[] strBytes, int strBytesLen,
                                       boolean extraTypeByte,
                                       byte[] out, int outOff, int outCap) {
        if (count < 0 || strBytesLen < 0 || out == null || outCap <= 0
                || (count > 0 && (keysTypes2x == null || count > keysTypes2x.length / 2
                        || vals == null || count > vals.length))
                || (aux3x != null && count > 0 && (count > aux3x.length / 3 || aux3x == keysTypes2x))
                || (strBytesLen > 0 && (strBytes == null || strBytesLen > strBytes.length || strBytes == out))) {
            return -1;
        }
        try {
            CallSegments segs = CALL_SEGMENTS.get();
            MemorySegment ktSeg = count == 0
                    ? MemorySegment.NULL
                    : segs.ints(CallSegments.SLOT_META_KT, keysTypes2x, count * 2);
            MemorySegment valsSeg = count == 0
                    ? MemorySegment.NULL
                    : segs.longs(CallSegments.SLOT_META_VALS, vals, count);
            MemorySegment auxSeg = (aux3x == null || count == 0)
                    ? MemorySegment.NULL
                    : segs.ints(CallSegments.SLOT_META_AUX, aux3x, count * 3);
            MemorySegment strSeg = strBytesLen == 0
                    ? MemorySegment.NULL
                    : segs.bytes(CallSegments.SLOT_META_STR, strBytes, 0, strBytesLen);
            return (int) this.mhNetEncodeEntityMetadata.invokeExact(
                    count,
                    ktSeg, valsSeg, auxSeg,
                    strSeg, strBytesLen,
                    extraTypeByte ? 1 : 0,
                    segs.bytes(CallSegments.SLOT_CHUNK_OUT, out, outOff, outCap), outCap);
        } catch (Throwable t) {
            return -1;
        }
    }

    // ---------- ABI v14: Zero-Slice RFC 1952 GZIP Inspector, Batch PlayerAuthInput & BatchPacket Decoders ----------

    @Override
    public int gzipUncompressedLen(byte[] src, int srcOff, int srcLen) {
        if (src == null || srcOff < 0 || srcLen < 0 || srcOff > src.length - srcLen) {
            return ZLIB_ERR_INVALID_ARG;
        }
        if (srcLen < 18) {
            return ZLIB_ERR_BAD_DATA;
        }
        try {
            CallSegments segs = CALL_SEGMENTS.get();
            return (int) this.mhGzipUncompressedLen.invokeExact(
                    segs.bytesBase(CallSegments.SLOT_ZLIB_SRC, src, srcOff, srcLen), srcOff, srcLen);
        } catch (Throwable t) {
            return ZLIB_ERR_INVALID_ARG;
        }
    }

    @Override
    public int netDecodePlayerAuthInputBatch(byte[] src, int srcCap, int count, int[] bodyRanges2x,
                                             int protoFlags, int actionLimit,
                                             long complexBitsLo, long vehicleBitLo,
                                             int[] outFloatBits25x, long[] outLongs4x, int[] outInts5x) {
        if (src == null || srcCap <= 0 || srcCap > src.length
                || count <= 0 || count > 64
                || bodyRanges2x == null || bodyRanges2x.length < count * 2
                || outFloatBits25x == null || outFloatBits25x.length < count * 25
                || outLongs4x == null || outLongs4x.length < count * 4
                || outInts5x == null || outInts5x.length < count * 5
                || bodyRanges2x == outFloatBits25x || bodyRanges2x == outInts5x || outFloatBits25x == outInts5x) {
            return -1;
        }
        try {
            CallSegments segs = CALL_SEGMENTS.get();
            return (int) this.mhNetDecodePlayerAuthInputBatch.invokeExact(
                    segs.bytesBase(CallSegments.SLOT_AUTH_SRC, src, 0, srcCap), srcCap,
                    count,
                    segs.ints(CallSegments.SLOT_AUTH_RANGES, bodyRanges2x, count * 2),
                    protoFlags, actionLimit,
                    complexBitsLo, vehicleBitLo,
                    segs.ints(CallSegments.SLOT_AUTH_FBITS, outFloatBits25x, count * 25),
                    segs.longs(CallSegments.SLOT_AUTH_LONGS, outLongs4x, count * 4),
                    segs.ints(CallSegments.SLOT_AUTH_INTS, outInts5x, count * 5));
        } catch (Throwable t) {
            return -1;
        }
    }

    @Override
    public int netScanVaruintBatch(byte[] src, int srcOff, int srcLen,
                                   int maxPackets, int[] outQuads4x) {
        if (src == null || srcLen <= 0 || maxPackets <= 0
                || outQuads4x == null || (long) outQuads4x.length < (long) maxPackets * 4L) {
            return -1;
        }
        try {
            CallSegments segs = CALL_SEGMENTS.get();
            return (int) this.mhNetScanVaruintBatch.invokeExact(
                    segs.bytesBase(CallSegments.SLOT_AUTH_SRC, src, srcOff, srcLen), srcOff, srcLen,
                    maxPackets,
                    segs.ints(CallSegments.SLOT_BATCH_QUADS, outQuads4x, maxPackets * 4));
        } catch (Throwable t) {
            return -1;
        }
    }

    // ---------- ABI v15: Fused Inbound Decrypt+Decompress+Scan, NIST P-384 ES384/ECDH & Skin SHA-256/RGBA ----------

    @Override
    public int cipherDecryptVerifyDecompressScanAddress(long decHandle, long bufAddr, int totalLen, long counter,
                                                        boolean prefixed, int defaultFmt,
                                                        byte[] dst, int dstOff, int dstCap,
                                                        int maxPackets, int[] outQuads4x, int[] outStatus3) {
        if (decHandle == 0L || bufAddr == 0L || totalLen < 8 || dstCap < 0 || maxPackets < 0
                || outStatus3 == null || outStatus3.length < 3
                || (dstCap > 0 && (dst == null || dstOff < 0 || dstOff > dst.length - dstCap))
                || (maxPackets > 0 && (outQuads4x == null || outQuads4x == outStatus3
                        || (long) outQuads4x.length < (long) maxPackets * 4L))) {
            return CIPHER_ERR_INVALID_ARG;
        }
        try {
            CallSegments segs = CALL_SEGMENTS.get();
            MemorySegment dstSeg = dstCap == 0
                    ? MemorySegment.NULL
                    : segs.bytesBase(CallSegments.SLOT_ZLIB_DST, dst, dstOff, dstCap);
            MemorySegment quadsSeg = maxPackets == 0
                    ? MemorySegment.NULL
                    : segs.ints(CallSegments.SLOT_BATCH_QUADS, outQuads4x, maxPackets * 4);
            return (int) this.mhCipherDecryptDecompressScan.invokeExact(
                    MemorySegment.ofAddress(decHandle),
                    MemorySegment.ofAddress(bufAddr), 0, totalLen,
                    counter, prefixed ? 1 : 0, defaultFmt,
                    dstSeg, dstCap == 0 ? 0 : dstOff, dstCap,
                    maxPackets, quadsSeg,
                    segs.ints(CallSegments.SLOT_CIPHER_STATUS, outStatus3, 3));
        } catch (Throwable t) {
            return CIPHER_ERR_INVALID_ARG;
        }
    }

    @Override
    public int cipherDecryptVerifyDecompressScanArray(long decHandle, byte[] buf, int bufOff, int totalLen, long counter,
                                                      boolean prefixed, int defaultFmt,
                                                      byte[] dst, int dstOff, int dstCap,
                                                      int maxPackets, int[] outQuads4x, int[] outStatus3) {
        if (decHandle == 0L || buf == null || bufOff < 0 || totalLen < 8 || bufOff > buf.length - totalLen
                || dstCap < 0 || maxPackets < 0 || buf == dst
                || outStatus3 == null || outStatus3.length < 3
                || (dstCap > 0 && (dst == null || dstOff < 0 || dstOff > dst.length - dstCap))
                || (maxPackets > 0 && (outQuads4x == null || outQuads4x == outStatus3
                        || (long) outQuads4x.length < (long) maxPackets * 4L))) {
            return CIPHER_ERR_INVALID_ARG;
        }
        try {
            CallSegments segs = CALL_SEGMENTS.get();
            MemorySegment dstSeg = dstCap == 0
                    ? MemorySegment.NULL
                    : segs.bytesBase(CallSegments.SLOT_ZLIB_DST, dst, dstOff, dstCap);
            MemorySegment quadsSeg = maxPackets == 0
                    ? MemorySegment.NULL
                    : segs.ints(CallSegments.SLOT_BATCH_QUADS, outQuads4x, maxPackets * 4);
            return (int) this.mhCipherDecryptDecompressScan.invokeExact(
                    MemorySegment.ofAddress(decHandle),
                    segs.bytesBase(CallSegments.SLOT_CIPHER_BUF, buf, bufOff, totalLen), bufOff, totalLen,
                    counter, prefixed ? 1 : 0, defaultFmt,
                    dstSeg, dstCap == 0 ? 0 : dstOff, dstCap,
                    maxPackets, quadsSeg,
                    segs.ints(CallSegments.SLOT_CIPHER_STATUS, outStatus3, 3));
        } catch (Throwable t) {
            return CIPHER_ERR_INVALID_ARG;
        }
    }

    @Override
    public int cryptoEs384Verify(byte[] msg, int msgOff, int msgLen,
                                 byte[] sig96, int sigOff,
                                 byte[] pubSec1, int pubOff) {
        if (sig96 == null || pubSec1 == null || msgOff < 0 || msgLen < 0 || sigOff < 0 || pubOff < 0
                || sigOff > sig96.length - 96 || pubOff > pubSec1.length - 97
                || (msgLen > 0 && (msg == null || msgOff > msg.length - msgLen))
                || (msgLen == 0 && msg != null && msgOff > msg.length)) {
            return CIPHER_ERR_INVALID_ARG;
        }
        try {
            CallSegments segs = CALL_SEGMENTS.get();
            MemorySegment msgSeg = msgLen == 0
                    ? MemorySegment.NULL
                    : segs.bytesBase(CallSegments.SLOT_ZLIB_SRC, msg, msgOff, msgLen);
            return (int) this.mhCryptoEs384Verify.invokeExact(
                    msgSeg, msgLen == 0 ? 0 : msgOff, msgLen,
                    segs.bytesBase(CallSegments.SLOT_ZLIB_HDR, sig96, sigOff, 96), sigOff, 96,
                    segs.bytesBase(CallSegments.SLOT_ZLIB_DST, pubSec1, pubOff, 97), pubOff, 97);
        } catch (Throwable t) {
            return CIPHER_ERR_INVALID_ARG;
        }
    }

    @Override
    public int cryptoEs384Sign(byte[] msg, int msgOff, int msgLen,
                               byte[] priv48,
                               byte[] outSig96) {
        if (priv48 == null || priv48.length < 48 || outSig96 == null || outSig96.length < 96
                || msgOff < 0 || msgLen < 0
                || (msgLen > 0 && (msg == null || msgOff > msg.length - msgLen))
                || (msgLen == 0 && msg != null && msgOff > msg.length)
                || outSig96 == priv48 || outSig96 == msg) {
            return CIPHER_ERR_INVALID_ARG;
        }
        try {
            CallSegments segs = CALL_SEGMENTS.get();
            MemorySegment msgSeg = msgLen == 0
                    ? MemorySegment.NULL
                    : segs.bytesBase(CallSegments.SLOT_ZLIB_SRC, msg, msgOff, msgLen);
            return (int) this.mhCryptoEs384Sign.invokeExact(
                    msgSeg, msgLen == 0 ? 0 : msgOff, msgLen,
                    segs.bytesBase(CallSegments.SLOT_ZLIB_HDR, priv48, 0, 48), 48,
                    segs.bytesBase(CallSegments.SLOT_ZLIB_DST, outSig96, 0, 96));
        } catch (Throwable t) {
            return CIPHER_ERR_INVALID_ARG;
        }
    }

    @Override
    public int cryptoP384EcdhSha256(byte[] priv48,
                                    byte[] pubSec1, int pubOff,
                                    byte[] token, int tokenOff, int tokenLen,
                                    byte[] outKey32) {
        if (priv48 == null || priv48.length < 48
                || pubSec1 == null || pubOff < 0 || pubOff > pubSec1.length - 97
                || outKey32 == null || outKey32.length < 32
                || tokenOff < 0 || tokenLen < 0
                || (tokenLen > 0 && (token == null || tokenOff > token.length - tokenLen))
                || (tokenLen == 0 && token != null && tokenOff > token.length)
                || outKey32 == priv48 || outKey32 == pubSec1 || outKey32 == token) {
            return CIPHER_ERR_INVALID_ARG;
        }
        try {
            CallSegments segs = CALL_SEGMENTS.get();
            MemorySegment tokSeg = tokenLen == 0
                    ? MemorySegment.NULL
                    : segs.bytesBase(CallSegments.SLOT_CIPHER_BUF, token, tokenOff, tokenLen);
            return (int) this.mhCryptoP384EcdhSha256.invokeExact(
                    segs.bytesBase(CallSegments.SLOT_ZLIB_HDR, priv48, 0, 48), 48,
                    segs.bytesBase(CallSegments.SLOT_ZLIB_SRC, pubSec1, pubOff, 97), pubOff, 97,
                    tokSeg, tokenLen == 0 ? 0 : tokenOff, tokenLen,
                    segs.bytesBase(CallSegments.SLOT_ZLIB_DST, outKey32, 0, 32));
        } catch (Throwable t) {
            return CIPHER_ERR_INVALID_ARG;
        }
    }

    @Override
    public int cryptoSkinFingerprintSha256(byte[] skinIdUtf8, int skinIdLen,
                                           byte[] geomUtf8, int geomLen,
                                           byte[] patchUtf8, int patchLen,
                                           byte[] capeIdUtf8, int capeIdLen,
                                           int skinW, int skinH, byte[] skinRgba, int skinLen,
                                           int capeW, int capeH, byte[] capeRgba, int capeLen,
                                           byte[] outHash32) {
        if (outHash32 == null || outHash32.length < 32
                || skinIdLen < 0 || geomLen < 0 || patchLen < 0 || capeIdLen < 0 || skinLen < 0 || capeLen < 0
                || (skinIdLen > 0 && (skinIdUtf8 == null || skinIdLen > skinIdUtf8.length))
                || (geomLen > 0 && (geomUtf8 == null || geomLen > geomUtf8.length))
                || (patchLen > 0 && (patchUtf8 == null || patchLen > patchUtf8.length))
                || (capeIdLen > 0 && (capeIdUtf8 == null || capeIdLen > capeIdUtf8.length))
                || (skinLen > 0 && (skinRgba == null || skinLen > skinRgba.length))
                || (capeLen > 0 && (capeRgba == null || capeLen > capeRgba.length))
                || outHash32 == skinIdUtf8 || outHash32 == geomUtf8 || outHash32 == patchUtf8
                || outHash32 == capeIdUtf8 || outHash32 == skinRgba || outHash32 == capeRgba) {
            return CIPHER_ERR_INVALID_ARG;
        }
        try {
            CallSegments segs = CALL_SEGMENTS.get();
            MemorySegment sidSeg = skinIdLen == 0 ? MemorySegment.NULL
                    : segs.bytesBase(CallSegments.SLOT_ZLIB_HDR, skinIdUtf8, 0, skinIdLen);
            MemorySegment geomSeg = geomLen == 0 ? MemorySegment.NULL
                    : segs.bytesBase(CallSegments.SLOT_ZLIB_SRC, geomUtf8, 0, geomLen);
            MemorySegment patchSeg = patchLen == 0 ? MemorySegment.NULL
                    : segs.bytesBase(CallSegments.SLOT_CIPHER_BUF, patchUtf8, 0, patchLen);
            MemorySegment cidSeg = capeIdLen == 0 ? MemorySegment.NULL
                    : segs.bytesBase(CallSegments.SLOT_SKIN_A, capeIdUtf8, 0, capeIdLen);
            MemorySegment skinSeg = skinLen == 0 ? MemorySegment.NULL
                    : segs.bytesBase(CallSegments.SLOT_SKIN_B, skinRgba, 0, skinLen);
            MemorySegment capeSeg = capeLen == 0 ? MemorySegment.NULL
                    : segs.bytesBase(CallSegments.SLOT_SKIN_C, capeRgba, 0, capeLen);
            return (int) this.mhCryptoSkinFingerprintSha256.invokeExact(
                    sidSeg, skinIdLen,
                    geomSeg, geomLen,
                    patchSeg, patchLen,
                    cidSeg, capeIdLen,
                    skinW, skinH, skinSeg, skinLen,
                    capeW, capeH, capeSeg, capeLen,
                    segs.bytesBase(CallSegments.SLOT_ZLIB_DST, outHash32, 0, 32));
        } catch (Throwable t) {
            return CIPHER_ERR_INVALID_ARG;
        }
    }

    @Override
    public int rgbaIsFullyTransparent(byte[] rgba, int off, int len) {
        if (rgba == null || off < 0 || len < 0 || off > rgba.length - len) {
            return -1;
        }
        if (len < 4 || (len & 3) != 0) {
            return 0;
        }
        try {
            CallSegments segs = CALL_SEGMENTS.get();
            return (int) this.mhRgbaIsFullyTransparent.invokeExact(
                    segs.bytesBase(CallSegments.SLOT_SKIN_A, rgba, off, len), off, len);
        } catch (Throwable t) {
            return -1;
        }
    }

    // ---------- ABI v16: Runtime 3D Block-Light BFS, Player View Orderer, NBT Tape Parser & Palette-Mask Cuboid ----------

    @Override
    public long chunkUpdateBlockLightLocal(int secSpan, int boxMinY, int worldMinY, int worldMaxY,
                                           int[] secMeta7x,
                                           int[] allWords, int allWordsLen,
                                           byte[] allPal, int allPalLen,
                                           int airFilter,
                                           int[] packedRoots, int rootsCount,
                                           byte[] blIo, int blIoLen) {
        int slotCount = 9 * secSpan;
        if (secSpan <= 0 || secSpan > 7 || worldMinY > worldMaxY
                || secMeta7x == null || blIo == null
                || secMeta7x.length < slotCount * 7
                || rootsCount < 0 || (rootsCount > 0 && (packedRoots == null || rootsCount > packedRoots.length))
                || allWordsLen < 0 || (allWordsLen > 0 && (allWords == null || allWordsLen > allWords.length))
                || allPalLen < 0 || (allPalLen > 0 && (allPal == null || allPalLen > allPal.length))
                || blIoLen < slotCount * 2048 || blIoLen > blIo.length
                || (allWords != null && (allWords == secMeta7x || allWords == packedRoots))
                || (packedRoots != null && packedRoots == secMeta7x)
                || (allPal != null && allPal == blIo)) {
            return -1L;
        }
        if (rootsCount == 0) {
            return 0L;
        }
        try {
            CallSegments segs = CALL_SEGMENTS.get();
            MemorySegment wordsSeg = allWordsLen == 0
                    ? MemorySegment.NULL
                    : segs.ints(CallSegments.SLOT_CHUNK_WORDS, allWords, allWordsLen);
            MemorySegment palSeg = allPalLen == 0
                    ? MemorySegment.NULL
                    : segs.bytes(CallSegments.SLOT_LIGHT_LUT, allPal, 0, allPalLen);
            return (long) this.mhChunkUpdateBlockLightLocal.invokeExact(
                    secSpan, boxMinY, worldMinY, worldMaxY,
                    segs.ints(CallSegments.SLOT_BL_SEC_META, secMeta7x, slotCount * 7),
                    wordsSeg, allWordsLen,
                    palSeg, allPalLen,
                    airFilter,
                    segs.ints(CallSegments.SLOT_CHUNK_IDS, packedRoots, rootsCount), rootsCount,
                    segs.bytes(CallSegments.SLOT_LIGHT_IO, blIo, 0, blIoLen), blIoLen);
        } catch (Throwable t) {
            return -1L;
        }
    }

    @Override
    public int chunkOrderPlayerView(int centerX, int centerZ, int radius, int nearRing,
                                    int fovMode, double dirX, double dirZ, double fovParam,
                                    int[] offsets, int offsetsLen,
                                    long[] usedKeys, int usedCount,
                                    long[] usedSentBits, int usedSentWords,
                                    long[] outLoad, int outLoadCap,
                                    long[] outUnload, int outUnloadCap,
                                    int[] outCounts2) {
        int neededSentWords = (usedCount + 63) >>> 6;
        if (radius < 0 || radius > 32
                || offsetsLen < 0 || offsetsLen > 4489
                || (offsetsLen > 0 && (offsets == null || offsetsLen > offsets.length))
                || usedCount < 0
                || (usedCount > 0 && (usedKeys == null || usedCount > usedKeys.length
                        || usedSentBits == null || usedSentWords < neededSentWords || usedSentWords > usedSentBits.length))
                || outLoadCap < offsetsLen || (offsetsLen > 0 && (outLoad == null || outLoadCap > outLoad.length))
                || outUnloadCap < usedCount || (usedCount > 0 && (outUnload == null || outUnloadCap > outUnload.length))
                || outCounts2 == null || outCounts2.length < 2
                || (offsets != null && offsets == outCounts2)
                || (outLoad != null && (outLoad == usedKeys || outLoad == usedSentBits || outLoad == outUnload))
                || (outUnload != null && (outUnload == usedKeys || outUnload == usedSentBits))) {
            return -1;
        }
        try {
            CallSegments segs = CALL_SEGMENTS.get();
            MemorySegment offSeg = offsetsLen == 0 ? MemorySegment.NULL
                    : segs.ints(CallSegments.SLOT_CHUNK_ORDER, offsets, offsetsLen);
            MemorySegment ukSeg = usedCount == 0 ? MemorySegment.NULL
                    : segs.longs(CallSegments.SLOT_CHUNK_PAIRS, usedKeys, usedCount);
            MemorySegment usSeg = usedCount == 0 ? MemorySegment.NULL
                    : segs.longs(CallSegments.SLOT_HM_UNRESOLVED, usedSentBits, neededSentWords);
            MemorySegment loadSeg = offsetsLen == 0 ? MemorySegment.NULL
                    : segs.longs(CallSegments.SLOT_CHUNK_PAIRS_OUT, outLoad, outLoadCap);
            MemorySegment unloadSeg = usedCount == 0 ? MemorySegment.NULL
                    : segs.longs(CallSegments.SLOT_INV_SRC, outUnload, outUnloadCap);
            return (int) this.mhChunkOrderPlayerView.invokeExact(
                    centerX, centerZ, radius, nearRing,
                    fovMode, dirX, dirZ, fovParam,
                    offSeg, offsetsLen,
                    ukSeg, usedCount,
                    usSeg, usedCount == 0 ? 0 : neededSentWords,
                    loadSeg, outLoadCap,
                    unloadSeg, outUnloadCap,
                    segs.ints(CallSegments.SLOT_CHUNK_IDS, outCounts2, 2));
        } catch (Throwable t) {
            return -1;
        }
    }

    @Override
    public int nbtParseTape(byte[] src, int srcOff, int srcLen, int fmt,
                            boolean allowMultiRoot, int maxDepth,
                            long[] outTape, int outTapeCapLongs,
                            int[] outMeta2) {
        if (srcOff < 0 || srcLen < 0 || outTapeCapLongs < 0 || maxDepth <= 0 || maxDepth > 512
                || outMeta2 == null || outMeta2.length < 2
                || (srcLen > 0 && (src == null || srcOff > src.length - srcLen))
                || (srcLen == 0 && src != null && srcOff > src.length)
                || (outTapeCapLongs > 0 && (outTape == null || outTapeCapLongs > outTape.length))) {
            return ZLIB_ERR_INVALID_ARG;
        }
        try {
            CallSegments segs = CALL_SEGMENTS.get();
            MemorySegment srcSeg = srcLen == 0
                    ? MemorySegment.NULL
                    : segs.bytesBase(CallSegments.SLOT_ZLIB_SRC, src, srcOff, srcLen);
            MemorySegment tapeSeg = outTapeCapLongs == 0
                    ? MemorySegment.NULL
                    : segs.longs(CallSegments.SLOT_CHUNK_PAIRS_OUT, outTape, outTapeCapLongs);
            return (int) this.mhNbtParseTape.invokeExact(
                    srcSeg, srcLen == 0 ? 0 : srcOff, srcLen,
                    fmt, allowMultiRoot ? 1 : 0, maxDepth,
                    tapeSeg, outTapeCapLongs,
                    segs.ints(CallSegments.SLOT_SCAN_META, outMeta2, 2));
        } catch (Throwable t) {
            return ZLIB_ERR_INVALID_ARG;
        }
    }

    @Override
    public int chunkCheckPaletteMaskBox(int[] srcWords, int srcWordsLen, int srcBits, boolean isPow2,
                                        long allowedMask64,
                                        int x0, int y0, int z0, int x1, int y1, int z1) {
        if (srcWords == null || srcWordsLen <= 0 || srcWordsLen > srcWords.length
                || srcBits <= 0 || srcBits > 16
                || x0 < 0 || y0 < 0 || z0 < 0 || x1 > 15 || y1 > 15 || z1 > 15
                || x0 > x1 || y0 > y1 || z0 > z1) {
            return -1;
        }
        try {
            CallSegments segs = CALL_SEGMENTS.get();
            return (int) this.mhChunkCheckPaletteMaskBox.invokeExact(
                    segs.ints(CallSegments.SLOT_CHUNK_WORDS, srcWords, srcWordsLen), srcWordsLen,
                    srcBits, isPow2 ? 1 : 0,
                    allowedMask64,
                    x0, y0, z0, x1, y1, z1);
        } catch (Throwable t) {
            return -1;
        }
    }
}
