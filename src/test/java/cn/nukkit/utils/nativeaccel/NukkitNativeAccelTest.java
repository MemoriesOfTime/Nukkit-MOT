package cn.nukkit.utils.nativeaccel;

import cn.nukkit.GameVersion;
import cn.nukkit.MockServer;
import cn.nukkit.block.Block;
import cn.nukkit.block.BlockID;
import cn.nukkit.level.DimensionData;
import cn.nukkit.level.DimensionEnum;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.generic.serializer.NetworkChunkSerializer;
import cn.nukkit.level.format.leveldb.BlockStateMapping;
import cn.nukkit.level.format.leveldb.LevelDBProvider;
import cn.nukkit.level.format.leveldb.structure.BlockStateSnapshot;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunk;
import cn.nukkit.level.format.leveldb.structure.StateBlockStorage;
import cn.nukkit.level.generator.Normal;
import cn.nukkit.level.generator.PopChunkManager;
import cn.nukkit.level.generator.noise.vanilla.d.NoiseGeneratorOctavesD;
import cn.nukkit.level.util.BitArrayVersion;
import cn.nukkit.level.util.PalettedBlockStorage;
import cn.nukkit.math.NukkitRandom;
import cn.nukkit.nbt.NBTIO;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;
import cn.nukkit.nbt.tag.LongArrayTag;
import cn.nukkit.network.CompressionProvider;
import cn.nukkit.network.RakNetInterface;
import cn.nukkit.network.session.RakNetPlayerSession;
import cn.nukkit.utils.BinaryStream;
import cn.nukkit.utils.CollisionHelper;
import cn.nukkit.utils.ZlibThreadLocal;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.PooledByteBufAllocator;
import io.netty.buffer.Unpooled;
import io.netty.channel.DefaultEventLoop;
import it.unimi.dsi.fastutil.objects.ObjectSet;
import it.unimi.dsi.fastutil.objects.ObjectSets;
import org.cloudburstmc.netty.channel.raknet.RakChildChannel;
import org.cloudburstmc.netty.channel.raknet.config.RakChannelConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import cn.nukkit.network.protocol.MoveEntityDeltaPacket;
import cn.nukkit.network.protocol.ProtocolInfo;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mockito;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class NukkitNativeAccelTest {

    @BeforeAll
    static void initRegistries() {
        MockServer.init();
        Block.init();
        cn.nukkit.Server srv = cn.nukkit.Server.getInstance();
        Mockito.lenient().when(srv.getLanguage()).thenReturn(new cn.nukkit.lang.BaseLang("eng"));
        Mockito.lenient().when(srv.getScheduler()).thenReturn(Mockito.mock(cn.nukkit.scheduler.ServerScheduler.class));
    }

    @AfterEach
    void resetNativeOverrides() {
        NukkitNative.resetOverridesForTest();
    }

    private static void requireNativeAvailable() {
        if (Boolean.getBoolean("nukkit.native") || Boolean.getBoolean("nukkit.native.loadOnly")) {
            assertTrue(NukkitNative.isAvailable(),
                    () -> "NukkitNative expected available on Java 22+: " + NukkitNative.loadDiagnostic());
        } else {
            Assumptions.assumeTrue(NukkitNative.isAvailable(), "Native library not built/loaded on this JDK");
        }
    }

    @Test
    void testDefaultOptInDisabledAndAbiHandshake() {
        if (!Boolean.getBoolean("nukkit.native")) {
            assertFalse(NukkitNative.isZlibEnabled(), "Native modules must be opt-in and off by default");
            assertFalse(NukkitNative.isChunkEnabled());
            assertFalse(NukkitNative.isSimEnabled());
            assertFalse(NukkitNative.isTerrainEnabled());
            assertFalse(NukkitNative.isExplosionEnabled());
            assertFalse(NukkitNative.isInboundEnabled());
            assertFalse(NukkitNative.isNbtEnabled());
            assertFalse(NukkitNative.isVoxelEnabled());
        } else if (NukkitNative.isAvailable()) {
            assertTrue(NukkitNative.isZlibEnabled());
            assertTrue(NukkitNative.isChunkEnabled());
            assertTrue(NukkitNative.isSimEnabled());
            assertTrue(NukkitNative.isTerrainEnabled());
            assertTrue(NukkitNative.isExplosionEnabled());
            assertTrue(NukkitNative.isInboundEnabled());
            assertTrue(NukkitNative.isNbtEnabled());
            assertTrue(NukkitNative.isVoxelEnabled());
        }
        assertFalse(NukkitNative.isAstarEnabled(), "A* pathfinding must remain explicitly opt-in");
        assertFalse(NukkitNative.isWorldgenEnabled());
        assertFalse(NukkitNative.isNetworkEnabled());
        assertFalse(NukkitNative.isAntiXray3dEnabled());

        requireNativeAvailable();
        NukkitNativeBackend backend = NukkitNative.backend();
        assertNotNull(backend);
        assertEquals(16, NukkitNativeBackend.EXPECTED_ABI_VERSION);
        assertEquals(NukkitNativeBackend.EXPECTED_ABI_VERSION, backend.abiVersion());
        long required = NukkitNativeBackend.FEAT_ZLIB
                | NukkitNativeBackend.FEAT_CHUNK
                | NukkitNativeBackend.FEAT_CRYPTO
                | NukkitNativeBackend.FEAT_SIM
                | NukkitNativeBackend.FEAT_WORLDGEN
                | NukkitNativeBackend.FEAT_NETWORK
                | NukkitNativeBackend.FEAT_NBT
                | NukkitNativeBackend.FEAT_VOXEL;
        assertEquals(required, backend.features() & required);
        assertNotNull(NukkitNative.describeCpuCaps());
    }

    @Test
    void testZlibCrossInteroperabilityAndLimits() throws Exception {
        requireNativeAvailable();
        ZlibThreadLocal zlib = new ZlibThreadLocal();
        Random rng = new Random(0x5EED1234L);

        int[] sizes = {1, 17, 512, 4096, 32768, 131072};
        for (int size : sizes) {
            byte[] payload = new byte[size];
            for (int i = 0; i < size; i++) {
                payload[i] = (byte) ((i % 19 == 0) ? rng.nextInt(256) : (i & 0x3F));
            }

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

            byte[] javaZlib = zlib.deflate(payload, 6);
            byte[] javaRaw = zlib.deflateRaw(payload, 6);

            NukkitNative.setOverridesForTest(true, false, false, false, false);
            assertArrayEquals(payload, zlib.inflate(javaZlib, -1), "Rust inflate of Java zlib size=" + size);
            assertArrayEquals(payload, zlib.inflateRaw(javaRaw, -1), "Rust inflateRaw of Java raw size=" + size);
        }

        NukkitNative.setOverridesForTest(true, false, false, false, false);
        byte[] repeated = new byte[4096];
        Arrays.fill(repeated, (byte) 'Z');
        byte[] defaultLvlCompressed = zlib.deflate(repeated, -1);
        assertTrue(defaultLvlCompressed.length < 256,
                "level=-1 (DEFAULT_COMPRESSION) must compress repeated data, got " + defaultLvlCompressed.length);
        assertArrayEquals(repeated, zlib.inflate(defaultLvlCompressed, -1));

        byte[] bomb = new byte[4096];
        Arrays.fill(bomb, (byte) 'A');
        byte[] compressedBomb = zlib.deflate(bomb, 6);
        assertThrows(IOException.class, () -> zlib.inflate(compressedBomb, 4096));
        assertThrows(IOException.class, () -> zlib.inflate(new byte[]{1, 2, 3, 4, 5}, -1));
    }

    @Test
    void testChunkSerializationAntiXray64Biomes3dAndVerifiedNativeLightingParity() {
        requireNativeAvailable();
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

        // 1b. 3D 6-neighbor Anti-Xray64: hides interior buried ore as STONE while keeping cave-exposed ore visible
        boolean prevDiamondXray = Level.xrayableBlocks[BlockID.DIAMOND_ORE];
        Level.xrayableBlocks[BlockID.DIAMOND_ORE] = true;
        try {
            BlockStateSnapshot stone = BlockStateMapping.get().getState(BlockID.STONE, 0);
            BlockStateSnapshot air = BlockStateMapping.get().getState(BlockID.AIR, 0);
            BlockStateSnapshot diamond = BlockStateMapping.get().getState(BlockID.DIAMOND_ORE, 0);
            StateBlockStorage oreSection = new StateBlockStorage(BitArrayVersion.V2);
            StateBlockStorage expected3d = new StateBlockStorage(BitArrayVersion.V2);
            for (int i = 0; i < 4096; i++) {
                oreSection.set(i, stone);
                expected3d.set(i, stone);
            }
            // Buried interior ore at (5, 5, 5) -> hidden as stone
            int buriedIdx = (5 << 8) | (5 << 4) | 5;
            oreSection.set(buriedIdx, diamond);
            expected3d.set(buriedIdx, stone);
            // Exposed cave ore at (10, 10, 10) adjacent to air at (10, 10, 11) -> kept as diamond
            int exposedIdx = (10 << 8) | (10 << 4) | 10;
            int airAdjIdx = (10 << 8) | (10 << 4) | 11;
            oreSection.set(airAdjIdx, air);
            expected3d.set(airAdjIdx, air);
            oreSection.set(exposedIdx, diamond);
            expected3d.set(exposedIdx, diamond);
            // Section-face ore at y=15 (7, 15, 7) without adjacent boundaryPlanes96 -> kept visible (borderOpaqueDefault = false)
            int faceOreIdx = (7 << 8) | (7 << 4) | 15;
            oreSection.set(faceOreIdx, diamond);
            expected3d.set(faceOreIdx, diamond);

            NukkitNative.setOverridesForTest(false, true, false, false, false);
            long[] mask64 = new long[64];
            assertEquals(1, oreSection.computeHiddenOresMask64Native(mask64));

            NukkitNative.setOverridesForTest(false, false, false, false, false);
            NukkitNative.setV11OverridesForTest(false, false, false, false, false);
            BinaryStream exp3dOut = new BinaryStream();
            expected3d.writeTo(GameVersion.V1_26_60, exp3dOut, false);

            NukkitNative.setOverridesForTest(false, true, false, false, false);
            NukkitNative.setV11OverridesForTest(false, false, false, false, true);
            BinaryStream act3dOut = new BinaryStream();
            oreSection.writeTo(GameVersion.V1_26_60, act3dOut, true);
            assertArrayEquals(exp3dOut.getBuffer(), act3dOut.getBuffer(), "3D Anti-Xray64 section wire parity");
        } finally {
            Level.xrayableBlocks[BlockID.DIAMOND_ORE] = prevDiamondXray;
            NukkitNative.setV11OverridesForTest(false, false, false, false, false);
        }

        // 2. Whole-column 24-section 3D BiomePayload batch serialization parity across protocols
        DimensionData overworld = DimensionEnum.OVERWORLD.getDimensionData();
        LevelDBChunk biomeChunk = new LevelDBChunk(null, 4, -7);
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                biomeChunk.setBiomeId(x, 20, z, ((x + z) % 6) + 1);
                biomeChunk.setBiomeId(x, 68, z, (x & 3) == 0 ? 196 : ((z & 1) == 0 ? 4 : 1));
            }
        }
        for (GameVersion ver : new GameVersion[]{GameVersion.V1_20_0_23, GameVersion.V1_21_50, GameVersion.getLastVersion()}) {
            ObjectSet<GameVersion> verSet = ObjectSets.singleton(ver);
            NukkitNative.setOverridesForTest(false, false, false, false, false);
            final byte[][] jBio = new byte[1][];
            NetworkChunkSerializer.serialize(verSet, biomeChunk, cb -> jBio[0] = cb.getBiomes(), false, overworld, true);
            byte[] jPull = NetworkChunkSerializer.serializePullPayload(biomeChunk, ver, 24);

            NukkitNative.setOverridesForTest(false, true, false, false, false);
            final byte[][] rBio = new byte[1][];
            NetworkChunkSerializer.serialize(verSet, biomeChunk, cb -> rBio[0] = cb.getBiomes(), false, overworld, true);
            byte[] rPull = NetworkChunkSerializer.serializePullPayload(biomeChunk, ver, 24);

            assertArrayEquals(jBio[0], rBio[0], "24-section 3D BiomePayload serialize parity on " + ver);
            assertArrayEquals(jPull, rPull, "24-section 3D BiomePayload pull parity on " + ver);
        }

        // 3. Multi-section LevelDBChunk heightmap + skylight parity AND proof that native branch executed
        LevelDBChunk javaChunk = new LevelDBChunk(null, 0, 0);
        LevelDBChunk nativeChunk = new LevelDBChunk(null, 0, 0);
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                javaChunk.setBlock(x, 0, z, BlockID.STONE);
                nativeChunk.setBlock(x, 0, z, BlockID.STONE);
                if (x < 8) {
                    javaChunk.setBlock(x, 35, z, BlockID.STONE);
                    nativeChunk.setBlock(x, 35, z, BlockID.STONE);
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
        long beforeJavaRuns = LevelDBChunk.nativeSkyLightRunsForTest();
        javaChunk.recalculateHeightMap();
        javaChunk.populateSkyLight();
        assertEquals(beforeJavaRuns, LevelDBChunk.nativeSkyLightRunsForTest(),
                "Java skylight path must not increment native run counter");

        NukkitNative.setOverridesForTest(false, true, false, false, false);
        long beforeNativeRuns = LevelDBChunk.nativeSkyLightRunsForTest();
        nativeChunk.recalculateHeightMap();
        nativeChunk.populateSkyLight();
        assertEquals(beforeNativeRuns + 1L, LevelDBChunk.nativeSkyLightRunsForTest(),
                "Native skylight path MUST execute without falling back to super.populateSkyLight()");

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
    void testRakNetFusedCryptoAndSessionSendPacketsWireFramingRoundTrip() throws Exception {
        requireNativeAvailable();
        NukkitNativeBackend backend = NukkitNative.backend();
        assertNotNull(backend);

        byte[] key = new byte[32];
        new Random(0xA35256L).nextBytes(key);
        byte[] plaintext = "Hello Bedrock RakNet fused AES + SHA-256 packet payload!".getBytes(StandardCharsets.UTF_8);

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

                    byte[] wire = Arrays.copyOf(plaintext, plaintext.length + 8);
                    assertEquals(0, backend.cipherEncryptFusedArray(encHandle, wire, 0, plaintext.length, counter));
                    assertArrayEquals(expectedWire, wire, "Fused encrypt parity alg=" + alg + " cnt=" + counter);

                    byte[] decBuf = wire.clone();
                    assertEquals(0, backend.cipherDecryptVerifyFusedArray(decHandle, decBuf, 0, decBuf.length, counter));
                    assertArrayEquals(plaintext, Arrays.copyOf(decBuf, plaintext.length));
                }
            } finally {
                backend.cipherDestroy(encHandle);
                backend.cipherDestroy(decHandle);
            }
        }

        // End-to-end RakNetPlayerSession.sendPackets wire-frame test: must emit a single 0xFE header byte
        // and decrypt + inflate cleanly on the client side without BAD_CHECKSUM!
        DefaultEventLoop loop = new DefaultEventLoop();
        try {
            RakChannelConfig cfg = Mockito.mock(RakChannelConfig.class);
            Mockito.when(cfg.getProtocolVersion()).thenReturn(11);
            RakChildChannel ch = Mockito.mock(RakChildChannel.class);
            Mockito.when(ch.isActive()).thenReturn(true);
            Mockito.when(ch.config()).thenReturn(cfg);
            Mockito.when(ch.eventLoop()).thenReturn(loop);
            io.netty.channel.ChannelFuture closeFut = Mockito.mock(io.netty.channel.ChannelFuture.class);
            Mockito.when(ch.closeFuture()).thenReturn(closeFut);
            AtomicReference<ByteBuf> captured = new AtomicReference<>();
            Mockito.when(ch.writeAndFlush(Mockito.any())).thenAnswer(inv -> {
                Object arg = inv.getArgument(0);
                if (arg instanceof ByteBuf b) {
                    captured.set(b);
                }
                return Mockito.mock(io.netty.channel.ChannelFuture.class);
            });

            RakNetInterface rakIf = Mockito.mock(RakNetInterface.class);
            RakNetPlayerSession session = new RakNetPlayerSession(rakIf, ch);
            session.getState().getProtocol().setGameVersion(GameVersion.getLastVersion());
            session.setCompression(CompressionProvider.ZLIB_RAW);

            SecretKeySpec aesKey = new SecretKeySpec(key, "AES");
            Cipher dummyEnc = Cipher.getInstance("AES/CTR/NoPadding");
            byte[] iv = new byte[16];
            System.arraycopy(key, 0, iv, 0, 12);
            iv[15] = 2;
            dummyEnc.init(Cipher.ENCRYPT_MODE, aesKey, new IvParameterSpec(iv));
            Cipher dummyDec = Cipher.getInstance("AES/CTR/NoPadding");
            dummyDec.init(Cipher.DECRYPT_MODE, aesKey, new IvParameterSpec(iv));

            NukkitNative.setOverridesForTest(true, false, true, false, false);
            session.setEncryption(aesKey, dummyEnc, dummyDec);

            cn.nukkit.Player mockPlayer = Mockito.mock(cn.nukkit.Player.class);
            mockPlayer.protocol = ProtocolInfo.CURRENT_PROTOCOL;
            Mockito.when(mockPlayer.getGameVersion()).thenReturn(GameVersion.getLastVersion());
            session.setPlayer(mockPlayer);

            MoveEntityDeltaPacket pkt = new MoveEntityDeltaPacket();
            pkt.protocol = ProtocolInfo.CURRENT_PROTOCOL;
            pkt.gameVersion = GameVersion.getLastVersion();
            pkt.eid = 42L;
            pkt.flags = 0x3F;
            pkt.x = 120.5f;
            pkt.y = 65.0f;
            pkt.z = -340.25f;
            pkt.pitchDelta = 15.0;
            pkt.yawDelta = 90.0;
            pkt.headYawDelta = 90.0;
            pkt.tryEncode();
            byte[] encodedPkt = pkt.getBuffer();

            BinaryStream expectedBatch = new BinaryStream();
            expectedBatch.putUnsignedVarInt(encodedPkt.length);
            expectedBatch.put(encodedPkt);
            byte[] expectedRawStream = expectedBatch.getBuffer();

            pkt.isEncoded = false;
            CountDownLatch flushed = new CountDownLatch(1);
            session.sendImmediatePacket(pkt, flushed::countDown);
            assertTrue(flushed.await(5, TimeUnit.SECONDS), "QUEUED_FLUSH callback must complete");

            ByteBuf sent = captured.get();
            assertNotNull(sent, "Fused native RakNetPlayerSession.sendPackets must write direct ByteBuf");
            try {
                byte[] wireBytes = new byte[sent.readableBytes()];
                sent.getBytes(sent.readerIndex(), wireBytes);
                assertEquals((byte) 0xFE, wireBytes[0], "First wire byte must be 0xFE");

                // Client-side decrypt of wireBytes[1..] with counter=0 must succeed (status 0, NOT shifted 0xFE 0xFE!)
                long clientDec = backend.cipherCreate(key, true, false);
                assertNotEquals(0L, clientDec);
                try {
                    byte[] encBody = Arrays.copyOfRange(wireBytes, 1, wireBytes.length);
                    assertEquals(0, backend.cipherDecryptVerifyFusedArray(clientDec, encBody, 0, encBody.length, 0L),
                            "Client decrypt of wire[1..] must pass SHA-256 verification");
                    int plainLen = encBody.length - 8;
                    assertEquals((byte) CompressionProvider.ZLIB_RAW.getPrefix(), encBody[0],
                            "Decrypted prefixed batch must start with ZLIB_RAW prefix 0x00, not a duplicate 0xFE");
                    byte[] compressedSlice = Arrays.copyOfRange(encBody, 1, plainLen);
                    byte[] inflated = CompressionProvider.ZLIB_RAW.decompress(compressedSlice);
                    assertArrayEquals(expectedRawStream, inflated, "Round-trip decrypted + inflated batch must match exact input");
                } finally {
                    backend.cipherDestroy(clientDec);
                }
            } finally {
                sent.release();
            }
        } finally {
            loop.shutdownGracefully().syncUninterruptibly();
        }
    }

    @Test
    void testWorldgenPerlinAndOverworldTerrainFusedChunkZeroUlpParity() {
        requireNativeAvailable();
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

        // Full OverworldTerrain 65,536-block chunk synthesis 0-ULP parity across multiple seeds & coordinates
        Level mockLevel = Mockito.mock(Level.class, Mockito.withSettings().stubOnly());
        Mockito.when(mockLevel.getDimensionData()).thenReturn(DimensionEnum.OVERWORLD.getDimensionData());
        Mockito.when(mockLevel.getMinBlockY()).thenReturn(-64);
        Mockito.when(mockLevel.getMaxBlockY()).thenReturn(319);
        LevelProvider mockProvider = Mockito.mock(LevelProvider.class, Mockito.withSettings().stubOnly());
        Mockito.when(mockProvider.getLevel()).thenReturn(mockLevel);
        Mockito.when(mockProvider.getMinBlockY()).thenReturn(-64);
        Mockito.when(mockProvider.getMaxBlockY()).thenReturn(319);

        for (long seed : new long[]{0L, 123456789L, -987654321012345L}) {
            PopChunkManager jWorld = new PopChunkManager(seed, DimensionEnum.OVERWORLD::getDimensionData);
            Normal jGen = new Normal();
            jGen.init(jWorld, new NukkitRandom(seed));

            PopChunkManager rWorld = new PopChunkManager(seed, DimensionEnum.OVERWORLD::getDimensionData);
            Normal rGen = new Normal();
            rGen.init(rWorld, new NukkitRandom(seed));

            for (int[] cc : new int[][]{{0, 0}, {5, -3}, {-17, 29}}) {
                int cx = cc[0], cz = cc[1];
                jWorld.cleanChunks(seed);
                rWorld.cleanChunks(seed);
                LevelDBChunk jChunk = LevelDBChunk.getEmptyChunk(cx, cz, mockProvider);
                LevelDBChunk rChunk = LevelDBChunk.getEmptyChunk(cx, cz, mockProvider);
                jWorld.setChunk(cx, cz, jChunk);
                rWorld.setChunk(cx, cz, rChunk);

                NukkitNative.setOverridesForTest(false, false, false, false, false, false);
                NukkitNative.setV11OverridesForTest(false, false, false, false, false);
                jGen.generateChunk(cx, cz);

                NukkitNative.setOverridesForTest(false, true, false, false, false, false);
                NukkitNative.setV11OverridesForTest(true, false, false, false, false);
                rGen.generateChunk(cx, cz);

                for (int y = -64; y <= 319; y++) {
                    for (int x = 0; x < 16; x++) {
                        for (int z = 0; z < 16; z++) {
                            int jb = jChunk.getFullBlock(x, y, z);
                            int rb = rChunk.getFullBlock(x, y, z);
                            if (jb != rb) {
                                fail("Normal chunk (" + cx + "," + cz + ") seed=" + seed
                                        + " mismatch at (" + x + "," + y + "," + z + "): java=" + jb + " rust=" + rb);
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    void testWorldMirrorClipSweepAndAstarFreshnessAndExactGoalSemantics(@TempDir Path tempDir) throws Exception {
        requireNativeAvailable();
        NukkitNativeBackend backend = NukkitNative.backend();
        assertNotNull(backend);

        long world = backend.simWorldCreate();
        assertNotEquals(0L, world);
        try {
            int[] words = new int[256];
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

            // 1. Exact goal (8, 1, 2) must reach exact (8, 1, 2)
            int[] outXyz = new int[128 * 3];
            int wpCount = backend.simAstarWalker(world, 2, 1, 2, 8, 1, 2, 200, outXyz, 128);
            assertTrue(wpCount > 0, "A* must find route through z=10 gap");
            assertEquals(8, outXyz[(wpCount - 1) * 3]);
            assertEquals(1, outXyz[(wpCount - 1) * 3 + 1]);
            assertEquals(2, outXyz[(wpCount - 1) * 3 + 2]);

            // 2. Exhausted search budget must return -1 (so Java partial-path + reachable=false runs)
            int exhausted = backend.simAstarWalker(world, 2, 1, 2, 14, 1, 2, 3, outXyz, 128);
            assertTrue(exhausted < 0, "Exhausted A* must not report reachable positive path, got " + exhausted);
        } finally {
            backend.simWorldDestroy(world);
        }

        // 3. Live LevelDB chunk mutation after mirror sync: background RouteFinder thread must reject stale mirror (-1)!
        String lvlPath = tempDir.resolve("astar-fresh").toString() + "/";
        LevelDBProvider.generate(lvlPath, "af", 42L, cn.nukkit.level.generator.Flat.class);
        cn.nukkit.Server server = cn.nukkit.Server.getInstance();
        Thread mainThread = Thread.currentThread();
        Mockito.lenient().when(server.isPrimaryThread()).thenAnswer(inv -> Thread.currentThread() == mainThread);
        Level level = new Level(server, "af", lvlPath, LevelDBProvider.class);
        level.initLevel();
        try {
            NukkitNative.setOverridesForTest(false, true, false, true, true);
            for (int cx = -2; cx <= 2; cx++) {
                for (int cz = -2; cz <= 2; cz++) {
                    LevelDBChunk ch = (LevelDBChunk) level.getChunk(cx, cz, true);
                    for (int x = 0; x < 16; x++) {
                        for (int z = 0; z < 16; z++) {
                            ch.setBlock(x, 3, z, BlockID.STONE);
                        }
                    }
                }
            }
            NativeWorldMirror mirror = level.getOrCreateNativeWorldMirror();
            assertNotNull(mirror);
            int[] out = new int[128 * 3];
            // Primary thread syncs and finds straight path (2,4,2) -> (8,4,2)
            int initialWp = mirror.tryAstarWalker(level, 2, 4, 2, 8, 4, 2, 200, out, 128);
            assertTrue(initialWp > 0, "Initial synced mirror must find path");

            // Mutate chunk on main thread WITHOUT re-syncing mirror (seal x=5 wall from z=0..15, y=4..6)
            for (int z = 0; z < 16; z++) {
                level.setBlockAt(5, 4, z, BlockID.STONE, 0);
                level.setBlockAt(5, 5, z, BlockID.STONE, 0);
                level.setBlockAt(5, 6, z, BlockID.STONE, 0);
            }

            // Simulated background RouteFinderThreadPool worker thread MUST detect stale revision and return -1!
            var pool = Executors.newSingleThreadExecutor();
            try {
                Future<Integer> asyncRes = pool.submit(() ->
                        mirror.tryAstarWalker(level, 2, 4, 2, 8, 4, 2, 200, new int[128 * 3], 128));
                assertEquals(-1, asyncRes.get(),
                        "Background A* thread must reject stale mirrored chunk after block mutation");
            } finally {
                pool.shutdownNow();
            }
        } finally {
            level.close();
            Mockito.lenient().when(server.isPrimaryThread()).thenReturn(false);
        }
    }

    @Test
    void testBinaryNbtTranscoderSingleAndMultiRootAllFormatPairs() throws Exception {
        requireNativeAvailable();

        CompoundTag t1 = new CompoundTag("")
                .putString("id", "Chest")
                .putInt("x", -1024)
                .putInt("y", 64)
                .putInt("z", 204899)
                .putByte("isMovable", 1)
                .putShort("CustomShort", -32000)
                .putLong("Seed", Long.MIN_VALUE + 777L)
                .putFloat("Rot", -137.25f)
                .putDouble("ExactPi", Math.PI)
                .putString("CustomName", "Treasure Chest \uD83D\uDC8E UTF-8")
                .putByteArray("Bytes", new byte[]{0, 1, -1, 127, -128})
                .putIntArray("Ints", new int[]{0, -1, 1, Integer.MIN_VALUE, Integer.MAX_VALUE, -99999});
        t1.put("Longs", new LongArrayTag("Longs", new long[]{0L, -1L, Long.MIN_VALUE, Long.MAX_VALUE}));
        ListTag<CompoundTag> items = new ListTag<>("Items");
        items.add(new CompoundTag().putByte("Slot", 0).putString("Name", "minecraft:diamond_sword").putByte("Count", 1));
        items.add(new CompoundTag().putByte("Slot", 26).putString("Name", "minecraft:golden_apple").putByte("Count", 64));
        t1.putList(items);

        CompoundTag t2 = new CompoundTag("")
                .putString("id", "Sign")
                .putInt("x", 15)
                .putInt("y", -60)
                .putInt("z", -33)
                .putString("Text", "Line 1\nLine 2");

        List<CompoundTag> multi = List.of(t1, t2);
        byte[][] javaMulti = {
                NBTIO.write(multi, ByteOrder.LITTLE_ENDIAN, false),
                NBTIO.write(multi, ByteOrder.BIG_ENDIAN, false),
                NBTIO.write(multi, ByteOrder.LITTLE_ENDIAN, true)
        };

        ByteOrder[] orders = {ByteOrder.LITTLE_ENDIAN, ByteOrder.BIG_ENDIAN, ByteOrder.LITTLE_ENDIAN};
        boolean[] nets = {false, false, true};
        NukkitNative.setV11OverridesForTest(false, false, true, false, false);
        for (int s = 0; s < 3; s++) {
            for (int d = 0; d < 3; d++) {
                byte[] out = NBTIO.transcode(javaMulti[s], 0, javaMulti[s].length, orders[s], nets[s], orders[d], nets[d], true);
                assertArrayEquals(javaMulti[d], out, "Multi-root NBT transcode mismatch " + s + " -> " + d);
            }
        }
        assertArrayEquals(javaMulti[2], NBTIO.transcodeLeToNetwork(javaMulti[0], true));
        assertArrayEquals(javaMulti[0], NBTIO.transcodeNetworkToLe(javaMulti[2], true));
        assertThrows(IOException.class, () ->
                NBTIO.transcode(Arrays.copyOf(javaMulti[0], javaMulti[0].length - 3),
                        0, javaMulti[0].length - 3, ByteOrder.LITTLE_ENDIAN, false, ByteOrder.LITTLE_ENDIAN, true, true));
    }

    @Test
    void testSpatialSapRaycastAmanatidesWooAndVoxelMorphologyParity(@TempDir Path tempDir) throws Exception {
        requireNativeAvailable();

        // 1. Spatial SAP & single-box filter
        Random rng = new Random(0x5A9911L);
        int n = 120;
        double[] minsX = new double[n], minsY = new double[n], minsZ = new double[n];
        double[] maxsX = new double[n], maxsY = new double[n], maxsZ = new double[n];
        double[] boxes6 = new double[n * 6];
        for (int i = 0; i < n; i++) {
            double cx = rng.nextDouble() * 24.0;
            double cy = 64.0 + rng.nextDouble() * 6.0;
            double cz = rng.nextDouble() * 24.0;
            minsX[i] = cx - 0.4; maxsX[i] = cx + 0.4;
            minsY[i] = cy;       maxsY[i] = cy + 1.8;
            minsZ[i] = cz - 0.4; maxsZ[i] = cz + 0.4;
            int b = i * 6;
            boxes6[b] = minsX[i]; boxes6[b + 1] = minsY[i]; boxes6[b + 2] = minsZ[i];
            boxes6[b + 3] = maxsX[i]; boxes6[b + 4] = maxsY[i]; boxes6[b + 5] = maxsZ[i];
        }

        int[] jPairs = new int[4096 * 2], rPairs = new int[4096 * 2];
        NukkitNative.setOverridesForTest(false, false, false, false, false);
        int jCount = CollisionHelper.findCollidingPairs(boxes6, n, 0.0, jPairs, 4096);
        NukkitNative.setOverridesForTest(false, false, false, true, false);
        int rCount = CollisionHelper.findCollidingPairs(boxes6, n, 0.0, rPairs, 4096);
        assertEquals(jCount, rCount);

        int[] jIdx = new int[n], rIdx = new int[n];
        NukkitNative.setOverridesForTest(false, false, false, false, false);
        int jHits = CollisionHelper.filterCollidingBoxes(4.0, 63.0, 4.0, 14.0, 69.0, 14.0, boxes6, n, 0.0, jIdx, n);
        NukkitNative.setOverridesForTest(false, false, false, true, false);
        int rHits = CollisionHelper.filterCollidingBoxes(4.0, 63.0, 4.0, 14.0, 69.0, 14.0, boxes6, n, 0.0, rIdx, n);
        assertEquals(jHits, rHits);
        assertArrayEquals(Arrays.copyOf(jIdx, jHits), Arrays.copyOf(rIdx, rHits));

        // 2. Batch 3D Slabs raycast
        int[] jRayHits = new int[n], rRayHits = new int[n];
        NukkitNative.setOverridesForTest(false, false, false, false, false);
        int jRay = CollisionHelper.raycastAabbBatch(1.0, 65.5, 1.0, 0.7, 0.05, 0.7, 30.0, 1.0e-9, boxes6, n, false, jRayHits, n);
        NukkitNative.setOverridesForTest(false, false, false, true, false);
        int rRay = CollisionHelper.raycastAabbBatch(1.0, 65.5, 1.0, 0.7, 0.05, 0.7, 30.0, 1.0e-9, boxes6, n, false, rRayHits, n);
        assertEquals(jRay, rRay);
        assertArrayEquals(Arrays.copyOf(jRayHits, jRay), Arrays.copyOf(rRayHits, rRay));

        // 3. Amanatides-Woo 3D voxel wall trace over live LevelDB world
        String lvlPath = tempDir.resolve("woo-lvl").toString() + "/";
        LevelDBProvider.generate(lvlPath, "woo", 7L, cn.nukkit.level.generator.Flat.class);
        Level level = new Level(cn.nukkit.Server.getInstance(), "woo", lvlPath, LevelDBProvider.class);
        level.initLevel();
        try {
            NukkitNative.setOverridesForTest(false, true, false, true, false);
            LevelDBChunk ch = (LevelDBChunk) level.getChunk(0, 0, true);
            ch.setBlock(6, 10, 6, BlockID.STONE);
            int[] hit = new int[3];
            assertEquals(1, CollisionHelper.traceAmanatidesWooWallNative(level, 2.5, 10.5, 6.5, 9.5, 10.5, 6.5, hit));
            assertArrayEquals(new int[]{6, 10, 6}, hit);
            assertEquals(0, CollisionHelper.traceAmanatidesWooWallNative(level, 2.5, 12.5, 6.5, 9.5, 12.5, 6.5, hit));
        } finally {
            level.close();
        }

        // 4. 3D Voxel morphology terrain profile
        NukkitNative.setV11OverridesForTest(false, false, false, true, false);
        int sx = 12, sy = 8, sz = 12, area = sx * sz, total = area * sy;
        byte[] cs = new byte[total];
        for (int z = 0; z < sz; z++) {
            for (int x = 0; x < sx; x++) {
                cs[z * sx + x] = 1; // y=0 raw terrain
            }
        }
        cs[2 * area + 5 * sx + 5] = 8; // arch column at (5, 5), y=2
        byte[] outKind = new byte[total], outHasArch = new byte[area], outWater = new byte[area];
        int[] outMin = new int[area], outSup = new int[area], outDist = new int[area];
        assertEquals(0, CollisionHelper.buildVoxelTerrainProfileNative(
                sx, sy, sz, 2, cs, outKind, outHasArch, outMin, outSup, outDist, outWater));
        assertEquals(1, outHasArch[5 * sx + 5]);
        assertEquals(0, outDist[5 * sx + 5]);
        assertEquals(1, outDist[5 * sx + 6]);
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

        int[] mustFallback = {
                BlockID.CAULDRON_BLOCK, BlockID.HOPPER_BLOCK, BlockID.WOOD_STAIRS,
                BlockID.FENCE, BlockID.COBBLE_WALL, BlockID.GLASS_PANE, BlockID.BARRIER,
                BlockID.ANVIL, BlockID.CHEST, BlockID.STILL_WATER, BlockID.STILL_LAVA,
                BlockID.COBWEB, BlockID.CACTUS, BlockID.SOUL_SAND, BlockID.HONEY_BLOCK,
                BlockID.SLIME_BLOCK, BlockID.POWDER_SNOW, BlockID.SWEET_BERRY_BUSH, BlockID.SCAFFOLDING,
        };
        for (int id : mustFallback) {
            BlockStateSnapshot snap = BlockStateMapping.get().getState(id, 0);
            assertEquals(NukkitNativeBackend.CELL_SPECIAL_FALLBACK,
                    NativeWorldMirror.classifySnapshot(snap),
                    "Block id=" + id + " MUST classify as CELL_SPECIAL_FALLBACK");
        }
    }

    @Test
    void testAbiV12WorldgenNetherLiquidExplosionHopperAndDirectZlibZeroUlpParity(@TempDir Path tempDir) throws Exception {
        requireNativeAvailable();
        NukkitNativeBackend backend = NukkitNative.backend();
        assertNotNull(backend);
        assertTrue(backend.abiVersion() >= 12);

        // 1. Overworld 2nd Half: OverworldClimate 81 samples + BiomeSelector 3D cave biomes + OverworldTerrain + PopulatorCaves + PopulatorOre
        Level overworldMockLevel = Mockito.mock(Level.class, Mockito.withSettings().stubOnly());
        Mockito.when(overworldMockLevel.getDimensionData()).thenReturn(DimensionEnum.OVERWORLD.getDimensionData());
        Mockito.when(overworldMockLevel.getMinBlockY()).thenReturn(-64);
        Mockito.when(overworldMockLevel.getMaxBlockY()).thenReturn(319);
        LevelProvider overworldProvider = Mockito.mock(LevelProvider.class, Mockito.withSettings().stubOnly());
        Mockito.when(overworldProvider.getLevel()).thenReturn(overworldMockLevel);
        Mockito.when(overworldProvider.getMinBlockY()).thenReturn(-64);
        Mockito.when(overworldProvider.getMaxBlockY()).thenReturn(319);

        cn.nukkit.level.generator.populator.impl.PopulatorCaves cavesPop =
                new cn.nukkit.level.generator.populator.impl.PopulatorCaves();
        cn.nukkit.level.generator.populator.impl.PopulatorOre orePop =
                new cn.nukkit.level.generator.populator.impl.PopulatorOre(BlockID.STONE,
                        new cn.nukkit.level.generator.object.ore.OreType[]{
                                new cn.nukkit.level.generator.object.ore.OreType(Block.get(BlockID.COAL_ORE), 20, 17, 0, 128),
                                new cn.nukkit.level.generator.object.ore.OreType(Block.get(BlockID.IRON_ORE), 20, 9, 0, 64),
                                new cn.nukkit.level.generator.object.ore.OreType(Block.get(BlockID.DIAMOND_ORE), 2, 8, -64, 16, BlockID.DEEPSLATE),
                                new cn.nukkit.level.generator.object.ore.OreType(Block.get(BlockID.GOLD_ORE), 10, 17, 0, 80)
                        });

        long[] seeds = {0L, 123456789L, -987654321012345L};
        for (long seed : seeds) {
            PopChunkManager owWorld = new PopChunkManager(seed, DimensionEnum.OVERWORLD::getDimensionData);
            Normal owGen = new Normal();
            owGen.init(owWorld, new NukkitRandom(seed));

            for (int[] cc : new int[][]{{0, 0}, {6, -4}, {-19, 31}}) {
                int cx = cc[0], cz = cc[1];
                LevelDBChunk jChunk = LevelDBChunk.getEmptyChunk(cx, cz, overworldProvider);
                LevelDBChunk rChunk = LevelDBChunk.getEmptyChunk(cx, cz, overworldProvider);

                owWorld.cleanChunks(seed);
                owWorld.setChunk(cx, cz, jChunk);
                NukkitNative.setOverridesForTest(false, false, false, false, false, false);
                NukkitNative.setV11OverridesForTest(false, false, false, false, false);
                owGen.generateChunk(cx, cz);
                NukkitRandom jCaveRng = new NukkitRandom(seed ^ (cx * 341873128712L + cz * 132897987541L));
                cavesPop.populate(owWorld, cx, cz, jCaveRng, jChunk);
                NukkitRandom jOreRng = new NukkitRandom((seed + 99991L) ^ (cx * 31L + cz * 997L));
                orePop.populate(owWorld, cx, cz, jOreRng, jChunk);

                owWorld.cleanChunks(seed);
                owWorld.setChunk(cx, cz, rChunk);
                NukkitNative.setOverridesForTest(false, true, false, false, false, true);
                NukkitNative.setV11OverridesForTest(true, false, false, false, false);
                owGen.generateChunk(cx, cz);
                NukkitRandom rCaveRng = new NukkitRandom(seed ^ (cx * 341873128712L + cz * 132897987541L));
                cavesPop.populate(owWorld, cx, cz, rCaveRng, rChunk);
                NukkitRandom rOreRng = new NukkitRandom((seed + 99991L) ^ (cx * 31L + cz * 997L));
                orePop.populate(owWorld, cx, cz, rOreRng, rChunk);

                assertEquals(jOreRng.getSeed(), rOreRng.getSeed(), "Ore NukkitRandom end state mismatch");
                for (int y = -64; y <= 319; y++) {
                    for (int x = 0; x < 16; x++) {
                        for (int z = 0; z < 16; z++) {
                            int jb = jChunk.getFullBlock(x, y, z);
                            int rb = rChunk.getFullBlock(x, y, z);
                            if (jb != rb) {
                                fail("ABI v12 Overworld+Caves+Ores (" + cx + "," + cz + ") seed=" + seed
                                        + " block mismatch at (" + x + "," + y + "," + z + "): java=" + jb + " rust=" + rb);
                            }
                            if ((y & 3) == 0) {
                                int jBiome = jChunk.getBiomeId(x, y, z);
                                int rBiome = rChunk.getBiomeId(x, y, z);
                                if (jBiome != rBiome) {
                                    fail("ABI v12 3D biome (" + cx + "," + cz + ") seed=" + seed
                                            + " mismatch at (" + x + "," + y + "," + z + "): java=" + jBiome + " rust=" + rBiome);
                                }
                            }
                        }
                    }
                }
            }
        }

        // 2. Nether Full-Chunk Generator: blocks (0..127), 2D/3D biomes, lava blockLight=15, and NukkitRandom state parity
        Level netherMockLevel = Mockito.mock(Level.class, Mockito.withSettings().stubOnly());
        Mockito.when(netherMockLevel.getDimensionData()).thenReturn(DimensionEnum.NETHER.getDimensionData());
        Mockito.when(netherMockLevel.getMinBlockY()).thenReturn(0);
        Mockito.when(netherMockLevel.getMaxBlockY()).thenReturn(127);
        LevelProvider netherProvider = Mockito.mock(LevelProvider.class, Mockito.withSettings().stubOnly());
        Mockito.when(netherProvider.getLevel()).thenReturn(netherMockLevel);
        Mockito.when(netherProvider.getMinBlockY()).thenReturn(0);
        Mockito.when(netherProvider.getMaxBlockY()).thenReturn(127);

        for (long seed : seeds) {
            PopChunkManager netherWorld = new PopChunkManager(seed, DimensionEnum.NETHER::getDimensionData);
            cn.nukkit.level.generator.Nether netherGen = new cn.nukkit.level.generator.Nether();
            NukkitRandom nRng = new NukkitRandom(seed);
            netherGen.init(netherWorld, nRng);

            for (int[] cc : new int[][]{{0, 0}, {7, -4}, {-23, 41}}) {
                int cx = cc[0], cz = cc[1];
                LevelDBChunk jChunk = LevelDBChunk.getEmptyChunk(cx, cz, netherProvider);
                LevelDBChunk rChunk = LevelDBChunk.getEmptyChunk(cx, cz, netherProvider);

                netherWorld.cleanChunks(seed);
                netherWorld.setChunk(cx, cz, jChunk);
                NukkitNative.setOverridesForTest(false, false, false, false, false, false);
                NukkitNative.setV11OverridesForTest(false, false, false, false, false);
                netherGen.generateChunk(cx, cz);
                long jEndSeed = nRng.getSeed();

                netherWorld.cleanChunks(seed);
                netherWorld.setChunk(cx, cz, rChunk);
                NukkitNative.setOverridesForTest(false, true, false, false, false, true);
                NukkitNative.setV11OverridesForTest(true, false, false, false, false);
                netherGen.generateChunk(cx, cz);
                long rEndSeed = nRng.getSeed();

                assertEquals(jEndSeed, rEndSeed, "Nether NukkitRandom end state mismatch");
                for (int sy = 0; sy < 8; sy++) {
                    cn.nukkit.level.format.ChunkSection jSec = jChunk.getSection(sy);
                    cn.nukkit.level.format.ChunkSection rSec = rChunk.getSection(sy);
                    assertEquals(jSec == null || jSec.isEmpty(), rSec == null || rSec.isEmpty(),
                            "Nether section isEmpty mismatch at sy=" + sy);
                }
                for (int y = 0; y < 128; y++) {
                    for (int x = 0; x < 16; x++) {
                        for (int z = 0; z < 16; z++) {
                            assertEquals(jChunk.getFullBlock(x, y, z), rChunk.getFullBlock(x, y, z),
                                    "Nether block mismatch at (" + x + "," + y + "," + z + ")");
                            assertEquals(jChunk.getBlockLight(x, y, z), rChunk.getBlockLight(x, y, z),
                                    "Nether lava light mismatch at (" + x + "," + y + "," + z + ")");
                        }
                    }
                }
            }
        }

        // 3. Blast resistance palette unpacker + cascading Explosion cache invalidation + Lava/Water flow
        cn.nukkit.Server server = cn.nukkit.Server.getInstance();
        Mockito.lenient().when(server.getCraftingManager()).thenReturn(new cn.nukkit.inventory.CraftingManager());
        Mockito.lenient().when(server.getPluginManager()).thenReturn(
                Mockito.mock(cn.nukkit.plugin.PluginManager.class, Mockito.withSettings().stubOnly()));
        String jPath = tempDir.resolve("v12-java").toString() + "/";
        String rPath = tempDir.resolve("v12-rust").toString() + "/";
        LevelDBProvider.generate(jPath, "v12j", 99L, cn.nukkit.level.generator.Flat.class);
        LevelDBProvider.generate(rPath, "v12r", 99L, cn.nukkit.level.generator.Flat.class);
        Level jArena = new Level(server, "v12j", jPath, LevelDBProvider.class);
        Level rArena = new Level(server, "v12r", rPath, LevelDBProvider.class);
        jArena.initLevel();
        rArena.initLevel();
        try {
            for (int cx = 0; cx <= 2; cx++) {
                for (int cz = 0; cz <= 2; cz++) {
                    jArena.getChunk(cx, cz, true);
                    rArena.getChunk(cx, cz, true);
                }
            }
            for (int lx = 0; lx < 16; lx++) {
                for (int lz = 0; lz < 16; lz++) {
                    for (int ly = 0; ly < 16; ly++) {
                        int id = ((lx + ly + lz) % 5 == 0) ? BlockID.AIR
                                : ((lx + lz) % 4 == 0) ? BlockID.OBSIDIAN
                                : ((ly & 1) == 0) ? BlockID.STONE : BlockID.DIRT;
                        rArena.setBlockAt(32 + lx, ly, 32 + lz, id, 0);
                    }
                }
            }
            LevelDBChunk multiChunk = (LevelDBChunk) rArena.getChunk(2, 2, true);
            cn.nukkit.level.format.leveldb.structure.LevelDBChunkSection multiSec =
                    (cn.nukkit.level.format.leveldb.structure.LevelDBChunkSection) multiChunk.getSection(0);
            StateBlockStorage storage = multiSec.storageForLayer(0);
            assertNotNull(storage);
            double[] unpackedRes = new double[4096];
            double[] palScratch = new double[256];
            NukkitNative.setOverridesForTest(false, true, false, true, false);
            assertTrue(storage.tryUnpackCanonicalBlastResistances(unpackedRes, palScratch, Double.NEGATIVE_INFINITY));
            for (int lx = 0; lx < 16; lx++) {
                for (int lz = 0; lz < 16; lz++) {
                    for (int ly = 0; ly < 16; ly++) {
                        int idx = StateBlockStorage.elementIndex(lx, ly, lz);
                        int id = rArena.getBlockIdAt(32 + lx, ly, 32 + lz);
                        double expected = id == BlockID.AIR ? Double.NEGATIVE_INFINITY : Block.get(id, 0).getResistance();
                        assertEquals(Double.doubleToRawLongBits(expected), Double.doubleToRawLongBits(unpackedRes[idx]));
                    }
                }
            }

            for (Level arena : new Level[]{jArena, rArena}) {
                for (int x = 4; x <= 11; x++) {
                    for (int z = 4; z <= 11; z++) {
                        arena.setBlockAt(x, 4, z, BlockID.STONE, 0);
                        if (x < 10) {
                            arena.setBlockAt(x, 5, z, BlockID.STONE, 0);
                        }
                    }
                }
                arena.setBlockAt(7, 6, 7, BlockID.WATER, 0);
                arena.scheduleUpdate(arena.getBlock(7, 6, 7), 1);
                arena.setBlockAt(5, 6, 10, BlockID.STILL_WATER, 0);
                arena.setBlockAt(5, 7, 10, BlockID.LAVA, 0);
                arena.scheduleUpdate(arena.getBlock(5, 7, 10), 1);
            }

            NukkitNative.setOverridesForTest(false, false, false, false, false);
            for (int tick = 1; tick <= 65; tick++) {
                jArena.doTick(tick);
            }
            NukkitNative.setOverridesForTest(false, true, false, true, false);
            for (int tick = 1; tick <= 65; tick++) {
                rArena.doTick(tick);
            }
            assertEquals(BlockID.STONE, rArena.getBlockIdAt(5, 6, 10), "Lava flowing down onto water must form STONE");
            for (int y = 4; y <= 7; y++) {
                for (int x = 4; x <= 11; x++) {
                    for (int z = 4; z <= 11; z++) {
                        assertEquals(jArena.getBlockIdAt(x, y, z), rArena.getBlockIdAt(x, y, z));
                        assertEquals(jArena.getBlockDataAt(x, y, z), rArena.getBlockDataAt(x, y, z));
                    }
                }
            }

            for (int dx = -3; dx <= 3; dx++) {
                for (int dy = -3; dy <= 3; dy++) {
                    for (int dz = -3; dz <= 3; dz++) {
                        int d = Math.max(Math.abs(dx), Math.max(Math.abs(dy), Math.abs(dz)));
                        rArena.setBlockAt(24 + dx, 8 + dy, 24 + dz, d <= 1 ? BlockID.DIRT : BlockID.WOODEN_PLANKS, 0);
                    }
                }
            }
            NukkitNative.setOverridesForTest(false, true, false, true, false);
            NukkitNative.setExplosionOverrideForTest(true);
            cn.nukkit.level.Explosion blast1 = new cn.nukkit.level.Explosion(
                    new cn.nukkit.level.Position(24.5, 8.5, 24.5, rArena), 1.5, (Block) null);
            assertTrue(blast1.explodeA());
            assertTrue(blast1.explodeB());
            assertEquals(BlockID.AIR, rArena.getBlockIdAt(24, 8, 24));
            cn.nukkit.level.Explosion blast2 = new cn.nukkit.level.Explosion(
                    new cn.nukkit.level.Position(24.5, 8.5, 24.5, rArena), 4.0, (Block) null);
            assertTrue(blast2.explodeA());
            assertTrue(blast2.explodeB());
            assertEquals(BlockID.AIR, rArena.getBlockIdAt(26, 8, 24),
                    "Second blast must invalidate StateBlockStorage.version cache and break outer planks");
        } finally {
            jArena.close();
            rArena.close();
        }

        // 4. Mega-Warehouse Hoppers: BaseInventory.RevisionedSlotMap + DoubleChestInventory 54-slot simMatchInventorySlots
        cn.nukkit.inventory.ChestInventory left27 = new cn.nukkit.inventory.ChestInventory(null);
        cn.nukkit.inventory.ChestInventory right27 = new cn.nukkit.inventory.ChestInventory(null);
        cn.nukkit.blockentity.BlockEntityChest leftBe = Mockito.mock(
                cn.nukkit.blockentity.BlockEntityChest.class, Mockito.withSettings().stubOnly());
        cn.nukkit.blockentity.BlockEntityChest rightBe = Mockito.mock(
                cn.nukkit.blockentity.BlockEntityChest.class, Mockito.withSettings().stubOnly());
        Mockito.when(leftBe.getRealInventory()).thenReturn(left27);
        Mockito.when(rightBe.getRealInventory()).thenReturn(right27);
        cn.nukkit.inventory.DoubleChestInventory src54 = new cn.nukkit.inventory.DoubleChestInventory(leftBe, rightBe);
        cn.nukkit.inventory.HopperInventory dstHopper = new cn.nukkit.inventory.HopperInventory(null);
        int rev0 = right27.getContentRevision();
        for (int s = 0; s < 54; s++) {
            if (s != 47 && s != 52) {
                src54.setItem(s, cn.nukkit.item.Item.get(BlockID.COBBLESTONE, 0, 64), false);
            }
        }
        src54.setItem(47, cn.nukkit.item.Item.get(cn.nukkit.item.Item.DIAMOND, 0, 12), false);
        int revBeforePut = right27.getContentRevision();
        assertTrue(revBeforePut > rev0);
        right27.slots.put(52 - 27, cn.nukkit.item.Item.get(cn.nukkit.item.Item.DIAMOND, 0, 3));
        assertTrue(right27.getContentRevision() > revBeforePut,
                "Direct BaseInventory.slots.put() must increment getContentRevision()");

        dstHopper.setItem(0, cn.nukkit.item.Item.get(BlockID.STONE, 0, 64), false);
        dstHopper.setItem(1, cn.nukkit.item.Item.get(BlockID.DIRT, 0, 64), false);
        dstHopper.setItem(2, cn.nukkit.item.Item.get(cn.nukkit.item.Item.DIAMOND, 0, 60), false);
        dstHopper.setItem(3, cn.nukkit.item.Item.get(BlockID.SAND, 0, 64), false);
        dstHopper.setItem(4, cn.nukkit.item.Item.get(BlockID.GRAVEL, 0, 64), false);

        NukkitNative.setOverridesForTest(false, false, false, true, false);
        long candMask = cn.nukkit.inventory.BaseInventory.candidateMoveSlotsMask(src54, 0, 54, dstHopper);
        assertEquals((1L << 47) | (1L << 52), candMask);
        cn.nukkit.inventory.BaseInventory customInv =
                new cn.nukkit.inventory.BaseInventory(null, cn.nukkit.inventory.InventoryType.CHEST) {};
        assertEquals(-1L, cn.nukkit.inventory.BaseInventory.candidateMoveSlotsMask(customInv, 0, 27, dstHopper));

        // 5. NetherNet 4..32 KiB direct ByteBuf compression + zero-TLS canonical 5-byte NO_COMPRESSION stored block
        ZlibThreadLocal zlib = new ZlibThreadLocal();
        byte[] batch18k = new byte[18 * 1024];
        Random rng = new Random(0x55AA1234L);
        for (int i = 0; i < batch18k.length; i++) {
            batch18k[i] = (i % 5 == 0) ? (byte) rng.nextInt(256) : (byte) (i & 0x1F);
        }
        NukkitNative.setOverridesForTest(true, false, false, false, false);
        int bound = backend.zlibCompressBound(batch18k.length, NukkitNativeBackend.ZLIB_FMT_RAW);
        assertTrue(bound > batch18k.length && bound <= 32 * 1024);
        ByteBuf directLvl6 = PooledByteBufAllocator.DEFAULT.directBuffer(bound);
        ByteBuf directLvl0 = PooledByteBufAllocator.DEFAULT.directBuffer(bound);
        try {
            int w6 = backend.zlibCompressToAddress(
                    batch18k, 0, batch18k.length, directLvl6.memoryAddress(), bound, 6, NukkitNativeBackend.ZLIB_FMT_RAW);
            assertTrue(w6 > 0 && w6 <= bound);
            directLvl6.writerIndex(w6);
            byte[] lvl6Wire = new byte[w6];
            directLvl6.getBytes(0, lvl6Wire);

            int w0 = backend.zlibCompressToAddress(
                    batch18k, 0, batch18k.length, directLvl0.memoryAddress(), bound, 0, NukkitNativeBackend.ZLIB_FMT_RAW);
            assertEquals(5 + batch18k.length, w0);
            directLvl0.writerIndex(w0);
            assertEquals(0x01, directLvl0.getUnsignedByte(0));
            byte[] lvl0Wire = new byte[w0];
            directLvl0.getBytes(0, lvl0Wire);

            NukkitNative.setOverridesForTest(false, false, false, false, false);
            assertArrayEquals(batch18k, zlib.inflateRaw(lvl6Wire, 0));
            assertArrayEquals(batch18k, zlib.inflateRaw(lvl0Wire, 0));
        } finally {
            directLvl6.release();
            directLvl0.release();
        }
    }

    @Test
    void wave16AbiV13SnappyData3dSubchunkWorldMirrorAndMetadataParity(@TempDir java.nio.file.Path tempDir) throws Exception {
        requireNativeAvailable();
        NukkitNativeBackend backend = NukkitNative.backend();
        assertNotNull(backend);
        assertTrue(backend.abiVersion() >= 13);

        Random rng = new Random(0x2026_1225_0016L);

        // 1. Pure-Rust Snappy compress/compressPrefixed/decompress + Fused RakNet Snappy/NONE AES-256-CTR/CFB8 + SHA-256
        for (int size : new int[]{0, 1, 63, 64, 512, 4096, 32768}) {
            byte[] raw = new byte[size];
            for (int i = 0; i < size; i++) {
                raw[i] = (i % 7 == 0) ? (byte) rng.nextInt(256) : (byte) ((i * 13) & 0x3F);
            }
            NukkitNative.setOverridesForTest(false, false, false, false, false);
            byte[] javaCompressed = cn.nukkit.utils.SnappyCompression.compress(raw);

            NukkitNative.setOverridesForTest(true, false, false, false, false);
            assertArrayEquals(raw, cn.nukkit.utils.SnappyCompression.decompress(javaCompressed, 0),
                    "Native Snappy decompress parity size=" + size);
            if (size > 0) {
                assertThrows(IOException.class, () -> cn.nukkit.utils.SnappyCompression.decompress(javaCompressed, size));
            }
            byte[] nativeCompressed = cn.nukkit.utils.SnappyCompression.compress(raw);
            byte[] hdr = {0x12, 0x34};
            byte[] nativePrefixed = cn.nukkit.utils.SnappyCompression.compressPrefixed(hdr, 2, raw, 0, raw.length);

            NukkitNative.setOverridesForTest(false, false, false, false, false);
            assertArrayEquals(raw, cn.nukkit.utils.SnappyCompression.decompress(nativeCompressed, 0),
                    "Java Snappy decompress of native Snappy stream size=" + size);
            byte[] expectedConcat = new byte[2 + raw.length];
            System.arraycopy(hdr, 0, expectedConcat, 0, 2);
            System.arraycopy(raw, 0, expectedConcat, 2, raw.length);
            assertArrayEquals(expectedConcat, cn.nukkit.utils.SnappyCompression.decompress(nativePrefixed, 0));
        }
        NukkitNative.setOverridesForTest(true, false, false, false, false);
        assertThrows(IOException.class, () -> cn.nukkit.utils.SnappyCompression.decompress(new byte[]{0x08, (byte) 0xFF, (byte) 0xFF}, 1024));

        byte[] key32 = new byte[32];
        rng.nextBytes(key32);
        byte[] hdr2 = {(byte) 0x94, 0x04};
        byte[] pktBody = "Bedrock v1.26.60 Snappy + AES-256-CTR fused RakNet packet batch!".repeat(10).getBytes(StandardCharsets.UTF_8);
        byte[] expectedBatch = new byte[hdr2.length + pktBody.length];
        System.arraycopy(hdr2, 0, expectedBatch, 0, hdr2.length);
        System.arraycopy(pktBody, 0, expectedBatch, hdr2.length, pktBody.length);
        for (boolean useCtr : new boolean[]{true, false}) {
            for (int[] spec : new int[][]{
                    {NukkitNativeBackend.ZLIB_FMT_SNAPPY, 0x01},
                    {NukkitNativeBackend.ZLIB_FMT_NONE, 0xFF}
            }) {
                long enc = backend.cipherCreate(key32, useCtr, true);
                long dec = backend.cipherCreate(key32, useCtr, false);
                assertTrue(enc != 0L && dec != 0L);
                ByteBuf wireBuf = PooledByteBufAllocator.DEFAULT.directBuffer(4096);
                try {
                    int wLen = backend.cipherCompressEncryptToAddress(
                            enc, hdr2, hdr2.length, pktBody, 0, pktBody.length,
                            wireBuf.memoryAddress(), 4096, 1, spec[0], spec[1], 7L);
                    assertTrue(wLen > 10);
                    wireBuf.writerIndex(wLen);
                    assertEquals(0xFE, wireBuf.getUnsignedByte(0));
                    int rc = backend.cipherDecryptVerifyFusedAddress(
                            dec, wireBuf.memoryAddress() + 1, wLen - 1, 7L);
                    assertEquals(0, rc);
                    assertEquals((byte) spec[1], wireBuf.getByte(1));
                    byte[] inner = new byte[wLen - 10];
                    wireBuf.getBytes(2, inner);
                    if (spec[0] == NukkitNativeBackend.ZLIB_FMT_SNAPPY) {
                        NukkitNative.setOverridesForTest(true, false, false, false, false);
                        assertArrayEquals(expectedBatch, cn.nukkit.utils.SnappyCompression.decompress(inner, 0));
                    } else {
                        assertArrayEquals(expectedBatch, inner);
                    }
                } finally {
                    wireBuf.release();
                    backend.cipherDestroy(enc);
                    backend.cipherDestroy(dec);
                }
            }
        }

        // 2. XXHash64 + SubChunkRequestProcessor.computeHeightMap + SubChunkPacket v2192 Segmented HeightMap Parity
        for (int len : new int[]{0, 1, 31, 32, 255, 256, 511, 1024, 4096, 12345}) {
            byte[] padded = new byte[len + 13];
            rng.nextBytes(padded);
            for (long seed : new long[]{0L, 1L, 0x9E3779B97F4A7C15L, -1L}) {
                NukkitNative.setOverridesForTest(false, false, false, false, false);
                long javaHash = cn.nukkit.utils.XXHash64.hash(seed, padded, 7, len);
                NukkitNative.setOverridesForTest(false, true, false, false, false);
                long nativeHash = cn.nukkit.utils.XXHash64.hash(seed, padded, 7, len);
                assertEquals(javaHash, nativeHash, "XXHash64 mismatch len=" + len + " seed=" + seed);
                assertEquals(javaHash, backend.hashXxh64(seed, padded, 7, len));
            }
        }

        short[] colHeights = new short[256];
        for (int i = 0; i < 256; i++) {
            colHeights[i] = (short) (110 + ((i * 13) % 45));
        }
        for (int subIdx = 0; subIdx < 24; subIdx++) {
            cn.nukkit.network.protocol.SubChunkPacket.SubChunkData jEntry =
                    new cn.nukkit.network.protocol.SubChunkPacket.SubChunkData();
            NukkitNative.setOverridesForTest(false, false, false, false, false);
            cn.nukkit.network.process.processor.common.SubChunkRequestProcessor.computeHeightMap(jEntry, colHeights, subIdx, -4);

            cn.nukkit.network.protocol.SubChunkPacket.SubChunkData nEntry =
                    new cn.nukkit.network.protocol.SubChunkPacket.SubChunkData();
            NukkitNative.setOverridesForTest(false, true, false, false, false);
            cn.nukkit.network.process.processor.common.SubChunkRequestProcessor.computeHeightMap(nEntry, colHeights, subIdx, -4);

            assertEquals(jEntry.heightMapType, nEntry.heightMapType, "heightMapType subIdx=" + subIdx);
            assertEquals(jEntry.renderHeightMapType, nEntry.renderHeightMapType, "renderHeightMapType subIdx=" + subIdx);
            assertArrayEquals(jEntry.heightMapData, nEntry.heightMapData, "heightMapData subIdx=" + subIdx);
        }

        // 3. StateBlockStorage.writeToStorage, PalettedBlockStorage.writeToStorage, and Data3dSerializer roundtrip parity
        int[] sampleBlocks = {
                BlockID.AIR << Block.DATA_BITS,
                BlockID.STONE << Block.DATA_BITS,
                BlockID.DIRT << Block.DATA_BITS,
                BlockID.GRASS << Block.DATA_BITS,
                BlockID.COBBLESTONE << Block.DATA_BITS,
                BlockID.SAND << Block.DATA_BITS,
                BlockID.GRAVEL << Block.DATA_BITS,
                BlockID.GOLD_ORE << Block.DATA_BITS,
                BlockID.IRON_ORE << Block.DATA_BITS,
                BlockID.COAL_ORE << Block.DATA_BITS,
                BlockID.DIAMOND_ORE << Block.DATA_BITS,
                BlockID.EMERALD_ORE << Block.DATA_BITS,
                BlockID.REDSTONE_ORE << Block.DATA_BITS,
                BlockID.LAPIS_ORE << Block.DATA_BITS,
                BlockID.OBSIDIAN << Block.DATA_BITS,
                BlockID.BEDROCK << Block.DATA_BITS,
                BlockID.BRICKS_BLOCK << Block.DATA_BITS,
                BlockID.MOSS_STONE << Block.DATA_BITS,
                BlockID.BOOKSHELF << Block.DATA_BITS,
                BlockID.CLAY_BLOCK << Block.DATA_BITS,
                BlockID.NETHERRACK << Block.DATA_BITS,
                BlockID.SOUL_SAND << Block.DATA_BITS,
                BlockID.GLOWSTONE << Block.DATA_BITS,
                BlockID.END_STONE << Block.DATA_BITS,
        };
        for (int distinctStates : new int[]{1, 3, 12, 24}) {
            StateBlockStorage sbs = new StateBlockStorage();
            PalettedBlockStorage pbs = PalettedBlockStorage.createWithDefaultState(BitArrayVersion.V0, 1);
            for (int cell = 0; cell < 4096; cell++) {
                int slot = (cell * 7) % distinctStates;
                sbs.set(cell & 15, (cell >> 8) & 15, (cell >> 4) & 15, sampleBlocks[slot]);
                pbs.setBlock(cell, 1 + slot);
            }
            for (boolean direct : new boolean[]{true, false}) {
                ByteBuf jSbs = direct ? Unpooled.directBuffer() : Unpooled.buffer();
                ByteBuf nSbs = direct ? Unpooled.directBuffer() : Unpooled.buffer();
                ByteBuf jPbs = direct ? Unpooled.directBuffer() : Unpooled.buffer();
                ByteBuf nPbs = direct ? Unpooled.directBuffer() : Unpooled.buffer();
                try {
                    NukkitNative.setOverridesForTest(false, false, false, false, false);
                    sbs.writeToStorage(jSbs);
                    pbs.writeToStorage(jPbs);

                    NukkitNative.setOverridesForTest(false, true, false, false, false);
                    sbs.writeToStorage(nSbs);
                    pbs.writeToStorage(nPbs);

                    byte[] jSbsBytes = new byte[jSbs.readableBytes()];
                    jSbs.getBytes(0, jSbsBytes);
                    byte[] nSbsBytes = new byte[nSbs.readableBytes()];
                    nSbs.getBytes(0, nSbsBytes);
                    assertArrayEquals(jSbsBytes, nSbsBytes, "StateBlockStorage.writeToStorage parity distinct=" + distinctStates + " direct=" + direct);

                    byte[] jPbsBytes = new byte[jPbs.readableBytes()];
                    jPbs.getBytes(0, jPbsBytes);
                    byte[] nPbsBytes = new byte[nPbs.readableBytes()];
                    nPbs.getBytes(0, nPbsBytes);
                    assertArrayEquals(jPbsBytes, nPbsBytes, "PalettedBlockStorage.writeToStorage parity distinct=" + distinctStates + " direct=" + direct);
                } finally {
                    jSbs.release();
                    nSbs.release();
                    jPbs.release();
                    nPbs.release();
                }
            }
        }

        cn.nukkit.Server server = cn.nukkit.Server.getInstance();
        Mockito.lenient().when(server.getCraftingManager()).thenReturn(new cn.nukkit.inventory.CraftingManager());
        Mockito.lenient().when(server.getPluginManager()).thenReturn(
                Mockito.mock(cn.nukkit.plugin.PluginManager.class, Mockito.withSettings().stubOnly()));
        String w16Path = tempDir.resolve("v13-world").toString() + "/";
        LevelDBProvider.generate(w16Path, "v13w", 101L, cn.nukkit.level.generator.Flat.class);
        Level w16Level = new Level(server, "v13w", w16Path, LevelDBProvider.class);
        w16Level.initLevel();
        try {
            LevelDBProvider provider = assertInstanceOf(LevelDBProvider.class, w16Level.getProvider());
            LevelDBChunk d3dChunk = assertInstanceOf(LevelDBChunk.class, w16Level.getChunk(0, 0, true));
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++) {
                    d3dChunk.setHeightMap(x, z, 60 + ((x * 3 + z * 5) & 31));
                }
            }
            d3dChunk.setBiomeId(3, 16, 4, 21);
            d3dChunk.setBiomeId(7, 17, 9, 35);
            for (int x = 0; x < 16; x++) {
                for (int y = 0; y < 16; y++) {
                    for (int z = 0; z < 16; z++) {
                        d3dChunk.setBiomeId(x, 32 + y, z, d3dChunk.getBiomeId(x, 16 + y, z));
                    }
                }
            }
            for (int b = 0; b < 6; b++) {
                d3dChunk.setBiomeId(b, 64 + b, b, 10 + b);
            }

            org.iq80.leveldb.Options iqOpts = new org.iq80.leveldb.Options().createIfMissing(true);
            byte[] d3dKey = cn.nukkit.level.format.leveldb.LevelDBKey.DATA_3D.getKey(0, 0, w16Level.getDimension());
            try (org.iq80.leveldb.DB jDb = org.iq80.leveldb.impl.Iq80DBFactory.factory.open(tempDir.resolve("d3d-j").toFile(), iqOpts);
                 org.iq80.leveldb.DB nDb = org.iq80.leveldb.impl.Iq80DBFactory.factory.open(tempDir.resolve("d3d-n").toFile(), iqOpts)) {
                NukkitNative.setOverridesForTest(false, false, false, false, false);
                try (org.iq80.leveldb.WriteBatch wb = jDb.createWriteBatch()) {
                    cn.nukkit.level.format.leveldb.serializer.Data3dSerializer.serialize(wb, d3dChunk);
                    jDb.write(wb);
                }
                byte[] javaD3dRaw = jDb.get(d3dKey);

                NukkitNative.setOverridesForTest(false, true, false, false, false);
                try (org.iq80.leveldb.WriteBatch wb = nDb.createWriteBatch()) {
                    cn.nukkit.level.format.leveldb.serializer.Data3dSerializer.serialize(wb, d3dChunk);
                    nDb.write(wb);
                }
                byte[] nativeD3dRaw = nDb.get(d3dKey);
                assertNotNull(javaD3dRaw);
                assertArrayEquals(javaD3dRaw, nativeD3dRaw, "Data3dSerializer.serialize must match Java byte-for-byte including 0xFF dedup");

                cn.nukkit.level.format.leveldb.structure.ChunkBuilder jBuilder =
                        new cn.nukkit.level.format.leveldb.structure.ChunkBuilder(0, 0, provider);
                cn.nukkit.level.format.leveldb.structure.ChunkBuilder nBuilder =
                        new cn.nukkit.level.format.leveldb.structure.ChunkBuilder(0, 0, provider);
                NukkitNative.setOverridesForTest(false, false, false, false, false);
                cn.nukkit.level.format.leveldb.serializer.Data3dSerializer.deserialize(jDb, jBuilder);
                NukkitNative.setOverridesForTest(false, true, false, false, false);
                cn.nukkit.level.format.leveldb.serializer.Data3dSerializer.deserialize(nDb, nBuilder);

                LevelDBChunk jBuilt = jBuilder.build();
                LevelDBChunk nBuilt = nBuilder.build();
                assertArrayEquals(jBuilt.getHeightMapArray(), nBuilt.getHeightMapArray(), "Data3d heightMap roundtrip");
                for (int sy = w16Level.getDimensionData().getMinSectionY(); sy <= w16Level.getDimensionData().getMaxSectionY(); sy++) {
                    assertTrue(jBuilt.getBiomeStorage(sy).contentEquals(nBuilt.getBiomeStorage(sy)),
                            "Data3d biome storage mismatch sy=" + sy);
                }
            }

            // 4. MirroredChunkMutationEpoch + NativeWorldMirror local 3x3 invalidation & simWorldSyncChunkBatch
            NukkitNative.setOverridesForTest(false, true, false, true, true);
            for (int cx = 0; cx <= 2; cx++) {
                for (int cz = 0; cz <= 2; cz++) {
                    w16Level.getChunk(cx, cz, true);
                }
            }
            cn.nukkit.level.format.generic.BaseFullChunk farUnmirrored = w16Level.getChunk(40, 40, true);
            assertNotNull(farUnmirrored);
            assertNull(farUnmirrored.nativeMirrorNode);

            try (NativeWorldMirror mirror = NativeWorldMirror.createIfAvailable()) {
                assertNotNull(mirror);
                cn.nukkit.level.format.generic.BaseFullChunk center11 = w16Level.getChunk(1, 1, false);
                mirror.ensureNeighborhoodSynced(w16Level, provider, center11, 1, 1, 1L);
                for (int cx = 0; cx <= 2; cx++) {
                    for (int cz = 0; cz <= 2; cz++) {
                        assertNotNull(w16Level.getChunk(cx, cz, false).nativeMirrorNode,
                                "All 3x3 mirrored chunks must carry nativeMirrorNode attachment");
                    }
                }
                int loadedEpoch0 = provider.getLoadedChunkMutationEpoch();
                int mirroredEpoch0 = provider.getMirroredChunkMutationEpoch();

                assertTrue(w16Level.unloadChunk(40, 40, false, false));
                assertNotEquals(loadedEpoch0, provider.getLoadedChunkMutationEpoch());
                assertEquals(mirroredEpoch0, provider.getMirroredChunkMutationEpoch(),
                        "Unloading unmirrored chunk must NOT advance getMirroredChunkMutationEpoch()");

                w16Level.setBlockAt(20, 5, 20, BlockID.STONE, 0);
                mirror.advanceBatchEpoch();
                double[] outClip = new double[9];
                assertTrue(mirror.tryClipAabb(w16Level, provider, 2L,
                        19.1, 5.0, 20.2, 19.7, 6.8, 20.8,
                        1.0, 0.0, 0.0, false, outClip));
                assertEquals(0.3, outClip[6], 1e-6, "Placed stone wall at x=20 must clip +X motion to 0.3 via simWorldSyncChunkBatch");

                cn.nukkit.level.format.generic.BaseFullChunk c22 = w16Level.getChunk(2, 2, false);
                assertTrue(w16Level.unloadChunk(2, 2, false, false));
                assertNotEquals(mirroredEpoch0, provider.getMirroredChunkMutationEpoch(),
                        "Unloading mirrored chunk (2,2) must advance getMirroredChunkMutationEpoch()");
                mirror.beginPrimaryTick(w16Level, provider, 3L);
                assertNull(c22.nativeMirrorNode, "Pruned chunk must have nativeMirrorNode cleared");
            }
        } finally {
            w16Level.close();
        }

        // 5. Modern EntityMetadata Batch Wire Encoder Parity across V1_20_0..V1_26_60 (+ NBT fallback)
        cn.nukkit.entity.data.EntityMetadata meta8 = new cn.nukkit.entity.data.EntityMetadata()
                .putLong(cn.nukkit.entity.Entity.DATA_FLAGS, (1L << cn.nukkit.entity.Entity.DATA_FLAG_SPRINTING) | (1L << 41))
                .putByte(cn.nukkit.entity.Entity.DATA_ALWAYS_SHOW_NAMETAG, 1)
                .putShort(cn.nukkit.entity.Entity.DATA_AIR, 300)
                .putInt(cn.nukkit.entity.Entity.DATA_VARIANT, -7)
                .putInt(cn.nukkit.entity.Entity.DATA_DISPLAY_ITEM, BlockID.GOLD_BLOCK | (0 << 16))
                .putFloat(cn.nukkit.entity.Entity.DATA_SCALE, 1.25f)
                .putString(cn.nukkit.entity.Entity.DATA_NAMETAG, "§6Arena Boss ★ 100")
                .putString(cn.nukkit.entity.Entity.DATA_SCORE_TAG, "100 HP")
                .put(new cn.nukkit.entity.data.IntPositionEntityData(cn.nukkit.entity.Entity.DATA_PLAYER_BED_POSITION, -12, 68, 1024))
                .put(new cn.nukkit.entity.data.Vector3fEntityData(cn.nukkit.entity.Entity.DATA_RIDER_SEAT_POSITION, 0.0f, 1.45f, -0.25f));

        cn.nukkit.entity.data.EntityMetadata metaWithNbt = new cn.nukkit.entity.data.EntityMetadata()
                .putLong(cn.nukkit.entity.Entity.DATA_FLAGS, 1L)
                .putShort(cn.nukkit.entity.Entity.DATA_AIR, 200)
                .putFloat(cn.nukkit.entity.Entity.DATA_SCALE, 1.0f)
                .putString(cn.nukkit.entity.Entity.DATA_NAMETAG, "ItemHolder")
                .put(new cn.nukkit.entity.data.NBTEntityData(10, new cn.nukkit.nbt.tag.CompoundTag().putString("k", "v")));

        for (GameVersion gv : new GameVersion[]{
                GameVersion.V1_20_0, GameVersion.V1_21_130, GameVersion.V1_26_40, GameVersion.V1_26_60
        }) {
            NukkitNative.setOverridesForTest(false, false, false, false, false);
            NukkitNative.setV11OverridesForTest(false, false, false, false, false);
            byte[] javaMeta8 = cn.nukkit.utils.Binary.writeMetadata(gv, meta8);
            byte[] javaMetaNbt = cn.nukkit.utils.Binary.writeMetadata(gv, metaWithNbt);

            NukkitNative.setOverridesForTest(false, true, false, false, false);
            NukkitNative.setV11OverridesForTest(false, true, true, false, false);
            byte[] nativeMeta8 = cn.nukkit.utils.Binary.writeMetadata(gv, meta8);
            byte[] nativeMetaNbt = cn.nukkit.utils.Binary.writeMetadata(gv, metaWithNbt);

            assertArrayEquals(javaMeta8, nativeMeta8, "Binary.writeMetadata native batch parity gv=" + gv);
            assertArrayEquals(javaMetaNbt, nativeMetaNbt, "Binary.writeMetadata NBT fallback parity gv=" + gv);
        }
    }

    @Test
    void wave17AbiV14GzipNbtIoSingletonChunkWirePlayerAuthInputAndBatchScannerParity() throws Exception {
        requireNativeAvailable();
        NukkitNativeBackend backend = NukkitNative.backend();
        assertNotNull(backend);
        assertTrue(backend.abiVersion() >= 14);

        // 1. NBTIO Native SIMD GZIP (>64 KiB) & ZLIB Compression/Decompression + Zero-Slice Offset + Multi-Member Fallback
        CompoundTag playerTag = new CompoundTag()
                .putString("NameTag", "ArenaHero_777")
                .putLong("UUIDLeast", -8123456789012345678L)
                .putLong("UUIDMost", 4567890123456789012L)
                .putInt("PlayerGameType", 0)
                .putFloat("Health", 20.0f)
                .putByteArray("SkinData", "ABCD0123456789_SKIN_PAYLOAD_".repeat(2600).getBytes(StandardCharsets.UTF_8));

        for (ByteOrder order : new ByteOrder[]{ByteOrder.BIG_ENDIAN, ByteOrder.LITTLE_ENDIAN}) {
            NukkitNative.setOverridesForTest(false, false, false, false, false);
            byte[] javaGz = NBTIO.writeGZIPCompressed(playerTag, order);
            byte[] javaNetGz = NBTIO.writeNetworkGZIPCompressed(playerTag, order);
            byte[] javaRawNbt = NBTIO.write(playerTag, order, false);
            assertTrue(javaRawNbt.length > 65536, "Expected >64 KiB raw NBT to exercise native SIMD GZIP path");

            NukkitNative.setOverridesForTest(true, false, false, false, false);
            byte[] nativeGz = NBTIO.writeGZIPCompressed(playerTag, order);
            byte[] nativeNetGz = NBTIO.writeNetworkGZIPCompressed(playerTag, order);
            byte[] nativeRawCompressed = NBTIO.compressGzip(javaRawNbt);

            byte[] paddedGz = new byte[nativeGz.length + 11];
            System.arraycopy(nativeGz, 0, paddedGz, 7, nativeGz.length);
            assertEquals(javaRawNbt.length, backend.gzipUncompressedLen(javaGz, 0, javaGz.length));
            assertEquals(javaRawNbt.length, backend.gzipUncompressedLen(paddedGz, 7, nativeGz.length));
            assertArrayEquals(javaRawNbt, NBTIO.decompressGzip(javaGz));
            assertArrayEquals(javaRawNbt, NBTIO.decompressGzip(nativeGz));
            assertArrayEquals(javaRawNbt, NBTIO.decompressGzip(nativeRawCompressed));

            // Cross-verify readCompressed(byte[]) and readNetworkCompressed(byte[]) without growing ThreadCache.fbaos
            cn.nukkit.utils.ThreadCache.fbaos.remove();
            int fbaosCapBefore = cn.nukkit.utils.ThreadCache.fbaos.get().array.length;
            assertEquals(playerTag, NBTIO.readCompressed(javaNetGz, order));
            assertEquals(playerTag, NBTIO.readCompressed(nativeNetGz, order));
            assertEquals(playerTag, NBTIO.readNetworkCompressed(nativeNetGz, order));
            assertEquals(fbaosCapBefore, cn.nukkit.utils.ThreadCache.fbaos.get().array.length,
                    "Native NBTIO.readCompressed(byte[]) must not grow ThreadCache.fbaos");

            // Native GZIP must also be readable by Java-only fallback
            NukkitNative.setOverridesForTest(false, false, false, false, false);
            assertEquals(playerTag, NBTIO.readCompressed(nativeNetGz, order));
            assertArrayEquals(javaRawNbt, NBTIO.decompressGzip(nativeGz));

            // ZLIB stream compression round-trip across levels (including NO_COMPRESSION Java fallback)
            NukkitNative.setOverridesForTest(true, false, false, false, false);
            for (int lvl : new int[]{java.util.zip.Deflater.NO_COMPRESSION,
                    java.util.zip.Deflater.BEST_SPEED, java.util.zip.Deflater.DEFAULT_COMPRESSION}) {
                java.io.ByteArrayOutputStream zOut = new java.io.ByteArrayOutputStream();
                NBTIO.writeZLIBCompressed(playerTag, zOut, lvl, order);
                try (java.util.zip.InflaterInputStream iis =
                             new java.util.zip.InflaterInputStream(new java.io.ByteArrayInputStream(zOut.toByteArray()))) {
                    assertArrayEquals(javaRawNbt, iis.readAllBytes());
                }
            }
        }

        // Identical multi-member GZIP (gz || gz) must cleanly fall back to multi-member streaming reader
        NukkitNative.setOverridesForTest(true, false, false, false, false);
        byte[] partBytes = "multi-member-identical-check-".repeat(80).getBytes(StandardCharsets.UTF_8);
        byte[] singleGz = NBTIO.compressGzip(partBytes);
        byte[] doubleGz = new byte[singleGz.length * 2];
        System.arraycopy(singleGz, 0, doubleGz, 0, singleGz.length);
        System.arraycopy(singleGz, 0, doubleGz, singleGz.length, singleGz.length);
        byte[] expectedDouble = new byte[partBytes.length * 2];
        System.arraycopy(partBytes, 0, expectedDouble, 0, partBytes.length);
        System.arraycopy(partBytes, 0, expectedDouble, partBytes.length, partBytes.length);
        assertArrayEquals(expectedDouble, NBTIO.decompressGzip(doubleGz));

        // 2. Direct Off-Heap ByteBuf >32 KiB (48 KiB) Outbound Compression Parity
        byte[] burst48k = new byte[48 * 1024];
        Random rng = new Random(14017L);
        for (int i = 0; i < burst48k.length; i++) {
            burst48k[i] = (i % 5 == 0) ? (byte) rng.nextInt(256) : (byte) (i & 0x3F);
        }
        int bound48k = backend.zlibCompressBound(burst48k.length, NukkitNativeBackend.ZLIB_FMT_RAW);
        assertTrue(bound48k > 32 * 1024 && bound48k <= 64 * 1024);
        ByteBuf directOut = PooledByteBufAllocator.DEFAULT.directBuffer(bound48k);
        byte[] rawDeflated;
        try {
            int written = backend.zlibCompressToAddress(
                    burst48k, 0, burst48k.length,
                    directOut.memoryAddress(), bound48k,
                    6, NukkitNativeBackend.ZLIB_FMT_RAW);
            assertTrue(written > 0);
            directOut.writerIndex(written);
            rawDeflated = new byte[written];
            directOut.readBytes(rawDeflated);
        } finally {
            directOut.release();
        }
        ZlibThreadLocal zlibTl = new ZlibThreadLocal();
        NukkitNative.setOverridesForTest(false, false, false, false, false);
        assertArrayEquals(burst48k, zlibTl.inflateRaw(rawDeflated, burst48k.length + 64));

        // 3. StateBlockStorage SingletonBitArray V2 + Zero-Slice Multi-Section Terrain Column Parity
        BlockStateMapping mapping = BlockStateMapping.get();
        StateBlockStorage uniformAir = StateBlockStorage.createFilled(mapping.getState(BlockID.AIR, 0));
        StateBlockStorage uniformStone = StateBlockStorage.createFilled(mapping.getState(BlockID.STONE, 0));
        StateBlockStorage mixedTerrain = new StateBlockStorage(BitArrayVersion.V4);
        BlockStateSnapshot stStone = mapping.getState(BlockID.STONE, 0);
        BlockStateSnapshot stDirt = mapping.getState(BlockID.DIRT, 0);
        BlockStateSnapshot stDiamond = mapping.getState(BlockID.DIAMOND_ORE, 0);
        BlockStateSnapshot stGrass = mapping.getState(BlockID.GRASS_BLOCK, 0);
        mixedTerrain.set(0, stStone);
        mixedTerrain.set((3 << 8) | (7 << 4) | 5, stDirt);
        mixedTerrain.set((9 << 8) | (13 << 4) | 11, stDiamond);
        mixedTerrain.set((10 << 8) | (10 << 4) | 10, stDiamond);
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if (Math.abs(dx) + Math.abs(dy) + Math.abs(dz) == 1) {
                        mixedTerrain.set(((10 + dx) << 8) | ((10 + dz) << 4) | (10 + dy), stStone);
                    }
                }
            }
        }
        mixedTerrain.set((15 << 8) | (15 << 4) | 15, stGrass);

        for (GameVersion gv : new GameVersion[]{
                GameVersion.V1_20_0, GameVersion.V1_21_130, GameVersion.V1_26_40, GameVersion.V1_26_60
        }) {
            for (boolean xray : new boolean[]{false, true}) {
                NukkitNative.setOverridesForTest(false, false, false, false, false);
                NukkitNative.setV11OverridesForTest(false, false, false, false, false);
                BinaryStream jStream = new BinaryStream();
                uniformAir.writeTo(gv, jStream, xray);
                uniformStone.writeTo(gv, jStream, xray);
                mixedTerrain.writeTo(gv, jStream, xray);

                NukkitNative.setOverridesForTest(false, true, false, false, false);
                NukkitNative.setV11OverridesForTest(true, false, false, false, false);
                BinaryStream nStream = new BinaryStream();
                uniformAir.writeTo(gv, nStream, xray);
                uniformStone.writeTo(gv, nStream, xray);
                mixedTerrain.writeTo(gv, nStream, xray);

                assertArrayEquals(jStream.getBuffer(), nStream.getBuffer(),
                        "Multi-section zero-slice chunk wire parity failed for gv=" + gv + " xray=" + xray);
            }
        }

        // 4. Zero-Slice Batch PlayerAuthInputPacket + VarUInt Scanner Cross-Codec Parity (Cloudburst v589..v2168)
        cn.nukkit.network.Network network = new cn.nukkit.network.Network(cn.nukkit.Server.getInstance());
        org.cloudburstmc.protocol.bedrock.codec.BedrockCodec[] cbCodecs = new org.cloudburstmc.protocol.bedrock.codec.BedrockCodec[]{
                org.cloudburstmc.protocol.bedrock.codec.v589.Bedrock_v589.CODEC,
                org.cloudburstmc.protocol.bedrock.codec.v685.Bedrock_v685.CODEC,
                org.cloudburstmc.protocol.bedrock.codec.v766.Bedrock_v766.CODEC,
                org.cloudburstmc.protocol.bedrock.codec.v924.Bedrock_v924.CODEC,
                org.cloudburstmc.protocol.bedrock.codec.v2168.Bedrock_v2168.CODEC
        };
        for (var codec : cbCodecs) {
            int proto = codec.getProtocolVersion();
            GameVersion gv = GameVersion.byProtocol(proto, false);
            assertNotNull(gv, "Expected GameVersion for protocol " + proto);

            BinaryStream batchPlain = new BinaryStream();
            for (int variant = 0; variant < 3; variant++) {
                boolean withBlockAction = (variant == 1);
                var cbPkt = new org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket();
                cbPkt.setRotation(org.cloudburstmc.math.vector.Vector3f.from(14.25f + variant, -123.5f, -120.0f));
                cbPkt.setPosition(org.cloudburstmc.math.vector.Vector3f.from(256.5f + variant, 72.62f, -1024.125f));
                cbPkt.setMotion(org.cloudburstmc.math.vector.Vector2f.from(0.35f, -0.85f));
                cbPkt.setInputMode(org.cloudburstmc.protocol.bedrock.data.InputMode.TOUCH);
                cbPkt.setPlayMode(proto < 748 && variant == 0
                        ? org.cloudburstmc.protocol.bedrock.data.ClientPlayMode.REALITY
                        : org.cloudburstmc.protocol.bedrock.data.ClientPlayMode.NORMAL);
                cbPkt.setVrGazeDirection(org.cloudburstmc.math.vector.Vector3f.from(0.1f, 0.2f, 0.9f));
                cbPkt.setInputInteractionModel(org.cloudburstmc.protocol.bedrock.data.InputInteractionModel.CROSSHAIR);
                cbPkt.setInteractRotation(org.cloudburstmc.math.vector.Vector2f.from(12.0f, -45.0f));
                cbPkt.setTick(987654L + variant);
                cbPkt.setDelta(org.cloudburstmc.math.vector.Vector3f.from(0.12f, -0.0784f, 0.24f));
                cbPkt.setAnalogMoveVector(org.cloudburstmc.math.vector.Vector2f.from(0.25f, -0.75f));
                cbPkt.setCameraOrientation(org.cloudburstmc.math.vector.Vector3f.from(0.0f, 0.5f, 0.866f));
                cbPkt.setRawMoveVector(org.cloudburstmc.math.vector.Vector2f.from(1.0f, 0.0f));
                cbPkt.getInputData().add(org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData.JUMPING);
                cbPkt.getInputData().add(org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData.SPRINTING);
                if (proto >= 685 && variant == 2) {
                    cbPkt.getInputData().add(org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData.IN_CLIENT_PREDICTED_IN_VEHICLE);
                    cbPkt.setVehicleRotation(org.cloudburstmc.math.vector.Vector2f.from(5.5f, 90.0f));
                    cbPkt.setPredictedVehicle(4242L);
                }
                if (withBlockAction) {
                    cbPkt.getInputData().add(org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData.PERFORM_BLOCK_ACTIONS);
                    var act = new org.cloudburstmc.protocol.bedrock.data.PlayerBlockActionData();
                    act.setAction(org.cloudburstmc.protocol.bedrock.data.PlayerActionType.START_BREAK);
                    act.setBlockPosition(org.cloudburstmc.math.vector.Vector3i.from(10, 64, -20));
                    act.setFace(1);
                    cbPkt.getPlayerActions().add(act);
                }

                ByteBuf cbBuf = Unpooled.buffer();
                byte[] bodyBytes;
                try {
                    var helper = codec.createHelper();
                    codec.tryEncode(helper, cbBuf, cbPkt);
                    bodyBytes = new byte[cbBuf.readableBytes()];
                    cbBuf.readBytes(bodyBytes);
                } finally {
                    cbBuf.release();
                }
                BinaryStream framed = new BinaryStream();
                framed.putUnsignedVarInt(ProtocolInfo.PLAYER_AUTH_INPUT_PACKET & 0xFF);
                framed.put(bodyBytes);
                batchPlain.putByteArray(framed.getBuffer());
            }

            byte[] compressedBatch = cn.nukkit.utils.SnappyCompression.compress(batchPlain.getBuffer());
            cn.nukkit.Player mockP = Mockito.mock(cn.nukkit.Player.class);
            mockP.protocol = proto;
            Mockito.when(mockP.getGameVersion()).thenReturn(gv);
            Mockito.when(mockP.getSkin()).thenReturn(new cn.nukkit.entity.data.Skin());

            NukkitNative.setOverridesForTest(false, false, false, false, false);
            NukkitNative.setV11OverridesForTest(false, false, false, false, false);
            List<cn.nukkit.network.protocol.DataPacket> jList = new ArrayList<>();
            assertTrue(network.processBatchMeasured(
                    compressedBatch, jList, CompressionProvider.SNAPPY, 11, mockP, false).success());

            NukkitNative.setOverridesForTest(true, true, true, true, true);
            NukkitNative.setV11OverridesForTest(true, false, true, true, true);
            NukkitNative.setInboundOverrideForTest(true);
            List<cn.nukkit.network.protocol.DataPacket> nList = new ArrayList<>();
            assertTrue(network.processBatchMeasured(
                    compressedBatch, nList, CompressionProvider.SNAPPY, 11, mockP, false).success());

            assertEquals(3, jList.size());
            assertEquals(3, nList.size());
            for (int k = 0; k < 3; k++) {
                var jAuth = (cn.nukkit.network.protocol.PlayerAuthInputPacket) jList.get(k);
                var nAuth = (cn.nukkit.network.protocol.PlayerAuthInputPacket) nList.get(k);
                assertEquals(jAuth.getPosition(), nAuth.getPosition());
                assertEquals(14.25f + k, nAuth.getPitch());
                assertEquals(jAuth.getPitch(), nAuth.getPitch());
                assertEquals(jAuth.getYaw(), nAuth.getYaw());
                assertEquals(jAuth.getHeadYaw(), nAuth.getHeadYaw());
                assertEquals(jAuth.getMotion().x, nAuth.getMotion().x);
                assertEquals(jAuth.getMotion().y, nAuth.getMotion().y);
                assertEquals(jAuth.getInputData(), nAuth.getInputData());
                assertEquals(jAuth.getInputMode(), nAuth.getInputMode());
                assertEquals(jAuth.getPlayMode(), nAuth.getPlayMode());
                assertEquals(jAuth.getInteractionModel(), nAuth.getInteractionModel());
                assertEquals(jAuth.getVrGazeDirection(), nAuth.getVrGazeDirection());
                assertVec2fEquals(jAuth.getInteractRotation(), nAuth.getInteractRotation());
                assertEquals(jAuth.getTick(), nAuth.getTick());
                assertEquals(jAuth.getDelta(), nAuth.getDelta());
                assertVec2fEquals(jAuth.getVehicleRotation(), nAuth.getVehicleRotation());
                assertEquals(jAuth.getPredictedVehicle(), nAuth.getPredictedVehicle());
                assertVec2fEquals(jAuth.getAnalogMoveVector(), nAuth.getAnalogMoveVector());
                assertEquals(jAuth.getCameraOrientation(), nAuth.getCameraOrientation());
                assertVec2fEquals(jAuth.getRawMoveVector(), nAuth.getRawMoveVector());
                assertEquals(jAuth.getBlockActionData(), nAuth.getBlockActionData());
                assertEquals(jAuth.getDecodedBlockActions(), nAuth.getDecodedBlockActions());
            }
        }

        // 5. v2192+ (1.26.60 / protocol 2225) Mixed Batch (2x PlayerAuthInputPacket + 1x AnimatePacket) Parity
        BinaryStream v2225Body = new BinaryStream();
        v2225Body.putLFloat(10.0f);
        v2225Body.putLFloat(-45.0f);
        v2225Body.putLFloat(128.25f);
        v2225Body.putLFloat(70.0f);
        v2225Body.putLFloat(-512.75f);
        v2225Body.putLFloat(0.0f);
        v2225Body.putLFloat(1.0f);
        v2225Body.putLFloat(-44.5f);
        v2225Body.putUnsignedVarInt(2);
        v2225Body.putVarInt(cn.nukkit.network.protocol.types.AuthInputAction.SPRINTING.ordinal());
        v2225Body.putVarInt(cn.nukkit.network.protocol.types.AuthInputAction.SWAP_OFFHAND.ordinal());
        v2225Body.putUnsignedVarInt(cn.nukkit.network.protocol.types.InputMode.MOUSE.getOrdinal());
        v2225Body.putUnsignedVarInt(cn.nukkit.network.protocol.types.ClientPlayMode.NORMAL.ordinal());
        v2225Body.putVarInt(cn.nukkit.network.protocol.types.AuthInteractionModel.CROSSHAIR.ordinal());
        v2225Body.putLFloat(10.0f);
        v2225Body.putLFloat(-45.0f);
        v2225Body.putUnsignedVarLong(55555L);
        v2225Body.putLFloat(0.05f);
        v2225Body.putLFloat(-0.0784f);
        v2225Body.putLFloat(0.15f);
        v2225Body.putBoolean(false);
        v2225Body.putBoolean(false);
        v2225Body.putBoolean(false);
        v2225Body.putBoolean(true);
        v2225Body.putLFloat(1.5f);
        v2225Body.putLFloat(30.0f);
        v2225Body.putBoolean(true);
        v2225Body.putVarLong(-999L);
        v2225Body.putLFloat(0.0f);
        v2225Body.putLFloat(1.0f);
        v2225Body.putLFloat(0.0f);
        v2225Body.putLFloat(0.0f);
        v2225Body.putLFloat(1.0f);
        v2225Body.putLFloat(0.0f);
        v2225Body.putLFloat(1.0f);
        byte[] v2225Bytes = v2225Body.getBuffer();

        BinaryStream pkt1 = new BinaryStream();
        pkt1.putUnsignedVarInt(ProtocolInfo.PLAYER_AUTH_INPUT_PACKET & 0xFF);
        pkt1.put(v2225Bytes);
        byte[] pkt1Raw = pkt1.getBuffer();

        cn.nukkit.network.protocol.AnimatePacket anim = new cn.nukkit.network.protocol.AnimatePacket();
        anim.protocol = GameVersion.V1_26_60.getProtocol();
        anim.gameVersion = GameVersion.V1_26_60;
        anim.eid = 77L;
        anim.action = cn.nukkit.network.protocol.AnimatePacket.Action.SWING_ARM;
        anim.encode();
        byte[] pkt2Raw = anim.getBuffer();

        BinaryStream batchPlain = new BinaryStream();
        batchPlain.putByteArray(pkt1Raw);
        batchPlain.putByteArray(pkt2Raw);
        batchPlain.putByteArray(pkt1Raw);
        byte[] compressedSnappy = cn.nukkit.utils.SnappyCompression.compress(batchPlain.getBuffer());

        cn.nukkit.Player mockPlayer = Mockito.mock(cn.nukkit.Player.class);
        mockPlayer.protocol = GameVersion.V1_26_60.getProtocol();
        Mockito.when(mockPlayer.getGameVersion()).thenReturn(GameVersion.V1_26_60);
        Mockito.when(mockPlayer.getSkin()).thenReturn(new cn.nukkit.entity.data.Skin());

        NukkitNative.setOverridesForTest(false, false, false, false, false);
        NukkitNative.setV11OverridesForTest(false, false, false, false, false);
        List<cn.nukkit.network.protocol.DataPacket> javaBatchOut = new ArrayList<>();
        cn.nukkit.network.Network.BatchProcessResult javaRes = network.processBatchMeasured(
                compressedSnappy, javaBatchOut, CompressionProvider.SNAPPY, 11, mockPlayer, false);

        NukkitNative.setOverridesForTest(true, true, true, true, true);
        NukkitNative.setV11OverridesForTest(true, false, true, true, true);
        NukkitNative.setInboundOverrideForTest(true);
        List<cn.nukkit.network.protocol.DataPacket> nativeBatchOut = new ArrayList<>();
        cn.nukkit.network.Network.BatchProcessResult nativeRes = network.processBatchMeasured(
                compressedSnappy, nativeBatchOut, CompressionProvider.SNAPPY, 11, mockPlayer, false);

        assertTrue(javaRes.success());
        assertTrue(nativeRes.success());
        assertEquals(3, javaRes.framedPackets());
        assertEquals(javaRes.framedPackets(), nativeRes.framedPackets());
        assertEquals(javaRes.decompressedBytes(), nativeRes.decompressedBytes());
        assertEquals(3, nativeBatchOut.size());

        for (int idx : new int[]{0, 2}) {
            var jP = (cn.nukkit.network.protocol.PlayerAuthInputPacket) javaBatchOut.get(idx);
            var nP = (cn.nukkit.network.protocol.PlayerAuthInputPacket) nativeBatchOut.get(idx);
            assertEquals(jP.getPosition(), nP.getPosition());
            assertEquals(jP.getInputData(), nP.getInputData());
            assertTrue(nP.getInputData().contains(cn.nukkit.network.protocol.types.AuthInputAction.SWAP_OFFHAND));
            assertVec2fEquals(jP.getVehicleRotation(), nP.getVehicleRotation());
            assertEquals(-999L, nP.getPredictedVehicle());
            assertEquals(jP.getPredictedVehicle(), nP.getPredictedVehicle());
            assertVec2fEquals(jP.getRawMoveVector(), nP.getRawMoveVector());
        }

        var jP1 = (cn.nukkit.network.protocol.AnimatePacket) javaBatchOut.get(1);
        var nP1 = (cn.nukkit.network.protocol.AnimatePacket) nativeBatchOut.get(1);
        assertEquals(jP1.eid, nP1.eid);
        assertEquals(jP1.action, nP1.action);
    }

    @Test
    void testAbiV15FusedInboundScanP384Es384EcdhSkinSha256AndRgbaParity() throws Exception {
        requireNativeAvailable();
        NukkitNativeBackend backend = NukkitNative.backend();
        assertNotNull(backend);
        assertTrue(backend.abiVersion() >= 15);

        // 1. Multi-packet encrypted RakNet batch through cipherDecryptVerifyDecompressScanAddress & Array + decodePrescannedBatchDirect
        cn.nukkit.network.Network network = new cn.nukkit.network.Network(cn.nukkit.Server.getInstance());
        int protoV2192 = GameVersion.V1_26_60.getProtocol();
        BinaryStream authBodyStream = new BinaryStream();
        authBodyStream.putLFloat(22.5f);
        authBodyStream.putLFloat(135.25f);
        authBodyStream.putLFloat(-64.5f);
        authBodyStream.putLFloat(80.62f);
        authBodyStream.putLFloat(312.75f);
        authBodyStream.putLFloat(0.0f);
        authBodyStream.putLFloat(1.0f);
        authBodyStream.putLFloat(134.0f);
        authBodyStream.putUnsignedVarInt(2);
        authBodyStream.putVarInt(10);
        authBodyStream.putVarInt(25);
        authBodyStream.putUnsignedVarInt(1);
        authBodyStream.putUnsignedVarInt(0);
        authBodyStream.putVarInt(2);
        authBodyStream.putLFloat(22.5f);
        authBodyStream.putLFloat(135.25f);
        authBodyStream.putUnsignedVarLong(777888L);
        authBodyStream.putLFloat(-0.12f);
        authBodyStream.putLFloat(0.0f);
        authBodyStream.putLFloat(0.18f);
        for (int b = 0; b < 5; b++) {
            authBodyStream.putBoolean(false);
        }
        authBodyStream.putLFloat(0.0f);
        authBodyStream.putLFloat(1.0f);
        authBodyStream.putLFloat(0.5f);
        authBodyStream.putLFloat(0.0f);
        authBodyStream.putLFloat(0.866f);
        authBodyStream.putLFloat(0.0f);
        authBodyStream.putLFloat(1.0f);
        byte[] authBody = authBodyStream.getBuffer();

        NukkitNative.setOverridesForTest(false, false, false, false, false);
        cn.nukkit.network.protocol.PlayerAuthInputPacket jRef = new cn.nukkit.network.protocol.PlayerAuthInputPacket();
        jRef.protocol = protoV2192;
        jRef.gameVersion = GameVersion.V1_26_60;
        jRef.setBuffer(authBody, 0);
        jRef.decode();
        assertTrue(jRef.feof());

        BinaryStream framed = new BinaryStream();
        framed.putUnsignedVarInt(ProtocolInfo.PLAYER_AUTH_INPUT_PACKET & 0xFF);
        framed.put(authBody);
        byte[] singleFrame = framed.getBuffer();
        BinaryStream multiStream = new BinaryStream();
        for (int k = 0; k < 4; k++) {
            multiStream.putByteArray(singleFrame);
        }
        byte[] multiBatchBytes = multiStream.getBuffer();

        NukkitNative.setOverridesForTest(true, true, true, true, true);
        NukkitNative.setInboundOverrideForTest(true);

        byte[] aesKey = new byte[32];
        for (int i = 0; i < 32; i++) {
            aesKey[i] = (byte) (0x31 + i * 5);
        }
        long encH = backend.cipherCreate(aesKey, true, true);
        long decH = backend.cipherCreate(aesKey, true, false);
        assertTrue(encH != 0L && decH != 0L);
        try {
            ByteBuf encBuf1 = Unpooled.directBuffer(2048);
            byte[] dstBuf = new byte[16 * 1024];
            int[] quads = new int[128 * 4];
            int[] status3 = new int[3];
            int decLen;
            try {
                int wireLen = backend.cipherCompressEncryptToAddress(
                        encH, null, 0, multiBatchBytes, 0, multiBatchBytes.length,
                        encBuf1.memoryAddress(), 2048, 7, NukkitNativeBackend.ZLIB_FMT_RAW, 0x00, 0L);
                assertTrue(wireLen > 10);
                decLen = backend.cipherDecryptVerifyDecompressScanAddress(
                        decH, encBuf1.memoryAddress() + 1, wireLen - 1, 0L,
                        true, NukkitNativeBackend.ZLIB_FMT_RAW,
                        dstBuf, 0, dstBuf.length, 128, quads, status3);
            } finally {
                encBuf1.release();
            }
            assertEquals(multiBatchBytes.length, decLen);
            assertEquals(NukkitNativeBackend.DEC_STATUS_DECOMPRESSED, status3[0]);
            assertEquals(0, status3[1]);
            assertEquals(4, status3[2]);

            cn.nukkit.Player mockP = Mockito.mock(cn.nukkit.Player.class);
            mockP.protocol = protoV2192;
            Mockito.when(mockP.getGameVersion()).thenReturn(GameVersion.V1_26_60);
            Mockito.when(mockP.getSkin()).thenReturn(new cn.nukkit.entity.data.Skin());

            List<cn.nukkit.network.protocol.DataPacket> prescannedOut = new ArrayList<>();
            var batchRes = network.decodePrescannedBatchDirect(
                    dstBuf, decLen, quads, status3[2],
                    prescannedOut, CompressionProvider.ZLIB_RAW, 11, mockP, false);
            assertTrue(batchRes.success());
            assertEquals(4, prescannedOut.size());
            for (int k = 0; k < 4; k++) {
                var decodedAuth = (cn.nukkit.network.protocol.PlayerAuthInputPacket) prescannedOut.get(k);
                assertEquals(jRef.getPosition(), decodedAuth.getPosition());
                assertEquals(jRef.getTick(), decodedAuth.getTick());
                assertEquals(jRef.getInputData(), decodedAuth.getInputData());
                assertVec2fEquals(jRef.getRawMoveVector(), decodedAuth.getRawMoveVector());
            }

            ByteBuf encBuf2 = Unpooled.directBuffer(2048);
            byte[] wireArr = new byte[2048];
            int wireLen2;
            try {
                wireLen2 = backend.cipherCompressEncryptToAddress(
                        encH, null, 0, multiBatchBytes, 0, multiBatchBytes.length,
                        encBuf2.memoryAddress(), 2048, 7, NukkitNativeBackend.ZLIB_FMT_RAW, 0x00, 1L);
                encBuf2.writerIndex(wireLen2);
                encBuf2.getBytes(0, wireArr, 13, wireLen2);
            } finally {
                encBuf2.release();
            }
            int decLen2 = backend.cipherDecryptVerifyDecompressScanArray(
                    decH, wireArr, 14, wireLen2 - 1, 1L,
                    true, NukkitNativeBackend.ZLIB_FMT_RAW,
                    dstBuf, 9, dstBuf.length - 9, 128, quads, status3);
            assertEquals(multiBatchBytes.length, decLen2);
            assertEquals(4, status3[2]);
            assertEquals(9 + 1, quads[0]);
        } finally {
            backend.cipherDestroy(encH);
            backend.cipherDestroy(decH);
        }

        // 2. NIST P-384 ES384 Verify/Sign & ECDH-SHA256 Session Key Parity (EncryptionUtils vs Pure Java jose4j/JCA)
        java.security.KeyPair clientKp = cn.nukkit.network.encryption.EncryptionUtils.createKeyPair();
        java.security.KeyPair serverKp = cn.nukkit.network.encryption.EncryptionUtils.createKeyPair();
        byte[] saltToken = cn.nukkit.network.encryption.EncryptionUtils.generateRandomToken();

        for (int iter = 0; iter < 12; iter++) {
            java.security.KeyPair kpA = cn.nukkit.network.encryption.EncryptionUtils.createKeyPair();
            java.security.KeyPair kpB = cn.nukkit.network.encryption.EncryptionUtils.createKeyPair();
            byte[] tok = cn.nukkit.network.encryption.EncryptionUtils.generateRandomToken();

            NukkitNative.setOverridesForTest(false, false, false, false, false);
            javax.crypto.SecretKey jKeyAB = cn.nukkit.network.encryption.EncryptionUtils.getSecretKey(kpA.getPrivate(), kpB.getPublic(), tok);
            NukkitNative.setOverridesForTest(false, false, true, false, false);
            javax.crypto.SecretKey nKeyAB = cn.nukkit.network.encryption.EncryptionUtils.getSecretKey(kpA.getPrivate(), kpB.getPublic(), tok);
            assertArrayEquals(jKeyAB.getEncoded(), nKeyAB.getEncoded(), "Native ECDH-SHA256 mismatch iter=" + iter);
        }

        NukkitNative.setOverridesForTest(false, false, true, false, false);
        String nativeHandshakeJwt = cn.nukkit.network.encryption.EncryptionUtils.createHandshakeJwt(serverKp, saltToken);
        org.jose4j.jws.JsonWebSignature joseVerifier = new org.jose4j.jws.JsonWebSignature();
        joseVerifier.setCompactSerialization(nativeHandshakeJwt);
        joseVerifier.setKey(serverKp.getPublic());
        assertTrue(joseVerifier.verifySignature(), "jose4j must verify native RFC 6979 ES384 handshake JWT");

        String bigSkinJson = "{\"ClientRandomId\":123456,\"SkinData\":\"" + "A".repeat(200_000) + "\"}";
        org.jose4j.jws.JsonWebSignature joseClientSigner = new org.jose4j.jws.JsonWebSignature();
        joseClientSigner.setAlgorithmHeaderValue(cn.nukkit.network.encryption.EncryptionUtils.ALGORITHM_TYPE);
        joseClientSigner.setHeader(org.jose4j.jwx.HeaderParameterNames.X509_URL,
                java.util.Base64.getEncoder().encodeToString(clientKp.getPublic().getEncoded()));
        joseClientSigner.setPayload(bigSkinJson);
        joseClientSigner.setKey(clientKp.getPrivate());
        String clientDataJwt = joseClientSigner.getCompactSerialization();

        byte[] verifiedPayload = cn.nukkit.network.encryption.EncryptionUtils.verifyClientData(clientDataJwt, clientKp.getPublic());
        assertNotNull(verifiedPayload);
        assertEquals(bigSkinJson, new String(verifiedPayload, StandardCharsets.UTF_8));
        assertNull(cn.nukkit.network.encryption.EncryptionUtils.verifyClientData(clientDataJwt, serverKp.getPublic()));

        java.security.KeyPair rootKp = cn.nukkit.network.encryption.EncryptionUtils.createKeyPair();
        java.security.KeyPair interKp = cn.nukkit.network.encryption.EncryptionUtils.createKeyPair();
        List<String> chain3 = List.of(
                signChainEntryForAbi15(rootKp, rootKp.getPublic(), interKp.getPublic(), null),
                signChainEntryForAbi15(interKp, interKp.getPublic(), clientKp.getPublic(), null),
                signChainEntryForAbi15(clientKp, clientKp.getPublic(), clientKp.getPublic(),
                        java.util.Map.of("displayName", "NativeTester",
                                "identity", "00000000-0000-0000-0000-000000000042",
                                "XUID", "25354123456789"))
        );
        NukkitNative.setOverridesForTest(false, false, false, false, false);
        var jChainRes = cn.nukkit.network.encryption.EncryptionUtils.validateChain(chain3);
        NukkitNative.setOverridesForTest(false, false, true, false, false);
        var nChainRes = cn.nukkit.network.encryption.EncryptionUtils.validateChain(chain3);
        assertEquals(jChainRes.signed(), nChainRes.signed());
        assertEquals(jChainRes.identityClaims().extraData.displayName, nChainRes.identityClaims().extraData.displayName);

        // 3. Skin Hardware SHA-NI Content Fingerprint & AVX2/SWAR RGBA Transparency Parity
        byte[] rgba256 = new byte[256 * 256 * 4];
        for (int p = 0; p < rgba256.length; p += 4) {
            rgba256[p] = (byte) 0xCC;
            rgba256[p + 1] = (byte) 0x55;
            rgba256[p + 2] = (byte) 0x22;
            rgba256[p + 3] = 0;
        }
        cn.nukkit.entity.data.Skin testSkin = new cn.nukkit.entity.data.Skin();
        testSkin.setSkinId("Custom_HD_256");
        testSkin.setSkinData(new cn.nukkit.utils.SerializedImage(256, 256, rgba256));
        testSkin.setCapeId("Cape_777");
        byte[] capeRgba = new byte[64 * 32 * 4];
        Arrays.fill(capeRgba, (byte) 0x7F);
        testSkin.setCapeData(new cn.nukkit.utils.SerializedImage(64, 32, capeRgba));

        NukkitNative.setOverridesForTest(false, false, false, false, false);
        assertTrue(testSkin.isFullyTransparent());
        String jFp = testSkin.getContentFingerprint();

        testSkin.setSkinId("Custom_HD_256");
        NukkitNative.setOverridesForTest(false, false, true, false, false);
        assertTrue(testSkin.isFullyTransparent());
        String nFp = testSkin.getContentFingerprint();
        assertEquals(jFp, nFp, "Native SHA-NI Skin.getContentFingerprint() must match Java SHA-256 bit-for-bit");

        rgba256[rgba256.length - 1] = 1;
        assertFalse(testSkin.isFullyTransparent());
    }

    private static String signChainEntryForAbi15(java.security.KeyPair signer,
                                                 java.security.PublicKey x5uKey,
                                                 java.security.PublicKey nextIdentityKey,
                                                 java.util.Map<String, Object> extraData) throws Exception {
        org.jose4j.jws.JsonWebSignature jws = new org.jose4j.jws.JsonWebSignature();
        jws.setAlgorithmHeaderValue(cn.nukkit.network.encryption.EncryptionUtils.ALGORITHM_TYPE);
        jws.setHeader(org.jose4j.jwx.HeaderParameterNames.X509_URL,
                java.util.Base64.getEncoder().encodeToString(x5uKey.getEncoded()));
        org.jose4j.jwt.JwtClaims claims = new org.jose4j.jwt.JwtClaims();
        claims.setClaim("identityPublicKey", java.util.Base64.getEncoder().encodeToString(nextIdentityKey.getEncoded()));
        if (extraData != null) {
            claims.setClaim("extraData", extraData);
        }
        jws.setPayload(claims.toJson());
        jws.setKey(signer.getPrivate());
        return jws.getCompactSerialization();
    }

    private static void assertVec2fEquals(cn.nukkit.math.Vector2f expected, cn.nukkit.math.Vector2f actual) {
        if (expected == null || actual == null) {
            assertEquals(expected, actual);
            return;
        }
        assertEquals(Float.floatToRawIntBits(expected.x), Float.floatToRawIntBits(actual.x));
        assertEquals(Float.floatToRawIntBits(expected.y), Float.floatToRawIntBits(actual.y));
    }

    @Test
    void testAbiV16RuntimeBlockLightOrderChunksNbtTapeBeaconAndMechanismsParity(@TempDir Path tempDir) throws Exception {
        requireNativeAvailable();
        cn.nukkit.potion.Effect.init();
        cn.nukkit.potion.Potion.init();
        cn.nukkit.item.Item.init();

        NukkitNativeBackend backend = NukkitNative.backend();
        assertNotNull(backend);
        assertEquals(16, NukkitNativeBackend.EXPECTED_ABI_VERSION);
        assertEquals(16, backend.abiVersion());

        cn.nukkit.Server server = cn.nukkit.Server.getInstance();
        Mockito.lenient().when(server.getLanguage()).thenReturn(new cn.nukkit.lang.BaseLang("eng"));
        Mockito.lenient().when(server.getPrimaryThread()).thenReturn(Thread.currentThread());
        Mockito.lenient().when(server.isPrimaryThread()).thenReturn(true);
        Mockito.lenient().when(server.getViewDistance()).thenReturn(8);
        if (server.getPluginManager() == null) {
            Mockito.lenient().when(server.getPluginManager())
                    .thenReturn(Mockito.mock(cn.nukkit.plugin.PluginManager.class, Mockito.withSettings().stubOnly()));
        }
        server.lightUpdates = true;

        String jPath = tempDir.resolve("v16-light-java").toString() + "/";
        String rPath = tempDir.resolve("v16-light-rust").toString() + "/";
        LevelDBProvider.generate(jPath, "v16j", 16L, cn.nukkit.level.generator.Flat.class);
        LevelDBProvider.generate(rPath, "v16r", 16L, cn.nukkit.level.generator.Flat.class);
        Level javaLevel = new Level(server, "v16j", jPath, LevelDBProvider.class);
        Level rustLevel = new Level(server, "v16r", rPath, LevelDBProvider.class);
        javaLevel.initLevel();
        rustLevel.initLevel();
        try {
            for (int cx = -1; cx <= 4; cx++) {
                for (int cz = -1; cz <= 4; cz++) {
                    javaLevel.loadChunk(cx, cz, true);
                    rustLevel.loadChunk(cx, cz, true);
                }
            }
            for (int y = 12; y <= 22; y++) {
                for (int z = 18; z <= 28; z++) {
                    int id = (y == 16) ? BlockID.GLASS : ((z & 1) == 0 ? BlockID.STONE : BlockID.CAULDRON_BLOCK);
                    javaLevel.setBlockAt(23, y, z, id, 0);
                    rustLevel.setBlockAt(23, y, z, id, 0);
                }
            }
            for (int x = 18; x <= 21; x++) {
                javaLevel.setBlockAt(x, 15, 22, BlockID.STILL_WATER, 0);
                rustLevel.setBlockAt(x, 15, 22, BlockID.STILL_WATER, 0);
            }

            var jQueue = new java.util.concurrent.ConcurrentHashMap<Long, java.util.Set<Integer>>();
            var rQueue = new java.util.concurrent.ConcurrentHashMap<Long, java.util.Set<Integer>>();

            int[][] lightScript = {
                    {20, 16, 20, BlockID.GLOWSTONE},
                    {26, 16, 20, BlockID.REDSTONE_TORCH},
                    {22, 18, 25, BlockID.SEA_LANTERN},
                    {31, 16, 22, BlockID.TORCH},
                    {32, 16, 22, BlockID.GLOWSTONE},
                    {20, 16, 20, BlockID.AIR},
                    {32, 16, 22, BlockID.REDSTONE_TORCH},
                    {22, 18, 25, BlockID.AIR},
                    {26, 16, 20, BlockID.GLOWSTONE},
                    {31, 16, 22, BlockID.AIR},
                    {32, 16, 22, BlockID.AIR},
                    {26, 16, 20, BlockID.AIR}
            };

            for (int step = 0; step < lightScript.length; step++) {
                int lx = lightScript[step][0];
                int ly = lightScript[step][1];
                int lz = lightScript[step][2];
                int bid = lightScript[step][3];

                NukkitNative.setOverridesForTest(false, false, false, false, false);
                javaLevel.setBlockAt(lx, ly, lz, bid, 0);
                queueLightUpdate(jQueue, javaLevel, lx, ly, lz);
                if (step == 4) {
                    javaLevel.setBlockAt(31, 17, 22, BlockID.REDSTONE_TORCH, 0);
                    queueLightUpdate(jQueue, javaLevel, 31, 17, 22);
                }
                javaLevel.updateBlockLight(jQueue);

                NukkitNative.setOverridesForTest(false, true, false, false, false);
                rustLevel.setBlockAt(lx, ly, lz, bid, 0);
                queueLightUpdate(rQueue, rustLevel, lx, ly, lz);
                if (step == 4) {
                    rustLevel.setBlockAt(31, 17, 22, BlockID.REDSTONE_TORCH, 0);
                    queueLightUpdate(rQueue, rustLevel, 31, 17, 22);
                }
                rustLevel.updateBlockLight(rQueue);

                for (int cx = 0; cx <= 3; cx++) {
                    for (int cz = 0; cz <= 3; cz++) {
                        var jc = javaLevel.getChunk(cx, cz);
                        var rc = rustLevel.getChunk(cx, cz);
                        for (int y = 4; y <= 34; y++) {
                            for (int x = 0; x < 16; x++) {
                                for (int z = 0; z < 16; z++) {
                                    int jb = jc.getBlockLight(x, y, z);
                                    int rb = rc.getBlockLight(x, y, z);
                                    if (jb != rb) {
                                        fail("BlockLight mismatch at step=" + step + " chunk=(" + cx + "," + cz
                                                + ") local=(" + x + "," + y + "," + z + ") java=" + jb + " rust=" + rb);
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 2. Cross-Chunk 4-Layer Beacon Pyramid + Sky Access Parity
            int bx = 15, by = 14, bz = 15;
            int[] layerBlocks = {
                    BlockID.IRON_BLOCK, BlockID.GOLD_BLOCK, BlockID.DIAMOND_BLOCK,
                    BlockID.EMERALD_BLOCK, BlockID.NETHERITE_BLOCK
            };
            for (int pl = 1; pl <= 4; pl++) {
                int py = by - pl;
                for (int px = bx - pl; px <= bx + pl; px++) {
                    for (int pz = bz - pl; pz <= bz + pl; pz++) {
                        int mineral = layerBlocks[Math.abs(px * 7 + pz * 3 + pl) % layerBlocks.length];
                        javaLevel.setBlockAt(px, py, pz, mineral, 0);
                        rustLevel.setBlockAt(px, py, pz, mineral, 0);
                    }
                }
            }
            for (int y = by + 1; y <= 64; y++) {
                javaLevel.setBlockAt(bx, y, bz, BlockID.AIR, 0);
                rustLevel.setBlockAt(bx, y, bz, BlockID.AIR, 0);
            }
            javaLevel.setBlockAt(bx, 30, bz, BlockID.GLASS, 0);
            rustLevel.setBlockAt(bx, 30, bz, BlockID.GLASS, 0);
            javaLevel.setBlockAt(bx, by, bz, BlockID.BEACON, 0);
            rustLevel.setBlockAt(bx, by, bz, BlockID.BEACON, 0);

            CompoundTag beaconNbt = cn.nukkit.blockentity.BlockEntity.getDefaultCompound(
                    new cn.nukkit.math.Vector3(bx, by, bz), cn.nukkit.blockentity.BlockEntity.BEACON);
            cn.nukkit.blockentity.BlockEntityBeacon beaconJ =
                    new cn.nukkit.blockentity.BlockEntityBeacon(javaLevel.getChunk(0, 0), beaconNbt.copy());
            cn.nukkit.blockentity.BlockEntityBeacon beaconR =
                    new cn.nukkit.blockentity.BlockEntityBeacon(rustLevel.getChunk(0, 0), beaconNbt.copy());

            NukkitNative.setOverridesForTest(false, false, false, false, false);
            beaconJ.onUpdate();
            NukkitNative.setOverridesForTest(false, true, false, false, false);
            beaconR.onUpdate();
            assertEquals(4, beaconJ.getPowerLevel());
            assertEquals(4, beaconR.getPowerLevel());

            javaLevel.setBlockAt(bx + 3, by - 3, bz - 2, BlockID.DIRT, 0);
            rustLevel.setBlockAt(bx + 3, by - 3, bz - 2, BlockID.DIRT, 0);
            cn.nukkit.blockentity.BlockEntityBeacon beaconJ2 =
                    new cn.nukkit.blockentity.BlockEntityBeacon(javaLevel.getChunk(0, 0), beaconNbt.copy());
            cn.nukkit.blockentity.BlockEntityBeacon beaconR2 =
                    new cn.nukkit.blockentity.BlockEntityBeacon(rustLevel.getChunk(0, 0), beaconNbt.copy());
            NukkitNative.setOverridesForTest(false, false, false, false, false);
            beaconJ2.onUpdate();
            NukkitNative.setOverridesForTest(false, true, false, false, false);
            beaconR2.onUpdate();
            assertEquals(2, beaconJ2.getPowerLevel());
            assertEquals(2, beaconR2.getPowerLevel());

            // 3. Differential Player.orderChunks Octant-Spiral View Planner Parity
            cn.nukkit.network.SourceInterface srcIface = Mockito.mock(cn.nukkit.network.SourceInterface.class);
            java.net.InetSocketAddress addrJ = new java.net.InetSocketAddress("127.0.0.1", 19311);
            java.net.InetSocketAddress addrR = new java.net.InetSocketAddress("127.0.0.1", 19312);
            Mockito.when(srcIface.getSession(addrJ)).thenReturn(Mockito.mock(cn.nukkit.network.session.NetworkPlayerSession.class));
            Mockito.when(srcIface.getSession(addrR)).thenReturn(Mockito.mock(cn.nukkit.network.session.NetworkPlayerSession.class));

            class OrderProbePlayer extends cn.nukkit.Player {
                final List<Long> unloaded = new ArrayList<>();
                OrderProbePlayer(java.net.InetSocketAddress a) {
                    super(srcIface, null, a);
                }
                @Override
                public void unloadChunk(int x, int z, Level l) {
                    long k = Level.chunkHash(x, z);
                    this.usedChunks.remove(k);
                    this.unloaded.add(k);
                }
                void initRadius(int r) {
                    this.chunkRadius = r;
                }
                boolean runOrder() {
                    return this.orderChunks();
                }
                long[] snapshotQueue() {
                    return this.loadQueue.toLongArray();
                }
            }

            OrderProbePlayer pJava = new OrderProbePlayer(addrJ);
            OrderProbePlayer pRust = new OrderProbePlayer(addrR);
            for (OrderProbePlayer p : new OrderProbePlayer[]{pJava, pRust}) {
                p.closed = false;
                p.spawned = true;
                p.level = rustLevel;
                p.initRadius(8);
                p.protocol = ProtocolInfo.CURRENT_PROTOCOL;
            }

            double[][] poses = {
                    {20.5, 20.5, 0.0},
                    {20.5, 20.5, 137.5},
                    {36.5, 52.5, 245.0},
                    {-1440.5, 1413.5, 62.0}
            };
            for (int step = 0; step < poses.length; step++) {
                for (OrderProbePlayer p : new OrderProbePlayer[]{pJava, pRust}) {
                    p.x = poses[step][0];
                    p.z = poses[step][1];
                    p.yaw = poses[step][2];
                    p.unloaded.clear();
                }
                NukkitNative.setOverridesForTest(false, false, false, false, false);
                assertTrue(pJava.runOrder());
                NukkitNative.setOverridesForTest(false, true, false, false, false);
                assertTrue(pRust.runOrder());

                long[] qJ = pJava.snapshotQueue();
                long[] qR = pRust.snapshotQueue();
                assertArrayEquals(qJ, qR, "Player.orderChunks loadQueue mismatch at step=" + step);
                assertEquals(new java.util.HashSet<>(pJava.unloaded), new java.util.HashSet<>(pRust.unloaded),
                        "Player.orderChunks unload set mismatch at step=" + step);

                for (int i = 0; i < qJ.length; i++) {
                    if ((i % 3) == 0) {
                        pJava.usedChunks.put(qJ[i], Boolean.TRUE);
                        pRust.usedChunks.put(qR[i], Boolean.TRUE);
                    } else if ((i % 3) == 1) {
                        pJava.usedChunks.put(qJ[i], Boolean.FALSE);
                        pRust.usedChunks.put(qR[i], Boolean.FALSE);
                    }
                }
                long extraCorner = Level.chunkHash(((int) poses[step][0] >> 4) + 8, ((int) poses[step][1] >> 4) + 8);
                pJava.usedChunks.put(extraCorner, Boolean.TRUE);
                pRust.usedChunks.put(extraCorner, Boolean.TRUE);
            }

            // 4. Mechanism Parity: BlockLiquid single-pass BFS tied drops + BlockRedstoneWire 16-state LUT + CrafterInventory revision
            for (int lx = 0; lx < 48; lx++) {
                for (int lz = 0; lz < 48; lz++) {
                    rustLevel.setBlockAt(lx, 63, lz, Block.STONE, 0);
                }
            }
            rustLevel.setBlockAt(21, 63, 24, Block.AIR, 0);
            rustLevel.setBlockAt(24, 63, 27, Block.AIR, 0);
            rustLevel.setBlockAt(25, 64, 24, Block.STONE, 0);
            cn.nukkit.block.BlockWaterStill water = (cn.nukkit.block.BlockWaterStill) Block.get(Block.STILL_WATER, 0);
            water.position(new cn.nukkit.level.Position(24, 64, 24, rustLevel));
            int dirs = cn.nukkit.block.LiquidFlowProbe.directions(water);
            assertEquals((1 << 0) | (1 << 3), dirs, "Tied shortest drops at (-X) and (+Z) must both win");
            byte[] oracleGrid = new byte[121];
            oracleGrid[4 * 11 + 5] = 0;
            oracleGrid[3 * 11 + 5] = 0;
            oracleGrid[2 * 11 + 5] = 1; // (-X) drop at dist=2
            oracleGrid[5 * 11 + 6] = 0;
            oracleGrid[5 * 11 + 7] = 0;
            oracleGrid[5 * 11 + 8] = 1; // (+Z) drop at dist=2
            oracleGrid[6 * 11 + 5] = 2; // (+X) blocked
            oracleGrid[5 * 11 + 4] = 0;
            assertEquals((1 << 0) | (1 << 3), backend.simLiquidFlowDirections(oracleGrid, 4, false));

            rustLevel.setBlockAt(36, 64, 36, Block.REDSTONE_WIRE, 15);
            rustLevel.setBlockAt(37, 64, 36, Block.REDSTONE_WIRE, 14);
            Block eastWestWire = rustLevel.getBlock(36, 64, 36);
            assertEquals(15, eastWestWire.getWeakPower(cn.nukkit.math.BlockFace.EAST));
            assertEquals(15, eastWestWire.getWeakPower(cn.nukkit.math.BlockFace.WEST));
            assertEquals(0, eastWestWire.getWeakPower(cn.nukkit.math.BlockFace.NORTH));
            assertEquals(0, eastWestWire.getWeakPower(cn.nukkit.math.BlockFace.SOUTH));

            cn.nukkit.blockentity.BlockEntityCrafter crafterHolder =
                    Mockito.mock(cn.nukkit.blockentity.BlockEntityCrafter.class);
            cn.nukkit.inventory.CrafterInventory crafterInv = new cn.nukkit.inventory.CrafterInventory(crafterHolder);
            int cRev0 = crafterInv.getContentRevision();
            assertTrue(crafterInv.setSlotDisabled(2, true));
            assertTrue(crafterInv.getContentRevision() > cRev0, "CrafterInventory.setSlotDisabled must bump contentRevision");
        } finally {
            javaLevel.close();
            rustLevel.close();
        }

        // 5. Binary NBT Tape Parser Parity across BE, LE, NETWORK, NETWORK_BE, Multi-Root, 5th-byte VarInt & Duplicate Keys
        CompoundTag rich = new CompoundTag("RootTile")
                .putString("id", "BrewingStand")
                .putString("CustomName", "Brewing Tower \uD83D\uDD25 #3")
                .putString("EmptyStr", "")
                .putByte("bNeg", -42)
                .putShort("CookTime", 399)
                .putInt("x", -1441)
                .putInt("y", 104)
                .putInt("z", 1413)
                .putLong("LastTick", -987654321012345L)
                .putFloat("RotY", 137.25f)
                .putDouble("ExactX", -1441.875d)
                .putByteArray("MaskBytes", new byte[]{0, 1, -1, 127, -128})
                .putIntArray("Heights", new int[]{Integer.MIN_VALUE, -1, 0, 64, 319, Integer.MAX_VALUE})
                .put("BitWords", new LongArrayTag("BitWords",
                        new long[]{Long.MIN_VALUE, -123456789L, 0L, 42L, Long.MAX_VALUE}));
        ListTag<CompoundTag> itemsList = new ListTag<>("Items");
        for (int slot = 0; slot < 18; slot++) {
            itemsList.add(new CompoundTag()
                    .putByte("Slot", slot)
                    .putString("Name", "minecraft:potion")
                    .putShort("Damage", slot * 3)
                    .putByte("Count", 1));
        }
        rich.putList(itemsList);

        for (Object[] mode : new Object[][]{
                {ByteOrder.BIG_ENDIAN, false},
                {ByteOrder.LITTLE_ENDIAN, false},
                {ByteOrder.LITTLE_ENDIAN, true},
                {ByteOrder.BIG_ENDIAN, true}
        }) {
            ByteOrder order = (ByteOrder) mode[0];
            boolean net = (Boolean) mode[1];
            byte[] wire = NBTIO.write(rich, order, net);

            NukkitNative.setV11OverridesForTest(false, false, false, false, false);
            CompoundTag jParsed = NBTIO.read(wire, order, net);
            NukkitNative.setV11OverridesForTest(false, false, true, false, false);
            CompoundTag rParsed = NBTIO.read(wire, order, net);
            assertEquals(jParsed, rParsed, "NBTIO.read mismatch for order=" + order + " net=" + net);

            byte[] padded = new byte[17 + wire.length + 11];
            Arrays.fill(padded, (byte) 0x7E);
            System.arraycopy(wire, 0, padded, 17, wire.length);
            int[] jConsumed = new int[1];
            int[] rConsumed = new int[1];
            NukkitNative.setV11OverridesForTest(false, false, false, false, false);
            CompoundTag jSlice = NBTIO.readSlice(padded, 17, wire.length + 11, order, net, jConsumed);
            NukkitNative.setV11OverridesForTest(false, false, true, false, false);
            CompoundTag rSlice = NBTIO.readSlice(padded, 17, wire.length + 11, order, net, rConsumed);
            assertEquals(wire.length, jConsumed[0]);
            assertEquals(jConsumed[0], rConsumed[0]);
            assertEquals(jSlice, rSlice);

            byte[] multiWire = NBTIO.write(List.of(rich, rich.copy().putInt("x", 1), rich.copy().putInt("x", 2)), order, net);
            List<CompoundTag> jAll = new ArrayList<>();
            List<CompoundTag> rAll = new ArrayList<>();
            NukkitNative.setV11OverridesForTest(false, false, false, false, false);
            NBTIO.readAll(multiWire, order, net, jAll::add);
            NukkitNative.setV11OverridesForTest(false, false, true, false, false);
            NBTIO.readAll(multiWire, order, net, rAll::add);
            assertEquals(jAll, rAll);
        }

        byte[] nonCanonNet = new byte[]{0x0A, 0x00, 0x03, 0x01, 'x', (byte) 0x80, (byte) 0x80, (byte) 0x80, (byte) 0x80, 0x10, 0x00};
        NukkitNative.setV11OverridesForTest(false, false, false, false, false);
        CompoundTag jNonCanon = NBTIO.read(nonCanonNet, ByteOrder.LITTLE_ENDIAN, true);
        NukkitNative.setV11OverridesForTest(false, false, true, false, false);
        CompoundTag rNonCanon = NBTIO.read(nonCanonNet, ByteOrder.LITTLE_ENDIAN, true);
        assertEquals(Integer.MIN_VALUE, jNonCanon.getInt("x"));
        assertEquals(jNonCanon.getInt("x"), rNonCanon.getInt("x"));

        java.io.ByteArrayOutputStream dupRaw = new java.io.ByteArrayOutputStream();
        dupRaw.write(0x0A); dupRaw.write(0x00); dupRaw.write(0x00);
        for (int k = 1; k <= 14; k++) {
            dupRaw.write(0x01); dupRaw.write(0x00); dupRaw.write(0x01); dupRaw.write('a'); dupRaw.write(k);
        }
        dupRaw.write(0x01); dupRaw.write(0x00); dupRaw.write(0x01); dupRaw.write('p'); dupRaw.write(99);
        dupRaw.write(0x00);
        byte[] dupBytes = dupRaw.toByteArray();
        NukkitNative.setV11OverridesForTest(false, false, false, false, false);
        CompoundTag jDup = NBTIO.read(dupBytes, ByteOrder.BIG_ENDIAN, false);
        NukkitNative.setV11OverridesForTest(false, false, true, false, false);
        CompoundTag rDup = NBTIO.read(dupBytes, ByteOrder.BIG_ENDIAN, false);
        assertArrayEquals(
                NBTIO.write(jDup, ByteOrder.BIG_ENDIAN, false),
                NBTIO.write(rDup, ByteOrder.BIG_ENDIAN, false),
                "Duplicate-key CompoundTag re-serialization order must match byte-for-byte");

        byte[] netBeBytes = NBTIO.write(rich, ByteOrder.BIG_ENDIAN, true);
        byte[] transcodedBe = NBTIO.transcode(netBeBytes, ByteOrder.BIG_ENDIAN, true, ByteOrder.BIG_ENDIAN, false, false);
        CompoundTag fromTranscodedBe = NBTIO.read(transcodedBe, ByteOrder.BIG_ENDIAN, false);
        assertEquals(399, fromTranscodedBe.getShort("CookTime"));
        assertEquals(rich, fromTranscodedBe);

        // 6. Audit Regression: Inbound batch-decoded PlayerAuthInputPacket preserves exact wire frame byte accounting!
        cn.nukkit.network.Network network = new cn.nukkit.network.Network(cn.nukkit.Server.getInstance());
        BinaryStream authBody = new BinaryStream();
        authBody.putLFloat(0.0f); authBody.putLFloat(90.0f);
        authBody.putLFloat(10.0f); authBody.putLFloat(64.0f); authBody.putLFloat(10.0f);
        authBody.putLFloat(0.0f); authBody.putLFloat(1.0f); authBody.putLFloat(90.0f);
        authBody.putUnsignedVarInt(0);
        authBody.putUnsignedVarInt(1); authBody.putUnsignedVarInt(0); authBody.putVarInt(2);
        authBody.putLFloat(0.0f); authBody.putLFloat(90.0f);
        authBody.putUnsignedVarLong(10L);
        authBody.putLFloat(0.0f); authBody.putLFloat(0.0f); authBody.putLFloat(0.0f);
        for (int b = 0; b < 5; b++) authBody.putBoolean(false);
        for (int f = 0; f < 7; f++) authBody.putLFloat(0.0f);
        BinaryStream framedAuth = new BinaryStream();
        framedAuth.putUnsignedVarInt(ProtocolInfo.PLAYER_AUTH_INPUT_PACKET & 0xFF);
        framedAuth.put(authBody.getBuffer());
        byte[] rawFrame = framedAuth.getBuffer();
        BinaryStream batch200 = new BinaryStream();
        for (int k = 0; k < 4; k++) batch200.putByteArray(rawFrame);
        byte[] compBatch = cn.nukkit.utils.SnappyCompression.compress(batch200.getBuffer());

        cn.nukkit.Player mockP = Mockito.mock(cn.nukkit.Player.class);
        mockP.protocol = GameVersion.V1_26_60.getProtocol();
        Mockito.when(mockP.getGameVersion()).thenReturn(GameVersion.V1_26_60);
        Mockito.when(mockP.getSkin()).thenReturn(new cn.nukkit.entity.data.Skin());

        NukkitNative.setOverridesForTest(true, true, true, true, true);
        NukkitNative.setInboundOverrideForTest(true);
        List<cn.nukkit.network.protocol.DataPacket> outPkts = new ArrayList<>();
        assertTrue(network.processBatchMeasured(compBatch, outPkts, CompressionProvider.SNAPPY, 11, mockP, false).success());
        assertEquals(4, outPkts.size());
        for (var pk : outPkts) {
            assertEquals(rawFrame.length, pk.inboundAccountingBytes(),
                    "Batch-decoded PlayerAuthInputPacket must preserve exact wire frame byte count for rate-limiter");
        }
    }

    private static void queueLightUpdate(java.util.Map<Long, java.util.Set<Integer>> queue,
                                         Level level, int x, int y, int z) {
        queue.computeIfAbsent(Level.chunkHash(x >> 4, z >> 4),
                key -> java.util.concurrent.ConcurrentHashMap.newKeySet())
                .add(Level.localBlockHash(x, y, z, level.getDimensionData()));
    }
}
