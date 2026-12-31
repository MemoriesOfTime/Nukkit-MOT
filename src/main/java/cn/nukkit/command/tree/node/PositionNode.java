package cn.nukkit.command.tree.node;

import cn.nukkit.level.Location;
import cn.nukkit.level.Position;
import cn.nukkit.math.BVector3;
import cn.nukkit.math.Vector3;
import org.jetbrains.annotations.ApiStatus;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 坐标节点基类
 */
public abstract class PositionNode extends ParamNode<Position> {
    private final Pattern pattern;
    private final boolean centerHorizontalIntegers;
    protected final double[] coordinate = new double[3];
    protected final List<String> TMP = new ArrayList<>();
    private byte relative = 0b0000;
    protected byte index = 0;

    public PositionNode(Pattern pattern) {
        this(pattern, false);
    }

    protected PositionNode(Pattern pattern, boolean centerHorizontalIntegers) {
        this.pattern = pattern;
        this.centerHorizontalIntegers = centerHorizontalIntegers;
    }

    @Override
    public <E> E get() {
        return this.get(paramList.getParamTree().getSender().getPosition());
    }

    @SuppressWarnings("unchecked")
    public <E> E get(Position basePos) {
        if (this.value == null) return null;
        if (this.getRelative(0)) {
            this.value.setX(this.value.x + basePos.getX());
        }
        if (this.getRelative(1)) {
            this.value.setY(this.value.y + basePos.getY());
        }
        if (this.getRelative(2)) {
            this.value.setZ(this.value.z + basePos.getZ());
        }
        return (E) this.value;
    }

    @ApiStatus.Internal
    public int positionEnd(String arg) {
        var matcher = pattern.matcher(arg);
        int end = 0;
        for (int axis = index; axis < coordinate.length; axis++) {
            if (!matcher.region(end, arg.length()).lookingAt() || matcher.end() == end) return 0;
            end = matcher.end();
        }
        return end;
    }

    @Override
    public void fill(String arg) {
        TMP.clear();
        var matcher = pattern.matcher(arg);
        int end = 0;
        while (matcher.find()) {
            if (matcher.start() != end || index + TMP.size() >= coordinate.length) {
                error();
                return;
            }
            TMP.add(matcher.group());
            end = matcher.end();
        }
        if (end == 0 || end != arg.length()) {
            error();
            return;
        }
        try {
            applyComponents(paramList.getParamTree().getSender().getLocation());
        } catch (NumberFormatException e) {
            error();
        }
    }

    private void applyComponents(Location origin) {
        for (String component : TMP) {
            switch (component.charAt(0)) {
                case '~' -> {
                    setRelative(index);
                    coordinate[index] = component.length() == 1 ? 0 : Double.parseDouble(component.substring(1));
                }
                case '^' -> applyLocalCoordinate(origin, component);
                default -> coordinate[index] = parseAbsoluteCoordinate(component);
            }
            index++;
        }
        if (index == coordinate.length) {
            value = new Position(coordinate[0], coordinate[1], coordinate[2], origin.getLevel());
            index = 0;
        }
    }

    private void applyLocalCoordinate(Location origin, String component) {
        if (index == 0) {
            coordinate[0] = coordinate[1] = coordinate[2] = 0;
        }
        setRelative(index);
        if (component.length() == 1) return;

        var direction = BVector3.fromLocation(origin);
        if (index == 0) direction.rotateYaw(-90).setPitch(0);
        if (index == 1) direction.rotatePitch(-90);
        Vector3 offset = direction.setLength(Double.parseDouble(component.substring(1))).addToPos();
        coordinate[0] += offset.x;
        coordinate[1] += offset.y;
        coordinate[2] += offset.z;
    }

    private double parseAbsoluteCoordinate(String value) {
        double result = Double.parseDouble(value);
        // positioned 在水平轴上区分方块中心 3 和精确坐标 3.0。
        // On horizontal axes, positioned distinguishes a block center (3) from an exact coordinate (3.0).
        return centerHorizontalIntegers && index != 1 && !value.contains(".") ? result + 0.5 : result;
    }

    @Override
    public void reset() {
        super.reset();
        this.relative = 0b0000;
        this.index = 0;
    }

    public void setRelative(byte index) {
        switch (index) {
            case 0 -> this.relative |= 0b0001;
            case 1 -> this.relative |= 0b0010;
            case 2 -> this.relative |= 0b0100;
        }
    }

    public boolean getRelative(int index) {
        return switch (index) {
            case 0 -> (this.relative & 0b0001) == 1;
            case 1 -> (this.relative & 0b0010) == 2;
            case 2 -> (this.relative & 0b0100) == 4;
            default -> false;
        };
    }
}
