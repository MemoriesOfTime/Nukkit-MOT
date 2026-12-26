package cn.nukkit.network;

import cn.nukkit.*;
import cn.nukkit.network.process.DataPacketManager;
import cn.nukkit.network.protocol.*;
import cn.nukkit.network.protocol.netease.*;
import cn.nukkit.network.protocol.v113.*;
import cn.nukkit.utils.BinaryStream;
import cn.nukkit.utils.Utils;
import cn.nukkit.utils.VarInt;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.extern.log4j.Log4j2;
import org.jetbrains.annotations.NotNull;
import oshi.SystemInfo;
import oshi.hardware.NetworkIF;

import javax.annotation.Nonnegative;
import java.io.ByteArrayInputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ProtocolException;
import java.nio.ByteBuffer;
import java.util.*;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * @author MagicDroidX
 * Nukkit Project
 */
@Log4j2
public class Network {

    private static final int MAX_BATCH_PACKET_COUNT = 1300;

    public static final byte CHANNEL_NONE = 0;
    public static final byte CHANNEL_PRIORITY = 1; //Priority channel, only to be used when it matters
    public static final byte CHANNEL_WORLD_CHUNKS = 2; //Chunk sending
    public static final byte CHANNEL_MOVEMENT = 3; //Movement sending
    public static final byte CHANNEL_BLOCKS = 4; //Block updates or explosions
    public static final byte CHANNEL_WORLD_EVENTS = 5; //Entity, level or blockentity entity events
    public static final byte CHANNEL_ENTITY_SPAWNING = 6; //Entity spawn/despawn channel
    public static final byte CHANNEL_TEXT = 7; //Chat and other text stuff
    public static final byte CHANNEL_END = 31;

    private PacketPool packetPool113;
    private PacketPool packetPool137;
    private PacketPool packetPool137NetEase;
    private PacketPool packetPoolCurrent;
    private PacketPool packetPoolCurrentNetEase;

    private final Server server;

    private final Set<SourceInterface> interfaces = new CopyOnWriteArraySet<>();

    private final Set<AdvancedSourceInterface> advancedInterfaces = new HashSet<>();

    /*private double upload = 0;
    private double download = 0;*/

    private String name;
    private String subName;

    private final List<NetworkIF> hardWareNetworkInterfaces;
    private final AtomicBoolean networkStatisticsPending = new AtomicBoolean();
    private final AtomicBoolean networkStatisticsFailureReported = new AtomicBoolean();
    private volatile NetworkStatisticsSnapshot networkStatistics;

    private record NetworkStatisticsSnapshot(long sent, long received, long upload, long download) {
    }

    public Network(Server server) {
        this.registerPackets();
        DataPacketManager.registerDefaultProcessors();
        this.server = server;
        List<NetworkIF> tmpIfs = null;
        try {
            tmpIfs = new SystemInfo().getHardware().getNetworkIFs();
        } catch (Throwable t) {
            log.warn(Server.getInstance().getLanguage().get("nukkit.start.hardwareMonitorDisabled"));
        } finally {
            this.hardWareNetworkInterfaces = tmpIfs;
        }
    }

    @Deprecated
    public void addStatistics(double upload, double download) {
        /*this.upload += upload;
        this.download += download;*/
    }

    public double getUpload() {
        NetworkStatisticsSnapshot snapshot = networkStatistics;
        return snapshot == null ? 0 : snapshot.upload;
    }

    public double getDownload() {
        NetworkStatisticsSnapshot snapshot = networkStatistics;
        return snapshot == null ? 0 : snapshot.download;
    }

    /**
     * Request a host NIC sample without performing hardware I/O on the tick thread.
     * The getters expose byte deltas between the latest two completed samples,
     * preserving the historical units (not an elapsed-time-normalized rate).
     */
    public void resetStatistics() {
        if (hardWareNetworkInterfaces == null || hardWareNetworkInterfaces.isEmpty()
                || !networkStatisticsPending.compareAndSet(false, true)) {
            return;
        }
        try {
            // This pool is owned and stopped by ServerScheduler. Single-flight keeps
            // slow OSHI reads from creating a backlog or overlapping NIC updates.
            server.getScheduler().getAsyncPool().execute(this::sampleNetworkStatistics);
        } catch (RuntimeException e) {
            networkStatisticsPending.set(false);
            reportNetworkStatisticsFailure(e);
        }
    }

    private void sampleNetworkStatistics() {
        try {
            long sent = 0;
            long received = 0;
            for (NetworkIF networkIF : hardWareNetworkInterfaces) {
                networkIF.updateAttributes();
                sent += networkIF.getBytesSent();
                received += networkIF.getBytesRecv();
            }
            NetworkStatisticsSnapshot previous = networkStatistics;
            // Publish totals and their deltas together, only after every NIC was read.
            networkStatistics = new NetworkStatisticsSnapshot(sent, received,
                    previous == null ? 0 : sent - previous.sent,
                    previous == null ? 0 : received - previous.received);
            networkStatisticsFailureReported.set(false);
        } catch (RuntimeException e) {
            // Keep the last complete sample; a later tick may retry the read.
            reportNetworkStatisticsFailure(e);
        } finally {
            networkStatisticsPending.set(false);
        }
    }

    private void reportNetworkStatisticsFailure(RuntimeException error) {
        if (networkStatisticsFailureReported.compareAndSet(false, true)) {
            log.warn("Unable to refresh host network statistics; retaining the last complete sample", error);
        }
    }

    public Set<SourceInterface> getInterfaces() {
        return interfaces;
    }

    public void processInterfaces() {
        for (SourceInterface interfaz : this.interfaces) {
            try {
                interfaz.process();
            } catch (Exception e) {
                if (Nukkit.DEBUG > 1) {
                    this.server.getLogger().logException(e);
                }

                interfaz.emergencyShutdown();
                this.unregisterInterface(interfaz);
                log.fatal(this.server.getLanguage().translateString("nukkit.server.networkError", new String[]{interfaz.getClass().getName(), Utils.getExceptionMessage(e)}));
            }
        }
    }

    public void registerInterface(SourceInterface interfaz) {
        this.interfaces.add(interfaz);
        if (interfaz instanceof AdvancedSourceInterface) {
            this.advancedInterfaces.add((AdvancedSourceInterface) interfaz);
            ((AdvancedSourceInterface) interfaz).setNetwork(this);
        }
        interfaz.setName(this.name + "!@#" + this.subName);
    }

    public void unregisterInterface(SourceInterface sourceInterface) {
        this.interfaces.remove(sourceInterface);
        if (sourceInterface instanceof AdvancedSourceInterface) {
            this.advancedInterfaces.remove(sourceInterface);
        }
    }

    public void setName(String name) {
        this.name = name;
        this.updateName();
    }

    public String getName() {
        return name;
    }

    public String getSubName() {
        return subName;
    }

    public void setSubName(String subName) {
        this.subName = subName;
    }

    public void updateName() {
        for (SourceInterface interfaz : this.interfaces) {
            interfaz.setName(this.name + "!@#" + this.subName);
        }
    }

    @Deprecated
    public void registerPacket(byte id, Class<? extends DataPacket> clazz) {
        this.registerPacket(ProtocolInfo.v1_2_0, id, clazz);
        this.registerPacket(ProtocolInfo.CURRENT_PROTOCOL, id, clazz);
    }

    public void registerPacket(@Nonnegative int protocol, byte id, Class<? extends DataPacket> clazz) {
        this.registerPacketForProtocolBranches(protocol, ProtocolInfo.toNewProtocolID(id), clazz);
    }

    public void registerPacket(@NotNull GameVersion gameVersion, byte id, Class<? extends DataPacket> clazz) {
        Objects.requireNonNull(gameVersion, "gameVersion");
        this.registerPacket0(gameVersion, ProtocolInfo.toNewProtocolID(id), clazz);
    }

    public void registerNetEasePacket(@NotNull GameVersion gameVersion, byte id, Class<? extends DataPacket> clazz) {
        this.registerPacket(requireNetEaseGameVersion(gameVersion), id, clazz);
    }

    @Deprecated
    public void registerPacketNew(@Nonnegative int id, @NotNull Class<? extends DataPacket> clazz) {
        this.registerPacketNew(ProtocolInfo.v1_2_0, id, clazz);
        this.registerPacketNew(ProtocolInfo.CURRENT_PROTOCOL, id, clazz);
    }

    public void registerPacketNew(@Nonnegative int protocol, @Nonnegative int id, @NotNull Class<? extends DataPacket> clazz) {
        this.registerPacketForProtocolBranches(protocol, id, clazz);
    }

    public void registerPacketNew(@NotNull GameVersion gameVersion, @Nonnegative int id, @NotNull Class<? extends DataPacket> clazz) {
        Objects.requireNonNull(gameVersion, "gameVersion");
        this.registerPacket0(gameVersion, id, clazz);
    }

    public void registerNetEasePacketNew(@NotNull GameVersion gameVersion, @Nonnegative int id, @NotNull Class<? extends DataPacket> clazz) {
        this.registerPacketNew(requireNetEaseGameVersion(gameVersion), id, clazz);
    }

    private void registerPacketForProtocolBranches(@Nonnegative int protocol, @Nonnegative int id,
                                                   @NotNull Class<? extends DataPacket> clazz) {
        this.registerPacket0(protocol, false, id, clazz);
        if (protocol >= ProtocolInfo.v1_2_0) {
            this.registerPacket0(protocol, true, id, clazz);
        }
    }

    private void registerPacket0(@NotNull GameVersion gameVersion, @Nonnegative int id,
                                 @NotNull Class<? extends DataPacket> clazz) {
        Objects.requireNonNull(gameVersion, "gameVersion");
        this.registerPacket0(gameVersion.getProtocol(), gameVersion.isNetEase(), id, clazz);
    }

    private void registerPacket0(@Nonnegative int protocol, boolean netEase, @Nonnegative int id,
                                 @NotNull Class<? extends DataPacket> clazz) {
        Objects.requireNonNull(clazz, "clazz");
        PacketPool pool = this.getPacketPool(protocol, netEase);
        if (pool != null) {
            this.setPacketPool(protocol, netEase, pool.toBuilder()
                    .registerPacket(id, clazz)
                    .build()
            );
        }
    }

    private GameVersion requireNetEaseGameVersion(GameVersion gameVersion) {
        Objects.requireNonNull(gameVersion, "gameVersion");
        if (!gameVersion.isNetEase()) {
            throw new IllegalArgumentException("GameVersion must be NetEase: " + gameVersion);
        }
        return gameVersion;
    }

    public Server getServer() {
        return server;
    }

    public List<NetworkIF> getHardWareNetworkInterfaces() {
        return hardWareNetworkInterfaces;
    }

    public boolean processBatch(byte[] payload, Collection<DataPacket> packets, CompressionProvider compression, int raknetProtocol, Player player) {
        return this.processBatchMeasured(payload, packets, compression, raknetProtocol, player, true).success();
    }

    public boolean processBatchQuietly(byte[] payload, Collection<DataPacket> packets, CompressionProvider compression, int raknetProtocol, Player player) {
        return this.processBatchMeasured(payload, packets, compression, raknetProtocol, player, false).success();
    }

    public BatchProcessResult processBatchMeasured(byte[] payload, Collection<DataPacket> packets, CompressionProvider compression,
                                                   int raknetProtocol, Player player, boolean warnOnFailure) {
        int maxSize = 3145728; // 3 * 1024 * 1024
        if (player != null && player.getSkin() == null) {
            maxSize = 6291456; // 6 * 1024 * 1024
        }
        byte[] data;
        try {
            data = compression.decompress(payload, maxSize);
        } catch (Exception e) {
            if (warnOnFailure) {
                log.warn("Exception while decompressing batch packet (compression={}, {} bytes): {}", compression, payload.length, e.toString());
            } else if (log.isDebugEnabled()) {
                log.debug("Exception while decompressing batch packet (compression={}, {} bytes)", compression, payload.length, e);
            }
            return BatchProcessResult.failed(maxSize, MAX_BATCH_PACKET_COUNT, e);
        }

        // Providers such as NONE do not enforce the requested decompression limit themselves.
        if (data.length > maxSize) {
            ProtocolException failure = new ProtocolException("Decompressed batch exceeds " + maxSize + " bytes");
            if (warnOnFailure) {
                log.warn("Rejected oversized decoded batch (compression={}, decompressed={} bytes)", compression, data.length);
            }
            return BatchProcessResult.failed(data.length, 0, failure);
        }

        BatchProcessResult fastNative = this.tryDecodeVaruintBatchNative(
                data, packets, compression, raknetProtocol, player, warnOnFailure);
        if (fastNative != null) {
            return fastNative;
        }

        BinaryStream stream = new BinaryStream(data);
        int count = 0;
        try {
            boolean awaitingLogin = raknetProtocol == 8 && (player == null || player.protocol == Integer.MAX_VALUE);
            // 主线程处理登录前，临时版本只用于当前批次，不能写回玩家。
            // Keep the fallback local until the main thread dispatches Login.
            GameVersion batchVersion = awaitingLogin ? GameVersion.getLastVersion() : null;
            int headerStyle = raknetProtocol == 7 ? HEADER_SINGLE : HEADER_VARINT;
            while (!stream.feof()) {
                count++;
                if (count > MAX_BATCH_PACKET_COUNT) {
                    throw new ProtocolException("Illegal batch with " + count + " packets (decompressed " + data.length + " bytes, first 32: " + ByteBufUtil.hexDump(Arrays.copyOf(data, Math.min(32, data.length))) + ")");
                }
                byte[] buf = stream.getByteArray();

                if (buf.length == 0) {
                    throw new ProtocolException("Empty packet in batch");
                }

                if (raknetProtocol == 8 && batchVersion == null) {
                    batchVersion = resolveBatchGameVersion(player, raknetProtocol);
                    headerStyle = postLoginHeaderStyle(batchVersion);
                }
                boolean legacyLogin = awaitingLogin && buf[0] == ProtocolInfo.LOGIN_PACKET;
                if (legacyLogin) {
                    headerStyle = sniffPreLoginHeaderStyle(buf);
                    awaitingLogin = false;
                }

                ByteArrayInputStream bais = new ByteArrayInputStream(buf);
                int packetId;
                switch (headerStyle) {
                    case HEADER_SINGLE:
                        packetId = bais.read();
                        break;
                    case HEADER_THREE:
                        packetId = bais.read();
                        if (bais.skip(2L) != 2L) {
                            throw new ProtocolException("Truncated three-byte packet header");
                        }
                        break;
                    default:
                        int header = (int) VarInt.readUnsignedVarInt(bais);
                        // | Client ID | Sender ID | Packet ID |
                        // |   2 bits  |   2 bits  |  10 bits  |
                        packetId = header & 0x3FF;
                        break;
                }

                GameVersion packetGameVersion = batchVersion != null ? batchVersion : resolveBatchGameVersion(player, raknetProtocol);
                DataPacket pk = this.getPacket(packetId, packetGameVersion);

                if (pk != null) {
                    pk.protocol = packetGameVersion.getProtocol();
                    pk.gameVersion = packetGameVersion;
                    pk.setBuffer(buf, buf.length - bais.available());
                    try {
                        pk.decode();
                    } catch (Exception e) {
                        if (log.isTraceEnabled()) {
                            log.trace("Dumping Packet\n{}", ByteBufUtil.prettyHexDump(Unpooled.wrappedBuffer(buf)));
                        }
                        throw new IllegalStateException("Unable to decode " + pk.getClass().getSimpleName(), e);
                    }

                    if (legacyLogin && pk instanceof LoginPacket login && ProtocolInfo.SUPPORTED_PROTOCOLS.contains(login.getProtocol())) {
                        batchVersion = login.getGameVersion();
                    }
                    packets.add(pk);
                } else {
                    log.debug("Received unknown packet with ID: {}", Integer.toHexString(packetId));
                }
            }
        } catch (Exception e) {
            if (warnOnFailure) {
                log.warn("Error whilst decoding batch packet (decoded {} packets, compression={}, decompressed={} bytes): {}",
                        count, compression, data.length, e.toString());
            } else if (log.isDebugEnabled()) {
                log.debug("Error whilst decoding batch packet (decoded {} packets, compression={}, decompressed={} bytes)",
                        count, compression, data.length, e);
            }
            return BatchProcessResult.failed(data.length, Math.min(count, MAX_BATCH_PACKET_COUNT), e);
        }
        if (count == 0) {
            return BatchProcessResult.failed(data.length, 0, null);
        }
        return BatchProcessResult.success(data.length, count);
    }

    /** Work performed while decoding one compressed batch, including frames with unknown packet IDs. */
    public record BatchProcessResult(boolean success, int decompressedBytes, int framedPackets, Throwable failure) {

        static BatchProcessResult success(int decompressedBytes, int framedPackets) {
            return new BatchProcessResult(true, decompressedBytes, framedPackets, null);
        }

        static BatchProcessResult failed(int decompressedBytes, int framedPackets, Throwable failure) {
            return new BatchProcessResult(false, decompressedBytes, framedPackets, failure);
        }
    }

    private static final int HEADER_SINGLE = 1;
    private static final int HEADER_THREE = 3;
    private static final int HEADER_VARINT = -1;
    private static final int NATIVE_BATCH_MIN_BYTES = 160;
    private static final int PLAYER_AUTH_INPUT_PID_10BIT = ProtocolInfo.PLAYER_AUTH_INPUT_PACKET & 0xFF;

    private static final class NativeBatchScanState {
        final int[] quads = new int[MAX_BATCH_PACKET_COUNT * 4];
        final PlayerAuthInputPacket.NativeAuthBatchScratch auth = new PlayerAuthInputPacket.NativeAuthBatchScratch();
    }

    private static final ThreadLocal<NativeBatchScanState> NATIVE_BATCH_SCAN_STATE =
            ThreadLocal.withInitial(NativeBatchScanState::new);

    private static int refillNativeAuthWindow(
            byte[] data, int dataEnd, int scannedCount, int startPacketIdx,
            int protoFlags, int[] quads,
            PlayerAuthInputPacket.NativeAuthBatchScratch authSc,
            cn.nukkit.utils.nativeaccel.NukkitNativeBackend backend) {
        int winCount = 0;
        int[] ranges = authSc.bodyRanges2x;
        for (int j = startPacketIdx; j < scannedCount && winCount < 64; j++) {
            int qb = j << 2;
            if (quads[qb + 3] == PLAYER_AUTH_INPUT_PID_10BIT) {
                ranges[winCount << 1] = quads[qb + 1];
                ranges[(winCount << 1) + 1] = quads[qb + 2];
                winCount++;
            }
        }
        if (winCount == 0) {
            return 0;
        }
        int rc = PlayerAuthInputPacket.runNativeBatchDecode(data, dataEnd, winCount, protoFlags, authSc, backend);
        return rc >= 0 ? winCount : 0;
    }

    @org.jetbrains.annotations.ApiStatus.Internal
    public BatchProcessResult decodeDecompressedBatchDirect(
            byte[] data, int dataLength, Collection<DataPacket> packets, CompressionProvider compression,
            int raknetProtocol, Player player, boolean warnOnFailure) {
        int maxSize = 3145728;
        if (player != null && player.getSkin() == null) {
            maxSize = 6291456;
        }
        if (dataLength > maxSize) {
            ProtocolException failure = new ProtocolException("Decompressed batch exceeds " + maxSize + " bytes");
            if (warnOnFailure) {
                log.warn("Rejected oversized decoded batch (compression={}, decompressed={} bytes)", compression, dataLength);
            }
            return BatchProcessResult.failed(dataLength, 0, failure);
        }
        byte[] view = dataLength == data.length ? data : Arrays.copyOf(data, dataLength);
        return this.processBatchMeasured(view, packets, CompressionProvider.NONE, raknetProtocol, player, warnOnFailure);
    }

    @org.jetbrains.annotations.ApiStatus.Internal
    public BatchProcessResult decodePrescannedBatchDirect(
            byte[] data, int dataLength, int[] prescannedQuads4x, int scannedCount,
            Collection<DataPacket> packets, CompressionProvider compression,
            int raknetProtocol, Player player, boolean warnOnFailure) {
        int maxSize = 3145728;
        if (player != null && player.getSkin() == null) {
            maxSize = 6291456;
        }
        if (dataLength > maxSize) {
            ProtocolException failure = new ProtocolException("Decompressed batch exceeds " + maxSize + " bytes");
            if (warnOnFailure) {
                log.warn("Rejected oversized decoded batch (compression={}, decompressed={} bytes)", compression, dataLength);
            }
            return BatchProcessResult.failed(dataLength, 0, failure);
        }
        if (scannedCount > 0
                && prescannedQuads4x != null
                && (long) prescannedQuads4x.length >= (long) scannedCount * 4L
                && raknetProtocol >= 8
                && !(raknetProtocol == 8 && (player == null || player.protocol == Integer.MAX_VALUE))
                && cn.nukkit.utils.nativeaccel.NukkitNative.isInboundEnabled()) {
            cn.nukkit.utils.nativeaccel.NukkitNativeBackend backend =
                    cn.nukkit.utils.nativeaccel.NukkitNative.backend();
            if (backend != null) {
                GameVersion packetGameVersion = resolveBatchGameVersion(player, raknetProtocol);
                if (postLoginHeaderStyle(packetGameVersion) == HEADER_VARINT) {
                    return this.decodeScannedVaruintBatch(
                            data, dataLength, prescannedQuads4x, scannedCount,
                            packetGameVersion, backend, packets, compression, warnOnFailure);
                }
            }
        }
        return this.decodeDecompressedBatchDirect(data, dataLength, packets, compression, raknetProtocol, player, warnOnFailure);
    }

    private BatchProcessResult tryDecodeVaruintBatchNative(
            byte[] data, Collection<DataPacket> packets, CompressionProvider compression,
            int raknetProtocol, Player player, boolean warnOnFailure) {
        int dataLength = data.length;
        if (dataLength < NATIVE_BATCH_MIN_BYTES || raknetProtocol < 8
                || (raknetProtocol == 8 && (player == null || player.protocol == Integer.MAX_VALUE))
                || !cn.nukkit.utils.nativeaccel.NukkitNative.isInboundEnabled()) {
            return null;
        }
        cn.nukkit.utils.nativeaccel.NukkitNativeBackend backend =
                cn.nukkit.utils.nativeaccel.NukkitNative.backend();
        if (backend == null) {
            return null;
        }
        GameVersion packetGameVersion = resolveBatchGameVersion(player, raknetProtocol);
        if (postLoginHeaderStyle(packetGameVersion) != HEADER_VARINT) {
            return null;
        }
        NativeBatchScanState state = NATIVE_BATCH_SCAN_STATE.get();
        int[] quads = state.quads;
        int scannedCount = backend.netScanVaruintBatch(data, 0, dataLength, MAX_BATCH_PACKET_COUNT, quads);
        if (scannedCount <= 0) {
            return null;
        }
        return this.decodeScannedVaruintBatch(
                data, dataLength, quads, scannedCount,
                packetGameVersion, backend, packets, compression, warnOnFailure);
    }

    private BatchProcessResult decodeScannedVaruintBatch(
            byte[] data, int dataLength, int[] quads, int scannedCount,
            GameVersion packetGameVersion,
            cn.nukkit.utils.nativeaccel.NukkitNativeBackend backend,
            Collection<DataPacket> packets, CompressionProvider compression,
            boolean warnOnFailure) {
        int proto = packetGameVersion.getProtocol();
        boolean canBatchAuth = scannedCount >= 2
                && !packetGameVersion.isNetEase()
                && proto >= ProtocolInfo.v1_16_100;
        int totalAuth = 0;
        if (canBatchAuth) {
            for (int i = 0; i < scannedCount; i++) {
                if (quads[(i << 2) + 3] == PLAYER_AUTH_INPUT_PID_10BIT && ++totalAuth >= 2) {
                    break;
                }
            }
        }
        boolean useBatchAuth = totalAuth >= 2;
        int authProtoFlags = useBatchAuth ? PlayerAuthInputPacket.nativeAuthProtoFlags(proto) : 0;
        PlayerAuthInputPacket.NativeAuthBatchScratch authSc = useBatchAuth ? NATIVE_BATCH_SCAN_STATE.get().auth : null;
        int authWinSlot = 0;
        int authWinLen = 0;

        int count = 0;
        try {
            for (int i = 0; i < scannedCount; i++) {
                count = i + 1;
                int base = i << 2;
                int frameStart = quads[base];
                int bodyStart = quads[base + 1];
                int frameEnd = quads[base + 2];
                int packetId = quads[base + 3];
                DataPacket pk = this.getPacket(packetId, packetGameVersion);
                if (pk != null) {
                    pk.protocol = proto;
                    pk.gameVersion = packetGameVersion;
                    boolean fastApplied = false;
                    if (useBatchAuth && packetId == PLAYER_AUTH_INPUT_PID_10BIT) {
                        if (authWinSlot >= authWinLen) {
                            authWinSlot = 0;
                            authWinLen = refillNativeAuthWindow(
                                    data, dataLength, scannedCount, i, authProtoFlags, quads, authSc, backend);
                        }
                        if (authWinSlot < authWinLen) {
                            int slot = authWinSlot++;
                            if (pk.getClass() == PlayerAuthInputPacket.class) {
                                fastApplied = ((PlayerAuthInputPacket) pk)
                                        .applyNativeBatchDecodedSlot(slot, proto, authSc);
                                if (fastApplied) {
                                    pk.markNativeDecodedFrameBytes(frameEnd - frameStart);
                                }
                            }
                        }
                    }
                    if (!fastApplied) {
                        byte[] buf = Arrays.copyOfRange(data, frameStart, frameEnd);
                        pk.setBuffer(buf, bodyStart - frameStart);
                        try {
                            pk.decode();
                        } catch (Exception e) {
                            if (log.isTraceEnabled()) {
                                log.trace("Dumping Packet\n{}", ByteBufUtil.prettyHexDump(Unpooled.wrappedBuffer(buf)));
                            }
                            throw new IllegalStateException("Unable to decode " + pk.getClass().getSimpleName(), e);
                        }
                    }
                    packets.add(pk);
                } else {
                    if (useBatchAuth && packetId == PLAYER_AUTH_INPUT_PID_10BIT) {
                        if (authWinSlot >= authWinLen) {
                            authWinSlot = 0;
                            authWinLen = refillNativeAuthWindow(
                                    data, dataLength, scannedCount, i, authProtoFlags, quads, authSc, backend);
                        }
                        if (authWinSlot < authWinLen) {
                            authWinSlot++;
                        }
                    }
                    log.debug("Received unknown packet with ID: {}", Integer.toHexString(packetId));
                }
            }
        } catch (Exception e) {
            if (warnOnFailure) {
                log.warn("Error whilst decoding batch packet (decoded {} packets, compression={}, decompressed={} bytes): {}",
                        count, compression, dataLength, e.toString());
            } else if (log.isDebugEnabled()) {
                log.debug("Error whilst decoding batch packet (decoded {} packets, compression={}, decompressed={} bytes)",
                        count, compression, dataLength, e);
            }
            return BatchProcessResult.failed(dataLength, Math.min(count, MAX_BATCH_PACKET_COUNT), e);
        }
        return BatchProcessResult.success(dataLength, scannedCount);
    }

    private static int postLoginHeaderStyle(GameVersion gameVersion) {
        if (gameVersion.isNetEase() || gameVersion.getProtocol() > ProtocolInfo.v1_5_0) {
            return HEADER_VARINT;
        }
        return gameVersion.getProtocol() < ProtocolInfo.v1_2_0 ? HEADER_SINGLE : HEADER_THREE;
    }

    private static int sniffPreLoginHeaderStyle(byte[] buf) {
        if (buf.length < HEADER_SINGLE + Integer.BYTES) {
            return HEADER_VARINT;
        }

        ByteBuffer login = ByteBuffer.wrap(buf);
        int protocol = login.getInt(HEADER_SINGLE);
        // 两个零子客户端 ID 加协议号高位读作零。拒绝未支持的版本时也需要正确的包头。
        // Zero sub-client IDs and the high protocol bytes read as zero. Even rejected versions need the right header.
        if (protocol == 0 && buf.length >= HEADER_THREE + Integer.BYTES) {
            int legacyProtocol = login.getInt(HEADER_THREE);
            if (legacyProtocol >= ProtocolInfo.v1_2_0 && legacyProtocol <= ProtocolInfo.v1_5_0) {
                return HEADER_THREE;
            }
        }
        return protocol > 0 && protocol < ProtocolInfo.v1_2_0 ? HEADER_SINGLE : HEADER_VARINT;
    }

    private GameVersion resolveBatchGameVersion(Player player, int raknetProtocol) {
        if (player == null) {
            return GameVersion.getLastVersion();
        }

        GameVersion gameVersion = player.getGameVersion();
        if (gameVersion != null) {
            return gameVersion;
        }

        if (player.protocol == Integer.MAX_VALUE) {
            gameVersion = GameVersion.getLastVersion();
        } else {
            boolean netEase = raknetProtocol == 8 && Server.getInstance().netEaseMode
                    && player.protocol >= GameVersion.V1_20_50_NETEASE.getProtocol();
            gameVersion = GameVersion.byProtocol(player.protocol, netEase);
            if (gameVersion == null) {
                gameVersion = GameVersion.getLastVersion();
            }
        }

        new PlayerHandle(player).setGameVersion(gameVersion);
        return gameVersion;
    }

    /**
     * Process packets obtained from batch packets
     * Required to perform additional analyses and filter unnecessary packets
     *
     * @param packets packets
     */
    @Deprecated
    public void processPackets(Player player, List<DataPacket> packets) {
        if (packets.isEmpty()) return;
        packets.forEach(player::handleDataPacket);
    }

    @Deprecated
    public DataPacket getPacket(byte id) {
        return getPacket(id & 0xff);
    }

    @Deprecated
    public DataPacket getPacket(int id) {
        Server.mvw("Network#getPacket(int id)");
        return getPacket(id, ProtocolInfo.CURRENT_PROTOCOL);
    }

    public DataPacket getPacket(int id, int protocol) {
        return getPacketPool(protocol).getPacket(id);
    }

    public DataPacket getPacket(int id, @NotNull GameVersion gameVersion) {
        Objects.requireNonNull(gameVersion, "gameVersion");
        return getPacketPool(gameVersion).getPacket(id);
    }

    public PacketPool getPacketPool(int protocol) {
        return getPacketPool(protocol, false);
    }

    public PacketPool getPacketPool(@NotNull GameVersion gameVersion) {
        Objects.requireNonNull(gameVersion, "gameVersion");
        return getPacketPool(gameVersion.getProtocol(), gameVersion.isNetEase());
    }

    private PacketPool getPacketPool(int protocol, boolean netEase) {
        if (protocol >= ProtocolInfo.v1_21_80) {
            return netEase ? this.packetPoolCurrentNetEase : this.packetPoolCurrent;
        } else if (protocol >= ProtocolInfo.v1_2_0) {
            return netEase ? this.packetPool137NetEase : this.packetPool137;
        }
        return this.packetPool113;
    }

    public void setPacketPool(int protocol, PacketPool packetPool) {
        setPacketPool(protocol, false, packetPool);
    }

    public void setPacketPool(@NotNull GameVersion gameVersion, PacketPool packetPool) {
        Objects.requireNonNull(gameVersion, "gameVersion");
        setPacketPool(gameVersion.getProtocol(), gameVersion.isNetEase(), packetPool);
    }

    private void setPacketPool(int protocol, boolean netEase, PacketPool packetPool) {
        Objects.requireNonNull(packetPool, "packetPool");
        if (packetPool.isNetEase() != netEase) {
            throw new IllegalArgumentException("PacketPool netEase flag does not match target branch");
        }
        if (protocol >= ProtocolInfo.v1_21_80) {
            if (netEase) {
                this.packetPoolCurrentNetEase = packetPool;
            } else {
                this.packetPoolCurrent = packetPool;
            }
        } else if (protocol >= ProtocolInfo.v1_2_0) {
            if (netEase) {
                this.packetPool137NetEase = packetPool;
            } else {
                this.packetPool137 = packetPool;
            }
        } else {
            this.packetPool113 = packetPool;
        }
    }

    public void sendPacket(InetSocketAddress socketAddress, ByteBuf payload) {
        for (AdvancedSourceInterface sourceInterface : this.advancedInterfaces) {
            sourceInterface.sendRawPacket(socketAddress, payload);
        }
    }

    public void blockAddress(InetAddress address) {
        for (AdvancedSourceInterface sourceInterface : this.advancedInterfaces) {
            sourceInterface.blockAddress(address);
        }
    }

    public void blockAddress(InetAddress address, int timeout) {
        for (AdvancedSourceInterface sourceInterface : this.advancedInterfaces) {
            sourceInterface.blockAddress(address, timeout);
        }
    }

    public void unblockAddress(InetAddress address) {
        for (AdvancedSourceInterface sourceInterface : this.advancedInterfaces) {
            sourceInterface.unblockAddress(address);
        }
    }

    private void registerPackets() {
        this.packetPool113 = PacketPool.builder()
            .protocolVersion(ProtocolInfo.v1_1_0)
            .minecraftVersion(Utils.getVersionByProtocol(ProtocolInfo.v1_1_0))
            .registerPacket(ProtocolInfo_v113.ADD_ENTITY_PACKET, AddEntityPacket.class)
            .registerPacket(ProtocolInfo_v113.ADD_HANGING_ENTITY_PACKET, AddHangingEntityPacket_v113.class)
            .registerPacket(ProtocolInfo_v113.ADD_ITEM_ENTITY_PACKET, AddItemEntityPacket.class)
            .registerPacket(ProtocolInfo_v113.ADD_ITEM_PACKET, AddItemPacket_v113.class)
            .registerPacket(ProtocolInfo_v113.ADD_PAINTING_PACKET, AddPaintingPacket.class)
            .registerPacket(ProtocolInfo_v113.ADD_PLAYER_PACKET, AddPlayerPacket.class)
            .registerPacket(ProtocolInfo_v113.ADVENTURE_SETTINGS_PACKET, AdventureSettingsPacket.class)
            .registerPacket(ProtocolInfo_v113.ANIMATE_PACKET, AnimatePacket.class)
            .registerPacket(ProtocolInfo_v113.AVAILABLE_COMMANDS_PACKET, AvailableCommandsPacket.class)
            .registerPacket(ProtocolInfo_v113.BATCH_PACKET, BatchPacket.class)
            .registerPacket(ProtocolInfo_v113.BLOCK_ENTITY_DATA_PACKET, BlockEntityDataPacket.class)
            .registerPacket(ProtocolInfo_v113.BLOCK_EVENT_PACKET, BlockEventPacket.class)
            .registerPacket(ProtocolInfo_v113.BLOCK_PICK_REQUEST_PACKET, BlockPickRequestPacket.class)
            .registerPacket(ProtocolInfo_v113.BOSS_EVENT_PACKET, BossEventPacket.class)
            .registerPacket(ProtocolInfo_v113.CHANGE_DIMENSION_PACKET, ChangeDimensionPacket.class)
            .registerPacket(ProtocolInfo_v113.CHUNK_RADIUS_UPDATED_PACKET, ChunkRadiusUpdatedPacket.class)
            .registerPacket(ProtocolInfo_v113.CLIENTBOUND_MAP_ITEM_DATA_PACKET, ClientboundMapItemDataPacket.class)
            .registerPacket(ProtocolInfo_v113.COMMAND_STEP_PACKET, CommandStepPacket_v113.class)
            .registerPacket(ProtocolInfo_v113.CONTAINER_CLOSE_PACKET, ContainerClosePacket.class)
            .registerPacket(ProtocolInfo_v113.CONTAINER_OPEN_PACKET, ContainerOpenPacket.class)
            .registerPacket(ProtocolInfo_v113.CONTAINER_SET_CONTENT_PACKET, ContainerSetContentPacket_v113.class)
            .registerPacket(ProtocolInfo_v113.CONTAINER_SET_DATA_PACKET, ContainerSetDataPacket.class)
            .registerPacket(ProtocolInfo_v113.CONTAINER_SET_SLOT_PACKET, ContainerSetSlotPacket_v113.class)
            .registerPacket(ProtocolInfo_v113.CRAFTING_DATA_PACKET, CraftingDataPacket.class)
            .registerPacket(ProtocolInfo_v113.CRAFTING_EVENT_PACKET, CraftingEventPacket.class)
            .registerPacket(ProtocolInfo_v113.DISCONNECT_PACKET, DisconnectPacket.class)
            .registerPacket(ProtocolInfo_v113.DROP_ITEM_PACKET, DropItemPacket_v113.class)
            .registerPacket(ProtocolInfo_v113.ENTITY_EVENT_PACKET, EntityEventPacket.class)
            .registerPacket(ProtocolInfo_v113.MOB_EFFECT_PACKET, MobEffectPacket.class)
            .registerPacket(ProtocolInfo_v113.UPDATE_ATTRIBUTES_PACKET, UpdateAttributesPacket.class)
            .registerPacket(ProtocolInfo_v113.ENTITY_FALL_PACKET, EntityFallPacket.class)
            .registerPacket(ProtocolInfo_v113.EXPLODE_PACKET, ExplodePacket_v113.class)
            .registerPacket(ProtocolInfo_v113.FULL_CHUNK_DATA_PACKET, LevelChunkPacket.class)
            .registerPacket(ProtocolInfo_v113.GAME_RULES_CHANGED_PACKET, GameRulesChangedPacket.class)
            .registerPacket(ProtocolInfo_v113.HURT_ARMOR_PACKET, HurtArmorPacket.class)
            .registerPacket(ProtocolInfo_v113.INTERACT_PACKET, InteractPacket.class)
            .registerPacket(ProtocolInfo_v113.INVENTORY_ACTION_PACKET, InventoryActionPacket_v113.class)
            .registerPacket(ProtocolInfo_v113.ITEM_FRAME_DROP_ITEM_PACKET, ItemFrameDropItemPacket.class)
            .registerPacket(ProtocolInfo_v113.LEVEL_EVENT_PACKET, LevelEventPacket.class)
            .registerPacket(ProtocolInfo_v113.LEVEL_SOUND_EVENT_PACKET, LevelSoundEventPacketV1.class)
            .registerPacket(ProtocolInfo_v113.LOGIN_PACKET, LoginPacket.class)
            .registerPacket(ProtocolInfo_v113.MAP_INFO_REQUEST_PACKET, MapInfoRequestPacket.class)
            .registerPacket(ProtocolInfo_v113.MOB_ARMOR_EQUIPMENT_PACKET, MobArmorEquipmentPacket.class)
            .registerPacket(ProtocolInfo_v113.MOB_EQUIPMENT_PACKET, MobEquipmentPacket.class)
            .registerPacket(ProtocolInfo_v113.MOVE_ENTITY_PACKET, MoveEntityAbsolutePacket.class)
            .registerPacket(ProtocolInfo_v113.MOVE_PLAYER_PACKET, MovePlayerPacket.class)
            .registerPacket(ProtocolInfo_v113.PLAYER_ACTION_PACKET, PlayerActionPacket.class)
            .registerPacket(ProtocolInfo_v113.PLAYER_INPUT_PACKET, PlayerInputPacket.class)
            .registerPacket(ProtocolInfo_v113.PLAYER_LIST_PACKET, PlayerListPacket.class)
            .registerPacket(ProtocolInfo_v113.PLAY_SOUND_PACKET, PlaySoundPacket.class)
            .registerPacket(ProtocolInfo_v113.PLAY_STATUS_PACKET, PlayStatusPacket.class)
            .registerPacket(ProtocolInfo_v113.REMOVE_BLOCK_PACKET, RemoveBlockPacket_v113.class)
            .registerPacket(ProtocolInfo_v113.REMOVE_ENTITY_PACKET, RemoveEntityPacket.class)
            .registerPacket(ProtocolInfo_v113.REPLACE_ITEM_IN_SLOT_PACKET, ReplaceItemInSlotPacket_v113.class)
            .registerPacket(ProtocolInfo_v113.REQUEST_CHUNK_RADIUS_PACKET, RequestChunkRadiusPacket.class)
            .registerPacket(ProtocolInfo_v113.RESOURCE_PACKS_INFO_PACKET, ResourcePacksInfoPacket.class)
            .registerPacket(ProtocolInfo_v113.RESOURCE_PACK_STACK_PACKET, ResourcePackStackPacket.class)
            .registerPacket(ProtocolInfo_v113.RESOURCE_PACK_CLIENT_RESPONSE_PACKET, ResourcePackClientResponsePacket.class)
            .registerPacket(ProtocolInfo_v113.RESOURCE_PACK_DATA_INFO_PACKET, ResourcePackDataInfoPacket.class)
            .registerPacket(ProtocolInfo_v113.RESOURCE_PACK_CHUNK_DATA_PACKET, ResourcePackChunkDataPacket.class)
            .registerPacket(ProtocolInfo_v113.RESOURCE_PACK_CHUNK_REQUEST_PACKET, ResourcePackChunkRequestPacket.class)
            .registerPacket(ProtocolInfo_v113.RESPAWN_PACKET, RespawnPacket.class)
            .registerPacket(ProtocolInfo_v113.RIDER_JUMP_PACKET, RiderJumpPacket.class)
            .registerPacket(ProtocolInfo_v113.SET_COMMANDS_ENABLED_PACKET, SetCommandsEnabledPacket.class)
            .registerPacket(ProtocolInfo_v113.SET_DIFFICULTY_PACKET, SetDifficultyPacket.class)
            .registerPacket(ProtocolInfo_v113.SET_ENTITY_DATA_PACKET, SetEntityDataPacket.class)
            .registerPacket(ProtocolInfo_v113.SET_ENTITY_LINK_PACKET, SetEntityLinkPacket.class)
            .registerPacket(ProtocolInfo_v113.SET_ENTITY_MOTION_PACKET, SetEntityMotionPacket.class)
            .registerPacket(ProtocolInfo_v113.SET_HEALTH_PACKET, SetHealthPacket.class)
            .registerPacket(ProtocolInfo_v113.SET_PLAYER_GAME_TYPE_PACKET, SetPlayerGameTypePacket.class)
            .registerPacket(ProtocolInfo_v113.SET_SPAWN_POSITION_PACKET, SetSpawnPositionPacket.class)
            .registerPacket(ProtocolInfo_v113.SET_TITLE_PACKET, SetTitlePacket.class)
            .registerPacket(ProtocolInfo_v113.SET_TIME_PACKET, SetTimePacket.class)
            .registerPacket(ProtocolInfo_v113.SHOW_CREDITS_PACKET, ShowCreditsPacket.class)
            .registerPacket(ProtocolInfo_v113.SPAWN_EXPERIENCE_ORB_PACKET, SpawnExperienceOrbPacket.class)
            .registerPacket(ProtocolInfo_v113.START_GAME_PACKET, StartGamePacket.class)
            .registerPacket(ProtocolInfo_v113.TAKE_ITEM_ENTITY_PACKET, TakeItemEntityPacket.class)
            .registerPacket(ProtocolInfo_v113.TEXT_PACKET, TextPacket.class)
            .registerPacket(ProtocolInfo_v113.UPDATE_BLOCK_PACKET, UpdateBlockPacket.class)
            .registerPacket(ProtocolInfo_v113.USE_ITEM_PACKET, UseItemPacket_v113.class)
            .registerPacket(ProtocolInfo_v113.UPDATE_TRADE_PACKET, UpdateTradePacket.class)
            .build();

        this.packetPool137 = PacketPool.builder()
            .protocolVersion(ProtocolInfo.v1_2_0)
            .minecraftVersion(Utils.getVersionByProtocol(ProtocolInfo.v1_2_0))
            .registerPacket(ProtocolInfo.SERVER_TO_CLIENT_HANDSHAKE_PACKET, ServerToClientHandshakePacket.class)
            .registerPacket(ProtocolInfo.CLIENT_TO_SERVER_HANDSHAKE_PACKET, ClientToServerHandshakePacket.class)
            .registerPacket(ProtocolInfo.ADD_ENTITY_PACKET, AddEntityPacket.class)
            .registerPacket(ProtocolInfo.ADD_ITEM_ENTITY_PACKET, AddItemEntityPacket.class)
            .registerPacket(ProtocolInfo.ADD_PAINTING_PACKET, AddPaintingPacket.class)
            .registerPacket(ProtocolInfo.TICK_SYNC_PACKET, TickSyncPacket.class)
            .registerPacket(ProtocolInfo.ADD_PLAYER_PACKET, AddPlayerPacket.class)
            .registerPacket(ProtocolInfo.ADVENTURE_SETTINGS_PACKET, AdventureSettingsPacket.class)
            .registerPacket(ProtocolInfo.ANIMATE_PACKET, AnimatePacket.class)
            .registerPacket(ProtocolInfo.SETTINGS_COMMAND_PACKET, SettingsCommandPacket.class)
            .registerPacket(ProtocolInfo.ANVIL_DAMAGE_PACKET, AnvilDamagePacket.class)
            .registerPacket(ProtocolInfo.AVAILABLE_COMMANDS_PACKET, AvailableCommandsPacket.class)
            .registerPacket(ProtocolInfo.BATCH_PACKET, BatchPacket.class)
            .registerPacket(ProtocolInfo.BLOCK_ENTITY_DATA_PACKET, BlockEntityDataPacket.class)
            .registerPacket(ProtocolInfo.BLOCK_EVENT_PACKET, BlockEventPacket.class)
            .registerPacket(ProtocolInfo.BLOCK_PICK_REQUEST_PACKET, BlockPickRequestPacket.class)
            .registerPacket(ProtocolInfo.BOOK_EDIT_PACKET, BookEditPacket.class)
            .registerPacket(ProtocolInfo.BOSS_EVENT_PACKET, BossEventPacket.class)
            .registerPacket(ProtocolInfo.CHANGE_DIMENSION_PACKET, ChangeDimensionPacket.class)
            .registerPacket(ProtocolInfo.CHUNK_RADIUS_UPDATED_PACKET, ChunkRadiusUpdatedPacket.class)
            .registerPacket(ProtocolInfo.CLIENTBOUND_MAP_ITEM_DATA_PACKET, ClientboundMapItemDataPacket.class)
            .registerPacket(ProtocolInfo.COMMAND_REQUEST_PACKET, CommandRequestPacket.class)
            .registerPacket(ProtocolInfo.CONTAINER_CLOSE_PACKET, ContainerClosePacket.class)
            .registerPacket(ProtocolInfo.CONTAINER_OPEN_PACKET, ContainerOpenPacket.class)
            .registerPacket(ProtocolInfo.CONTAINER_SET_DATA_PACKET, ContainerSetDataPacket.class)
            .registerPacket(ProtocolInfo.CRAFTING_DATA_PACKET, CraftingDataPacket.class)
            .registerPacket(ProtocolInfo.CRAFTING_EVENT_PACKET, CraftingEventPacket.class)
            .registerPacket(ProtocolInfo.DISCONNECT_PACKET, DisconnectPacket.class)
            .registerPacket(ProtocolInfo.ENTITY_EVENT_PACKET, EntityEventPacket.class)
            .registerPacket(ProtocolInfo.ENTITY_FALL_PACKET, EntityFallPacket.class)
            .registerPacket(ProtocolInfo.FULL_CHUNK_DATA_PACKET, LevelChunkPacket.class)
            .registerPacket(ProtocolInfo.GAME_RULES_CHANGED_PACKET, GameRulesChangedPacket.class)
            .registerPacket(ProtocolInfo.HURT_ARMOR_PACKET, HurtArmorPacket.class)
            .registerPacket(ProtocolInfo.INTERACT_PACKET, InteractPacket.class)
            .registerPacket(ProtocolInfo.INVENTORY_CONTENT_PACKET, InventoryContentPacket.class)
            .registerPacket(ProtocolInfo.INVENTORY_SLOT_PACKET, InventorySlotPacket.class)
            .registerPacket(ProtocolInfo.INVENTORY_TRANSACTION_PACKET, InventoryTransactionPacket.class)
            .registerPacket(ProtocolInfo.ITEM_FRAME_DROP_ITEM_PACKET, ItemFrameDropItemPacket.class)
            .registerPacket(ProtocolInfo.LEVEL_EVENT_PACKET, LevelEventPacket.class)
            .registerPacket(ProtocolInfo.LEVEL_SOUND_EVENT_PACKET_V1, LevelSoundEventPacketV1.class)
            .registerPacket(ProtocolInfo.LOGIN_PACKET, LoginPacket.class)
            .registerPacket(ProtocolInfo.MAP_INFO_REQUEST_PACKET, MapInfoRequestPacket.class)
            .registerPacket(ProtocolInfo.MOB_ARMOR_EQUIPMENT_PACKET, MobArmorEquipmentPacket.class)
            .registerPacket(ProtocolInfo.MOB_EQUIPMENT_PACKET, MobEquipmentPacket.class)
            .registerPacket(ProtocolInfo.MODAL_FORM_REQUEST_PACKET, ModalFormRequestPacket.class)
            .registerPacket(ProtocolInfo.MODAL_FORM_RESPONSE_PACKET, ModalFormResponsePacket.class)
            .registerPacket(ProtocolInfo.MOVE_ENTITY_ABSOLUTE_PACKET, MoveEntityAbsolutePacket.class)
            .registerPacket(ProtocolInfo.MOVE_PLAYER_PACKET, MovePlayerPacket.class)
            .registerPacket(ProtocolInfo.PLAYER_ACTION_PACKET, PlayerActionPacket.class)
            .registerPacket(ProtocolInfo.PLAYER_INPUT_PACKET, PlayerInputPacket.class)
            .registerPacket(ProtocolInfo.PLAYER_LIST_PACKET, PlayerListPacket.class)
            .registerPacket(ProtocolInfo.PLAYER_HOTBAR_PACKET, PlayerHotbarPacket.class)
            .registerPacket(ProtocolInfo.PLAY_SOUND_PACKET, PlaySoundPacket.class)
            .registerPacket(ProtocolInfo.PLAY_STATUS_PACKET, PlayStatusPacket.class)
            .registerPacket(ProtocolInfo.REMOVE_ENTITY_PACKET, RemoveEntityPacket.class)
            .registerPacket(ProtocolInfo.REQUEST_CHUNK_RADIUS_PACKET, RequestChunkRadiusPacket.class)
            .registerPacket(ProtocolInfo.RESOURCE_PACKS_INFO_PACKET, ResourcePacksInfoPacket.class)
            .registerPacket(ProtocolInfo.RESOURCE_PACK_STACK_PACKET, ResourcePackStackPacket.class)
            .registerPacket(ProtocolInfo.RESOURCE_PACK_CLIENT_RESPONSE_PACKET, ResourcePackClientResponsePacket.class)
            .registerPacket(ProtocolInfo.RESOURCE_PACK_DATA_INFO_PACKET, ResourcePackDataInfoPacket.class)
            .registerPacket(ProtocolInfo.RESOURCE_PACK_CHUNK_DATA_PACKET, ResourcePackChunkDataPacket.class)
            .registerPacket(ProtocolInfo.RESOURCE_PACK_CHUNK_REQUEST_PACKET, ResourcePackChunkRequestPacket.class)
            .registerPacket(ProtocolInfo.PLAYER_SKIN_PACKET, PlayerSkinPacket.class)
            .registerPacket(ProtocolInfo.RESPAWN_PACKET, RespawnPacket.class)
            .registerPacket(ProtocolInfo.RIDER_JUMP_PACKET, RiderJumpPacket.class)
            .registerPacket(ProtocolInfo.SET_COMMANDS_ENABLED_PACKET, SetCommandsEnabledPacket.class)
            .registerPacket(ProtocolInfo.SET_DIFFICULTY_PACKET, SetDifficultyPacket.class)
            .registerPacket(ProtocolInfo.SET_ENTITY_DATA_PACKET, SetEntityDataPacket.class)
            .registerPacket(ProtocolInfo.SET_ENTITY_LINK_PACKET, SetEntityLinkPacket.class)
            .registerPacket(ProtocolInfo.SET_ENTITY_MOTION_PACKET, SetEntityMotionPacket.class)
            .registerPacket(ProtocolInfo.SET_HEALTH_PACKET, SetHealthPacket.class)
            .registerPacket(ProtocolInfo.SET_PLAYER_GAME_TYPE_PACKET, SetPlayerGameTypePacket.class)
            .registerPacket(ProtocolInfo.SET_SPAWN_POSITION_PACKET, SetSpawnPositionPacket.class)
            .registerPacket(ProtocolInfo.SET_TITLE_PACKET, SetTitlePacket.class)
            .registerPacket(ProtocolInfo.SET_TIME_PACKET, SetTimePacket.class)
            .registerPacket(ProtocolInfo.SERVER_SETTINGS_REQUEST_PACKET, ServerSettingsRequestPacket.class)
            .registerPacket(ProtocolInfo.SERVER_SETTINGS_RESPONSE_PACKET, ServerSettingsResponsePacket.class)
            .registerPacket(ProtocolInfo.SHOW_CREDITS_PACKET, ShowCreditsPacket.class)
            .registerPacket(ProtocolInfo.SPAWN_EXPERIENCE_ORB_PACKET, SpawnExperienceOrbPacket.class)
            .registerPacket(ProtocolInfo.START_GAME_PACKET, StartGamePacket.class)
            .registerPacket(ProtocolInfo.TAKE_ITEM_ENTITY_PACKET, TakeItemEntityPacket.class)
            .registerPacket(ProtocolInfo.TEXT_PACKET, TextPacket.class)
            .registerPacket(ProtocolInfo.SERVER_POST_MOVE_POSITION, ServerPostMovePositionPacket.class)
            .registerPacket(ProtocolInfo.TRANSFER_PACKET, TransferPacket.class)
            .registerPacket(ProtocolInfo.UPDATE_ATTRIBUTES_PACKET, UpdateAttributesPacket.class)
            .registerPacket(ProtocolInfo.UPDATE_BLOCK_PACKET, UpdateBlockPacket.class)
            .registerPacket(ProtocolInfo.COMMAND_BLOCK_UPDATE_PACKET, CommandBlockUpdatePacket.class)
            .registerPacket(ProtocolInfo.STRUCTURE_BLOCK_UPDATE_PACKET, StructureBlockUpdatePacket.class)
            .registerPacket(ProtocolInfo.STRUCTURE_TEMPLATE_DATA_EXPORT_REQUEST, StructureTemplateDataRequestPacket.class)
            .registerPacket(ProtocolInfo.STRUCTURE_TEMPLATE_DATA_EXPORT_RESPONSE, StructureTemplateDataResponsePacket.class)
            .registerPacket(ProtocolInfo.COMMAND_OUTPUT_PACKET, CommandOutputPacket.class)
            .registerPacket(ProtocolInfo.UPDATE_TRADE_PACKET, UpdateTradePacket.class)
            .registerPacket(ProtocolInfo.SET_DISPLAY_OBJECTIVE_PACKET, SetDisplayObjectivePacket.class)
            .registerPacket(ProtocolInfo.SET_SCORE_PACKET, SetScorePacket.class)
            .registerPacket(ProtocolInfo.MOVE_ENTITY_DELTA_PACKET, MoveEntityDeltaPacket.class)
            .registerPacket(ProtocolInfo.SET_LOCAL_PLAYER_AS_INITIALIZED_PACKET, SetLocalPlayerAsInitializedPacket.class)
            .registerPacket(ProtocolInfo.NETWORK_STACK_LATENCY_PACKET, NetworkStackLatencyPacket.class)
            .registerPacket(ProtocolInfo.UPDATE_SOFT_ENUM_PACKET, UpdateSoftEnumPacket.class)
            .registerPacket(ProtocolInfo.NETWORK_CHUNK_PUBLISHER_UPDATE_PACKET, NetworkChunkPublisherUpdatePacket.class)
            .registerPacket(ProtocolInfo.AVAILABLE_ENTITY_IDENTIFIERS_PACKET, AvailableEntityIdentifiersPacket.class)
            .registerPacket(ProtocolInfo.LEVEL_SOUND_EVENT_PACKET_V2, LevelSoundEventPacketV2.class)
            .registerPacket(ProtocolInfo.SCRIPT_CUSTOM_EVENT_PACKET, ScriptCustomEventPacket.class)
            .registerPacket(ProtocolInfo.SCRIPT_MESSAGE_PACKET, ScriptMessagePacket.class)
            .registerPacket(ProtocolInfo.SPAWN_PARTICLE_EFFECT_PACKET, SpawnParticleEffectPacket.class)
            .registerPacket(ProtocolInfo.BIOME_DEFINITION_LIST_PACKET, BiomeDefinitionListPacket.class)
            .registerPacket(ProtocolInfo.LEVEL_SOUND_EVENT_PACKET, LevelSoundEventPacket.class)
            .registerPacket(ProtocolInfo.LEVEL_EVENT_GENERIC_PACKET, LevelEventGenericPacket.class)
            .registerPacket(ProtocolInfo.LECTERN_UPDATE_PACKET, LecternUpdatePacket.class)
            .registerPacket(ProtocolInfo.VIDEO_STREAM_CONNECT_PACKET, VideoStreamConnectPacket.class)
            .registerPacket(ProtocolInfo.CLIENT_CACHE_STATUS_PACKET, ClientCacheStatusPacket.class)
            .registerPacket(ProtocolInfo.CLIENT_CACHE_BLOB_STATUS_PACKET, ClientCacheBlobStatusPacket.class)
            .registerPacket(ProtocolInfo.CLIENT_CACHE_MISS_RESPONSE_PACKET, ClientCacheMissResponsePacket.class)
            .registerPacket(ProtocolInfo.POS_TRACKING_SERVER_BROADCAST_PACKET, PositionTrackingDBServerBroadcastPacket.class)
            .registerPacket(ProtocolInfo.POS_TRACKING_CLIENT_REQUEST_PACKET, PositionTrackingDBClientRequestPacket.class)
            .registerPacket(ProtocolInfo.MAP_CREATE_LOCKED_COPY_PACKET, MapCreateLockedCopyPacket.class)
            .registerPacket(ProtocolInfo.ON_SCREEN_TEXTURE_ANIMATION_PACKET, OnScreenTextureAnimationPacket.class)
            .registerPacket(ProtocolInfo.COMPLETED_USING_ITEM_PACKET, CompletedUsingItemPacket.class)
            .registerPacket(ProtocolInfo.NETWORK_SETTINGS_PACKET, NetworkSettingsPacket.class)
            .registerPacket(ProtocolInfo.CODE_BUILDER_PACKET, CodeBuilderPacket.class)
            .registerPacket(ProtocolInfo.PLAYER_AUTH_INPUT_PACKET, PlayerAuthInputPacket.class)
            .registerPacket(ProtocolInfo.CREATIVE_CONTENT_PACKET, CreativeContentPacket.class)
            .registerPacket(ProtocolInfo.DEBUG_INFO_PACKET, DebugInfoPacket.class)
            .registerPacket(ProtocolInfo.EMOTE_LIST_PACKET, EmoteListPacket.class)
            .registerPacket(ProtocolInfo.PACKET_VIOLATION_WARNING_PACKET, PacketViolationWarningPacket.class)
            .registerPacket(ProtocolInfo.PLAYER_ARMOR_DAMAGE_PACKET, PlayerArmorDamagePacket.class)
            .registerPacket(ProtocolInfo.PLAYER_ENCHANT_OPTIONS_PACKET, PlayerEnchantOptionsPacket.class)
            .registerPacket(ProtocolInfo.UPDATE_PLAYER_GAME_TYPE_PACKET, UpdatePlayerGameTypePacket.class)
            .registerPacket(ProtocolInfo.UPDATE_ABILITIES_PACKET, UpdateAbilitiesPacket.class)
            .registerPacket(ProtocolInfo.DIMENSION_DATA_PACKET, DimensionDataPacket.class)
            .registerPacket(ProtocolInfo.REQUEST_ABILITY_PACKET, RequestAbilityPacket.class)
            .registerPacket(ProtocolInfo.UPDATE_ADVENTURE_SETTINGS_PACKET, UpdateAdventureSettingsPacket.class)
            .registerPacket(ProtocolInfo.DEATH_INFO_PACKET, DeathInfoPacket.class)
            .registerPacket(ProtocolInfo.EMOTE_PACKET, EmotePacket.class)
            .registerPacket(ProtocolInfo.ANIMATE_ENTITY_PACKET, AnimateEntityPacket.class)
            .registerPacket(ProtocolInfo.PLAYER_FOG_PACKET, PlayerFogPacket.class)
            .registerPacket(ProtocolInfo.CORRECT_PLAYER_MOVE_PREDICTION_PACKET, CorrectPlayerMovePredictionPacket.class)
            .registerPacket(ProtocolInfo.ITEM_COMPONENT_PACKET, ItemComponentPacket.class)
            .registerPacket(ProtocolInfo.FILTER_TEXT_PACKET, FilterTextPacket.class)
            .registerPacket(ProtocolInfo.ITEM_STACK_REQUEST_PACKET, ItemStackRequestPacket.class)
            .registerPacket(ProtocolInfo.ITEM_STACK_RESPONSE_PACKET, ItemStackResponsePacket.class)
            .registerPacket(ProtocolInfo.SYNC_ENTITY_PROPERTY_PACKET, SyncEntityPropertyPacket.class)
            .registerPacket(ProtocolInfo.NPC_REQUEST_PACKET, NPCRequestPacket.class)
            .registerPacket(ProtocolInfo.NPC_DIALOGUE_PACKET, NPCDialoguePacket.class)
            .registerPacket(ProtocolInfo.TOAST_REQUEST_PACKET, ToastRequestPacket.class)
            .registerPacket(ProtocolInfo.REQUEST_NETWORK_SETTINGS_PACKET, RequestNetworkSettingsPacket.class)
            .registerPacket(ProtocolInfo.UPDATE_CLIENT_INPUT_LOCKS, UpdateClientInputLocksPacket.class)
            .registerPacket(ProtocolInfo.CAMERA_PRESETS_PACKET, CameraPresetsPacket.class)
            .registerPacket(ProtocolInfo.SUB_CHUNK_PACKET, SubChunkPacket.class)
            .registerPacket(ProtocolInfo.SUB_CHUNK_REQUEST_PACKET, SubChunkRequestPacket.class)

            .registerPacket(ProtocolInfo.CAMERA_INSTRUCTION_PACKET, CameraInstructionPacket.class)
            .registerPacket(ProtocolInfo.TRIM_DATA_PACKET, TrimDataPacket.class)
            .registerPacket(ProtocolInfo.OPEN_SIGN_PACKET, OpenSignPacket.class)
            .registerPacket(ProtocolInfo.AGENT_ANIMATION_PACKET, AgentAnimationPacket.class)
            .registerPacket(ProtocolInfo.REFRESH_ENTITLEMENTS_PACKET, RefreshEntitlementsPacket.class)
            .registerPacket(ProtocolInfo.TOGGLE_CRAFTER_SLOT_REQUEST_PACKET, ToggleCrafterSlotRequestPacket.class)
            .registerPacket(ProtocolInfo.SET_PLAYER_INVENTORY_OPTIONS_PACKET, SetPlayerInventoryOptionsPacket.class)
            .registerPacket(ProtocolInfo.SET_HUD_PACKET, SetHudPacket.class)
            .registerPacket(ProtocolInfo.AWARD_ACHIEVEMENT_PACKET, AwardAchievementPacket.class)
            .registerPacket(ProtocolInfo.CLIENTBOUND_CLOSE_FORM_PACKET, ClientboundCloseFormPacket.class)
            .registerPacket(ProtocolInfo.SERVERBOUND_LOADING_SCREEN_PACKET, ServerboundLoadingScreenPacket.class)
            .registerPacket(ProtocolInfo.JIGSAW_STRUCTURE_DATA_PACKET, JigsawStructureDataPacket.class)
            .registerPacket(ProtocolInfo.CURRENT_STRUCTURE_FEATURE_PACKET, CurrentStructureFeaturePacket.class)
            .registerPacket(ProtocolInfo.SERVERBOUND_DIAGNOSTICS_PACKET, ServerboundDiagnosticsPacket.class)
            .registerPacket(ProtocolInfo.CAMERA_AIM_ASSIST_PACKET, CameraAimAssistPacket.class)
            .registerPacket(ProtocolInfo.CONTAINER_REGISTRY_CLEANUP_PACKET, ContainerRegistryCleanupPacket.class)
            .registerPacket(ProtocolInfo.MOVEMENT_EFFECT_PACKET, MovementEffectPacket.class)
            .registerPacket(ProtocolInfo.SET_MOVEMENT_AUTHORITY_PACKET, SetMovementAuthorityPacket.class)
            .registerPacket(ProtocolInfo.CAMERA_AIM_ASSIST_PRESETS_PACKET, CameraAimAssistPresetsPacket.class)
            .registerPacket(ProtocolInfo.CLIENT_CAMERA_AIM_ASSIST_PACKET, ClientCameraAimAssistPacket.class)
            .registerPacket(ProtocolInfo.DEBUG_DRAWER_PACKET, DebugDrawerPacket.class)
            .build();

        this.packetPool137NetEase = this.packetPool137.toBuilder()
            .netEase(true)
            .registerPacket(ProtocolInfo.PY_RPC_PACKET, PyRpcPacket.class)
            .registerPacket(ProtocolInfo.NETEASE_PACKET_STORE_BUY_SUCC, StoreBuySuccessPacket.class)
            .registerPacket(ProtocolInfo.NETEASE_JSON_PACKET, NeteaseJsonPacket.class)
            .registerPacket(ProtocolInfo.PACKET_CONFIRM_SKIN, ConfirmSkinPacket.class)
            .build();

        this.packetPoolCurrent = this.packetPool137.toBuilder()
            .protocolVersion(ProtocolInfo.CURRENT_PROTOCOL)
            .minecraftVersion(ProtocolInfo.MINECRAFT_VERSION)
            .deregisterPacket(ProtocolInfo.PLAYER_INPUT_PACKET)
            .deregisterPacket(ProtocolInfo.RIDER_JUMP_PACKET)
            .deregisterPacket(ProtocolInfo.SCRIPT_CUSTOM_EVENT_PACKET)
            .deregisterPacket(ProtocolInfo.ITEM_FRAME_DROP_ITEM_PACKET)
            .deregisterPacket(ProtocolInfo.FILTER_TEXT_PACKET)
            .registerPacket(ProtocolInfo.PLAYER_LOCATIONS_PACKET, PlayerLocationPacket.class)
            // v844 packets (CB v898 registry carries 330/332)
            .registerPacket(ProtocolInfo.CLIENTBOUND_DATA_STORE_PACKET, ClientboundDataStorePacket.class)
            // v924 packets
            .registerPacket(ProtocolInfo.CLIENTBOUND_DATA_DRIVEN_UI_SHOW_SCREEN_PACKET, ClientboundDataDrivenUIShowScreenPacket.class)
            .registerPacket(ProtocolInfo.CLIENTBOUND_DATA_DRIVEN_UI_CLOSE_SCREEN_PACKET, ClientboundDataDrivenUICloseScreenPacket.class)
            .registerPacket(ProtocolInfo.CLIENTBOUND_DATA_DRIVEN_UI_RELOAD_PACKET, ClientboundDataDrivenUIReloadPacket.class)
            .registerPacket(ProtocolInfo.CLIENTBOUND_TEXTURE_SHIFT_PACKET, ClientboundTextureShiftPacket.class)
            .registerPacket(ProtocolInfo.VOXEL_SHAPES_PACKET, VoxelShapesPacket.class)
            .registerPacket(ProtocolInfo.CAMERA_SPLINE_PACKET, CameraSplinePacket.class)
            .registerPacket(ProtocolInfo.CAMERA_AIM_ASSIST_ACTOR_PRIORITY_PACKET, CameraAimAssistActorPriorityPacket.class)
            // v897 packets
            .registerPacket(ProtocolInfo.SERVERBOUND_DATA_STORE_PACKET, ServerboundDataStorePacket.class)
            // v944 packets
            .registerPacket(ProtocolInfo.RESOURCE_PACKS_READY_FOR_VALIDATION_PACKET, ResourcePacksReadyForValidationPacket.class)
            .registerPacket(ProtocolInfo.LOCATOR_BAR_PACKET, LocatorBarPacket.class)
            .registerPacket(ProtocolInfo.PARTY_CHANGED_PACKET, PartyChangedPacket.class)
            .registerPacket(ProtocolInfo.SERVERBOUND_DATA_DRIVEN_SCREEN_CLOSED_PACKET, ServerboundDataDrivenScreenClosedPacket.class)
            .registerPacket(ProtocolInfo.SYNC_WORLD_CLOCKS_PACKET, SyncWorldClocksPacket.class)
            .registerPacket(ProtocolInfo.CLIENTBOUND_ATTRIBUTE_LAYER_SYNC_PACKET, ClientboundAttributeLayerSyncPacket.class)
            // v975 packets
            .registerPacket(ProtocolInfo.SERVER_STORE_INFO_PACKET, ServerStoreInfoPacket.class)
            .registerPacket(ProtocolInfo.SERVER_PRESENCE_INFO_PACKET, ServerPresenceInfoPacket.class)
            // v1001 packets
            .registerPacket(ProtocolInfo.CLIENTBOUND_UPDATE_SOUND_DATA_PACKET, ClientboundUpdateSoundDataPacket.class)
            .registerPacket(ProtocolInfo.SEND_PARTY_DESTINATION_COOKIE_PACKET, SendPartyDestinationCookiePacket.class)
            .registerPacket(ProtocolInfo.PARTY_DESTINATION_COOKIE_RESPONSE_PACKET, PartyDestinationCookieResponsePacket.class)
            // v2192 packets
            .registerPacket(ProtocolInfo.SET_PLAYER_FURNACE_OPTIONS_PACKET, SetPlayerFurnaceOptionsPacket.class)
            .registerPacket(ProtocolInfo.RECORD_STARTED_PACKET, RecordStartedPacket.class)
            // v2225 packets
            .registerPacket(ProtocolInfo.CLIENTBOUND_MATCHMAKING_STATE_PACKET, ClientboundMatchmakingStatePacket.class)
            .registerPacket(ProtocolInfo.SERVERBOUND_STONECUTTER_SET_RECIPE_PACKET, ServerboundStonecutterSetRecipePacket.class)
            .registerPacket(ProtocolInfo.CLIENTBOUND_STONECUTTER_SET_RECIPE_PACKET, ClientboundStonecutterSetRecipePacket.class)
            .registerPacket(ProtocolInfo.SERVERBOUND_MATCHMAKING_CANCEL_PACKET, ServerboundMatchmakingCancelPacket.class)
            .registerPacket(ProtocolInfo.SET_PASSENGER_OF_BLOCK_PACKET, SetPassengerOfBlockPacket.class)
            .registerPacket(ProtocolInfo.SERVERBOUND_CURSOR_ITEM_DRAG_PACKET, ServerboundCursorItemDragPacket.class)
            .registerPacket(ProtocolInfo.CLIENTBOUND_PLAY_AUDIO_CONTENT_PACKET, ClientboundPlayAudioContentPacket.class)
            .registerPacket(ProtocolInfo.SERVERBOUND_REGISTER_AUDIO_CONTENT_PACKET, ServerboundRegisterAudioContentPacket.class)
            // v2259 packets (1.26.70)
            .registerPacket(ProtocolInfo.CHAT_PACKET, ChatPacket.class)
            .registerPacket(ProtocolInfo.SERVERBOUND_REQUEST_ONLINE_MUSIC_PLAYBACK_PACKET, ServerboundRequestOnlineMusicPlaybackPacket.class)
            .registerPacket(ProtocolInfo.CLIENTBOUND_ONLINE_MUSIC_PLAYBACK_RESPONSE_PACKET, ClientboundOnlineMusicPlaybackResponsePacket.class)
            .registerPacket(ProtocolInfo.PLAYER_TOGGLE_ARMOR_VISIBILITY_REQUEST_PACKET, PlayerToggleArmorVisibilityRequestPacket.class)
            .registerPacket(ProtocolInfo.CLIENTBOUND_MUSIC_PLAYBACK_FAILURE_PACKET, ClientboundMusicPlaybackFailurePacket.class)
            .registerPacket(ProtocolInfo.VIRTUAL_CONTAINER_OPEN_PACKET, VirtualContainerOpenPacket.class)
            .registerPacket(ProtocolInfo.VIRTUAL_CONTAINER_CLOSE_PACKET, VirtualContainerClosePacket.class)
            .build();

        this.packetPoolCurrentNetEase = this.packetPoolCurrent.toBuilder()
            .netEase(true)
            .registerPacket(ProtocolInfo.PY_RPC_PACKET, PyRpcPacket.class)
            .registerPacket(ProtocolInfo.NETEASE_PACKET_STORE_BUY_SUCC, StoreBuySuccessPacket.class)
            .registerPacket(ProtocolInfo.NETEASE_JSON_PACKET, NeteaseJsonPacket.class)
            .registerPacket(ProtocolInfo.PACKET_CONFIRM_SKIN, ConfirmSkinPacket.class)
            .registerPacket(ProtocolInfo.PACKET_SYNC_SKIN, SyncSkinPacket.class)
            .build();
    }

    @AllArgsConstructor
    @Data
    public static class NetWorkStatisticData {
        private long upload;
        private long download;
    }
}
