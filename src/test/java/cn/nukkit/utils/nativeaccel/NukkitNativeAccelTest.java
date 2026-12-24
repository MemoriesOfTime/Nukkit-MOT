package cn.nukkit.utils.nativeaccel;

import cn.nukkit.GameVersion;
import cn.nukkit.block.Block;
import cn.nukkit.block.BlockID;
import cn.nukkit.level.format.leveldb.BlockStateMapping;
import cn.nukkit.level.format.leveldb.structure.BlockStateSnapshot;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunk;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunkSection;
import cn.nukkit.level.format.leveldb.structure.StateBlockStorage;
import cn.nukkit.level.generator.noise.vanilla.d.NoiseGeneratorOctavesD;
import cn.nukkit.level.util.BitArrayVersion;
import cn.nukkit.level.util.PalettedBlockStorage;
import cn.nukkit.math.NukkitRandom;
import cn.nukkit.utils.BinaryStream;
import cn.nukkit.utils.ZlibThreadLocal;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class NukkitNativeAccelTest {

    @BeforeAll
    static void initRegistries() {
        Block.init();
    }

    @AfterEach
    void resetNativeOverrides() {
        NukkitNative.resetOverridesForTest();
    }

    @Test
    void testDefaultOptInDisabledAndAbiHandshake() {
        assertFalse(NukkitNative.isZlibEnabled(), "Native modules must be opt-in and off by default");
        assertFalse(NukkitNative.isChunkEnabled());
        assertFalse(NukkitNative.isSimEnabled());
        assertFalse(NukkitNative.isWorldgenEnabled());

        Assumptions.assumeTrue(NukkitNative.isAvailable(), "Native library not built/loaded on this JDK");
        NukkitNativeBackend backend = NukkitNative.backend();
        assertNotNull(backend);
        assertEquals(NukkitNativeBackend.EXPECTED_ABI_VERSION, backend.abiVersion());
        long required = NukkitNativeBackend.FEAT_ZLIB
                | NukkitNativeBackend.FEAT_CHUNK
                | NukkitNativeBackend.FEAT_CRYPTO
                | NukkitNativeBackend.FEAT_SIM
                | NukkitNativeBackend.FEAT_WORLDGEN;
        assertEquals(required, backend.features() & required);
        assertNotNull(NukkitNative.describeCpuCaps());
    }

    @Test
    void testZlibCrossInteroperabilityAndLimits() throws Exception {
        Assumptions.assumeTrue(NukkitNative.isAvailable());
        ZlibThreadLocal zlib = new ZlibThreadLocal();
        Random rng = new Random(0x5EED1234L);

        int[] sizes = {1, 17, 512, 4096, 32768, 131072};
        for (int size : sizes) {
            byte[] payload = new byte[size];
            for (int i = 0; i < size; i++) {
                payload[i] = (byte) ((i % 19 == 0) ? rng.nextInt(256) : (i & 0x3F));
            }

            // Compress with Rust FFM -> decompress with pure Java
            NukkitNative.setOverridesForTest(true, false, false, false, false);
            byte[] nativeZlib = zlib.deflate(payload, 6);
            byte[] nativeRaw = zlib.deflateRaw(payload, 6);
            byte[] nativeMulti = zlib.deflate(new byte[][]{
                    Arrays.copyOfRange(payload, 0, size / 2),
                    Arrays.copyOfRange(payload, size / 2, size)
            }, 6);

            NukkitNative.setOverridesForTest(false, false, false, false, false);
            assertArrayEquals(payload, zlib.inflate(nativeZlib, -1), "Java inflate of Rust zlib size=" + size);
            assertArrayEquals(payload, zlib.inflateRaw(nativeRaw, -1), "Java inflateRaw of Rust raw size=" + size);
            assertArrayEquals(payload, zlib.inflate(nativeMulti, -1), "Java inflate of Rust multi size=" + size);

            // Compress with pure Java -> decompress with Rust FFM
            byte[] javaZlib = zlib.deflate(payload, 6);
            byte[] javaRaw = zlib.deflateRaw(payload, 6);

            NukkitNative.setOverridesForTest(true, false, false, false, false);
            assertArrayEquals(payload, zlib.inflate(javaZlib, -1), "Rust inflate of Java zlib size=" + size);
            assertArrayEquals(payload, zlib.inflateRaw(javaRaw, -1), "Rust inflateRaw of Java raw size=" + size);
        }

        // Verify Deflater.DEFAULT_COMPRESSION (-1) actually compresses (does not clamp to level 0 stored)
        NukkitNative.setOverridesForTest(true, false, false, false, false);
        byte[] repeated = new byte[4096];
        Arrays.fill(repeated, (byte) 'Z');
        byte[] defaultLvlCompressed = zlib.deflate(repeated, -1);
        assertTrue(defaultLvlCompressed.length < 256,
                "level=-1 (DEFAULT_COMPRESSION) must compress repeated data, got " + defaultLvlCompressed.length);
        assertArrayEquals(repeated, zlib.inflate(defaultLvlCompressed, -1));

        // Verify strict < maxSize limit and corrupt data fallback match Java
        NukkitNative.setOverridesForTest(true, false, false, false, false);
        byte[] bomb = new byte[4096];
        Arrays.fill(bomb, (byte) 'A');
        byte[] compressedBomb = zlib.deflate(bomb, 6);
        assertThrows(IOException.class, () -> zlib.inflate(compressedBomb, 4096));
        assertThrows(IOException.class, () -> zlib.inflate(new byte[]{1, 2, 3, 4, 5}, -1));
    }

    @Test
    void testChunkSerializationCompactionBiomesAndLightingParity() {
        Assumptions.assumeTrue(NukkitNative.isAvailable());
        Random rng = new Random(0xC400B10CL);

        // 1. StateBlockStorage network write + compress + grow parity
        StateBlockStorage javaStorage = new StateBlockStorage();
        StateBlockStorage nativeStorage = new StateBlockStorage();
        BlockStateSnapshot[] paletteChoices = {
                BlockStateMapping.get().getState(BlockID.AIR, 0),
                BlockStateMapping.get().getState(BlockID.STONE, 0),
                BlockStateMapping.get().getState(BlockID.DIRT, 0),
                BlockStateMapping.get().getState(BlockID.GRASS_BLOCK, 0),
                BlockStateMapping.get().getState(BlockID.PLANKS, 0),
                BlockStateMapping.get().getState(BlockID.COBBLESTONE, 0),
                BlockStateMapping.get().getState(BlockID.GLASS, 0),
                BlockStateMapping.get().getState(BlockID.SAND, 0),
                BlockStateMapping.get().getState(BlockID.GRAVEL, 0),
                BlockStateMapping.get().getState(BlockID.TORCH, 0),
        };
        for (int i = 0; i < 4096; i++) {
            BlockStateSnapshot s = paletteChoices[rng.nextInt(paletteChoices.length)];
            javaStorage.set(i, s);
            nativeStorage.set(i, s);
        }
        // Overwrite torch entries so compress() actually removes an unused palette entry
        for (int i = 0; i < 4096; i++) {
            if (javaStorage.getBlockState(i).getLegacyId() == BlockID.TORCH) {
                javaStorage.set(i, paletteChoices[1]);
                nativeStorage.set(i, paletteChoices[1]);
            }
        }

        NukkitNative.setOverridesForTest(false, false, false, false, false);
        BinaryStream javaNet = new BinaryStream();
        javaStorage.writeTo(GameVersion.V1_21_130, javaNet, false);
        assertTrue(javaStorage.compress());

        NukkitNative.setOverridesForTest(false, true, false, false, false);
        BinaryStream nativeNet = new BinaryStream();
        nativeStorage.writeTo(GameVersion.V1_21_130, nativeNet, false);
        assertTrue(nativeStorage.compress());

        assertArrayEquals(javaNet.getBuffer(), nativeNet.getBuffer(), "StateBlockStorage network encoding parity");
        for (int i = 0; i < 4096; i++) {
            assertEquals(javaStorage.get(i), nativeStorage.get(i), "Compacted cell parity at " + i);
        }

        // 1b. antiXray + V1_26_60 network encoding parity
        NukkitNative.setOverridesForTest(false, false, false, false, false);
        BinaryStream javaXray = new BinaryStream();
        javaStorage.writeTo(GameVersion.V1_26_60, javaXray, true);
        NukkitNative.setOverridesForTest(false, true, false, false, false);
        BinaryStream nativeXray = new BinaryStream();
        nativeStorage.writeTo(GameVersion.V1_26_60, nativeXray, true);
        assertArrayEquals(javaXray.getBuffer(), nativeXray.getBuffer(), "StateBlockStorage antiXray V1_26_60 parity");

        // 2. PalettedBlockStorage 2D biome columns + writeTo + readFromStorage parity
        byte[] biomeCols = new byte[256];
        for (int i = 0; i < 256; i++) {
            biomeCols[i] = (byte) (1 + (i * 7) % 12);
        }
        NukkitNative.setOverridesForTest(false, false, false, false, false);
        PalettedBlockStorage javaBiomes = PalettedBlockStorage.fromBiomeColumns(biomeCols);
        BinaryStream javaBiomeOut = new BinaryStream();
        javaBiomes.writeTo(javaBiomeOut);

        NukkitNative.setOverridesForTest(false, true, false, false, false);
        PalettedBlockStorage nativeBiomes = PalettedBlockStorage.fromBiomeColumns(biomeCols);
        BinaryStream nativeBiomeOut = new BinaryStream();
        nativeBiomes.writeTo(nativeBiomeOut);

        assertArrayEquals(javaBiomeOut.getBuffer(), nativeBiomeOut.getBuffer(), "PalettedBlockStorage biome parity");

        ByteBuf storageBuf = Unpooled.directBuffer();
        try {
            nativeBiomes.writeToStorage(storageBuf);
            PalettedBlockStorage roundTrip = PalettedBlockStorage.createWithDefaultState(BitArrayVersion.V2, 0);
            roundTrip.readFromStorage(storageBuf);
            assertTrue(nativeBiomes.contentEquals(roundTrip), "readFromStorage native LE words parity");
        } finally {
            storageBuf.release();
        }

        // 3. Multi-section LevelDBChunk heightmap + skylight parity (opaque roof over lower air sections + translucent leaves/water)
        LevelDBChunk javaChunk = new LevelDBChunk(null, 0, 0);
        LevelDBChunk nativeChunk = new LevelDBChunk(null, 0, 0);
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                // Solid floor at y=0 (section 0), opaque stone roof at y=35 (section 2) for x < 8,
                // translucent leaves + water canopy at y=24..28 (section 1) for x >= 8
                javaChunk.setBlock(x, 0, z, BlockID.STONE);
                nativeChunk.setBlock(x, 0, z, BlockID.STONE);
                if (x < 8) {
                    javaChunk.setBlock(x, 35, z, BlockID.STONE);
                    nativeChunk.setBlock(x, 35, z, BlockID.STONE);
                    // Put one block in section 1 so section 1 is materialized with default skylight 15 before zero pass
                    if (z == 0) {
                        javaChunk.setBlock(x, 16, z, BlockID.GLASS);
                        nativeChunk.setBlock(x, 16, z, BlockID.GLASS);
                    }
                } else {
                    javaChunk.setBlock(x, 28, z, BlockID.LEAVES);
                    nativeChunk.setBlock(x, 28, z, BlockID.LEAVES);
                    javaChunk.setBlock(x, 24, z, BlockID.STILL_WATER);
                    nativeChunk.setBlock(x, 24, z, BlockID.STILL_WATER);
                    javaChunk.setBlock(x, 18, z, BlockID.GLASS);
                    nativeChunk.setBlock(x, 18, z, BlockID.GLASS);
                }
            }
        }

        NukkitNative.setOverridesForTest(false, false, false, false, false);
        javaChunk.recalculateHeightMap();
        javaChunk.populateSkyLight();

        NukkitNative.setOverridesForTest(false, true, false, false, false);
        nativeChunk.recalculateHeightMap();
        nativeChunk.populateSkyLight();

        assertArrayEquals(javaChunk.getHeightMapArray(), nativeChunk.getHeightMapArray(), "Multi-section heightmap parity");
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                for (int y = 0; y < 48; y++) {
                    assertEquals(javaChunk.getBlockSkyLight(x, y, z), nativeChunk.getBlockSkyLight(x, y, z),
                            "Multi-section skylight parity at " + x + "," + y + "," + z);
                }
            }
        }
    }

    @Test
    void testRakNetFusedCryptoParityCtrAndCfb8() throws Exception {
        Assumptions.assumeTrue(NukkitNative.isAvailable());
        NukkitNativeBackend backend = NukkitNative.backend();
        assertNotNull(backend);

        byte[] key = new byte[32];
        new Random(0xA35256L).nextBytes(key);
        byte[] plaintext = "Hello Bedrock RakNet fused AES + SHA-256 packet payload!".getBytes();

        for (boolean useCtr : new boolean[]{true, false}) {
            String alg = useCtr ? "AES/CTR/NoPadding" : "AES/CFB8/NoPadding";
            byte[] iv = new byte[16];
            if (useCtr) {
                System.arraycopy(key, 0, iv, 0, 12);
                iv[15] = 2;
            } else {
                System.arraycopy(key, 0, iv, 0, 16);
            }

            Cipher jcaEnc = Cipher.getInstance(alg);
            jcaEnc.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(iv));

            long encHandle = backend.cipherCreate(key, useCtr, true);
            long decHandle = backend.cipherCreate(key, useCtr, false);
            assertNotEquals(0L, encHandle);
            assertNotEquals(0L, decHandle);
            try {
                for (long counter = 0; counter < 4; counter++) {
                    // Expected JCA ciphertext + 8-byte SHA-256 trailer
                    MessageDigest sha = MessageDigest.getInstance("SHA-256");
                    byte[] cntLe = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(counter).array();
                    sha.update(cntLe);
                    sha.update(plaintext);
                    sha.update(key);
                    byte[] mac = Arrays.copyOf(sha.digest(), 8);

                    byte[] jcaInput = new byte[plaintext.length + 8];
                    System.arraycopy(plaintext, 0, jcaInput, 0, plaintext.length);
                    System.arraycopy(mac, 0, jcaInput, plaintext.length, 8);
                    byte[] expectedWire = jcaEnc.update(jcaInput);

                    // Rust fused encrypt
                    byte[] wire = Arrays.copyOf(plaintext, plaintext.length + 8);
                    assertEquals(0, backend.cipherEncryptFusedArray(encHandle, wire, 0, plaintext.length, counter));
                    assertArrayEquals(expectedWire, wire, "Fused encrypt parity alg=" + alg + " cnt=" + counter);

                    // Rust fused decrypt + verify
                    byte[] decBuf = wire.clone();
                    assertEquals(0, backend.cipherDecryptVerifyFusedArray(decHandle, decBuf, 0, decBuf.length, counter));
                    assertArrayEquals(plaintext, Arrays.copyOf(decBuf, plaintext.length));
                }

                // Tampered wire must fail checksum verification with DEC_STATUS_BAD_CHECKSUM
                byte[] wire = Arrays.copyOf(plaintext, plaintext.length + 8);
                assertEquals(0, backend.cipherEncryptFusedArray(encHandle, wire, 0, plaintext.length, 4L));
                wire[wire.length - 1] ^= 0x01;
                assertEquals(NukkitNativeBackend.DEC_STATUS_BAD_CHECKSUM,
                        backend.cipherDecryptVerifyFusedArray(decHandle, wire, 0, wire.length, 4L));
            } finally {
                backend.cipherDestroy(encHandle);
                backend.cipherDestroy(decHandle);
            }
        }
    }

    @Test
    void testWorldgenPerlinOctavesZeroUlpParity() {
        Assumptions.assumeTrue(NukkitNative.isAvailable());
        NukkitRandom r1 = new NukkitRandom(123456789L);
        NukkitRandom r2 = new NukkitRandom(123456789L);
        NoiseGeneratorOctavesD javaNoise = new NoiseGeneratorOctavesD(r1, 16);
        NoiseGeneratorOctavesD nativeNoise = new NoiseGeneratorOctavesD(r2, 16);

        NukkitNative.setOverridesForTest(false, false, false, false, false, false);
        double[] expected = javaNoise.generateNoiseOctaves(null, -64, 0, 128, 5, 17, 5, 684.412, 684.412, 684.412);

        NukkitNative.setOverridesForTest(false, false, false, false, false, true);
        double[] actual = nativeNoise.generateNoiseOctaves(null, -64, 0, 128, 5, 17, 5, 684.412, 684.412, 684.412);

        assertEquals(expected.length, actual.length);
        for (int i = 0; i < expected.length; i++) {
            assertEquals(Double.doubleToRawLongBits(expected[i]), Double.doubleToRawLongBits(actual[i]),
                    "0-ULP Perlin mismatch at index " + i);
        }
    }

    @Test
    void testWorldMirrorClipSweepAndAstarKernels() {
        Assumptions.assumeTrue(NukkitNative.isAvailable());
        NukkitNativeBackend backend = NukkitNative.backend();
        assertNotNull(backend);

        long world = backend.simWorldCreate();
        assertNotEquals(0L, world);
        try {
            // Section (0, 0, 0): solid stone floor at y=0, air everywhere else; wall at x=5, z=0..15, y=1..3
            int[] words = new int[256]; // V2 (2 bits/cell) -> 16 cells/word
            byte[] palClasses = {
                    NukkitNativeBackend.CELL_AIR,
                    NukkitNativeBackend.CELL_SOLID_STD
            };
            for (int x = 0; x < 16; x++) {
                for (int z = 0; z < 16; z++) {
                    for (int y = 0; y < 16; y++) {
                        boolean solid = (y == 0) || (x == 5 && y >= 1 && y <= 3 && z != 10);
                        if (solid) {
                            int idx = (x << 8) | (z << 4) | y;
                            words[idx >>> 4] |= (1 << ((idx & 15) * 2));
                        }
                    }
                }
            }
            // Sync 3x3 chunk neighborhood so A* boundary checks never touch unsynced chunks
            for (int cx = -1; cx <= 1; cx++) {
                for (int cz = -1; cz <= 1; cz++) {
                    assertEquals(0, backend.simWorldSyncSingleton(world, cx, cz, -1, 1, NukkitNativeBackend.CELL_SOLID_STD));
                    if (cx == 0 && cz == 0) {
                        assertEquals(0, backend.simWorldSyncPacked(world, 0, 0, 0, 1, words, words.length, 2, true, palClasses, 2));
                    } else {
                        assertEquals(0, backend.simWorldSyncSingleton(world, cx, cz, 0, 1, NukkitNativeBackend.CELL_AIR));
                    }
                    assertEquals(0, backend.simWorldSyncSingleton(world, cx, cz, 1, 1, NukkitNativeBackend.CELL_AIR));
                    backend.simWorldFinalizeChunk(world, cx, cz);
                }
            }

            // 1. AABB clip onto floor at y=1.0
            double[] bb = {2.2, 1.5, 2.2, 2.8, 3.3, 2.8};
            double[] deltas = new double[3];
            assertEquals(0, backend.simClipAabb(world, bb, 0.2, -1.0, 0.0, true, 0, 255, deltas));
            assertEquals(-0.5, deltas[1], 0.0, "Vertical clip stops exactly on y=1.0 floor");
            assertEquals(1.0, bb[1], 0.0);

            // 2. Slender projectile 10-substep sweep: clear flight vs wall hit at x=5
            int clearSubstep = backend.simSweepSlenderProjectile(
                    world, 1.0, 2.0, 2.0, 1.05, 2.05, 2.05, 0.1, 0.0, 0.0, 0, 255);
            assertEquals(10, clearSubstep, "Clear flight reports 10 (no block hit in 10 substeps)");

            int wallSubstep = backend.simSweepSlenderProjectile(
                    world, 4.5, 2.0, 2.0, 4.55, 2.05, 2.05, 0.1, 0.0, 0.0, 0, 255);
            assertTrue(wallSubstep >= 0 && wallSubstep < 10, "Wall flight reports candidate substep: " + wallSubstep);

            // 3. Off-heap A* routes around wall gap at z=10
            int[] outXyz = new int[128 * 3];
            int wpCount = backend.simAstarWalker(world, 2, 1, 2, 8, 1, 2, 200, outXyz, 128);
            assertTrue(wpCount > 0, "A* must find route through z=10 gap");
            int lastX = outXyz[(wpCount - 1) * 3];
            int lastY = outXyz[(wpCount - 1) * 3 + 1];
            int lastZ = outXyz[(wpCount - 1) * 3 + 2];
            assertTrue(Math.abs(lastX - 8) <= 1 && lastY == 1 && Math.abs(lastZ - 2) <= 1,
                    "A* endpoint must overlap goal (8,1,2), got (" + lastX + "," + lastY + "," + lastZ + ")");

            // 4. Safe A* also routes cleanly across open stone floor
            int safeWpCount = backend.simAstarSafeWalker(world, 2, 1, 2, 8, 1, 2, 1, 200, outXyz, 128);
            assertTrue(safeWpCount > 0, "Safe A* must find route through z=10 gap");
        } finally {
            backend.simWorldDestroy(world);
        }
    }

    @Test
    void testWorldMirrorBlockClassificationStrictness() {
        assertEquals(NukkitNativeBackend.CELL_AIR,
                NativeWorldMirror.classifySnapshot(BlockStateMapping.get().getState(BlockID.AIR, 0)));
        assertEquals(NukkitNativeBackend.CELL_SOLID_STD,
                NativeWorldMirror.classifySnapshot(BlockStateMapping.get().getState(BlockID.STONE, 0)));
        assertEquals(NukkitNativeBackend.CELL_SOLID_STD,
                NativeWorldMirror.classifySnapshot(BlockStateMapping.get().getState(BlockID.DIRT, 0)));
        assertEquals(NukkitNativeBackend.CELL_SOLID_ICE,
                NativeWorldMirror.classifySnapshot(BlockStateMapping.get().getState(BlockID.ICE, 0)));
        assertEquals(NukkitNativeBackend.CELL_SOLID_BLUE_ICE,
                NativeWorldMirror.classifySnapshot(BlockStateMapping.get().getState(BlockID.BLUE_ICE, 0)));

        // Non-unit, multi-box, neighbor-dependent, barrier, fluid, and entity-collision blocks MUST fall back to Java
        int[] mustFallback = {
                BlockID.CAULDRON_BLOCK,
                BlockID.HOPPER_BLOCK,
                BlockID.WOOD_STAIRS,
                BlockID.FENCE,
                BlockID.COBBLE_WALL,
                BlockID.GLASS_PANE,
                BlockID.BARRIER,
                BlockID.ANVIL,
                BlockID.CHEST,
                BlockID.STILL_WATER,
                BlockID.STILL_LAVA,
                BlockID.COBWEB,
                BlockID.CACTUS,
                BlockID.SOUL_SAND,
                BlockID.HONEY_BLOCK,
                BlockID.SLIME_BLOCK,
                BlockID.POWDER_SNOW,
                BlockID.SWEET_BERRY_BUSH,
                BlockID.SCAFFOLDING,
        };
        for (int id : mustFallback) {
            BlockStateSnapshot snap = BlockStateMapping.get().getState(id, 0);
            assertEquals(NukkitNativeBackend.CELL_SPECIAL_FALLBACK,
                    NativeWorldMirror.classifySnapshot(snap),
                    "Block id=" + id + " MUST classify as CELL_SPECIAL_FALLBACK");
        }
    }
}
