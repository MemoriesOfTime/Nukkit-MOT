package cn.nukkit.level.generator.structure.jigsaw;

import cn.nukkit.level.ChunkManager;
import cn.nukkit.level.generator.math.BoundingBox;
import cn.nukkit.level.generator.structure.data.JigsawTemplate;
import cn.nukkit.math.BlockFace;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.math.NukkitRandom;

import java.util.*;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;

/**
 * Jigsaw 拼装器：从起始池取出起始件，按连接点/权重/旋转逐层拼接，返回布局并可写入区块。
 * <p>
 * Jigsaw assembler: draws a start piece from the start pool, attaches weighted pool elements through
 * their connectors and rotations, and returns a layout that can be written into chunks.
 * <p>
 * 拼装只依赖模板几何与包围盒，不依赖区块是否已加载；写入阶段按 {@link ChunkManager} 的可见区块裁剪。
 * 同一 {@link NukkitRandom} 状态与相同池定义产生完全相同的布局。
 * <p>
 * Assembly depends only on template geometry and bounding boxes, not on loaded chunks; the write phase
 * clips to the chunk manager's visible chunks. The same random state and pools reproduce the layout.
 */
public final class JigsawStructure {

    private final String name;
    private final StructurePools pools;
    private final String startPool;
    private final int maxDepth;
    private final int maxPieces;
    private final int maxHorizontalDistance;
    private final int maxVerticalDistance;
    private final Integer startRotation;
    private final Predicate<JigsawConnector> startConnector;
    private final TerrainHeight terrainHeight;
    private final JigsawRouter router;
    private final boolean keepJigsaws;

    private JigsawStructure(Builder builder) {
        this.name = builder.name;
        this.pools = builder.pools;
        this.startPool = Jigsaws.normalizeKey(builder.startPool);
        this.maxDepth = builder.maxDepth;
        this.maxPieces = builder.maxPieces;
        this.maxHorizontalDistance = builder.maxHorizontalDistance;
        this.maxVerticalDistance = builder.maxVerticalDistance;
        this.startRotation = builder.startRotation;
        this.startConnector = builder.startConnector;
        this.terrainHeight = builder.terrainHeight;
        this.router = builder.router;
        this.keepJigsaws = builder.keepJigsaws;
    }

    public static Builder builder(String name, StructurePools pools, String startPool) {
        return new Builder(name, pools, startPool);
    }

    public String name() {
        return this.name;
    }

    public StructurePools pools() {
        return this.pools;
    }

    public String startPool() {
        return this.startPool;
    }

    /**
     * 查看某模板在旋转 0 下的连接点（含按几何推导出的候选朝向），便于编写连接点覆盖规则。
     * <p>
     * Connectors of a template at rotation 0 (including geometrically inferred candidate faces),
     * useful when writing connector overrides.
     */
    public static List<JigsawConnector> connectors(String templateName) {
        return connectors(templateName, 0);
    }

    /**
     * 查看某模板在指定旋转下的连接点。
     * <p>
     * Connectors of a template under the given rotation.
     */
    public static List<JigsawConnector> connectors(String templateName, int rotation) {
        PoolElement element = PoolElement.builder(templateName, 1).build();
        JigsawGeometry geometry = JigsawGeometry.of(element, rotation & 3);
        return geometry.piece(0, 0, 0, 0, 0, "", "", null, null).connectors();
    }

    /**
     * 只计算布局，不写方块。
     * <p>
     * Computes the layout without writing blocks.
     *
     * @param x 起始件原点；配置了起始连接点时是锚点方块坐标
     *          / start origin, or the anchor block position when a start connector is set
     */
    public JigsawLayout layout(ChunkManager level, int x, int y, int z, NukkitRandom random) {
        Objects.requireNonNull(level, "level");
        Objects.requireNonNull(random, "random");
        return new Assembler(this, level, random).assemble(x, y, z);
    }

    /**
     * 计算布局并立即写入 {@code level}。
     * <p>
     * Computes the layout and immediately writes it into {@code level}.
     */
    public JigsawLayout generate(ChunkManager level, int x, int y, int z, NukkitRandom random) {
        JigsawLayout layout = layout(level, x, y, z, random);
        layout.place(level);
        return layout;
    }

    /**
     * 池条目与该条目所在的池名（用于解析子结构件的默认下一个池）。
     * <p>
     * A selected pool element together with the pool it came from, used to resolve the child's
     * default next pool.
     */
    private record Candidate(PoolElement element, String poolName) {
    }

    /**
     * 起始件的选择结果。
     * <p>
     * Selection result for the start piece.
     */
    private record StartPlacement(PoolElement element, String poolName, int rotation, BlockVector3 origin) {
    }

    /**
     * 一次候选连接的全部参数，避免长参数列表。
     * <p>
     * All parameters of one candidate attachment, avoiding a long parameter list.
     */
    private record Attachment(JigsawPiece parent, JigsawConnector sourceConnector, Candidate candidate,
                              JigsawGeometry geometry, LocalConnector targetConnector,
                              BlockVector3 targetPosition, boolean insideSource) {
    }

    private static final class Assembler {

        private final JigsawStructure structure;
        private final ChunkManager level;
        private final NukkitRandom random;
        private final List<JigsawPiece> pieces = new ArrayList<>();
        private final Set<ConnectorKey> used = new HashSet<>();
        private final Map<PoolElement, JigsawGeometry[]> geometries = new IdentityHashMap<>();
        private record PendingPiece(JigsawPiece piece, int priority) {}

        private final PriorityQueue<PendingPiece> queue = new PriorityQueue<>(
                Comparator.comparingInt(PendingPiece::priority).reversed().thenComparingLong(p -> p.piece().id()));
        private BoundingBox limit;
        private boolean truncated;
        private long nextPieceId;
        private int startAnchorIndex = -1;

        private Assembler(JigsawStructure structure, ChunkManager level, NukkitRandom random) {
            this.structure = structure;
            this.level = level;
            this.random = random;
        }

        private JigsawLayout assemble(int x, int y, int z) {
            StructurePool start = this.structure.pools.get(this.structure.startPool);
            if (start == null) {
                throw new IllegalArgumentException("Unknown jigsaw start pool " + this.structure.startPool);
            }
            PoolElement element = start.randomElement(this.random);
            if (element == null || element.isTerminal()) {
                return JigsawLayout.empty(this.structure.name);
            }
            int rotation = this.structure.startRotation != null
                    ? this.structure.startRotation
                    : this.random.nextBoundedInt(4);
            JigsawPiece startPiece = this.createStartPiece(
                    new StartPlacement(element, start.name(), rotation, new BlockVector3(x, y, z)));
            if (startPiece == null) {
                return JigsawLayout.empty(this.structure.name);
            }
            this.pieces.add(startPiece);
            if (this.startAnchorIndex >= 0) {
                this.used.add(new ConnectorKey(startPiece.id(), this.startAnchorIndex));
            }
            this.setLimit(startPiece.bounds());
            this.queue.add(new PendingPiece(startPiece, 0));
            this.expand();
            return JigsawLayout.of(this.structure.name, this.pieces, this.truncated, this.structure.keepJigsaws);
        }

        private JigsawPiece createStartPiece(StartPlacement placement) {
            JigsawGeometry geometry = this.geometry(placement.element(), placement.rotation());
            BlockVector3 origin = placement.origin();
            if (this.structure.startConnector != null) {
                JigsawConnector anchor = this.findStartConnector(geometry);
                if (anchor == null) {
                    return null;
                }
                this.startAnchorIndex = anchor.index();
                origin = new BlockVector3(
                        origin.getX() - anchor.worldX(),
                        origin.getY() - anchor.localY(),
                        origin.getZ() - anchor.worldZ());
            }
            JigsawPiece piece = geometry.piece(this.nextId(), origin.getX(), origin.getY(), origin.getZ(), 0,
                    placement.poolName(), this.resolveNextPool(placement.element(), placement.poolName()), null, null);
            return this.intersectsWorldY(piece.bounds()) ? piece : null;
        }

        private JigsawConnector findStartConnector(JigsawGeometry geometry) {
            List<JigsawConnector> connectors = new ArrayList<>();
            BlockVector3 origin = new BlockVector3(0, 0, 0);
            for (LocalConnector local : geometry.connectors()) {
                connectors.add(new JigsawConnector(local, origin));
            }
            this.orderConnectors(connectors, geometry.template(), JigsawConnector::index);
            for (JigsawConnector connector : connectors) {
                if (this.structure.startConnector.test(connector)) {
                    return connector;
                }
            }
            return null;
        }

        private String resolveNextPool(PoolElement element, String poolName) {
            if (!element.nextPool().isEmpty()) {
                return element.nextPool();
            }
            StructurePool pool = this.structure.pools.get(poolName);
            return pool == null ? "" : pool.defaultNextPool();
        }

        private void setLimit(BoundingBox startBox) {
            int horizontal = this.structure.maxHorizontalDistance;
            int vertical = this.structure.maxVerticalDistance;
            if (horizontal < 0 || vertical < 0) {
                this.limit = null;
                return;
            }
            int centerX = (startBox.x0 + startBox.x1) / 2;
            int centerY = (startBox.y0 + startBox.y1) / 2;
            int centerZ = (startBox.z0 + startBox.z1) / 2;
            this.limit = new BoundingBox(
                    centerX - horizontal, centerY - vertical, centerZ - horizontal,
                    centerX + horizontal, centerY + vertical, centerZ + horizontal);
        }

        private <T> void orderConnectors(List<T> connectors, JigsawTemplate template, ToIntFunction<T> index) {
            Jigsaws.shuffle(connectors, this.random);
            // 稳定排序保留同优先级连接点的随机顺序。
            // Stable sorting preserves the shuffled order within each priority.
            connectors.sort(Comparator.comparingInt((T c) ->
                    template.getJigsaws().get(index.applyAsInt(c)).selectionPriority()).reversed());
        }

        private void expand() {
            while (!this.queue.isEmpty() && !this.truncated) {
                JigsawPiece piece = this.queue.remove().piece();
                if (piece.depth() >= this.structure.maxDepth) {
                    continue;
                }
                List<JigsawConnector> connectors = new ArrayList<>(piece.connectors());
                this.orderConnectors(connectors, piece.template(), JigsawConnector::index);
                for (JigsawConnector connector : connectors) {
                    if (!this.used.contains(new ConnectorKey(piece.id(), connector.index()))) {
                        this.attach(piece, connector);
                    }
                }
            }
        }

        private void attach(JigsawPiece parent, JigsawConnector connector) {
            if (this.pieces.size() >= this.structure.maxPieces) {
                this.truncated = true;
                return;
            }
            String poolName = this.nextPool(parent, connector);
            if (poolName.isEmpty()) {
                return;
            }
            StructurePool pool = this.structure.pools.get(poolName);
            if (pool == null) {
                return;
            }
            List<Candidate> candidates = new ArrayList<>();
            for (PoolElement element : pool.shuffledElements(this.random)) {
                candidates.add(new Candidate(element, pool.name()));
            }
            StructurePool fallback = this.structure.pools.get(pool.fallback());
            if (fallback != null) {
                for (PoolElement element : fallback.shuffledElements(this.random)) {
                    candidates.add(new Candidate(element, fallback.name()));
                }
            }
            List<BlockFace> sourceFaces = new ArrayList<>(connector.facings());
            Jigsaws.shuffle(sourceFaces, this.random);
            for (Candidate candidate : candidates) {
                if (candidate.element().isTerminal()) {
                    return;
                }
                if (this.tryElement(parent, connector, candidate, sourceFaces)) {
                    return;
                }
            }
        }

        private String nextPool(JigsawPiece parent, JigsawConnector connector) {
            String pool = connector.pool().isEmpty() ? parent.nextPool() : connector.pool();
            if (this.structure.router == null || this.structure.pools.contains(pool)) {
                return pool;
            }
            return Jigsaws.normalizeKey(this.structure.router.nextPool(parent, connector));
        }

        private boolean tryElement(JigsawPiece parent, JigsawConnector connector,
                                   Candidate candidate, List<BlockFace> sourceFaces) {
            List<Integer> rotations = new ArrayList<>(List.of(0, 1, 2, 3));
            Jigsaws.shuffle(rotations, this.random);
            for (BlockFace sourceFace : sourceFaces) {
                for (int rotation : rotations) {
                    JigsawGeometry geometry = this.geometry(candidate.element(), rotation);
                    if (this.tryRotation(parent, connector, candidate, geometry, sourceFace)) {
                        return true;
                    }
                }
            }
            return false;
        }

        private boolean tryRotation(JigsawPiece parent, JigsawConnector connector, Candidate candidate,
                                    JigsawGeometry geometry, BlockFace sourceFace) {
            int targetX = connector.worldX() + sourceFace.getUnitVector().getFloorX();
            int targetY = connector.worldY() + sourceFace.getUnitVector().getFloorY();
            int targetZ = connector.worldZ() + sourceFace.getUnitVector().getFloorZ();
            boolean insideSource = parent.bounds().contains(targetX, targetY, targetZ);
            BlockFace childFace = sourceFace.getOpposite();
            List<LocalConnector> connectors = new ArrayList<>(geometry.connectors());
            this.orderConnectors(connectors, geometry.template(), LocalConnector::index);
            for (LocalConnector local : connectors) {
                if (!local.facings().contains(childFace)) {
                    continue;
                }
                BlockVector3 childOrigin = new BlockVector3(
                        targetX - local.rotatedX(), targetY - local.y(), targetZ - local.rotatedZ());
                JigsawConnector target = new JigsawConnector(local, childOrigin);
                if (!JigsawMatcher.canAttach(connector, sourceFace, target, childFace)) {
                    continue;
                }
                Attachment attachment = new Attachment(parent, connector, candidate, geometry, local,
                        new BlockVector3(targetX, targetY, targetZ), insideSource);
                JigsawPiece child = this.placeChild(attachment);
                if (child != null) {
                    return true;
                }
            }
            return false;
        }

        private JigsawPiece placeChild(Attachment attachment) {
            LocalConnector local = attachment.targetConnector();
            Candidate candidate = attachment.candidate();
            int originY = this.childOriginY(attachment);
            int originX = attachment.targetPosition().getX() - local.rotatedX();
            int originZ = attachment.targetPosition().getZ() - local.rotatedZ();
            BoundingBox box = attachment.geometry().box(originX, originY, originZ);
            if (!this.fits(attachment.parent(), box, attachment.insideSource())) {
                return null;
            }
            JigsawPiece parent = attachment.parent();
            JigsawPiece freeScope = attachment.insideSource() ? parent : parent.freeScope();
            JigsawPiece child = attachment.geometry().piece(this.nextId(),
                    originX, originY, originZ, parent.depth() + 1, candidate.poolName(),
                    this.resolveNextPool(candidate.element(), candidate.poolName()), parent, freeScope);
            this.pieces.add(child);
            this.used.add(new ConnectorKey(parent.id(), attachment.sourceConnector().index()));
            this.used.add(new ConnectorKey(child.id(), local.index()));
            int priority = parent.template().getJigsaws().get(attachment.sourceConnector().index()).placementPriority();
            this.queue.add(new PendingPiece(child, priority));
            return child;
        }

        /**
         * 子结构件原点 Y：两端都刚性时保持连接点同高；任一端贴地时落在源连接点列的地表高度上。
         * <p>
         * Child origin Y: both rigid ends keep the connectors level; when either end is terrain-matched,
         * the connector sits on the surface height of the source connector column.
         */
        private int childOriginY(Attachment attachment) {
            PoolElement element = attachment.candidate().element();
            boolean terrainMatched = element.projection() == Projection.TERRAIN_MATCHING
                    || attachment.parent().projection() == Projection.TERRAIN_MATCHING;
            if (terrainMatched && this.structure.terrainHeight != null) {
                JigsawConnector connector = attachment.sourceConnector();
                return this.structure.terrainHeight.getFirstFreeHeight(connector.worldX(), connector.worldZ())
                        - attachment.targetConnector().y();
            }
            return attachment.targetPosition().getY() - attachment.targetConnector().y();
        }

        private boolean fits(JigsawPiece parent, BoundingBox box, boolean insideSource) {
            if (!this.intersectsWorldY(box)) {
                return false;
            }
            if (insideSource) {
                // 向内子件必须落在源包围盒内，且只和同源已放置件互斥：祖先结构件本来就包住源包围盒
                // （试炼密室的房间包住刷怪笼连接件），所以祖先必须排除。
                // An inward child must lie inside the source box and stay clear of same-source pieces;
                // ancestors already enclose that box (a chamber encloses its spawner connector), so they
                // are excluded.
                return parent.bounds().contains(box) && !this.intersectsNonAncestor(box, parent);
            }
            if (this.limit != null && !this.limit.contains(box)) {
                return false;
            }
            // 向外子件不能压到父件，也不能压到任何无关件；只有完整落在祖先包围盒内的内容件
            // （连接件再向下挂刷怪笼/补给箱）可以复用祖先空间，与原版的 free-shape 作用域一致。
            // An outward child may not overlap its parent or any unrelated piece; only a content piece
            // fully inside an ancestor box (a connector hanging a spawner/supply below itself) may reuse
            // ancestor space, matching vanilla's per-piece free shape.
            return !this.intersectsOutside(box, parent);
        }

        /**
         * 候选件与父件祖先链之外的已放置件是否相交；父件及其祖先允许包住候选件。
         * <p>
         * Whether the candidate intersects a placed piece outside its parent's ancestor chain; the
         * parent and its ancestors may contain it.
         */
        private boolean intersectsNonAncestor(BoundingBox box, JigsawPiece parent) {
            for (JigsawPiece piece : this.pieces) {
                if (!isAncestorOrSelf(piece, parent) && intersects(piece.bounds(), box)) {
                    return true;
                }
            }
            return false;
        }

        /**
         * 向外件的冲突判定：候选件必须落在父件的作用域包围盒内；作用域边界及其上方祖先不是“洞”，
         * 其余已放置件（父件、作用域下方的祖先、同源兄弟与无关件）一律不能相交。
         * <p>
         * Conflict test for an outward piece: the candidate must lie inside the parent's free-scope box.
         * The scope owner and its ancestors are boundaries rather than holes; every other placed piece
         * (the parent, ancestors below the scope, same-source siblings and unrelated pieces) must stay
         * clear.
         */
        private boolean intersectsOutside(BoundingBox box, JigsawPiece parent) {
            JigsawPiece scope = parent.freeScope();
            if (scope != null && !scope.bounds().contains(box)) {
                return true;
            }
            for (JigsawPiece piece : this.pieces) {
                if (!intersects(piece.bounds(), box)) {
                    continue;
                }
                if (scope != null && isAncestorOrSelf(piece, scope)) {
                    continue;
                }
                return true;
            }
            return false;
        }

        private static boolean isAncestorOrSelf(JigsawPiece candidate, JigsawPiece piece) {
            for (JigsawPiece current = piece; current != null; current = current.parent()) {
                if (current == candidate) {
                    return true;
                }
            }
            return false;
        }

        /**
         * 严格相交：共享一格即冲突。父子嵌套由 {@link #intersectsNonAncestor} 与
         * {@link #intersectsOutside} 按祖先链放行，这里不能把任意完全包含当成合法覆盖。
         * <p>
         * Strict intersection: sharing one cell conflicts. Parent-child nesting is admitted through the
         * ancestor chain in {@link #intersectsNonAncestor} and {@link #intersectsOutside}; an arbitrary
         * containment is not legal coverage.
         */
        private static boolean intersects(BoundingBox placed, BoundingBox candidate) {
            return placed.intersects(candidate);
        }

        private boolean intersectsWorldY(BoundingBox box) {
            return box.y1 >= this.level.getMinBlockY() && box.y0 <= this.level.getMaxBlockY();
        }

        private JigsawGeometry geometry(PoolElement element, int rotation) {
            JigsawGeometry[] cache = this.geometries.computeIfAbsent(element, key -> new JigsawGeometry[4]);
            JigsawGeometry geometry = cache[rotation & 3];
            if (geometry == null) {
                geometry = JigsawGeometry.of(element, rotation & 3);
                cache[rotation & 3] = geometry;
            }
            return geometry;
        }

        private long nextId() {
            return this.nextPieceId++;
        }
    }

    private record ConnectorKey(long pieceId, int index) {
    }

    public static final class Builder {

        private final String name;
        private final StructurePools pools;
        private final String startPool;
        private int maxDepth = 7;
        private int maxPieces = 1024;
        private int maxHorizontalDistance = 128;
        private int maxVerticalDistance = 128;
        private Integer startRotation;
        private Predicate<JigsawConnector> startConnector;
        private TerrainHeight terrainHeight;
        private JigsawRouter router;
        private boolean keepJigsaws;

        private Builder(String name, StructurePools pools, String startPool) {
            this.name = name == null || name.isBlank() ? "jigsaw" : name;
            this.pools = Objects.requireNonNull(pools, "pools");
            this.startPool = startPool;
        }

        /**
         * 最大连接深度：起始件为 0，深度达到该值的结构件不再继续展开。
         * <p>
         * Maximum connector depth: the start piece is 0 and pieces at this depth stop expanding.
         */
        public Builder maxDepth(int maxDepth) {
            this.maxDepth = Math.max(0, maxDepth);
            return this;
        }

        /**
         * 结构件上限，防止异常池图无限膨胀。
         * <p>
         * Piece cap, protecting against runaway pool graphs.
         */
        public Builder maxPieces(int maxPieces) {
            this.maxPieces = Math.max(1, maxPieces);
            return this;
        }

        /**
         * 距离起始件包围盒中心的最大水平/竖直半径；任一为负数则关闭距离限制。
         * <p>
         * Maximum horizontal and vertical radius from the start box center; a negative value on either
         * axis disables the limit.
         */
        public Builder maxDistance(int horizontal, int vertical) {
            this.maxHorizontalDistance = horizontal;
            this.maxVerticalDistance = vertical;
            return this;
        }

        /**
         * 固定起始件旋转；不设置则随机。
         * <p>
         * Fixed start rotation; random when unset.
         */
        public Builder startRotation(int rotation) {
            this.startRotation = rotation & 3;
            return this;
        }

        /**
         * 选择起始锚点：命中的连接点会被移到 {@code layout(...)} 的坐标，且不再作为展开点。
         * <p>
         * Picks the start anchor: the matched connector is moved to the {@code layout(...)} position
         * and is not expanded further.
         */
        public Builder startConnector(Predicate<JigsawConnector> startConnector) {
            this.startConnector = startConnector;
            return this;
        }

        public Builder terrainHeight(TerrainHeight terrainHeight) {
            this.terrainHeight = terrainHeight;
            return this;
        }

        public Builder router(JigsawRouter router) {
            this.router = router;
            return this;
        }

        /**
         * 保留拼图方块（调试用）；默认清除为空气。
         * <p>
         * Keeps jigsaw blocks (debug only); by default they are cleared to air.
         */
        public Builder keepJigsaws(boolean keepJigsaws) {
            this.keepJigsaws = keepJigsaws;
            return this;
        }

        public JigsawStructure build() {
            if (this.startPool == null || this.startPool.isBlank()) {
                throw new IllegalArgumentException("Jigsaw start pool must not be blank");
            }
            return new JigsawStructure(this);
        }
    }
}
