package cn.nukkit.network;

import io.netty.channel.embedded.EmbeddedChannel;
import org.cloudburstmc.netty.channel.raknet.packet.RakDatagramPacket;
import org.cloudburstmc.netty.handler.codec.raknet.common.RakSessionCodec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class RakNetRetransmissionTimeoutTest {

    @ParameterizedTest
    @CsvSource({"0,45,45", "140,45,310", "140,800,800", "5000,120,2000", "200,0,0"})
    void onlyExtendsPrematureReliableDeadlines(long ping, int timeout, int expected) {
        var session = mock(RakSessionCodec.class);
        when(session.getPing()).thenReturn(ping);
        var channel = new EmbeddedChannel(new RakNetInterface.RetransmissionTimeout(session));
        try {
            var datagram = RakDatagramPacket.newInstance();
            datagram.setSendTime(10_000);
            datagram.setNextSend(timeout == 0 ? 0 : 10_000 + timeout);
            assertTrue(channel.writeOutbound(datagram));
            assertSame(datagram, channel.outboundMessages().peek());
            assertEquals(expected == 0 ? 0 : 10_000 + expected, datagram.getNextSend());
        } finally {
            channel.finishAndReleaseAll();
        }
    }

    @Test
    void retransmissionUsesTheNewPingEvenWithoutReliableAcknowledgements() {
        var session = mock(RakSessionCodec.class);
        when(session.getPing()).thenReturn(2L, 136L);
        var channel = new EmbeddedChannel(new RakNetInterface.RetransmissionTimeout(session));
        try {
            var datagram = RakDatagramPacket.newInstance();
            datagram.setSendTime(1000);
            datagram.setNextSend(1040);
            assertTrue(channel.writeOutbound(datagram));
            assertEquals(1040, datagram.getNextSend());
            datagram.setSendTime(1040);
            datagram.setNextSend(1080);
            assertTrue(channel.writeOutbound(datagram.retain()));
            assertEquals(1342, datagram.getNextSend());
        } finally {
            channel.finishAndReleaseAll();
        }
    }
}
