package cn.nukkit.network.session;

import cn.nukkit.GameVersion;
import cn.nukkit.MockServer;
import cn.nukkit.Player;
import cn.nukkit.level.Level;
import cn.nukkit.network.CompressionProvider;
import cn.nukkit.network.Network;
import cn.nukkit.network.RakNetInterface;
import cn.nukkit.network.encryption.EncryptionUtils;
import cn.nukkit.network.protocol.*;
import cn.nukkit.network.protocol.regression.encode.MiscPacketRegressionTest;
import cn.nukkit.network.proxy.ProxyProtocolHandler;
import cn.nukkit.network.session.login.SessionLoginPhase;
import cn.nukkit.plugin.InternalPlugin;
import cn.nukkit.scheduler.ServerScheduler;
import cn.nukkit.utils.BinaryStream;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.*;
import io.netty.util.concurrent.ImmediateEventExecutor;
import io.netty.util.concurrent.ScheduledFuture;
import org.cloudburstmc.netty.channel.raknet.RakChildChannel;
import org.cloudburstmc.netty.channel.raknet.packet.RakMessage;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static cn.nukkit.network.session.NetworkPlayerSession.ImmediatePacketMode.DIRECT_WRITE;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Answers.CALLS_REAL_METHODS;
import static org.mockito.Answers.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.*;

class RakNetPlayerSessionTest {

    private static final int RAKNET_PROTOCOL = 11;
    /** 生产端前缀守卫的断连原因，用来区分「前缀不可用」和其他断开来源。 The prefix guard's disconnect reason, keeping this close distinguishable from any other. */
    private static final String UNSUPPORTED_PREFIX_REASON =
            "Your client does not support this game version over this connection";
    private static Network network;

    @BeforeAll
    static void setUp() {
        MockServer.init();
        network = new Network(MockServer.get());
    }

    @BeforeEach
    void resetServerState() {
        MockServer.reset();
        MockServer.get().networkLoginTimeoutMilliseconds = 0;
        MockServer.get().netEaseMode = false;
    }

    @Test
    void decodeInboundPrefixedBatchFallsBackToLegacyWhenPrefixCollides() {
        byte[] legacyPacketBuffer = createLegacyHandshakeBatch();

        RakNetPlayerSession.InboundBatchDecodeResult result = RakNetPlayerSession.decodeInboundPrefixedBatch(
                network,
                legacyPacketBuffer,
                CompressionProvider.NONE,
                true,
                RAKNET_PROTOCOL,
                null
        );

        assertTrue(result.success());
        assertFalse(result.prefixed());
        assertSame(CompressionProvider.NONE, result.compression());
        assertEquals(1, result.packets().size());
        assertInstanceOf(ClientToServerHandshakePacket.class, result.packets().get(0));
        assertTrue(result.workBytes() > legacyPacketBuffer.length,
                "the failed prefixed attempt must also consume the decode budget");
        assertTrue(result.framedPackets() > result.packets().size());
    }

    @Test
    void decodeInboundPrefixedBatchKeepsPrefixedSnappyPackets() throws Exception {
        byte[] legacyPacketBuffer = createLegacyHandshakeBatch();
        byte[] compressed = CompressionProvider.SNAPPY.compress(new BinaryStream(legacyPacketBuffer), 7);
        byte[] prefixedPacketBuffer = new byte[compressed.length + 1];
        prefixedPacketBuffer[0] = CompressionProvider.SNAPPY.getPrefix();
        System.arraycopy(compressed, 0, prefixedPacketBuffer, 1, compressed.length);

        RakNetPlayerSession.InboundBatchDecodeResult result = RakNetPlayerSession.decodeInboundPrefixedBatch(
                network,
                prefixedPacketBuffer,
                CompressionProvider.NONE,
                true,
                RAKNET_PROTOCOL,
                null
        );

        assertTrue(result.success());
        assertTrue(result.prefixed());
        assertSame(CompressionProvider.SNAPPY, result.compression());
        assertEquals(1, result.packets().size());
        assertInstanceOf(ClientToServerHandshakePacket.class, result.packets().get(0));
    }

    @Test
    void decodeInboundPrefixedBatchAcceptsResourcePackRequestBurst() throws Exception {
        Player player = mock(Player.class);
        player.protocol = GameVersion.V1_21_130.getProtocol();
        when(player.getGameVersion()).thenReturn(GameVersion.V1_21_130);

        RakNetPlayerSession.InboundBatchDecodeResult result = RakNetPlayerSession.decodeInboundPrefixedBatch(
                network,
                createPrefixedResourcePackRequestBatch(1300),
                CompressionProvider.NONE,
                true,
                RAKNET_PROTOCOL,
                player
        );

        assertTrue(result.success());
        assertTrue(result.prefixed());
        assertEquals(1300, result.packets().size());
        assertTrue(result.packets().stream().allMatch(ResourcePackChunkRequestPacket.class::isInstance));
    }

    @Test
    void firstLoginBatchUsesPlayerProtocolWhenGameVersionIsNotNegotiated() {
        Player player = mock(Player.class, CALLS_REAL_METHODS);
        player.protocol = GameVersion.V1_21_130.getProtocol();
        assertNull(player.getGameVersion());

        List<DataPacket> packets = new ArrayList<>();
        boolean success = network.processBatchQuietly(
                createRequestNetworkSettingsBatch(GameVersion.V1_21_130.getProtocol()),
                packets,
                CompressionProvider.NONE,
                RAKNET_PROTOCOL,
                player
        );

        assertTrue(success);
        assertEquals(1, packets.size());
        RequestNetworkSettingsPacket packet = assertInstanceOf(RequestNetworkSettingsPacket.class, packets.get(0));
        assertEquals(GameVersion.V1_21_130.getProtocol(), packet.protocol);
        assertEquals(GameVersion.V1_21_130, packet.gameVersion);
        assertEquals(GameVersion.V1_21_130.getProtocol(), packet.protocolVersion);
        assertEquals(GameVersion.V1_21_130, player.getGameVersion());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void legacyBatchArrivingBeforeLoginDispatchUsesNegotiatedHeader(boolean netEaseMode) throws Exception {
        MockServer.get().netEaseMode = netEaseMode;
        try {
            RakNetInterface server = mock(RakNetInterface.class, RETURNS_DEEP_STUBS);
            when(server.getNetwork()).thenReturn(network);
            SessionFixture fixture = createSession(server, false, true, false, 8);
            byte[] login = MiscPacketRegressionTest.buildLoginBatchSince137(GameVersion.V1_2_0.getProtocol(), UUID.randomUUID(), new byte[64 * 32 * 4]);
            byte[] hotbar = {6, PlayerHotbarPacket.NETWORK_ID, 0, 0, 5, 0, 1};
            receiveBatch(fixture.session, CompressionProvider.ZLIB.compress(new BinaryStream(login), 7));
            receiveBatch(fixture.session, CompressionProvider.ZLIB.compress(new BinaryStream(hotbar), 7));
            assertEquals(1, fixture.session.queuedInboundPacketCount());

            Player player = mock(Player.class);
            player.protocol = Integer.MAX_VALUE;
            when(player.getGameVersion()).thenAnswer(invocation -> player.protocol == Integer.MAX_VALUE
                    ? GameVersion.getLastVersion() : GameVersion.byProtocol(player.protocol, false));
            doAnswer(invocation -> {
                player.protocol = invocation.getArgument(0, LoginPacket.class).getProtocol();
                return null;
            }).when(player).handleDataPacket(isA(LoginPacket.class));
            fixture.session.setPlayer(player);
            drainServerTick(fixture.session);
            invokeNetworkTick(fixture.session);
            drainServerTick(fixture.session);
            ArgumentCaptor<PlayerHotbarPacket> packet = ArgumentCaptor.forClass(PlayerHotbarPacket.class);
            verify(player).handleDataPacket(packet.capture());
            assertEquals(5, packet.getValue().selectedHotbarSlot);
            assertSame(GameVersion.V1_2_0, packet.getValue().gameVersion);
            assertEquals(0, fixture.session.queuedInboundPacketCount());
        } finally {
            MockServer.get().netEaseMode = false;
        }
    }

    @Test
    void firstLoginBatchUsesLastVersionWhenPlayerProtocolIsNotNegotiated() {
        Player player = mock(Player.class, CALLS_REAL_METHODS);
        player.protocol = Integer.MAX_VALUE;
        assertEquals(Integer.MAX_VALUE, player.protocol);
        assertNull(player.getGameVersion());

        List<DataPacket> packets = new ArrayList<>();
        boolean success = network.processBatchQuietly(
                createRequestNetworkSettingsBatch(GameVersion.V1_21_130.getProtocol()),
                packets,
                CompressionProvider.NONE,
                RAKNET_PROTOCOL,
                player
        );

        assertTrue(success);
        assertEquals(1, packets.size());
        RequestNetworkSettingsPacket packet = assertInstanceOf(RequestNetworkSettingsPacket.class, packets.get(0));
        assertEquals(GameVersion.getLastVersion().getProtocol(), packet.protocol);
        assertEquals(GameVersion.getLastVersion(), packet.gameVersion);
        assertEquals(GameVersion.V1_21_130.getProtocol(), packet.protocolVersion);
        assertEquals(GameVersion.getLastVersion(), player.getGameVersion());
    }

    @Test
    void loginTimeoutOnlyAppliesBeforeLoggedIn() {
        long now = System.nanoTime();
        assertTrue(RakNetPlayerSession.isLoginPhaseTimedOut(SessionLoginPhase.CONNECTED,
                now - TimeUnit.MILLISECONDS.toNanos(200), now, 100));
        assertFalse(RakNetPlayerSession.isLoginPhaseTimedOut(SessionLoginPhase.LOGGED_IN,
                now - TimeUnit.MILLISECONDS.toNanos(200), now, 100));
    }

    @Test
    void pendingLoginTimeoutUsesAcceptedTimeBeforeChannelActivation() {
        long now = System.nanoTime();

        assertTrue(RakNetPlayerSession.isPendingLoginTimedOut(
                false,
                SessionLoginPhase.CONNECTED,
                now,
                now - TimeUnit.MILLISECONDS.toNanos(200),
                now,
                100
        ));
    }

    @Test
    void pendingLoginTimeoutUsesLoginActivityAfterChannelActivation() {
        long now = System.nanoTime();

        assertFalse(RakNetPlayerSession.isPendingLoginTimedOut(
                true,
                SessionLoginPhase.CONNECTED,
                now - TimeUnit.MILLISECONDS.toNanos(50),
                now - TimeUnit.MILLISECONDS.toNanos(200),
                now,
                100
        ));
    }

    @Test
    void expireLoginSessionsDisconnectsTimedOutInactivePendingSession() throws Exception {
        MockServer.get().networkLoginTimeoutMilliseconds = 100;

        Queue<RakNetPlayerSession> sessionCreationQueue = new ArrayDeque<>();
        Set<RakNetPlayerSession> pendingSessions = Collections.newSetFromMap(new ConcurrentHashMap<>());
        RakNetInterface interfaceUnderTest = createRakNetInterface(MockServer.get(), sessionCreationQueue, pendingSessions);

        SessionFixture fixture = createSession(mock(RakNetInterface.class, RETURNS_DEEP_STUBS), false, false, false);
        fixture.session.getState().getConnection()
                .setChildChannelAcceptedNanos(System.nanoTime() - TimeUnit.MILLISECONDS.toNanos(200));
        pendingSessions.add(fixture.session);

        invokeExpireLoginSessions(interfaceUnderTest);

        assertEquals("disconnectionScreen.timeout", fixture.session.getDisconnectReason());
        assertFalse(pendingSessions.contains(fixture.session));
        verify(fixture.tickFuture).cancel(false);
    }

    @Test
    void expireLoginSessionsClearsProxyProtocolMappingForTimedOutPendingSession() throws Exception {
        MockServer.get().networkLoginTimeoutMilliseconds = 100;

        Queue<RakNetPlayerSession> sessionCreationQueue = new ArrayDeque<>();
        Set<RakNetPlayerSession> pendingSessions = Collections.newSetFromMap(new ConcurrentHashMap<>());
        RakNetInterface interfaceUnderTest = createRakNetInterface(MockServer.get(), sessionCreationQueue, pendingSessions);

        Channel parentChannel = mock(Channel.class);
        ChannelPipeline pipeline = mock(ChannelPipeline.class);
        ProxyProtocolHandler proxyProtocolHandler = mock(ProxyProtocolHandler.class);
        when(parentChannel.pipeline()).thenReturn(pipeline);
        when(pipeline.get(ProxyProtocolHandler.class)).thenReturn(proxyProtocolHandler);
        setField(interfaceUnderTest, "channel", parentChannel);

        InetSocketAddress realAddress = new InetSocketAddress("127.0.0.1", 19132);
        SessionFixture fixture = createSession(interfaceUnderTest, false, false, false);
        fixture.session.getState().getConnection()
                .setChildChannelAcceptedNanos(System.nanoTime() - TimeUnit.MILLISECONDS.toNanos(200));
        pendingSessions.add(fixture.session);

        invokeExpireLoginSessions(interfaceUnderTest);

        assertFalse(pendingSessions.contains(fixture.session));
        verify(proxyProtocolHandler).clearMappingByRealAddress(realAddress);
    }

    @Test
    void channelActiveQueuesPlayerCreationOnlyOnce() throws Exception {
        Queue<RakNetPlayerSession> sessionCreationQueue = new ArrayDeque<>();
        Set<RakNetPlayerSession> pendingSessions = Collections.newSetFromMap(new ConcurrentHashMap<>());
        RakNetInterface interfaceUnderTest = createRakNetInterface(MockServer.get(), sessionCreationQueue, pendingSessions);

        SessionFixture fixture = createSession(interfaceUnderTest, false, false, false);
        pendingSessions.add(fixture.session);

        ChannelHandlerContext context = mock(ChannelHandlerContext.class);
        when(context.fireChannelActive()).thenReturn(context);

        fixture.session.channelActive(context);
        fixture.session.channelActive(context);

        assertTrue(fixture.session.getState().getConnection().isQueuedForPlayerCreation());
        assertEquals(1, sessionCreationQueue.size());
        assertSame(fixture.session, sessionCreationQueue.peek());
        assertEquals(1, pendingSessions.size());
    }

    @Test
    void processClearsProxyProtocolMappingWhenDisconnectedSessionIsRemoved() throws Exception {
        Queue<RakNetPlayerSession> sessionCreationQueue = new ArrayDeque<>();
        Set<RakNetPlayerSession> pendingSessions = Collections.newSetFromMap(new ConcurrentHashMap<>());
        Map<InetSocketAddress, RakNetPlayerSession> sessions = new HashMap<>();
        RakNetInterface interfaceUnderTest = createRakNetInterface(MockServer.get(), sessionCreationQueue, pendingSessions, sessions);

        Channel parentChannel = mock(Channel.class);
        ChannelPipeline pipeline = mock(ChannelPipeline.class);
        ProxyProtocolHandler proxyProtocolHandler = mock(ProxyProtocolHandler.class);
        when(parentChannel.pipeline()).thenReturn(pipeline);
        when(pipeline.get(ProxyProtocolHandler.class)).thenReturn(proxyProtocolHandler);
        setField(interfaceUnderTest, "channel", parentChannel);

        InetSocketAddress realAddress = new InetSocketAddress("127.0.0.1", 19132);
        SessionFixture fixture = createSession(interfaceUnderTest, false, true, true);
        sessions.put(realAddress, fixture.session);
        fixture.session.disconnect("Closed");

        interfaceUnderTest.process();

        assertTrue(sessions.isEmpty());
        verify(proxyProtocolHandler).clearMappingByRealAddress(realAddress);
    }

    @Test
    void malformedPreLoginPacketsDoNotTriggerIpBlock() throws Exception {
        InetAddress address = InetAddress.getByName("1.2.3.4");
        assertFalse(RakNetPlayerSession.shouldBlockAddressAfterMalformed(SessionLoginPhase.CONNECTED, address));
        assertFalse(RakNetPlayerSession.shouldBlockAddressAfterMalformed(SessionLoginPhase.NETWORK_SETTINGS_NEGOTIATED, address));
        assertTrue(RakNetPlayerSession.shouldBlockAddressAfterMalformed(SessionLoginPhase.LOGIN_RECEIVED, address));
        assertTrue(RakNetPlayerSession.shouldBlockAddressAfterMalformed(SessionLoginPhase.RESOURCE_PACK, address));
        assertFalse(RakNetPlayerSession.shouldBlockAddressAfterMalformed(SessionLoginPhase.LOGGED_IN, address));
        assertFalse(RakNetPlayerSession.shouldBlockAddressAfterMalformed(SessionLoginPhase.DISCONNECTED, address));
    }

    @Test
    void serverTickDefersInboundTailWithoutDroppingPackets() {
        SessionFixture fixture = createSession(false);
        int burst = RakNetPlayerSession.MAX_INBOUND_PACKETS_PER_SERVER_TICK + 44;
        assertTrue(fixture.session.enqueueDecodedBatch(testPackets(burst)));

        drainServerTick(fixture.session);

        verify(fixture.player, times(RakNetPlayerSession.MAX_INBOUND_PACKETS_PER_SERVER_TICK))
                .handleDataPacket(any(DataPacket.class));
        assertEquals(44, fixture.session.queuedInboundPacketCount());

        drainServerTick(fixture.session);

        verify(fixture.player, times(burst)).handleDataPacket(any(DataPacket.class));
        assertEquals(0, fixture.session.queuedInboundPacketCount());
    }

    @Test
    void serverTickRoutesLevelSyncPacketsToParallelLevelThread() {
        SessionFixture fixture = createSession(false);
        Level parallelLevel = mock(Level.class);
        when(parallelLevel.isParallelTickEnabled()).thenReturn(true);
        when(fixture.player.getLevel()).thenReturn(parallelLevel);

        LevelSyncTestPacket syncPacket = new LevelSyncTestPacket();
        assertTrue(fixture.session.enqueueDecodedBatch(java.util.List.of(syncPacket, new TestPacket())));

        drainServerTick(fixture.session);

        // 白名单包投递所属世界线程队列串行处理，非白名单包仍主线程直接处理
        // Level-sync packet goes to the owning level's queue; the plain packet is handled inline
        verify(parallelLevel).addSyncPacketToQueue(fixture.player, syncPacket);
        verify(fixture.player, never()).handleDataPacket(same(syncPacket));
        verify(fixture.player, times(1)).handleDataPacket(any(DataPacket.class));
    }

    @Test
    void transferBacklogPausesBothLevelAndOtherPackets() {
        SessionFixture fixture = createSession(false);
        LevelSyncTestPacket first = new LevelSyncTestPacket();
        TestPacket second = new TestPacket();
        when(fixture.player.isPacketProcessingPaused()).thenReturn(true, false);
        assertTrue(fixture.session.enqueueDecodedBatch(List.of(first, second)));

        drainServerTick(fixture.session);
        assertEquals(2, fixture.session.queuedInboundPacketCount());
        verify(fixture.player, never()).handleDataPacket(any());
        drainServerTick(fixture.session);
        var order = inOrder(fixture.player);
        order.verify(fixture.player).handleDataPacket(first);
        order.verify(fixture.player).handleDataPacket(second);
        assertEquals(0, fixture.session.queuedInboundPacketCount());
    }

    @Test
    void fullLevelQueueLeavesThePacketAtTheHeadOfTheSession() {
        SessionFixture fixture = createSession(false);
        Level level = mock(Level.class);
        when(level.isParallelTickEnabled()).thenReturn(true);
        when(fixture.player.getLevel()).thenReturn(level);
        LevelSyncTestPacket first = new LevelSyncTestPacket();
        TestPacket next = new TestPacket();
        first.setBuffer(new byte[11]);
        doThrow(RejectedExecutionException.class).doAnswer(call -> {
            first.setBuffer(new byte[3]);
            return null;
        }).when(level).addSyncPacketToQueue(fixture.player, first);
        assertTrue(fixture.session.enqueueDecodedBatch(List.of(first, next)));

        drainServerTick(fixture.session);
        assertEquals(2, fixture.session.queuedInboundPacketCount());
        assertEquals(12, fixture.session.queuedInboundByteCount());
        verify(fixture.player, never()).handleDataPacket(any());

        assertEquals(new RakNetPlayerSession.InboundDrain(2, 12), fixture.session.serverTick(2, 12));
        verify(level, times(2)).addSyncPacketToQueue(fixture.player, first);
        verify(fixture.player).handleDataPacket(next);
        assertEquals(0, fixture.session.queuedInboundPacketCount());
        assertEquals(0, fixture.session.queuedInboundByteCount());
    }

    @Test
    void serverTickHandlesLevelSyncPacketsInlineWhenParallelTickDisabled() {
        SessionFixture fixture = createSession(false);
        Level plainLevel = mock(Level.class);
        when(plainLevel.isParallelTickEnabled()).thenReturn(false);
        when(fixture.player.getLevel()).thenReturn(plainLevel);

        LevelSyncTestPacket syncPacket = new LevelSyncTestPacket();
        assertTrue(fixture.session.enqueueDecodedBatch(java.util.List.of(syncPacket)));

        drainServerTick(fixture.session);

        // 并行关闭：master 语义，全部包主线程直接处理
        // Parallel tick off: master semantics, every packet handled inline
        verify(fixture.player).handleDataPacket(syncPacket);
        verify(plainLevel, never()).addSyncPacketToQueue(any(), any());
    }

    @Test
    void inboundQueueHasAHardPerSessionBound() {
        SessionFixture fixture = createSession(false);

        assertTrue(fixture.session.enqueueDecodedBatch(
                testPackets(RakNetPlayerSession.MAX_QUEUED_INBOUND_PACKETS)));
        assertFalse(fixture.session.enqueueDecodedBatch(List.of(new TestPacket())));

        assertEquals(RakNetPlayerSession.MAX_QUEUED_INBOUND_PACKETS,
                fixture.session.queuedInboundPacketCount());
        assertTrue(fixture.session.isInboundThrottled());
        assertNull(fixture.session.getDisconnectReason());
    }

    @Test
    void inboundBackpressureClearsAtLowWater() {
        SessionFixture fixture = createSession(false);
        assertTrue(fixture.session.enqueueDecodedBatch(
                testPackets(RakNetPlayerSession.MAX_QUEUED_INBOUND_PACKETS)));

        while (fixture.session.queuedInboundPacketCount() > RakNetPlayerSession.MAX_QUEUED_INBOUND_PACKETS / 2) {
            drainServerTick(fixture.session);
        }

        assertFalse(fixture.session.isInboundThrottled());
        assertTrue(fixture.session.enqueueDecodedBatch(List.of(new TestPacket())));
        assertNull(fixture.session.getDisconnectReason());
    }

    @Test
    void inboundQueueAlsoHasAByteBound() {
        SessionFixture fixture = createSession(false);
        TestPacket fullBatch = new TestPacket();
        fullBatch.setBuffer(new byte[(int) RakNetPlayerSession.MAX_QUEUED_INBOUND_BYTES]);

        assertTrue(fixture.session.enqueueDecodedBatch(List.of(fullBatch)));
        assertFalse(fixture.session.enqueueDecodedBatch(List.of(new TestPacket())));

        assertEquals(RakNetPlayerSession.MAX_QUEUED_INBOUND_BYTES,
                fixture.session.queuedInboundByteCount());
        assertTrue(fixture.session.isInboundThrottled());
        assertNull(fixture.session.getDisconnectReason());
    }

    @Test
    void ingressBudgetChargesDecodeWorkEvenWhenNothingCanBeQueued() {
        SessionFixture fixture = createSession(false);
        long now = System.nanoTime();
        int worstDecode = 6 * 1024 * 1024;

        for (int i = 0; i < 3; i++) {
            assertTrue(fixture.session.reserveWireIngressBudget(64, now));
            assertTrue(fixture.session.reserveDecodeIngressBudget(now));
            fixture.session.settleIngressBudget(worstDecode, 1300, now);
        }

        assertTrue(fixture.session.reserveWireIngressBudget(64, now));
        assertFalse(fixture.session.reserveDecodeIngressBudget(now));
        assertNull(fixture.session.getDisconnectReason());
    }

    @Test
    void ingressBudgetAllowsNormalSmallBatchesButBoundsSameInstantBurst() {
        SessionFixture fixture = createSession(false);
        long now = System.nanoTime();

        for (int i = 0; i < 1200; i++) {
            assertTrue(fixture.session.reserveWireIngressBudget(1, now));
            assertTrue(fixture.session.reserveDecodeIngressBudget(now));
            fixture.session.settleIngressBudget(1, 1, now);
        }

        assertFalse(fixture.session.reserveWireIngressBudget(1, now));
    }

    @Test
    void measuredDecodeCountsUnknownFrames() {
        BinaryStream batch = new BinaryStream();
        BinaryStream unknownPacket = new BinaryStream();
        unknownPacket.putUnsignedVarInt(0x3ff);
        for (int i = 0; i < 1300; i++) {
            batch.putByteArray(unknownPacket.getBuffer());
        }
        List<DataPacket> decoded = new ArrayList<>();

        Network.BatchProcessResult result = network.processBatchMeasured(
                batch.getBuffer(), decoded, CompressionProvider.NONE, RAKNET_PROTOCOL, null, false);

        assertTrue(result.success());
        assertEquals(1300, result.framedPackets());
        assertTrue(decoded.isEmpty());
    }

    @Test
    void interfaceBudgetRotatesPastSessionsThatUsedThePreviousTick() throws Exception {
        Queue<RakNetPlayerSession> creationQueue = new ArrayDeque<>();
        Set<RakNetPlayerSession> pending = Collections.newSetFromMap(new ConcurrentHashMap<>());
        Map<InetSocketAddress, RakNetPlayerSession> sessions = new LinkedHashMap<>();
        RakNetInterface interfaceUnderTest = createRakNetInterface(
                MockServer.get(), creationQueue, pending, sessions);
        List<SessionFixture> fixtures = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            SessionFixture fixture = createSession(interfaceUnderTest, false, true, true);
            fixture.session.enqueueDecodedBatch(testPackets(1300));
            fixtures.add(fixture);
            sessions.put(new InetSocketAddress("127.0.0.1", 20000 + i), fixture.session);
        }

        interfaceUnderTest.process();

        int queuedAfterFirstTick = fixtures.stream()
                .mapToInt(fixture -> fixture.session.queuedInboundPacketCount())
                .sum();
        assertEquals(20 * 1300 - 2048, queuedAfterFirstTick);
        assertEquals(1300, fixtures.get(19).session.queuedInboundPacketCount());

        interfaceUnderTest.process();

        assertTrue(fixtures.get(19).session.queuedInboundPacketCount() < 1300,
                "the round-robin cursor must serve a session skipped by the previous global budget");
    }

    @Test
    void loggedInMalformedBudgetIsSlidingAndSuccessfulTrafficDoesNotClearIt() {
        SessionFixture fixture = createSession(false);
        fixture.session.getState().getLogin().setPhase(SessionLoginPhase.LOGGED_IN);
        long now = TimeUnit.SECONDS.toNanos(100);

        for (int i = 0; i < 32; i++) {
            assertTrue(fixture.session.keepPlayingSessionAfterMalformedBatch(now));
        }
        assertTrue(fixture.session.enqueueDecodedBatch(List.of(new TestPacket())));

        assertFalse(fixture.session.keepPlayingSessionAfterMalformedBatch(now));
    }

    @Test
    void expiredMalformedBatchesFreeTheBudget() {
        SessionFixture fixture = createSession(false);
        fixture.session.getState().getLogin().setPhase(SessionLoginPhase.LOGGED_IN);
        long now = TimeUnit.SECONDS.toNanos(100);
        for (int i = 0; i < 32; i++) {
            assertTrue(fixture.session.keepPlayingSessionAfterMalformedBatch(now));
        }

        assertTrue(fixture.session.keepPlayingSessionAfterMalformedBatch(
                now + RakNetPlayerSession.MALFORMED_BATCH_WINDOW_NANOS + 1));
    }

    @Test
    void malformedBatchBeforeLoginStillFailsClosed() {
        SessionFixture fixture = createSession(false);
        fixture.session.getState().getLogin().setPhase(SessionLoginPhase.RESOURCE_PACK);

        assertFalse(fixture.session.keepPlayingSessionAfterMalformedBatch(1));
    }

    @Test
    void delayedMalformedLoginCloseUsesOriginalPhaseAndAddress() throws Exception {
        assertMalformedLoginPolicy(SessionLoginPhase.RESOURCE_PACK, true);
    }

    @Test
    void delayedMalformedNegotiationCloseDoesNotBlockAnAddress() throws Exception {
        assertMalformedLoginPolicy(SessionLoginPhase.NETWORK_SETTINGS_NEGOTIATED, false);
    }

    private static void assertMalformedLoginPolicy(SessionLoginPhase phase, boolean expectedBlock) throws Exception {
        RakNetInterface networkInterface = mock(RakNetInterface.class, RETURNS_DEEP_STUBS);
        when(networkInterface.getNetwork()).thenReturn(network);
        SessionFixture fixture = createSession(networkInterface, false, true, true);
        fixture.session.getState().getLogin().setPhase(phase);
        InetAddress originalAddress = InetAddress.getByName("192.0.2.23");
        when(fixture.channel.remoteAddress()).thenReturn(new InetSocketAddress(originalAddress, 20000));
        ServerScheduler scheduler = mock(ServerScheduler.class);
        when(MockServer.get().getScheduler()).thenReturn(scheduler);

        receiveBatch(fixture.session, new byte[]{(byte) 0x80});

        assertEquals(SessionLoginPhase.DISCONNECTED, fixture.session.getState().getLogin().getPhase());
        assertEquals("Sent malformed packet", fixture.session.getDisconnectReason());
        ArgumentCaptor<Runnable> callback = ArgumentCaptor.forClass(Runnable.class);
        verify(scheduler).scheduleDelayedTask(eq(InternalPlugin.INSTANCE), callback.capture(), eq(10));
        when(fixture.channel.remoteAddress()).thenThrow(new IllegalStateException("channel already closed"));

        callback.getValue().run();

        verify(fixture.channel).close();
        verify(networkInterface, times(expectedBlock ? 1 : 0)).blockAddress(originalAddress, 60);
        verify(fixture.channel, never()).unsafe();
    }

    @Test
    void encryptedSoftThrottleKeepsTheNextPacketDecryptable() throws Exception {
        for (boolean queueThrottle : new boolean[]{true, false}) {
            RakNetInterface networkInterface = mock(RakNetInterface.class, RETURNS_DEEP_STUBS);
            when(networkInterface.getNetwork()).thenReturn(network);
            SessionFixture fixture = createSession(networkInterface, false, true, true);
            fixture.session.getState().getLogin().setPhase(SessionLoginPhase.LOGGED_IN);
            fixture.session.setCompression(CompressionProvider.NONE);
            SecretKey key = new SecretKeySpec(new byte[32], "AES");
            Cipher clientCipher = EncryptionUtils.createCipher(true, true, key);
            fixture.session.setEncryption(key, EncryptionUtils.createCipher(true, true, key),
                    EncryptionUtils.createCipher(true, false, key));
            if (queueThrottle) {
                setField(fixture.session, "inboundThrottled", true);
            } else {
                setField(fixture.session, "ingressDecodeBytes", 0D);
                setField(fixture.session, "lastIngressRefillNanos", Long.MAX_VALUE);
            }
            byte[] payload = {(byte) 0xff, 0x01, ClientToServerHandshakePacket.NETWORK_ID};

            receiveBatch(fixture.session, encryptBatch(clientCipher, key, 0, payload));

            assertEquals(0, fixture.session.queuedInboundPacketCount());
            assertNull(fixture.session.getDisconnectReason());
            setField(fixture.session, "inboundThrottled", false);
            setField(fixture.session, "ingressDecodeBytes", 24D * 1024 * 1024);

            receiveBatch(fixture.session, encryptBatch(clientCipher, key, 1, payload));

            assertEquals(2, fixture.session.queuedInboundPacketCount(),
                    "soft backpressure must retain both batches and advance the cipher exactly once");
            assertNull(fixture.session.getDisconnectReason());
            verify(fixture.channel, never()).close();
        }
    }

    @Test
    void wireThrottleClosesBeforeDecrypting() throws Exception {
        SessionFixture fixture = createSession(false);
        Cipher cipher = mock(Cipher.class);
        SecretKey key = new SecretKeySpec(new byte[32], "AES");
        fixture.session.setEncryption(key, cipher, cipher);
        setField(fixture.session, "ingressBatchTokens", 0D);
        setField(fixture.session, "lastIngressRefillNanos", Long.MAX_VALUE);

        receiveBatch(fixture.session, new byte[]{1, 2, 3});

        assertEquals("Too much inbound data", fixture.session.getDisconnectReason());
        verify(fixture.channel).close();
        verifyNoInteractions(cipher);
    }

    @Test
    void oversizedWirePacketClosesWithSizeCapReason() throws Exception {
        SessionFixture fixture = createSession(false);

        receiveBatch(fixture.session, new byte[RakNetPlayerSession.MAX_INBOUND_WIRE_BYTES + 1]);

        assertEquals("Too big packet", fixture.session.getDisconnectReason());
        verify(fixture.channel).close();
    }

    @Test
    void malformedBatchesAboveWindowDisconnectPlayingSession() throws Exception {
        RakNetInterface networkInterface = mock(RakNetInterface.class, RETURNS_DEEP_STUBS);
        when(networkInterface.getNetwork()).thenReturn(network);
        SessionFixture fixture = createSession(networkInterface, false, true, true);
        fixture.session.getState().getLogin().setPhase(SessionLoginPhase.LOGGED_IN);

        for (int i = 0; i < RakNetPlayerSession.MAX_MALFORMED_BATCHES_WHILE_PLAYING; i++) {
            receiveBatch(fixture.session, new byte[]{(byte) 0x80});
            assertNull(fixture.session.getDisconnectReason());
        }

        receiveBatch(fixture.session, new byte[]{(byte) 0x80});

        assertEquals("Sent malformed packet", fixture.session.getDisconnectReason());
    }

    @Test
    void malformedSecondFrameDoesNotEnqueueTheValidFirstFrame() throws Exception {
        RakNetInterface networkInterface = mock(RakNetInterface.class, RETURNS_DEEP_STUBS);
        when(networkInterface.getNetwork()).thenReturn(network);
        SessionFixture fixture = createSession(networkInterface, false, true, true);
        fixture.session.getState().getLogin().setPhase(SessionLoginPhase.LOGGED_IN);
        BinaryStream batch = new BinaryStream();
        batch.putByteArray(new byte[]{ClientToServerHandshakePacket.NETWORK_ID});
        batch.putByteArray(new byte[]{(byte) 0x80});
        List<DataPacket> prefix = new ArrayList<>();
        Network.BatchProcessResult result = network.processBatchMeasured(
                batch.getBuffer(), prefix, CompressionProvider.NONE, RAKNET_PROTOCOL, fixture.player, false);
        assertFalse(result.success());
        assertEquals(2, result.framedPackets());
        assertEquals(batch.getCount(), result.decompressedBytes());
        assertEquals(1, prefix.size(), "the first frame really did decode before the failure");

        receiveBatch(fixture.session, batch.getBuffer());

        assertEquals(0, fixture.session.queuedInboundPacketCount());
        assertEquals(0, fixture.session.queuedInboundByteCount());
        assertNull(fixture.session.getDisconnectReason());
    }

    @Test
    void uncompressedBatchesCannotBypassTheDecodedByteLimit() {
        byte[] oversized = new byte[3 * 1024 * 1024 + 1];
        List<DataPacket> decoded = new ArrayList<>();

        Network.BatchProcessResult result = network.processBatchMeasured(
                oversized, decoded, CompressionProvider.NONE, RAKNET_PROTOCOL, null, false);

        assertFalse(result.success());
        assertEquals(oversized.length, result.decompressedBytes());
        assertEquals(0, result.framedPackets());
        assertTrue(decoded.isEmpty());
    }

    @Test
    void globalByteBudgetEventuallyServesALargeHeadPacket() throws Exception {
        Map<InetSocketAddress, RakNetPlayerSession> sessions = new LinkedHashMap<>();
        RakNetInterface networkInterface = createRakNetInterface(MockServer.get(), new ArrayDeque<>(),
                Collections.newSetFromMap(new ConcurrentHashMap<>()), sessions);
        List<SessionFixture> fixtures = new ArrayList<>();
        int[] sizes = {3 * 1024 * 1024, 4 * 1024 * 1024, 1024 * 1024};
        for (int i = 0; i < sizes.length; i++) {
            SessionFixture fixture = createSession(networkInterface, false, true, true);
            TestPacket packet = new TestPacket();
            packet.setBuffer(new byte[sizes[i]]);
            assertTrue(fixture.session.enqueueDecodedBatch(List.of(packet)));
            fixtures.add(fixture);
            sessions.put(new InetSocketAddress("127.0.0.1", 20000 + i), fixture.session);
        }

        networkInterface.process();

        assertEquals(0, fixtures.get(0).session.queuedInboundPacketCount());
        assertEquals(1, fixtures.get(1).session.queuedInboundPacketCount());
        assertEquals(0, fixtures.get(2).session.queuedInboundPacketCount());
        networkInterface.process();
        assertEquals(0, fixtures.get(1).session.queuedInboundPacketCount(),
                "the next round must give a large head packet the full global byte budget");
    }

    private static void drainServerTick(RakNetPlayerSession session) {
        session.serverTick(RakNetPlayerSession.MAX_INBOUND_PACKETS_PER_SERVER_TICK,
                RakNetPlayerSession.MAX_INBOUND_BYTES_PER_SERVER_TICK);
    }

    private static void receiveBatch(RakNetPlayerSession session, byte[] payload) throws Exception {
        RakMessage message = new RakMessage(Unpooled.buffer(payload.length + 1).writeByte(0xfe).writeBytes(payload));
        try {
            session.channelRead0(mock(ChannelHandlerContext.class), message);
        } finally {
            message.release();
        }
    }

    private static byte[] encryptBatch(Cipher cipher, SecretKey key, long counter, byte[] payload) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        digest.update(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(counter).array());
        digest.update(payload);
        digest.update(key.getEncoded());
        byte[] plaintext = Arrays.copyOf(payload, payload.length + 8);
        System.arraycopy(digest.digest(), 0, plaintext, payload.length, 8);
        return cipher.update(plaintext);
    }

    @Test
    void queuedPacketIsEncodedDuringNetworkTick() throws Exception {
        SessionFixture fixture = createSession(false);

        TestPacket packet = new TestPacket();
        packet.protocol = GameVersion.V1_21_130.getProtocol();
        packet.gameVersion = GameVersion.V1_21_130;

        fixture.session.sendPacket(packet);

        assertFalse(packet.isEncoded, "queued packets should not be encoded on the caller thread");
        verify(fixture.channel, never()).writeAndFlush(any(ByteBuf.class));

        invokeNetworkTick(fixture.session);

        assertTrue(packet.isEncoded, "queued packets should be encoded during networkTick");
        verify(fixture.channel).writeAndFlush(any(ByteBuf.class));
    }

    @Test
    void prefixIncapableCompressionClosesOnceInsteadOfDroppingEveryBatch() throws Exception {
        SessionFixture fixture = createSession(false);
        fixture.session.setCompression(CompressionProvider.ZLIB);
        fixture.session.sendPacket(testPacket());

        invokeNetworkTick(fixture.session);
        invokeNetworkTick(fixture.session);

        verify(fixture.channel, never()).writeAndFlush(any(ByteBuf.class));
        assertEquals(SessionLoginPhase.DISCONNECTED, fixture.session.getState().getLogin().getPhase());
        assertEquals(UNSUPPORTED_PREFIX_REASON, fixture.session.getState().getLogin().getDisconnectCauseHint());

        SessionFixture prefixed = createSession(false);
        prefixed.session.setCompression(CompressionProvider.ZLIB_RAW);
        prefixed.session.sendPacket(testPacket());
        invokeNetworkTick(prefixed.session);

        verify(prefixed.channel).writeAndFlush(any(ByteBuf.class));
    }

    @Test
    void legacyCustomCompressionProviderStillFramesBatches() throws Exception {
        // 只实现旧接口（compress/decompress/getPrefix）的插件编码器不能因新增的能力方法被断开
        // A plugin codec implementing only the old surface must not be disconnected by the new capability method
        CompressionProvider legacy = new CompressionProvider() {
            @Override
            public byte[] compress(BinaryStream packet, int level) throws Exception {
                return CompressionProvider.ZLIB_RAW.compress(packet, level);
            }

            @Override
            public byte[] decompress(byte[] compressed) throws Exception {
                return CompressionProvider.ZLIB_RAW.decompress(compressed);
            }

            @Override
            public byte getPrefix() {
                return CompressionProvider.ZLIB_RAW.getPrefix();
            }
        };

        SessionFixture fixture = createSession(false);
        fixture.session.setCompression(legacy);
        fixture.session.sendPacket(testPacket());

        invokeNetworkTick(fixture.session);

        verify(fixture.channel).writeAndFlush(any(ByteBuf.class));
        assertNotEquals(SessionLoginPhase.DISCONNECTED, fixture.session.getState().getLogin().getPhase());
        assertNull(fixture.session.getState().getLogin().getDisconnectCauseHint());
    }

    @Test
    void directWriteStillEncodesImmediatelyOnEventLoop() {
        SessionFixture fixture = createSession(true);

        TestPacket packet = new TestPacket();
        packet.protocol = GameVersion.V1_21_130.getProtocol();
        packet.gameVersion = GameVersion.V1_21_130;

        fixture.session.sendImmediatePacket(packet, () -> {
        }, DIRECT_WRITE);

        assertTrue(packet.isEncoded, "direct-write packets should still be encoded before the immediate write");
        verify(fixture.channel).writeAndFlush(any(ByteBuf.class));
    }

    @Test
    void levelSyncPacketWhitelistIncludesLecternAndLegacyVehiclePackets() {
        assertTrue(new LecternUpdatePacket().isLevelSyncPacket());
        assertTrue(new MoveEntityAbsolutePacket().isLevelSyncPacket());
        assertFalse(new ClientToServerHandshakePacket().isLevelSyncPacket());
    }

    @Test
    void levelSyncPacketWhitelistIncludesStateMutatingPackets() {
        assertTrue(new SubChunkRequestPacket().isLevelSyncPacket());
        assertTrue(new ClientCacheStatusPacket().isLevelSyncPacket());
        assertTrue(new ClientCacheBlobStatusPacket().isLevelSyncPacket());
        assertTrue(new SetLocalPlayerAsInitializedPacket().isLevelSyncPacket());
        assertTrue(new CommandRequestPacket().isLevelSyncPacket());
        assertTrue(new TextPacket().isLevelSyncPacket());
        assertTrue(new PlayerHotbarPacket().isLevelSyncPacket());
        assertTrue(new BookEditPacket().isLevelSyncPacket());
        assertTrue(new ModalFormResponsePacket().isLevelSyncPacket());
        assertTrue(new ServerboundDataStorePacket().isLevelSyncPacket());
        assertTrue(new ServerboundDataDrivenScreenClosedPacket().isLevelSyncPacket());
        assertTrue(new NPCRequestPacket().isLevelSyncPacket());
        assertTrue(new CommandBlockUpdatePacket().isLevelSyncPacket());
        assertTrue(new ToggleCrafterSlotRequestPacket().isLevelSyncPacket());
        assertTrue(new SetPlayerGameTypePacket().isLevelSyncPacket());
        assertTrue(new AdventureSettingsPacket().isLevelSyncPacket());
        assertTrue(new RequestAbilityPacket().isLevelSyncPacket());
        assertTrue(new EntityEventPacket().isLevelSyncPacket());
        assertTrue(new EmotePacket().isLevelSyncPacket());
        assertTrue(new PlayerSkinPacket().isLevelSyncPacket());
        assertTrue(new MapInfoRequestPacket().isLevelSyncPacket());
        assertTrue(new CraftingEventPacket().isLevelSyncPacket());
        assertTrue(new cn.nukkit.network.protocol.v113.DropItemPacket_v113().isLevelSyncPacket());
        assertTrue(new cn.nukkit.network.protocol.v113.RemoveBlockPacket_v113().isLevelSyncPacket());
        assertTrue(new cn.nukkit.network.protocol.v113.UseItemPacket_v113().isLevelSyncPacket());
        assertTrue(new cn.nukkit.network.protocol.v113.ContainerSetSlotPacket_v113().isLevelSyncPacket());
        assertTrue(new cn.nukkit.network.protocol.v113.CommandStepPacket_v113().isLevelSyncPacket());
        assertTrue(new cn.nukkit.network.protocol.netease.SyncSkinPacket().isLevelSyncPacket());
        assertFalse(new ClientToServerHandshakePacket().isLevelSyncPacket());
    }

    @Test
    void directWritePrefixFailureDoesNotRunSuccessCallback() {
        // 前缀不可用时批次未写出：DIRECT_WRITE 必须看到失败，否则成功回调会在断连后照常执行
        // The batch is never written when the prefix is unavailable: DIRECT_WRITE must observe failure,
        // or the success callback still runs after the disconnect
        SessionFixture fixture = createSession(true);
        stubCompletedFutures(fixture.channel);

        fixture.session.setCompression(CompressionProvider.ZLIB);

        AtomicBoolean callbackRan = new AtomicBoolean();
        fixture.session.sendImmediatePacket(testPacket(), () -> callbackRan.set(true), DIRECT_WRITE);

        assertFalse(callbackRan.get(), "an unwritten packet must not report success to DIRECT_WRITE");
        verify(fixture.channel, never()).writeAndFlush(any(ByteBuf.class));
        assertEquals(SessionLoginPhase.DISCONNECTED, fixture.session.getState().getLogin().getPhase(),
                "the phase set by the prefix close must survive the failure branch");
        assertEquals(UNSUPPORTED_PREFIX_REASON, fixture.session.getState().getLogin().getDisconnectCauseHint(),
                "the failure branch's disconnect must stay a no-op against the prefix close reason");
    }

    /**
     * 用真实 Netty future 替换 mock 的已完成 future：监听器同步触发，防止 mock 吞掉回调掩盖回归。
     * <p>Replaces the mock's completed futures with real Netty ones so listeners fire synchronously
     * and a mock cannot swallow the callback and hide a regression.
     */
    private static void stubCompletedFutures(Channel channel) {
        when(channel.newSucceededFuture()).thenAnswer(call -> {
            DefaultChannelPromise promise = new DefaultChannelPromise(channel, ImmediateEventExecutor.INSTANCE);
            promise.setSuccess();
            return promise;
        });
        when(channel.newFailedFuture(any(Throwable.class))).thenAnswer(call -> {
            DefaultChannelPromise promise = new DefaultChannelPromise(channel, ImmediateEventExecutor.INSTANCE);
            promise.setFailure(call.getArgument(0));
            return promise;
        });
    }

    private static SessionFixture createSession(boolean executeImmediately) {
        return createSession(mock(RakNetInterface.class, RETURNS_DEEP_STUBS), executeImmediately, true, true);
    }

    private static SessionFixture createSession(RakNetInterface server, boolean executeImmediately, boolean channelActive) {
        return createSession(server, executeImmediately, channelActive, true);
    }

    private static SessionFixture createSession(RakNetInterface server, boolean executeImmediately, boolean channelActive, boolean bindPlayer) {
        return createSession(server, executeImmediately, channelActive, bindPlayer, RAKNET_PROTOCOL);
    }

    private static SessionFixture createSession(RakNetInterface server, boolean executeImmediately, boolean channelActive, boolean bindPlayer, int raknetProtocol) {
        EventLoop eventLoop = mock(EventLoop.class);
        ScheduledFuture<?> scheduledFuture = mock(ScheduledFuture.class);
        doReturn(scheduledFuture).when(eventLoop)
                .scheduleAtFixedRate(any(Runnable.class), anyLong(), anyLong(), eq(TimeUnit.MILLISECONDS));
        doReturn(scheduledFuture).when(eventLoop)
                .schedule(any(Runnable.class), anyLong(), eq(TimeUnit.MILLISECONDS));
        if (executeImmediately) {
            doAnswer(invocation -> {
                ((Runnable) invocation.getArgument(0)).run();
                return null;
            }).when(eventLoop).execute(any(Runnable.class));
        }

        ChannelFuture channelFuture = mock(ChannelFuture.class);
        when(channelFuture.addListener(any())).thenReturn(channelFuture);
        RakChildChannel channel = mock(RakChildChannel.class, RETURNS_DEEP_STUBS);
        when(channel.eventLoop()).thenReturn(eventLoop);
        when(channel.config().getProtocolVersion()).thenReturn(raknetProtocol);
        when(channel.isActive()).thenReturn(channelActive);
        when(channel.isOpen()).thenReturn(true);
        when(channel.remoteAddress()).thenReturn(new InetSocketAddress("127.0.0.1", 19132));
        when(channel.writeAndFlush(any(ByteBuf.class))).thenReturn(channelFuture);

        RakNetPlayerSession session = new RakNetPlayerSession(server, channel);

        if (bindPlayer) {
            Player player = mock(Player.class);
            player.protocol = GameVersion.V1_21_130.getProtocol();
            when(player.getGameVersion()).thenReturn(GameVersion.V1_21_130);
            when(player.shouldLogin()).thenReturn(false);
            session.setPlayer(player);
        }
        return new SessionFixture(session, channel, eventLoop, scheduledFuture, session.getPlayer());
    }

    private static void invokeNetworkTick(RakNetPlayerSession session) throws Exception {
        Method method = RakNetPlayerSession.class.getDeclaredMethod("networkTick");
        method.setAccessible(true);
        method.invoke(session);
    }

    private static RakNetInterface createRakNetInterface(cn.nukkit.Server server, Queue<RakNetPlayerSession> sessionCreationQueue,
                                                         Set<RakNetPlayerSession> pendingSessions) throws Exception {
        return createRakNetInterface(server, sessionCreationQueue, pendingSessions, new HashMap<InetSocketAddress, RakNetPlayerSession>());
    }

    private static RakNetInterface createRakNetInterface(cn.nukkit.Server server, Queue<RakNetPlayerSession> sessionCreationQueue,
                                                         Set<RakNetPlayerSession> pendingSessions,
                                                         Map<InetSocketAddress, RakNetPlayerSession> sessions) throws Exception {
        RakNetInterface interfaceUnderTest = mock(RakNetInterface.class, CALLS_REAL_METHODS);
        setField(interfaceUnderTest, "server", server);
        setField(interfaceUnderTest, "sessionCreationQueue", sessionCreationQueue);
        setField(interfaceUnderTest, "pendingSessions", pendingSessions);
        setField(interfaceUnderTest, "sessions", sessions);
        return interfaceUnderTest;
    }

    private static void invokeExpireLoginSessions(RakNetInterface interfaceUnderTest) throws Exception {
        Method method = RakNetInterface.class.getDeclaredMethod("expireLoginSessions");
        method.setAccessible(true);
        method.invoke(interfaceUnderTest);
    }

    private static void setField(Object target, String fieldName, Object value) throws Exception {
        Class<?> owner = target instanceof RakNetPlayerSession ? RakNetPlayerSession.class : RakNetInterface.class;
        Field field = owner.getDeclaredField(fieldName);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static byte[] createLegacyHandshakeBatch() {
        return new byte[]{
                0x01,
                ClientToServerHandshakePacket.NETWORK_ID
        };
    }

    private static byte[] createRequestNetworkSettingsBatch(int protocol) {
        BinaryStream packet = new BinaryStream();
        packet.putUnsignedVarInt(RequestNetworkSettingsPacket.NETWORK_ID & 0xff);
        packet.putInt(protocol);

        BinaryStream batch = new BinaryStream();
        batch.putByteArray(packet.getBuffer());
        return batch.getBuffer();
    }

    private static byte[] createPrefixedResourcePackRequestBatch(int packetCount) throws Exception {
        UUID packId = UUID.fromString("07f9efc2-1a83-4084-88b1-bb20af4a6eb4");
        BinaryStream batch = new BinaryStream();
        for (int i = 0; i < packetCount; i++) {
            ResourcePackChunkRequestPacket request = new ResourcePackChunkRequestPacket();
            request.protocol = GameVersion.V1_21_130.getProtocol();
            request.gameVersion = GameVersion.V1_21_130;
            request.packId = packId;
            request.chunkIndex = i;
            request.encode();
            batch.putByteArray(request.getBuffer());
        }

        byte[] compressed = CompressionProvider.ZLIB_RAW.compress(batch, 7);
        byte[] prefixed = new byte[compressed.length + 1];
        prefixed[0] = CompressionProvider.ZLIB_RAW.getPrefix();
        System.arraycopy(compressed, 0, prefixed, 1, compressed.length);
        return prefixed;
    }

    private static TestPacket testPacket() {
        TestPacket packet = new TestPacket();
        packet.protocol = GameVersion.V1_21_130.getProtocol();
        packet.gameVersion = GameVersion.V1_21_130;
        return packet;
    }

    private static List<DataPacket> testPackets(int count) {
        List<DataPacket> packets = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            packets.add(new TestPacket());
        }
        return packets;
    }

    private record SessionFixture(RakNetPlayerSession session, RakChildChannel channel, EventLoop eventLoop,
                                  ScheduledFuture<?> tickFuture, Player player) {
    }

    private static final class TestPacket extends DataPacket {
        @Override
        public byte pid() {
            return 0;
        }

        @Override
        public void decode() {
        }

        @Override
        public void encode() {
            this.reset();
            this.putByte((byte) 0x7f);
        }
    }

    private static final class LevelSyncTestPacket extends DataPacket {
        @Override
        public byte pid() {
            return 0;
        }

        @Override
        public void decode() {
        }

        @Override
        public void encode() {
        }

        @Override
        public boolean isLevelSyncPacket() {
            return true;
        }
    }

    @Test
    void resourcePackDownloadIsNotTimedOutWhileTransportIsAlive() {
        long timeout = 90_000;
        long start = 0;
        long now = java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(120_000);
        assertFalse(RakNetPlayerSession.isLoginPhaseTimedOut(SessionLoginPhase.RESOURCE_PACK,
                start, start, true, now, (int) timeout));
        assertTrue(RakNetPlayerSession.isLoginPhaseTimedOut(SessionLoginPhase.RESOURCE_PACK,
                start, start, false, now, (int) timeout));
        assertTrue(RakNetPlayerSession.isLoginPhaseTimedOut(SessionLoginPhase.CONNECTED,
                start, start, true, now, (int) timeout));
        long late = RakNetPlayerSession.RESOURCE_PACK_PHASE_MAX_NANOS + 1;
        assertTrue(RakNetPlayerSession.isLoginPhaseTimedOut(SessionLoginPhase.RESOURCE_PACK,
                start, start, true, late, (int) timeout));
    }

    private static final long[] COUNTERS = {0, 1, 127, 128, 255, 256, 65535, 65536,
            0x0102030405060708L, Long.MAX_VALUE, Long.MIN_VALUE, -1};

    @Test
    void keepsKnownLittleEndianVectorAndReceivedTrailer() throws Exception {
        byte[] key = new byte[32];
        for (int i = 0; i < key.length; i++) key[i] = (byte) i;
        RakNetPlayerSession session = session(key);
        Field localField = RakNetPlayerSession.class.getDeclaredField("CHECKSUM_LOCAL");
        localField.setAccessible(true);
        byte[] receivedTrailer = ((ThreadLocal<byte[]>) localField.get(null)).get();
        Arrays.fill(receivedTrailer, (byte) 0xa5);
        byte[] expectedTrailer = receivedTrailer.clone();
        ByteBuf payload = Unpooled.wrappedBuffer(new byte[]{0, 127, (byte) 128, (byte) 255, 1, 2, 3});
        try {
            byte[] actual = calculate(session, 0x0102030405060708L, payload);
            assertEquals("4fd7df1ec998997f", HexFormat.of().formatHex(actual));
            assertArrayEquals(expectedTrailer, receivedTrailer,
                    "incoming verification must keep its received trailer after calculating the expected one");
            actual[0] ^= (byte) 0xff;
            assertEquals("4fd7df1ec998997f", HexFormat.of().formatHex(calculate(session, 0x0102030405060708L, payload)));
        } finally {
            payload.release();
        }
    }

    @Test
    void matchesIndependentDigestForCountersAndBufferViewsOnIndependentThreads() throws Exception {
        var threads = Executors.newFixedThreadPool(3);
        try {
            var futures = new java.util.ArrayList<java.util.concurrent.Future<?>>();
            for (int task = 0; task < 6; task++) {
                final int seed = task;
                futures.add(threads.submit(() -> {
                    try {
                        Random random = new Random(seed);
                        byte[] key = new byte[32];
                        random.nextBytes(key);
                        RakNetPlayerSession session = session(key);
                        for (int length : new int[]{0, 1, 7, 8, 31, 256, 1025}) {
                            byte[] bytes = new byte[length];
                            random.nextBytes(bytes);
                            for (boolean direct : new boolean[]{false, true}) {
                                ByteBuf backing = direct ? Unpooled.directBuffer(length + 13) : Unpooled.buffer(length + 13);
                                try {
                                    backing.writeZero(5).writeBytes(bytes).writeZero(8);
                                    ByteBuf payload = backing.slice(2, length + 3).readerIndex(3);
                                    int reader = payload.readerIndex();
                                    int writer = payload.writerIndex();
                                    for (long counter : COUNTERS) {
                                        MessageDigest digest = MessageDigest.getInstance("SHA-256");
                                        digest.update(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(counter).array());
                                        digest.update(bytes);
                                        digest.update(key);
                                        assertArrayEquals(Arrays.copyOf(digest.digest(), 8), calculate(session, counter, payload));
                                        assertEquals(reader, payload.readerIndex());
                                        assertEquals(writer, payload.writerIndex());
                                        assertEquals(1, backing.refCnt());
                                    }
                                } finally {
                                    backing.release();
                                }
                            }
                        }
                    } catch (Exception e) {
                        throw new AssertionError(e);
                    }
                }));
            }
            for (var future : futures) future.get();
        } finally {
            threads.shutdownNow();
        }
    }

    private static RakNetPlayerSession session(byte[] key) throws Exception {
        RakNetPlayerSession session = mock(RakNetPlayerSession.class, CALLS_REAL_METHODS);
        Field field = RakNetPlayerSession.class.getDeclaredField("encryptionKey");
        field.setAccessible(true);
        field.set(session, new SecretKeySpec(key, "AES"));
        return session;
    }

    private static byte[] calculate(RakNetPlayerSession session, long counter, ByteBuf payload) throws Exception {
        Method method = RakNetPlayerSession.class.getDeclaredMethod("calculateChecksum", long.class, ByteBuf.class);
        method.setAccessible(true);
        return (byte[]) method.invoke(session, counter, payload);
    }
}
