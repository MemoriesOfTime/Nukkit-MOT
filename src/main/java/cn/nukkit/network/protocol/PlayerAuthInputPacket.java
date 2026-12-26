package cn.nukkit.network.protocol;

import cn.nukkit.api.OnlyNetEase;
import cn.nukkit.inventory.transaction.data.UseItemData;
import cn.nukkit.math.*;
import cn.nukkit.network.protocol.types.*;
import cn.nukkit.network.protocol.types.inventory.itemstack.request.ItemStackRequest;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

import java.util.*;

@ToString
@Setter
@Getter
public class PlayerAuthInputPacket extends DataPacket {

    public static final byte NETWORK_ID = ProtocolInfo.PLAYER_AUTH_INPUT_PACKET;

    private float yaw;
    private float pitch;
    private float headYaw;
    private Vector3f position;
    private Vector2 motion;
    private Set<AuthInputAction> inputData = EnumSet.noneOf(AuthInputAction.class);
    private InputMode inputMode;
    private ClientPlayMode playMode;
    private AuthInteractionModel interactionModel;
    /**
     * @deprecated since v748
     */
    @SuppressWarnings("dep-ann")
    private Vector3f vrGazeDirection;
    private long tick;
    private Vector3f delta;
    /**
     * netease only
     */
    @OnlyNetEase
    private boolean cameraDeparted;
    /**
     * 网易尾部块（v1_21_50 起追加于 rawMoveVector 之后）。
     * <p>
     * NetEase tail block, appended after rawMoveVector since v1_21_50.
     */
    @OnlyNetEase
    private boolean thirdPersonPerspective;
    /**
     * netease only, see {@link #thirdPersonPerspective}
     */
    @OnlyNetEase
    private Vector2f playerRotationToCamera;
    /**
     * netease only, see {@link #thirdPersonPerspective}
     */
    @OnlyNetEase
    private boolean readyPosDeltaDirty;
    /**
     * netease only, see {@link #thirdPersonPerspective}
     */
    @OnlyNetEase
    private boolean onGround;
    /**
     * netease only, see {@link #thirdPersonPerspective}
     */
    @OnlyNetEase
    private byte resetPosition;
    private InventoryTransactionPacket itemUseTransaction;
    private ItemStackRequest itemStackRequest;
    private Map<PlayerActionType, PlayerBlockActionData> blockActionData = new EnumMap<>(PlayerActionType.class);
    /** All decoded actions in wire order; the legacy map can retain only the last of each type. */
    private final List<PlayerBlockActionData> decodedBlockActions = new ArrayList<>();
    @Getter(lombok.AccessLevel.NONE)
    private final Map<PlayerActionType, PlayerBlockActionData> decodedBlockActionSnapshot = new EnumMap<>(PlayerActionType.class);
    /**
     * @since v748
     */
    private Vector2f interactRotation;
    /**
     * @since 575
     */
    private Vector2f analogMoveVector;
    /**
     * @since 649
     */
    private long predictedVehicle;
    /**
     * @since v662 1.20.70
     */
    private Vector2f vehicleRotation;
    /**
     * @since v748
     */
    private Vector3f cameraOrientation;
    /**
     * @since v766
     */
    private Vector2f rawMoveVector;

    @Override
    public byte pid() {
        return NETWORK_ID;
    }

    private int getNetEaseExtraInputFlags() {
        if (!this.gameVersion.isNetEase()) {
            return 0;
        }
        if (this.protocol >= ProtocolInfo.v1_21_93) {
            return 2;
        }
        if (this.protocol >= ProtocolInfo.v1_21_2) {
            return 1;
        }
        return 0;
    }

    @Override
    public void decode() {
        this.blockActionData.clear();
        this.decodedBlockActions.clear();
        this.decodedBlockActionSnapshot.clear();
        this.pitch = this.getLFloat();
        this.yaw = this.getLFloat();
        this.position = this.getVector3f();
        this.motion = new Vector2(this.getLFloat(), this.getLFloat());
        this.headYaw = this.getLFloat();

        boolean v2168 = this.protocol >= ProtocolInfo.v1_26_40;
        boolean v2192 = this.protocol >= ProtocolInfo.v1_26_50_27;
        if (v2168) {
            if (!v2192) {
                this.getBoolean(); // v2168~v2169 外层 true，丢弃；v2192 起移除 / outer true, discarded; removed in v2192
            }
            int count = (int) this.getUnsignedVarInt();
            for (int i = 0; i < Math.min(count, 256); i++) {
                int ordinal = this.getVarInt();
                if (ordinal >= 0 && ordinal < AuthInputAction.size()) {
                    this.inputData.add(AuthInputAction.from(ordinal));
                }
            }
        } else {
            long inputData = this.getUnsignedVarLong();
            int netEaseExtraInputFlags = this.getNetEaseExtraInputFlags();
            int firstNetEaseOnlyInputOrdinal = AuthInputAction.RECEIVED_SERVER_DATA.ordinal();
            int firstShiftedInputOrdinal = firstNetEaseOnlyInputOrdinal + netEaseExtraInputFlags;
            for (int i = 0; i < Math.min(AuthInputAction.size(), Long.SIZE); i++) {
                int offset = 0;
                if (netEaseExtraInputFlags > 0 && i >= firstNetEaseOnlyInputOrdinal) {
                    if (i < firstShiftedInputOrdinal) {
                        continue;
                    }
                    offset = -netEaseExtraInputFlags;
                }
                if ((inputData & (1L << i)) != 0) {
                    this.inputData.add(AuthInputAction.from(i + offset));
                }
            }
        }

        this.inputMode = InputMode.fromOrdinal((int) this.getUnsignedVarInt(), this.protocol);
        this.playMode = ClientPlayMode.fromOrdinal((int) this.getUnsignedVarInt());
        if (this.protocol >= ProtocolInfo.v1_19_0_29) {
            // v2168: 改为有符号 VarInt（zigzag）/ v2168 uses signed (zigzag) VarInt
            this.interactionModel = AuthInteractionModel.fromOrdinal(v2168 ? this.getVarInt() : (int) this.getUnsignedVarInt());
        }

        if (protocol >= ProtocolInfo.v1_21_40) {
            this.interactRotation = this.getVector2f();
        } else {
            if (this.playMode == ClientPlayMode.REALITY) {
                this.vrGazeDirection = this.getVector3f();
            }
        }

        this.tick = this.getUnsignedVarLong();
        this.delta = this.getVector3f();

        if (gameVersion.isNetEase() && protocol >= ProtocolInfo.v1_16_200) {
            this.cameraDeparted = this.getBoolean();
        }

        if (v2168) {
            // v2192 起各可选段仅一个 bool（v2168~v2169 为恒 true 外层 + 内层双 bool）
            // Since v2192 each optional section has a single bool (v2168~v2169 used a constant outer + inner bool pair)
            if (this.optSectionPresent(v2192)) {
                this.itemUseTransaction = this.readItemUseTransaction();
            }
            if (this.optSectionPresent(v2192)) {
                this.itemStackRequest = this.readItemStackRequest(this.gameVersion);
            }
            if (this.optSectionPresent(v2192)) {
                int arraySize = (int) this.getUnsignedVarInt();
                if (arraySize > 256) {
                    throw new IllegalArgumentException("PlayerAuthInputPacket PERFORM_BLOCK_ACTIONS is too long: " + arraySize);
                }
                this.decodeBlockActions(arraySize, true);
            }
            if (this.optSectionPresent(v2192)) {
                this.vehicleRotation = this.getVector2f();
            }
            if (this.optSectionPresent(v2192)) {
                this.predictedVehicle = this.getVarLong();
            }
        } else {
            if (this.inputData.contains(AuthInputAction.PERFORM_ITEM_INTERACTION)) {
                this.itemUseTransaction = this.readItemUseTransaction();
            }

            if (this.inputData.contains(AuthInputAction.PERFORM_ITEM_STACK_REQUEST)) {
                this.itemStackRequest = this.readItemStackRequest(this.gameVersion);
            }

            if (this.inputData.contains(AuthInputAction.PERFORM_BLOCK_ACTIONS)) {
                int arraySize = this.getVarInt();
                if (arraySize > 256) {
                    throw new IllegalArgumentException("PlayerAuthInputPacket PERFORM_BLOCK_ACTIONS is too long: " + arraySize);
                }
                this.decodeBlockActions(arraySize, false);
            }

            if (protocol >= ProtocolInfo.v1_19_70_24) {
                if (protocol >= ProtocolInfo.v1_20_60 && this.inputData.contains(AuthInputAction.IN_CLIENT_PREDICTED_IN_VEHICLE)) {
                    if (protocol >= ProtocolInfo.v1_20_70) {
                        this.vehicleRotation = this.getVector2f();
                    }
                    this.predictedVehicle = this.getVarLong();
                }
            }
        }

        if (protocol >= ProtocolInfo.v1_19_70_24) {
            this.analogMoveVector = this.getVector2f();

            if (protocol >= ProtocolInfo.v1_21_40) {
                this.cameraOrientation = this.getVector3f();
            }
            if (protocol >= ProtocolInfo.v1_21_50) {
                this.rawMoveVector = this.getVector2f();
            }
        }

        if (gameVersion.isNetEase() && protocol >= ProtocolInfo.v1_21_50 && !v2168) {
            // fixed NetEase tail block; skipping it desynchronizes the stream
            this.thirdPersonPerspective = this.getBoolean();
            this.playerRotationToCamera = this.getVector2f();
            this.readyPosDeltaDirty = this.getBoolean();
            this.onGround = this.getBoolean();
            this.resetPosition = (byte) this.getByte();
        }
    }

    /**
     * v2192 起可选段仅一个存在性 bool；v2168~v2169 为「恒 true 外层 + 内层」双 bool。
     * <p>
     * Since v2192 an optional section carries a single presence bool; v2168~v2169 used a
     * constant-true outer bool plus an inner bool.
     */
    private boolean optSectionPresent(boolean v2192) {
        return v2192 ? this.getBoolean() : this.getBoolean() && this.getBoolean();
    }

    /**
     * v2168 起每条 block action 固定为 action+position+face（与类型无关）；pre-v2168 仅 5 种动作带 position+face。
     * <p>
     * From v2168 every block action is action+position+face unconditionally; pre-v2168 only 5 action types carry them.
     *
     * @param unconditional v2168+ 传 true，每条动作都读取 position+face / true for v2168+: read position+face per action
     */
    private void decodeBlockActions(int arraySize, boolean unconditional) {
        for (int i = 0; i < arraySize; i++) {
            PlayerActionType type = PlayerActionType.fromOrNull(this.getVarInt());
            if (unconditional) {
                // v2168+: position+face 总是存在 / always present
                BlockVector3 position = this.getSignedBlockPosition();
                int facing = this.getVarInt();
                if (type == null) {
                    continue;
                }
                this.addDecodedBlockAction(new PlayerBlockActionData(type, position, facing));
            } else {
                // pre-v2168: 仅 5 种动作携带 position+face / only 5 action types carry position+face
                if (type == null) {
                    continue;
                }
                switch (type) {
                    case START_DESTROY_BLOCK:
                    case ABORT_DESTROY_BLOCK:
                    case CRACK_BLOCK:
                    case PREDICT_DESTROY_BLOCK:
                    case CONTINUE_DESTROY_BLOCK:
                        this.addDecodedBlockAction(new PlayerBlockActionData(type, this.getSignedBlockPosition(), this.getVarInt()));
                        break;
                    default:
                        this.addDecodedBlockAction(new PlayerBlockActionData(type, null, -1));
                }
            }
        }
        // Packet listeners may mutate the legacy map, its actions or their coordinates.
        // Preserve those filters instead of replaying an unfiltered decoded sequence.
        this.blockActionData.forEach((type, action) ->
                this.decodedBlockActionSnapshot.put(type, copyBlockAction(action)));
    }

    /**
     * Returns a read-only snapshot of the decoded sequence for replay, or an empty list when a
     * legacy map edit requires fallback. Snapshot actions and positions are defensive copies;
     * packet listeners should use {@link #getBlockActionData()} or {@link #setBlockActionData(Map)}
     * to filter or replace actions.
     */
    public List<PlayerBlockActionData> getDecodedBlockActions() {
        if (this.decodedBlockActions.isEmpty()) {
            return List.of();
        }
        return this.blockActionData.equals(this.decodedBlockActionSnapshot)
                ? this.decodedBlockActions.stream().map(PlayerAuthInputPacket::copyBlockAction).toList()
                : List.of();
    }

    private static PlayerBlockActionData copyBlockAction(PlayerBlockActionData action) {
        BlockVector3 pos = action.getPosition();
        return new PlayerBlockActionData(action.getAction(),
                pos == null ? null : new BlockVector3(pos.x, pos.y, pos.z), action.getFacing());
    }

    private void addDecodedBlockAction(PlayerBlockActionData action) {
        this.decodedBlockActions.add(action);
        this.blockActionData.put(action.getAction(), action);
    }

    /** Replacing the legacy map explicitly also replaces the decoded action sequence. */
    public void setBlockActionData(Map<PlayerActionType, PlayerBlockActionData> actions) {
        this.decodedBlockActions.clear();
        this.decodedBlockActionSnapshot.clear();
        this.blockActionData = actions;
    }

    private InventoryTransactionPacket readItemUseTransaction() {
        InventoryTransactionPacket packet = new InventoryTransactionPacket();
        packet.protocol = this.protocol;
        packet.gameVersion = this.gameVersion;
        packet.transactionType = InventoryTransactionPacket.TYPE_USE_ITEM;
        packet.setBuffer(this.getBufferUnsafe());
        packet.setCount(this.getCount());
        packet.setOffset(this.getOffset());

        boolean v2168Shape = packet.protocol >= ProtocolInfo.v1_26_40;
        boolean v2192Shape = packet.protocol >= ProtocolInfo.v1_26_50_27;
        packet.legacyRequestId = packet.getVarInt();
        boolean hasLegacySlots = v2168Shape
                ? packet.getBoolean() && packet.legacyRequestId < -1 && (packet.legacyRequestId & 1) == 0
                : packet.legacyRequestId < -1 && (packet.legacyRequestId & 1) == 0;
        if (hasLegacySlots) {
            int legacySlotsCount = Math.min((int) packet.getUnsignedVarInt(), 256);
            for (int i = 0; i < legacySlotsCount; i++) {
                packet.getByte();
                int slotCount = (int) packet.getUnsignedVarInt();
                packet.get(slotCount);
            }
        }

        if (v2168Shape && !v2192Shape) {
            // v2168~v2169 actions 前有双 bool；v2192 起移除 / double bool before actions, removed in v2192
            if (!(packet.getBoolean() && packet.getBoolean())) {
                throw new IllegalStateException("Expected InventoryActionData");
            }
        }

        packet.hasNetworkIds = packet.protocol >= ProtocolInfo.v1_16_0
                && packet.protocol < ProtocolInfo.v1_16_220
                && packet.getBoolean();
        int actionCount = Math.min((int) packet.getUnsignedVarInt(), 4096);
        packet.actions = new NetworkInventoryAction[actionCount];
        for (int i = 0; i < packet.actions.length; i++) {
            packet.actions[i] = new NetworkInventoryAction().read(packet, v2168Shape);
        }

        UseItemData itemData = new UseItemData();
        itemData.actionType = v2168Shape ? packet.getVarInt() : (int) packet.getUnsignedVarInt();
        if (packet.protocol >= ProtocolInfo.v1_21_20) {
            itemData.hasTriggerType = true;
            itemData.triggerType = v2168Shape ? packet.getByte() & 0xff : (int) packet.getUnsignedVarInt();
        }
        itemData.blockPos = packet.getBlockVector3();
        itemData.face = v2168Shape ? BlockFace.fromIndex(packet.getByte() & 0xff) : packet.getBlockFace();
        itemData.hotbarSlot = packet.getVarInt();
        if (packet.protocol >= ProtocolInfo.v1_26_50_27) {
           itemData.hand = packet.getByte();
        }
        itemData.itemInHand = v2168Shape ? packet.getNetworkItemStackDescriptor(packet.gameVersion) : packet.getSlot(packet.gameVersion);
        itemData.playerPos = packet.getVector3f().asVector3();
        itemData.clickPos = packet.getVector3f();
        if (packet.protocol >= ProtocolInfo.v1_16_210) {
            itemData.blockRuntimeId = (int) packet.getUnsignedVarInt();
            if (packet.protocol >= ProtocolInfo.v1_21_20) {
                itemData.clientInteractPrediction = v2168Shape ? packet.getByte() & 0xff : (int) packet.getUnsignedVarInt();
            }
        }
        if (packet.protocol >= ProtocolInfo.v1_26_10) {
            itemData.clientCooldownState = (byte) packet.getByte();
        }

        packet.transactionData = itemData;
        this.setOffset(packet.getOffset());
        return packet;
    }

    @Override
    public void encode() {
        this.encodeUnsupported();
    }

    // ---------- ABI v14: Batch Native PlayerAuthInputPacket Decoder ----------

    private static final int NATIVE_AUTH_BATCH_MAX = 64;
    private static final long NATIVE_COMPLEX_INPUT_BITS_LO =
            (1L << AuthInputAction.PERFORM_ITEM_INTERACTION.ordinal())
                    | (1L << AuthInputAction.PERFORM_BLOCK_ACTIONS.ordinal())
                    | (1L << AuthInputAction.PERFORM_ITEM_STACK_REQUEST.ordinal());
    private static final long NATIVE_VEHICLE_INPUT_BIT_LO =
            1L << AuthInputAction.IN_CLIENT_PREDICTED_IN_VEHICLE.ordinal();

    @org.jetbrains.annotations.ApiStatus.Internal
    public static final class NativeAuthBatchScratch {
        public final int[] bodyRanges2x = new int[NATIVE_AUTH_BATCH_MAX * 2];
        public final int[] floatBits25x = new int[NATIVE_AUTH_BATCH_MAX * 25];
        public final long[] longs4x = new long[NATIVE_AUTH_BATCH_MAX * 4];
        public final int[] ints5x = new int[NATIVE_AUTH_BATCH_MAX * 5];
    }

    @org.jetbrains.annotations.ApiStatus.Internal
    public static int nativeAuthProtoFlags(int p) {
        int protoFlags = 0;
        if (p >= ProtocolInfo.v1_19_0_29) protoFlags |= cn.nukkit.utils.nativeaccel.NukkitNativeBackend.PF_AUTH_V1_19_0_29;
        if (p >= ProtocolInfo.v1_19_70_24) protoFlags |= cn.nukkit.utils.nativeaccel.NukkitNativeBackend.PF_AUTH_V1_19_70_24;
        if (p >= ProtocolInfo.v1_20_60) protoFlags |= cn.nukkit.utils.nativeaccel.NukkitNativeBackend.PF_AUTH_V1_20_60;
        if (p >= ProtocolInfo.v1_20_70) protoFlags |= cn.nukkit.utils.nativeaccel.NukkitNativeBackend.PF_AUTH_V1_20_70;
        if (p >= ProtocolInfo.v1_21_40) protoFlags |= cn.nukkit.utils.nativeaccel.NukkitNativeBackend.PF_AUTH_V1_21_40;
        if (p >= ProtocolInfo.v1_21_50) protoFlags |= cn.nukkit.utils.nativeaccel.NukkitNativeBackend.PF_AUTH_V1_21_50;
        if (p >= ProtocolInfo.v1_26_40) protoFlags |= cn.nukkit.utils.nativeaccel.NukkitNativeBackend.PF_AUTH_V2168;
        if (p >= ProtocolInfo.v1_26_50_27) protoFlags |= cn.nukkit.utils.nativeaccel.NukkitNativeBackend.PF_AUTH_V2192;
        return protoFlags;
    }

    @org.jetbrains.annotations.ApiStatus.Internal
    public static int runNativeBatchDecode(
            byte[] data, int srcCap, int count, int protoFlags,
            NativeAuthBatchScratch sc,
            cn.nukkit.utils.nativeaccel.NukkitNativeBackend backend) {
        return backend.netDecodePlayerAuthInputBatch(
                data, srcCap, count, sc.bodyRanges2x,
                protoFlags, AuthInputAction.size(),
                NATIVE_COMPLEX_INPUT_BITS_LO, NATIVE_VEHICLE_INPUT_BIT_LO,
                sc.floatBits25x, sc.longs4x, sc.ints5x);
    }

    @org.jetbrains.annotations.ApiStatus.Internal
    public boolean applyNativeBatchDecodedSlot(int slot, int proto, NativeAuthBatchScratch sc) {
        int iBase = slot * 5;
        int[] ints = sc.ints5x;
        int consumed = ints[iBase];
        if (consumed < 0) {
            return false;
        }
        int fBase = slot * 25;
        int lBase = slot << 2;
        int[] fbits = sc.floatBits25x;
        long[] longs = sc.longs4x;

        this.blockActionData.clear();
        this.decodedBlockActions.clear();
        this.decodedBlockActionSnapshot.clear();
        this.itemUseTransaction = null;
        this.itemStackRequest = null;

        this.pitch = Float.intBitsToFloat(fbits[fBase]);
        this.yaw = Float.intBitsToFloat(fbits[fBase + 1]);
        this.position = new Vector3f(
                Float.intBitsToFloat(fbits[fBase + 2]),
                Float.intBitsToFloat(fbits[fBase + 3]),
                Float.intBitsToFloat(fbits[fBase + 4]));
        this.motion = new Vector2(
                Float.intBitsToFloat(fbits[fBase + 5]),
                Float.intBitsToFloat(fbits[fBase + 6]));
        this.headYaw = Float.intBitsToFloat(fbits[fBase + 7]);

        this.inputData.clear();
        int authSize = AuthInputAction.size();
        long w0 = longs[lBase];
        while (w0 != 0L) {
            int bit = Long.numberOfTrailingZeros(w0);
            w0 &= w0 - 1L;
            if (bit < authSize) {
                this.inputData.add(AuthInputAction.from(bit));
            }
        }
        long w1 = longs[lBase + 1];
        while (w1 != 0L) {
            int bit = Long.SIZE + Long.numberOfTrailingZeros(w1);
            w1 &= w1 - 1L;
            if (bit < authSize) {
                this.inputData.add(AuthInputAction.from(bit));
            }
        }

        int outMask = ints[iBase + 1];
        this.inputMode = InputMode.fromOrdinal(ints[iBase + 2], proto);
        this.playMode = ClientPlayMode.fromOrdinal(ints[iBase + 3]);
        this.interactionModel = (outMask & cn.nukkit.utils.nativeaccel.NukkitNativeBackend.OUT_AUTH_HAS_INTERACTION_MODEL) != 0
                ? AuthInteractionModel.fromOrdinal(ints[iBase + 4])
                : null;
        this.interactRotation = (outMask & cn.nukkit.utils.nativeaccel.NukkitNativeBackend.OUT_AUTH_HAS_INTERACT_ROT) != 0
                ? new Vector2f(Float.intBitsToFloat(fbits[fBase + 8]), Float.intBitsToFloat(fbits[fBase + 9]))
                : null;
        this.vrGazeDirection = (outMask & cn.nukkit.utils.nativeaccel.NukkitNativeBackend.OUT_AUTH_HAS_VR_GAZE) != 0
                ? new Vector3f(
                Float.intBitsToFloat(fbits[fBase + 10]),
                Float.intBitsToFloat(fbits[fBase + 11]),
                Float.intBitsToFloat(fbits[fBase + 12]))
                : null;
        this.tick = longs[lBase + 2];
        this.delta = new Vector3f(
                Float.intBitsToFloat(fbits[fBase + 13]),
                Float.intBitsToFloat(fbits[fBase + 14]),
                Float.intBitsToFloat(fbits[fBase + 15]));
        this.vehicleRotation = (outMask & cn.nukkit.utils.nativeaccel.NukkitNativeBackend.OUT_AUTH_HAS_VEHICLE_ROT) != 0
                ? new Vector2f(Float.intBitsToFloat(fbits[fBase + 16]), Float.intBitsToFloat(fbits[fBase + 17]))
                : null;
        this.predictedVehicle = (outMask & cn.nukkit.utils.nativeaccel.NukkitNativeBackend.OUT_AUTH_HAS_PREDICTED_VEHICLE) != 0
                ? longs[lBase + 3]
                : 0L;
        this.analogMoveVector = (outMask & cn.nukkit.utils.nativeaccel.NukkitNativeBackend.OUT_AUTH_HAS_ANALOG_MOVE) != 0
                ? new Vector2f(Float.intBitsToFloat(fbits[fBase + 18]), Float.intBitsToFloat(fbits[fBase + 19]))
                : null;
        this.cameraOrientation = (outMask & cn.nukkit.utils.nativeaccel.NukkitNativeBackend.OUT_AUTH_HAS_CAMERA_ORIENTATION) != 0
                ? new Vector3f(
                Float.intBitsToFloat(fbits[fBase + 20]),
                Float.intBitsToFloat(fbits[fBase + 21]),
                Float.intBitsToFloat(fbits[fBase + 22]))
                : null;
        this.rawMoveVector = (outMask & cn.nukkit.utils.nativeaccel.NukkitNativeBackend.OUT_AUTH_HAS_RAW_MOVE) != 0
                ? new Vector2f(Float.intBitsToFloat(fbits[fBase + 23]), Float.intBitsToFloat(fbits[fBase + 24]))
                : null;
        this.setBuffer(io.netty.util.internal.EmptyArrays.EMPTY_BYTES, 0);
        return true;
    }
}
