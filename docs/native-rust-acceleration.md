# Optional Rust FFM Native Acceleration (`nukkit-native`)

Nukkit-MOT supports optional native acceleration backed by a self-contained Rust library (`native/nukkit-native`, compiled to `libnukkit_native.so` / `libnukkit_native.dylib`) invoked through the Java 22+ Foreign Function & Memory (FFM) API with `Linker.Option.critical(true)`.

> **Opt-in & 100% Backward Compatible**
> - **Disabled by default:** servers run the exact existing pure-Java code unless explicitly started with `-Dnukkit.native=true`.
> - **JDK 17 / 21 safe:** FFM bindings live in `src/main/java22` and are packaged into `META-INF/versions/22` of the Multi-Release JAR only when building on JDK 22+. JDK 17 and JDK 21 builds and runtimes require **no Rust toolchain** and incur **zero overhead**.
> - **Transparent fallback:** every single native entry point degrades cleanly to the original Java implementation on unsupported OS/CPU/JDK combinations, missing library binaries, non-canonical custom subclasses, or boundary conditions — strictly **before** mutating Java state.

---

## 1. Architecture & Why FFM `critical(true)` Instead of JNI

Traditional JNI adds ~30–80 ns per call and forces either `GetPrimitiveArrayCritical` (which can pin the GC locker across threads) or heap-to-direct copies. JDK 22+ FFM with `Linker.Option.critical(true)` eliminates both bottlenecks for bounded, non-reentrant, allocation-free native kernels:

1. **Zero-copy heap & direct access:** Java `byte[]`, `int[]`, `long[]`, `double[]` arrays and direct Netty `ByteBuf.memoryAddress()` pointers are passed directly to Rust without copying or allocating intermediate direct buffers.
2. **Multi-Release JAR (`META-INF/versions/22`) dispatch:**
   - Base (`src/main/java`): `NukkitNative`, `NukkitNativeBackend` (pure Java 17 ABI contract), `NukkitNativePlatform` (Java 17–21 stub + Surefire exploded-classes fallback), and `NativeWorldMirror`.
   - Java 22+ (`src/main/java22`): `NukkitNativePlatform` override and `NukkitNativeFfm` containing all `MethodHandle` downcalls, SHA-256 content-addressed temporary extraction from `META-INF/native/nukkit/<os>-<arch>/`, and strict bounds + pairwise non-aliasing validation before every `critical(true)` call.
3. **ABI & CPU capability handshake:** On startup, Java verifies `nukkit_abi_version() == 10`, reads the exported feature bitmask (`nukkit_features()`), and probes hardware SIMD/crypto ISA extensions (`nukkit_cpu_caps()`: `AVX2`, `AVX-512`, `AES-NI`, `SHA-NI`, `BMI2`, `NEON`, `ARM-AES`, `ARM-SHA2`).
4. **Deterministic off-heap lifecycle:** Long-lived native handles (per-session AES/SHA cipher states and per-world `NativeWorldMirror` instances) are freed deterministically on `disconnect()` / `Level.close()` and backed by a `java.lang.ref.Cleaner` safety net so off-heap memory never leaks even if a caller drops references without closing.

---

## 2. Accelerated Subsystems

### Module 1 — Zlib Compression & Decompression (`native/nukkit-native/src/zlib.rs`)
- **Wired into:** `ZlibThreadLocal` (`deflate`, `deflateRaw`, `inflate`, `inflateRaw`).
- **Implementation:** Uses `libdeflater` (`libdeflate` C/SIMD kernel) for whole-buffer raw deflate and zlib-wrapped streams up to `256 KiB` per call.
- **Safety:** Enforces `ZlibThreadLocal`'s exact strict `< maxSize` decompression guard and falls back to JDK `Inflater` on oversized streams or corrupt input so exact `IOException` / `DataFormatException` behavior and messages remain unchanged.

### Module 2 — Chunk BitArray, Serialization, Compaction, Biomes, Heightmap & Lighting (`native/nukkit-native/src/chunk.rs`)
- **Wired into:** `StateBlockStorage`, `PalettedBlockStorage`, `LevelDBChunkSection`, `LevelDBChunk`.
- **Kernels:**
  - `chunk_write_network_section`: single-pass V1..V16 cell extraction, first-use network palette remapping (preserving air at slot 0 and minimum V2 wire width), SWAR/BMI2 bit-packing, and ZigZag VarInt encoding directly into `BinaryStream`'s backing `byte[]`.
  - `chunk_read_words_le`: vectorized little-endian `int[]` loading from direct Netty `ByteBuf` addresses or heap arrays.
  - `chunk_repack_words`: bit-width growth/repacking across all Bedrock `BitArrayVersion` widths (`V1`..`V16`).
  - `chunk_compact_section`: single-pass palette deduplication, unused-entry elimination, and minimum-width bit-array compaction for `StateBlockStorage.compress()`.
  - `chunk_pack_biome_columns_2d` & `chunk_write_paletted_section`: fast 2D-to-3D biome storage packing (`PalettedBlockStorage.fromBiomeColumns`) and identity palette serialization (`PalettedBlockStorage.writeTo`).
  - `chunk_scan_heightmap_section`, `chunk_populate_skylight`, `chunk_seed_blocklight`, `chunk_populate_blocklight`: top-down column bitmask heightmap scanning and nibble-packed skylight/blocklight seeding & propagation for `LevelDBChunk`.
  - `chunk_scan_leveldb_subchunk`: fast LevelDB subchunk word extraction + palette boundary hashing.

### Module 3 — Fused RakNet Session Encryption & Packet Checksum (`native/nukkit-native/src/crypto.rs`)
- **Wired into:** `RakNetPlayerSession` (`setEncryption`, `channelRead0`, `sendPacket`, `sendPackets`).
- **Implementation:** Fuses Bedrock's `AES-256-CTR` / `AES-256-CFB8` stream cipher with the 8-byte `SHA-256(le64(counter) || payload || key)` trailer into a single native call — and for `ZLIB` / `ZLIB_RAW` outbound batches fuses **Zlib compression + AES encryption + SHA-256 MAC** into one zero-copy pass directly into a pooled direct Netty `ByteBuf`.
- **Auto-gating:** Automatically enabled under `-Dnukkit.native=true` **only** when the CPU reports hardware `AES-NI + SHA-NI` (x86_64); on CPUs without hardware SHA-NI (or software fallback) it stays off unless explicitly overridden with `-Dnukkit.native.crypto=true`. Custom/mock `Cipher` instances with non-standard IVs transparently stay on Java `Cipher`.

### Module 4 — Off-Heap `NativeWorldMirror`, Collision Clipping, Projectile Sweep, A* Pathfinding & Simulation Kernels (`native/nukkit-native/src/sim.rs`)
- **Wired into:** `Level` (lazy per-world mirror + unload/close invalidation), `Entity.move` (`sim_clip_aabb`), `EntitySlenderProjectile.move` (`sim_sweep_slender_projectile`), `WalkerRouteFinder.search` (`sim_astar_walker`).
- **Off-Heap `NativeWorldMirror`:** Lazily mirrors loaded `LevelDBChunkSection` layer-0 block classifications (`CELL_AIR`, `CELL_SOLID_STD`, `CELL_SOLID_ICE`, `CELL_SOLID_BLUE_ICE`, `CELL_PASSABLE_DRY`, `CELL_SPECIAL_FALLBACK`) into compact off-heap section storage keyed by `(cx, cz, sy)`. Every cell mutation bumps `StateBlockStorage.version` / `BaseFullChunk.getChanges()`, and any non-canonical block (stairs, slabs, fences, fluids, custom blocks, non-empty layer-1 waterlogging, unloaded neighbor) returns a pre-mutation fallback flag so Java handles all edge cases identically.
- **Wired hot-path kernels:**
  - `sim_clip_aabb` (`Entity.move`): zero-allocation Y-X-Z axis-aligned bounding-box clipping against mirrored solid blocks with 0-ULP IEEE-754 parity.
  - `sim_sweep_slender_projectile` (`EntitySlenderProjectile.move`): 10-substep block-hit sweep returning the earliest 0-based candidate solid substep (`0..9`, or `10` if completely clear) so empty substeps skip Java block lookups while preserving exact entity-before-block collision priority.
  - `sim_astar_walker` (`WalkerRouteFinder.search`): concurrent read-locked off-heap A* pathfinding producing identical waypoints before `FloydSmooth`.
- **Additional exported `ABI v10` kernels (tested & ready for opt-in / follow-up integrations):**
  - `sim_astar_safe_walker` (hazard-aware A* avoiding fire, lava, magma, cactus, campfire, sweet berry bushes, cobwebs, and cliffs).
  - `sim_explosion_rays` (opt-in 1,352-ray DDA explosion marcher).
  - 6-lane entity batch simulation kernels (`sim_step_walkers_batch_v3` across 60 mob archetypes, `sim_step_pickups_batch`, `sim_step_falling_blocks_batch`, `sim_step_projectiles_batch` across 14 projectile kinds, `sim_step_tnt_batch`, and `sim_step_jumpers_batch` across 10 jumping mob archetypes).

### Module 5 — Opt-In Worldgen Perlin Noise (`native/nukkit-native/src/worldgen.rs`)
- **Wired into:** `NoiseGeneratorOctavesD.generateNoiseOctaves` (gated behind `-Dnukkit.native.worldgen=true`, **off by default**).
- **Why opt-in:** Bit-exact 0-ULP parity with `NoiseGeneratorImprovedD`. On ARM64 OpenJDK C2 it speeds up noise generation by ~`1.12×`, whereas x86_64 GraalVM JIT already matches or slightly edges out the native loop (~`0.300 ms` vs `0.328 ms`/chunk on Ryzen 9 9950X), so it stays opt-in.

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
- **JDK 22+** (tested on OpenJDK 25 & GraalVM CE 25)
- **Rust stable toolchain (`cargo` / `rustc`)** on Linux (`x86_64` / `aarch64`) or macOS (`arm64` / `x86_64`)

Run standard Maven packaging on JDK 22+:
```bash
mvn -B package
```
The `native-rust-jdk22` profile activates automatically on JDK 22+:
1. Runs `scripts/build-nukkit-native.sh` during `generate-resources`, producing a deterministic, path-remapped `libnukkit_native.{so,dylib}` at `target/classes/META-INF/native/nukkit/<os>-<arch>/`.
   - If `cargo` is not installed (or `NUKKIT_SKIP_NATIVE_BUILD=1` is set), the script logs a notice and exits `0` so pure-Java builds still succeed.
2. Compiles `src/main/java22` with `--release 22` into `target/classes/META-INF/versions/22`.
3. Packages both into the Multi-Release JAR.

### Running a Server with Rust FFM Enabled
Start Nukkit-MOT on **JDK 22+** with:
```bash
java --enable-native-access=ALL-UNNAMED -Dnukkit.native=true -jar Nukkit-MOT.jar
```
On startup, the server logs the detected ABI, hardware ISA capabilities, and active modules:
```text
[INFO] NukkitNative (Rust FFM) loaded: ABI=10 caps=[AVX2,AVX-512,AES-NI,SHA-NI,BMI2] active=[zlib,chunk,crypto,sim,astar]
```

### JVM Flags & Per-Module Kill-Switches

| Flag | Default | Description |
| :--- | :--- | :--- |
| `-Dnukkit.native=true` | `false` | Master opt-in switch. Must be `true` to load and enable any native module. |
| `-Dnukkit.native.zlib=false` | `true` (when master is on) | Disable `libdeflate` native Zlib compression/decompression. |
| `-Dnukkit.native.chunk=false` | `true` (when master is on) | Disable native chunk network encoding, compaction, repacking, biomes, heightmap & lighting. |
| `-Dnukkit.native.crypto=true/false` | Auto (`true` iff x86_64 `AES-NI + SHA-NI`) | Override fused RakNet AES-256 + SHA-256 (+ Zlib) encryption/decryption. |
| `-Dnukkit.native.sim=false` | `true` (when master is on) | Disable `NativeWorldMirror`, AABB clipping, and slender projectile sweep. |
| `-Dnukkit.native.astar=false` | `true` (when master is on) | Disable native off-heap A* in `WalkerRouteFinder`. |
| `-Dnukkit.native.worldgen=true` | `false` | Opt-in native Perlin octaves (beneficial on ARM64 C2; keep off on x86_64 GraalVM). |
| `-Dnukkit.native.explosion=true` | `false` | Opt-in native 1,352-ray DDA explosion marcher. |
| `-Dnukkit.native.loadOnly=true` | `false` | Load the library for unit tests without turning on runtime flags globally. |

---

## 4. Measured Performance Benchmarks

All benchmarks below were measured using **4-pass alternating ABBA runs** (`Java -> Native -> Native -> Java`) on bare-metal **AMD Ryzen 9 9950X (Linux x86_64)** running **GraalVM CE 25** (and cross-checked on **OpenJDK 25 C2**), with `0-ULP` parity assertions verified alongside every simulation kernel:

| Subsystem / Workload | Pure Java | Rust FFM (`ABI v10`) | Speedup | Main-Thread GC Alloc Delta |
| :--- | :---: | :---: | :---: | :---: |
| **Zlib compress (`ZlibThreadLocal`, 4–32 KiB packets, level 7)** | baseline | `libdeflate` SIMD | **2.1× – 2.6×** | Zero extra copies |
| **Zlib decompress (`ZlibThreadLocal`, 4–32 KiB packets)** | baseline | `libdeflate` SIMD | **1.8× – 2.2×** | Zero extra copies |
| **Chunk network serialization (`StateBlockStorage` V1..V16)** | baseline | SWAR/BMI2 single-pass | **2.2× – 3.4×** | Eliminates intermediate `BitArray`/palette scratch |
| **Chunk compaction (`StateBlockStorage.compress()`)** | baseline | Single-pass remap + pack | **2.4× – 3.8×** | Eliminates hash-map & grow reallocs |
| **2D -> 3D biome column packing (`fromBiomeColumns`)** | baseline | Rust direct bit-pack | **3.1×+** | Single output allocation |
| **Fused RakNet crypto (`AES-256-CTR/CFB8 + SHA-256 + Zlib`, AES-NI+SHA-NI)** | 3 separate passes | 1 fused native pass | **1.9× – 2.8×** | Eliminates intermediate `byte[]` buffers |
| **Slender projectile 10-substep sweep (256 arrows)** | `106.5 µs` | **`80.6 µs`** | **1.31×** | Skips empty-substep block lists |
| **Safe A* pathfinding (maze + cross-chunk + unreachable)** | `34.65 µs/search` | **`18.12 µs/search`** | **1.91×** (`-47%` CPU) | `-43.0%` (`1,968 -> 1,123 B`) |
| **Entity batch: 2,048 PrimedTNT (air + bounce + idle)** | `0.42–0.63 ms/tick` | **`0.31–0.33 ms/tick`** | **1.44× – 2.08×** | `-84.4%` (`63.0 -> 9.8 KiB/tick`) |
| **Entity batch: 2,048 Arrows/Snowballs/Potions/Tridents/WindCharges** | `1.55 ms/tick` | **`0.67–0.86 ms/tick`** | **1.80× – 2.35×** | `-92.6%` (`80.0 -> 5.9 KiB/tick`) |
| **Entity batch: 2,048 FallingBlocks (airborne)** | `0.41–0.63 ms/tick` | **`0.34 ms/tick`** | **1.22× – 1.96×** | `-99.6%` (`80.0 -> 0.35 KiB/tick`) |
| **Entity batch: 2,048 mixed 6-lane entities (`0-ULP` parity)** | `1.24–1.48 ms/tick` | **`1.02–1.08 ms/tick`** | **1.16× – 1.47×** | `-70.8%` (`95.0 -> 27.7 KiB/tick`) |

> **Honest Trade-Offs (Where Java JIT Still Wins):**
> - **Perlin Noise (`worldgen`) on x86_64 GraalVM:** GraalVM vectorizes Java's inner loop tightly (`~0.300 ms/chunk` vs `~0.328 ms/chunk` native), whereas ARM64 OpenJDK C2 gains ~`1.12×`. Kept opt-in (`-Dnukkit.native.worldgen=true`).
> - **Underground Stone Explosions (`explosion`):** Java's lazy ray sampling touches only ~450 cells (`~141 µs`) compared to eagerly staging a dense resistance grid (`~188 µs`). Kept opt-in (`-Dnukkit.native.explosion=true`).
> - **Pure Software Crypto (without AES-NI + SHA-NI):** JDK's AES intrinsic stays competitive unless hardware `AES-NI + SHA-NI` are both present, which is why `crypto` auto-gates on CPU capability bits.

---

## 5. Verification & Testing

1. **Rust unit tests (21 tests across `zlib`, `chunk`, `crypto`, `sim`, `worldgen`):**
   ```bash
   cd native/nukkit-native && cargo test --release --locked
   ```
2. **Java unit & parity suite (`NukkitNativeAccelTest` — runs both Java and Rust FFM paths side by side on JDK 22+, and skips native-only assertions gracefully on JDK 17/21):**
   ```bash
   mvn -B test -Dtest=NukkitNativeAccelTest
   ```
3. **Full pure-Java regression check (matching JDK 21 CI):**
   ```bash
   NUKKIT_SKIP_NATIVE_BUILD=1 mvn -B test
   ```
