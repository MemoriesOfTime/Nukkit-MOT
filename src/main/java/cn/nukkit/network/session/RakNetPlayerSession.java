package cn.nukkit.network.session;

import cn.nukkit.GameVersion;
import cn.nukkit.Nukkit;
import cn.nukkit.Player;
import cn.nukkit.Server;
import cn.nukkit.network.CompressionProvider;
import cn.nukkit.network.Network;
import cn.nukkit.network.RakNetInterface;
import cn.nukkit.network.protocol.*;
import cn.nukkit.network.session.login.NetworkSessionState;
import cn.nukkit.network.session.login.SessionLoginContext;
import cn.nukkit.network.session.login.SessionLoginPhase;
import cn.nukkit.plugin.InternalPlugin;
import cn.nukkit.utils.Binary;
import cn.nukkit.utils.BinaryStream;
import cn.nukkit.utils.nativeaccel.NukkitNative;
import cn.nukkit.utils.nativeaccel.NukkitNativeBackend;
import com.google.common.base.Preconditions;
import com.nukkitx.natives.sha256.Sha256;
import com.nukkitx.natives.util.Natives;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.PooledByteBufAllocator;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelFuture;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.util.internal.PlatformDependent;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import lombok.extern.log4j.Log4j2;
import org.apache.logging.log4j.message.FormattedMessage;
import org.cloudburstmc.netty.channel.TransportDisconnectReason;
import org.cloudburstmc.netty.channel.raknet.RakChildChannel;
import org.cloudburstmc.netty.channel.raknet.packet.RakMessage;
import org.cloudburstmc.netty.handler.codec.raknet.common.RakSessionCodec;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import java.net.InetAddress;
import java.nio.ByteBuffer;
import java.util.*;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

@Log4j2
public class RakNetPlayerSession extends SimpleChannelInboundHandler<RakMessage> implements NetworkPlayerSession {

    private static final ThreadLocal<Sha256> HASH_LOCAL = ThreadLocal.withInitial(Natives.SHA_256);
    private static final ThreadLocal<byte[]> CHECKSUM_LOCAL = ThreadLocal.withInitial(() -> new byte[8]);
    // Separate from the received trailer: verification still needs CHECKSUM_LOCAL after hashing.
    private static final ThreadLocal<byte[]> CHECKSUM_COUNTER_LOCAL = ThreadLocal.withInitial(() -> new byte[8]);
    /** Maximum packet work one player may force onto one server tick. The tail stays queued. */
    static final int MAX_INBOUND_PACKETS_PER_SERVER_TICK = 120;
    /** Maximum decoded payload work one player may force onto one server tick. */
    static final long MAX_INBOUND_BYTES_PER_SERVER_TICK = 6L * 1024L * 1024L;
    /** One maximum-size legal decoded batch may wait per session. */
    static final int MAX_QUEUED_INBOUND_PACKETS = 1300;
    static final long MAX_QUEUED_INBOUND_BYTES = 6L * 1024L * 1024L;
    static final int INBOUND_LOW_WATER_PACKETS = MAX_QUEUED_INBOUND_PACKETS / 2;
    static final long INBOUND_LOW_WATER_BYTES = MAX_QUEUED_INBOUND_BYTES / 2;
    /** 单个 0xfe 帧的硬性线上尺寸上限，超出即关闭会话。 Hard wire cap for one encapsulated frame. */
    static final int MAX_INBOUND_WIRE_BYTES = 12582912; // 12 MiB
    /**
     * Permit short bursts of small movement and interaction batches while bounding sustained
     * wire traffic. Decode bytes and framed-packet tokens independently limit processing work.
     */
    static final double MAX_INGRESS_BATCH_TOKENS = 1200D;
    static final double INGRESS_BATCH_TOKENS_PER_SECOND = 300D;
    static final double MAX_INGRESS_COMPRESSED_BYTES = 48D * 1024D * 1024D;
    static final double INGRESS_COMPRESSED_BYTES_PER_SECOND = 6D * 1024D * 1024D;
    static final double MAX_INGRESS_DECODE_BYTES = 24D * 1024D * 1024D;
    static final double INGRESS_DECODE_BYTES_PER_SECOND = 6D * 1024D * 1024D;
    static final double DECODE_BYTES_RESERVATION = 12D * 1024D * 1024D;
    static final double MAX_INGRESS_FRAME_TOKENS = 5200D;
    static final double INGRESS_FRAME_TOKENS_PER_SECOND = 1300D;
    static final double FRAME_TOKENS_RESERVATION = 2600D;
    /** How many malformed batches a playing session may send inside the sliding window. */
    static final int MAX_MALFORMED_BATCHES_WHILE_PLAYING = 32;
    static final long MALFORMED_BATCH_WINDOW_NANOS = TimeUnit.MINUTES.toNanos(5);
    static final long DIAGNOSTIC_LOG_INTERVAL_NANOS = TimeUnit.SECONDS.toNanos(30);

    private final RakNetInterface server;
    private final RakChildChannel channel;

    private final Queue<DataPacket> inbound = PlatformDependent.newSpscQueue();
    private final InboundBatchBacklog inboundBacklog = new InboundBatchBacklog();
    private final AtomicInteger queuedInboundPackets = new AtomicInteger();
    private final AtomicLong queuedInboundBytes = new AtomicLong();
    private final Queue<DataPacket> outbound = PlatformDependent.newMpscQueue();
    private final ScheduledFuture<?> tickFuture;
    private final NetworkSessionState state = new NetworkSessionState();

    private Player player;
    private volatile String disconnectReason = null;
    private TransportDisconnectReason transportDisconnectReason = null;

    private CompressionProvider compressionIn;
    private CompressionProvider compressionOut;
    private boolean compressionInitialized;
    /** 已因缺少压缩前缀断开；置位后不再为每个 batch 记一次失败。 Set once the session closed for a missing prefix, so later batches stay quiet. */
    private boolean prefixUnavailableClosed;

    private SecretKey encryptionKey;
    private Cipher encryptionCipher;
    private Cipher decryptionCipher;
    private volatile NativeCipherPair nativeCiphers;
    private final AtomicLong encryptCounter = new AtomicLong();
    private final AtomicLong decryptCounter = new AtomicLong();

    private static final int FUSED_INBOUND_WIRE_CAP = 2048;
    private static final int FUSED_INBOUND_DST_CAP = 16 * 1024;
    private static final int FUSED_INBOUND_MAX_SCAN_PACKETS = 128;

    private static final class FusedInboundScratch {
        final byte[] dst = new byte[FUSED_INBOUND_DST_CAP];
        final byte[] composite = new byte[FUSED_INBOUND_WIRE_CAP + 8];
        final int[] quads = new int[FUSED_INBOUND_MAX_SCAN_PACKETS * 4];
        final int[] status3 = new int[3];
        boolean inUse;
    }

    private static final ThreadLocal<FusedInboundScratch> FUSED_INBOUND_SCRATCH =
            ThreadLocal.withInitial(FusedInboundScratch::new);

    static final class NativeCipherPair implements AutoCloseable {
        static final class Cleanup implements Runnable {
            final NukkitNativeBackend backend;
            final AtomicLong enc;
            final AtomicLong dec;

            Cleanup(NukkitNativeBackend backend, long encHandle, long decHandle) {
                this.backend = backend;
                this.enc = new AtomicLong(encHandle);
                this.dec = new AtomicLong(decHandle);
            }

            @Override
            public synchronized void run() {
                long e = this.enc.getAndSet(0L);
                if (e != 0L) {
                    this.backend.cipherDestroy(e);
                }
                long d = this.dec.getAndSet(0L);
                if (d != 0L) {
                    this.backend.cipherDestroy(d);
                }
            }
        }

        final NukkitNativeBackend backend;
        final Cleanup state;
        final java.lang.ref.Cleaner.Cleanable cleanable;

        NativeCipherPair(NukkitNativeBackend backend, long encHandle, long decHandle) {
            this.backend = backend;
            this.state = new Cleanup(backend, encHandle, decHandle);
            this.cleanable = NukkitNative.CLEANER.register(this, this.state);
        }

        long encHandle() {
            return this.state.enc.get();
        }

        long decHandle() {
            return this.state.dec.get();
        }

        @Override
        public void close() {
            this.cleanable.clean();
        }
    }

    private final ArrayDeque<Long> malformedBatches = new ArrayDeque<>();
    private long lastMalformedLogNanos;
    private long lastInboundThrottleLogNanos;
    private long throttledInboundBatches;
    private volatile boolean inboundThrottled;
    private volatile boolean legacyLoginPending;
    private double ingressBatchTokens = MAX_INGRESS_BATCH_TOKENS;
    private double ingressCompressedBytes = MAX_INGRESS_COMPRESSED_BYTES;
    private double ingressDecodeBytes = MAX_INGRESS_DECODE_BYTES;
    private double ingressFrameTokens = MAX_INGRESS_FRAME_TOKENS;
    private long lastIngressRefillNanos;

    public RakNetPlayerSession(RakNetInterface server, RakChildChannel channel) {
        this.server = server;
        this.channel = channel;
        this.tickFuture = channel.eventLoop().scheduleAtFixedRate(this::networkTick, 0, 20, TimeUnit.MILLISECONDS);


        int protocolVersion = channel.config().getProtocolVersion();
        if (protocolVersion == 8 && Server.getInstance().netEaseMode) {
            this.compressionIn = CompressionProvider.NETEASE_UNKNOWN;
            this.compressionOut = CompressionProvider.ZLIB;
        } else {
            this.compressionIn = protocolVersion >= 11 ? CompressionProvider.NONE : (protocolVersion < 10 ? CompressionProvider.ZLIB : CompressionProvider.ZLIB_RAW);
            this.compressionOut = this.compressionIn;
        }
        long acceptedAt = System.nanoTime();
        this.lastIngressRefillNanos = acceptedAt;
        this.state.getConnection().setSessionCreatedNanos(acceptedAt);
        this.state.getConnection().setChildChannelAcceptedNanos(acceptedAt);
        this.state.getConnection().setRemoteAddress(String.valueOf(channel.remoteAddress()));
        this.state.getConnection().setRakCookieMode(String.valueOf(Server.getInstance().rakCookieMode));
        this.state.getProtocol().setRaknetProtocol(protocolVersion);
        this.state.getSecurity().setCompressionIn(this.compressionIn);
        this.state.getSecurity().setCompressionOut(this.compressionOut);
        this.state.getSecurity().setCompressionInitialized(false);
        this.state.getSecurity().setPrefixedCompression(protocolVersion >= 11);
        // A rejected RakNet handshake may close before channelInactive can be delivered.
        // Stop the repeating task on terminal close without changing disconnect timing or reasons.
        this.channel.closeFuture().addListener(future -> this.tickFuture.cancel(false));
    }

    @Override
    protected void channelRead0(ChannelHandlerContext channelHandlerContext, RakMessage msg) throws Exception {
        if (this.disconnectReason != null) {
            return;
        }
        ByteBuf buffer = msg.content();
        short packetId = buffer.readUnsignedByte();
        if (packetId == 0xfe) {
            int len = buffer.readableBytes();
            if (len > MAX_INBOUND_WIRE_BYTES) {
                this.rejectOversizedWirePacket(len);
                return;
            }

            long ingressNowNanos = System.nanoTime();
            boolean wireBudgetReserved = this.reserveWireIngressBudget(len, ingressNowNanos);
            if (!wireBudgetReserved) {
                this.rejectWireIngress(len);
                return;
            }

            boolean ci = this.shouldUsePrefixedCompression();
            CompressionProvider receivedCompression = this.compressionIn;

            byte[] nativeDecryptedPayload = null;
            if (this.decryptionCipher != null) {
                NativeCipherPair pair = this.nativeCiphers;
                if (pair != null) {
                    // Once bound at setEncryption, the native stream cipher owns the entire session
                    // keystream state; never switch back to the un-advanced Java Cipher mid-session.
                    int totalLen = buffer.readableBytes();
                    if (totalLen < 8) {
                        this.disconnect("Invalid checksum");
                        log.debug("Unable to verify checksum: encrypted payload too short ({} bytes)", totalLen);
                        return;
                    }
                    if (this.tryReadEncryptedInboundFused(pair, buffer, totalLen, ci, ingressNowNanos)) {
                        return;
                    }
                    if (this.disconnectReason != null) {
                        return;
                    }
                    int rc = Integer.MIN_VALUE;
                    int rIdx = buffer.readerIndex();
                    long count = this.decryptCounter.get();
                    synchronized (pair.state) {
                        long decHandle = pair.decHandle();
                        if (decHandle == 0L) {
                            return;
                        }
                        if (buffer.hasMemoryAddress() && buffer.nioBufferCount() == 1) {
                            rc = pair.backend.cipherDecryptVerifyFusedAddress(
                                    decHandle, buffer.memoryAddress() + rIdx, totalLen, count);
                        } else if (buffer.hasArray()) {
                            rc = pair.backend.cipherDecryptVerifyFusedArray(
                                    decHandle, buffer.array(), buffer.arrayOffset() + rIdx, totalLen, count);
                        } else {
                            byte[] tmp = new byte[totalLen];
                            buffer.getBytes(rIdx, tmp, 0, totalLen);
                            rc = pair.backend.cipherDecryptVerifyFusedArray(decHandle, tmp, 0, totalLen, count);
                            if (rc == 0) {
                                nativeDecryptedPayload = Arrays.copyOf(tmp, totalLen - 8);
                            }
                        }
                        if (rc == 0 || rc == NukkitNativeBackend.DEC_STATUS_BAD_CHECKSUM) {
                            this.decryptCounter.set(count + 1);
                        }
                    }
                    if (rc < 0) {
                        log.error("Packet decryption failed for {} (native rc={})",
                                player != null ? player.getName() : "unknown", rc);
                        return;
                    }
                    if (rc == NukkitNativeBackend.DEC_STATUS_BAD_CHECKSUM) {
                        this.disconnect("Invalid checksum");
                        log.debug("Encrypted packet {} has invalid checksum (native fused verify)", count);
                        return;
                    }
                    if (this.state.getSecurity().isLegacyInboundEncryptionGraceWindow()) {
                        this.endLegacyInboundEncryptionGraceWindow();
                    }
                } else {
                    try {
                        ByteBuffer buf = buffer.nioBuffer();
                        this.decryptionCipher.update(buf, buf.duplicate());
                    } catch (Exception e) {
                        log.error("Packet decryption failed for {}", player.getName(), e);
                        return;
                    }

                    // Verify the checksum
                    buffer.markReaderIndex();
                    int trailerIndex = buffer.writerIndex() - 8;
                    byte[] checksum = CHECKSUM_LOCAL.get();
                    try {
                        buffer.readerIndex(trailerIndex);
                        buffer.readBytes(checksum);
                    } catch (Exception e) {
                        this.disconnect("Invalid checksum");
                        log.debug("Unable to verify checksum", e);
                        return;
                    }
                    ByteBuf payload = buffer.slice(1, trailerIndex - 1);
                    long count = this.decryptCounter.getAndIncrement();
                    byte[] expected = this.calculateChecksum(count, payload);
                    for (int i = 0; i < 8; i++) {
                        if (checksum[i] != expected[i]) {
                            this.disconnect("Invalid checksum");
                            log.debug("Encrypted packet {} has invalid checksum (expected {}, got {})",
                                    count, Binary.bytesToHexString(expected), Binary.bytesToHexString(checksum));
                            return;
                        }
                    }
                    if (this.state.getSecurity().isLegacyInboundEncryptionGraceWindow()) {
                        this.endLegacyInboundEncryptionGraceWindow();
                    }
                    buffer.resetReaderIndex();
                }
            }

            // Recovered consumer capacity may free a full retained backlog before admission.
            this.drainDeferredInbound();
            if (this.disconnectReason != null) return;
            int payloadBytes = nativeDecryptedPayload != null
                    ? nativeDecryptedPayload.length
                    : (this.decryptionCipher == null ? buffer.readableBytes() : buffer.readableBytes() - 8);
            if (!this.inboundBacklog.canOffer(payloadBytes)) {
                this.rejectInboundBacklog(payloadBytes);
                return;
            }
            byte[] packetBuffer;
            if (nativeDecryptedPayload != null) {
                buffer.skipBytes(payloadBytes);
                packetBuffer = nativeDecryptedPayload;
            } else {
                packetBuffer = new byte[payloadBytes];
                buffer.readBytes(packetBuffer);
            }
            if (!this.inboundBacklog.offer(packetBuffer, ci, receivedCompression)) {
                // Disconnect may close the backlog while the event loop copies this frame.
                return;
            }
            this.drainDeferredInbound();
        } else if (Nukkit.DEBUG > 1) {
            log.info("Unknown EncapsulatedPacket: {}", packetId);
        }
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
        this.disconnect(this.transportReason());
    }

    @Override
    public void userEventTriggered(ChannelHandlerContext ctx, Object event) throws Exception {
        if (event instanceof TransportDisconnectReason reason) {
            this.transportDisconnectReason = reason;
        }
        super.userEventTriggered(ctx, event);
    }

    /**
     * RakNet already knows why the channel went down. Keeping that reason instead of one generic
     * string lets a plugin tell an explicit client exit from an interrupted connection.
     */
    private String transportReason() {
        if (this.transportDisconnectReason == null) {
            return "transport:unknown";
        }
        return switch (this.transportDisconnectReason) {
            case CLOSED_BY_REMOTE_PEER -> "transport:closed_by_remote_peer";
            case TIMED_OUT -> "transport:timed_out";
            case SHUTTING_DOWN -> "transport:shutting_down";
            case DISCONNECTED -> "transport:disconnected";
            case CONNECTION_REQUEST_FAILED -> "transport:connection_request_failed";
            case ALREADY_CONNECTED -> "transport:already_connected";
            case NO_FREE_INCOMING_CONNECTIONS -> "transport:no_free_incoming_connections";
            case INCOMPATIBLE_PROTOCOL_VERSION -> "transport:incompatible_protocol_version";
            case IP_RECENTLY_CONNECTED -> "transport:ip_recently_connected";
            case BAD_PACKET -> "transport:bad_packet";
            case QUEUE_TOO_LONG -> "transport:queue_too_long";
            case SPLIT_QUEUE_TOO_LONG -> "transport:split_queue_too_long";
            case ORDERING_QUEUE_TOO_LONG -> "transport:ordering_queue_too_long";
            // 以下三类为共享枚举里 WebRTC 侧新增的值，RakNet 理论不触发，防御性列出
            // The three below were added to the shared enum for the WebRTC side; RakNet is
            // not expected to fire them, listed defensively
            case ABORTED_BY_REMOTE_PEER -> "transport:aborted_by_remote_peer";
            case CONNECTION_LOST -> "transport:connection_lost";
            case TRANSPORT_FAILED -> "transport:transport_failed";
        };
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
        NativeCipherPair oldPair = this.nativeCiphers;
        if (oldPair != null) {
            this.nativeCiphers = null;
            oldPair.close();
        }

        // Give it a short time to make sure cancel message is delivered
        this.channel.eventLoop().schedule(() -> this.channel.close(), 10, TimeUnit.MILLISECONDS);
    }

    @Override
    public void sendPacket(DataPacket packet) {
        if (!this.channel.isActive()) {
            return;
        }

        if (packet.protocol != this.player.protocol || packet.gameVersion != this.player.getGameVersion()) {
            log.warn("Wrong protocol used for {}! expected protocol={} gameVersion={} got protocol={} gameVersion={}",
                    packet.getClass().getSimpleName(), this.player.protocol, this.player.getGameVersion(),
                    packet.protocol, packet.gameVersion, new Throwable());
        }

        this.outbound.offer(packet);
    }

    @Override
    public void sendImmediatePacket(DataPacket packet, Runnable callback) {
        this.sendImmediatePacket(packet, callback, ImmediatePacketMode.QUEUED_FLUSH);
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
                    if (packet.protocol != this.player.protocol || packet.gameVersion != this.player.getGameVersion()) {
                        log.warn("Wrong protocol used for {}! expected protocol={} gameVersion={} got protocol={} gameVersion={}",
                                packet.getClass().getSimpleName(), this.player.protocol, this.player.getGameVersion(),
                                packet.protocol, packet.gameVersion, new Throwable());
                    }
                    packet.tryEncode();
                    ChannelFuture future = this.sendSinglePacketNow(packet);
                    future.addListener(result -> {
                        if (result.isSuccess()) {
                            callback.run();
                        } else {
                            log.warn("Failed to send direct packet {} to {}",
                                    packet.getClass().getSimpleName(), this.channel.remoteAddress(), result.cause());
                            this.disconnect("Internal Server Error");
                        }
                    });
                } catch (Throwable throwable) {
                    log.warn("Failed to prepare direct packet {} for {}",
                            packet.getClass().getSimpleName(), this.channel.remoteAddress(), throwable);
                    this.disconnect("Internal Server Error");
                }
            });
        }
    }

    private void networkTick() {
        if (!this.channel.isActive()) {
            return;
        }

        try {
            this.drainDeferredInbound();
            List<DataPacket> toBatch = null;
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
                    if (toBatch != null && !toBatch.isEmpty()) {
                        this.sendPackets(toBatch);
                        toBatch.clear();
                    }

                    this.sendPacket(((BatchPacket) packet).payload);
                } else {
                    if (toBatch == null) {
                        toBatch = new ObjectArrayList<>();
                    }
                    toBatch.add(packet);
                }
            }

            if (toBatch != null && !toBatch.isEmpty()) {
                this.sendPackets(toBatch);
            }
        } catch (Throwable e) {
            log.error("[{}] Failed to tick RakNetPlayerSession", this.channel.remoteAddress(), e);
        }
    }

    public InboundDrain serverTick(int packetBudget, long byteBudget) {
        DataPacket packet;
        int handled = 0;
        long handledBytes = 0L;
        int allowedPackets = Math.min(MAX_INBOUND_PACKETS_PER_SERVER_TICK, Math.max(packetBudget, 0));
        long allowedBytes = Math.min(MAX_INBOUND_BYTES_PER_SERVER_TICK, Math.max(byteBudget, 0L));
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
            } finally {
                if (packet instanceof LoginPacket) {
                    this.legacyLoginPending = false;
                }
            }
        }
        if (this.inboundThrottled
                && this.queuedInboundPackets.get() <= INBOUND_LOW_WATER_PACKETS
                && this.queuedInboundBytes.get() <= INBOUND_LOW_WATER_BYTES) {
            this.inboundThrottled = false;
        }
        return new InboundDrain(handled, handledBytes);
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

    private void sendPackets(BinaryStream batched, boolean borrowed) {
        CompressionProvider provider = this.compressionOut;
        try {
            int level = Server.getInstance().networkCompressionLevel;
            NativeCipherPair pair = (this.encryptionCipher != null && NukkitNative.isZlibEnabled())
                    ? this.nativeCiphers : null;
            if (pair != null && (provider == CompressionProvider.ZLIB
                    || provider == CompressionProvider.ZLIB_RAW
                    || provider == CompressionProvider.SNAPPY
                    || provider == CompressionProvider.NONE)) {
                boolean ci = this.shouldUsePrefixedCompression();
                int srcLen = batched.getCount();
                if ((!ci || provider.supportsPrefix()) && srcLen > 0 && srcLen <= 256 * 1024) {
                    int fmt = provider == CompressionProvider.ZLIB_RAW
                            ? NukkitNativeBackend.ZLIB_FMT_RAW
                            : provider == CompressionProvider.ZLIB
                                    ? NukkitNativeBackend.ZLIB_FMT_ZLIB
                                    : provider == CompressionProvider.SNAPPY
                                            ? NukkitNativeBackend.ZLIB_FMT_SNAPPY
                                            : NukkitNativeBackend.ZLIB_FMT_NONE;
                    int effectiveLevel = (provider == CompressionProvider.ZLIB_RAW
                            && srcLen < Server.getInstance().networkCompressionThreshold) ? 0 : level;
                    int bound = fmt == NukkitNativeBackend.ZLIB_FMT_NONE
                            ? srcLen
                            : pair.backend.zlibCompressBound(srcLen, fmt);
                    if (bound > 0) {
                        int prefixByte = ci ? (provider.getPrefix() & 0xFF) : -1;
                        int headerBytes = 1 + (ci ? 1 : 0);
                        int outCap = headerBytes + bound + 8;
                        ByteBuf finalPayload = PooledByteBufAllocator.DEFAULT.directBuffer(outCap);
                        boolean sent = false;
                        try {
                            if (finalPayload.hasMemoryAddress() && finalPayload.nioBufferCount() == 1
                                    && finalPayload.writableBytes() >= outCap) {
                                int wIdx = finalPayload.writerIndex();
                                int written = -1;
                                long counter = 0L;
                                synchronized (pair.state) {
                                    long encHandle = pair.encHandle();
                                    if (encHandle != 0L) {
                                        counter = this.encryptCounter.get();
                                        written = pair.backend.cipherCompressEncryptToAddress(
                                                encHandle, null, 0,
                                                batched.getBufferUnsafe(), 0, srcLen,
                                                finalPayload.memoryAddress() + wIdx, outCap,
                                                effectiveLevel, fmt, prefixByte, counter);
                                        if (written >= headerBytes + 8 && written <= outCap) {
                                            this.encryptCounter.set(counter + 1);
                                        }
                                    }
                                }
                                if (written >= headerBytes + 8 && written <= outCap) {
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
            this.sendPacket(borrowed ? PacketBatcher.compressBorrowed(provider, batched, level)
                    : provider.compress(batched, level));
        } catch (Exception e) {
            log.error("Unable to compress batched packets", e);
        }
    }

    /**
     * Compresses and sends a single packet immediately.
     * Compression prefix handling is delegated to {@link #sendPacket(byte[])}.
     */
    private ChannelFuture sendSinglePacketNow(DataPacket packet) throws Exception {
        BinaryStream batched = new BinaryStream();
        byte[] buf = packet.getBuffer();
        batched.putUnsignedVarInt(buf.length);
        batched.put(buf);
        return this.sendPacket(this.compressionOut.compress(batched, Server.getInstance().networkCompressionLevel));
    }

    private ChannelFuture sendPacket(byte[] compressedPayload) {
        boolean ci = this.shouldUsePrefixedCompression();
        if (ci && !this.compressionOut.supportsPrefix()) {
            return this.failUnsupportedPrefix();
        }

        // 池化直连缓冲：每批次新建 direct ByteBuffer 会在全局 Cleaner 锁上排队，拖慢所有网络事件循环。
        // Pooled direct buffer: a fresh direct ByteBuffer per batch queues on the global Cleaner lock and stalls every event loop.
        ByteBuf finalPayload = PooledByteBufAllocator.DEFAULT.directBuffer((ci ? 10 : 9) + compressedPayload.length); // prefix(1)+id(1)+encryption(8)+data
        finalPayload.writeByte(0xfe);

        if (this.encryptionCipher != null) {
            NativeCipherPair pair = this.nativeCiphers;
            if (pair != null) {
                int plaintextLen = (ci ? 1 : 0) + compressedPayload.length;
                if (ci) {
                    finalPayload.writeByte(this.compressionOut.getPrefix());
                }
                finalPayload.writeBytes(compressedPayload);
                int rc = -1;
                synchronized (pair.state) {
                    long encHandle = pair.encHandle();
                    if (encHandle != 0L) {
                        long counter = this.encryptCounter.get();
                        if (finalPayload.hasMemoryAddress() && finalPayload.nioBufferCount() == 1) {
                            rc = pair.backend.cipherEncryptFusedAddress(
                                    encHandle, finalPayload.memoryAddress() + 1, plaintextLen, counter);
                            if (rc == 0) {
                                finalPayload.writerIndex(1 + plaintextLen + 8);
                            }
                        } else if (finalPayload.hasArray()) {
                            rc = pair.backend.cipherEncryptFusedArray(
                                    encHandle, finalPayload.array(), finalPayload.arrayOffset() + 1, plaintextLen, counter);
                            if (rc == 0) {
                                finalPayload.writerIndex(1 + plaintextLen + 8);
                            }
                        } else {
                            byte[] tmp = new byte[plaintextLen + 8];
                            finalPayload.getBytes(1, tmp, 0, plaintextLen);
                            rc = pair.backend.cipherEncryptFusedArray(encHandle, tmp, 0, plaintextLen, counter);
                            if (rc == 0) {
                                finalPayload.writerIndex(1);
                                finalPayload.writeBytes(tmp);
                            }
                        }
                        if (rc == 0) {
                            this.encryptCounter.set(counter + 1);
                        }
                    }
                }
                if (rc != 0) {
                    finalPayload.release();
                    log.error("Packet encryption failed for {} (native rc={})",
                            player != null ? player.getName() : "unknown", rc);
                    return this.channel.newFailedFuture(new IllegalStateException("Native packet encryption failed: " + rc));
                }
            } else {
                try {
                    byte[] fullPayload = ci ? new byte[compressedPayload.length + 1] : compressedPayload;
                    if (ci) {
                        fullPayload[0] = this.compressionOut.getPrefix();
                        System.arraycopy(compressedPayload, 0, fullPayload, 1, compressedPayload.length);
                    }
                    ByteBuf compressed = Unpooled.wrappedBuffer(fullPayload);
                    ByteBuffer trailer = ByteBuffer.wrap(this.calculateChecksum(this.encryptCounter.getAndIncrement(), compressed));
                    ByteBuffer outBuffer = finalPayload.internalNioBuffer(1, compressed.readableBytes() + 8);
                    ByteBuffer inBuffer = compressed.internalNioBuffer(compressed.readerIndex(), compressed.readableBytes());
                    this.encryptionCipher.update(inBuffer, outBuffer);
                    this.encryptionCipher.update(trailer, outBuffer);
                    finalPayload.writerIndex(finalPayload.writerIndex() + compressed.readableBytes() + 8);
                } catch (Exception e) {
                    log.error("Packet encryption failed for {}", player.getName(), e);
                }
            }
        }else {
            if (ci) {
                finalPayload.writeByte(this.compressionOut.getPrefix());
            }

            finalPayload.writeBytes(compressedPayload);
        }

        return this.channel.writeAndFlush(finalPayload);
    }

    /**
     * 协商出的编码写不出 ≥1.20.60 的前缀：客户端 RakNet 版本与游戏版本互相矛盾，继续发只会逐批静默丢包。
     * <p>The negotiated codec cannot emit the ≥1.20.60 prefix: the client's RakNet version and game version
     * contradict each other, and every further batch would be dropped silently.
     */
    private ChannelFuture failUnsupportedPrefix() {
        if (!this.prefixUnavailableClosed) {
            this.prefixUnavailableClosed = true;
            log.error("Closing session {}: compression {} has no batch prefix but protocol {} requires one (raknetProtocol={})",
                    this.playerLabel(), this.compressionOut, this.getBedrockProtocol(),
                    this.state.getProtocol().getRaknetProtocol());
            this.disconnect("Your client does not support this game version over this connection");
        }
        // 批次未写出：必须如实失败，否则 DIRECT_WRITE 监听器会按成功执行回调（如在断连后启用加密并改写登录相位）
        // The batch was never written: report honest failure, or DIRECT_WRITE listeners run success
        // callbacks (e.g. enabling encryption after the disconnect and rewriting the login phase)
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
        if (!this.shouldUsePrefixedCompressionAfterNegotiation()) {
            return;
        }
        Preconditions.checkNotNull(compression, "compression");
        this.state.getSecurity().setLegacyInboundCompression(compression);
        this.state.getSecurity().setLegacyInboundGraceWindow(true);
    }

    @Override
    public void endLegacyInboundCompressionGraceWindow() {
        this.state.getSecurity().setLegacyInboundGraceWindow(false);
        this.state.getSecurity().setLegacyInboundCompression(null);
    }

    @Override
    public void beginLegacyInboundEncryptionGraceWindow() {
        this.state.getSecurity().setLegacyInboundEncryptionGraceWindow(true);
    }

    @Override
    public void endLegacyInboundEncryptionGraceWindow() {
        this.state.getSecurity().setLegacyInboundEncryptionGraceWindow(false);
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

    public RakChildChannel getChannel() {
        return this.channel;
    }

    public String getDisconnectReason() {
        return this.disconnectReason;
    }

    public boolean isPendingLoginTimedOut(long nowNanos, int timeoutMillis) {
        return isPendingLoginTimedOut(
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
        return isLoginPhaseTimedOut(login.getPhase(), login.getLastActivityNanos(), login.getPhaseStartedNanos(),
                this.isTransportAlive(), nowNanos, timeoutMillis);
    }

    /**
     * Whether RakNet still hears from the client (datagrams within the last five seconds).
     */
    private boolean isTransportAlive() {
        RakSessionCodec codec = channel.rakPipeline().get(RakSessionCodec.class);
        return codec != null && !codec.isClosed() && !codec.isStale();
    }

    @Override
    public void setEncryption(SecretKey encryptionKey, Cipher encryptionCipher, Cipher decryptionCipher) {
        NativeCipherPair oldPair = this.nativeCiphers;
        if (oldPair != null) {
            this.nativeCiphers = null;
            oldPair.close();
        }
        this.encryptionKey = encryptionKey;
        this.encryptionCipher = encryptionCipher;
        this.decryptionCipher = decryptionCipher;
        byte[] keyBytes = encryptionKey != null ? encryptionKey.getEncoded() : null;
        this.nativeCiphers = tryCreateNativeCiphers(keyBytes, encryptionCipher, decryptionCipher);
        this.state.getSecurity().setEncryptionEnabled(encryptionKey != null && encryptionCipher != null && decryptionCipher != null);
    }

    private static NativeCipherPair tryCreateNativeCiphers(byte[] keyBytes, Cipher enc, Cipher dec) {
        if (!NukkitNative.isCryptoEnabled() || keyBytes == null || keyBytes.length != 32 || enc == null || dec == null) {
            return null;
        }
        if (enc.getClass() != Cipher.class || dec.getClass() != Cipher.class) {
            return null;
        }
        String alg = enc.getAlgorithm();
        if (alg == null || !alg.equals(dec.getAlgorithm())) {
            return null;
        }
        boolean useCtr;
        if ("AES/CTR/NoPadding".equalsIgnoreCase(alg)) {
            useCtr = true;
        } else if ("AES/CFB8/NoPadding".equalsIgnoreCase(alg)) {
            useCtr = false;
        } else {
            return null;
        }
        // Verify IV matches standard Bedrock derivation so custom/mock Cipher IVs stay on Java Cipher.
        byte[] encIv = enc.getIV();
        byte[] decIv = dec.getIV();
        if (encIv == null || decIv == null || encIv.length != 16 || decIv.length != 16 || !Arrays.equals(encIv, decIv)) {
            return null;
        }
        if (useCtr) {
            for (int i = 0; i < 12; i++) {
                if (encIv[i] != keyBytes[i]) return null;
            }
            if (encIv[12] != 0 || encIv[13] != 0 || encIv[14] != 0 || encIv[15] != 2) return null;
        } else {
            for (int i = 0; i < 16; i++) {
                if (encIv[i] != keyBytes[i]) return null;
            }
        }
        NukkitNativeBackend backend = NukkitNative.backend();
        if (backend == null) {
            return null;
        }
        long encHandle = backend.cipherCreate(keyBytes, useCtr, true);
        if (encHandle == 0L) {
            return null;
        }
        long decHandle = backend.cipherCreate(keyBytes, useCtr, false);
        if (decHandle == 0L) {
            backend.cipherDestroy(encHandle);
            return null;
        }
        return new NativeCipherPair(backend, encHandle, decHandle);
    }

    @Override
    public long getPing() {
        RakSessionCodec codec = channel.rakPipeline().get(RakSessionCodec.class);
        if (codec == null) {
            return -1;
        }
        return codec.getPing();
    }

    private byte[] calculateChecksum(long count, ByteBuf payload) {
        Sha256 hash = HASH_LOCAL.get();
        byte[] counter = CHECKSUM_COUNTER_LOCAL.get();
        try {
            // Bedrock hashes the packet counter as exactly eight little-endian bytes.
            for (int i = 0; i < Long.BYTES; i++) {
                counter[i] = (byte) (count >>> (i * Byte.SIZE));
            }
            ByteBuffer keyBuffer = ByteBuffer.wrap(this.encryptionKey.getEncoded());
            hash.update(counter);
            hash.update(payload.internalNioBuffer(payload.readerIndex(), payload.readableBytes()));
            hash.update(keyBuffer);
            byte[] digested = hash.digest();
            return Arrays.copyOf(digested, 8);
        } finally {
            hash.reset();
        }
    }

    private int getBedrockProtocol() {
        GameVersion gameVersion = this.state.getProtocol().getGameVersion();
        if (gameVersion != null) {
            return gameVersion.getProtocol();
        }
        if (this.player != null) {
            return this.player.protocol;
        }
        return Integer.MAX_VALUE;
    }

    private boolean shouldUsePrefixedCompression() {
        int protocol = this.getBedrockProtocol();
        return this.state.getSecurity().isCompressionInitialized()
                && protocol != Integer.MAX_VALUE
                && protocol >= ProtocolInfo.v1_20_60;
    }

    private boolean shouldUsePrefixedCompressionAfterNegotiation() {
        int protocol = this.getBedrockProtocol();
        return protocol != Integer.MAX_VALUE && protocol >= ProtocolInfo.v1_20_60;
    }

    private String playerLabel() {
        return this.player == null ? String.valueOf(this.channel.remoteAddress()) : this.player.getName();
    }

    private InboundBatchDecodeResult processInboundBatch(byte[] packetBuffer, boolean ci, CompressionProvider receivedCompression) {
        try {
            if (!ci) {
                List<DataPacket> decoded = new ObjectArrayList<>();
                Network.BatchProcessResult measured = this.server.getNetwork().processBatchMeasured(
                        packetBuffer, decoded, receivedCompression,
                        this.channel.config().getProtocolVersion(), this.player, false);
                if (!measured.success()) {
                    this.logMalformedBatch(measured.failure(),
                            "[{}] Failed to decode batch packet ({} bytes, non-prefixed, compression={})",
                            this.playerLabel(), packetBuffer.length, this.compressionIn);
                    return InboundBatchDecodeResult.failed(
                            measured.decompressedBytes(), measured.framedPackets(), measured.failure());
                }
                return InboundBatchDecodeResult.legacy(
                        receivedCompression, decoded, measured.decompressedBytes(), measured.framedPackets());
            }

            InboundBatchDecodeResult result = decodeInboundPrefixedBatch(
                    this.server.getNetwork(),
                    packetBuffer,
                    this.state.getSecurity().getLegacyInboundCompression(),
                    this.state.getSecurity().isLegacyInboundGraceWindow(),
                    this.channel.config().getProtocolVersion(),
                    this.player
            );
            if (!result.success()) {
                this.logMalformedBatch(result.failure(),
                        "[{}] Failed to decode batch packet ({} bytes, prefixed, prefix=0x{}, compressionIn={}, raknetProtocol={}, legacyFallback={})",
                        this.playerLabel(), packetBuffer.length,
                        packetBuffer.length > 0 ? Integer.toHexString(packetBuffer[0] & 0xFF) : "-",
                        this.compressionIn, this.channel.config().getProtocolVersion(),
                        this.state.getSecurity().isLegacyInboundGraceWindow());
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
            return InboundBatchDecodeResult.failed(
                    (int) DECODE_BYTES_RESERVATION, (int) FRAME_TOKENS_RESERVATION, e);
        }
    }

    static InboundBatchDecodeResult decodeInboundPrefixedBatch(Network network, byte[] packetBuffer, CompressionProvider legacyCompression,
                                                               boolean allowLegacyFallback, int raknetProtocol, Player player) {
        if (packetBuffer.length == 0) {
            log.debug("Prefixed batch decode failed: empty packet buffer");
            return InboundBatchDecodeResult.failed(0, 0, null);
        }

        int workBytes = 0;
        int framedPackets = 0;
        Throwable failure = null;
        CompressionProvider prefixedCompression = tryResolveCompressionByPrefix(packetBuffer[0], raknetProtocol);
        if (prefixedCompression != null && packetBuffer.length > 1) {
            List<DataPacket> prefixedPackets = new ObjectArrayList<>();
            // Skip the 1-byte compression prefix; copy cost is negligible vs decompression
            byte[] prefixedPayload = Arrays.copyOfRange(packetBuffer, 1, packetBuffer.length);
            Network.BatchProcessResult measured = network.processBatchMeasured(
                    prefixedPayload, prefixedPackets, prefixedCompression, raknetProtocol, player, false);
            workBytes += measured.decompressedBytes();
            framedPackets += measured.framedPackets();
            failure = measured.failure();
            if (measured.success()) {
                return InboundBatchDecodeResult.prefixed(
                        prefixedCompression, prefixedPackets, workBytes, framedPackets);
            }
            log.debug("Prefixed batch decode failed: processBatch returned false (compression={}, {} bytes, raknetProtocol={})",
                    prefixedCompression, prefixedPayload.length, raknetProtocol);
        } else if (prefixedCompression == null) {
            log.debug("Prefixed batch decode: unknown compression prefix 0x{} (raknetProtocol={})",
                    Integer.toHexString(packetBuffer[0] & 0xFF), raknetProtocol);
        } else {
            log.debug("Prefixed batch decode: buffer too short after prefix ({} bytes)", packetBuffer.length);
        }

        if (allowLegacyFallback && legacyCompression != null) {
            List<DataPacket> legacyPackets = new ObjectArrayList<>();
            Network.BatchProcessResult measured = network.processBatchMeasured(
                    packetBuffer, legacyPackets, legacyCompression, raknetProtocol, player, false);
            workBytes += measured.decompressedBytes();
            framedPackets += measured.framedPackets();
            if (measured.failure() != null) {
                failure = measured.failure();
            }
            if (measured.success()) {
                return InboundBatchDecodeResult.legacy(
                        legacyCompression, legacyPackets, workBytes, framedPackets);
            }
            log.debug("Prefixed batch decode: legacy fallback also failed (compression={})", legacyCompression);
        }
        return InboundBatchDecodeResult.failed(workBytes, framedPackets, failure);
    }

    private static CompressionProvider tryResolveCompressionByPrefix(byte prefix, int raknetProtocol) {
        try {
            return CompressionProvider.byPrefix(prefix, raknetProtocol);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /**
     * Upper bound for a resource pack download that keeps the transport alive.
     */
    static final long RESOURCE_PACK_PHASE_MAX_NANOS = TimeUnit.MINUTES.toNanos(10);

    /**
     * Login phase timeout that does not cut a resource pack download in progress.
     * <p>
     * The server queues pack chunks into RakNet much faster than a slow client receives them, and the
     * client asks for the next pack only after the current one is complete. Measured from the last
     * request or the last queued chunk, a 6.7 MB pack on a mobile link crossed the login timeout while
     * the client was still acknowledging data, and the player was dropped in the middle of the download.
     * PocketMine-MP applies its login timeout only until the login packet and never times out the
     * download itself. Here the download is allowed while the transport is alive, up to a hard cap.
     */
    static boolean isLoginPhaseTimedOut(SessionLoginPhase phase, long lastActivityNanos, long phaseStartedNanos,
                                        boolean transportAlive, long nowNanos, int timeoutMillis) {
        if (!isLoginPhaseTimedOut(phase, lastActivityNanos, nowNanos, timeoutMillis)) {
            return false;
        }
        return !(phase == SessionLoginPhase.RESOURCE_PACK && transportAlive
                && nowNanos - phaseStartedNanos < RESOURCE_PACK_PHASE_MAX_NANOS);
    }

    static boolean isLoginPhaseTimedOut(SessionLoginPhase phase, long lastActivityNanos, long nowNanos, int timeoutMillis) {
        if (timeoutMillis <= 0 || phase == SessionLoginPhase.LOGGED_IN || phase == SessionLoginPhase.DISCONNECTED) {
            return false;
        }
        return nowNanos - lastActivityNanos >= TimeUnit.MILLISECONDS.toNanos(timeoutMillis);
    }

    static boolean isPendingLoginTimedOut(boolean channelActive, SessionLoginPhase phase, long lastActivityNanos,
                                          long childChannelAcceptedNanos, long nowNanos, int timeoutMillis) {
        if (channelActive) {
            return isLoginPhaseTimedOut(phase, lastActivityNanos, nowNanos, timeoutMillis);
        }
        if (timeoutMillis <= 0 || phase == SessionLoginPhase.LOGGED_IN || phase == SessionLoginPhase.DISCONNECTED) {
            return false;
        }
        return nowNanos - childChannelAcceptedNanos >= TimeUnit.MILLISECONDS.toNanos(timeoutMillis);
    }

    /**
     * 登录后的畸形批次在滑动窗口预算内隔离，超窗则断连；正常流量不清空窗口，登录前保持快速失败。
     * <p>
     * Isolate malformed batches after login up to a sliding-window budget; exceeding it disconnects.
     * Successful traffic does not clear the window. Login stays fail-closed.
     */
    boolean keepPlayingSessionAfterMalformedBatch(long nowNanos) {
        if (this.player == null
                || this.state.getLogin().getPhase().ordinal() < SessionLoginPhase.LOGGED_IN.ordinal()
                || this.state.getLogin().getPhase() == SessionLoginPhase.DISCONNECTED) {
            return false;
        }
        long cutoff = nowNanos - MALFORMED_BATCH_WINDOW_NANOS;
        while (!this.malformedBatches.isEmpty() && this.malformedBatches.peekFirst() <= cutoff) {
            this.malformedBatches.removeFirst();
        }
        this.malformedBatches.addLast(nowNanos);
        return this.malformedBatches.size() <= MAX_MALFORMED_BATCHES_WHILE_PLAYING;
    }

    boolean enqueueDecodedBatch(List<DataPacket> packets) {
        if (packets.isEmpty()) {
            return true;
        }
        long batchBytes = 0L;
        boolean legacyLogin = false;
        for (DataPacket packet : packets) {
            batchBytes += packetBytes(packet);
            if (packet instanceof LoginPacket login && login.getProtocol() <= ProtocolInfo.v1_5_0
                    && this.state.getProtocol().getRaknetProtocol() == 8) {
                legacyLogin = true;
            }
        }
        int queuedPackets = this.queuedInboundPackets.get();
        long queuedBytes = this.queuedInboundBytes.get();
        if (queuedPackets + packets.size() > MAX_QUEUED_INBOUND_PACKETS
                || queuedBytes + batchBytes > MAX_QUEUED_INBOUND_BYTES) {
            this.inboundThrottled = true;
            this.logInboundThrottle(queuedPackets, queuedBytes, packets.size(), batchBytes);
            return false;
        }

        this.queuedInboundPackets.addAndGet(packets.size());
        this.queuedInboundBytes.addAndGet(batchBytes);
        // 入队前暂停后续批次解码，直到主线程确定旧版包头和协议。
        // Pause decoding before publishing Login until the main thread selects the legacy header and protocol.
        if (legacyLogin) {
            this.legacyLoginPending = true;
        }
        this.inbound.addAll(packets);
        if (queuedPackets + packets.size() >= MAX_QUEUED_INBOUND_PACKETS
                || queuedBytes + batchBytes >= MAX_QUEUED_INBOUND_BYTES) {
            this.inboundThrottled = true;
        }
        return true;
    }

    int queuedInboundPacketCount() {
        return this.queuedInboundPackets.get();
    }

    long queuedInboundByteCount() {
        return this.queuedInboundBytes.get();
    }

    boolean isInboundThrottled() {
        return this.inboundThrottled;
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
        if (this.ingressDecodeBytes < DECODE_BYTES_RESERVATION
                || this.ingressFrameTokens < FRAME_TOKENS_RESERVATION) {
            return false;
        }
        this.ingressDecodeBytes -= DECODE_BYTES_RESERVATION;
        this.ingressFrameTokens -= FRAME_TOKENS_RESERVATION;
        return true;
    }

    void settleIngressBudget(int decodedBytes, int framedPackets, long nowNanos) {
        this.refillIngressBudget(nowNanos);
        this.ingressDecodeBytes = Math.max(0D, Math.min(MAX_INGRESS_DECODE_BYTES,
                this.ingressDecodeBytes + DECODE_BYTES_RESERVATION - decodedBytes));
        this.ingressFrameTokens = Math.max(0D, Math.min(MAX_INGRESS_FRAME_TOKENS,
                this.ingressFrameTokens + FRAME_TOKENS_RESERVATION - framedPackets));
    }

    private void refillIngressBudget(long nowNanos) {
        if (nowNanos <= this.lastIngressRefillNanos) {
            return;
        }
        double elapsedSeconds = (nowNanos - this.lastIngressRefillNanos) / 1_000_000_000D;
        this.lastIngressRefillNanos = nowNanos;
        this.ingressBatchTokens = Math.min(MAX_INGRESS_BATCH_TOKENS,
                this.ingressBatchTokens + elapsedSeconds * INGRESS_BATCH_TOKENS_PER_SECOND);
        this.ingressCompressedBytes = Math.min(MAX_INGRESS_COMPRESSED_BYTES,
                this.ingressCompressedBytes + elapsedSeconds * INGRESS_COMPRESSED_BYTES_PER_SECOND);
        this.ingressDecodeBytes = Math.min(MAX_INGRESS_DECODE_BYTES,
                this.ingressDecodeBytes + elapsedSeconds * INGRESS_DECODE_BYTES_PER_SECOND);
        this.ingressFrameTokens = Math.min(MAX_INGRESS_FRAME_TOKENS,
                this.ingressFrameTokens + elapsedSeconds * INGRESS_FRAME_TOKENS_PER_SECOND);
    }

    private boolean isPlayingSession() {
        return this.player != null
                && this.state.getLogin().getPhase().ordinal() >= SessionLoginPhase.LOGGED_IN.ordinal()
                && this.state.getLogin().getPhase() != SessionLoginPhase.DISCONNECTED;
    }

    private void rejectWireIngress(int wireBytes) {
        log.warn("[{}] Wire ingress budget exhausted (wireBytes={}); closing before decrypt",
                this.playerLabel(), wireBytes);
        this.disconnect("Too much inbound data");
        this.channel.close();
    }

    private void rejectOversizedWirePacket(int wireBytes) {
        log.warn("[{}] Closing session: inbound frame of {} bytes exceeds hard limit {}",
                this.playerLabel(), wireBytes, MAX_INBOUND_WIRE_BYTES);
        this.disconnect("Too big packet");
        this.channel.close();
    }

    private static int packetBytes(DataPacket packet) {
        return packet.inboundAccountingBytes();
    }

    public record InboundDrain(int packets, long bytes) {
    }

    private boolean tryReadEncryptedInboundFused(NativeCipherPair pair, ByteBuf buffer,
                                                 int totalLen, boolean ci, long ingressNowNanos) {
        if (!ci || !NukkitNative.isCryptoEnabled() || !NukkitNative.isZlibEnabled()) {
            return false;
        }
        int payloadBytes = totalLen - 8;
        if (payloadBytes <= 1 || payloadBytes > FUSED_INBOUND_WIRE_CAP) {
            return false;
        }
        this.drainDeferredInbound();
        if (this.disconnectReason != null) {
            return true;
        }
        if (this.state.getSecurity().isLegacyInboundEncryptionGraceWindow()
                || this.state.getSecurity().isLegacyInboundGraceWindow()
                || this.inboundThrottled || this.legacyLoginPending
                || !this.inboundBacklog.isEmpty()) {
            return false;
        }
        Network network = this.server.getNetwork();
        if (network == null || network.getClass() != Network.class) {
            return false;
        }
        FusedInboundScratch sc = FUSED_INBOUND_SCRATCH.get();
        if (sc.inUse) {
            return false;
        }
        int rIdx = buffer.readerIndex();
        boolean hasAddr = buffer.hasMemoryAddress() && buffer.nioBufferCount() == 1;
        boolean hasArr = !hasAddr && buffer.hasArray();
        if (!hasAddr && !hasArr) {
            buffer.getBytes(rIdx, sc.composite, 0, totalLen);
        }
        if (!this.reserveDecodeIngressBudget(ingressNowNanos)) {
            return false;
        }
        boolean budgetSettled = false;
        sc.inUse = true;
        try {
            int raknetProtocol = this.channel.config().getProtocolVersion();
            Server srv = Server.getInstance();
            int defaultFmt = (raknetProtocol >= 10 || (raknetProtocol == 8 && srv != null && srv.netEaseMode))
                    ? NukkitNativeBackend.ZLIB_FMT_RAW
                    : NukkitNativeBackend.ZLIB_FMT_ZLIB;
            int[] status = sc.status3;
            status[0] = -1;
            status[1] = 0;
            status[2] = 0;
            boolean scanFrames = NukkitNative.isInboundEnabled() && payloadBytes >= 140;
            int maxScanPackets = scanFrames ? FUSED_INBOUND_MAX_SCAN_PACKETS : 0;
            int[] scanQuads = scanFrames ? sc.quads : null;
            long count = this.decryptCounter.get();
            int decLen;
            synchronized (pair.state) {
                long decHandle = pair.decHandle();
                if (decHandle == 0L) {
                    budgetSettled = true;
                    this.settleIngressBudget(0, 0, ingressNowNanos);
                    return true;
                }
                if (hasAddr) {
                    decLen = pair.backend.cipherDecryptVerifyDecompressScanAddress(
                            decHandle, buffer.memoryAddress() + rIdx, totalLen, count,
                            true, defaultFmt, sc.dst, 0, FUSED_INBOUND_DST_CAP, maxScanPackets, scanQuads, status);
                } else if (hasArr) {
                    decLen = pair.backend.cipherDecryptVerifyDecompressScanArray(
                            decHandle, buffer.array(), buffer.arrayOffset() + rIdx, totalLen, count,
                            true, defaultFmt, sc.dst, 0, FUSED_INBOUND_DST_CAP, maxScanPackets, scanQuads, status);
                } else {
                    decLen = pair.backend.cipherDecryptVerifyDecompressScanArray(
                            decHandle, sc.composite, 0, totalLen, count,
                            true, defaultFmt, sc.dst, 0, FUSED_INBOUND_DST_CAP, maxScanPackets, scanQuads, status);
                }
                if (decLen >= 0) {
                    this.decryptCounter.set(count + 1);
                }
            }
            if (decLen < 0) {
                budgetSettled = true;
                this.settleIngressBudget(0, 0, ingressNowNanos);
                return false;
            }
            int st = status[0];
            if (st == NukkitNativeBackend.DEC_STATUS_BAD_CHECKSUM) {
                budgetSettled = true;
                this.settleIngressBudget(0, 0, ingressNowNanos);
                this.disconnect("Invalid checksum");
                log.debug("Encrypted packet {} has invalid checksum (native fused)", count);
                return true;
            }
            if (st == NukkitNativeBackend.DEC_STATUS_FALLBACK_INPLACE) {
                byte[] verifiedPlaintext = new byte[payloadBytes];
                if (!hasAddr && !hasArr) {
                    System.arraycopy(sc.composite, 0, verifiedPlaintext, 0, payloadBytes);
                } else {
                    buffer.getBytes(rIdx, verifiedPlaintext, 0, payloadBytes);
                }
                buffer.skipBytes(payloadBytes);
                InboundBatchDecodeResult fallbackRes = this.processInboundBatch(verifiedPlaintext, true, this.compressionIn);
                budgetSettled = true;
                this.settleIngressBudget(fallbackRes.workBytes(), fallbackRes.framedPackets(), ingressNowNanos);
                if (fallbackRes.success()) {
                    if (!this.enqueueDecodedBatch(fallbackRes.packets())) {
                        this.inboundBacklog.holdDecoded(fallbackRes.packets());
                    }
                } else {
                    this.handleMalformedInboundBatch(ingressNowNanos);
                }
                return true;
            }

            buffer.skipBytes(payloadBytes);
            CompressionProvider resolved = switch (status[1]) {
                case 0 -> CompressionProvider.ZLIB_RAW;
                case 1 -> CompressionProvider.ZLIB;
                case 3 -> CompressionProvider.SNAPPY;
                case 0xFF -> CompressionProvider.NONE;
                default -> this.compressionIn;
            };
            List<DataPacket> decodedPackets = new ObjectArrayList<>();
            Network.BatchProcessResult measured;
            if (status[2] > 0 && scanQuads != null) {
                measured = network.decodePrescannedBatchDirect(
                        sc.dst, decLen, scanQuads, status[2],
                        decodedPackets, resolved, raknetProtocol, this.player, false);
            } else {
                measured = network.decodeDecompressedBatchDirect(
                        sc.dst, decLen, decodedPackets, resolved, raknetProtocol, this.player, false);
            }
            budgetSettled = true;
            this.settleIngressBudget(measured.decompressedBytes(), measured.framedPackets(), ingressNowNanos);
            if (!measured.success()) {
                this.logMalformedBatch(measured.failure(),
                        "[{}] Failed to decode batch packet ({} bytes, prefixed, prefix=0x{}, compressionIn={}, raknetProtocol={}, legacyFallback={})",
                        this.playerLabel(), payloadBytes,
                        Integer.toHexString(status[1] & 0xFF),
                        this.compressionIn, raknetProtocol, false);
                this.handleMalformedInboundBatch(ingressNowNanos);
                return true;
            }
            this.compressionIn = resolved;
            this.state.getSecurity().setCompressionIn(resolved);
            this.endLegacyInboundCompressionGraceWindow();
            if (!this.enqueueDecodedBatch(decodedPackets)) {
                this.inboundBacklog.holdDecoded(decodedPackets);
            }
            return true;
        } finally {
            if (!budgetSettled) {
                this.settleIngressBudget(0, 0, ingressNowNanos);
            }
            sc.inUse = false;
        }
    }

    /** Called only on the event loop. Never decrypt retained payloads a second time. */
    void drainDeferredInbound() {
        while (this.disconnectReason == null) {
            List<DataPacket> pending = this.inboundBacklog.pendingDecoded();
            if (pending != null) {
                if (!this.enqueueDecodedBatch(pending)) return;
                this.inboundBacklog.clearDecoded();
            }
            if (this.inboundThrottled || this.inboundBacklog.isEmpty() || this.legacyLoginPending) return;
            long nowNanos = System.nanoTime();
            if (!this.reserveDecodeIngressBudget(nowNanos)) return;
            InboundBatchBacklog.EncodedBatch batch = this.inboundBacklog.poll();
            if (batch == null) return;
            InboundBatchDecodeResult decoded = this.processInboundBatch(batch.payload(), batch.prefixed(), batch.compression());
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

        InetAddress malformedAddress = this.channel.remoteAddress().getAddress();
        boolean blockMalformedAddress = shouldBlockAddressAfterMalformed(
                this.state.getLogin().getPhase(), malformedAddress);
        this.disconnect("Sent malformed packet");
        Server.getInstance().getScheduler().scheduleDelayedTask(InternalPlugin.INSTANCE, () -> {
            try {
                this.channel.close();
                if (blockMalformedAddress) {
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
                && nowNanos - this.lastInboundThrottleLogNanos < DIAGNOSTIC_LOG_INTERVAL_NANOS) {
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
                && nowNanos - this.lastMalformedLogNanos < DIAGNOSTIC_LOG_INTERVAL_NANOS) {
            return;
        }
        this.lastMalformedLogNanos = nowNanos;
        Object[] withCause = Arrays.copyOf(arguments, arguments.length + 1);
        withCause[arguments.length] = failure == null ? "unknown" : failure.toString();
        log.warn(message + ", cause={}", withCause);
    }

    static boolean shouldBlockAddressAfterMalformed(SessionLoginPhase phase, InetAddress address) {
        return address != null
                && !address.isSiteLocalAddress()
                && phase.ordinal() >= SessionLoginPhase.LOGIN_RECEIVED.ordinal()
                && phase.ordinal() < SessionLoginPhase.LOGGED_IN.ordinal();
    }

    record InboundBatchDecodeResult(boolean success, CompressionProvider compression, boolean prefixed,
                                    List<DataPacket> packets, int workBytes, int framedPackets,
                                    Throwable failure) {

        static InboundBatchDecodeResult failed(int workBytes, int framedPackets, Throwable failure) {
            return new InboundBatchDecodeResult(
                    false, null, false, List.of(), workBytes, framedPackets, failure);
        }

        static InboundBatchDecodeResult prefixed(CompressionProvider compression, List<DataPacket> packets,
                                                 int workBytes, int framedPackets) {
            return new InboundBatchDecodeResult(
                    true, compression, true, packets, workBytes, framedPackets, null);
        }

        static InboundBatchDecodeResult legacy(CompressionProvider compression, List<DataPacket> packets,
                                               int workBytes, int framedPackets) {
            return new InboundBatchDecodeResult(
                    true, compression, false, packets, workBytes, framedPackets, null);
        }
    }

}
