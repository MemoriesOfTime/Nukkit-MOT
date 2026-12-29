package cn.nukkit.network;

import cn.nukkit.Player;
import cn.nukkit.Server;
import cn.nukkit.event.player.PlayerCreationEvent;
import cn.nukkit.event.server.QueryRegenerateEvent;
import cn.nukkit.network.protocol.ProtocolInfo;
import cn.nukkit.network.proxy.ProxyProtocolHandler;
import cn.nukkit.network.session.NetworkPlayerSession;
import cn.nukkit.network.session.RakNetPlayerSession;
import cn.nukkit.utils.Utils;
import io.netty.bootstrap.ServerBootstrap;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.PooledByteBufAllocator;
import io.netty.buffer.Unpooled;
import io.netty.channel.*;
import io.netty.channel.epoll.Epoll;
import io.netty.channel.epoll.EpollDatagramChannel;
import io.netty.channel.epoll.EpollIoHandler;
import io.netty.channel.nio.NioIoHandler;
import io.netty.channel.socket.DatagramChannel;
import io.netty.channel.socket.DatagramPacket;
import io.netty.channel.socket.nio.NioDatagramChannel;
import io.netty.util.internal.PlatformDependent;
import lombok.extern.log4j.Log4j2;
import org.cloudburstmc.netty.channel.raknet.RakChannelFactory;
import org.cloudburstmc.netty.channel.raknet.RakChildChannel;
import org.cloudburstmc.netty.channel.raknet.RakConstants;
import org.cloudburstmc.netty.channel.raknet.config.RakChannelOption;
import org.cloudburstmc.netty.channel.raknet.packet.RakDatagramPacket;
import org.cloudburstmc.netty.handler.codec.raknet.common.RakSessionCodec;
import org.cloudburstmc.netty.handler.codec.raknet.server.RakServerRateLimiter;

import java.lang.reflect.Constructor;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

/**
 * @author MagicDroidX
 * Nukkit Project
 */
@Log4j2
public class RakNetInterface implements AdvancedSourceInterface {

    static final int MAX_INBOUND_PACKETS_PER_INTERFACE_TICK = 2048;
    static final long MAX_INBOUND_BYTES_PER_INTERFACE_TICK = 6L * 1024L * 1024L;

    private final Server server;
    private Network network;

    private final Channel channel;
    private final Channel ipv6Channel;
    private final EventLoopGroup eventLoopGroup;
    private final Map<InetSocketAddress, RakNetPlayerSession> sessions = new ConcurrentHashMap<>();
    private final Queue<RakNetPlayerSession> sessionCreationQueue = PlatformDependent.newMpscQueue();
    private final Set<RakNetPlayerSession> pendingSessions = Collections.newSetFromMap(new ConcurrentHashMap<>());

    private final long serverId = ThreadLocalRandom.current().nextLong();
    private int inboundRoundRobinCursor;
    private RakNetPlayerSession.InboundDrainCursor inboundDrainCursor;

    public RakNetInterface(Server server) {
        this.server = server;

        boolean disableNative = Boolean.parseBoolean(System.getProperty("disableNativeEventLoop"));

        Transport transport;
        if (!disableNative && Epoll.isAvailable()) {
            transport = new Transport(EpollDatagramChannel.class, EpollIoHandler.newFactory());
        } else {
            transport = new Transport(NioDatagramChannel.class, NioIoHandler.newFactory());
        }

        this.eventLoopGroup = new MultiThreadIoEventLoopGroup(Runtime.getRuntime().availableProcessors(), transport.ioHandlerFactory);

        ServerBootstrap bootstrap = new ServerBootstrap()
                .channelFactory(RakChannelFactory.server(transport.datagramChannel))
                .group(this.eventLoopGroup)
                // 网络缓冲池化：全局默认 io.netty.allocator.type=unpooled 会让每个数据报/发送批次注册 Cleaner，
                // 在事件循环间形成全局锁；RakNet 会话配置把未知选项委托给底层通道，在服务端通道设定即可覆盖收发。
                // Pooled network buffers: the unpooled default registers a Cleaner per datagram/batch and forms a
                // global lock across event loops; RakNet session configs delegate unknown options, so one set here covers both directions.
                .option(ChannelOption.ALLOCATOR, PooledByteBufAllocator.DEFAULT)
                .option(RakChannelOption.RAK_GUID, this.serverId)
                .option(RakChannelOption.RAK_SUPPORTED_PROTOCOLS, new int[]{8, 9, 10, 11})
                .childOption(RakChannelOption.RAK_ORDERING_CHANNELS, 1)
                .option(RakChannelOption.RAK_SERVER_COOKIE_MODE, this.server.rakCookieMode)
                .option(RakChannelOption.RAK_PACKET_LIMIT, this.server.rakPacketLimit)
                // Nukkit validates, strips, and remaps Proxy Protocol datagrams in ProxyProtocolHandler.
                // Keep RakNet's built-in handler disabled to avoid decoding the same header twice.
                .option(RakChannelOption.RAK_PROXY_PROTOCOL, false)
                .handler(new ChannelInitializer<>() {
                    @Override
                    protected void initChannel(Channel channel) {
                        if (server.enableProxyProtocol) {
                            Channel proxyProtocolChannel = channel.parent();
                            if (proxyProtocolChannel == null) {
                                log.warn("Proxy Protocol handler is falling back to RakServerChannel pipeline; outbound proxy remapping may be unavailable");
                                proxyProtocolChannel = channel;
                            }
                            proxyProtocolChannel.pipeline().addFirst("proxy-protocol-policy", new ProxyProtocolHandler(server.proxyProtocolWhitelist));
                        }
                        if (server.getPropertyBoolean("enable-query", true)) {
                            channel.pipeline().addLast("query-handler", new SimpleChannelInboundHandler<DatagramPacket>() {
                                @Override
                                protected void channelRead0(ChannelHandlerContext ctx, DatagramPacket packet) {
                                    server.handlePacket(packet.sender(), packet.content());
                                }
                            });
                        }
                    }
                })
                .childHandler(new ChannelInitializer<>() {
                    @Override
                    protected void initChannel(Channel channel) {
                        RakChildChannel child = (RakChildChannel) channel;
                        ChannelPipeline pipeline = child.rakPipeline();
                        pipeline.addBefore(RakSessionCodec.NAME, "mot-retransmission-timeout",
                                new RetransmissionTimeout(pipeline.get(RakSessionCodec.class)));
                        RakNetPlayerSession nukkitSession = new RakNetPlayerSession(RakNetInterface.this, child);
                        RakNetInterface.this.pendingSessions.add(nukkitSession);
                        channel.pipeline().addLast("nukkit-handler", nukkitSession);
                    }
                });

        String address = this.server.getIp().isBlank() ? "0.0.0.0" : this.server.getIp();

        Channel v4Channel = null;
        Channel v6Channel = null;
        try {
            ChannelFuture v4Future = bootstrap.bind(address, this.server.getPort()).awaitUninterruptibly();
            if (!v4Future.isSuccess()) {
                throw new RuntimeException("Failed to bind IPv4 listener on " + address + ":" + this.server.getPort(), v4Future.cause());
            }
            v4Channel = v4Future.channel();
            addLocalhostExceptions(v4Channel);

            if (this.server.isIpv6Enabled()) {
                String ipv6Address = this.server.getIpv6Address().isBlank() ? "::" : this.server.getIpv6Address();
                ChannelFuture v6Future = bootstrap.bind(ipv6Address, this.server.getIpv6Port()).awaitUninterruptibly();
                if (!v6Future.isSuccess()) {
                    throw new RuntimeException("Failed to bind IPv6 listener on [" + ipv6Address + "]:" + this.server.getIpv6Port(), v6Future.cause());
                }
                v6Channel = v6Future.channel();
                addLocalhostExceptions(v6Channel);
            }
        } catch (RuntimeException e) {
            closeQuietly(v4Channel);
            closeQuietly(v6Channel);
            this.eventLoopGroup.shutdownGracefully();
            throw e;
        }
        this.channel = v4Channel;
        this.ipv6Channel = v6Channel;
    }

    /**
     * 重发会改序号，过早重发会让每次确认都失效。独立的 ping 能在可靠队列停滞时更新往返时间。
     * <p>
     * Resends change the sequence number and invalidate late ACKs. Ping still advances when the reliable queue stalls.
     */
    static final class RetransmissionTimeout extends ChannelOutboundHandlerAdapter {
        private final RakSessionCodec session;

        RetransmissionTimeout(RakSessionCodec session) {
            this.session = session;
        }

        @Override
        public void write(ChannelHandlerContext ctx, Object message, ChannelPromise promise) {
            if (message instanceof RakDatagramPacket datagram && datagram.getNextSend() > 0) {
                long ping = Math.min(session.getPing(), RakConstants.CC_MAXIMUM_THRESHOLD);
                long timeout = Math.min(2 * ping + RakConstants.CC_ADDITIONAL_VARIANCE, RakConstants.CC_MAXIMUM_THRESHOLD);
                long deadline = datagram.getSendTime() + timeout;
                if (deadline > datagram.getNextSend()) datagram.setNextSend(deadline);
            }
            ctx.write(message, promise);
        }
    }

    private static void closeQuietly(Channel channel) {
        if (channel != null) {
            channel.close().awaitUninterruptibly();
        }
    }

    private static void addLocalhostExceptions(Channel channel) {
        try {
            RakServerRateLimiter rakServerRateLimiter = channel.pipeline().get(RakServerRateLimiter.class);
            if (rakServerRateLimiter == null) {
                return;
            }
            rakServerRateLimiter.addException(InetAddress.getLocalHost());
            rakServerRateLimiter.addException(InetAddress.getByName("127.0.0.1"));
            rakServerRateLimiter.addException(InetAddress.getByName("::1"));
        } catch (UnknownHostException e) {
            log.error("Failed to add localhost to exception list", e);
        }
    }

    @Override
    public void setNetwork(Network network) {
        this.network = network;
    }

    /**
     * 底层 UDP 监听 channel（RakServerChannel 的 parent，IPv4 在前、IPv6 监听存在时在后），
     * 供 NetherNet 共用端口时挂中继分流器。
     * The raw UDP listener channels (the RakServerChannel parents, IPv4 first, then the IPv6
     * listener when present), for the NetherNet relay to hook its demultiplexer onto.
     */
    public List<Channel> getDatagramChannels() {
        List<Channel> channels = new ArrayList<>(2);
        if (this.channel != null && this.channel.parent() != null) {
            channels.add(this.channel.parent());
        }
        if (this.ipv6Channel != null && this.ipv6Channel.parent() != null) {
            channels.add(this.ipv6Channel.parent());
        }
        return channels;
    }

    @Override
    public boolean process() {
        this.expireLoginSessions();

        RakNetPlayerSession session;
        while ((session = this.sessionCreationQueue.poll()) != null) {
            this.pendingSessions.remove(session);
            if (session.getDisconnectReason() != null || !session.getChannel().isActive()) {
                this.clearProxyProtocolMapping(session);
                continue;
            }
            InetSocketAddress address = session.getChannel().remoteAddress();
            try {
                PlayerCreationEvent event = new PlayerCreationEvent(this, Player.class, Player.class, null, address);
                this.server.getPluginManager().callEvent(event);

                this.sessions.put(event.getSocketAddress(), session);

                Constructor<? extends Player> constructor = event.getPlayerClass().getConstructor(SourceInterface.class, Long.class, InetSocketAddress.class);
                session.getState().getConnection().setPlayerCreatedNanos(System.nanoTime());
                Player player = constructor.newInstance(this, event.getClientId(), event.getSocketAddress());
                session.getState().getConnection().setPlayerCreated(true);
                player.raknetProtocol = session.getChannel().config().getProtocolVersion();
                session.setPlayer(player);
                this.server.addPlayer(address, player);
            } catch (Exception e) {
                Server.getInstance().getLogger().error("Failed to create Player", e);
                session.disconnect("Internal Server Error");
                this.sessions.remove(address);
            }
        }

        List<RakNetPlayerSession> activeSessions = new ArrayList<>(this.sessions.size());
        Iterator<RakNetPlayerSession> iterator = this.sessions.values().iterator();
        while (iterator.hasNext()) {
            RakNetPlayerSession nukkitSession = iterator.next();
            Player player = nukkitSession.getPlayer();
            if (nukkitSession.getDisconnectReason() != null) {
                try {
                    player.close(player.getLeaveMessage(), nukkitSession.getDisconnectReason(), false);
                } catch (Exception e) {
                    player.getNetworkSession().disconnect("Internal error");
                    log.error("Exception closing player " + player.getName(), e);
                }
                this.clearProxyProtocolMapping(nukkitSession);
                iterator.remove();
            } else {
                activeSessions.add(nukkitSession);
            }
        }
        this.drainInboundFairly(activeSessions);
        return true;
    }

    void drainInboundFairly(List<RakNetPlayerSession> activeSessions) {
        if (activeSessions.isEmpty()) {
            this.inboundRoundRobinCursor = 0;
            return;
        }
        int size = activeSessions.size();
        int start = Math.floorMod(this.inboundRoundRobinCursor, size);
        int remainingPackets = MAX_INBOUND_PACKETS_PER_INTERFACE_TICK;
        long remainingBytes = MAX_INBOUND_BYTES_PER_INTERFACE_TICK;
        RakNetPlayerSession.InboundDrainCursor cursor = this.inboundDrainCursor;
        if (cursor == null) {
            cursor = this.inboundDrainCursor = new RakNetPlayerSession.InboundDrainCursor();
        }
        int visited = 0;
        while (visited < size && remainingPackets > 0 && remainingBytes > 0L) {
            RakNetPlayerSession nukkitSession = activeSessions.get((start + visited) % size);
            if (nukkitSession.getClass() == RakNetPlayerSession.class) {
                nukkitSession.serverTick(remainingPackets, remainingBytes, cursor);
                remainingPackets -= cursor.packets;
                remainingBytes -= cursor.bytes;
            } else {
                // Preserve the existing two-argument override on custom sessions.
                RakNetPlayerSession.InboundDrain drained =
                        nukkitSession.serverTick(remainingPackets, remainingBytes);
                remainingPackets -= drained.packets();
                remainingBytes -= drained.bytes();
            }
            visited++;
        }
        this.inboundRoundRobinCursor = (start + (visited < size ? visited : 1)) % size;
    }

    public void queueSessionForPlayerCreation(RakNetPlayerSession session) {
        session.getState().getConnection().setQueuedForPlayerCreation(true);
        session.getState().getConnection().setQueuedForPlayerCreationNanos(System.nanoTime());
        this.pendingSessions.add(session);
        this.sessionCreationQueue.offer(session);
    }

    @Override
    public int getNetworkLatency(Player player) {
        return (int) player.getNetworkSession().getPing();
    }

    @Override
    public NetworkPlayerSession getSession(InetSocketAddress address) {
        return this.sessions.get(address);
    }

    @Override
    public void close(Player player) {
        this.close(player, "unknown reason");
    }

    @Override
    public void close(Player player, String reason) {
        NetworkPlayerSession playerSession = this.getSession(player.getSocketAddress());
        if (playerSession != null) {
            playerSession.disconnect(reason);
        }
    }

    @Override
    public void shutdown() {
        this.pendingSessions.forEach(session -> session.disconnect("Shutdown"));
        this.sessions.values().forEach(session -> session.disconnect("Shutdown"));
        this.channel.close().awaitUninterruptibly();
        if (this.ipv6Channel != null) {
            this.ipv6Channel.close().awaitUninterruptibly();
        }
        this.eventLoopGroup.shutdownGracefully();
    }

    @Override
    public void emergencyShutdown() {
        this.pendingSessions.forEach(session -> session.disconnect("Shutdown"));
        this.sessions.values().forEach(session -> session.disconnect("Shutdown"));
        this.channel.close().awaitUninterruptibly();
        if (this.ipv6Channel != null) {
            this.ipv6Channel.close().awaitUninterruptibly();
        }
        this.eventLoopGroup.shutdownGracefully();
    }

    @Override
    public void blockAddress(InetAddress address) {
        blockAddressOnChannel(this.channel, address, 100, TimeUnit.DAYS);
        blockAddressOnChannel(this.ipv6Channel, address, 100, TimeUnit.DAYS);
    }

    @Override
    public void blockAddress(InetAddress address, int timeout) {
        blockAddressOnChannel(this.channel, address, timeout, TimeUnit.SECONDS);
        blockAddressOnChannel(this.ipv6Channel, address, timeout, TimeUnit.SECONDS);
    }

    @Override
    public void unblockAddress(InetAddress address) {
        unblockAddressOnChannel(this.channel, address);
        unblockAddressOnChannel(this.ipv6Channel, address);
    }

    private static void blockAddressOnChannel(Channel channel, InetAddress address, long timeout, TimeUnit timeUnit) {
        if (channel == null) {
            return;
        }
        RakServerRateLimiter limiter = channel.pipeline().get(RakServerRateLimiter.class);
        if (limiter != null) {
            limiter.blockAddress(new InetSocketAddress(address, 0), timeout, timeUnit);
        }
    }

    private static void unblockAddressOnChannel(Channel channel, InetAddress address) {
        if (channel == null) {
            return;
        }
        RakServerRateLimiter limiter = channel.pipeline().get(RakServerRateLimiter.class);
        if (limiter != null) {
            limiter.unblockAddress(new InetSocketAddress(address, 0));
        }
    }

    private void expireLoginSessions() {
        int timeoutMillis = this.server.networkLoginTimeoutMilliseconds;

        // Always clean up disconnected pending sessions and expire stale pending sessions.
        long nowNanos = System.nanoTime();
        this.pendingSessions.removeIf(session -> {
            if (session.getDisconnectReason() != null || !session.getChannel().isOpen()) {
                this.clearProxyProtocolMapping(session);
                return true;
            }
            if (timeoutMillis <= 0) {
                return false;
            }
            if (!session.isPendingLoginTimedOut(nowNanos, timeoutMillis)) {
                return false;
            }

            log.warn("Disconnecting timed out pending session {} in phase {}", session.getChannel().remoteAddress(), session.getState().getLogin().getPhase());
            session.disconnect("disconnectionScreen.timeout");
            this.clearProxyProtocolMapping(session);
            return true;
        });

        if (timeoutMillis <= 0) {
            return;
        }

        for (RakNetPlayerSession session : this.sessions.values()) {
            if (session.getDisconnectReason() != null || !session.isLoginPhaseTimedOut(nowNanos, timeoutMillis)) {
                continue;
            }
            log.warn("Disconnecting timed out session {} in phase {}", session.getChannel().remoteAddress(), session.getState().getLogin().getPhase());
            session.disconnect("disconnectionScreen.timeout");
        }
    }

    private void clearProxyProtocolMapping(RakNetPlayerSession session) {
        // In dual-stack mode the session may belong to either the IPv4 or IPv6 listener.
        // Prefer the IPv6 listener when the session's parent channel matches it; otherwise
        // fall back to the IPv4 channel. This also keeps tests working, since they inject
        // the mocked handler via the "channel" field rather than the session parent chain.
        Channel parentChannel = session.getChannel().parent();
        Channel owningChannel = parentChannel == this.ipv6Channel ? this.ipv6Channel : this.channel;
        if (owningChannel == null) {
            return;
        }
        ProxyProtocolHandler proxyProtocolHandler = getProxyProtocolHandler(owningChannel);
        if (proxyProtocolHandler == null) {
            return;
        }
        proxyProtocolHandler.clearMappingByRealAddress(session.getChannel().remoteAddress());
    }

    private static ProxyProtocolHandler getProxyProtocolHandler(Channel channel) {
        ChannelPipeline pipeline = channel.pipeline();
        ProxyProtocolHandler proxyProtocolHandler = pipeline != null ? pipeline.get(ProxyProtocolHandler.class) : null;
        if (proxyProtocolHandler != null || channel.parent() == null) {
            return proxyProtocolHandler;
        }

        ChannelPipeline parentPipeline = channel.parent().pipeline();
        return parentPipeline != null ? parentPipeline.get(ProxyProtocolHandler.class) : null;
    }

    @Override
    public void sendRawPacket(InetSocketAddress socketAddress, ByteBuf payload) {
        Channel channel = (this.ipv6Channel != null && socketAddress.getAddress() instanceof Inet6Address)
                ? this.ipv6Channel
                : this.channel;
        channel.write(new DatagramPacket(payload, socketAddress));
    }

    @Override
    public void setName(String name) {
        QueryRegenerateEvent info = this.server.getQueryInformation();
        String[] names = name.split("!@#"); // Split double names within the program
        String motd = Utils.rtrim(names[0].replace(";", "\\;"), '\\');
        String subMotd = names.length > 1 ? Utils.rtrim(names[1].replace(";", "\\;"), '\\') : "";
        String ipv4Port = Integer.toString(this.server.getPort());
        String ipv6Port = Integer.toString(this.ipv6Channel != null ? this.server.getIpv6Port() : this.server.getPort());
        StringJoiner joiner = new StringJoiner(";", "", ";")
                .add("MCPE")
                .add(motd)
                .add(Integer.toString(ProtocolInfo.CURRENT_PROTOCOL))
                .add(ProtocolInfo.MINECRAFT_VERSION_NETWORK)
                .add(Integer.toString(info.getPlayerCount()))
                .add(Integer.toString(info.getMaxPlayerCount()))
                .add(Long.toString(this.serverId))
                .add(subMotd)
                .add(this.server.getDefaultGamemode() == 1 ? "Creative" : "Survival")
                .add("1") // not nintendo limited
                .add(ipv4Port) // ipv4 port
                .add(ipv6Port); // ipv6 port

        byte[] advertisement = joiner.toString().getBytes(StandardCharsets.UTF_8);

        this.channel.config().setOption(RakChannelOption.RAK_ADVERTISEMENT, Unpooled.wrappedBuffer(advertisement));
        if (this.ipv6Channel != null) {
            this.ipv6Channel.config().setOption(RakChannelOption.RAK_ADVERTISEMENT, Unpooled.wrappedBuffer(advertisement));
        }
    }

    public Network getNetwork() {
        return this.network;
    }

    private static class Transport {

        private final Class<? extends DatagramChannel> datagramChannel;
        private final IoHandlerFactory ioHandlerFactory;

        private Transport(Class<? extends DatagramChannel> datagramChannel, IoHandlerFactory ioHandlerFactory) {
            this.datagramChannel = datagramChannel;
            this.ioHandlerFactory = ioHandlerFactory;
        }
    }

}
