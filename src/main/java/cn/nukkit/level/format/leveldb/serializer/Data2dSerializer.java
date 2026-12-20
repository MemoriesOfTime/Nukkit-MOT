package cn.nukkit.level.format.leveldb.serializer;

import cn.nukkit.level.format.leveldb.LevelDBKey;
import cn.nukkit.level.format.leveldb.structure.ChunkBuilder;
import cn.nukkit.level.format.leveldb.structure.LevelDBChunk;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import org.iq80.leveldb.DB;
import org.iq80.leveldb.WriteBatch;

public class Data2dSerializer {

    public static void serialize(WriteBatch db, LevelDBChunk chunk) {
        // Write height map and biomes.
        byte[] data2d = new byte[768];
        ByteBuf buffer = Unpooled.wrappedBuffer(data2d);
        buffer.writerIndex(0);
        short[] heightMap = chunk.getHeightMapArray();
        byte[] biomes = chunk.getBiomeIdArray();
        for (int height : heightMap) {
            buffer.writeShortLE(height);
        }
        buffer.writeBytes(biomes);

        int dimension = chunk.getProvider().getLevel().getDimension();
        db.put(LevelDBKey.DATA_2D.getKey(chunk.getX(), chunk.getZ(), dimension), data2d);
        // 加载时优先读取三维数据，旧记录会覆盖插件写入的二维列。
        db.delete(LevelDBKey.DATA_3D.getKey(chunk.getX(), chunk.getZ(), dimension));
    }

    public static void deserialize(DB dB, ChunkBuilder chunkBuilder) {
        byte[] data2d = dB.get(LevelDBKey.DATA_2D.getKey(chunkBuilder.getChunkX(), chunkBuilder.getChunkZ(), chunkBuilder.getDimensionData().getDimensionId()));
        int[] heightMap = new int[256];
        byte[] biomes = new byte[256];

        if (data2d != null) {
            ByteBuf byteBuf = Unpooled.wrappedBuffer(data2d);
            for (int i = 0; i < 256; ++i) {
                heightMap[i] = byteBuf.readUnsignedShortLE();
            }
            byteBuf.readBytes(biomes);
        }

        chunkBuilder.heightMap(heightMap);
        chunkBuilder.biome2d(biomes);
    }
}
