package cn.nukkit.math;

import org.jetbrains.annotations.ApiStatus;

/**
 * auth||: MagicDroidX
 * Nukkit Project
 */
public class SimpleAxisAlignedBB implements AxisAlignedBB {

    // A stamp has no back-reference to the index, chunk or entity.
    @ApiStatus.Internal
    public static final class HorizontalStamp {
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

    private void changedHorizontalBounds() {
        HorizontalStamp current = horizontalStamp;
        if (current != null && current.valid) current.valid = false;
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
        this.minX = minX;
        changedHorizontalBounds();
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
        this.minZ = minZ;
        changedHorizontalBounds();
    }

    @Override
    public double getMaxX() {
        return maxX;
    }

    @Override
    public void setMaxX(double maxX) {
        this.maxX = maxX;
        changedHorizontalBounds();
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
        this.maxZ = maxZ;
        changedHorizontalBounds();
    }

    @Override
    public AxisAlignedBB clone() {
        return new SimpleAxisAlignedBB(minX, minY, minZ, maxX, maxY, maxZ);
    }
}
