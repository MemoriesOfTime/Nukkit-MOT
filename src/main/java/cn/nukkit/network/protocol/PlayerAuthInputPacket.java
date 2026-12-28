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
    private Map<PlayerActionType, PlayerBlockActionData> blockActionData;
    @Getter(lombok.AccessLevel.NONE)
    @Setter(lombok.AccessLevel.NONE)
    @ToString.Exclude
    private boolean blockActionDataExplicitNull;
    @Getter(lombok.AccessLevel.NONE)
    @Setter(lombok.AccessLevel.NONE)
    private DecodedBlockActions decodedBlockActions;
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
        this.blockActionDataExplicitNull = false;
        if (this.blockActionData != null) {
            this.blockActionData.clear();
        }
        if (this.decodedBlockActions != null) {
            this.decodedBlockActions.clear();
        }
        this.pitch = this.getLFloat();
        this.yaw = this.getLFloat();
        this.position = this.getVector3f();
        this.motion = new Vector2(this.getLFloat(), this.getLFloat());
        this.headYaw = this.getLFloat();

        boolean v2168 = this.protocol >= ProtocolInfo.v1_26_40;
        boolean v2192 = this.protocol >= ProtocolInfo.v1_26_50_27;
        Set<AuthInputAction> flags = this.inputData instanceof EnumSet<?>
                ? this.inputData : EnumSet.noneOf(AuthInputAction.class);
        flags.clear();
        if (v2168) {
            if (!v2192) {
                this.getBoolean(); // v2168~v2169 外层 true，丢弃；v2192 起移除 / outer true, discarded; removed in v2192
            }
            int count = (int) this.getUnsignedVarInt();
            for (int i = 0; i < Math.min(count, 256); i++) {
                int ordinal = this.getVarInt();
                if (ordinal >= 0 && ordinal < AuthInputAction.size()) {
                    flags.add(AuthInputAction.from(ordinal));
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
                    flags.add(AuthInputAction.from(i + offset));
                }
            }
        }

        if (flags != this.inputData && !flags.equals(this.inputData)) {
            this.updatePluginInputData(flags);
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

    private void updatePluginInputData(Set<AuthInputAction> flags) {
        // Preserve the caller's set when writable. Some empty sets allow clear() but reject addAll().
        try {
            this.inputData.clear();
            this.inputData.addAll(flags);
        } catch (UnsupportedOperationException readOnly) {
            this.inputData = flags;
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
        if (this.decodedBlockActions != null && this.blockActionData != null) {
            this.decodedBlockActions.capture(this.blockActionData);
        }
    }

    /**
     * Returns a read-only snapshot of the decoded sequence for replay, or an empty list when a
     * legacy map edit requires fallback. Snapshot actions and positions are defensive copies;
     * packet listeners should use {@link #getBlockActionData()} or {@link #setBlockActionData(Map)}
     * to filter or replace actions.
     */
    public List<PlayerBlockActionData> getDecodedBlockActions() {
        if (this.decodedBlockActions == null || this.blockActionData == null) {
            return List.of();
        }
        return this.decodedBlockActions.replay(this.blockActionData);
    }

    private static PlayerBlockActionData copyBlockAction(PlayerBlockActionData action) {
        BlockVector3 pos = action.getPosition();
        return new PlayerBlockActionData(action.getAction(),
                pos == null ? null : new BlockVector3(pos.x, pos.y, pos.z), action.getFacing());
    }

    private DecodedBlockActions ensureDecodedBlockActions() {
        if (this.decodedBlockActions == null) {
            this.decodedBlockActions = new DecodedBlockActions();
        }
        return this.decodedBlockActions;
    }

    private Map<PlayerActionType, PlayerBlockActionData> ensureBlockActionData() {
        if (this.blockActionData == null && !this.blockActionDataExplicitNull) {
            this.blockActionData = new EnumMap<>(PlayerActionType.class);
        }
        return this.blockActionData;
    }

    @Override
    public DataPacket clone() {
        // Even a clone made before decode must share the original map and replay state.
        this.ensureBlockActionData();
        this.ensureDecodedBlockActions();
        return super.clone();
    }

    private void addDecodedBlockAction(PlayerBlockActionData action) {
        this.ensureDecodedBlockActions().add(action);
        this.ensureBlockActionData().put(action.getAction(), action);
    }

    public boolean hasBlockActionData() {
        // Subclasses may expose their own map through the getter.
        var actions = getClass() == PlayerAuthInputPacket.class ? this.blockActionData : getBlockActionData();
        return actions != null && !actions.isEmpty();
    }

    public Map<PlayerActionType, PlayerBlockActionData> getBlockActionData() {
        return this.ensureBlockActionData();
    }

    /**
     * 替换映射会清除已解码的动作序列。传入 null 只屏蔽当前帧的动作。
     * <p>
     * Replacing the map clears the decoded sequence. A null map suppresses actions for this frame only.
     */
    public void setBlockActionData(Map<PlayerActionType, PlayerBlockActionData> actions) {
        if (this.decodedBlockActions != null) {
            this.decodedBlockActions.clear();
        }
        this.blockActionData = actions;
        this.blockActionDataExplicitNull = actions == null;
    }

    /** The replay sequence and its comparison snapshot stay together across shallow packet clones. */
    @ToString
    private static final class DecodedBlockActions {
        private List<PlayerBlockActionData> actions;
        private Map<PlayerActionType, PlayerBlockActionData> snapshot;

        void clear() {
            if (this.actions != null) {
                this.actions.clear();
                this.snapshot.clear();
            }
        }

        void add(PlayerBlockActionData action) {
            if (this.actions == null) {
                this.actions = new ArrayList<>();
                this.snapshot = new EnumMap<>(PlayerActionType.class);
            }
            this.actions.add(action);
        }

        void capture(Map<PlayerActionType, PlayerBlockActionData> legacyActions) {
            // Packet listeners can mutate the map, its actions or their coordinates.
            if (this.actions != null && !this.actions.isEmpty()) {
                legacyActions.forEach((type, action) -> this.snapshot.put(type, copyBlockAction(action)));
            }
        }

        List<PlayerBlockActionData> replay(Map<PlayerActionType, PlayerBlockActionData> legacyActions) {
            if (this.actions == null || this.actions.isEmpty() || !legacyActions.equals(this.snapshot)) {
                return List.of();
            }
            return this.actions.stream().map(PlayerAuthInputPacket::copyBlockAction).toList();
        }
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

    @Override
    public boolean isLevelSyncPacket() {
        return true;
    }
}
