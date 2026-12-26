package cn.nukkit.blockentity;

import cn.nukkit.MockServer;
import cn.nukkit.block.Block;
import cn.nukkit.block.BlockID;
import cn.nukkit.item.Item;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.generic.serializer.NetworkChunkSerializer;
import cn.nukkit.level.generator.loot.TrailRuinsChest;
import cn.nukkit.math.Vector3;
import cn.nukkit.nbt.NBTIO;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.StringTag;
import cn.nukkit.nbt.tag.Tag;
import cn.nukkit.network.protocol.ProtocolInfo;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.nio.ByteOrder;
import java.util.Collections;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 刷子方块实体：Trail Ruins 生成路径写出的 NBT 下发到客户端时 type 必须是字符串。
 * <p>
 * Brushable block entity: the NBT written by the Trail Ruins generator must reach clients with a
 * string {@code type}.
 */
class BlockEntityBrushableBlockTest {

    @BeforeAll
    static void boot() {
        MockServer.init();
        BlockEntity.registerBlockEntity(BlockEntity.BRUSHABLE_BLOCK, BlockEntityBrushableBlock.class);
    }

    static Stream<Arguments> suspiciousBlocks() {
        return Stream.of(
                Arguments.of(BlockID.SUSPICIOUS_GRAVEL, "minecraft:suspicious_gravel", true),
                Arguments.of(BlockID.SUSPICIOUS_GRAVEL, "minecraft:suspicious_gravel", false),
                Arguments.of(BlockID.SUSPICIOUS_SAND, "minecraft:suspicious_sand", true),
                Arguments.of(BlockID.SUSPICIOUS_SAND, "minecraft:suspicious_sand", false));
    }

    @ParameterizedTest(name = "block={0}, type={1}, rare={2}")
    @MethodSource("suspiciousBlocks")
    void trailRuinsSpawnNbtReachesClientsWithStringType(int blockId, String expectedType, boolean rare) throws Exception {
        FullChunk chunk = mock(FullChunk.class);
        LevelProvider provider = mock(LevelProvider.class);
        Level level = mock(Level.class);
        when(chunk.getProvider()).thenReturn(provider);
        when(chunk.getX()).thenReturn(0);
        when(chunk.getZ()).thenReturn(0);
        when(provider.getLevel()).thenReturn(level);
        when(level.getChunkPlayers(anyInt(), anyInt())).thenReturn(Collections.emptyMap());
        when(level.getBlock(any(Vector3.class))).thenAnswer(invocation -> {
            Vector3 pos = invocation.getArgument(0);
            Block block = Block.get(blockId);
            block.x = pos.x;
            block.y = pos.y;
            block.z = pos.z;
            return block;
        });

        // PopulatorTrailRuins 由 BlockActorSpawnTask 交给方块实体的原始 NBT：没有 type 键
        // The original NBT handed to the block entity by PopulatorTrailRuins via BlockActorSpawnTask:
        // no type key
        CompoundTag generated = BlockEntity.getDefaultCompound(new Vector3(15, 40, 9), BlockEntity.BRUSHABLE_BLOCK)
                .putString("LootTable", TrailRuinsChest.lootTable(rare))
                .putCompound("item", NBTIO.putItemHelper(Item.get(Item.EMERALD)));
        assertFalse(generated.contains("type"));

        BlockEntity entity = BlockEntity.createBlockEntity(BlockEntity.BRUSHABLE_BLOCK, chunk, generated);
        BlockEntityBrushableBlock brushable = assertInstanceOf(BlockEntityBrushableBlock.class, entity);
        // 重开存档时必须严格按 LootTable 恢复 rare：稀有表不能降级，common 也不能被升级。
        // 这里断言客户端可解析的字面量，避免生成端与实体端同时改名时测试仍然通过
        // rare must be restored strictly from LootTable: rare must not downgrade and common must not
        // upgrade; assert the client-resolvable literal so a rename on both sides cannot stay green
        String expectedTable = rare
                ? "loot_tables/entities/trail_ruins_brushable_block_rare.json"
                : "loot_tables/entities/trail_ruins_brushable_block_common.json";
        assertEquals(rare, brushable.isRare());
        assertEquals(expectedTable, brushable.getLootTablePath());

        CompoundTag spawn = brushable.getSpawnCompound();
        Tag type = spawn.get("type");
        assertInstanceOf(StringTag.class, type, "BrushableBlock.type must be TAG_String, not TAG_List");
        assertEquals(expectedType, ((StringTag) type).data);
        assertEquals(expectedTable, spawn.getString("LootTable"));

        CompoundTag packet = NBTIO.read(brushable.createSpawnPacket().namedTag,
                ByteOrder.LITTLE_ENDIAN, true);
        Tag packetType = packet.get("type");
        assertInstanceOf(StringTag.class, packetType, "BlockEntityDataPacket BrushableBlock.type must be TAG_String");
        assertEquals(expectedType, ((StringTag) packetType).data);

        // 后加入的玩家走区块下发路径，必须看到同一个字符串 type
        // Late-joining players take the chunk-send path and must see the same string type
        CompoundTag wire = NBTIO.read(NetworkChunkSerializer.serializeBlockEntities(
                List.of(entity), ProtocolInfo.CURRENT_PROTOCOL), ByteOrder.LITTLE_ENDIAN, true);
        Tag wireType = wire.get("type");
        assertInstanceOf(StringTag.class, wireType, "wire BrushableBlock.type must be TAG_String");
        assertEquals(expectedType, ((StringTag) wireType).data);
        assertEquals(expectedTable, wire.getString("LootTable"));
    }
}
