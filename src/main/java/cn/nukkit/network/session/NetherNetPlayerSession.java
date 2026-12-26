package cn.nukkit.network.session;

import cn.nukkit.Nukkit;
import cn.nukkit.Player;
import cn.nukkit.Server;
import cn.nukkit.network.CompressionProvider;
import cn.nukkit.network.NetherNetInterface;
import cn.nukkit.network.Network;
import cn.nukkit.network.protocol.BatchPacket;
import cn.nukkit.network.protocol.DataPacket;
import cn.nukkit.network.protocol.DisconnectPacket;
import cn.nukkit.network.protocol.ProtocolInfo;
import cn.nukkit.network.session.login.NetworkSessionState;
import cn.nukkit.network.session.login.SessionLoginContext;
import cn.nukkit.network.session.login.SessionLoginPhase;
import cn.nukkit.plugin.InternalPlugin;
import cn.nukkit.utils.BinaryStream;
import com.google.common.base.Preconditions;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.PooledByteBufAllocator;
import io.netty.channel.ChannelFuture;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.util.internal.PlatformDependent;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import lombok.extern.log4j.Log4j2;
import org.apache.logging.log4j.message.FormattedMessage;
import org.cloudburstmc.netty.channel.nethernet.NetherNetChildChannel;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.*;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * NetherNet（WebRTC）传输承载的玩家会话。
 * <p>
 * 每个装配完成的数据通道消息即一个 batch，内容与 RakNet {@code 0xFE} 帧后的字节一致（协商后带压缩前缀）；
 * DTLS 已加密，Bedrock 加密握手在此永不启用。
 * <p>
 * Adapted from PowerNukkitX NetherNet support and RakNetPlayerSession.
 */
@Log4j2
public class NetherNetPlayerSession extends SimpleChannelInboundHandler<ByteBuf> implements NetworkPlayerSession {

    /** NetherNet clients are all on the newest RakNet protocol revision. */
    public static final int RAKNET_PROTOCOL = 11;

    private final NetherNetInterface server;
    private final NetherNetChildChannel channel;

    private final Queue<DataPacket> inbound = PlatformDependent.newSpscQueue();
    private final InboundBatchBacklog inboundBacklog = new InboundBatchBacklog();
    private final AtomicInteger queuedInboundPackets = new AtomicInteger();
    private final AtomicLong queuedInboundBytes = new AtomicLong();
    private final Queue<DataPacket> outbound = PlatformDependent.newMpscQueue();
    private final ScheduledFuture<?> tickFuture;
    private final NetworkSessionState state = new NetworkSessionState();

    private Player player;
    /** 事件循环线程写、主线程读，跨线程可见性必需。 Written on the event loop, read by the main thread. */
    private volatile String disconnectReason = null;
    /**
     * 传输激活过又失活即远端关闭。NetherNetChannel 感知远端关闭时先置 inactive 再 close()，
     * Netty 的 close 记账（wasActive=false）不会补发 channelInactive，须自行感知（见 networkTick）。
     * A once-active channel going inactive is a remote close: the library flips inactive before
     * close(), so Netty never fires channelInactive and the session must notice on its own.
     */
    private volatile boolean transportWasActive;
    // Set once at login: whether the login chain's identity key matched the key this transport's
    // signaling assertion proved, over the DTLS fingerprints of this very connection.
    private volatile boolean identityKeyBound;

    private CompressionProvider compressionIn;
    private CompressionProvider compressionOut;
    private boolean compressionInitialized;
    /** 已因缺少压缩前缀断开；置位后不再为每个 batch 记一次失败。 Set once the session closed for a missing prefix, so later batches stay quiet. */
    private boolean prefixUnavailableClosed;

    private final ArrayDeque<Long> malformedBatches = new ArrayDeque<>();
    private long lastMalformedLogNanos;
    private long lastInboundThrottleLogNanos;
    private long throttledInboundBatches;
    private volatile boolean inboundThrottled;
    private double ingressBatchTokens = RakNetPlayerSession.MAX_INGRESS_BATCH_TOKENS;
    private double ingressCompressedBytes = RakNetPlayerSession.MAX_INGRESS_COMPRESSED_BYTES;
    private double ingressDecodeBytes = RakNetPlayerSession.MAX_INGRESS_DECODE_BYTES;
    private double ingressFrameTokens = RakNetPlayerSession.MAX_INGRESS_FRAME_TOKENS;
    private long lastIngressRefillNanos;

    public NetherNetPlayerSession(NetherNetInterface server, NetherNetChildChannel channel) {
        this.server = server;
        this.channel = channel;
        this.tickFuture = channel.eventLoop().scheduleAtFixedRate(this::networkTick, 0, 20, TimeUnit.MILLISECONDS);
        // 关闭完成即置 disconnectReason：channelInactive 因上述时序不可靠，closeFuture 是可靠信号源
        // The completed close marks the session disconnected: channelInactive is unreliable here,
        // while the close future always fires
        channel.closeFuture().addListener(future -> this.disconnect("transport:closed_by_remote_peer"));

        // RakNet 协议 11：NetworkSettings 协商前 batch 以原始格式到达
        // RakNet protocol 11: batches arrive raw until NetworkSettings negotiates compression
        this.compressionIn = CompressionProvider.NONE;
        this.compressionOut = CompressionProvider.NONE;

        long acceptedAt = System.nanoTime();
        this.lastIngressRefillNanos = acceptedAt;
        this.state.getConnection().setSessionCreatedNanos(acceptedAt);
        this.state.getConnection().setChildChannelAcceptedNanos(acceptedAt);
        this.state.getConnection().setRemoteAddress(String.valueOf(this.clientAddress()));
        this.state.getProtocol().setRaknetProtocol(RAKNET_PROTOCOL);
        this.state.getSecurity().setCompressionIn(this.compressionIn);
        this.state.getSecurity().setCompressionOut(this.compressionOut);
        this.state.getSecurity().setCompressionInitialized(false);
        this.state.getSecurity().setPrefixedCompression(true);
    }

    @Override
    protected void channelRead0(ChannelHandlerContext channelHandlerContext, ByteBuf payload) throws Exception {
        if (this.disconnectReason != null) {
            return;
        }
        int len = payload.readableBytes();
        if (len > RakNetPlayerSession.MAX_INBOUND_WIRE_BYTES) {
            log.warn("[{}] Closing session: inbound message of {} bytes exceeds hard limit {}",
                    this.playerLabel(), len, RakNetPlayerSession.MAX_INBOUND_WIRE_BYTES);
            this.disconnect("Too big packet");
            this.channel.close();
            return;
        }

        long ingressNowNanos = System.nanoTime();
        if (!this.reserveWireIngressBudget(len, ingressNowNanos)) {
            this.rejectWireIngress(len);
            return;
        }

        boolean ci = this.shouldUsePrefixedCompression();
        CompressionProvider receivedCompression = this.compressionIn;

        // Recovered consumer capacity may free a full retained backlog before admission.
        this.drainDeferredInbound();
        if (this.disconnectReason != null) return;
        int payloadBytes = len;
        if (!this.inboundBacklog.canOffer(payloadBytes)) {
            this.rejectInboundBacklog(payloadBytes);
            return;
        }
        byte[] packetBuffer = new byte[payloadBytes];
        payload.readBytes(packetBuffer);
        if (!this.inboundBacklog.offer(packetBuffer, ci, receivedCompression)) {
            // Disconnect may close the backlog while the event loop copies this frame.
            return;
        }
        this.drainDeferredInbound();
    }

    @Override
    public void channelActive(ChannelHandlerContext ctx) throws Exception {
        if (!this.state.getConnection().isQueuedForPlayerCreation()) {
            this.server.queueSessionForPlayerCreation(this);
        }
        super.channelActive(ctx);
    }

    @Override
    public void channelInactive(ChannelHandlerContext ctx) {
        this.disconnect("transport:closed_by_remote_peer");
    }

    @Override
    public void disconnect(String reason) {
        if (this.disconnectReason != null) {
            return;
        }

        this.disconnectReason = reason;
        this.inboundBacklog.close();
        this.state.getLogin().setDisconnectCauseHint(reason);
        this.state.getLogin().setPhase(SessionLoginPhase.DISCONNECTED);
        if (this.tickFuture != null) {
            this.tickFuture.cancel(false);
        }

        // 稍作延迟，确保断连消息送达后再关闭
        // Give it a short time to make sure the disconnect message is delivered
        this.channel.eventLoop().schedule(() -> this.channel.close(), 10, TimeUnit.MILLISECONDS);
    }

    @Override
    public void sendPacket(DataPacket packet) {
        if (!this.channel.isActive()) {
            return;
        }
        this.outbound.offer(packet);
    }

    @Override
    public void sendImmediatePacket(DataPacket packet, Runnable callback, ImmediatePacketMode mode) {
        if (!this.channel.isActive()) {
            return;
        }

        switch (mode) {
            case QUEUED_FLUSH -> {
                this.sendPacket(packet);
                this.channel.eventLoop().execute(() -> {
                    this.networkTick();
                    callback.run();
                });
            }
            case DIRECT_WRITE -> this.channel.eventLoop().execute(() -> {
                try {
                    packet.tryEncode();
                    ChannelFuture future = this.sendSinglePacketNow(packet);
                    future.addListener(result -> {
                        if (result.isSuccess()) {
                            callback.run();
                        } else {
                            log.warn("Failed to send direct packet {} to {}",
                                    packet.getClass().getSimpleName(), this.clientAddress(), result.cause());
                            this.disconnect("Internal Server Error");
                        }
                    });
                } catch (Throwable throwable) {
                    log.warn("Failed to prepare direct packet {} for {}",
                            packet.getClass().getSimpleName(), this.clientAddress(), throwable);
                    this.disconnect("Internal Server Error");
                }
            });
        }
    }

    private void networkTick() {
        if (!this.channel.isActive()) {
            // 激活过的会话失活即远端关闭；未激活过的（握手期）交给登录超时，勿在此误杀
            // Inactive after once active is a remote close; never-active sessions belong to the
            // login timeout instead
            if (this.transportWasActive) {
                this.disconnect("transport:closed_by_remote_peer");
            }
            return;
        }
        this.transportWasActive = true;

        try {
            this.drainDeferredInbound();
            List<DataPacket> toBatch = new ObjectArrayList<>();
            DataPacket packet;
            while ((packet = this.outbound.poll()) != null) {
                if (packet instanceof DisconnectPacket) {
                    packet.tryEncode();
                    BinaryStream batched = new BinaryStream();
                    byte[] buf = packet.getBuffer();
                    batched.putUnsignedVarInt(buf.length);
                    batched.put(buf);

                    try {
                        this.sendPacket(this.compressionOut.compress(batched, Server.getInstance().networkCompressionLevel));
                    } catch (Exception e) {
                        log.error("Unable to compress disconnect packet", e);
                    }
                    return; // Disconnected
                } else if (packet instanceof BatchPacket) {
                    if (!toBatch.isEmpty()) {
                        this.sendPackets(toBatch);
                        toBatch.clear();
                    }

                    this.sendPacket(((BatchPacket) packet).payload);
                } else {
                    toBatch.add(packet);
                }
            }

            if (!toBatch.isEmpty()) {
                this.sendPackets(toBatch);
            }
        } catch (Throwable e) {
            log.error("[{}] Failed to tick NetherNetPlayerSession", this.clientAddress(), e);
        }
    }

    public RakNetPlayerSession.InboundDrain serverTick(int packetBudget, long byteBudget) {
        DataPacket packet;
        int handled = 0;
        long handledBytes = 0L;
        int allowedPackets = Math.min(RakNetPlayerSession.MAX_INBOUND_PACKETS_PER_SERVER_TICK, Math.max(packetBudget, 0));
        long allowedBytes = Math.min(RakNetPlayerSession.MAX_INBOUND_BYTES_PER_SERVER_TICK, Math.max(byteBudget, 0L));
        while (handled < allowedPackets
                && (packet = this.inbound.peek()) != null
                && handledBytes + packetBytes(packet) <= allowedBytes) {
            this.inbound.poll();
            this.queuedInboundPackets.decrementAndGet();
            int packetBytes = packetBytes(packet);
            this.queuedInboundBytes.addAndGet(-packetBytes);
            handled++;
            handledBytes += packetBytes;
            try {
                this.player.handleDataPacket(packet);
            } catch (Throwable e) {
                log.error(new FormattedMessage("An error occurred whilst handling {} for {}",
                        new Object[]{packet.getClass().getSimpleName(), this.player.getName()}, e));
            }
        }
        if (this.inboundThrottled
                && this.queuedInboundPackets.get() <= RakNetPlayerSession.INBOUND_LOW_WATER_PACKETS
                && this.queuedInboundBytes.get() <= RakNetPlayerSession.INBOUND_LOW_WATER_BYTES) {
            this.inboundThrottled = false;
        }
        return new RakNetPlayerSession.InboundDrain(handled, handledBytes);
    }

    private void sendPackets(Collection<DataPacket> packets) {
        if (PacketBatcher.supports(this.compressionOut)) {
            // Built-in codecs finish reading before returning; sendPacket copies the result into Netty.
            PacketBatcher.send(packets, batched -> this.sendPackets(batched, true));
            return;
        }
        PacketBatcher.sendWithFreshBuffers(packets, this::sendPackets);
    }

    private void sendPackets(BinaryStream batched) {
        this.sendPackets(batched, false);
    }

    private static final int NATIVE_DIRECT_COMPRESS_MAX_BOUND = 64 * 1024;
    private static final int NATIVE_RAW_STORED_BLOCK_MAX = 32763;

    private void sendPackets(BinaryStream batched, boolean borrowed) {
        CompressionProvider provider = this.compressionOut;
        try {
            int level = Server.getInstance().networkCompressionLevel;
            if (cn.nukkit.utils.nativeaccel.NukkitNative.isZlibEnabled()
                    && (provider == CompressionProvider.ZLIB || provider == CompressionProvider.ZLIB_RAW)) {
                cn.nukkit.utils.nativeaccel.NukkitNativeBackend backend =
                        cn.nukkit.utils.nativeaccel.NukkitNative.backend();
                int srcLen = batched.getCount();
                if (backend != null && srcLen > 0 && srcLen <= 256 * 1024) {
                    boolean ci = this.shouldUsePrefixedCompression();
                    if (!ci || provider.supportsPrefix()) {
                        int fmt = provider == CompressionProvider.ZLIB_RAW
                                ? cn.nukkit.utils.nativeaccel.NukkitNativeBackend.ZLIB_FMT_RAW
                                : cn.nukkit.utils.nativeaccel.NukkitNativeBackend.ZLIB_FMT_ZLIB;
                        int effectiveLevel = (provider == CompressionProvider.ZLIB_RAW
                                && srcLen < Server.getInstance().networkCompressionThreshold) ? 0 : level;
                        if (effectiveLevel != 0
                                || (fmt == cn.nukkit.utils.nativeaccel.NukkitNativeBackend.ZLIB_FMT_RAW
                                && srcLen <= NATIVE_RAW_STORED_BLOCK_MAX)) {
                            int bound = backend.zlibCompressBound(srcLen, fmt);
                            if (bound > 0 && bound <= NATIVE_DIRECT_COMPRESS_MAX_BOUND) {
                                int outCap = (ci ? 1 : 0) + bound;
                                ByteBuf finalPayload = PooledByteBufAllocator.DEFAULT.directBuffer(outCap);
                                boolean sent = false;
                                try {
                                    if (finalPayload.hasMemoryAddress() && finalPayload.nioBufferCount() == 1
                                            && finalPayload.writableBytes() >= outCap) {
                                        if (ci) {
                                            finalPayload.writeByte(provider.getPrefix());
                                        }
                                        int wIdx = finalPayload.writerIndex();
                                        int written = backend.zlibCompressToAddress(
                                                batched.getBufferUnsafe(), 0, srcLen,
                                                finalPayload.memoryAddress() + wIdx, bound,
                                                effectiveLevel, fmt);
                                        if (written > 0 && written <= bound) {
                                            finalPayload.writerIndex(wIdx + written);
                                            sent = true;
                                            this.channel.writeAndFlush(finalPayload);
                                            return;
                                        }
                                    }
                                } finally {
                                    if (!sent) {
                                        finalPayload.release();
                                    }
                                }
                            }
                        }
                    }
                }
            }
            this.sendPacket(borrowed ? PacketBatcher.compressBorrowed(provider, batched, level)
                    : provider.compress(batched, level));
        } catch (Exception e) {
            log.error("Unable to compress batched packets", e);
        }
    }

    private ChannelFuture sendSinglePacketNow(DataPacket packet) throws Exception {
        BinaryStream batched = new BinaryStream();
        byte[] buf = packet.getBuffer();
        batched.putUnsignedVarInt(buf.length);
        batched.put(buf);
        return this.sendPacket(this.compressionOut.compress(batched, Server.getInstance().networkCompressionLevel));
    }

    /**
     * 写出一个压缩 batch：载荷即 RakNet {@code 0xFE} 帧后的字节（协商后为压缩前缀 + 压缩体）。
     * Writes one compressed batch: exactly the bytes RakNet puts behind its {@code 0xFE} frame id.
     */
    private ChannelFuture sendPacket(byte[] compressedPayload) {
        boolean ci = this.shouldUsePrefixedCompression();
        if (ci && !this.compressionOut.supportsPrefix()) {
            return this.failUnsupportedPrefix();
        }

        // 池化直连缓冲，避免每批次在 Cleaner 全局锁上排队。
        // Pooled direct buffer; avoids queueing on the Cleaner global lock per batch.
        ByteBuf finalPayload = PooledByteBufAllocator.DEFAULT.directBuffer((ci ? 1 : 0) + compressedPayload.length);
        if (ci) {
            finalPayload.writeByte(this.compressionOut.getPrefix());
        }
        finalPayload.writeBytes(compressedPayload);

        return this.channel.writeAndFlush(finalPayload);
    }

    /**
     * 协商出的编码写不出 ≥1.20.60 的前缀：传输层与游戏版本互相矛盾，继续发只会逐批静默丢包，因此断开一次。
     * <p>The negotiated codec cannot emit the ≥1.20.60 prefix: transport and game version contradict each
     * other and every further batch would be dropped silently, so the session is closed once instead.
     */
    private ChannelFuture failUnsupportedPrefix() {
        if (!this.prefixUnavailableClosed) {
            this.prefixUnavailableClosed = true;
            log.error("Closing session {}: compression {} has no batch prefix but protocol {} requires one (raknetProtocol={})",
                    this.playerLabel(), this.compressionOut, this.getBedrockProtocol(),
                    this.state.getProtocol().getRaknetProtocol());
            this.disconnect("Your client does not support this game version over this connection");
        }
        // 批次未写出：必须如实失败，否则 DIRECT_WRITE 监听器会按成功执行回调
        // The batch was never written: report honest failure, or DIRECT_WRITE listeners run success callbacks
        return this.channel.newFailedFuture(
                new CompressionPrefixUnavailableException(this.compressionOut, this.getBedrockProtocol()));
    }

    @Override
    public void setCompression(CompressionProvider compression) {
        Preconditions.checkNotNull(compression, "compression");
        this.compressionIn = compression;
        this.compressionOut = compression;
        this.compressionInitialized = true;
        this.state.getSecurity().setCompressionIn(compression);
        this.state.getSecurity().setCompressionOut(compression);
        this.state.getSecurity().setCompressionInitialized(true);
    }

    @Override
    public void setCompressionOut(CompressionProvider compression) {
        Preconditions.checkArgument(!this.state.getSecurity().isCompressionInitialized(), "compressionOut cannot be set after compression has been initialized");
        Preconditions.checkNotNull(compression, "compression");
        this.compressionOut = compression;
        this.state.getSecurity().setCompressionOut(compression);
    }

    @Override
    public CompressionProvider getCompression() {
        return this.compressionOut;
    }

    @Override
    public NetworkSessionState getState() {
        return this.state;
    }

    @Override
    public void beginLegacyInboundCompressionGraceWindow() {
        this.beginLegacyInboundCompressionGraceWindow(this.compressionIn);
    }

    @Override
    public void beginLegacyInboundCompressionGraceWindow(CompressionProvider compression) {
        Preconditions.checkNotNull(compression, "compression");
        this.state.getSecurity().setLegacyInboundCompression(compression);
        this.state.getSecurity().setLegacyInboundGraceWindow(true);
    }

    @Override
    public void endLegacyInboundCompressionGraceWindow() {
        this.state.getSecurity().setLegacyInboundGraceWindow(false);
        this.state.getSecurity().setLegacyInboundCompression(null);
    }

    public void setPlayer(Player player) {
        Preconditions.checkArgument(this.player == null && player != null);
        this.player = player;
        this.state.getConnection().setPlayerBound(true);
        this.state.getConnection().setPlayerBoundNanos(System.nanoTime());
        this.state.getProtocol().setGameVersion(player.getGameVersion());
        this.state.getLogin().setShouldLogin(player.shouldLogin());
    }

    @Override
    public Player getPlayer() {
        return this.player;
    }

    public NetherNetChildChannel getChannel() {
        return this.channel;
    }

    public String getDisconnectReason() {
        return this.disconnectReason;
    }

    public boolean isPendingLoginTimedOut(long nowNanos, int timeoutMillis) {
        return RakNetPlayerSession.isPendingLoginTimedOut(
                this.channel.isActive(),
                this.state.getLogin().getPhase(),
                this.state.getLogin().getLastActivityNanos(),
                this.state.getConnection().getChildChannelAcceptedNanos(),
                nowNanos,
                timeoutMillis
        );
    }

    public boolean isLoginPhaseTimedOut(long nowNanos, int timeoutMillis) {
        SessionLoginContext login = this.state.getLogin();
        return RakNetPlayerSession.isLoginPhaseTimedOut(
                login.getPhase(), login.getLastActivityNanos(), login.getPhaseStartedNanos(),
                this.channel.isActive(), nowNanos, timeoutMillis);
    }

    /**
     * NetherNet 上禁止 Bedrock 加密：会话已由 DTLS 承载，真实客户端会以明文回应握手导致断连。
     * Bedrock packet encryption must never run here: DTLS already secures the session.
     */
    @Override
    public void setEncryption(javax.crypto.SecretKey encryptionKey, javax.crypto.Cipher encryptionCipher, javax.crypto.Cipher decryptionCipher) {
        log.warn("Ignoring Bedrock packet encryption for {}: NetherNet already carries the session inside DTLS", this.playerLabel());
    }

    @Override
    public void beginLegacyInboundEncryptionGraceWindow() {
        // 本传输不启用加密，无需过渡窗口
        // Encryption never starts on this transport, no window to bridge
    }

    @Override
    public void endLegacyInboundEncryptionGraceWindow() {
    }

    @Override
    public long getPing() {
        return this.channel.getPing();
    }

    private int getBedrockProtocol() {
        if (this.player != null) {
            return this.player.protocol;
        }
        cn.nukkit.GameVersion gameVersion = this.state.getProtocol().getGameVersion();
        if (gameVersion != null) {
            return gameVersion.getProtocol();
        }
        return Integer.MAX_VALUE;
    }

    private boolean shouldUsePrefixedCompression() {
        int protocol = this.getBedrockProtocol();
        return this.compressionInitialized
                && protocol != Integer.MAX_VALUE
                && protocol >= ProtocolInfo.v1_20_60;
    }

    private InetSocketAddress clientAddress() {
        if (this.server != null) {
            return this.server.playerAddress(this.channel);
        }
        return this.channel.remoteAddress() instanceof InetSocketAddress address ? address : null;
    }

    private String playerLabel() {
        return this.player == null ? String.valueOf(this.clientAddress()) : this.player.getName();
    }

    private RakNetPlayerSession.InboundBatchDecodeResult processInboundBatch(byte[] packetBuffer, boolean ci, CompressionProvider receivedCompression) {
        try {
            if (!ci) {
                List<DataPacket> decoded = new ObjectArrayList<>();
                Network.BatchProcessResult measured = this.server.getNetwork().processBatchMeasured(
                        packetBuffer, decoded, receivedCompression, RAKNET_PROTOCOL, this.player, false);
                if (!measured.success()) {
                    this.logMalformedBatch(measured.failure(),
                            "[{}] Failed to decode batch packet ({} bytes, non-prefixed, compression={})",
                            this.playerLabel(), packetBuffer.length, this.compressionIn);
                    return RakNetPlayerSession.InboundBatchDecodeResult.failed(
                            measured.decompressedBytes(), measured.framedPackets(), measured.failure());
                }
                return RakNetPlayerSession.InboundBatchDecodeResult.legacy(
                        receivedCompression, decoded, measured.decompressedBytes(), measured.framedPackets());
            }

            RakNetPlayerSession.InboundBatchDecodeResult result = RakNetPlayerSession.decodeInboundPrefixedBatch(
                    this.server.getNetwork(),
                    packetBuffer,
                    this.state.getSecurity().getLegacyInboundCompression(),
                    this.state.getSecurity().isLegacyInboundGraceWindow(),
                    RAKNET_PROTOCOL,
                    this.player
            );
            if (!result.success()) {
                this.logMalformedBatch(result.failure(),
                        "[{}] Failed to decode batch packet ({} bytes, prefixed, prefix=0x{}, compressionIn={})",
                        this.playerLabel(), packetBuffer.length,
                        packetBuffer.length > 0 ? Integer.toHexString(packetBuffer[0] & 0xFF) : "-",
                        this.compressionIn);
                return result;
            }

            this.compressionIn = result.compression();
            this.state.getSecurity().setCompressionIn(result.compression());
            if (result.prefixed()) {
                this.endLegacyInboundCompressionGraceWindow();
            }
            return result;
        } catch (Exception e) {
            log.error("[{}] Unable to process batch packet", this.playerLabel(), e);
            return RakNetPlayerSession.InboundBatchDecodeResult.failed(
                    (int) RakNetPlayerSession.DECODE_BYTES_RESERVATION, (int) RakNetPlayerSession.FRAME_TOKENS_RESERVATION, e);
        }
    }

    private boolean isPlayingSession() {
        return this.player != null
                && this.state.getLogin().getPhase().ordinal() >= SessionLoginPhase.LOGGED_IN.ordinal()
                && this.state.getLogin().getPhase() != SessionLoginPhase.DISCONNECTED;
    }

    boolean keepPlayingSessionAfterMalformedBatch(long nowNanos) {
        if (this.player == null
                || this.state.getLogin().getPhase().ordinal() < SessionLoginPhase.LOGGED_IN.ordinal()
                || this.state.getLogin().getPhase() == SessionLoginPhase.DISCONNECTED) {
            return false;
        }
        long cutoff = nowNanos - RakNetPlayerSession.MALFORMED_BATCH_WINDOW_NANOS;
        while (!this.malformedBatches.isEmpty() && this.malformedBatches.peekFirst() <= cutoff) {
            this.malformedBatches.removeFirst();
        }
        this.malformedBatches.addLast(nowNanos);
        return this.malformedBatches.size() <= RakNetPlayerSession.MAX_MALFORMED_BATCHES_WHILE_PLAYING;
    }

    boolean enqueueDecodedBatch(List<DataPacket> packets) {
        if (packets.isEmpty()) {
            return true;
        }
        long batchBytes = 0L;
        for (DataPacket packet : packets) {
            batchBytes += packetBytes(packet);
        }
        int queuedPackets = this.queuedInboundPackets.get();
        long queuedBytes = this.queuedInboundBytes.get();
        if (queuedPackets + packets.size() > RakNetPlayerSession.MAX_QUEUED_INBOUND_PACKETS
                || queuedBytes + batchBytes > RakNetPlayerSession.MAX_QUEUED_INBOUND_BYTES) {
            this.inboundThrottled = true;
            this.logInboundThrottle(queuedPackets, queuedBytes, packets.size(), batchBytes);
            return false;
        }

        this.queuedInboundPackets.addAndGet(packets.size());
        this.queuedInboundBytes.addAndGet(batchBytes);
        this.inbound.addAll(packets);
        if (queuedPackets + packets.size() >= RakNetPlayerSession.MAX_QUEUED_INBOUND_PACKETS
                || queuedBytes + batchBytes >= RakNetPlayerSession.MAX_QUEUED_INBOUND_BYTES) {
            this.inboundThrottled = true;
        }
        return true;
    }

    boolean reserveWireIngressBudget(int wireBytes, long nowNanos) {
        this.refillIngressBudget(nowNanos);
        if (this.ingressBatchTokens < 1D
                || this.ingressCompressedBytes < wireBytes) {
            return false;
        }
        this.ingressBatchTokens -= 1D;
        this.ingressCompressedBytes -= wireBytes;
        return true;
    }

    boolean reserveDecodeIngressBudget(long nowNanos) {
        this.refillIngressBudget(nowNanos);
        if (this.ingressDecodeBytes < RakNetPlayerSession.DECODE_BYTES_RESERVATION
                || this.ingressFrameTokens < RakNetPlayerSession.FRAME_TOKENS_RESERVATION) {
            return false;
        }
        this.ingressDecodeBytes -= RakNetPlayerSession.DECODE_BYTES_RESERVATION;
        this.ingressFrameTokens -= RakNetPlayerSession.FRAME_TOKENS_RESERVATION;
        return true;
    }

    void settleIngressBudget(int decodedBytes, int framedPackets, long nowNanos) {
        this.refillIngressBudget(nowNanos);
        this.ingressDecodeBytes = Math.max(0D, Math.min(RakNetPlayerSession.MAX_INGRESS_DECODE_BYTES,
                this.ingressDecodeBytes + RakNetPlayerSession.DECODE_BYTES_RESERVATION - decodedBytes));
        this.ingressFrameTokens = Math.max(0D, Math.min(RakNetPlayerSession.MAX_INGRESS_FRAME_TOKENS,
                this.ingressFrameTokens + RakNetPlayerSession.FRAME_TOKENS_RESERVATION - framedPackets));
    }

    private void refillIngressBudget(long nowNanos) {
        if (nowNanos <= this.lastIngressRefillNanos) {
            return;
        }
        double elapsedSeconds = (nowNanos - this.lastIngressRefillNanos) / 1_000_000_000D;
        this.lastIngressRefillNanos = nowNanos;
        this.ingressBatchTokens = Math.min(RakNetPlayerSession.MAX_INGRESS_BATCH_TOKENS,
                this.ingressBatchTokens + elapsedSeconds * RakNetPlayerSession.INGRESS_BATCH_TOKENS_PER_SECOND);
        this.ingressCompressedBytes = Math.min(RakNetPlayerSession.MAX_INGRESS_COMPRESSED_BYTES,
                this.ingressCompressedBytes + elapsedSeconds * RakNetPlayerSession.INGRESS_COMPRESSED_BYTES_PER_SECOND);
        this.ingressDecodeBytes = Math.min(RakNetPlayerSession.MAX_INGRESS_DECODE_BYTES,
                this.ingressDecodeBytes + elapsedSeconds * RakNetPlayerSession.INGRESS_DECODE_BYTES_PER_SECOND);
        this.ingressFrameTokens = Math.min(RakNetPlayerSession.MAX_INGRESS_FRAME_TOKENS,
                this.ingressFrameTokens + elapsedSeconds * RakNetPlayerSession.INGRESS_FRAME_TOKENS_PER_SECOND);
    }

    private void rejectWireIngress(int wireBytes) {
        log.warn("[{}] Wire ingress budget exhausted (wireBytes={}); closing",
                this.playerLabel(), wireBytes);
        this.disconnect("Too much inbound data");
        this.channel.close();
    }

    private static int packetBytes(DataPacket packet) {
        return packet.inboundAccountingBytes();
    }

    /** Called only on the event loop. Never decrypt retained payloads a second time. */
    void drainDeferredInbound() {
        while (this.disconnectReason == null) {
            List<DataPacket> pending = this.inboundBacklog.pendingDecoded();
            if (pending != null) {
                if (!this.enqueueDecodedBatch(pending)) return;
                this.inboundBacklog.clearDecoded();
            }
            if (this.inboundThrottled || this.inboundBacklog.isEmpty()) return;
            long nowNanos = System.nanoTime();
            if (!this.reserveDecodeIngressBudget(nowNanos)) return;
            InboundBatchBacklog.EncodedBatch batch = this.inboundBacklog.poll();
            if (batch == null) return;
            RakNetPlayerSession.InboundBatchDecodeResult decoded = this.processInboundBatch(batch.payload(), batch.prefixed(), batch.compression());
            this.settleIngressBudget(decoded.workBytes(), decoded.framedPackets(), nowNanos);
            if (decoded.success()) {
                if (!this.enqueueDecodedBatch(decoded.packets())) {
                    // At most one legal batch: 1300 packets / 6 MiB. Later batches stay encoded.
                    this.inboundBacklog.holdDecoded(decoded.packets());
                    return;
                }
            } else {
                this.handleMalformedInboundBatch(nowNanos);
            }
        }
    }

    private void handleMalformedInboundBatch(long nowNanos) {
        if (this.isPlayingSession()) {
            if (!this.keepPlayingSessionAfterMalformedBatch(nowNanos)) {
                this.disconnect("Sent malformed packet");
            }
            return;
        }

        InetSocketAddress remote = this.clientAddress();
        InetAddress malformedAddress = remote == null ? null : remote.getAddress();
        boolean blockMalformedAddress = RakNetPlayerSession.shouldBlockAddressAfterMalformed(
                this.state.getLogin().getPhase(), malformedAddress);
        this.disconnect("Sent malformed packet");
        Server.getInstance().getScheduler().scheduleDelayedTask(InternalPlugin.INSTANCE, () -> {
            try {
                this.channel.close();
                if (blockMalformedAddress && malformedAddress != null) {
                    this.server.blockAddress(malformedAddress, 60);
                }
            } catch (Throwable throwable) {
                if (Nukkit.DEBUG > 1) {
                    log.info("Error while closing channel", throwable);
                }
            }
        }, 10);
    }

    private void rejectInboundBacklog(int payloadBytes) {
        log.warn("[{}] Reliable inbound backlog exhausted (payloadBytes={}, batches={}, bytes={}); closing session",
                this.playerLabel(), payloadBytes, this.inboundBacklog.batchCount(), this.inboundBacklog.byteCount());
        this.disconnect("Reliable inbound backlog exhausted");
        this.channel.close();
    }

    private void logInboundThrottle(int queuedPackets, long queuedBytes, int batchPackets, long batchBytes) {
        this.throttledInboundBatches++;
        long nowNanos = System.nanoTime();
        if (this.lastInboundThrottleLogNanos != 0L
                && nowNanos - this.lastInboundThrottleLogNanos < RakNetPlayerSession.DIAGNOSTIC_LOG_INTERVAL_NANOS) {
            return;
        }
        this.lastInboundThrottleLogNanos = nowNanos;
        log.warn("[{}] Inbound backpressure deferred decoded batch (queuedPackets={}, queuedBytes={}, batchPackets={}, batchBytes={}, deferredAttempts={})",
                this.playerLabel(), queuedPackets, queuedBytes, batchPackets, batchBytes,
                this.throttledInboundBatches);
    }

    private void logMalformedBatch(Throwable failure, String message, Object... arguments) {
        long nowNanos = System.nanoTime();
        if (this.lastMalformedLogNanos != 0L
                && nowNanos - this.lastMalformedLogNanos < RakNetPlayerSession.DIAGNOSTIC_LOG_INTERVAL_NANOS) {
            return;
        }
        this.lastMalformedLogNanos = nowNanos;
        Object[] withCause = Arrays.copyOf(arguments, arguments.length + 1);
        withCause[arguments.length] = failure == null ? "unknown" : failure.toString();
        log.warn(message + ", cause={}", withCause);
    }

    /**
     * Whether the login chain is bound to this transport: the peer proved, before the transport was
     * accepted, that it holds the key the chain is signed with. NetherNet's replacement for the
     * Bedrock encryption handshake RakNet uses for the same proof.
     */
    public boolean isIdentityKeyBound() {
        return this.identityKeyBound;
    }

    public void setIdentityKeyBound(boolean identityKeyBound) {
        this.identityKeyBound = identityKeyBound;
    }
}
