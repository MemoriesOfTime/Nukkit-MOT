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

    @Test
    void testDefaultOptInDisabledAndAbiHandshake() {
        if (!Boolean.getBoolean("nukkit.native")) {
            assertFalse(NukkitNative.isZlibEnabled(), "Native modules must be opt-in and off by default");
            assertFalse(NukkitNative.isChunkEnabled());
            assertFalse(NukkitNative.isSimEnabled());
            assertFalse(NukkitNative.isTerrainEnabled());
            assertFalse(NukkitNative.isNbtEnabled());
            assertFalse(NukkitNative.isVoxelEnabled());
        } else if (NukkitNative.isAvailable()) {
            assertTrue(NukkitNative.isZlibEnabled());
            assertTrue(NukkitNative.isChunkEnabled());
            assertTrue(NukkitNative.isSimEnabled());
            assertTrue(NukkitNative.isTerrainEnabled());
            assertTrue(NukkitNative.isNbtEnabled());
            assertTrue(NukkitNative.isVoxelEnabled());
        }
        assertFalse(NukkitNative.isWorldgenEnabled());
        assertFalse(NukkitNative.isNetworkEnabled());
        assertFalse(NukkitNative.isAntiXray3dEnabled());

        Assumptions.assumeTrue(NukkitNative.isAvailable(), "Native library not built/loaded on this JDK");
        NukkitNativeBackend backend = NukkitNative.backend();
        assertNotNull(backend);
        assertEquals(11, NukkitNativeBackend.EXPECTED_ABI_VERSION);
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
        Assumptions.assumeTrue(NukkitNative.isAvailable());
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
        Assumptions.assumeTrue(NukkitNative.isAvailable());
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
        Assumptions.assumeTrue(NukkitNative.isAvailable());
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
        Assumptions.assumeTrue(NukkitNative.isAvailable());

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
        Assumptions.assumeTrue(NukkitNative.isAvailable());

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
}
