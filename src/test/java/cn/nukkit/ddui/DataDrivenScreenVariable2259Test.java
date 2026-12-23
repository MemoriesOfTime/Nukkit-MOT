package cn.nukkit.ddui;

import cn.nukkit.GameVersion;
import cn.nukkit.ddui.element.DropdownElement;
import cn.nukkit.network.protocol.ClientboundDataStorePacket;
import cn.nukkit.network.protocol.ProtocolInfo;
import cn.nukkit.network.protocol.ServerboundDataStorePacket;
import cn.nukkit.network.protocol.regression.AbstractPacketRegressionTest;
import cn.nukkit.network.protocol.types.datastore.DataStoreChange;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class DataDrivenScreenVariable2259Test extends AbstractPacketRegressionTest {

    private static final int V2259 = ProtocolInfo.v1_26_70;

    @Test
    void customFormIsDefinedAsFlatPrimitiveVariables() {
        CustomForm form = new CustomForm("Title").label("Body");
        List<DataStoreChange> definitions = form.variableDefinitions(V2259, 7);

        Map<String, Object> values = new HashMap<>();
        for (DataStoreChange change : definitions) {
            assertNotNull(change.getVariableName());
            assertEquals(1, change.getUpdateCount());
            assertTrue(change.getNewValue() instanceof Boolean
                    || change.getNewValue() instanceof Number
                    || change.getNewValue() instanceof String);
            values.put(change.getVariableName(), change.getNewValue());
        }

        assertEquals("Title", values.get("minecraft.custom_form_data_7.title"));
        assertEquals(1L, values.get("minecraft.custom_form_data_7.layout.length"));
        assertEquals("Body", values.get("minecraft.custom_form_data_7.layout[0].text"));
        assertFalse(values.containsKey("minecraft.custom_form_data_7"));
        values.keySet().forEach(name -> assertFalse(name.contains(":") || name.contains("/")));
    }

    @Test
    void dropdownItemsAreFlattenedAsArrayShapedLeaves() {
        DropdownElement.Item item = DropdownElement.Item.builder().label("First").build();
        DropdownElement.Item second = DropdownElement.Item.builder().label("Second").build();
        CustomForm form = new CustomForm("Drop")
                .dropdown("Pick", List.of(item, second), new Observable<>(0L));
        List<DataStoreChange> definitions = form.variableDefinitions(V2259, 9);

        Map<String, Object> values = new HashMap<>();
        for (DataStoreChange change : definitions) {
            values.put(change.getVariableName(), change.getNewValue());
        }
        String prefix = "minecraft.custom_form_data_9.layout[0].items";

        assertEquals(2L, values.get(prefix + ".length"));
        assertEquals("First", values.get(prefix + "[0].label"));
        assertEquals("Second", values.get(prefix + "[1].label"));
        assertFalse(values.keySet().stream().anyMatch(n -> n.contains("__is_")));
    }

    @Test
    void clientbound2259LeafVariablesCrossDecodeAsChanges() {
        CustomForm form = new CustomForm("Cross");
        ClientboundDataStorePacket packet = new ClientboundDataStorePacket();
        packet.protocol = V2259;
        packet.gameVersion = GameVersion.V1_26_70;
        packet.setUpdates(List.copyOf(form.variableDefinitions(V2259, 11)));
        packet.encode();

        var decoded = crossDecode(packet, org.cloudburstmc.protocol.bedrock.packet.ClientboundDataStorePacket.class);
        assertFalse(decoded.getUpdates().isEmpty());
        var first = (org.cloudburstmc.protocol.bedrock.data.datastore.DataStoreChange) decoded.getUpdates().get(0);
        assertEquals("minecraft.custom_form_data_11.title", first.getDataStoreName());
        assertEquals("Cross", first.getNewValue());
        assertEquals(1, first.getUpdateCount());
    }

    @Test
    void countersAdvanceBeyondClientWrites() {
        CustomForm form = new CustomForm("Counter");
        form.variableDefinitions(V2259, 12);
        String name = "minecraft.custom_form_data_12.title";

        form.recordClientUpdateCount(name, 5);
        assertEquals(6, form.nextUpdateCount(name));
        assertEquals(7, form.nextUpdateCount(name));
    }

    @Test
    void serverbound2259DecodesQualifiedVariableFromIndependentBytes() throws Exception {
        String name = "minecraft.custom_form_data_42.layout[0].value";
        byte[] nameBytes = name.getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        writeUvarint(out, nameBytes.length);
        out.write(nameBytes);
        out.write(0); // double variant tag
        out.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putDouble(1.5d).array());
        out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(9).array());

        ServerboundDataStorePacket packet = new ServerboundDataStorePacket();
        packet.protocol = V2259;
        packet.gameVersion = GameVersion.V1_26_70;
        packet.setBuffer(out.toByteArray());
        packet.decode();

        assertEquals("minecraft", packet.getUpdate().getDataStoreName());
        assertEquals("custom_form_data_42", packet.getUpdate().getProperty());
        assertEquals("layout[0].value", packet.getUpdate().getPath());
        assertEquals(1.5d, (Double) packet.getUpdate().getData(), 0.00001d);
        assertEquals(9, packet.getUpdate().getPropertyUpdateCount());
        assertEquals(packet.getBuffer().length, packet.getOffset());
    }

    private static void writeUvarint(ByteArrayOutputStream out, int value) {
        int remaining = value;
        while ((remaining & ~0x7F) != 0) {
            out.write((remaining & 0x7F) | 0x80);
            remaining >>>= 7;
        }
        out.write(remaining);
    }
}
