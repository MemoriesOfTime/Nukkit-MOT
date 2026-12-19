package cn.nukkit.entity.mob.enderdragon;

import cn.nukkit.entity.mob.EntityEnderDragon;
import cn.nukkit.math.NukkitMath;
import cn.nukkit.math.Vector3;
import cn.nukkit.utils.Utils;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;

/**
 * 末影龙的航线规划、转向与速度计算。
 * <p>
 * Ender Dragon route planning, steering and velocity calculations.
 */
public final class DragonFlight {

    // 每一位表示可直达的节点，按外、中、内三环排列。
    private static final int[] NEIGHBORS = {
            6146, 8197, 8202, 16404, 32808, 32848, 65696, 131392, 131712, 263424, 526848, 525313,
            1581057, 3166214, 2138120, 6373424, 4358208, 12910976, 9044480, 9706496,
            15216640, 13688832, 11763712, 8257536
    };

    private static final double[][] FLIGHT_NODES = createFlightNodes();

    private Vector3[] nodes;
    private boolean clockwise;
    private double yawVelocity;

    public Deque<Vector3> patrol(EntityEnderDragon dragon, int crystals) {
        int start = crystals == 0 ? 12 : 0;
        int size = crystals == 0 ? 8 : 12;
        int node = closestNode(dragon, start, start + size);
        if (Utils.rand(1, 8) == 1) {
            this.clockwise = !this.clockwise;
            node += 6;
        }
        int goal = start + Math.floorMod(node - start + (this.clockwise ? 1 : -1), size);
        return this.routeTo(dragon, goal, crystals);
    }

    public Deque<Vector3> approach(EntityEnderDragon dragon, Vector3 target, int crystals) {
        Vector3 away = target == null ? new Vector3(1, 0, 0) : new Vector3(-target.x, 0, -target.z).normalize();
        return this.routeTo(dragon, closestNode(away.multiply(20), 20, 24), crystals);
    }

    private Deque<Vector3> routeTo(EntityEnderDragon dragon, int goal, int crystals) {
        if (this.nodes == null) {
            this.nodes = new Vector3[FLIGHT_NODES.length];
            for (int i = 0; i < this.nodes.length; i++) {
                int x = (int) Math.floor(FLIGHT_NODES[i][0]);
                int z = (int) Math.floor(FLIGHT_NODES[i][1]);
                int offset = i >= 12 && i < 20 ? 16 : 6;
                this.nodes[i] = new Vector3(x, Math.max(73, dragon.level.getHighestBlockAt(x, z) + offset), z);
            }
        }
        int first = crystals > 0 ? 0 : 12;
        int start = closestNode(dragon, first, this.nodes.length);
        int[] previous = this.findPath(start, goal, first);
        Deque<Vector3> path = new ArrayDeque<>();
        path.add(this.nodes[goal]);
        for (int i = previous[goal]; i >= 0 && i != start; i = previous[i]) {
            path.addFirst(this.nodes[i]);
        }
        return path;
    }

    private static double[][] createFlightNodes() {
        double[][] nodes = new double[24][2];
        for (int i = 0; i < 12; i++) {
            double angle = Math.PI * 2 * i / 12;
            nodes[i][0] = Math.cos(angle) * 60;
            nodes[i][1] = Math.sin(angle) * 60;
        }
        for (int i = 0; i < 8; i++) {
            double angle = Math.PI * 2 * i / 8;
            nodes[12 + i][0] = Math.cos(angle) * 40;
            nodes[12 + i][1] = Math.sin(angle) * 40;
        }
        for (int i = 0; i < 4; i++) {
            double angle = Math.PI * 2 * i / 4;
            nodes[20 + i][0] = Math.cos(angle) * 20;
            nodes[20 + i][1] = Math.sin(angle) * 20;
        }
        return nodes;
    }

    private static int closestNode(Vector3 point, int start, int end) {
        int best = start;
        double distance = Double.MAX_VALUE;
        for (int i = start; i < end; i++) {
            double candidate = Math.hypot(point.x - FLIGHT_NODES[i][0], point.z - FLIGHT_NODES[i][1]);
            if (candidate < distance) {
                best = i;
                distance = candidate;
            }
        }
        return best;
    }

    private int[] findPath(int start, int goal, int first) {
        double[] costs = new double[nodes.length];
        Arrays.fill(costs, Double.POSITIVE_INFINITY);
        costs[start] = 0;
        int[] previous = new int[nodes.length];
        Arrays.fill(previous, -1);
        boolean[] visited = new boolean[nodes.length];
        while (true) {
            int current = -1;
            double best = Double.POSITIVE_INFINITY;
            for (int i = first; i < nodes.length; i++) {
                if (visited[i] || !Double.isFinite(costs[i])) {
                    continue;
                }
                double score = costs[i] + nodes[i].distance(nodes[goal]);
                if (score < best) {
                    best = score;
                    current = i;
                }
            }
            if (current == -1 || current == goal) {
                return previous;
            }
            visited[current] = true;
            for (int i = first; i < nodes.length; i++) {
                if (visited[i] || (NEIGHBORS[current] & (1 << i)) == 0) {
                    continue;
                }
                double cost = costs[current] + nodes[current].distance(nodes[i]);
                if (cost < costs[i]) {
                    costs[i] = cost;
                    previous[i] = current;
                }
            }
        }
    }

    public record Step(double yaw, Vector3 motion) {
    }

    public Step steer(EntityEnderDragon dragon, Vector3 target) {
        Vector3 delta = target.subtract(dragon);
        double targetYaw = dragon.yaw;
        if (Math.abs(delta.x) < 1.0E-5 && Math.abs(delta.z) < 1.0E-5) {
            this.yawVelocity = 0;
        } else {
            targetYaw = -Math.toDegrees(Math.atan2(delta.x, delta.z));
        }
        double turn = wrapDegrees(targetYaw - dragon.yaw);
        // 直线降落前先转向，降落时每刻最多转 25° (50 × 0.1 / (1 - 0.8))。
        // Turn before gliding straight in. Landing turns are capped at 25° per tick (50 × 0.1 / (1 - 0.8)).
        if (dragon.getPhase() == DragonPhase.LANDING && delta.lengthSquared() < 225 && Math.abs(turn) <= 25) {
            this.yawVelocity = 0;
            return new Step(targetYaw, delta.normalize().multiply(0.6));
        }
        double yaw = this.updateYaw(dragon, turn);
        return new Step(yaw, updateMotion(dragon, yaw, delta));
    }

    private double updateYaw(EntityEnderDragon dragon, double turn) {
        double speed = Math.hypot(dragon.motionX, dragon.motionZ) + 1;
        double turnSpeed = dragon.getPhase() == DragonPhase.LANDING
                ? Math.min(speed, 40) / speed : 0.7 / Math.min(speed, 40) / speed;
        double difference = NukkitMath.clamp(turn, -50.0, 50.0);
        this.yawVelocity = this.yawVelocity * 0.8 + difference * turnSpeed;
        return wrapDegrees(dragon.yaw + this.yawVelocity * 0.1);
    }

    private static Vector3 updateMotion(EntityEnderDragon dragon, double yaw, Vector3 delta) {
        Vector3 motion = dragon.getMotion();
        float flySpeed = dragon.getPhase().getFlySpeed();
        double horizontalDistance = Math.sqrt(delta.x * delta.x + delta.z * delta.z);
        double targetY = horizontalDistance > 0 ? NukkitMath.clamp(delta.y / horizontalDistance, -flySpeed, flySpeed) : 0;
        motion.y += targetY * 0.1;

        Vector3 aim = delta.normalize();
        Vector3 forward = new Vector3(-Math.sin(Math.toRadians(yaw)), 0, Math.cos(Math.toRadians(yaw)));
        Vector3 direction = forward.add(0, motion.y, 0).normalize();
        double dot = Math.max((direction.dot(aim) + 0.5) / 1.5, 0);
        double distanceSquared = delta.lengthSquared();
        double span = Math.min(1, 2.0 / (distanceSquared + 1.0));
        double acceleration = 0.06 * (dot * span + (1.0 - span));
        // 急转时仅抵消反向惯性，保留侧滑和垂直速度。
        // Cancel only backwards momentum on tight turns, keeping lateral drift and vertical speed.
        double thrust = acceleration - Math.min(0, motion.dot(forward));
        motion.x += forward.x * thrust;
        motion.z += forward.z * thrust;

        Vector3 actual = motion.normalize();
        double slide = 0.8 + 0.15 * (actual.dot(direction) + 1.0) / 2.0;
        motion.x *= slide;
        motion.y *= 0.91;
        motion.z *= slide;
        return motion;
    }

    public static double wrapDegrees(double angle) {
        angle %= 360.0;
        if (angle >= 180.0) {
            angle -= 360.0;
        }
        if (angle < -180.0) {
            angle += 360.0;
        }
        return angle;
    }
}
