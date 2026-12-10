package cn.nukkit.network;

import cn.nukkit.MockServer;
import cn.nukkit.Server;
import cn.nukkit.event.player.PlayerCreationEvent;
import cn.nukkit.lang.BaseLang;
import cn.nukkit.network.session.NetherNetPlayerSession;
import cn.nukkit.utils.serverconfig.category.NetherNetSettings;
import io.netty.bootstrap.Bootstrap;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.PooledByteBufAllocator;
import io.netty.channel.*;
import io.netty.channel.nio.NioIoHandler;
import io.netty.channel.socket.nio.NioDatagramChannel;
import org.cloudburstmc.netty.channel.nethernet.AddressSource;
import org.cloudburstmc.netty.channel.nethernet.NetherNetChildChannel;
import org.cloudburstmc.netty.channel.nethernet.SourcedAddress;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.io.InputStream;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 回归测试：Network.sendPacket 把同一个 ByteBuf 依次交给所有 AdvancedSourceInterface，
 * RakNet 的 pipeline 写入是唯一一次引用消耗；NetherNet 无写方，不得再 release，
 * 否则默认配置下的查询应答会双重释放（IllegalReferenceCountException 且应答丢失）。
 * <p>
 * Regression: Network.sendPacket fans one buffer out to every interface; RakNet's
 * pipeline write is its only refcount consumer, so this no-writer interface must not
 * release, or the query reply gets double-freed under default settings.
 */
class NetherNetInterfaceTest {

    /** 与中继内部端口同一族别的回环地址（preferIPv6Addresses 下是 ::1）。 Loopback of the relay's family (::1 under preferIPv6Addresses). */
    private static final InetAddress LOOPBACK = InetAddress.getLoopbackAddress();

    @TempDir
    Path tempDir;

    private NetherNetInterface netherNet;

    @BeforeEach
    void setUp() {
        Server server = MockServer.get();
        lenient().when(server.getIp()).thenReturn("127.0.0.1");
        lenient().when(server.getPort()).thenReturn(0);
        lenient().when(server.getDataPath()).thenReturn(tempDir.toString());
        lenient().when(server.getMotd()).thenReturn("NetherNetInterfaceTest");
        // 构造器渲染本地化启动日志与媒体端口描述，统一在 setUp 提供语言
        // The constructor renders localized startup logs and media description, so setUp provides the language
        lenient().when(server.getLanguage()).thenReturn(new BaseLang("eng"));

        this.netherNet = new NetherNetInterface(server, new NetherNetSettings());
    }

    @AfterEach
    void tearDown() {
        if (this.netherNet != null) {
            this.netherNet.shutdown();
        }
        MockServer.reset();
    }

    @Test
    @Timeout(30)
    void sendRawPacketLeavesTheSharedBufferUnconsumed() {
        ByteBuf payload = PooledByteBufAllocator.DEFAULT.ioBuffer(8);
        payload.writeLong(0L);
        try {
            this.netherNet.sendRawPacket(new InetSocketAddress("127.0.0.1", 1), payload);
            assertEquals(1, payload.refCnt(),
                    "sendRawPacket must not consume the buffer: Network.sendPacket hands it to every interface and RakNet's write is the single owner");
        } finally {
            payload.release();
        }
    }

    @Test
    void handshakeBudgetFollowsTheLoginTimeout() {
        assertEquals(25, NetherNetInterface.handshakeTimeoutSeconds(25_000), "default login timeout maps to the same handshake budget");
        assertEquals(60, NetherNetInterface.handshakeTimeoutSeconds(60_000), "raising the login timeout extends the handshake budget");
        assertEquals(1, NetherNetInterface.handshakeTimeoutSeconds(1), "sub-second values clamp to one second");
        assertEquals(30, NetherNetInterface.handshakeTimeoutSeconds(0), "a disabled login timeout falls back so abandoned handshakes are reaped");
        assertEquals(30, NetherNetInterface.handshakeTimeoutSeconds(-1));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void blockedIceAddressIsRejectedBeforePlayerCreation(boolean blockedWhileQueued) {
        InetSocketAddress signaling = new InetSocketAddress("203.0.113.10", 41000);
        InetSocketAddress media = new InetSocketAddress("203.0.113.11", 52000);
        NetherNetPlayerSession session = activeSession(this.netherNet, signaling, media);
        if (!blockedWhileQueued) {
            this.netherNet.blockAddress(media.getAddress(), 60);
        }

        this.netherNet.queueSessionForPlayerCreation(session);
        if (blockedWhileQueued) {
            this.netherNet.blockAddress(media.getAddress(), 60);
        }
        this.netherNet.process();

        assertSessionRejected(this.netherNet, session, media);
    }

    @Test
    void unblockedIceAddressCanCreatePlayer() {
        InetSocketAddress signaling = new InetSocketAddress("203.0.113.10", 41000);
        InetSocketAddress media = new InetSocketAddress("203.0.113.11", 52000);
        NetherNetPlayerSession session = activeSession(this.netherNet, signaling, media);
        this.netherNet.blockAddress(media.getAddress(), 60);
        this.netherNet.unblockAddress(media.getAddress());

        this.netherNet.queueSessionForPlayerCreation(session);
        this.netherNet.process();

        assertSessionCreated(this.netherNet, session, media);
    }

    @Test
    @Timeout(30)
    void expiredIceAddressBanDoesNotRejectPlayer() throws InterruptedException {
        InetSocketAddress signaling = new InetSocketAddress("203.0.113.10", 41000);
        InetSocketAddress media = new InetSocketAddress("203.0.113.11", 52000);
        NetherNetPlayerSession session = activeSession(this.netherNet, signaling, media);
        this.netherNet.blockAddress(media.getAddress(), 1);
        this.netherNet.queueSessionForPlayerCreation(session);
        Thread.sleep(1100);

        this.netherNet.process();

        assertSessionCreated(this.netherNet, session, media);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @Timeout(30)
    void sharedPortChecksSignalingAddressInsteadOfRelayLeg(boolean signalingBlocked) throws Exception {
        Server server = MockServer.get();
        int port = freeTcpPort();
        when(server.getPort()).thenReturn(port);
        when(server.getPropertyString(eq("server-udp-ports"), anyString())).thenReturn(String.valueOf(port));
        InetSocketAddress signaling = new InetSocketAddress("203.0.113.10", 41000);
        InetSocketAddress leg = new InetSocketAddress("127.0.0.1", 52000);

        try (RakNetStandIn rakNet = new RakNetStandIn()) {
            NetherNetInterface shared = new NetherNetInterface(server, new NetherNetSettings(), rakNet.rakNet);
            try {
                NetherNetPlayerSession session = activeSession(shared, signaling, leg);
                shared.blockAddress(signalingBlocked ? signaling.getAddress() : leg.getAddress(), 60);
                shared.queueSessionForPlayerCreation(session);
                shared.process();

                if (signalingBlocked) {
                    assertSessionRejected(shared, session, signaling);
                } else {
                    assertSessionCreated(shared, session, signaling);
                }
                assertNull(shared.getSession(leg), "a relay leg must never be the player's address");
            } finally {
                shared.shutdown();
            }
        }
    }

    private static void assertSessionRejected(NetherNetInterface transport, NetherNetPlayerSession session,
                                              InetSocketAddress address) {
        assertAll(
                () -> verify(MockServer.get().getPluginManager(), never()).callEvent(isA(PlayerCreationEvent.class)),
                () -> verify(MockServer.get(), never()).addPlayer(any(), any()),
                () -> assertNull(session.getPlayer(), "a blocked address must not create a Player"),
                () -> assertNull(transport.getSession(address), "a blocked session must not enter the active map"),
                () -> assertNotNull(session.getDisconnectReason(), "a blocked session must disconnect"));
    }

    private static void assertSessionCreated(NetherNetInterface transport, NetherNetPlayerSession session,
                                             InetSocketAddress address) {
        assertNotNull(session.getPlayer(), "an allowed address must create a Player");
        assertSame(session, transport.getSession(address));
        assertEquals(address, session.getPlayer().getRawSocketAddress());
        assertNull(session.getDisconnectReason());
        verify(MockServer.get()).addPlayer(address, session.getPlayer());
    }

    private static NetherNetPlayerSession activeSession(NetherNetInterface transport, InetSocketAddress signaling,
                                                        InetSocketAddress media) {
        NetherNetChildChannel channel = mock(NetherNetChildChannel.class);
        when(channel.signaledAddress()).thenReturn(new SourcedAddress(signaling, AddressSource.SIGNALING, null));
        when(channel.mediaAddress()).thenReturn(new SourcedAddress(media, AddressSource.ICE, null));
        when(channel.remoteAddress()).thenReturn(media);
        when(channel.isOpen()).thenReturn(true);
        when(channel.isActive()).thenReturn(true);
        when(channel.eventLoop()).thenReturn(mock(EventLoop.class));
        when(channel.closeFuture()).thenReturn(mock(ChannelFuture.class));
        return new NetherNetPlayerSession(transport, channel);
    }

    @Test
    void sharedPortTakesThePlayerAddressFromTheRelayLeg() {
        NetherNetChildChannel channel = mock(NetherNetChildChannel.class);
        InetSocketAddress client = new InetSocketAddress("203.0.113.10", 51234);
        InetSocketAddress signaling = new InetSocketAddress("203.0.113.10", 41000);
        InetSocketAddress leg = new InetSocketAddress("127.0.0.1", 52000);
        when(channel.mediaAddress()).thenReturn(new SourcedAddress(leg, AddressSource.ICE, null));
        when(channel.signaledAddress()).thenReturn(new SourcedAddress(signaling, AddressSource.SIGNALING, null));
        when(channel.remoteAddress()).thenReturn(leg);
        NetherNetMediaRelay relay = mock(NetherNetMediaRelay.class);
        when(relay.clientFor(leg)).thenReturn(client);

        assertEquals(client, NetherNetInterface.playerAddress(channel, relay),
                "the relay knows the client's real UDP address; the signaling one carries a TCP port and means nothing");
    }

    @Test
    void sharedPortFallsBackToSignalingWhileNoLegCanBeResolved() {
        NetherNetChildChannel channel = mock(NetherNetChildChannel.class);
        InetSocketAddress signaling = new InetSocketAddress("203.0.113.10", 41000);
        InetSocketAddress leg = new InetSocketAddress("127.0.0.1", 52000);
        when(channel.mediaAddress()).thenReturn(new SourcedAddress(leg, AddressSource.ICE, null));
        when(channel.signaledAddress()).thenReturn(new SourcedAddress(signaling, AddressSource.SIGNALING, null));
        when(channel.remoteAddress()).thenReturn(leg);

        assertEquals(signaling, NetherNetInterface.playerAddress(channel, mock(NetherNetMediaRelay.class)),
                "a reaped leg leaves the signaling source as the fallback");
    }

    @Test
    void sharedPortResolvesNothingBeforeTheSelectedPairIsAdopted() {
        NetherNetChildChannel channel = mock(NetherNetChildChannel.class);
        InetSocketAddress signaling = new InetSocketAddress("203.0.113.10", 41000);
        InetSocketAddress media = new InetSocketAddress("203.0.113.11", 52000);
        when(channel.mediaAddress()).thenReturn(
                new SourcedAddress(new InetSocketAddress(0), AddressSource.UNKNOWN, null));
        when(channel.signaledAddress()).thenReturn(new SourcedAddress(signaling, AddressSource.SIGNALING, null));
        when(channel.remoteAddress()).thenReturn(media);
        NetherNetMediaRelay relay = mock(NetherNetMediaRelay.class);

        assertEquals(signaling, NetherNetInterface.playerAddress(channel, relay),
                "with no selected pair yet there is no leg to resolve");
        verify(relay, never()).clientFor(any());
    }

    @Test
    void dedicatedPortTakesTheSelectedPair() {
        NetherNetChildChannel channel = mock(NetherNetChildChannel.class);
        InetSocketAddress signaling = new InetSocketAddress("203.0.113.10", 41000);
        InetSocketAddress media = new InetSocketAddress("203.0.113.10", 51234);
        when(channel.signaledAddress()).thenReturn(new SourcedAddress(signaling, AddressSource.SIGNALING, null));
        when(channel.remoteAddress()).thenReturn(media);

        assertEquals(media, NetherNetInterface.playerAddress(channel, null),
                "a dedicated media port reports the selected pair");
    }

    @Test
    void sharedPortFallsBackToTheMediaAddressWhenSignalingNamesNothing() {
        NetherNetChildChannel channel = mock(NetherNetChildChannel.class);
        InetSocketAddress leg = new InetSocketAddress("127.0.0.1", 52000);
        when(channel.signaledAddress()).thenReturn(
                new SourcedAddress(new InetSocketAddress(0), AddressSource.UNKNOWN, null));
        when(channel.remoteAddress()).thenReturn(leg);

        assertEquals(leg, NetherNetInterface.playerAddress(channel, mock(NetherNetMediaRelay.class)));
    }

    @Test
    void resolvedIpv6FollowsTheMediaBinding() throws Exception {
        InetAddress wildcard = InetAddress.getByName("0.0.0.0");
        InetAddress ipv4 = InetAddress.getByName("192.168.1.5");
        InetAddress ipv6 = InetAddress.getByName("2606:4700:4700::1111");

        assertTrue(NetherNetInterface.includeResolvedIpv6(false, true, wildcard));
        assertTrue(NetherNetInterface.includeResolvedIpv6(false, false, null),
                "automatic media ports gather on every interface");
        assertTrue(NetherNetInterface.includeResolvedIpv6(false, false, wildcard),
                "direct ICE is independent of the RakNet IPv6 listener");
        assertTrue(NetherNetInterface.includeResolvedIpv6(false, false, ipv6));
        assertFalse(NetherNetInterface.includeResolvedIpv6(false, true, ipv4),
                "an IPv4-bound direct socket cannot receive IPv6 media");
        assertTrue(NetherNetInterface.includeResolvedIpv6(true, true, ipv4));
        assertFalse(NetherNetInterface.includeResolvedIpv6(true, false, wildcard),
                "shared mode needs the RakNet IPv6 listener");
    }

    @Test
    void mediaUnreachableRequiresAttemptsFloorAndZeroIce() {
        assertTrue(NetherNetInterface.mediaUnreachable(snapshot(10, 0)),
                "attempts at the floor with zero ICE successes is the unreachable signature");
        assertFalse(NetherNetInterface.mediaUnreachable(snapshot(4, 0)),
                "few attempts may just be an idle server, not a fault");
        assertFalse(NetherNetInterface.mediaUnreachable(snapshot(10, 1)),
                "a single ICE success rules out the unreachable signature");
    }

    private static NetherNetTransportStats.TransportSnapshot snapshot(long peerConnecting, long iceConnected) {
        return new NetherNetTransportStats.TransportSnapshot(0, peerConnecting, iceConnected, 0, 0, 0, 0, 0, 0);
    }

    @Test
    @Timeout(30)
    void transportStatsAreWiredAndRenderLocalized() {
        Server server = MockServer.get();

        assertNotNull(this.netherNet.getTransportStats(), "the metrics instance is wired through the bootstrap");

        assertEquals(4, this.netherNet.buildStatusLines(10, true).size(), "full mode renders all four lines");
        var simple = this.netherNet.buildStatusLines(10, false);
        assertEquals(2, simple.size(), "simple mode renders two lines");
        assertTrue(simple.get(0).contains("NetherNet"), "the summary line renders through lang.ini, got: " + simple.get(0));
        assertTrue(simple.get(1).contains("ICE"), "the funnel line names ICE, got: " + simple.get(1));
    }

    @Test
    void netherNetMessagesExistInEveryBundledLanguage() throws IOException {
        // 与 nukkit.palette.* 同一约定：六语言全量键覆盖 + placeholder 集合一致，缺失键会静默回退英文
        // Same convention as nukkit.palette.*: full key parity across the six bundled languages
        // with matching placeholder sets; a missing key silently falls back to English.
        Map<String, String> eng = loadLangKeys("eng");
        Map<String, String> keys = new HashMap<>();
        eng.forEach((key, value) -> {
            if (key.startsWith("nukkit.nethernet.")) {
                keys.put(key, value);
            }
        });
        assertFalse(keys.isEmpty(), "eng must define nukkit.nethernet.* keys");
        assertTrue(keys.containsKey("nukkit.nethernet.disabled.hint"),
                "the 1.26.60+ RakNet-removal startup hint must stay translated");

        for (String folder : new String[]{"chs", "deu", "jpn", "rus", "vie"}) {
            Map<String, String> lang = loadLangKeys(folder);
            for (Map.Entry<String, String> entry : keys.entrySet()) {
                String translated = lang.get(entry.getKey());
                assertNotNull(translated, folder + " lacks " + entry.getKey());
                assertEquals(placeholders(entry.getValue()), placeholders(translated),
                        folder + "/" + entry.getKey() + " placeholder set differs from eng");
            }
        }
    }

    private static Map<String, String> loadLangKeys(String folder) throws IOException {
        try (InputStream in = NetherNetInterfaceTest.class.getClassLoader()
                .getResourceAsStream("lang/" + folder + "/lang.ini")) {
            assertNotNull(in, folder + "/lang.ini missing from classpath");
            Map<String, String> map = new HashMap<>();
            for (String line : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\n")) {
                line = line.trim();
                if (line.isEmpty() || line.charAt(0) == '#') {
                    continue;
                }
                String[] split = line.split("=", 2);
                if (split.length == 2) {
                    map.put(split[0].trim(), split[1]);
                }
            }
            return map;
        }
    }

    private static List<String> placeholders(String text) {
        // 文本中的占位符顺序随语序合法变化，比较时按集合处理 / placeholder order may shift with
        // the language's word order, so compare as a set
        List<String> found = new ArrayList<>();
        Matcher matcher = Pattern.compile("\\{%\\d+}").matcher(text);
        while (matcher.find()) {
            found.add(matcher.group());
        }
        found.sort(null);
        return found;
    }

    @Test
    @Timeout(30)
    void configuredMediaPortStillStartsTheInterface() {
        Server server = MockServer.get();
        lenient().when(server.getPropertyString(eq("server-udp-ports"), anyString())).thenReturn("39000");
        NetherNetInterface pinned = new NetherNetInterface(server, new NetherNetSettings());
        // 媒体端口在对端接入时才随 peer connection 绑定，构造成功即验证解析与 bootstrap 选项接线无误
        // The media port binds with a peer connection, so constructing the interface already
        // proves the parsing and the bootstrap option wiring
        assertNotNull(pinned);
        pinned.shutdown();
    }

    @Test
    @Timeout(30)
    void configuredExternalMappingStillStartsTheInterface() {
        Server server = MockServer.get();
        // 203.0.113.10 等 TEST-NET 地址自 CR6 起被上游 requireUsable 拒绝，改用可路由公网地址
        // TEST-NET addresses like 203.0.113.10 are rejected by upstream's requireUsable since CR6
        lenient().when(server.getPropertyString(eq("server-udp-ports"), anyString())).thenReturn("8.8.8.8:19132:39000");
        NetherNetInterface mapped = new NetherNetInterface(server, new NetherNetSettings());
        assertNotNull(mapped);
        mapped.shutdown();
    }

    @Test
    @Timeout(30)
    void invalidMediaPortsAbortConstruction() {
        Server server = MockServer.get();
        lenient().when(server.getPropertyString(eq("server-udp-ports"), anyString())).thenReturn("70000");
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> new NetherNetInterface(server, new NetherNetSettings()));
        assertTrue(e.getMessage().contains("is not a valid port range"),
                "the abort carries the localized reason, got: " + e.getMessage());
    }

    @Test
    @Timeout(30)
    void mediaPortsCoveringServerPortAbortConstruction() {
        Server server = MockServer.get();
        lenient().when(server.getPropertyString(eq("server-udp-ports"), anyString())).thenReturn("19000-19200");
        lenient().when(server.getPort()).thenReturn(19132);
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> new NetherNetInterface(server, new NetherNetSettings()));
        assertTrue(e.getMessage().contains("server-port 19132"),
                "the abort names the RakNet-owned port, got: " + e.getMessage());
    }

    @Test
    @Timeout(30)
    void mediaPortsCoveringIpv6ListenerAbortConstruction() {
        Server server = MockServer.get();
        lenient().when(server.getPropertyString(eq("server-udp-ports"), anyString())).thenReturn("19000-19200");
        lenient().when(server.isIpv6Enabled()).thenReturn(true);
        lenient().when(server.getIpv6Port()).thenReturn(19133);
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> new NetherNetInterface(server, new NetherNetSettings()));
        assertTrue(e.getMessage().contains("IPv6 listener port 19133"),
                "the abort names the IPv6 listener port, got: " + e.getMessage());
    }

    @Test
    @Timeout(30)
    void sharedPortWindowIsRejected() {
        Server server = MockServer.get();
        lenient().when(server.getPropertyString(eq("server-udp-ports"), anyString())).thenReturn("19130-19140:39000-39010");
        lenient().when(server.getPort()).thenReturn(19132);
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> new NetherNetInterface(server, new NetherNetSettings()));
        assertTrue(e.getMessage().contains("single-port mapping such as 19132:39000"),
                "a window published over server-port must be narrowed to one port, got: " + e.getMessage());
    }

    @Test
    @Timeout(30)
    void sharedPortWindowCoveringOnlyTheIpv6ListenerIsRejected() {
        Server server = MockServer.get();
        lenient().when(server.getPropertyString(eq("server-udp-ports"), anyString())).thenReturn("19131-19135:39000-39004");
        lenient().when(server.isIpv6Enabled()).thenReturn(true);
        lenient().when(server.getIpv6Port()).thenReturn(19133);
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> new NetherNetInterface(server, new NetherNetSettings()));
        assertTrue(e.getMessage().contains("IPv6 listener port 19133"),
                "a window published over the IPv6 listener must be narrowed to one port, got: " + e.getMessage());
    }

    @Test
    @Timeout(30)
    void mappingOntoTheIpv6ListenerSharesIt() throws Exception {
        Server server = MockServer.get();
        int v4Port = freeTcpPort();
        int v6Port = freeTcpPort();
        int internal = freeUdpPortOtherThan(v4Port, v6Port);
        lenient().when(server.getPort()).thenReturn(v4Port);
        lenient().when(server.isIpv6Enabled()).thenReturn(true);
        lenient().when(server.getIpv6Port()).thenReturn(v6Port);
        lenient().when(server.getPropertyString(eq("server-udp-ports"), anyString())).thenReturn(v6Port + ":" + internal);

        try (RakNetStandIn rakNet = new RakNetStandIn()) {
            NetherNetInterface shared = new NetherNetInterface(server, new NetherNetSettings(), rakNet.rakNet);
            try {
                assertNotNull(rakNet.listener.pipeline().get(NetherNetMediaRelay.HANDLER_NAME),
                        "a single-port mapping onto the IPv6 listener shares it like server-port");
                var lines = shared.buildStatusLines(10, true);
                assertEquals(5, lines.size(), "full mode gains the relay line");
                assertTrue(lines.get(0).contains("udp/" + v6Port + " shared with RakNet"),
                        "the summary names the shared IPv6 listener port, got: " + lines.get(0));
                assertEquals(internal, relayedPort(lines.get(0)), "the pinned internal port is the relay target");
                assertThrows(IOException.class, () -> bindUdp(internal).close(),
                        "the internal port is reserved until the first offer reaches the library");
            } finally {
                shared.shutdown();
            }
            rakNet.awaitDetached();
        }
    }

    @Test
    @Timeout(30)
    void plainIpv6ListenerPortSharesItWithAnAutoPickedInternalPort() throws Exception {
        Server server = MockServer.get();
        int v4Port = freeTcpPort();
        int v6Port = freeTcpPort();
        lenient().when(server.getPort()).thenReturn(v4Port);
        lenient().when(server.isIpv6Enabled()).thenReturn(true);
        lenient().when(server.getIpv6Port()).thenReturn(v6Port);
        lenient().when(server.getPropertyString(eq("server-udp-ports"), anyString())).thenReturn(String.valueOf(v6Port));

        try (RakNetStandIn rakNet = new RakNetStandIn()) {
            NetherNetInterface shared = new NetherNetInterface(server, new NetherNetSettings(), rakNet.rakNet);
            try {
                assertNotNull(rakNet.listener.pipeline().get(NetherNetMediaRelay.HANDLER_NAME),
                        "the bare IPv6 listener port shares like server-port does");
                var lines = shared.buildStatusLines(10, true);
                assertEquals(5, lines.size(), "full mode gains the relay line");
                assertTrue(lines.get(0).contains("udp/" + v6Port + " shared with RakNet"),
                        "the summary names the shared IPv6 listener port, got: " + lines.get(0));
                int internal = relayedPort(lines.get(0));
                assertNotEquals(v4Port, internal);
                assertThrows(IOException.class, () -> bindUdp(internal).close(),
                        "the picked port is reserved until the first offer reaches the library");
            } finally {
                shared.shutdown();
            }
            rakNet.awaitDetached();
        }
    }

    @Test
    @Timeout(30)
    void sharedPortWithoutARakNetListenerAbortsConstruction() {
        Server server = MockServer.get();
        lenient().when(server.getPropertyString(eq("server-udp-ports"), anyString())).thenReturn("19132:39000");
        lenient().when(server.getPort()).thenReturn(19132);
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> new NetherNetInterface(server, new NetherNetSettings(), null));
        assertTrue(e.getMessage().contains("server-port 19132"),
                "the abort explains there is nothing to relay from, got: " + e.getMessage());
    }

    @Test
    @Timeout(30)
    void sharedPortHooksTheRelayIntoTheRakNetListener() throws Exception {
        Server server = MockServer.get();
        // 信令绑定 TCP，媒体中继挂在 RakNet 的 UDP 监听上：两者用同一个探测到的空闲端口号
        // Signaling binds TCP and the relay hooks RakNet's UDP listener: both use one probed free port number
        int port = freeTcpPort();
        int internal = freeUdpPortOtherThan(port);
        lenient().when(server.getPort()).thenReturn(port);
        lenient().when(server.getPropertyString(eq("server-udp-ports"), anyString())).thenReturn(port + ":" + internal);

        try (RakNetStandIn rakNet = new RakNetStandIn()) {
            NetherNetInterface shared = new NetherNetInterface(server, new NetherNetSettings(), rakNet.rakNet);
            try {
                assertNotNull(rakNet.listener.pipeline().get(NetherNetMediaRelay.HANDLER_NAME), "the relay demux sits on the RakNet listener");

                var lines = shared.buildStatusLines(10, true);
                assertEquals(5, lines.size(), "full mode gains the relay line while the port is shared");
                assertTrue(lines.get(0).contains("shared with RakNet"), "the summary describes the shared port, got: " + lines.get(0));
                assertEquals(internal, relayedPort(lines.get(0)), "the pinned internal port is the relay target");
                assertTrue(lines.get(4).contains("relay"), "the extra line reports the relay, got: " + lines.get(4));
                assertEquals(2, shared.buildStatusLines(10, false).size(), "simple mode stays at two lines");
                assertThrows(IOException.class, () -> bindUdp(internal).close(),
                        "the internal port is reserved until the first offer reaches the library");
            } finally {
                shared.shutdown();
            }
            rakNet.awaitDetached();
            assertNull(rakNet.listener.pipeline().get(NetherNetMediaRelay.HANDLER_NAME), "shutdown detaches the relay from RakNet");
            try (DatagramSocket free = bindUdp(internal)) {
                assertEquals(internal, free.getLocalPort(), "shutdown gives the reserved port back");
            }
        }
    }

    @Test
    @Timeout(30)
    void plainServerPortSharesItWithASystemAssignedInternalPort() throws Exception {
        Server server = MockServer.get();
        int port = freeTcpUdpPort();
        lenient().when(server.getPort()).thenReturn(port);
        lenient().when(server.getPropertyString(eq("server-udp-ports"), anyString())).thenReturn(String.valueOf(port));

        try (RakNetStandIn rakNet = new RakNetStandIn(port)) {
            NetherNetInterface shared = new NetherNetInterface(server, new NetherNetSettings(), rakNet.rakNet);
            try {
                assertNotNull(rakNet.listener.pipeline().get(NetherNetMediaRelay.HANDLER_NAME), "server-port alone switches the relay on");
                var lines = shared.buildStatusLines(10, true);
                assertEquals(5, lines.size(), "full mode gains the relay line");
                assertTrue(lines.get(0).contains("shared with RakNet"), "the summary describes the shared port, got: " + lines.get(0));
                // 内部端口由系统在回环上分配：无固定窗口可耗尽，同机多实例天然错开
                // The internal port is OS-assigned on loopback: no fixed window to exhaust and
                // instances on one host spread out naturally
                int internal = relayedPort(lines.get(0));
                assertNotEquals(port, internal, "the internal port stays off the shared RakNet port");
                assertThrows(IOException.class, () -> bindUdp(internal).close(),
                        "the assigned port is reserved until the first offer reaches the library");
            } finally {
                shared.shutdown();
            }
        }
    }

    @Test
    @Timeout(30)
    void absentEntryDefaultsToTheServerPortAndSharesIt() throws Exception {
        Server server = MockServer.get();
        int port = freeTcpPort();
        lenient().when(server.getPort()).thenReturn(port);
        // 条目缺失时按代码内默认值回退：默认值必须是 server-port 本身，即默认共用
        // With the entry missing the in-code default applies: it must be server-port itself,
        // so the port is shared out of the box
        lenient().when(server.getPropertyString(eq("server-udp-ports"), anyString()))
                .thenAnswer(invocation -> invocation.getArgument(1));

        try (RakNetStandIn rakNet = new RakNetStandIn()) {
            NetherNetInterface shared = new NetherNetInterface(server, new NetherNetSettings(), rakNet.rakNet);
            try {
                assertNotNull(rakNet.listener.pipeline().get(NetherNetMediaRelay.HANDLER_NAME),
                        "a missing entry falls back to server-port, switching the shared port on");
                var lines = shared.buildStatusLines(10, true);
                assertEquals(5, lines.size(), "full mode gains the relay line");
                assertTrue(lines.get(0).contains("shared with RakNet"), "the summary describes the shared port, got: " + lines.get(0));
                int internal = relayedPort(lines.get(0));
                assertThrows(IOException.class, () -> bindUdp(internal).close(),
                        "the picked internal port is reserved until the first offer reaches the library");
            } finally {
                shared.shutdown();
            }
            rakNet.awaitDetached();
        }
    }

    @Test
    @Timeout(30)
    void pinnedInternalPortAlreadyInUseAbortsConstruction() throws Exception {
        Server server = MockServer.get();
        int port = freeTcpPort();
        int internal = freeUdpPortOtherThan(port);
        lenient().when(server.getPort()).thenReturn(port);
        try (DatagramSocket taken = bindUdp(internal); RakNetStandIn rakNet = new RakNetStandIn()) {
            lenient().when(server.getPropertyString(eq("server-udp-ports"), anyString())).thenReturn(port + ":" + internal);
            IllegalStateException e = assertThrows(IllegalStateException.class,
                    () -> new NetherNetInterface(server, new NetherNetSettings(), rakNet.rakNet));
            assertTrue(e.getMessage().contains("already in use"),
                    "the abort names the occupied internal port instead of failing at the first join, got: " + e.getMessage());
            assertNull(rakNet.listener.pipeline().get(NetherNetMediaRelay.HANDLER_NAME), "nothing was attached before the abort");
        }
    }

    private static int freeTcpPort() throws IOException {
        try (ServerSocket probe = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            return probe.getLocalPort();
        }
    }

    private static int freeTcpUdpPort() throws IOException {
        for (int attempt = 0; attempt < 100; attempt++) {
            try (ServerSocket probe = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
                int port = probe.getLocalPort();
                try (DatagramSocket ignored = bindUdp(port)) {
                    return port;
                } catch (BindException inUse) {
                    // TCP/UDP 命名空间独立，必须找到两侧同时空闲的端口。
                    // TCP and UDP namespaces are independent; find a port that is free in both.
                }
            }
        }
        throw new IOException("No free loopback TCP/UDP port pair");
    }

    private static int freeUdpPort() throws IOException {
        try (DatagramSocket probe = bindUdp(0)) {
            return probe.getLocalPort();
        }
    }

    /**
     * 探测一个与给定端口都不同的空闲 UDP 端口。ext:internal 两侧同号会退化成“共用该端口、
     * 内部端口系统分配”（offset 0 解析为 pinsOnly 形态），Linux 上 TCP/UDP 临时端口探测可能撞号，
     * 须避开才能测到钉住的内部端口。
     * Probes a free UDP port distinct from the given ones. An ext:internal entry with both sides
     * equal degenerates to "share that port, OS-assigned internal" (offset 0 parses as the pinsOnly
     * shape), and Linux can hand the TCP and UDP probes the same ephemeral number, so the collision
     * must be avoided to keep testing the pinned internal port.
     */
    private static int freeUdpPortOtherThan(int... avoid) throws IOException {
        for (int attempt = 0; attempt < 100; attempt++) {
            int port = freeUdpPort();
            boolean distinct = true;
            for (int other : avoid) {
                distinct &= other != port;
            }
            if (distinct) {
                return port;
            }
        }
        throw new IOException("No free UDP port distinct from " + Arrays.toString(avoid));
    }

    private static DatagramSocket bindUdp(int port) throws IOException {
        return new DatagramSocket(new InetSocketAddress(LOOPBACK, port));
    }

    /** 状态摘要里"relayed to loopback udp/N"的 N。 The N in the summary's "relayed to loopback udp/N". */
    private static int relayedPort(String summary) {
        Matcher matcher = Pattern.compile("relayed to loopback udp/(\\d+)").matcher(summary);
        assertTrue(matcher.find(), "the summary names the relay target, got: " + summary);
        return Integer.parseInt(matcher.group(1));
    }

    /** 一个真实的回环 UDP 监听充当 RakNet 的 datagram channel。 A real loopback UDP listener standing in for RakNet's datagram channel. */
    private static final class RakNetStandIn implements AutoCloseable {
        final MultiThreadIoEventLoopGroup group = new MultiThreadIoEventLoopGroup(1, NioIoHandler.newFactory());
        final Channel listener;
        final RakNetInterface rakNet = mock(RakNetInterface.class);

        RakNetStandIn() {
            this(0);
        }

        RakNetStandIn(int port) {
            this.listener = new Bootstrap().group(this.group).channel(NioDatagramChannel.class)
                    .handler(new ChannelInboundHandlerAdapter())
                    .bind(new InetSocketAddress(LOOPBACK, port)).syncUninterruptibly().channel();
            when(this.rakNet.getDatagramChannels()).thenReturn(List.of(this.listener));
        }

        void awaitDetached() throws InterruptedException {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (this.listener.pipeline().get(NetherNetMediaRelay.HANDLER_NAME) != null && System.nanoTime() < deadline) {
                Thread.sleep(10);
            }
        }

        @Override
        public void close() {
            this.listener.close().awaitUninterruptibly();
            this.group.shutdownGracefully(0, 0, TimeUnit.SECONDS);
        }
    }
}
