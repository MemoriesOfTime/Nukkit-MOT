package cn.nukkit.blockentity;

import cn.nukkit.Player;
import cn.nukkit.block.Block;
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
    private String[] textAtOpen;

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

        // Runtime entity IDs are reused after a restart, a saved one must not lock the sign
        this.setEditorEntityRuntimeId(null);

        super.initBlockEntity();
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

    private Player getActiveEditor() {
        long editorId = this.getEditorEntityRuntimeId();
        if (editorId <= 0L) {
            return null;
        }
        if (this.level.getEntity(editorId) instanceof Player editor && editor.isAlive()
                && editor.distanceSquared(this) <= MAX_EDITOR_DISTANCE * MAX_EDITOR_DISTANCE) {
            return editor;
        }
        this.setEditorEntityRuntimeId(null);
        return null;
    }

    @Override
    public boolean onUpdate() {
        // 玩家离开后可能不提交文本，不能等到下次交互才检查距离。
        return getActiveEditor() != null;
    }

    public boolean isEditedByOther(Player player) {
        Player editor = getActiveEditor();
        // 旧客户端逐字提交，无法判断编辑何时结束。
        return editor != null && editor != player && editor.protocol >= ProtocolInfo.v1_19_80;
    }

    /**
     * 仅未上蜡的告示牌允许编辑。旧客户端在放置时自行打开编辑界面。
     * <p>
     * Only unwaxed signs can be edited. Older clients open the editor themselves on placement.
     */
    public boolean openEditor(Player player, boolean front) {
        if (this.closed || this.isWaxed() || !player.isAlive() || isEditedByOther(player)) {
            return false;
        }

        this.setEditor(player.getId(), front);

        if (player.protocol >= ProtocolInfo.v1_19_80) {
            OpenSignPacket packet = new OpenSignPacket();
            packet.setPosition(this.asBlockVector3());
            packet.setFrontSide(front);
            if (!player.dataPacket(this.createSpawnPacket(player.protocol)) || !player.dataPacket(packet)) {
                this.setEditorEntityRuntimeId(null);
                this.spawnTo(player);
                return false;
            }
        }
        this.scheduleUpdate();
        return true;
    }

    @Override
    public boolean isBlockEntityValid() {
        int blockID = getBlock().getId();
        return blockID == Block.SIGN_POST || blockID == Block.WALL_SIGN;
    }

    /**
     * 只有当前编辑者可以提交告示牌文本。
     * <p>
     * Only the current editor can submit sign text.
     */
    public long getEditorEntityRuntimeId() {
        return this.namedTag.getLong(TAG_LOCKED_FOR_EDITING_BY);
    }

    public void setEditorEntityRuntimeId(Long editorEntityRuntimeId) {
        // 旧插件只指定编辑者，始终编辑正面。
        setEditor(editorEntityRuntimeId == null ? -1L : editorEntityRuntimeId, true);
    }

    private void setEditor(long editorId, boolean front) {
        this.namedTag.putLong(TAG_LOCKED_FOR_EDITING_BY, editorId);
        this.editingFront = front;
        this.textAtOpen = editorId > 0 ? getText(front).clone() : null;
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
        return this.getText(true);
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
        boolean current = getActiveEditor() == player;
        boolean modern = player.protocol >= ProtocolInfo.v1_19_80;
        boolean front = !modern || this.editingFront;
        String[] original = this.textAtOpen;
        SignChangeEvent event;
        try {
            String[] lines = readLines(nbt, player.protocol, front);
            if (lines == null) {
                return false;
            }

            // 关闭界面时客户端也会回传旧文本，不能覆盖插件对同一面的刷新。
            if (current && modern && !Arrays.equals(original, getText(front))) {
                return false;
            }
            if (player.getRemoveFormat()) {
                cleanChangedLines(lines, getText(front));
            }

            boolean editable = current && !this.isWaxed();
            event = new SignChangeEvent(this.getBlock(), player, lines, front);
            if (!editable) {
                event.setCancelled();
            }
            this.server.getPluginManager().callEvent(event);
            if (!editable || event.isCancelled() || this.closed || this.isWaxed()) {
                return false;
            }
            if (original != this.textAtOpen || (modern && !Arrays.equals(original, getText(front)))) {
                return false;
            }
        } finally {
            // 监听器需要读取编辑者，也可能已开启另一次编辑。旧客户端逐字提交，不能在此解锁。
            if (current && modern && original == this.textAtOpen) {
                this.setEditorEntityRuntimeId(null);
            }
        }
        return front ? this.setText(event.getLines()) : this.setText(false, event.getLines());
    }

    private static String[] readLines(CompoundTag nbt, int protocol, boolean front) {
        String id = nbt.getString("id");
        if (!id.equals(BlockEntity.SIGN) && !id.equals(BlockEntity.HANGING_SIGN)) {
            return null;
        }
        String[] lines = new String[4];
        Arrays.fill(lines, "");
        String[] splitLines;
        if (protocol >= ProtocolInfo.v1_19_80) {
            String side = front ? TAG_FRONT_TEXT : TAG_BACK_TEXT;
            if (!nbt.containsCompound(side) || !nbt.getCompound(side).containsString(TAG_TEXT_BLOB)) {
                return null;
            }
            splitLines = nbt.getCompound(side).getString(TAG_TEXT_BLOB).split("\n", 4);
        } else if (protocol < ProtocolInfo.v1_2_0) {
            splitLines = readLegacyLines(nbt);
        } else {
            splitLines = nbt.getString(TAG_TEXT_BLOB).split("\n", 4);
        }
        System.arraycopy(splitLines, 0, lines, 0, Math.min(splitLines.length, 4));
        sanitizeText(lines);
        return lines;
    }

    private static void cleanChangedLines(String[] lines, String[] previous) {
        for (int i = 0; i < lines.length; i++) {
            if (!lines[i].equals(previous[i])) {
                lines[i] = TextFormat.clean(lines[i]);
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
