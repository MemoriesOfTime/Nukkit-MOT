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

    private static final float INPUT_AXIS_EPSILON = 1.0e-4f;
    private static final long HUMAN_INPUT_BITS_0;
    private static final long HUMAN_INPUT_BITS_1;
    private static final long SWAP_OFFHAND_BIT_1 = 1L << (AuthInputAction.SWAP_OFFHAND.ordinal() - Long.SIZE);

    static {
        long bits0 = 0L;
        long bits1 = 0L;
        for (int ordinal = 0; ordinal < AuthInputAction.size(); ordinal++) {
            AuthInputAction action = AuthInputAction.from(ordinal);
            if (isHumanAuthInputAction(action, ProtocolInfo.v1_26_60)) {
                if (ordinal < Long.SIZE) {
                    bits0 |= (1L << ordinal);
                } else if (ordinal < Long.SIZE * 2) {
                    bits1 |= (1L << (ordinal - Long.SIZE));
                }
            }
        }
        HUMAN_INPUT_BITS_0 = bits0;
        HUMAN_INPUT_BITS_1 = bits1;
    }

    // Passive/sticky state flags (such as toggle-sneak, sprint state, or water auto-bobbing) are
    // excluded, whereas JUMPING is intentionally kept because jump is an active non-sticky input
    // (passive water bobbing uses AUTO_JUMPING_IN_WATER instead).
    private static boolean isHumanAuthInputAction(AuthInputAction action, int protocol) {
        return switch (action) {
            case SPRINT_DOWN,
                 AUTO_JUMPING_IN_WATER,
                 SNEAKING,
                 SNEAK_DOWN,
                 SPRINTING,
                 PERSIST_SNEAK,
                 HANDLE_TELEPORT,
                 EMOTING,
                 RECEIVED_SERVER_DATA,
                 IN_CLIENT_PREDICTED_IN_VEHICLE,
                 BLOCK_BREAKING_DELAY_ENABLED,
                 HORIZONTAL_COLLISION,
                 VERTICAL_COLLISION,
                 CAMERA_RELATIVE_MOVEMENT_ENABLED,
                 ROT_CONTROLLED_BY_MOVE_DIRECTION,
                 HOTBAR_ONLY_TOUCH,
                 SNEAK_CURRENT_RAW -> false;
            // Earlier protocols use this bit for a passive internal update.
            case SWAP_OFFHAND -> protocol >= ProtocolInfo.v1_26_70;
            default -> true;
        };
    }

    private float yaw;
    private float pitch;
    private float headYaw;
    private Vector3f position;
    private Vector2 motion;
    private Set<AuthInputAction> inputData = EnumSet.noneOf(AuthInputAction.class);
    @Getter(lombok.AccessLevel.NONE)
    @Setter(lombok.AccessLevel.NONE)
    private long decodedInputBits0;
    @Getter(lombok.AccessLevel.NONE)
    @Setter(lombok.AccessLevel.NONE)
    private long decodedInputBits1;
    @Getter(lombok.AccessLevel.NONE)
    @Setter(lombok.AccessLevel.NONE)
    private boolean inputBitsDecoded;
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
        this.inputData.clear();
        this.decodedInputBits0 = 0L;
        this.decodedInputBits1 = 0L;
        this.inputBitsDecoded = true;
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
                    this.recordDecodedInputOrdinal(ordinal);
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
                    this.recordDecodedInputOrdinal(i + offset);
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

    public void setInputData(Set<AuthInputAction> inputData) {
        this.inputBitsDecoded = false;
        this.inputData = inputData;
    }

    private void recordDecodedInputOrdinal(int ordinal) {
        this.inputData.add(AuthInputAction.from(ordinal));
        if (ordinal < Long.SIZE) {
            this.decodedInputBits0 |= (1L << ordinal);
        } else if (ordinal < Long.SIZE * 2) {
            this.decodedInputBits1 |= (1L << (ordinal - Long.SIZE));
        }
    }

    public boolean hasHumanInputAction() {
        if (this.inputBitsDecoded) {
            long bits1 = this.protocol >= ProtocolInfo.v1_26_70
                    ? HUMAN_INPUT_BITS_1 | SWAP_OFFHAND_BIT_1 : HUMAN_INPUT_BITS_1;
            return ((this.decodedInputBits0 & HUMAN_INPUT_BITS_0) | (this.decodedInputBits1 & bits1)) != 0L;
        }
        if (this.inputData == null || this.inputData.isEmpty()) {
            return false;
        }
        for (AuthInputAction action : this.inputData) {
            if (action != null && isHumanAuthInputAction(action, this.protocol)) {
                return true;
            }
        }
        return false;
    }

    public boolean hasControlInput() {
        if (this.hasHumanInputAction()) {
            return true;
        }
        if (this.motion != null && (Math.abs(this.motion.x) > INPUT_AXIS_EPSILON || Math.abs(this.motion.y) > INPUT_AXIS_EPSILON)) {
            return true;
        }
        if (this.analogMoveVector != null && (Math.abs(this.analogMoveVector.x) > INPUT_AXIS_EPSILON || Math.abs(this.analogMoveVector.y) > INPUT_AXIS_EPSILON)) {
            return true;
        }
        if (this.rawMoveVector != null && (Math.abs(this.rawMoveVector.x) > INPUT_AXIS_EPSILON || Math.abs(this.rawMoveVector.y) > INPUT_AXIS_EPSILON)) {
            return true;
        }
        return this.itemUseTransaction != null
                || this.itemStackRequest != null
                || (this.blockActionData != null && !this.blockActionData.isEmpty());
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
}
