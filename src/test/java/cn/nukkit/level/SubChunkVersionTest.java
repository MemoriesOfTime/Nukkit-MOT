package cn.nukkit.level;

import cn.nukkit.GameVersion;
import cn.nukkit.MockServer;
import cn.nukkit.block.BlockID;
import cn.nukkit.level.format.anvil.Chunk;
import cn.nukkit.level.format.generic.serializer.NetworkChunkSerializer;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunkSection;
import cn.nukkit.network.protocol.ProtocolInfo;
import cn.nukkit.utils.BinaryStream;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 1.19.80+ 的 SubChunk 网络格式为 version 9（version + layers + 有符号 section Y）。
 * 此前对所有版本都写 version 8（无 Y 字节），导致 1.19.80+（含 1.26.40）客户端解析 chunk 失败断开。
 * <p>
 * SubChunk wire format for v1.19.80+ is version 9 (version + layers + signed section Y).
 * The old code wrote version 8 for every version (no Y byte), making 1.19.80+ (incl. 1.26.40)
 * clients fail to parse chunks and disconnect.
 */
class SubChunkVersionTest {

    @BeforeAll
    static void init() {
        MockServer.init();
    }

    @Test
    void subChunkV9LayoutForV1_19_80Plus() {
        LevelDBChunkSection section = new LevelDBChunkSection(3, null, true);

        BinaryStream stream = new BinaryStream();
        section.writeTo(GameVersion.byProtocol(ProtocolInfo.v1_26_40, false), stream, false);
        byte[] buf = stream.getBuffer();

        assertEquals(9, buf[0] & 0xFF, "v2168 sub-chunk must use version 9");
        assertEquals(3, (byte) buf[2], "v2168 sub-chunk must carry the signed section-Y byte");
    }

    @Test
    void subChunkV8LayoutForV1_18() {
        LevelDBChunkSection section = new LevelDBChunkSection(3, null, true);

        BinaryStream stream = new BinaryStream();
        section.writeTo(GameVersion.byProtocol(ProtocolInfo.v1_18_30, false), stream, false);
        byte[] buf = stream.getBuffer();

        assertEquals(8, buf[0] & 0xFF, "1.18 sub-chunk must stay version 8");
    }

    @Test
    void anvilSubChunkV9LayoutForV1_19_80Plus() {
        var section = new cn.nukkit.level.format.anvil.ChunkSection(3);

        BinaryStream stream = new BinaryStream();
        section.writeTo(GameVersion.byProtocol(ProtocolInfo.v1_26_40, false), stream, false);
        byte[] buf = stream.getBuffer();

        assertEquals(9, buf[0] & 0xFF, "anvil sub-chunk must use version 9 on 1.19.80+");
        assertEquals(3, (byte) buf[2], "anvil sub-chunk must carry the signed section-Y byte");
    }

    @Test
    void anvilSubChunkV8LayoutForV1_18() {
        var section = new cn.nukkit.level.format.anvil.ChunkSection(3);

        BinaryStream stream = new BinaryStream();
        section.writeTo(GameVersion.byProtocol(ProtocolInfo.v1_18_30, false), stream, false);
        byte[] buf = stream.getBuffer();

        assertEquals(8, buf[0] & 0xFF, "anvil sub-chunk must stay version 8 below 1.19.80");
    }

    @Test
    void emptySubChunkV9LayoutForV1_19_80Plus() {
        var section = new cn.nukkit.level.format.generic.EmptyChunkSection(3);

        BinaryStream stream = new BinaryStream();
        section.writeTo(GameVersion.byProtocol(ProtocolInfo.v1_26_40, false), stream, false);
        byte[] buf = stream.getBuffer();

        assertEquals(3, buf.length, "empty v9 sub-chunk is version + layers + section-Y");
        assertEquals(9, buf[0] & 0xFF, "empty sub-chunk must use version 9 on 1.19.80+");
        assertEquals(0, buf[1] & 0xFF, "empty sub-chunk must declare 0 layers");
        assertEquals(3, (byte) buf[2], "empty sub-chunk must carry the signed section-Y byte");
    }

    @Test
    void emptySubChunkV8LayoutMatchesRealEmptySection() {
        // v8（1.13 ~ 1.19.70）空段必须是合法调色板编码且语义为全空气：
        // 2 层（与 fresh section 一致）、V2 runtime 头、words 全零、palette 仅一条空气
        // v8 empty sub-chunk must be a valid all-air palette encoding: 2 layers (matching
        // fresh sections), V2 runtime header, all-zero words, single air palette entry
        var sharedEmpty = new cn.nukkit.level.format.generic.EmptyChunkSection(3);

        for (int protocol : new int[]{ProtocolInfo.v1_13_0, ProtocolInfo.v1_16_0, ProtocolInfo.v1_18_30}) {
            GameVersion version = GameVersion.byProtocol(protocol, false);
            BinaryStream actual = new BinaryStream();
            sharedEmpty.writeTo(version, actual, false);

            BinaryStream expected = new BinaryStream();
            expected.putByte((byte) 8);
            expected.putByte((byte) 2);
            for (int layer = 0; layer < 2; layer++) {
                expected.putByte((byte) 5); // V2 + runtime palette header
                for (int i = 0; i < 256; i++) {
                    expected.putLInt(0);
                }
                expected.putVarInt(1); // palette size
                expected.putVarInt(cn.nukkit.level.GlobalBlockPalette.getOrCreateRuntimeId(version, cn.nukkit.block.Block.AIR, 0));
            }

            assertArrayEquals(expected.getBuffer(), actual.getBuffer(),
                    "empty v8 sub-chunk encoding mismatch on protocol " + protocol);
        }
    }

    @Test
    void emptyLegacySectionDoesNotShiftTheFollowingSection() {
        Chunk chunk = Chunk.getEmptyChunk(0, 0);
        chunk.setBlock(0, 16, 0, BlockID.STONE, 0);
        var versions = new ObjectOpenHashSet<>(List.of(GameVersion.V1_2_0, GameVersion.V1_2_10));
        var encoded = new ObjectOpenHashSet<GameVersion>();
        NetworkChunkSerializer.serialize(versions, chunk, result -> {
            encoded.add(result.getGameVersion());
            byte[] payload = result.getStream().getBuffer();
            assertEquals(2, payload[0]);
            assertEquals(0, payload[1]);
            int nextSection = 2 + 4096 + 2048;
            assertEquals(0, payload[nextSection]);
            assertEquals(BlockID.STONE, payload[nextSection + 1]);
        }, false, DimensionEnum.OVERWORLD.getDimensionData());
        assertEquals(versions, encoded);
    }

    @Test
    void levelDbSubChunkFormatBytesFollowThe123And14Boundaries() {
        LevelDBChunkSection section = new LevelDBChunkSection(3, null, true);

        BinaryStream v123 = new BinaryStream();
        section.writeTo(GameVersion.byProtocol(ProtocolInfo.v1_2_13, false), v123, false);
        assertEquals(1, v123.getBuffer()[0] & 0xFF, "1.2.13 sub-chunk must be format 1");

        BinaryStream v14 = new BinaryStream();
        section.writeTo(GameVersion.byProtocol(ProtocolInfo.v1_4_0, false), v14, false);
        assertEquals(8, v14.getBuffer()[0] & 0xFF, "1.4.0 sub-chunk must be format 8");
    }

    @Test
    void emptySubChunkFormatBytesFollowThe123And14Boundaries() {
        var section = new cn.nukkit.level.format.generic.EmptyChunkSection(3);

        BinaryStream v123 = new BinaryStream();
        section.writeTo(GameVersion.byProtocol(ProtocolInfo.v1_2_13, false), v123, false);
        assertEquals(1, v123.getBuffer()[0] & 0xFF, "empty 1.2.13 sub-chunk must be format 1");

        BinaryStream v14 = new BinaryStream();
        section.writeTo(GameVersion.byProtocol(ProtocolInfo.v1_4_0, false), v14, false);
        assertEquals(8, v14.getBuffer()[0] & 0xFF, "empty 1.4.0 sub-chunk must be format 8");
    }

    @Test
    void campfireMetadataFallsBackToDefaultOnlyOn110() {
        for (int meta = 0; meta < 8; meta++) {
            assertEquals(3091,
                    GlobalBlockPalette.getOrCreateRuntimeId(GameVersion.V1_10_0, BlockID.CAMPFIRE_BLOCK, meta),
                    "1.10 campfire meta " + meta);
            assertEquals(3091,
                    GlobalBlockPalette.getOrCreateRuntimeId(GameVersion.V1_10_0,
                            (BlockID.CAMPFIRE_BLOCK << 4) | meta),
                    "1.10 campfire full id " + meta);
        }

        assertEquals(3121,
                GlobalBlockPalette.getOrCreateRuntimeId(GameVersion.V1_11_0, BlockID.CAMPFIRE_BLOCK, 3),
                "1.11 campfire must keep its direction state");
    }
}
