package cn.nukkit.math;

import org.jetbrains.annotations.ApiStatus;

import java.lang.ref.WeakReference;

/**
 * auth||: MagicDroidX
 * Nukkit Project
 */
public class SimpleAxisAlignedBB implements AxisAlignedBB {

    // A stamp has no back-reference to the index, chunk or entity.
    @ApiStatus.Internal
    public static final class HorizontalStamp {
        private final WeakReference<Thread> owner = new WeakReference<>(Thread.currentThread());
        private volatile boolean valid = true;

        public boolean valid() {
            return valid;
        }
    }

    private transient volatile HorizontalStamp horizontalStamp;

    @ApiStatus.Internal
    public final void watchHorizontalBounds(HorizontalStamp stamp) {
        HorizontalStamp previous = horizontalStamp;
        if (previous != null && previous != stamp) previous.valid = false;
        horizontalStamp = stamp;
    }

    private void changedHorizontalBounds(double before, double after) {
        HorizontalStamp current = horizontalStamp;
        // A foreign setter may have read 'before' prior to a rebuild on the
        // owner thread. Only the owner can prove that the mask still applies.
        if (current != null && current.valid && (Math.floor(before) != Math.floor(after)
                || !current.owner.refersTo(Thread.currentThread()))) {
            current.valid = false;
        }
    }

    private double minX;
    private double minY;
    private double minZ;
    private double maxX;
    private double maxY;
    private double maxZ;

    public SimpleAxisAlignedBB(Vector3 pos1, Vector3 pos2) {
        this.minX = Math.min(pos1.x, pos2.x);
        this.minY = Math.min(pos1.y, pos2.y);
        this.minZ = Math.min(pos1.z, pos2.z);
        this.maxX = Math.max(pos1.x, pos2.x);
        this.maxY = Math.max(pos1.y, pos2.y);
        this.maxZ = Math.max(pos1.z, pos2.z);
    }

    public SimpleAxisAlignedBB(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        this.minX = minX;
        this.minY = minY;
        this.minZ = minZ;
        this.maxX = maxX;
        this.maxY = maxY;
        this.maxZ = maxZ;
    }

    @Override
    public String toString() {
        return "AxisAlignedBB(" + this.getMinX() + ", " + this.getMinY() + ", " + this.getMinZ() + ", " + this.getMaxX() + ", " + this.getMaxY() + ", " + this.getMaxZ() + ")";
    }

    @Override
    public double getMinX() {
        return minX;
    }

    @Override
    public void setMinX(double minX) {
        double before = this.minX;
        this.minX = minX;
        changedHorizontalBounds(before, minX);
    }

    @Override
    public double getMinY() {
        return minY;
    }

    @Override
    public void setMinY(double minY) {
        this.minY = minY;
    }

    @Override
    public double getMinZ() {
        return minZ;
    }

    @Override
    public void setMinZ(double minZ) {
        double before = this.minZ;
        this.minZ = minZ;
        changedHorizontalBounds(before, minZ);
    }

    @Override
    public double getMaxX() {
        return maxX;
    }

    @Override
    public void setMaxX(double maxX) {
        double before = this.maxX;
        this.maxX = maxX;
        changedHorizontalBounds(before, maxX);
    }

    @Override
    public double getMaxY() {
        return maxY;
    }

    @Override
    public void setMaxY(double maxY) {
        this.maxY = maxY;
    }

    @Override
    public double getMaxZ() {
        return maxZ;
    }

    @Override
    public void setMaxZ(double maxZ) {
        double before = this.maxZ;
        this.maxZ = maxZ;
        changedHorizontalBounds(before, maxZ);
    }

    @Override
    public AxisAlignedBB clone() {
        return new SimpleAxisAlignedBB(minX, minY, minZ, maxX, maxY, maxZ);
    }
}
