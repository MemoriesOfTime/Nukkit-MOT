package cn.nukkit.network.protocol.v113;

import cn.nukkit.utils.BinaryStream;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 1.1 命令包里 clientId 是 uvarint64（旧 Nukkit 读有符号 varLong 且从未使用该字段）。
 * 曾误读成 varInt，超过 32 位抛 "VarLong too big"，整个 batch 解不出来。
 * <p>
 * In the 1.1 command packet clientId is a uvarint64 (old Nukkit read a signed varLong but never
 * used it). Decoded as a varInt, values above 32 bits threw "VarLong too big" and broke the batch.
 */
class CommandStepPacket_v113Test {

    @Test
    void decodesClientIdAsUnsignedVarLong() {
        long clientId = 0x1234567890ABCDEFL;
        BinaryStream payload = new BinaryStream();
        payload.putString("gamemode");
        payload.putString("default");
        payload.putUnsignedVarInt(0);
        payload.putUnsignedVarInt(0);
        payload.putBoolean(true);
        payload.putUnsignedVarLong(clientId);
        payload.putString("{\"mode\":\"creative\"}");
        payload.putString("");
        payload.put(new byte[3]); // command origin data 尾巴

        CommandStepPacket_v113 packet = new CommandStepPacket_v113();
        packet.setBuffer(payload.getBuffer());
        packet.decode();

        assertEquals("gamemode", packet.command);
        assertEquals("default", packet.overload);
        assertTrue(packet.done);
        assertEquals(clientId, packet.clientId);
        assertEquals("creative", packet.args.get("mode").getAsString());
        assertEquals("", packet.outputJson);
    }
}
