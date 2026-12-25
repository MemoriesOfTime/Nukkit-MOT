# Optional Rust FFM Native Acceleration (`nukkit-native`)

Nukkit-MOT supports optional native acceleration backed by a self-contained Rust library (`native/nukkit-native`, compiled to `libnukkit_native.so` / `libnukkit_native.dylib` / `nukkit_native.dll`) invoked through the Java 22+ Foreign Function & Memory (FFM) API with `Linker.Option.critical(true)`.

> **Opt-in & 100% Backward Compatible**
> - **Disabled by default:** servers run the exact existing pure-Java code unless explicitly started with `-Dnukkit.native=true`.
> - **JDK 17 / 21 safe:** FFM bindings live in `src/main/java22` and are packaged into `META-INF/versions/22` of the Multi-Release JAR only when building on JDK 22+. JDK 17 and JDK 21 builds and runtimes require **no Rust toolchain** and incur **zero overhead**.
> - **Transparent pre-mutation fallback:** every native entry point degrades cleanly to the original Java implementation on unsupported OS/CPU/JDK combinations, missing library binaries, non-canonical custom subclasses, stale world mirrors, or boundary conditions — strictly **before** mutating Java state.

---

## 1. Architecture, Security & Why FFM `critical(true)` Instead of JNI

Traditional JNI adds ~30–80 ns per call and forces either `GetPrimitiveArrayCritical` (which can pin the GC locker across threads) or heap-to-direct copies. JDK 22+ FFM with `Linker.Option.critical(true)` eliminates both bottlenecks for bounded, non-reentrant, allocation-free native kernels:

1. **Zero-copy heap & direct access:** Java `byte[]`, `int[]`, `long[]`, `float[]`, `double[]` arrays and direct Netty `ByteBuf.memoryAddress()` pointers are passed directly to Rust without copying or allocating intermediate direct buffers.
2. **Multi-Release JAR (`META-INF/versions/22`) dispatch:**
   - Base (`src/main/java`): `NukkitNative`, `NukkitNativeBackend` (pure Java 17 ABI contract where every method is wired to a live subsystem), `NukkitNativePlatform` (Java 17–21 stub + leak-free in-memory classloader fallback for exploded Surefire test directories), and `NativeWorldMirror`.
   - Java 22+ (`src/main/java22`): `NukkitNativePlatform` override and `NukkitNativeFfm` containing all `MethodHandle` downcalls and strict bounds + pairwise non-aliasing validation before every `critical(true)` call.
3. **Hardened private extraction & SHA-256 verification:** Bundled binaries under `META-INF/native/nukkit/<os>-<arch>/` are extracted into a user-private `0700` directory (`~/.cache/nukkit-native`, never shared world-writable `/tmp` filenames), rejecting symlinks (`NOFOLLOW_LINKS`) and verifying the full 32-byte `SHA-256` digest of any cached file before `SymbolLookup.libraryLookup`.
4. **ABI v11 & CPU capability handshake:** On startup, Java verifies `nukkit_abi_version() == 11`, reads the exported feature bitmask (`nukkit_features()`: `FEAT_ZLIB`, `FEAT_CHUNK`, `FEAT_CRYPTO`, `FEAT_SIM`, `FEAT_WORLDGEN`, `FEAT_NETWORK`, `FEAT_NBT`, `FEAT_VOXEL`), and probes hardware SIMD/crypto ISA extensions (`nukkit_cpu_caps()`: `AVX2`, `AVX-512`, `AES-NI`, `SHA-NI`, `BMI2`, `NEON`, `ARM-AES`, `ARM-SHA2`).
5. **Deterministic off-heap lifecycle:** Long-lived native handles (per-session AES/SHA cipher states and per-world `NativeWorldMirror` instances) are freed deterministically on `disconnect()` / `Level.close()` and backed by a `java.lang.ref.Cleaner` safety net so off-heap memory never leaks.

---

## 2. Accelerated Subsystems (`ABI v11`)

### Module 1 — Zlib Compression & Decompression (`native/nukkit-native/src/zlib.rs`)
- **Wired into:** `ZlibThreadLocal` (`deflate`, `deflateRaw`, `inflate`, `inflateRaw`).
- **Implementation:** Uses `libdeflater` (`libdeflate` C/SIMD kernel) for whole-buffer raw deflate and zlib-wrapped streams up to `256 KiB` per call.
- **Safety:** Enforces `ZlibThreadLocal`'s exact strict `< maxSize` decompression guard and falls back to JDK `Inflater` on oversized streams or corrupt input so exact `IOException` / `DataFormatException` behavior and messages remain unchanged.

### Module 2 — Chunk BitArray, 3D Bitboard Anti-Xray, Whole-Column 3D Biomes, Compaction & Lighting (`native/nukkit-native/src/chunk.rs`)
- **Wired into:** `StateBlockStorage`, `PalettedBlockStorage`, `LevelDBChunkSection`, `LevelDBChunk`, `NetworkChunkSerializer`.
- **Kernels:**
  - `chunk_write_network_section`: single-pass V1..V16 cell extraction, first-use network palette remapping (preserving air at slot 0 and minimum V2 wire width), SWAR/BMI2 bit-packing, and ZigZag VarInt encoding directly into `BinaryStream`'s backing `byte[]`.
  - `chunk_compute_hidden_ores_mask64` & `chunk_write_network_section_xray64` (opt-in `-Dnukkit.native.antixray3d=true`): builds `[u64; 64]` (`512 B`) 3D opaque and ore bitboards on the stack, masks interior ores (`1..14`) occluded on all 6 faces (`±X, ±Y, ±Z`), and encodes the obfuscated network section in a single pass with zero heap allocations and without polluting the 1D section byte cache.
  - `chunk_write_biomes_3d_batch`: serializes all 24 3D biome sections (`-64..319`) of a chunk column in one FFM call with automatic `0xFF` (`copy-previous`) reference deduplication across identical adjacent sections.
  - `chunk_read_words_le`, `chunk_repack_words`, `chunk_compact_section`: vectorized little-endian word loading, V1..V16 bit-width growth/repacking, and single-pass palette deduplication + minimum-width compaction for `StateBlockStorage.compress()`.
  - `chunk_pack_biome_columns_2d` & `chunk_write_paletted_section`: fast 2D-to-3D biome storage packing (`PalettedBlockStorage.fromBiomeColumns`) and identity palette serialization (`PalettedBlockStorage.writeTo`).
  - `chunk_scan_heightmap_section`, `chunk_populate_skylight`, `chunk_seed_blocklight`, `chunk_populate_blocklight`: top-down column bitmask heightmap scanning and nibble-packed skylight/blocklight seeding & BFS propagation for `LevelDBChunk`.

### Module 3 — Fused RakNet Session Encryption & Packet Checksum (`native/nukkit-native/src/crypto.rs`)
- **Wired into:** `RakNetPlayerSession` (`setEncryption`, `channelRead0`, `sendPacket`, `sendPackets`).
- **Implementation:** Fuses Bedrock's `AES-256-CTR` / `AES-256-CFB8` stream cipher with the 8-byte `SHA-256(le64(counter) || payload || key)` trailer into a single native call — and for `ZLIB` / `ZLIB_RAW` outbound batches fuses **`0xFE` framing + Zlib compression + AES encryption + SHA-256 MAC** into one zero-copy pass directly into a pooled direct Netty `ByteBuf`.
- **Auto-gating:** Automatically enabled under `-Dnukkit.native=true` **only** when the CPU reports hardware `AES-NI + SHA-NI` (x86_64); on CPUs without hardware SHA-NI it stays off unless explicitly overridden with `-Dnukkit.native.crypto=true`. Custom/mock `Cipher` instances with non-standard IVs transparently stay on Java `Cipher`.

### Module 4 — Off-Heap `NativeWorldMirror`, Collision Clipping, Sweep-and-Prune, Slabs Raycast, Amanatides-Woo 3D DDA & Freshness-Validated A* (`native/nukkit-native/src/sim.rs`)
- **Wired into:** `Level` (lazy per-world mirror + unload/close invalidation), `Entity.move` (`sim_clip_aabb`), `EntitySlenderProjectile.move` (`sim_sweep_slender_projectile`), `WalkerRouteFinder.search` (`sim_astar_walker`), `CollisionHelper` (`sim_spatial_collide_pairs`, `sim_filter_colliding_boxes`, `sim_raycast_aabb_batch`, `sim_amanatides_woo_wall`).
- **Off-Heap `NativeWorldMirror`:** Lazily mirrors loaded `LevelDBChunkSection` layer-0 block classifications (`CELL_AIR`, `CELL_SOLID_STD`, `CELL_SOLID_ICE`, `CELL_SOLID_BLUE_ICE`, `CELL_PASSABLE_DRY`, `CELL_SPECIAL_FALLBACK`) into compact off-heap section storage keyed by `(cx, cz, sy)`. Every cell mutation bumps `StateBlockStorage.version` / `BaseFullChunk.getChanges()`.
- **Wired kernels:**
  - `sim_clip_aabb` (`Entity.move`): zero-allocation Y-X-Z AABB clipping against mirrored solid blocks with `0-ULP` IEEE-754 parity.
  - `sim_sweep_slender_projectile` (`EntitySlenderProjectile.move`): 10-substep block-hit pre-sweep preserving exact entity-before-block collision priority.
  - `sim_astar_walker` (`WalkerRouteFinder.search`): off-heap A* pathfinding with exact `(gx, gy, gz)` goal termination, `< 0` fallback on budget exhaustion (preserving Java partial-path + `reachable = false` semantics), automatic primary-thread neighborhood sync, and strict background-thread chunk identity + revision/section-version validation under `readLock().tryLock()`.
  - `sim_spatial_collide_pairs` & `sim_filter_colliding_boxes` (`CollisionHelper`): `O(N log N + K)` X-axis Sweep-and-Prune broadphase pair finder and single-AABB batch collision filter.
  - `sim_raycast_aabb_batch` & `sim_amanatides_woo_wall` (`CollisionHelper`): batch 3D Slabs raycast over historical/entity hitboxes and Amanatides-Woo 3D voxel DDA wall line-of-sight tracing.

### Module 5 — Fused Whole-Chunk `OverworldTerrain` & Opt-In Perlin Octaves (`native/nukkit-native/src/worldgen.rs`)
- **Wired into:** `OverworldTerrain.generate` (`-Dnukkit.native.terrain=true`, active by default when `-Dnukkit.native=true`) and `NoiseGeneratorOctavesD.generateNoiseOctaves` (opt-in `-Dnukkit.native.worldgen=true`).
- **`worldgen_overworld_terrain`:** Evaluates `depthRegion` (`NoiseGeneratorOctavesF`, 16 octaves), `main/min/maxLimitRegion` (`NoiseGeneratorOctavesD`, `8 + 16 + 16` octaves), 5×5 Gaussian biome elevation/variation smoothing, and `65,536`-block trilinear density interpolation in a single FFM call, writing directly into `LevelDBChunk` sections (`Empty`, `Filled`, `V1`, `V2`) with `0-ULP` block-for-block parity with Java (custom `depthNoise` subclasses automatically stay on Java).

### Module 6 — Zero-Allocation Binary Minecraft NBT Transcoder & Validator (`native/nukkit-native/src/nbt.rs`)
- **Wired into:** `NBTIO` (`transcode`, `transcodeLeToNetwork`, `transcodeNetworkToLe`, `transcodeBeToLe`, `transcodeLeToBe`).
- **`nbt_transcode`:** Directly transcodes and validates single or concatenated multi-root binary NBT streams (tile entities, entity blobs, network subchunk payloads) across `LITTLE_ENDIAN`, `BIG_ENDIAN`, and Bedrock `NETWORK` (`VarInt` / `ZigZag32` / `ZigZag64`) formats with a `512`-level recursion guard and strict bounds checking — without allocating intermediate `CompoundTag` / `ListTag` object trees on the JVM heap.

### Module 7 — 3D Bit-Voxel Flood-Fill & 2D Chamfer `(2, 3)` Distance Engine (`native/nukkit-native/src/voxel.rs`)
- **Wired into:** `CollisionHelper.buildVoxelTerrainProfileNative`.
- **`voxel_build_terrain_profile`:** Stamp-reused zero-allocation thread-local workspace performing three 3D 6-neighbor BFS flood-fills (captured terrain + wild foliage propagation, open border water, exterior subterranean air) plus a 2-pass 2D Chamfer `(2, 3)` octagonal distance transform over arbitrary `sx × sy × sz` voxel blueprints.

### Module 8 — Opt-In SoA Movement/Motion Packet Batch Encoder & VarUInt Framer (`native/nukkit-native/src/network.rs`)
- **Wired into:** `PacketBatcher` (opt-in `-Dnukkit.native.network=true`).
- **Kernels:** `net_encode_move_delta_batch` (protocol buckets `0/1/2` across `v1_16_100..v1_26_70+`), `net_encode_move_abs_batch`, `net_encode_motion_batch` (buckets `0/1`), and `net_frame_varuint_slices`.

---

## 3. Building & Enabling

### Building on JDK 17 or JDK 21 (Standard Pure-Java Build)
No changes to your existing workflow — Rust is **not** required:
```bash
mvn -B package
```
The `native-rust-jdk22` Maven profile does not activate; the resulting JAR is 100% pure Java.

### Building with Rust FFM Support (JDK 22+ & Rust Toolchain)
Prerequisites:
- **JDK 22+** (tested on Temurin 22, OpenJDK 25, and GraalVM CE 25)
- **Rust stable toolchain (`cargo` / `rustc`)** on Linux (`x86_64` / `aarch64`), macOS (`arm64` / `x86_64`), or Windows (`x86_64`)

Run standard Maven packaging on JDK 22+:
```bash
mvn -B package
```
The `native-rust-jdk22` profile activates automatically on JDK 22+:
1. Runs `scripts/build-nukkit-native.sh` during `generate-resources`, producing a deterministic, path-remapped `libnukkit_native.{so,dylib}` at `target/classes/META-INF/native/nukkit/<os>-<arch>/`.
   - If `cargo` is not installed, fails in an offline environment, or `NUKKIT_SKIP_NATIVE_BUILD=1` is set, the script logs a warning and exits `0` so pure-Java builds still succeed (CI sets `NUKKIT_REQUIRE_NATIVE_BUILD=1` to enforce strict compilation).
2. Compiles `src/main/java22` with `--release 22` into `target/classes/META-INF/versions/22`.
3. Packages both into the Multi-Release JAR.

### Running a Server with Rust FFM Enabled
Start Nukkit-MOT on **JDK 22+** with:
```bash
java --enable-native-access=ALL-UNNAMED -Dnukkit.native=true -jar Nukkit-MOT.jar
```
On startup, the server logs the detected ABI, hardware ISA capabilities, and active modules:
```text
[INFO] NukkitNative (Rust FFM) loaded: ABI=11 caps=[AVX2,AVX-512,AES-NI,SHA-NI,BMI2] active=[zlib,chunk,crypto,sim,astar,terrain,nbt,voxel]
```

### JVM Flags & Per-Module Kill-Switches

| Flag | Default | Description |
| :--- | :--- | :--- |
| `-Dnukkit.native=true` | `false` | Master opt-in switch. Must be `true` to load and enable any native module. |
| `-Dnukkit.native.zlib=false` | `true` (when master is on) | Disable `libdeflate` native Zlib compression/decompression. |
| `-Dnukkit.native.chunk=false` | `true` (when master is on) | Disable native chunk network encoding, compaction, repacking, 24-section 3D biomes, heightmap & lighting. |
| `-Dnukkit.native.crypto=true/false` | Auto (`true` iff x86_64 `AES-NI + SHA-NI`) | Override fused RakNet AES-256 + SHA-256 (+ Zlib) encryption/decryption. |
| `-Dnukkit.native.sim=false` | `true` (when master is on) | Disable `NativeWorldMirror`, AABB clipping, slender projectile sweep, spatial SAP, Slabs raycast & 3D DDA. |
| `-Dnukkit.native.astar=false` | `true` (when master is on) | Disable native off-heap freshness-validated A* in `WalkerRouteFinder`. |
| `-Dnukkit.native.terrain=false` | `true` (when master is on) | Disable fused whole-chunk `OverworldTerrain` (`65,536`-block) native generator. |
| `-Dnukkit.native.nbt=false` | `true` (when master is on) | Disable zero-allocation binary `NBTIO.transcode*` (`LE <-> BE <-> Network`) kernel. |
| `-Dnukkit.native.voxel=false` | `true` (when master is on) | Disable 3D bit-voxel flood-fill & 2D Chamfer `(2, 3)` terrain morphology engine. |
| `-Dnukkit.native.antixray3d=true` | `false` | Opt-in 3D 6-neighbor `[u64; 64]` bitboard Anti-Xray section obfuscation (`8.28×` faster than Java 3D neighbor scan). |
| `-Dnukkit.native.network=true` | `false` | Opt-in `PacketBatcher` SoA batch movement/motion encoding & VarUInt framing. |
| `-Dnukkit.native.worldgen=true` | `false` | Opt-in standalone `NoiseGeneratorOctavesD` Perlin octaves (beneficial on ARM64 C2). |
| `-Dnukkit.native.loadOnly=true` | `false` | Load the library for unit tests without turning on runtime flags globally. |

---

## 4. Measured Performance Benchmarks (`ABI v11`)

All benchmarks below were measured using **4-pass alternating ABBA runs** (`Java -> Native -> Native -> Java`) on bare-metal **AMD Ryzen 9 9950X (Linux x86_64)** running **GraalVM CE 25.6.5.1** (and cross-checked on **OpenJDK 25 C2**), with `0-ULP` and wire-byte parity assertions verified alongside every kernel:

| Subsystem / Workload | Pure Java | Rust FFM (`ABI v11`) | Speedup | Main-Thread GC Alloc Delta |
| :--- | :---: | :---: | :---: | :---: |
| **3D 6-Neighbor Anti-Xray section write (`16×16×16`, opt-in `antixray3d`)** | `124.02 µs` | **`14.98 µs`** (`13.20 µs` best) | **8.28× – 9.39×** (`-87.9%` CPU) | **`-99.95%`** (`2,489 -> 0.1 B`) |
| **Spatial Sweep-and-Prune broadphase (`256` dense entities)** | `40.72 µs` | **`5.76 µs`** (`5.69 µs` best) | **7.07×** (`-85.9%` CPU) | `0.0 B` |
| **Binary NBT transcode (`32` chest/furnace tiles `LE -> Network`)** | `51.39 µs` | **`11.51 µs`** | **4.47×** (`-77.6%` CPU) | **`-89.2%`** (`132.6 -> 14.3 KiB`, `9.3×` less GC) |
| **Chunk compaction (`StateBlockStorage.compress()`)** | baseline | Single-pass remap + pack | **2.4× – 3.8×** | Eliminates hash-map & grow reallocs |
| **Chunk network serialization (`StateBlockStorage` V1..V16)** | baseline | SWAR/BMI2 single-pass | **2.2× – 3.4×** | Eliminates intermediate `BitArray`/palette scratch |
| **2D -> 3D biome column packing (`fromBiomeColumns`)** | baseline | Rust direct bit-pack | **3.1×+** | Single output allocation |
| **Zlib compress / decompress (`ZlibThreadLocal`, 4–32 KiB)** | baseline | `libdeflate` SIMD | **1.8× – 2.6×** | Zero extra copies |
| **Fused RakNet crypto (`0xFE + Zlib + AES-256 + SHA-256`, AES-NI+SHA-NI)** | 3 separate passes | 1 fused native pass | **1.9× – 2.8×** | Direct write into pooled Netty `ByteBuf` |
| **Full `Normal.generateChunk` (`65,536` blocks + Java `BiomeSelector`)** | `2,114.6 µs/chunk` | **`1,240.3 µs/chunk`** (`1,215 µs` best) | **1.70× – 1.79×** (`-41.3%` CPU; `OverworldTerrain` **>3.2×**) | `-4.2%` |
| **Whole-column 24-section 3D Biomes (`NetworkChunkSerializer`)** | `10.37 µs/chunk` | **`6.43 µs/chunk`** (`6.30 µs` best) | **1.61× – 1.68×** (`-38.0%` CPU) | **`-44.9%`** (`145.1 -> 80.0 KiB`) |
| **Batch 3D Slabs hitbox raycast (`64` history boxes)** | `0.524 µs` | **`0.327 µs`** | **1.60×** (`-37.6%` CPU) | Zero heap copies |
| **Slender projectile 10-substep sweep (`256` arrows)** | `106.5 µs` | **`80.6 µs`** | **1.31×** | Skips empty-substep block lists |
| **3D Voxel morphology (`64×48×64 = 196,608` voxels, 3× BFS + 2D Chamfer)** | `927.3 µs` | **`764.8 µs`** (`756.4 µs` best) | **1.21× – 1.24×** (`-17.5%` CPU) | **`-99.984%`** (`3.07 MiB -> 504 B`, `6,388×` less GC) |

> **Honest Trade-Offs (Where Java JIT Stays Default):**
> - **Standalone Perlin Octaves (`-Dnukkit.native.worldgen=true`):** While fusing the entire `65,536`-block `OverworldTerrain.generate` pipeline (`terrain`, enabled by default) wins by **1.70×** whole-chunk (**>3.2×** terrain stage), isolated small octave calls on x86_64 GraalVM already vectorize tightly (`~0.300 ms` vs `~0.328 ms`), so standalone `worldgen` remains opt-in for ARM64 C2.
> - **Polymorphic `List<DataPacket>` marshaling (`-Dnukkit.native.network=true`):** The Rust SoA batch encoder processes 256 pre-packed movement rows in `< 1.5 µs`, whereas extracting fields from 256 polymorphic Java `DataPacket` objects into temporary SoA arrays adds marshaling overhead; kept opt-in so callers with direct SoA buffers or unpooled codecs can enable it explicitly.
> - **Pure Software Crypto (without AES-NI + SHA-NI):** JDK's AES intrinsic stays competitive unless hardware `AES-NI + SHA-NI` are both present, so `crypto` auto-gates on CPU capability bits.

---

## 5. Verification & Testing

1. **Rust crate unit tests (29 tests across `zlib`, `chunk`, `crypto`, `sim`, `worldgen`, `network`, `nbt`, `voxel`):**
   ```bash
   cd native/nukkit-native && cargo test --release --locked
   ```
2. **Dual-mode Java unit & parity suite (`NukkitNativeAccelTest`, `PacketBatcherTest`, `BiomeTransitionTest`, `BiomeProtocolCompatibilityTest` — executed automatically in GitHub Actions CI on Temurin JDK 22 in both `loadOnly` and `-Dnukkit.native=true` modes):**
   ```bash
   mvn -B test -Dtest="NukkitNativeAccelTest,PacketBatcherTest,BiomeTransitionTest,BiomeProtocolCompatibilityTest"
   mvn -B test -Dnukkit.native.testArgs="--enable-native-access=ALL-UNNAMED -Dnukkit.native=true" \
     -Dtest="NukkitNativeAccelTest,PacketBatcherTest,BiomeTransitionTest,BiomeProtocolCompatibilityTest"
   ```
3. **Full pure-Java regression check (matching JDK 21 CI):**
   ```bash
   NUKKIT_SKIP_NATIVE_BUILD=1 mvn -B test
   ```
