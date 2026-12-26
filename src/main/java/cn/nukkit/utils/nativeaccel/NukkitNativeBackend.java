package cn.nukkit.utils.nativeaccel;

/**
 * Low-level contract implemented by the Java 22+ FFM bridge ({@code META-INF/versions/22})
 * against {@code libnukkit_native}. Java 17 base classes compile cleanly against this type
 * without referencing {@code java.lang.foreign}.
 */
public abstract class NukkitNativeBackend {

    public static final int EXPECTED_ABI_VERSION = 16;

    public static final long FEAT_ZLIB = 1L << 0;
    public static final long FEAT_CRYPTO = 1L << 1;
    public static final long FEAT_CHUNK = 1L << 2;
    public static final long FEAT_WORLDGEN = 1L << 3;
    public static final long FEAT_SIM = 1L << 4;
    public static final long FEAT_NETWORK = 1L << 5;
    public static final long FEAT_NBT = 1L << 6;
    public static final long FEAT_VOXEL = 1L << 7;

    public static final int NBT_FMT_LE = 0;
    public static final int NBT_FMT_BE = 1;
    public static final int NBT_FMT_NETWORK = 2;
    public static final int NBT_FMT_NETWORK_BE = 3;

    public static final int FOV_MODE_ZERO_SQRT_CONE = 0;
    public static final int FOV_MODE_EUCLIDEAN_COS = 1;

    public static final int NBT_TAPE_FLAG_NAME_ASCII = 1 << 0;
    public static final int NBT_TAPE_FLAG_STR_ASCII = 1 << 1;
    public static final int NBT_TAPE_FLAG_COMPOUND_DUP_KEYS = 1 << 2;

    public static final byte XRAY_PAL_OPAQUE = 1 << 0;
    public static final byte XRAY_PAL_ORE = 1 << 1;

    public static final int SEC_KIND_EMPTY_AIR = 0;
    public static final int SEC_KIND_UNIFORM_STONE = 1;
    public static final int SEC_KIND_UNIFORM_WATER = 2;
    public static final int SEC_KIND_V1_AIR_STONE = 3;
    public static final int SEC_KIND_V2_AIR_STONE_WATER = 4;

    public static final int CAVE_BIOME_FLAG_CAVE_FLOOR = 0x8000_0000;
    public static final int CAVE_BIOME_FLAG_COVERED_STATIC = 0x4000_0000;
    public static final int CAVE_BIOME_FLAG_COVERED_XZ_LUT = 0x2000_0000;
    public static final int CAVE_BIOME_FLAG_COVERED_MESA_DYN = 0x1000_0000;
    public static final int CAVE_CELL_DYNAMIC_SURFACE_BIT = 0x8000_0000;

    public static final long CAP_X86_AVX2 = 1L << 0;
    public static final long CAP_X86_AVX512F = 1L << 1;
    public static final long CAP_X86_AESNI = 1L << 2;
    public static final long CAP_X86_SHANI = 1L << 3;
    public static final long CAP_X86_BMI2 = 1L << 4;
    public static final long CAP_ARM_NEON = 1L << 8;
    public static final long CAP_ARM_AES = 1L << 9;
    public static final long CAP_ARM_SHA2 = 1L << 10;

    public static final int ZLIB_FMT_RAW = 0;
    public static final int ZLIB_FMT_ZLIB = 1;
    public static final int ZLIB_FMT_GZIP = 2;
    public static final int ZLIB_FMT_SNAPPY = 3;
    public static final int ZLIB_FMT_NONE = 0xFF;

    public static final int ZLIB_ERR_INVALID_ARG = -1;
    public static final int ZLIB_ERR_INSUFFICIENT_SPACE = -2;
    public static final int ZLIB_ERR_BAD_DATA = -3;

    public static final int PF_AUTH_V1_19_0_29 = 1 << 0;
    public static final int PF_AUTH_V1_19_70_24 = 1 << 1;
    public static final int PF_AUTH_V1_20_60 = 1 << 2;
    public static final int PF_AUTH_V1_20_70 = 1 << 3;
    public static final int PF_AUTH_V1_21_40 = 1 << 4;
    public static final int PF_AUTH_V1_21_50 = 1 << 5;
    public static final int PF_AUTH_V2168 = 1 << 6;
    public static final int PF_AUTH_V2192 = 1 << 7;

    public static final int OUT_AUTH_HAS_INTERACTION_MODEL = 1 << 0;
    public static final int OUT_AUTH_HAS_INTERACT_ROT = 1 << 1;
    public static final int OUT_AUTH_HAS_VR_GAZE = 1 << 2;
    public static final int OUT_AUTH_HAS_VEHICLE_ROT = 1 << 3;
    public static final int OUT_AUTH_HAS_PREDICTED_VEHICLE = 1 << 4;
    public static final int OUT_AUTH_HAS_ANALOG_MOVE = 1 << 5;
    public static final int OUT_AUTH_HAS_CAMERA_ORIENTATION = 1 << 6;
    public static final int OUT_AUTH_HAS_RAW_MOVE = 1 << 7;

    public static final int CIPHER_ERR_INVALID_ARG = -1;
    public static final int CIPHER_ERR_INSUFFICIENT_SPACE = -2;
    public static final int CIPHER_ERR_COMPRESS_FAILED = -4;
    public static final int CIPHER_ERR_WRONG_DIRECTION = -5;

    public static final int DEC_STATUS_DECOMPRESSED = 0;
    public static final int DEC_STATUS_BAD_CHECKSUM = 1;
    public static final int DEC_STATUS_FALLBACK_INPLACE = 2;

    public static final int BL_SEC_FLAG_EMPTY = 1 << 0;
    public static final int BL_SEC_FLAG_NEEDS_SEED = 1 << 1;
    public static final int BL_SEC_FLAG_HAS_EXISTING_BL = 1 << 2;

    public static final byte CELL_AIR = 0;
    public static final byte CELL_SOLID_STD = 1;
    public static final byte CELL_SOLID_ICE = 2;
    public static final byte CELL_SOLID_BLUE_ICE = 3;
    public static final byte CELL_PASSABLE_DRY = 4;
    public static final byte CELL_SPECIAL_FALLBACK = (byte) 255;

    public static final int IN_ON_GROUND = 1 << 0;
    public static final int IN_HAS_TARGET = 1 << 1;
    public static final int IN_HAS_FOLLOW_TARGET = 1 << 2;
    public static final int IN_CAN_ROTATE = 1 << 3;
    public static final int IN_MOB_AI_ENABLED = 1 << 4;
    public static final int IN_NEEDS_TARGET_SEARCH = 1 << 5;
    public static final int IN_TARGETS_ONLY_PLAYERS = 1 << 6;
    public static final int IN_IS_HOSTILE_MOB = 1 << 7;
    public static final int IN_IS_DROWNED_GOLEM_SHORSE = 1 << 8;
    public static final int IN_HAS_VIEWERS = 1 << 9;
    public static final int IN_ACTIVATION_CHECK = 1 << 10;
    public static final int IN_SUN_SENSITIVE = 1 << 11;
    public static final int IN_LOOKUP_FOR_TARGET = 1 << 12;

    // Archetype ID packed into bits 16..23 of inFlags for simStepWalkersBatchV2
    public static final int ARCH_SHIFT = 16;
    public static final int ARCH_ZOMBIE = 0;
    public static final int ARCH_COW_ADULT = 1;
    public static final int ARCH_COW_BABY = 2;
    public static final int ARCH_PIG_ADULT = 3;
    public static final int ARCH_PIG_BABY = 4;
    public static final int ARCH_SHEEP_ADULT = 5;
    public static final int ARCH_SHEEP_BABY = 6;
    public static final int ARCH_CHICKEN_ADULT = 7;
    public static final int ARCH_CHICKEN_BABY = 8;
    public static final int ARCH_SKELETON = 9;
    public static final int ARCH_SKELETON_LIVING = 10;
    public static final int ARCH_VILLAGER_ADULT = 11;
    public static final int ARCH_VILLAGER_BABY = 12;
    public static final int ARCH_HORSE_ADULT = 13;
    public static final int ARCH_CREEPER = 14;
    public static final int ARCH_WITHER_SKELETON = 15;
    public static final int ARCH_ZOMBIE_BABY = 16;
    public static final int ARCH_PIGMAN_ANGRY = 17;
    public static final int ARCH_SPIDER = 18;
    public static final int ARCH_CAVE_SPIDER = 19;
    public static final int ARCH_PIGMAN_BABY = 20;
    public static final int ARCH_SILVERFISH = 21;
    public static final int ARCH_ENDERMITE = 22;
    public static final int ARCH_POLAR_BEAR_ADULT = 23;
    public static final int ARCH_POLAR_BEAR_BABY = 24;
    public static final int ARCH_DROWNED = 25;
    public static final int ARCH_IRON_GOLEM = 26;
    public static final int ARCH_FOX_ADULT = 27;
    public static final int ARCH_FOX_BABY = 28;
    public static final int ARCH_GOAT_ADULT = 29;
    public static final int ARCH_GOAT_BABY = 30;
    public static final int ARCH_PANDA_ADULT = 31;
    public static final int ARCH_PANDA_BABY = 32;
    public static final int ARCH_CAMEL_ADULT = 33;
    public static final int ARCH_CAMEL_BABY = 34;
    public static final int ARCH_SNIFFER_ADULT = 35;
    public static final int ARCH_SNIFFER_BABY = 36;
    public static final int ARCH_ARMADILLO_ADULT = 37;
    public static final int ARCH_ARMADILLO_BABY = 38;
    public static final int ARCH_WANDERING_TRADER = 39;
    public static final int ARCH_UNDEAD_HORSE_BABY = 40;
    public static final int ARCH_PIGLIN_BRUTE = 41;
    public static final int ARCH_RAVAGER = 42;
    public static final int ARCH_HOGLIN = 43;
    public static final int ARCH_VINDICATOR = 44;
    public static final int ARCH_COPPER_GOLEM_ADULT = 45;
    public static final int ARCH_COPPER_GOLEM_BABY = 46;
    public static final int ARCH_LLAMA_ADULT = 47;
    public static final int ARCH_LLAMA_BABY = 48;
    public static final int ARCH_CAT_ADULT = 49;
    public static final int ARCH_CAT_BABY = 50;
    public static final int ARCH_OCELOT_ADULT = 51;
    public static final int ARCH_OCELOT_BABY = 52;
    public static final int ARCH_STRIDER_ADULT = 53;
    public static final int ARCH_STRIDER_BABY = 54;
    public static final int ARCH_EVOKER = 55;
    public static final int ARCH_PILLAGER = 56;
    public static final int ARCH_WITCH = 57;
    public static final int ARCH_WOLF_ADULT = 58;
    public static final int ARCH_WOLF_BABY = 59;

    public static final int JUMP_ARCH_SLIME_S1 = 0;
    public static final int JUMP_ARCH_SLIME_S2 = 1;
    public static final int JUMP_ARCH_SLIME_S4 = 2;
    public static final int JUMP_ARCH_MAGMA_S1 = 3;
    public static final int JUMP_ARCH_MAGMA_S2 = 4;
    public static final int JUMP_ARCH_MAGMA_S3 = 5;
    public static final int JUMP_ARCH_RABBIT_ADULT = 6;
    public static final int JUMP_ARCH_RABBIT_BABY = 7;
    public static final int JUMP_ARCH_FROG_ADULT = 8;
    public static final int JUMP_ARCH_FROG_BABY = 9;

    public static final int PROJ_KIND_MASK = 0xF;
    public static final int PROJ_KIND_ARROW_AIR = 0;
    public static final int PROJ_KIND_ARROW_STUCK = 1;
    public static final int PROJ_KIND_SNOWBALL = 2;
    public static final int PROJ_KIND_EGG = 3;
    public static final int PROJ_KIND_ENDER_PEARL = 4;
    public static final int PROJ_KIND_EXP_BOTTLE = 5;
    public static final int PROJ_KIND_POTION = 6;
    public static final int PROJ_KIND_TRIDENT_AIR = 7;
    public static final int PROJ_KIND_TRIDENT_STUCK = 8;
    public static final int PROJ_KIND_LLAMA_SPIT = 9;
    public static final int PROJ_KIND_WIND_CHARGE = 10;
    public static final int PROJ_KIND_GHAST_FIREBALL = 11;
    public static final int PROJ_KIND_SMALL_FIREBALL = 12;
    public static final int PROJ_KIND_WITHER_SKULL = 13;

    public static final int ASTAR_CERTIFIED_UNREACHABLE = -2;
    public static final int ASTAR_CERTIFIED_UNREACHABLE_SINGLE_CHUNK = -3;
    public static final int IN_PROJ_HAS_HIT_BLOCK = 1 << 4;
    public static final int IN_PROJ_HAS_VIEWERS = 1 << 5;

    public static final int IN_TNT_ON_GROUND = 1 << 0;
    public static final int IN_TNT_HAS_VIEWERS = 1 << 1;

    public static final int IN_FB_BREAK_ON_LAVA = 1 << 0;
    public static final int IN_FB_HAS_VIEWERS = 1 << 1;

    public static final int IN_PICKUP_ON_GROUND = 1 << 0;
    public static final int IN_PICKUP_IS_XPORB = 1 << 1;
    public static final int IN_PICKUP_HAS_ATTRACT = 1 << 2;
    public static final int IN_PICKUP_HAS_VIEWERS = 1 << 3;

    public static final int PF_TARGETABLE_HOSTILE = 1 << 0;

    public static final int OUT_FAST_COMMIT = 1 << 0;
    public static final int OUT_FALLBACK_JAVA = 1 << 1;
    public static final int OUT_IN_TICKING_RANGE = 1 << 2;
    public static final int OUT_ON_GROUND = 1 << 3;
    public static final int OUT_COLLIDED_H = 1 << 4;
    public static final int OUT_COLLIDED_V = 1 << 5;
    public static final int OUT_MOVED = 1 << 6;
    public static final int OUT_CHUNK_CHANGED = 1 << 7;
    public static final int OUT_YAW_CHANGED = 1 << 8;
    public static final int OUT_FALL_RESET = 1 << 9;
    public static final int OUT_TARGET_CHANGED = 1 << 10;
    public static final int OUT_POS_CHANGED = 1 << 11;
    public static final int OUT_MOT_CHANGED = 1 << 12;
    public static final int OUT_STAY_MOVE_CHANGED = 1 << 13;
    public static final int OUT_ANIMAL_LOOK = 1 << 14;
    public static final int OUT_FOLLOW_HEAD_LOOK = 1 << 15;
    public static final int OUT_PICKUP_KEEP_SCHEDULED = 1 << 16;
    public static final int OUT_PROJ_ROT_CHANGED = 1 << 17;
    public static final int OUT_PROJ_KEEP_SCHEDULED = 1 << 18;

    public abstract int abiVersion();

    public abstract long features();

    public abstract long cpuCaps();

    // ---------- Zlib ----------

    public abstract int zlibCompressBound(int inLen, int format);

    public abstract int zlibCompress(
            byte[] src, int srcOff, int srcLen,
            byte[] dst, int dstOff, int dstCap,
            int level, int format);

    public abstract int zlibCompressPrefixed(
            byte[] hdr, int hdrLen,
            byte[] src, int srcOff, int srcLen,
            byte[] dst, int dstOff, int dstCap,
            int level, int format);

    public abstract int zlibCompressToAddress(
            byte[] src, int srcOff, int srcLen,
            long dstAddr, int dstCap,
            int level, int format);

    public abstract int zlibDecompress(
            byte[] src, int srcOff, int srcLen,
            byte[] dst, int dstOff, int dstCap,
            int format);

    // ---------- Chunk ----------

    public abstract int chunkWriteNetworkSection(
            int[] srcWords, int srcWordsLen, int srcBits,
            int[] localNetIds, int paletteLen, int airNetId,
            byte[] out, int outOff, int outCap);

    public abstract int chunkReadWordsLeFromAddress(long srcAddr, int[] dstWords, int wordCount);

    public abstract int chunkReadWordsLeFromArray(byte[] srcBytes, int srcOff, int[] dstWords, int wordCount);

    public abstract int chunkRepackWords(
            int[] srcWords, int srcWordsLen, int srcBits,
            int[] dstWords, int dstWordsLen, int dstBits);

    public abstract int chunkCompactSection(
            int[] srcWords, int srcWordsLen, int srcBits,
            int[] equivalence, int paletteLen,
            int[] dstWords, int dstWordsCap,
            int[] dstOrder, int dstOrderCap);

    public abstract int chunkPopulateSkyLight(
            int[] srcWords, int srcWordsLen, int srcBits, int singletonIdx,
            boolean skipAboveTop, boolean isEmptySection,
            byte[] palAttenuation, int palLen,
            int[] top256, int secBottom, int localLo, int localHi,
            int[] nextLight256, int[] nextDecrease256, int[] zeroTop256,
            byte[] skyIo2048);

    public abstract int chunkScanHeightMapSection(
            int[] srcWords, int srcWordsLen, int srcBits, int singletonIdx,
            byte[] palNonAir, int palLen,
            int secBaseY, int loY, int hiY,
            long[] unresolvedIo4, int[] heightsOut256);

    public abstract int chunkPackBiomeColumns2d(
            byte[] cols256,
            int[] dstWords, int dstWordsCap,
            int[] dstPal, int dstPalCap,
            int[] outMeta3);

    public abstract int chunkWritePalettedSection(
            int headerByte,
            int[] words, int wordsLen,
            int[] palette, int paletteLen,
            byte[] dst, int dstOff, int dstCap);

    public abstract int chunkComputeHiddenOresMask64(
            int[] srcWords, int srcWordsLen, int srcBits,
            byte[] palFlags, int paletteLen,
            short[] boundaryPlanes96, boolean borderOpaqueDefault,
            long[] outHidden64);

    public abstract int chunkWriteNetworkSectionXray64(
            int[] srcWords, int srcWordsLen, int srcBits,
            int[] localNetIds, byte[] palFlags, int paletteLen,
            int airNetId, int replacementNetId,
            short[] boundaryPlanes96, boolean borderOpaqueDefault,
            byte[] out, int outOff, int outCap);

    public abstract int chunkWriteBiomes3dBatch(
            int secCount, int[] secDesc5x,
            int[] allWords, int allWordsLen,
            int[] allPal, int allPalLen,
            byte[] dst, int dstOff, int dstCap);

    // ---------- Crypto ----------

    public abstract long cipherCreate(byte[] key32, boolean useCtr, boolean encrypt);

    public abstract void cipherDestroy(long handle);

    public abstract int cipherEncryptFusedAddress(long handle, long bufAddr, int plaintextLen, long counter);

    public abstract int cipherEncryptFusedArray(long handle, byte[] buf, int off, int plaintextLen, long counter);

    public abstract int cipherCompressEncryptToAddress(
            long encHandle,
            byte[] hdr, int hdrLen,
            byte[] src, int srcOff, int srcLen,
            long dstAddr, int dstCap,
            int level, int format, int prefix, long counter);

    public abstract int cipherDecryptVerifyFusedAddress(long handle, long bufAddr, int totalLen, long counter);

    public abstract int cipherDecryptVerifyFusedArray(long handle, byte[] buf, int off, int totalLen, long counter);

    // ---------- WorldMirror & Sim ----------

    public abstract long simWorldCreate();

    public abstract void simWorldDestroy(long world);

    public abstract void simWorldRemoveChunk(long world, int cx, int cz, int minSy, int maxSy);

    public abstract void simWorldFinalizeChunk(long world, int cx, int cz);

    public abstract int simWorldSyncSingleton(long world, int cx, int cz, int sy, int version, byte cellClass);

    public abstract int simWorldSyncPacked(
            long world, int cx, int cz, int sy, int version,
            int[] words, int wordsLen, int bits, boolean isPow2,
            byte[] palClasses, int palLen);

    public abstract int simClipAabb(
            long world, double[] bbIo6,
            double dx, double dy, double dz,
            boolean yFirst, int worldMinY, int worldMaxY,
            double[] outDeltas3);

    public abstract int simSweepSlenderProjectile(
            long world,
            double origMinX, double origMinY, double origMinZ,
            double origMaxX, double origMaxY, double origMaxZ,
            double stepX, double stepY, double stepZ,
            int worldMinY, int worldMaxY);

    public abstract int simAstarWalker(
            long world,
            int sx, int sy, int sz,
            int gx, int gy, int gz,
            int maxSearchNodes, int[] outXyz, int maxWaypoints);

    // ---------- Worldgen ----------

    public abstract int worldgenOctavesD(
            int[] perms, double[] coords, int octaves,
            double[] out,
            int xOffset, int yOffset, int zOffset,
            int xSize, int ySize, int zSize,
            double xScale, double yScale, double zScale);

    public abstract int worldgenOverworldTerrain(
            int chunkX, int chunkZ, int seaHeight,
            int[] depthPerms, float[] depthCoords, int depthOctaves,
            float[] depth25Override,
            int[] mainPerms, double[] mainCoords, int mainOctaves,
            int[] minPerms, double[] minCoords, int minOctaves,
            int[] maxPerms, double[] maxCoords, int maxOctaves,
            float[] samples162,
            int[] outWords4096, int[] outSecKinds16, int[] outTopY256);

    // ---------- Spatial SAP & Batch Raycast / LOS ----------

    public abstract int simSpatialCollidePairs(
            double[] bbs, int n, double eps,
            int[] outPairs, int maxPairs);

    public abstract int simFilterCollidingBoxes(
            double qMinX, double qMinY, double qMinZ,
            double qMaxX, double qMaxY, double qMaxZ,
            double[] candBbs, int n, double eps,
            int[] outIndices, int outCap);

    public abstract int simRaycastAabbBatch(
            double startX, double startY, double startZ,
            double dirX, double dirY, double dirZ,
            double length, double eps,
            double[] boxes, int n, boolean stopOnFirst,
            int[] outHits, int outCap);

    public abstract int simAmanatidesWooWall(
            long world,
            double startX, double startY, double startZ,
            double endX, double endY, double endZ,
            int worldMinY, int worldMaxY,
            int[] outWall3);

    // ---------- Network Packet Batch Encoders & Framers ----------

    public abstract int netEncodeMoveDeltaBatch(
            int pid, int n,
            long[] eids, int[] flags, byte[] boolMasks,
            int[] xyzBits, double[] rotDeg,
            int bucket, boolean withVaruintFrame,
            byte[] out, int outOff, int outCap,
            int[] outEndOffsets);

    public abstract int netEncodeMoveAbsBatch(
            int pid, int n,
            long[] eids, byte[] moveFlags,
            int[] xyzBits, double[] rotDeg,
            boolean withVaruintFrame,
            byte[] out, int outOff, int outCap,
            int[] outEndOffsets);

    public abstract int netEncodeMotionBatch(
            int pid, int n,
            long[] eids, int[] motionBits, long[] ticks,
            int bucket, boolean withVaruintFrame,
            byte[] out, int outOff, int outCap,
            int[] outEndOffsets);

    public abstract int netFrameVaruintSlices(
            byte[] src, int srcOff, int srcLen,
            int[] offsets, int[] lengths, int count,
            byte[] dst, int dstOff, int dstCap);

    // ---------- Binary NBT Transcoder ----------

    public abstract int nbtTranscode(
            byte[] src, int srcOff, int srcLen, int srcFmt,
            byte[] dst, int dstOff, int dstCap, int dstFmt,
            boolean allowMultiRoot, int maxDepth,
            int[] outConsumed1);

    // ---------- 3D Voxel Flood-Fill & Morphology ----------

    public abstract int voxelBuildTerrainProfile(
            int sx, int sy, int sz, int groundSliceY,
            byte[] cellStates,
            byte[] outCellKind,
            byte[] outHasArch,
            int[] outArchMinDy,
            int[] outGroundSupportDy,
            int[] outDistBlocks,
            byte[] outHasOpenBorderWater);

    // ---------- ABI v12: Overworld 2nd Half, Nether, Liquid Flow, Explosion Unpack, Hopper Match ----------

    public abstract int worldgenOverworldClimateSamples(
            int gridX, int gridZ, int seaHeight,
            byte[] climatePerms23552, double[] climateParams184,
            float[] biomeMods768, float[] outSamples162);

    public abstract int worldgenOverworldBiomes3d(
            int baseX, int baseZ, int seaHeight,
            int minY, int secOffset, int secCount,
            byte[] climatePerms23552, double[] climateParams184,
            float[] biomeMods768, int[] maxCaveY256,
            byte[] outSurface256, int[] outSecDesc,
            int[] outWords, int outWordsCap,
            int[] outPal, int outPalCap);

    public abstract int worldgenCarveCaves(
            long levelSeed, int chunkX, int chunkZ,
            int yBase, int yLen,
            int[] cfg13, float[] sinTable65536,
            int[] biomeInfo256, int[] xzLuts, int xzLutsLen,
            byte[] biomes, int[] cells,
            int[] outDirtyIndices, int outDirtyCap);

    public abstract int worldgenOreVeinCoords(
            long initialSeed, int clusterSize,
            int x, int y, int z,
            int levelMinY, int levelMaxY,
            float[] sinTable65536,
            int[] outXyz, int outCoordsCap,
            long[] outSeed1);

    public abstract int worldgenNetherChunk(
            int chunkX, int chunkZ, int lavaHeight, long initialRngSeed,
            byte[] tempPerms, double[] tempParams, int tempOctaves,
            byte[] humPerms, double[] humParams, int humOctaves,
            int[] simplexPerms1536, float[] simplexParams18,
            byte[] outBiomes256, int[] outSecDesc40,
            int[] outWords4096, int[] outPal128,
            byte[] outLight6144, long[] outRngSeed1);

    public abstract int chunkUnpackBlastResistances(
            int[] words, int wordsLen, int bitsPerEntry,
            double[] palRes, int palLen,
            double[] outRes4096);

    public abstract int simExplosionRays(
            double sourceX, double sourceY, double sourceZ,
            double rayDecay, int minBlockY, int maxBlockY,
            int originX, int originY, int originZ, int genId,
            double[] denseRes32768, int[] hitStamp32768,
            double[] rayForces1352, int[] outHits, int outHitsCap);

    public abstract int simLiquidFlowDirections(
            byte[] status121, int maxCost, boolean skipAllBlocked);

    public abstract long simMatchInventorySlots(
            long[] srcSlots64, int srcLen,
            long[] dstSlots64, int dstLen);

    // ---------- ABI v13: Snappy, xxHash64, SubChunk HeightMap, Storage Words, Data3d, WorldMirror Batch, EntityMetadata ----------

    public abstract int snappyUncompressedLen(byte[] src, int srcOff, int srcLen);

    public abstract long hashXxh64(long seed, byte[] data, int off, int len);

    public abstract int chunkProjectSubchunkHeightmap(
            short[] heights256, int minBlockY, int subWorldY, byte[] outMap256);

    public abstract int chunkWriteStorageWordsToAddress(
            int headerByte,
            int[] words, int wordsLen,
            boolean writePalHeader, int palHeaderCount,
            int[] palInts, int palIntsLen,
            long dstAddr, int dstCap);

    public abstract int chunkWriteStorageWordsToArray(
            int headerByte,
            int[] words, int wordsLen,
            boolean writePalHeader, int palHeaderCount,
            int[] palInts, int palIntsLen,
            byte[] dst, int dstOff, int dstCap);

    public abstract int chunkWriteData3dBatchToArray(
            short[] heights256,
            int secCount, int[] secDesc5x,
            int[] allWords, int allWordsLen,
            int[] allPal, int allPalLen,
            byte[] dst, int dstOff, int dstCap);

    public abstract int chunkReadData3dBatch(
            byte[] src, int srcOff, int srcLen,
            int secCount,
            short[] outHeights256, int[] outSecDesc5x,
            int[] outWords, int outWordsCap,
            int[] outPal, int outPalCap);

    public abstract int simWorldSyncChunkBatch(
            long world, int cx, int cz,
            int secCount, int[] secDesc7x,
            int[] allWords, int allWordsLen,
            byte[] allPal, int allPalLen,
            boolean finalize);

    public abstract int netEncodeEntityMetadata(
            int count,
            int[] keysTypes2x, long[] vals, int[] aux3x,
            byte[] strBytes, int strBytesLen,
            boolean extraTypeByte,
            byte[] out, int outOff, int outCap);

    // ---------- ABI v14: Zero-Slice RFC 1952 GZIP Inspector, Batch PlayerAuthInput & BatchPacket Decoders ----------

    public abstract int gzipUncompressedLen(byte[] src, int srcOff, int srcLen);

    public abstract int netDecodePlayerAuthInputBatch(
            byte[] src, int srcCap, int count, int[] bodyRanges2x,
            int protoFlags, int actionLimit,
            long complexBitsLo, long vehicleBitLo,
            int[] outFloatBits25x, long[] outLongs4x, int[] outInts5x);

    public abstract int netScanVaruintBatch(
            byte[] src, int srcOff, int srcLen,
            int maxPackets, int[] outQuads4x);

    // ---------- ABI v15: Fused Inbound Decrypt+Decompress+Scan, NIST P-384 ES384/ECDH & Skin SHA-256/RGBA ----------

    public abstract int cipherDecryptVerifyDecompressScanAddress(
            long decHandle, long bufAddr, int totalLen, long counter,
            boolean prefixed, int defaultFmt,
            byte[] dst, int dstOff, int dstCap,
            int maxPackets, int[] outQuads4x, int[] outStatus3);

    public abstract int cipherDecryptVerifyDecompressScanArray(
            long decHandle, byte[] buf, int bufOff, int totalLen, long counter,
            boolean prefixed, int defaultFmt,
            byte[] dst, int dstOff, int dstCap,
            int maxPackets, int[] outQuads4x, int[] outStatus3);

    public abstract int cryptoEs384Verify(
            byte[] msg, int msgOff, int msgLen,
            byte[] sig96, int sigOff,
            byte[] pubSec1, int pubOff);

    public abstract int cryptoEs384Sign(
            byte[] msg, int msgOff, int msgLen,
            byte[] priv48,
            byte[] outSig96);

    public abstract int cryptoP384EcdhSha256(
            byte[] priv48,
            byte[] pubSec1, int pubOff,
            byte[] token, int tokenOff, int tokenLen,
            byte[] outKey32);

    public abstract int cryptoSkinFingerprintSha256(
            byte[] skinIdUtf8, int skinIdLen,
            byte[] geomUtf8, int geomLen,
            byte[] patchUtf8, int patchLen,
            byte[] capeIdUtf8, int capeIdLen,
            int skinW, int skinH, byte[] skinRgba, int skinLen,
            int capeW, int capeH, byte[] capeRgba, int capeLen,
            byte[] outHash32);

    public abstract int rgbaIsFullyTransparent(byte[] rgba, int off, int len);

    // ---------- ABI v16: Runtime 3D Block-Light BFS, Player View Orderer, NBT Tape Parser & Palette-Mask Cuboid ----------

    public abstract long chunkUpdateBlockLightLocal(
            int secSpan, int boxMinY, int worldMinY, int worldMaxY,
            int[] secMeta7x,
            int[] allWords, int allWordsLen,
            byte[] allPal, int allPalLen,
            int airFilter,
            int[] packedRoots, int rootsCount,
            byte[] blIo, int blIoLen);

    public abstract int chunkOrderPlayerView(
            int centerX, int centerZ, int radius, int nearRing,
            int fovMode, double dirX, double dirZ, double fovParam,
            int[] offsets, int offsetsLen,
            long[] usedKeys, int usedCount,
            long[] usedSentBits, int usedSentWords,
            long[] outLoad, int outLoadCap,
            long[] outUnload, int outUnloadCap,
            int[] outCounts2);

    public abstract int nbtParseTape(
            byte[] src, int srcOff, int srcLen, int fmt,
            boolean allowMultiRoot, int maxDepth,
            long[] outTape, int outTapeCapLongs,
            int[] outMeta2);

    public abstract int chunkCheckPaletteMaskBox(
            int[] srcWords, int srcWordsLen, int srcBits, boolean isPow2,
            long allowedMask64,
            int x0, int y0, int z0, int x1, int y1, int z1);
}
