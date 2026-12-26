package cn.nukkit.blockentity;

import cn.nukkit.Player;
import cn.nukkit.block.Block;
import cn.nukkit.entity.Entity;
import cn.nukkit.event.block.SignChangeEvent;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.network.protocol.OpenSignPacket;
import cn.nukkit.network.protocol.ProtocolInfo;
import cn.nukkit.utils.BlockColor;
import cn.nukkit.utils.DyeColor;
import cn.nukkit.utils.TextFormat;

import java.util.Arrays;

/**
 * @author MagicDroidX
 * Nukkit Project
 */
public class BlockEntitySign extends BlockEntitySpawnable {

    public static final String TAG_TEXT_BLOB = "Text";
    public static final String TAG_TEXT_LINE = "Text%d";
    public static final String TAG_TEXT_COLOR = "SignTextColor";
    public static final String TAG_GLOWING_TEXT = "IgnoreLighting";
    public static final String TAG_PERSIST_FORMATTING = "PersistFormatting";
    public static final String TAG_LEGACY_BUG_RESOLVE = "TextIgnoreLegacyBugResolved";
    public static final String TAG_FRONT_TEXT = "FrontText";
    public static final String TAG_BACK_TEXT = "BackText";
    public static final String TAG_WAXED = "IsWaxed";
    public static final String TAG_LOCKED_FOR_EDITING_BY = "LockedForEditingBy";

    public static final int MAX_EDITOR_DISTANCE = 13;

    private String[] frontText;
    private String[] backText;
    /** Which side is currently being edited (only meaningful for >=1.19.80). */
    private boolean editingFront = true;

    public BlockEntitySign(FullChunk chunk, CompoundTag nbt) {
        super(chunk, nbt);
    }

    @Override
    protected void initBlockEntity() {
        this.frontText = new String[4];
        this.backText = new String[4];

        if (namedTag.containsCompound(TAG_FRONT_TEXT)) {
            String[] lines = this.namedTag.getCompound(TAG_FRONT_TEXT).getString(TAG_TEXT_BLOB).split("\n", 4);

            for (int i = 0; i < this.frontText.length; i++) {
                if (i < lines.length)
                    this.frontText[i] = lines[i];
                else
                    this.frontText[i] = "";
            }
        } else {
            Arrays.fill(this.frontText, "");
            this.namedTag.putCompound(new CompoundTag(TAG_FRONT_TEXT).putString(TAG_TEXT_BLOB, String.join("\n", new String[]{""})));
        }

        if (namedTag.containsCompound(TAG_BACK_TEXT)) {
            String[] lines = this.namedTag.getCompound(TAG_BACK_TEXT).getString(TAG_TEXT_BLOB).split("\n", 4);

            for (int i = 0; i < this.backText.length; i++) {
                if (i < lines.length)
                    this.backText[i] = lines[i];
                else
                    this.backText[i] = "";
            }
        } else {
            Arrays.fill(this.backText, "");
            this.namedTag.putCompound(new CompoundTag(TAG_BACK_TEXT).putString(TAG_TEXT_BLOB, String.join("\n", new String[]{""})));
        }

        // Check old text to sanitize
        if (this.frontText != null) {
            sanitizeText(this.frontText);
        }
        if (this.backText != null) {
            sanitizeText(this.backText);
        }

        if (!this.namedTag.getCompound(TAG_FRONT_TEXT).containsInt(TAG_TEXT_COLOR)) {
            this.setColor(true, DyeColor.BLACK.getSignColor());
        }
        if (!this.namedTag.getCompound(TAG_BACK_TEXT).containsInt(TAG_TEXT_COLOR)) {
            this.setColor(false, DyeColor.BLACK.getSignColor());
        }
        if (!this.namedTag.getCompound(TAG_FRONT_TEXT).containsByte(TAG_GLOWING_TEXT)) {
            this.setGlowing(true, false);
        }
        if (!this.namedTag.getCompound(TAG_BACK_TEXT).containsByte(TAG_GLOWING_TEXT)) {
            this.setGlowing(false, false);
        }

        this.updateLegacyCompoundTag();

        super.initBlockEntity();
        // 区块加载或服务端重启后实体运行时 ID 会重排，必须清空持久化锁避免永久锁定告示牌
        this.setEditorEntityRuntimeId(null);
    }

    private void updateLegacyCompoundTag() {
        if (this.namedTag.contains(TAG_TEXT_BLOB)) {
            String[] lines = namedTag.getString(TAG_TEXT_BLOB).split("\n", 4);
            for (int i = 0; i < frontText.length; i++) {
                if (i < lines.length)
                    frontText[i] = lines[i];
                else
                    frontText[i] = "";
            }
            this.namedTag.getCompound(TAG_FRONT_TEXT).putString(TAG_TEXT_BLOB, String.join("\n", frontText));
            this.namedTag.remove(TAG_TEXT_BLOB);
        } else {
            int count = 0;
            for (int i = 1; i <= 4; i++) {
                String key = TAG_TEXT_BLOB + i;
                if (namedTag.contains(key)) {
                    String line = namedTag.getString(key);
                    this.frontText[i - 1] = line;
                    this.namedTag.remove(key);
                    count++;
                }
            }
            if (count > 0) {
                this.namedTag.getCompound(TAG_FRONT_TEXT).putString(TAG_TEXT_BLOB, String.join("\n", frontText));
            }
        }
        if (this.namedTag.contains(TAG_GLOWING_TEXT)) {
            this.setGlowing(true, this.namedTag.getBoolean(TAG_GLOWING_TEXT));
            this.namedTag.remove(TAG_GLOWING_TEXT);
        }
        if (this.namedTag.contains(TAG_TEXT_COLOR)) {
            this.setColor(true, new BlockColor(this.namedTag.getInt(TAG_TEXT_COLOR), true));
            this.namedTag.remove(TAG_TEXT_COLOR);
        }
    }

    @Override
    public void saveNBT() {
        super.saveNBT();
        this.namedTag.remove("Creator");
        this.namedTag.putBoolean(TAG_LEGACY_BUG_RESOLVE, true)
                .putBoolean(TAG_WAXED, isWaxed())
                .putLong(TAG_LOCKED_FOR_EDITING_BY, getEditorEntityRuntimeId());
    }

    public boolean isWaxed() {
        return this.namedTag.getBoolean(TAG_WAXED);
    }

    public void setWaxed(boolean waxed) {
        this.namedTag.putBoolean(TAG_WAXED, waxed);
        this.setDirty();
    }

    /**
     * 该告示牌当前是否正被其他玩家编辑。
     * 仅统计 1.19.80+ 客户端且距离在 {@link #MAX_EDITOR_DISTANCE} 格内的编辑者：
     * 1.19.80 以下客户端因逐字发包限制在提交时不释放编辑锁，不参与互斥拦截，防止旧端玩家永久锁死告示牌。
     */
    public boolean isEditedByOther(Player player) {
        long editorId = this.getEditorEntityRuntimeId();
        if (editorId <= 0L || (player != null && editorId == player.getId())) {
            return false;
        }
        Entity editor = this.level.getEntity(editorId);
        if (!(editor instanceof Player editorPlayer)) {
            return false;
        }
        return editorPlayer.protocol >= ProtocolInfo.v1_19_80
                && editorPlayer.distanceSquared(this) <= MAX_EDITOR_DISTANCE * MAX_EDITOR_DISTANCE;
    }

    /**
     * 为玩家锁定告示牌并同步实体 NBT；若为 &gt;=1.19.80 客户端，下发 OpenSignPacket 打开编辑界面。
     */
    public void openEditor(Player player, boolean front) {
        boolean resolvedFront = player.protocol < ProtocolInfo.v1_19_80 || front;
        this.setEditorEntityRuntimeId(player.getId());
        this.setEditingFront(resolvedFront);
        this.spawnTo(player);

        if (player.protocol >= ProtocolInfo.v1_19_80) {
            OpenSignPacket packet = new OpenSignPacket();
            packet.setPosition(this.asBlockVector3());
            packet.setFrontSide(resolvedFront);
            player.dataPacket(packet);
        }
    }

    public boolean isEditingFront() {
        return editingFront;
    }

    public void setEditingFront(boolean editingFront) {
        this.editingFront = editingFront;
    }

    @Override
    public boolean isBlockEntityValid() {
        int blockID = getBlock().getId();
        return blockID == Block.SIGN_POST || blockID == Block.WALL_SIGN;
    }

    /**
     * 设置编辑此告示牌的玩家的运行时实体 ID。只有此玩家才能编辑告示牌。这用于防止多个玩家同时编辑同一告示牌，并防止玩家编辑他们未放置的告示牌。
     * <p>
     * Sets the runtime entity ID of the player editing this sign. Only this player will be able to edit the sign.
     * This is used to prevent multiple players from editing the same sign at the same time, and to prevent players
     * from editing signs they didn't place.
     */
    public long getEditorEntityRuntimeId() {
        return this.namedTag.getLong(TAG_LOCKED_FOR_EDITING_BY);
    }

    public void setEditorEntityRuntimeId(Long editorEntityRuntimeId) {
        this.namedTag.putLong(TAG_LOCKED_FOR_EDITING_BY, editorEntityRuntimeId == null ? -1L : editorEntityRuntimeId);
    }

    public boolean setText(String... lines) {
        return setText(true, lines);
    }

    public boolean setText(boolean front, String... lines) {
        String[] target = front ? frontText : backText;
        for (int i = 0; i < 4; i++) {
            target[i] = i < lines.length && lines[i] != null ? lines[i] : "";
        }

        this.namedTag.getCompound(front ? TAG_FRONT_TEXT : TAG_BACK_TEXT).putString(TAG_TEXT_BLOB, String.join("\n", target));
        this.spawnToAll();

        if (this.chunk != null) {
            setDirty();
        }

        return true;
    }

    public String[] getText() {
        return frontText;
    }

    public String[] getText(boolean front) {
        return front ? frontText : backText;
    }

    public BlockColor getColor() {
        return getColor(true);
    }

    public BlockColor getColor(boolean front) {
        if (front) {
            return new BlockColor(this.namedTag.getCompound(TAG_FRONT_TEXT).getInt(TAG_TEXT_COLOR), true);
        } else {
            return new BlockColor(this.namedTag.getCompound(TAG_BACK_TEXT).getInt(TAG_TEXT_COLOR), true);
        }
    }

    public void setColor(BlockColor color) {
        this.setColor(true, color);
    }

    public void setColor(boolean front, BlockColor color) {
        if (front) {
            this.namedTag.getCompound(TAG_FRONT_TEXT).putInt(TAG_TEXT_COLOR, color.getARGB());
        } else {
            this.namedTag.getCompound(TAG_BACK_TEXT).putInt(TAG_TEXT_COLOR, color.getARGB());
        }
    }

    public boolean isGlowing() {
        return this.isGlowing(true);
    }

    public boolean isGlowing(boolean front) {
        if (front) {
            return this.namedTag.getCompound(TAG_FRONT_TEXT).getBoolean(TAG_GLOWING_TEXT);
        } else {
            return this.namedTag.getCompound(TAG_BACK_TEXT).getBoolean(TAG_GLOWING_TEXT);
        }
    }

    public void setGlowing(boolean glowing) {
        this.setGlowing(true, glowing);
    }

    public void setGlowing(boolean front, boolean glowing) {
        if (front) {
            this.namedTag.getCompound(TAG_FRONT_TEXT).putBoolean(TAG_GLOWING_TEXT, glowing);
        } else {
            this.namedTag.getCompound(TAG_BACK_TEXT).putBoolean(TAG_GLOWING_TEXT, glowing);
        }
    }

    @Override
    public boolean updateCompoundTag(CompoundTag nbt, Player player) {
        String id = nbt.getString("id");
        if (!id.equals(BlockEntity.SIGN) && !id.equals(BlockEntity.HANGING_SIGN)) {
            return false;
        }
        boolean isCurrentEditor = this.getEditorEntityRuntimeId() == player.getId();
        try {
            if (this.isWaxed()) {
                return false;
            }
            final boolean front = player.protocol < ProtocolInfo.v1_19_80 || this.editingFront;
            String[] lines = new String[4];
            Arrays.fill(lines, "");
            String[] splitLines;
            if (player.protocol >= ProtocolInfo.v1_19_80) { //1.19.80 =+ 开始支持双面文本，按正在编辑的一面读取
                splitLines = nbt.getCompound(front ? TAG_FRONT_TEXT : TAG_BACK_TEXT).getString(TAG_TEXT_BLOB).split("\n", 4);
            } else if (player.protocol < ProtocolInfo.v1_2_0) {
                splitLines = readLegacyLines(nbt);
            } else {
                splitLines = nbt.getString(TAG_TEXT_BLOB).split("\n", 4);
            }
            System.arraycopy(splitLines, 0, lines, 0, Math.min(splitLines.length, 4));

            sanitizeText(lines);

            SignChangeEvent signChangeEvent = new SignChangeEvent(this.getBlock(), player, lines, front);

            if (!isCurrentEditor) {
                signChangeEvent.setCancelled();
            }

            if (player.getRemoveFormat()) {
                for (int i = 0; i < lines.length; i++) {
                    lines[i] = TextFormat.clean(lines[i]);
                }
            }

            this.server.getPluginManager().callEvent(signChangeEvent);

            if (!signChangeEvent.isCancelled()) {
                this.setText(front, signChangeEvent.getLines());
                return true;
            }

            return false;
        } finally {
            // 低版本任何改动都会触发 updateCompoundTag，所以仅 >=1.19.80 提交或退出编辑后才清除编辑者
            if (isCurrentEditor && player.protocol >= ProtocolInfo.v1_19_80) {
                this.setEditorEntityRuntimeId(null);
                this.editingFront = true;
            }
        }
    }

    @Override
    public CompoundTag getSpawnCompound() {
        return this.getSpawnCompound(ProtocolInfo.CURRENT_PROTOCOL);
    }

    @Override
    public CompoundTag getSpawnCompound(int protocol) {
        CompoundTag tag = new CompoundTag()
                .putString("id", BlockEntity.SIGN).putInt("x", (int) this.x)
                .putInt("y", (int) this.y)
                .putInt("z", (int) this.z);

        if (protocol < ProtocolInfo.v1_2_0) {
            for (int i = 0; i < frontText.length; i++) {
                tag.putString(TAG_TEXT_BLOB + (i + 1), frontText[i]);
            }
            return tag;
        }

        tag.putBoolean(TAG_WAXED, isWaxed())
                .putLong(TAG_LOCKED_FOR_EDITING_BY, getEditorEntityRuntimeId());

        if (protocol >= ProtocolInfo.v1_19_80) {
            tag.putCompound(new CompoundTag(TAG_FRONT_TEXT)
                    .putString(TAG_TEXT_BLOB, this.namedTag.getCompound(TAG_FRONT_TEXT).getString(TAG_TEXT_BLOB))
                    .putInt(TAG_TEXT_COLOR, this.getColor(true).getARGB())
                    .putBoolean(TAG_GLOWING_TEXT, this.isGlowing(true))
                    .putBoolean(TAG_PERSIST_FORMATTING, true)
            ).putCompound(new CompoundTag(TAG_BACK_TEXT)
                    .putString(TAG_TEXT_BLOB, this.namedTag.getCompound(TAG_BACK_TEXT).getString(TAG_TEXT_BLOB))
                    .putInt(TAG_TEXT_COLOR, this.getColor(false).getARGB())
                    .putBoolean(TAG_GLOWING_TEXT, this.isGlowing(false))
                    .putBoolean(TAG_PERSIST_FORMATTING, true)
            );
        } else {
            tag.putString(TAG_TEXT_BLOB, this.namedTag.getCompound(TAG_FRONT_TEXT).getString(TAG_TEXT_BLOB))
                    .putInt(TAG_TEXT_COLOR, this.getColor().getARGB())
                    .putBoolean(TAG_GLOWING_TEXT, this.isGlowing())
                    .putBoolean(TAG_LEGACY_BUG_RESOLVE, true);
        }

        return tag;
    }

    private static String[] readLegacyLines(CompoundTag nbt) {
        String[] lines = new String[4];
        for (int i = 0; i < lines.length; i++) {
            lines[i] = nbt.getString(TAG_TEXT_BLOB + (i + 1));
        }
        return lines;
    }

    private static void sanitizeText(String[] lines) {
        for (int i = 0; i < lines.length; i++) {
            // Don't allow excessive text per line
            if (lines[i] != null) {
                lines[i] = lines[i].substring(0, Math.min(200, lines[i].length()));
            }
        }
    }
}
