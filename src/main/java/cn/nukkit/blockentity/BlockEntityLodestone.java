package cn.nukkit.blockentity;

import cn.nukkit.block.BlockID;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.network.positiontracking.PositionTrackingService;

/**
 * 磁石方块实体，保存追踪句柄并同步到位置追踪服务。
 * <p>
 * Lodestone block entity; persists its tracking handle and syncs it with the position tracking service.
 */
public class BlockEntityLodestone extends BlockEntity {

    public static final int INVALID_TRACKING_HANDLE = 0;

    private int trackingHandle;

    public BlockEntityLodestone(FullChunk chunk, CompoundTag nbt) {
        super(chunk, nbt);
    }

    @Override
    protected void initBlockEntity() {
        super.initBlockEntity();
        int handle = 0;
        if (this.namedTag.containsNumber("trackingHandle")) {
            handle = this.namedTag.getInt("trackingHandle");
        } else if (this.namedTag.containsNumber("trackingHandler")) {
            handle = this.namedTag.getInt("trackingHandler");
        }
        if (handle > 0) {
            this.trackingHandle = handle;
            Level level = this.getLevel();
            PositionTrackingService service = this.server == null ? null : this.server.getPositionTrackingService();
            if (service != null && level != null) {
                service.registerExisting(handle, level, this.getFloorX(), this.getFloorY(), this.getFloorZ());
            }
        }
    }

    @Override
    public void saveNBT() {
        super.saveNBT();
        if (this.trackingHandle > 0) {
            this.namedTag.putInt("trackingHandle", this.trackingHandle);
            this.namedTag.remove("trackingHandler");
        } else {
            this.namedTag.remove("trackingHandle");
            this.namedTag.remove("trackingHandler");
        }
    }

    public int getTrackingHandle() {
        return this.trackingHandle;
    }

    public int requestTrackingHandle() {
        Level level = this.getLevel();
        PositionTrackingService service = this.server == null ? null : this.server.getPositionTrackingService();
        if (service == null || level == null) {
            return INVALID_TRACKING_HANDLE;
        }
        if (this.trackingHandle > 0) {
            service.registerExisting(this.trackingHandle, level, this.getFloorX(), this.getFloorY(), this.getFloorZ());
            return this.trackingHandle;
        }
        int handle = service.addOrReusePosition(level, this.getFloorX(), this.getFloorY(), this.getFloorZ());
        this.trackingHandle = handle;
        this.namedTag.putInt("trackingHandle", handle);
        this.setDirty();
        return handle;
    }

    @Override
    public void onBreak() {
        this.invalidateTrackingHandle();
    }

    private void invalidateTrackingHandle() {
        if (this.trackingHandle > 0) {
            PositionTrackingService service = this.server == null ? null : this.server.getPositionTrackingService();
            if (service != null && this.getLevel() != null) {
                service.invalidate(this.getLevel(), this.trackingHandle);
            }
            this.trackingHandle = INVALID_TRACKING_HANDLE;
        }
        this.namedTag.remove("trackingHandle");
        this.namedTag.remove("trackingHandler");
    }

    @Override
    public boolean isBlockEntityValid() {
        boolean valid = this.getLevelBlock().getId() == BlockID.LODESTONE;
        if (!valid) {
            this.invalidateTrackingHandle();
        }
        return valid;
    }
}
