package cn.nukkit.utils.nativeaccel;

import cn.nukkit.utils.MainLogger;
import org.jetbrains.annotations.ApiStatus;

import java.lang.ref.Cleaner;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Central facade and kill-switch registry for Nukkit-MOT's Rust native acceleration
 * ({@code libnukkit_native} via JDK 22+ FFM {@code Linker.Option.critical(true)}).
 * <p>
 * Every subsystem degrades transparently to the original Java implementation when disabled
 * or unavailable on the host OS/architecture/JDK.
 */
public final class NukkitNative {

    public static final Cleaner CLEANER = Cleaner.create();

    // Opt-in: the core jar ships to every realm, the Rust path stays off unless the JVM sets -Dnukkit.native=true.
    private static final boolean MASTER_PROP = parseBoolProp("nukkit.native", false);
    // Load the library without enabling any feature (tests enable features explicitly via overrides,
    // so every other suite keeps verifying the exact Java path, including bit-exact JDK zlib output).
    private static final boolean LOAD_ONLY_PROP = parseBoolProp("nukkit.native.loadOnly", false);
    private static final boolean ZLIB_PROP = parseBoolProp("nukkit.native.zlib", true);
    private static final boolean CHUNK_PROP = parseBoolProp("nukkit.native.chunk", true);
    private static final Boolean CRYPTO_PROP = parseOptionalBoolProp("nukkit.native.crypto");
    private static final boolean SIM_PROP = parseBoolProp("nukkit.native.sim", true);
    // Opt-in only: native A* uses floor grid coordinates and deterministic binary-heap tie-breaking,
    // which can pick an alternate equal-cost path compared to Java's (int)-truncated open list.
    private static final boolean ASTAR_PROP = parseBoolProp("nukkit.native.astar", false);
    // Opt-in only: GraalVM x86_64 JIT beats native scalar/4-wide Perlin noise (~0.300 vs 0.328 ms/chunk on 9950X),
    // while ARM64 C2 gains ~1.12x; keep off unless explicitly enabled with -Dnukkit.native.worldgen=true.
    private static final boolean WORLDGEN_PROP = parseBoolProp("nukkit.native.worldgen", false);
    // Enabled by default when native acceleration is active: ABI v12 unpacks canonical blast resistances
    // directly from paletted StateBlockStorage words (cached across cascading TNT/bed rays by storage version)
    // and marches all 1,352 rays in Rust without per-cell Java Block allocations.
    private static final boolean EXPLOSION_PROP = parseBoolProp("nukkit.native.explosion", true);
    private static final boolean TERRAIN_PROP = parseBoolProp("nukkit.native.terrain", true);
    // Opt-in: extracting fields from polymorphic heap List<DataPacket> into SoA arrays adds marshaling overhead;
    // enable explicitly with -Dnukkit.native.network=true or invoke the SoA batch encoders directly.
    private static final boolean NETWORK_PROP = parseBoolProp("nukkit.native.network", false);
    private static final boolean INBOUND_PROP = parseBoolProp("nukkit.native.inbound", true);
    private static final boolean ORDER_CHUNKS_PROP = parseBoolProp("nukkit.native.chunk.orderChunks", false);
    private static volatile boolean orderChunksEnabled = ORDER_CHUNKS_PROP;
    private static final boolean READ_ALL_PROP = parseBoolProp("nukkit.native.nbt.readAll", false);
    private static final boolean NBT_PROP = parseBoolProp("nukkit.native.nbt", true);
    private static final boolean VOXEL_PROP = parseBoolProp("nukkit.native.voxel", true);
    private static final boolean ANTIXRAY3D_PROP = parseBoolProp("nukkit.native.antixray3d", false);

    private static final NukkitNativeBackend BACKEND;
    private static final String LOAD_DIAGNOSTIC;
    private static final long FEATURES;
    private static final long CPU_CAPS;

    private static final boolean DEFAULT_ZLIB;
    private static final boolean DEFAULT_CHUNK;
    private static final boolean DEFAULT_CRYPTO;
    private static final boolean DEFAULT_SIM;
    private static final boolean DEFAULT_ASTAR;
    private static final boolean DEFAULT_WORLDGEN;
    private static final boolean DEFAULT_EXPLOSION;
    private static final boolean DEFAULT_TERRAIN;
    private static final boolean DEFAULT_NETWORK;
    private static final boolean DEFAULT_INBOUND;
    private static final boolean DEFAULT_NBT;
    private static final boolean DEFAULT_VOXEL;
    private static final boolean DEFAULT_ANTIXRAY3D;

    private static volatile boolean zlibEnabled;
    private static volatile boolean chunkEnabled;
    private static volatile boolean cryptoEnabled;
    private static volatile boolean simEnabled;
    private static volatile boolean astarEnabled;
    private static volatile boolean worldgenEnabled;
    private static volatile boolean explosionEnabled;
    private static volatile boolean terrainEnabled;
    private static volatile boolean networkEnabled;
    private static volatile boolean inboundEnabled;
    private static volatile boolean nbtEnabled;
    private static volatile boolean voxelEnabled;
    private static volatile boolean antiXray3dEnabled;
    private static volatile boolean nbtTestOverrideActive;

    private static final AtomicBoolean BANNER_LOGGED = new AtomicBoolean(false);

    static {
        NukkitNativeBackend loaded = null;
        StringBuilder diag = new StringBuilder();
        if (!MASTER_PROP && !LOAD_ONLY_PROP) {
            diag.append("disabled (enable with -Dnukkit.native=true)");
        } else {
            try {
                loaded = NukkitNativePlatform.tryLoad(diag);
                if (loaded != null && loaded.abiVersion() != NukkitNativeBackend.EXPECTED_ABI_VERSION) {
                    diag.append("ABI mismatch: got ").append(loaded.abiVersion())
                            .append(", expected ").append(NukkitNativeBackend.EXPECTED_ABI_VERSION);
                    loaded = null;
                }
            } catch (Throwable t) {
                diag.append(t.getClass().getSimpleName()).append(": ").append(t.getMessage());
                loaded = null;
            }
        }
        BACKEND = loaded;
        LOAD_DIAGNOSTIC = diag.toString();
        FEATURES = loaded != null ? loaded.features() : 0L;
        CPU_CAPS = loaded != null ? loaded.cpuCaps() : 0L;

        boolean hasNative = loaded != null && MASTER_PROP;
        DEFAULT_ZLIB = hasNative && ZLIB_PROP && (FEATURES & NukkitNativeBackend.FEAT_ZLIB) != 0L;
        DEFAULT_CHUNK = hasNative && CHUNK_PROP && (FEATURES & NukkitNativeBackend.FEAT_CHUNK) != 0L;
        // Native Rust AES-256 + SHA-256 beats OpenJDK on x86_64 with hardware AES-NI + SHA-NI,
        // while OpenJDK retains ARMv8 crypto intrinsics on aarch64.
        boolean x86CryptoHw = (CPU_CAPS & (NukkitNativeBackend.CAP_X86_AESNI | NukkitNativeBackend.CAP_X86_SHANI))
                == (NukkitNativeBackend.CAP_X86_AESNI | NukkitNativeBackend.CAP_X86_SHANI);
        boolean wantCrypto = CRYPTO_PROP != null ? CRYPTO_PROP : x86CryptoHw;
        DEFAULT_CRYPTO = hasNative && wantCrypto && (FEATURES & NukkitNativeBackend.FEAT_CRYPTO) != 0L;
        DEFAULT_SIM = hasNative && SIM_PROP && (FEATURES & NukkitNativeBackend.FEAT_SIM) != 0L;
        DEFAULT_ASTAR = hasNative && ASTAR_PROP && (FEATURES & NukkitNativeBackend.FEAT_SIM) != 0L;
        DEFAULT_WORLDGEN = hasNative && WORLDGEN_PROP && (FEATURES & NukkitNativeBackend.FEAT_WORLDGEN) != 0L;
        DEFAULT_EXPLOSION = hasNative && EXPLOSION_PROP && (FEATURES & NukkitNativeBackend.FEAT_SIM) != 0L;
        DEFAULT_TERRAIN = hasNative && TERRAIN_PROP && (FEATURES & NukkitNativeBackend.FEAT_WORLDGEN) != 0L;
        DEFAULT_NETWORK = hasNative && NETWORK_PROP && (FEATURES & NukkitNativeBackend.FEAT_NETWORK) != 0L;
        DEFAULT_INBOUND = hasNative && INBOUND_PROP && (FEATURES & NukkitNativeBackend.FEAT_NETWORK) != 0L;
        DEFAULT_NBT = hasNative && NBT_PROP && (FEATURES & NukkitNativeBackend.FEAT_NBT) != 0L;
        DEFAULT_VOXEL = hasNative && VOXEL_PROP && (FEATURES & NukkitNativeBackend.FEAT_VOXEL) != 0L;
        DEFAULT_ANTIXRAY3D = hasNative && ANTIXRAY3D_PROP && (FEATURES & NukkitNativeBackend.FEAT_CHUNK) != 0L;

        zlibEnabled = DEFAULT_ZLIB;
        orderChunksEnabled = ORDER_CHUNKS_PROP;
        chunkEnabled = DEFAULT_CHUNK;
        cryptoEnabled = DEFAULT_CRYPTO;
        simEnabled = DEFAULT_SIM;
        astarEnabled = DEFAULT_ASTAR;
        worldgenEnabled = DEFAULT_WORLDGEN;
        explosionEnabled = DEFAULT_EXPLOSION;
        terrainEnabled = DEFAULT_TERRAIN;
        networkEnabled = DEFAULT_NETWORK;
        inboundEnabled = DEFAULT_INBOUND;
        nbtEnabled = DEFAULT_NBT;
        voxelEnabled = DEFAULT_VOXEL;
        antiXray3dEnabled = DEFAULT_ANTIXRAY3D;
        nbtTestOverrideActive = false;
    }

    private NukkitNative() {
    }

    private static boolean parseBoolProp(String key, boolean defaultValue) {
        Boolean parsed = parseOptionalBoolProp(key);
        return parsed != null ? parsed : defaultValue;
    }

    private static Boolean parseOptionalBoolProp(String key) {
        String val = System.getProperty(key);
        if (val == null || val.isBlank()) {
            return null;
        }
        String trimmed = val.trim();
        if ("true".equalsIgnoreCase(trimmed) || "1".equals(trimmed)
                || "yes".equalsIgnoreCase(trimmed) || "on".equalsIgnoreCase(trimmed)) {
            return Boolean.TRUE;
        }
        if ("false".equalsIgnoreCase(trimmed) || "0".equals(trimmed)
                || "no".equalsIgnoreCase(trimmed) || "off".equalsIgnoreCase(trimmed)) {
            return Boolean.FALSE;
        }
        return null;
    }

    public static boolean isAvailable() {
        return BACKEND != null;
    }

    public static NukkitNativeBackend backend() {
        return BACKEND;
    }

    public static long cpuCaps() {
        return CPU_CAPS;
    }

    public static long features() {
        return FEATURES;
    }

    public static String loadDiagnostic() {
        return LOAD_DIAGNOSTIC;
    }

    public static boolean isZlibEnabled() {
        return zlibEnabled;
    }

    public static boolean isOrderChunksEnabled() {
        return orderChunksEnabled && chunkEnabled;
    }

    public static boolean isReadAllEnabled() {
        return (READ_ALL_PROP || isNbtTestOverrideActive()) && isNbtEnabled();
    }

    public static boolean isChunkEnabled() {
        return chunkEnabled;
    }

    public static boolean isCryptoEnabled() {
        return cryptoEnabled;
    }

    public static boolean isSimEnabled() {
        return simEnabled;
    }

    public static boolean isAstarEnabled() {
        return astarEnabled;
    }

    public static boolean isWorldgenEnabled() {
        return worldgenEnabled;
    }

    public static boolean isExplosionEnabled() {
        return explosionEnabled;
    }

    public static boolean isTerrainEnabled() {
        return terrainEnabled;
    }

    public static boolean isNetworkEnabled() {
        return networkEnabled;
    }

    public static boolean isInboundEnabled() {
        return inboundEnabled;
    }

    public static boolean isNbtEnabled() {
        return nbtEnabled;
    }

    public static boolean isVoxelEnabled() {
        return voxelEnabled;
    }

    public static boolean isAntiXray3dEnabled() {
        return antiXray3dEnabled;
    }

    public static String describeCpuCaps() {
        List<String> caps = new ArrayList<>(6);
        if ((CPU_CAPS & NukkitNativeBackend.CAP_X86_AVX2) != 0L) caps.add("AVX2");
        if ((CPU_CAPS & NukkitNativeBackend.CAP_X86_AVX512F) != 0L) caps.add("AVX-512");
        if ((CPU_CAPS & NukkitNativeBackend.CAP_X86_AESNI) != 0L) caps.add("AES-NI");
        if ((CPU_CAPS & NukkitNativeBackend.CAP_X86_SHANI) != 0L) caps.add("SHA-NI");
        if ((CPU_CAPS & NukkitNativeBackend.CAP_X86_BMI2) != 0L) caps.add("BMI2");
        if ((CPU_CAPS & NukkitNativeBackend.CAP_ARM_NEON) != 0L) caps.add("NEON");
        if ((CPU_CAPS & NukkitNativeBackend.CAP_ARM_AES) != 0L) caps.add("ARM-AES");
        if ((CPU_CAPS & NukkitNativeBackend.CAP_ARM_SHA2) != 0L) caps.add("ARM-SHA2");
        return caps.isEmpty() ? "scalar" : String.join(",", caps);
    }

    public static String describeActiveModules() {
        List<String> active = new ArrayList<>(13);
        if (zlibEnabled) active.add("zlib");
        if (chunkEnabled) active.add("chunk");
        if (cryptoEnabled) active.add("crypto");
        if (simEnabled) active.add("sim");
        if (astarEnabled) active.add("astar");
        if (worldgenEnabled) active.add("worldgen");
        if (terrainEnabled) active.add("terrain");
        if (explosionEnabled) active.add("explosion");
        if (networkEnabled) active.add("network");
        if (inboundEnabled) active.add("inbound");
        if (nbtEnabled) active.add("nbt");
        if (voxelEnabled) active.add("voxel");
        if (antiXray3dEnabled) active.add("antixray3d");
        return active.isEmpty() ? "none" : String.join(",", active);
    }

    public static void logStartupBanner(MainLogger logger) {
        if (logger == null || !BANNER_LOGGED.compareAndSet(false, true)) {
            return;
        }
        if (BACKEND != null) {
            logger.info("NukkitNative (Rust FFM) loaded: ABI=" + BACKEND.abiVersion()
                    + " caps=[" + describeCpuCaps() + "]"
                    + " active=[" + describeActiveModules() + "]");
        } else if (!MASTER_PROP) {
            logger.info("NukkitNative (Rust FFM): disabled (" + LOAD_DIAGNOSTIC + ")");
        } else {
            logger.info("NukkitNative (Rust FFM): inactive, using Java fallback ("
                    + (LOAD_DIAGNOSTIC.isEmpty() ? "native library not bundled" : LOAD_DIAGNOSTIC) + ")");
        }
    }

    @ApiStatus.Internal
    public static void setOverridesForTest(boolean zlib, boolean chunk, boolean crypto, boolean sim, boolean astar) {
        setOverridesForTest(zlib, chunk, crypto, sim, astar, false);
    }

    @ApiStatus.Internal
    public static void setOverridesForTest(boolean zlib, boolean chunk, boolean crypto, boolean sim, boolean astar, boolean worldgen) {
        boolean ok = BACKEND != null;
        zlibEnabled = ok && zlib && (FEATURES & NukkitNativeBackend.FEAT_ZLIB) != 0L;
        orderChunksEnabled = chunk;
        chunkEnabled = ok && chunk && (FEATURES & NukkitNativeBackend.FEAT_CHUNK) != 0L;
        cryptoEnabled = ok && crypto && (FEATURES & NukkitNativeBackend.FEAT_CRYPTO) != 0L;
        simEnabled = ok && sim && (FEATURES & NukkitNativeBackend.FEAT_SIM) != 0L;
        astarEnabled = ok && astar && (FEATURES & NukkitNativeBackend.FEAT_SIM) != 0L;
        worldgenEnabled = ok && worldgen && (FEATURES & NukkitNativeBackend.FEAT_WORLDGEN) != 0L;
        explosionEnabled = false;
        terrainEnabled = ok && worldgen && (FEATURES & NukkitNativeBackend.FEAT_WORLDGEN) != 0L;
        networkEnabled = false;
        inboundEnabled = false;
        nbtEnabled = false;
        voxelEnabled = false;
        antiXray3dEnabled = false;
        nbtTestOverrideActive = false;
    }

    @ApiStatus.Internal
    public static void setV11OverridesForTest(
            boolean terrain, boolean network, boolean nbt, boolean voxel, boolean antiXray3d) {
        boolean ok = BACKEND != null;
        terrainEnabled = ok && terrain && (FEATURES & NukkitNativeBackend.FEAT_WORLDGEN) != 0L;
        networkEnabled = ok && network && (FEATURES & NukkitNativeBackend.FEAT_NETWORK) != 0L;
        inboundEnabled = ok && network && (FEATURES & NukkitNativeBackend.FEAT_NETWORK) != 0L;
        nbtEnabled = ok && nbt && (FEATURES & NukkitNativeBackend.FEAT_NBT) != 0L;
        voxelEnabled = ok && voxel && (FEATURES & NukkitNativeBackend.FEAT_VOXEL) != 0L;
        antiXray3dEnabled = ok && antiXray3d && (FEATURES & NukkitNativeBackend.FEAT_CHUNK) != 0L;
        nbtTestOverrideActive = nbt;
    }

    @ApiStatus.Internal
    public static boolean isNbtTestOverrideActive() {
        return nbtTestOverrideActive;
    }

    @ApiStatus.Internal
    public static void setInboundOverrideForTest(boolean inbound) {
        inboundEnabled = BACKEND != null && inbound && (FEATURES & NukkitNativeBackend.FEAT_NETWORK) != 0L;
    }

    @ApiStatus.Internal
    public static void setExplosionOverrideForTest(boolean explosion) {
        explosionEnabled = BACKEND != null && explosion && (FEATURES & NukkitNativeBackend.FEAT_SIM) != 0L;
    }

    @ApiStatus.Internal
    public static void resetOverridesForTest() {
        zlibEnabled = DEFAULT_ZLIB;
        orderChunksEnabled = ORDER_CHUNKS_PROP;
        chunkEnabled = DEFAULT_CHUNK;
        cryptoEnabled = DEFAULT_CRYPTO;
        simEnabled = DEFAULT_SIM;
        astarEnabled = DEFAULT_ASTAR;
        worldgenEnabled = DEFAULT_WORLDGEN;
        explosionEnabled = DEFAULT_EXPLOSION;
        terrainEnabled = DEFAULT_TERRAIN;
        networkEnabled = DEFAULT_NETWORK;
        inboundEnabled = DEFAULT_INBOUND;
        nbtEnabled = DEFAULT_NBT;
        voxelEnabled = DEFAULT_VOXEL;
        antiXray3dEnabled = DEFAULT_ANTIXRAY3D;
        nbtTestOverrideActive = false;
    }
}
