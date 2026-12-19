package cn.nukkit.blockentity;

import cn.nukkit.block.BlockJigsaw;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.nbt.tag.CompoundTag;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * 拼图方块的方块实体：保存拼图结构生成所需的名称、目标、关节类型与优先级。
 * <p>
 * Jigsaw block entity: persists the name/target/joint/priority fields structure generation needs,
 * following the Bedrock {@code JigsawBlock} tile layout.
 */
public class BlockEntityJigsaw extends BlockEntity {

    // 登记员需以该名称注册方块实体；JigsawBlock 是 BDS 的 tile id，客户端读的就是这个字符串。
    // Register the block entity under this name; JigsawBlock is the BDS tile id the client reads.
    public static final String TYPE = "JigsawBlock";

    public static final String TAG_NAME = "name";
    public static final String TAG_TARGET = "target";
    public static final String TAG_TARGET_POOL = "target_pool";
    public static final String TAG_FINAL_STATE = "final_state";
    public static final String TAG_JOINT = "joint";
    public static final String TAG_SELECTION_PRIORITY = "selection_priority";
    public static final String TAG_PLACEMENT_PRIORITY = "placement_priority";

    public static final String JOINT_ALIGNED = "aligned";
    public static final String JOINT_ROLLABLE = "rollable";

    private static final String DEFAULT_NAME = "minecraft:empty";
    private static final String DEFAULT_FINAL_STATE = "minecraft:air";

    private String jigsawName;
    private String target;
    private String targetPool;
    private String finalState;
    private String joint;
    private int selectionPriority;
    private int placementPriority;

    public BlockEntityJigsaw(FullChunk chunk, CompoundTag nbt) {
        super(chunk, nbt);
    }

    @Override
    protected void initBlockEntity() {
        // 构造期 initBlockEntity 早于子类字段初始化，默认值必须在这里赋。
        // initBlockEntity runs before subclass field initializers, so the defaults belong here.
        this.jigsawName = DEFAULT_NAME;
        this.target = DEFAULT_NAME;
        this.targetPool = DEFAULT_NAME;
        this.finalState = DEFAULT_FINAL_STATE;
        this.joint = JOINT_ROLLABLE;
        this.selectionPriority = 0;
        this.placementPriority = 0;

        CompoundTag nbt = this.namedTag;
        if (nbt.containsString(TAG_NAME)) {
            this.jigsawName = nbt.getString(TAG_NAME);
        }
        if (nbt.containsString(TAG_TARGET)) {
            this.target = nbt.getString(TAG_TARGET);
        }
        if (nbt.containsString(TAG_TARGET_POOL)) {
            this.targetPool = nbt.getString(TAG_TARGET_POOL);
        }
        if (nbt.containsString(TAG_FINAL_STATE)) {
            this.finalState = nbt.getString(TAG_FINAL_STATE);
        }
        if (nbt.containsString(TAG_JOINT)) {
            this.joint = normalizeJoint(nbt.getString(TAG_JOINT));
        }
        if (nbt.containsInt(TAG_SELECTION_PRIORITY)) {
            this.selectionPriority = nbt.getInt(TAG_SELECTION_PRIORITY);
        }
        if (nbt.containsInt(TAG_PLACEMENT_PRIORITY)) {
            this.placementPriority = nbt.getInt(TAG_PLACEMENT_PRIORITY);
        }

        super.initBlockEntity();
    }

    @Override
    public void saveNBT() {
        super.saveNBT();
        this.namedTag.putString(TAG_NAME, this.jigsawName);
        this.namedTag.putString(TAG_TARGET, this.target);
        this.namedTag.putString(TAG_TARGET_POOL, this.targetPool);
        this.namedTag.putString(TAG_FINAL_STATE, this.finalState);
        this.namedTag.putString(TAG_JOINT, this.joint);
        this.namedTag.putInt(TAG_SELECTION_PRIORITY, this.selectionPriority);
        this.namedTag.putInt(TAG_PLACEMENT_PRIORITY, this.placementPriority);
    }

    @Override
    public boolean isBlockEntityValid() {
        return this.getLevelBlock() instanceof BlockJigsaw;
    }

    @NotNull
    public String getJigsawName() {
        return this.jigsawName;
    }

    public void setJigsawName(@Nullable String jigsawName) {
        this.jigsawName = jigsawName == null ? DEFAULT_NAME : jigsawName;
        this.setDirty();
    }

    @NotNull
    public String getTarget() {
        return this.target;
    }

    public void setTarget(@Nullable String target) {
        this.target = target == null ? DEFAULT_NAME : target;
        this.setDirty();
    }

    @NotNull
    public String getTargetPool() {
        return this.targetPool;
    }

    public void setTargetPool(@Nullable String targetPool) {
        this.targetPool = targetPool == null ? DEFAULT_NAME : targetPool;
        this.setDirty();
    }

    @NotNull
    public String getFinalState() {
        return this.finalState;
    }

    public void setFinalState(@Nullable String finalState) {
        this.finalState = finalState == null ? DEFAULT_FINAL_STATE : finalState;
        this.setDirty();
    }

    @NotNull
    public String getJoint() {
        return this.joint;
    }

    public void setJoint(@Nullable String joint) {
        this.joint = normalizeJoint(joint);
        this.setDirty();
    }

    public int getSelectionPriority() {
        return this.selectionPriority;
    }

    public void setSelectionPriority(int selectionPriority) {
        this.selectionPriority = selectionPriority;
        this.setDirty();
    }

    public int getPlacementPriority() {
        return this.placementPriority;
    }

    public void setPlacementPriority(int placementPriority) {
        this.placementPriority = placementPriority;
        this.setDirty();
    }

    // 原版只有 rollable/aligned 两种关节，其它值一律回落到 rollable，避免写坏客户端读的字符串。
    // Vanilla only knows rollable/aligned; fall back to rollable so a bad string never reaches the client.
    @NotNull
    private static String normalizeJoint(@Nullable String joint) {
        return JOINT_ALIGNED.equals(joint) ? JOINT_ALIGNED : JOINT_ROLLABLE;
    }
}
