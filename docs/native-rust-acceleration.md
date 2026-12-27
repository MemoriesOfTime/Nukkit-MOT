# Optional Rust FFM Native Acceleration (`nukkit-native`)

Nukkit-MOT supports optional native acceleration backed by a self-contained Rust library (`native/nukkit-native`, compiled to `libnukkit_native.so` / `libnukkit_native.dylib` / `nukkit_native.dll`) invoked through the Java 22+ Foreign Function & Memory (FFM) API with `Linker.Option.critical(true)`.

> **Opt-in loading**
> - **Disabled by default:** servers run the exact existing pure-Java code unless explicitly started with `-Dnukkit.native=true`.
> - **JDK 17 / 21 safe:** FFM bindings live in `src/main/java22` and are packaged into `META-INF/versions/22` of the Multi-Release JAR only when building on JDK 22+. JDK 17 and JDK 21 builds and runtimes require **no Rust toolchain** and incur **zero overhead**.
> - **Fallback:** unsupported modules use the Java path. An unwinding Rust panic is caught at the C boundary and mapped to the return convention of that function. This does not provide transactional rollback or recover from a process abort.

---

## 1. Architecture, Security & Why FFM `critical(true)` Instead of JNI

Traditional JNI adds ~30–80 ns per call and forces either `GetPrimitiveArrayCritical` (which can pin the GC locker across threads) or heap-to-direct copies. JDK 22+ FFM with `Linker.Option.critical(true)` eliminates both bottlenecks for bounded, non-reentrant, allocation-free native kernels:

1. **Zero-copy heap & direct access:** Java `byte[]`, `int[]`, `long[]`, `float[]`, `double[]` arrays and direct Netty `ByteBuf.memoryAddress()` pointers are passed directly to Rust without copying or allocating intermediate direct buffers.
2. **Multi-Release JAR (`META-INF/versions/22`) dispatch:**
   - Base (`src/main/java`): `NukkitNative`, `NukkitNativeBackend` (pure Java 17 ABI contract where every method is wired to a live subsystem), `NukkitNativePlatform` (Java 17–21 stub + leak-free in-memory classloader fallback for exploded Surefire test directories), and `NativeWorldMirror`.
   - Java 22+ (`src/main/java22`): `NukkitNativePlatform` override and `NukkitNativeFfm` containing all `MethodHandle` downcalls and strict bounds + pairwise non-aliasing validation before every `critical(true)` call.
3. **Hardened private extraction & SHA-256 verification:** Bundled binaries under `META-INF/native/nukkit/<os>-<arch>/` are extracted into a user-private `0700` directory (`~/.cache/nukkit-native`, never shared world-writable `/tmp` filenames), rejecting symlinks (`NOFOLLOW_LINKS`) and verifying the full 32-byte `SHA-256` digest of any cached file before `SymbolLookup.libraryLookup`.
4. **ABI v16 & CPU capability handshake:** On startup, Java verifies `nukkit_native_abi_version() == 16`, reads the exported feature bitmask (`nukkit_native_features()`: `FEAT_ZLIB`, `FEAT_CHUNK`, `FEAT_CRYPTO`, `FEAT_SIM`, `FEAT_WORLDGEN`, `FEAT_NETWORK`, `FEAT_NBT`, `FEAT_VOXEL`), and probes hardware SIMD/crypto ISA extensions (`nukkit_native_cpu_caps()`: `AVX2`, `AVX-512`, `AES-NI`, `SHA-NI`, `BMI2`, `NEON`, `ARM-AES`, `ARM-SHA2`). `NukkitNativeFfm.CallSegments.bytesBase` caches base heap `MemorySegment`s across 63 thread-local slots (plus non-owning `WorldAddress` handles) and passes explicit integer byte offsets into Rust (`_at` entrypoints), eliminating `HeapMemorySegmentImpl.asSlice` and `MemorySegment.ofAddress` wrapper allocations (`0.0 B/op`).
5. **Deterministic off-heap lifecycle:** Long-lived native handles (per-session AES/SHA cipher states and per-world `NativeWorldMirror` instances) are freed deterministically on `disconnect()` / `Level.close()` and backed by a `java.lang.ref.Cleaner` safety net so off-heap memory never leaks.

---

## 2. Accelerated Subsystems (`ABI v16`)

### Module 1 — Zlib, SIMD `NBTIO` GZIP/ZLIB & Pure-Rust Snappy Compression, Zero-Copy `NetherNet` `64 KiB` Direct `ByteBuf` & Zero-TLS Stored Blocks (`native/nukkit-native/src/zlib.rs`)
- **Wired into:** `ZlibThreadLocal` (`deflate`, `deflateRaw`, `inflate`, `inflateRaw`), `NBTIO` (`writeZLIBCompressed*`, `writeGZIPCompressed*`, `writeNetworkGZIPCompressed*`, `compressGzip`, `decompressGzip`, `readCompressed(byte[])`, `readNetworkCompressed(byte[])`), `SnappyCompression` (`compress`, `compressPrefixed`, `decompress`), `NetherNetPlayerSession.sendPackets`, and `RakNetPlayerSession.sendPackets`.
- **Implementation:** Uses `libdeflater` (`libdeflate` C/SIMD kernel + PCLMULQDQ/PMULL CRC-32) for whole-buffer raw deflate, zlib-wrapped, and RFC 1952 GZIP streams, including `nukkit_gzip_uncompressed_len` (zero-slice RFC 1952 header/trailer inspector with `FEXTRA`/`FNAME`/`FCOMMENT`/`FHCRC` CRC16 validation and single-member guard that falls back cleanly on concatenated multi-member GZIP streams) so `NBTIO.readCompressed(byte[])` / `decompressGzip` decompresses in one native pass into an exact-sized `byte[]` without growing `ThreadCache.fbaos` (**1.54×** faster GZIP decompress, **4.58×** faster `NBTIO.writeZLIBCompressed`, **1.38×** faster `> 64 KiB` HD-skin player `.dat` GZIP writes without spawning `PGZIPOutputStream` tasks); pure-Rust `snap` (`BSD-3-Clause`, `ZLIB_FMT_SNAPPY = 3`, `nukkit_snappy_uncompressed_len`) for zero-JNI Snappy compression and decompression without `GetPrimitiveArrayCritical` or intermediate scratch copies; zero-copy direct Netty `ByteBuf` (`memoryAddress()`) outbound batch compression up to `64 KiB` in `NetherNetPlayerSession`; and a zero-TLS canonical 5-byte RFC 1951 stored-block fast path (`level == 0 && format == 0 && 1 <= len <= 32763`) for sub-threshold packets.
- **Safety:** Enforces strict `< maxSize` decompression guards across both Zlib and Snappy and falls back cleanly on oversized streams or corrupt input so exact `IOException` / `DataFormatException` behavior remains unchanged.

### Module 2 — Chunk BitArray, LevelDB `Data3d` & Section Storage I/O, `SubChunk` HeightMap & `xxHash64`, 3D Bitboard Anti-Xray, Whole-Column 3D Biomes, Blast-Resistance Unpacking, Compaction & Lighting (`native/nukkit-native/src/chunk.rs`)
- **Wired into:** `StateBlockStorage`, `PalettedBlockStorage`, `Data3dSerializer`, `SubChunkRequestProcessor`, `SubChunkPacket`, `XXHash64`, `LevelDBChunkSection`, `LevelDBChunk`, `Level` (`updateBlockLight`), `BlockEntityBeacon`, `Player` (`orderChunks`), `NetworkChunkSerializer`, `Explosion`.
- **Kernels:**
  - `chunk_write_storage_words`, `chunk_write_data3d_batch`, `chunk_read_data3d_batch`: single-call little-endian serialization of `StateBlockStorage` / `PalettedBlockStorage` bit-packed words & runtime palettes (**15.09×** faster on `V4` sections, `0 B` heap allocs) plus whole-column `DATA_3D` (`256` signed 16-bit heights + `24` 3D biome sections with automatic byte-exact `0xFF` `COPY_LAST_MARKER` deduplication, **5.12×** faster write with **`-79.3%` GC** and **1.29×–2.27×** faster read).
  - `chunk_project_subchunk_heightmap` & `hash_xxh64`: branchless 256-column sub-chunk relative height projection (`TOO_HIGH` / `TOO_LOW` / `HAS_DATA` with `0 B` heap allocation when out-of-range, paired with zero-allocation slice writes in `SubChunkPacket.putHeightMapData` for `v2192+`) and 4-lane unrolled `xxHash64` (`ClientBlobCache` content addressing, **5.10×** faster on `1 KiB`, `0 B` allocs).
  - `chunk_write_network_section_at` (plus static `ZERO_V2_WORD_BYTES` / `SOLID_V2_WORD_BYTES` 1,024-byte `SingletonBitArray` bulk writes and cold-column `BinaryStream` pre-reservation): zero-slice (`0 B` `asSlice`) single-pass V1..V16 cell extraction, first-use network palette remapping (preserving air at slot 0 and minimum V2 wire width), SWAR/BMI2 bit-packing, and ZigZag VarInt encoding directly at `stream.getCount()` inside `BinaryStream`'s backing `byte[]`.
  - `chunk_compute_hidden_ores_mask64` & `chunk_write_network_section_xray64_at` (opt-in `-Dnukkit.native.antixray3d=true`): builds `[u64; 64]` (`512 B`) 3D opaque and ore bitboards on the stack, masks interior ores (`1..14`) occluded on all 6 faces (`±X, ±Y, ±Z`), and encodes the obfuscated network section in a single zero-slice pass with zero heap allocations and without polluting the 1D section byte cache. When serialized standalone at `StateBlockStorage` level without cross-section `boundaryPlanes96`, `borderOpaqueDefault = false` treats section-boundary cells (`x/y/z ∈ {0, 15}`) as potentially exposed so legitimate ores on section faces are never falsely hidden (while callers holding all 6 neighboring section face planes can supply `boundaryPlanes96` for full cross-boundary occlusion).
  - `chunk_unpack_blast_resistances`: unpacks `4,096` canonical blast resistances directly from `V1..V16` `StateBlockStorage` words in `~2.3 µs/section` (**72.51×** faster than per-cell Java `Block` lookups, **`-99.96%` GC**), paired with a 16-slot `(WeakReference<StateBlockStorage>, version)` section cache in `ExplosionScratch`.
  - `chunk_write_biomes_3d_batch_at`: serializes all 24 3D biome sections (`-64..319`) of a chunk column in one zero-slice FFM call with automatic `0xFF` (`copy-previous`) reference deduplication across identical adjacent sections.
  - `chunk_read_words_le`, `chunk_repack_words`, `chunk_compact_section`: vectorized little-endian word loading, V1..V16 bit-width growth/repacking, and single-pass palette deduplication + minimum-width compaction for `StateBlockStorage.compress()`.
  - `chunk_pack_biome_columns_2d` & `chunk_write_paletted_section`: fast 2D-to-3D biome storage packing (`PalettedBlockStorage.fromBiomeColumns`) and identity palette serialization (`PalettedBlockStorage.writeTo`).
  - `chunk_scan_heightmap_section`, `chunk_populate_skylight`, `chunk_seed_blocklight`, `chunk_populate_blocklight`: top-down column bitmask heightmap scanning and nibble-packed skylight/blocklight seeding & BFS propagation for `LevelDBChunk`.
  - `chunk_update_block_light_local` (`ABI v16`, `Level.updateBlockLight`): dynamic runtime 3D block-light darkness-removal & multi-source repropagation BFS over a `3×3 × sec_span` (`48 × 112 × 48`) loaded `LevelDBChunk` window with transactional section-revision validation and pre-commit fallback (`-2`) when any light wave reaches outside the window (**2.79×** faster on 8-lamp redstone contraptions, **`-100%` GC**: `595.4 KiB -> 0.0 B`).
  - `chunk_check_palette_mask_box` (`ABI v16`, `BlockEntityBeacon`, `StateBlockStorage`): 3D palette-bitmask box validator across `V1..V16` with per-storage `(version, validMask64)` memoization for 4-tier beacon pyramids (`164` blocks across chunk boundaries) and sky-light columns (**1.80×** faster, `0.0 B`), paired with thread-private optimistic `StampedLock` word copies before entering `critical(true)` FFM.
  - `chunk_order_player_view` (`ABI v16`, opt-in `-Dnukkit.native.chunk.orderChunks=true`): zero-allocation spiral + 120-degree cone FOV chunk load/unload planner (`Player.orderChunks`) preserving exact `usedChunks` unload order.

### Module 3 — Fused RakNet Session Encryption (+ VarUInt Batch Frame Scan), NIST P-384 (`ES384` / `ECDH-SHA256`) Login Crypto & Hardware `SHA-NI` / AVX2 Skin Validation (`native/nukkit-native/src/crypto.rs`)
- **Wired into:** `RakNetPlayerSession` (`setEncryption`, `channelRead0`, `sendPacket`, `sendPackets`), `EncryptionUtils` (`verifyClientData`, `validateChain`, `getSecretKey`, `createHandshakeJwt`), and `Skin` (`isFullyTransparent`, `getContentFingerprint`).
- **Implementation:**
  - **Fused RakNet Wire Crypto + Decompress + Batch Frame Scan (`nukkit_cipher_compress_encrypt`, `nukkit_cipher_decrypt_verify_decompress_scan`):** Fuses Bedrock's `AES-256-CTR` / `AES-256-CFB8` stream cipher with the 8-byte `SHA-256(le64(counter) || payload || key)` trailer, `ZLIB`/`ZLIB_RAW`/`SNAPPY` (`0x01`)/`NONE` (`0xFF`) compression & decompression, and (for inbound encrypted batches up to `2,048 B` wire / `16 KiB` L1D scratch) post-login VarUInt batch frame & 10-bit packet header scanning (`Network.decodePrescannedBatchDirect`) into a single zero-slice FFM crossing — eliminating intermediate `packetBuffer` / `prefixedPayload` / `decompressed` `byte[]` copies and the second FFM scan call.
  - **Pure-Rust NIST P-384 (`secp384r1`) `ES384` Verify/Sign & Fused `ECDH + SHA-256` (`nukkit_crypto_es384_verify`, `nukkit_crypto_es384_sign`, `nukkit_crypto_p384_ecdh_sha256`):** Uses constant-time 64-bit Montgomery arithmetic (`p384` with `x86_64` `AVX2 + BMI2 + ADX` runtime dispatch, fat LTO, RFC 6979 deterministic signing, high-S normalization, and `zeroize` secret wiping). `EncryptionUtils` verifies JWS signatures directly inside reusable thread-local scratch **before** decoding Base64URL payloads from `ByteBuffer.wrap(msgBuf, ...)` without `String.substring` copies — accelerating `200 KiB` HD-skin `verifyClientData` by **1.40× – 1.41×** while cutting heap allocations by **`-89.04%` (`2.15 MiB -> 235.7 KiB`, `9.12×` less GC)** and full 3-cert login handshakes by **1.29×** (**`-57.6%` GC**).
  - **AVX2/SWAR RGBA Transparency & Hardware `SHA-NI` Skin Fingerprinting (`nukkit_rgba_is_fully_transparent`, `nukkit_crypto_skin_fingerprint_sha256`):** 64-byte unrolled AVX2 `_mm256_testz_si256` + 32-byte SWAR alpha scan accelerates `Skin.isFullyTransparent()` by **7.85×** (`12.99 -> 1.655 µs` on `256×256` HD skins, `0.0 B`), while single-call length-prefixed `SHA-256` cuts `Skin.getContentFingerprint()` allocations by **`-81.9%`** (`1,148 -> 208 B`).
- **Auto-gating:** Automatically enabled under `-Dnukkit.native=true` **only** when the CPU reports hardware `AES-NI + SHA-NI` (x86_64); on CPUs without hardware SHA-NI it stays off unless explicitly overridden with `-Dnukkit.native.crypto=true`. Custom/mock `Cipher` instances with non-standard IVs transparently stay on Java `Cipher`.

### Module 4 — Off-Heap `NativeWorldMirror`, Collision Clipping, Sweep-and-Prune, Slabs Raycast, Amanatides-Woo 3D DDA & Freshness-Validated A* (`native/nukkit-native/src/sim.rs`)
- **Wired into:** `Level` (lazy per-world mirror + unload/close invalidation), `Entity.move` (`sim_clip_aabb`), `EntitySlenderProjectile.move` (`sim_sweep_slender_projectile`), `WalkingSearch.run` / `WalkerRouteFinder` (opt-in `sim_astar_walker`), `CollisionHelper` (`sim_spatial_collide_pairs`, `sim_filter_colliding_boxes`, `sim_raycast_aabb_batch`, `sim_amanatides_woo_wall`), `BlockRedstoneWire` (`16`-state `POWER_OUTPUT_MASK` LUT + static face arrays, **1.50×–1.84×**), `BlockLiquid` (single-pass generation-stamped BFS), and `BlockHopper`/`BlockEntityHopper`/`BaseInventory`/`CrafterInventory` (**1.48×** active double-chest push, `-30.7%` GC).
- **Off-Heap `NativeWorldMirror`:** Lazily mirrors loaded `LevelDBChunkSection` layer-0 block classifications (`CELL_AIR`, `CELL_SOLID_STD`, `CELL_SOLID_ICE`, `CELL_SOLID_BLUE_ICE`, `CELL_PASSABLE_DRY`, `CELL_SPECIAL_FALLBACK`) into compact off-heap section storage keyed by `(cx, cz, sy)`. `LevelDBProvider.getMirroredChunkMutationEpoch()` advances strictly when an actually-mirrored chunk (`chunk.nativeMirrorNode != null`) is unloaded or replaced — eliminating `O(N)` full-map scans when unmirrored player chunks stream in/out (**132.15×** faster under heavy `/rtp` & flight streaming) — while `sim_world_sync_chunk_batch` synchronizes all 24 sections of a chunk in one FFM call under `StampedLock.tryOptimisticRead()` (**`-98.3%` GC**, `2,344 -> 40 B/chunk`) and local `O(9)` `3×3` invalidation avoids global `pruneGen++` cache resets. Every cell mutation bumps `StateBlockStorage.version` / `BaseFullChunk.getChanges()`.
- **Wired kernels:**
  - `sim_clip_aabb` (`Entity.move`) clips AABBs against mirrored solid blocks without allocations, preserving bitwise parity in both Y-X-Z and X-Z-Y order. For swept footprints up to 2×2 in one chunk, `ChunkColumn::small_box_is_clean` checks four column masks in `O(1)` within a single section. The grounded AABB shortcut clips `dy` to `+0.0` when a downward sweep starts exactly on the floor, reaches only the top floor layer and stays clear above it. `ChunkColumn::has_full_floor` requires full cubes under every touched column, including face-only contacts, even when the floor is in the section below the box.
  - `sim_sweep_slender_projectile` (`EntitySlenderProjectile.move`): 10-substep block-hit pre-sweep preserving exact entity-before-block collision priority.
  - `sim_astar_walker` (`WalkerRouteFinder.search`): off-heap A* pathfinding with exact `(gx, gy, gz)` goal termination, `< 0` fallback on budget exhaustion (preserving Java partial-path + `reachable = false` semantics), automatic primary-thread neighborhood sync, and strict background-thread chunk identity + revision/section-version validation under `readLock().tryLock()`.
  - `sim_spatial_collide_pairs` & `sim_filter_colliding_boxes` (`Level.findCollidingEntityPairs`, `Level.filterEntitiesIntersecting`, `CollisionHelper`): `O(N log N + K)` X-axis Sweep-and-Prune broadphase pair finder and single-AABB batch collision filter.
  - `sim_raycast_aabb_batch` is available via `CollisionHelper`. Projectile hit selection stays in Java. `sim_amanatides_woo_wall` traces a clear line of sight through the voxel mirror.
  - `sim_explosion_rays` (`Explosion.explodeA`, `-Dnukkit.native.explosion=true`, enabled by default): marches all `1,352` perimeter explosion rays across a stamped `32×32×32` dense resistance grid populated from `chunk_unpack_blast_resistances` with `0-ULP` parity and automatic `StateBlockStorage.version` invalidation across cascading TNT/bed chains.
  - `sim_liquid_flow_directions` (`BlockLiquid.getOptimalFlowDirections`): solves the `11×11` depth-4 optimal water/lava flow cost graph in Rust after immediate-neighbor `openMask`/`downMask` short-circuiting and reachable-half-plane frontier expansion.
  - `sim_match_inventory_slots` produces a 64-bit candidate mask for `BlockHopper.IHopper.pullItems`. Java still performs the transfer. With move listeners or an unavailable scan, Java considers every slot.

### Module 5 — Full Overworld (`OverworldClimate` + 3D Cave Biomes + `OverworldTerrain` + `PopulatorCaves` + `PopulatorOre`), Full `Nether` Generator & Opt-In Perlin Octaves (`native/nukkit-native/src/worldgen.rs`)
- **Wired into:** `OverworldClimate`, `BiomeSelector`, `OverworldTerrain.generate`, `Normal.generateChunk`, `PopulatorCaves.populate`, `OreType.spawn`, `Nether.generateChunk` (`-Dnukkit.native.terrain=true`, active by default when `-Dnukkit.native=true`), and `NoiseGeneratorOctavesD.generateNoiseOctaves` (opt-in `-Dnukkit.native.worldgen=true`).
- **`worldgen_overworld_climate_samples` & `worldgen_overworld_biomes_3d`:** Evaluates all `81` `9×9` `OverworldClimate` density samples (`6,804` 3D Perlin octaves) in one FFM call, and synthesizes all `256` surface biome columns plus `24` 3D cave biome sections (`LUSH_CAVES`, `DRIPSTONE_CAVES`, `DEEP_DARK`, seabed water column rules, and `-1` sparse copy-previous section deduplication) directly into `PalettedBlockStorage` bit-packed words (`0-ULP` parity).
- **`worldgen_overworld_terrain`:** Evaluates `depthRegion` (`NoiseGeneratorOctavesF`, 16 octaves), `main/min/maxLimitRegion` (`NoiseGeneratorOctavesD`, `8 + 16 + 16` octaves), 5×5 Gaussian biome elevation/variation smoothing, and `65,536`-block trilinear density interpolation in a single FFM call, writing directly into `LevelDBChunk` sections (`Empty`, `Filled`, `V1`, `V2`) with `0-ULP` block-for-block parity.
- **`worldgen_carve_caves` & `worldgen_ore_vein_coords`:** Runs the full `17×17` chunk neighborhood `PopulatorCaves` worm carver (`java.util.Random` 48-bit LCG + `MathHelper.SIN_TABLE` + covered-biome surface rules + upper-sky empty-chunk skipping) in **3.83×** less time (**`-83.9%` GC**), and generates `OreType.spawn` ellipsoid capsule coordinates with a stack bitset that deduplicates ~85% redundant block reads (**3.22×** faster, `0` FFM allocations).
- **`worldgen_nether_chunk`:** Fuses 2D `ClimateNoise` (`temperature` + `humidity`), 3× 4-octave 3D `SimplexF` (`8×8×126`, `4×4×126`, `16×16×126` left-to-right `f32` sum), exact iterative `NukkitRandom.nextBoundedInt(6)` ceiling depths, 8 paletted `StateBlockStorage` sections, 2D/3D biomes, and lava `blockLight = 15` nibbles in one FFM call (**1.37×** faster).

### Module 6 — Zero-Allocation Binary Minecraft NBT Transcoder, Tape Parser & Validator (`native/nukkit-native/src/nbt.rs`)
- **Wired into:** `NBTIO` (`transcode`, `transcodeLeToNetwork`, `transcodeNetworkToLe`, single-root `read` above `minTapeBytes`, and opt-in `-Dnukkit.native.nbt.readAll=true` streaming multi-root `readAll`) and `BlockEntitySerializer.loadBlockEntitiesNetworkBytes`.
- **`nbt_transcode` & `nbt_parse_tape_at` (`ABI v16`):** Directly transcodes, validates, or parses single and concatenated multi-root binary NBT streams across `LITTLE_ENDIAN`, `BIG_ENDIAN`, Bedrock `NETWORK` (`VarInt` / `ZigZag32` / `ZigZag64`), and `NETWORK_BE` formats with strict 5th-byte VarInt overflow validation, `512`-level recursion guard, 64-bit FNV-1a duplicate-key bloom detection, and ASCII tag-name interning (`NBTTagNameInterner`).

### Module 7 — 3D Bit-Voxel Flood-Fill & 2D Chamfer `(2, 3)` Distance Engine (`native/nukkit-native/src/voxel.rs`)
- **Wired into:** `Level.buildVoxelTerrainProfile` and `CollisionHelper.buildVoxelTerrainProfileNative`.
- **`voxel_build_terrain_profile`:** Stamp-reused zero-allocation thread-local workspace performing three 3D 6-neighbor BFS flood-fills (captured terrain + wild foliage propagation, open border water, exterior subterranean air) plus a 2-pass 2D Chamfer `(2, 3)` octagonal distance transform over arbitrary `sx × sy × sz` voxel blueprints.

### Module 8 — Inbound `BatchPacket` VarUInt Scanner, Batch `PlayerAuthInputPacket` Decoder (`inbound`, Default On) & Opt-In Outbound SoA Packet Encoders (`native/nukkit-native/src/network.rs`)
- **Wired into:** `Network.processBatchMeasured` & `PlayerAuthInputPacket` (`-Dnukkit.native.inbound=true`, active by default when `-Dnukkit.native=true`), plus `PacketBatcher` and `Binary.writeMetadata` (opt-in `-Dnukkit.native.network=true`).
- **Inbound kernels (`inbound`):** `net_scan_varuint_batch` scans all VarUInt frame lengths and 10-bit packet headers (`header & 0x3FF`) of a decompressed `BatchPacket` (`>= 160 B`, up to `1,024` packets) in one zero-slice FFM call, and `net_decode_player_auth_input_batch` decodes up to `64` `PlayerAuthInputPacket` movement frames per call across `v1_16_100..v1_26_70+` (including `v2168` `VarInt[]` actions & paired bools and `v2192+` single bools, **1.54× – 1.59×** faster batch processing, falling back cleanly to `pk.decode()` on ticks carrying `itemUseTransaction` / `itemStackRequest` / `blockActions`).
- **Outbound kernels (`network`, opt-in):** `net_encode_move_delta_batch` (protocol buckets `0/1/2` across `v1_16_100..v1_26_70+`), `net_encode_move_abs_batch`, `net_encode_motion_batch` (buckets `0/1`), `net_frame_varuint_slices`, and `net_encode_entity_metadata` (encodes all 8 scalar/vector/UTF-8 metadata types across `v1_19_50_20..v1_26_70+` including the `v1_26_40+` extra type byte, falling back cleanly on `DATA_TYPE_NBT`).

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
[INFO] NukkitNative (Rust FFM) loaded: ABI=16 caps=[AVX2,AVX-512,AES-NI,SHA-NI,BMI2] active=[zlib,chunk,crypto,sim,terrain,explosion,inbound,nbt,voxel]
```

### JVM Flags & Per-Module Kill-Switches

| Flag | Default | Description |
| :--- | :--- | :--- |
| `-Dnukkit.native=true` | `false` | Master opt-in switch. Must be `true` to load and enable any native module. |
| `-Dnukkit.native.zlib=false` | `true` (when master is on) | Disable `libdeflate` native Zlib & direct `NetherNet` `ByteBuf` compression/decompression. |
| `-Dnukkit.native.chunk=false` | `true` (when master is on) | Disable native chunk network encoding, compaction, repacking, 24-section 3D biomes, blast-resistance unpack, heightmap & lighting. |
| `-Dnukkit.native.crypto=true/false` | Auto (`true` iff x86_64 `AES-NI + SHA-NI`) | Override fused RakNet AES-256 + SHA-256 (+ Zlib) encryption/decryption. |
| `-Dnukkit.native.sim=false` | `true` (when master is on) | Disable `NativeWorldMirror`, AABB clipping, slender projectile sweep, spatial SAP, Slabs raycast, 3D DDA, liquid flow solver & hopper slot matcher. |
| `-Dnukkit.native.astar=true` | `false` | Opt-in native off-heap freshness-validated A* in `WalkingSearch` / `WalkerRouteFinder`. |
| `-Dnukkit.native.chunk.orderChunks=true` | `false` | Opt-in native `Player.orderChunks` spiral + 120-degree FOV planner (`ABI v16`). |
| `-Dnukkit.native.nbt.readAll=true` | `false` | Opt-in native binary tape parser (`nbt_parse_tape_at`) for multi-root `NBTIO.readAll` (`-24.5%` GC). |
| `-Dnukkit.native.terrain=false` | `true` (when master is on) | Disable fused Overworld (`OverworldClimate`, 3D cave biomes, `OverworldTerrain`, `PopulatorCaves`, `PopulatorOre`) & `Nether` native generators. |
| `-Dnukkit.native.explosion=false` | `true` (when master is on) | Disable palette-level blast-resistance unpacking & native 1,352-ray 3D `Explosion.explodeA` marcher. |
| `-Dnukkit.native.inbound=false` | `true` (when master is on) | Disable zero-slice inbound `BatchPacket` VarUInt frame scanning & batch `PlayerAuthInputPacket` decoding in `Network.processBatchMeasured`. |
| `-Dnukkit.native.nbt=false` | `true` (when master is on) | Disable zero-allocation binary `NBTIO.transcode*` (`LE <-> BE <-> Network`) kernel. |
| `-Dnukkit.native.voxel=false` | `true` (when master is on) | Disable 3D bit-voxel flood-fill & 2D Chamfer `(2, 3)` terrain morphology engine. |
| `-Dnukkit.native.antixray3d=true` | `false` | Opt-in 3D 6-neighbor `[u64; 64]` bitboard Anti-Xray section obfuscation (`8.28×` faster than Java 3D neighbor scan; treats section boundary faces as exposed when serialized standalone without `boundaryPlanes96`). |
| `-Dnukkit.native.network=true` | `false` | Opt-in `PacketBatcher` SoA batch movement/motion encoding & pre-encoded slice VarUInt framing. |
| `-Dnukkit.native.worldgen=true` | `false` | Opt-in standalone `NoiseGeneratorOctavesD` Perlin octaves (beneficial on ARM64 C2). |
| `-Dnukkit.native.loadOnly=true` | `false` | Load the library for unit tests without turning on runtime flags globally. |

---

## 4. Historical kernel benchmarks (ABI v16)

These figures predate the latest upstream integration. They measure isolated workloads and should not be used to predict tick time on this revision.

All benchmarks below were measured using **4-pass alternating ABBA runs** (`Java -> Native -> Native -> Java`) on bare-metal **AMD Ryzen 9 9950X (Linux x86_64)** running **GraalVM CE 25.6.5.1** (and cross-checked on **OpenJDK 25 C2**), with `0-ULP` and wire-byte parity assertions verified alongside every kernel:

| Subsystem / Workload | Pure Java | Rust FFM (`ABI v16`) | Speedup | Main-Thread GC Alloc Delta |
| :--- | :---: | :---: | :---: | :---: |
| **`NativeWorldMirror` 64-cluster check after unmirrored chunk unload (`3,072` mirrored chunks)** | `5.523 µs` | **`0.042 µs`** (`0.041 µs` best) | **132.15× – 134.7×** (`-99.24%` CPU) | `0.0 B` (+ **`-98.3%`** sync GC: `2,344 -> 40 B/chunk`) |
| **Explosion section blast-resistance unpack (`4,096` cells, `V1..V16`)** | `172.12 µs` | **`2.37 µs`** (`2.22 µs` best) | **72.51× – 74.35×** (`-98.6%` CPU) | **`-99.96%`** (`200,704 -> 72.5 B`) |
| **Mega-warehouse hopper (`54`-slot double chest -> `5`-slot hopper tick)** | `9.62 µs` | **`0.371 µs`** (`0.206 µs` best) | **25.97× – 42.83×** (`-96.1%` CPU) | **`-100%`** (`11,226 -> 0.0 B`) |
| **LevelDB `StateBlockStorage.writeToStorage` (`12`-state `V4` section, `512` words)** | `2.526 µs` | **`0.167 µs`** (`0.163 µs` best) | **15.09× – 15.50×** (`-93.4%` CPU) | `0.0 B` |
| **3D 6-Neighbor Anti-Xray section write (`16×16×16`, opt-in `antixray3d`)** | `124.02 µs` | **`14.98 µs`** (`13.20 µs` best) | **8.28× – 9.39×** (`-87.9%` CPU) | **`-99.95%`** (`2,489 -> 0.1 B`) |
| **HD `Skin.isFullyTransparent()` (`256×256` RGBA, `262 KiB`, AVX2 `_mm256_testz_si256`)** | `12.990 µs` | **`1.655 µs`** (`1.645 µs` best) | **7.85×** (`-87.3%` CPU) | `0.0 B` |
| **Spatial Sweep-and-Prune broadphase (`256` dense entities)** | `40.72 µs` | **`5.76 µs`** (`5.69 µs` best) | **7.07×** (`-85.9%` CPU) | `0.0 B` |
| **LevelDB `Data3dSerializer.serialize` (`24` 3D biome sections + `0xFF` dedup)** | `8.690 µs` | **`1.697 µs`** (`1.671 µs` best) | **5.12× – 5.20×** (`-80.5%` CPU) | **`-79.3%`** (`713.1 -> 147.8 B`) |
| **`XXHash64` (`ClientBlobCache` `1 KiB` subchunk blob)** | `0.523 µs` | **`0.102 µs`** (`0.101 µs` best) | **5.10× – 5.18×** (`-80.4%` CPU) | `0.0 B` |
| **`48 KiB` direct `ByteBuf` multi-chunk burst `deflate` lvl 6 + multi-fragment `inflate`** | `1,849.68 µs` | **`401.70 µs`** (`397.38 µs` best) | **4.60× – 4.65×** (`-78.3%` CPU) | Zero intermediate heap `byte[]` |
| **`NBTIO.writeZLIBCompressed` (`32 KiB` compound tag, `DEFAULT_COMPRESSION` lvl 6)** | `1,281.19 µs` | **`279.84 µs`** (`279.39 µs` best) | **4.58× – 4.59×** (`-78.2%` CPU) | `1.2 B/op` (eliminates `DeflaterOutputStream`) |
| **Binary NBT transcode (`32` chest/furnace tiles `LE -> Network`)** | `51.39 µs` | **`11.51 µs`** | **4.47×** (`-77.6%` CPU) | **`-89.2%`** (`132.6 -> 14.3 KiB`, `9.3×` less GC) |
| **Uniform `SingletonBitArray` 24-section column (`ZERO_V2_WORD_BYTES` / `SOLID_V2_WORD_BYTES`)** | `16.90 µs` | **`3.704 µs`** | **4.20× – 4.56×** | `0.0 B` (universal bulk `1,024 B` copy) |
| **Overworld `PopulatorCaves` (`17×17` chunk neighborhood)** | `815.96 µs/chunk` | **`213.32 µs/chunk`** (`208.87 µs` best) | **3.83× – 3.88×** (`-73.9%` CPU) | **`-83.9%`** (`53.5 -> 8.6 KiB`) |
| **`NetherNet` `16 KiB` zero-copy direct `ByteBuf` (`deflate` lvl 6)** | `427.03 µs/batch` | **`125.96 µs/batch`** (`121.79 µs` best) | **3.39× – 3.46×** (`-70.5%` CPU) | Zero intermediate heap `byte[]` |
| **Overworld `PopulatorOre` (all `11` vanilla ore veins/chunk)** | `1,142.83 µs/chunk` | **`355.18 µs/chunk`** (`351.73 µs` best) | **3.22×** (`-68.9%` CPU) | `24.0 B/chunk` (`0` FFM allocs) |
| **Full Overworld chunk (`Climate` + 3D cave biomes + `Terrain` + `Caves` + `11` `Ores`)** | `5,701.8 µs/chunk` | **`1,990.7 µs/chunk`** | **2.86×** (`Normal.generateChunk` **2.63×**: `3.74 -> 1.42 ms`) | **`-62.1%`** (`69.0 -> 26.1 KiB`) |
| **Runtime 3D Block-Light BFS (`8`-emitter redstone contraption toggle, `ABI v16`)** | `1,290.3 µs` | **`466.8 µs`** (`462.4 µs` best) | **2.76× – 2.79×** (`-63.8%` CPU) | **`-100%`** (`595.4 KiB -> 0.0 B`) |
| **Pure-Rust `Snappy` direct decompress (`16 KiB` batch vs JNI scratch)** | `22.245 µs` | **`8.715 µs`** (`8.680 µs` best) | **2.55×** (`-60.8%` CPU) | Zero JNI `GetPrimitiveArrayCritical` |
| **4-Tier cross-chunk `BlockEntityBeacon` pyramid (`164` blocks + sky column, `ABI v16`)** | `20.03 µs` | **`11.30 µs`** (`10.62 µs` best) | **1.77× – 1.89×** (`-43.6%` CPU) | `0.0 B` (`chunk_check_palette_mask_box`) |
| **`BlockRedstoneWire.getWeakPower` (`20` queries across 4 dust topologies, `ABI v16`)** | `8.69 µs` | **`5.66 µs`** (`4.62 µs` best) | **1.53× – 1.88×** (`-34.9%` CPU) | `0.0 B` (16-state LUT + static faces) |
| **Chunk compaction (`StateBlockStorage.compress()`)** | baseline | Single-pass remap + pack | **2.4× – 3.8×** | Eliminates hash-map & grow reallocs |
| **Chunk network serialization (`StateBlockStorage` V1..V16)** | baseline | SWAR/BMI2 single-pass | **2.2× – 3.4×** | Eliminates intermediate `BitArray`/palette scratch |
| **2D -> 3D biome column packing (`fromBiomeColumns`)** | baseline | Rust direct bit-pack | **3.1×+** | Single output allocation |
| **Fused RakNet crypto (`0xFE + Zlib/Snappy + AES-256 + SHA-256`, AES-NI+SHA-NI)** | 3 separate passes | 1 fused native pass | **1.44× – 2.8×** (`Snappy` `7.93 -> 5.49 µs`) | Direct write into pooled Netty `ByteBuf` |
| **Whole-column 24-section 3D Biomes (`NetworkChunkSerializer`)** | `10.37 µs/chunk` | **`6.43 µs/chunk`** (`6.30 µs` best) | **1.61× – 1.68×** (`-38.0%` CPU) | **`-44.9%`** (`145.1 -> 80.0 KiB`) |
| **Batch 3D Slabs hitbox raycast (`64` history boxes)** | `0.524 µs` | **`0.327 µs`** | **1.60×** (`-37.6%` CPU) | Zero heap copies |
| **Inbound `Network.processBatch` (`16× PlayerAuthInputPacket`, `v2192+` / `1.26.60+`)** | `4.538 µs` | **`2.949 µs`** (`2.848 µs` best) | **1.54× – 1.59×** (`-35.0%` CPU) | Zero frame `byte[]` slice copies |
| **`NBTIO.decompressGzip` (`32 KiB` GZIP + RFC 1952 `ISIZE`/`FHCRC` + PCLMULQDQ CRC-32)** | `37.257 µs` | **`24.167 µs`** (`23.957 µs` best) | **1.54× – 1.56×** (`-35.1%` CPU) | Exact output allocation, `0` `fbaos` growth |
| **Cold 24-section `V4` terrain column (`chunk_write_network_section_at`, zero-slice FFM)** | `119.28 µs` | **`85.81 µs`** (`85.30 µs` best) | **1.39× – 1.40×** (`-28.1%` CPU) | `0` `MemorySegment.asSlice` allocs |
| **NIST P-384 `EncryptionUtils.verifyClientData` (`200 KiB` HD skin `ES384` JWT)** | `1,555.06 µs` | **`1,110.57 µs`** (`1,062.11 µs` best) | **1.40× – 1.41×** (`-28.6%` CPU) | **`-89.04%`** (`2.15 MiB -> 235.7 KiB`, `9.12×` less GC) |
| **NIST P-384 3-cert `validateChain` + `ECDH-SHA256` `getSecretKey` + `createHandshakeJwt`** | `3,881.48 µs` | **`2,997.91 µs`** (`2,996.56 µs` best) | **1.29×** (`-22.8%` CPU) | **`-57.6%`** (`559.2 -> 236.9 KiB`, `0` `SunEC BigInteger`) |
| **`Skin.getContentFingerprint()` (`64×64` standard / `256×256` HD skin, `SHA-NI`)** | `6.566 µs` | **`6.352 µs`** | **1.03×** | **`-81.9%`** (`1,148 -> 208 B`, `0` `ByteBuffer` allocs) |
| **`NBTIO.compressGzip` / `writeGZIPCompressed` (`~72 KiB` HD-skin `128×128` player `.dat`)** | `145.60 µs` | **`105.34 µs`** (`104.31 µs` best) | **1.38× – 1.40×** (`-27.7%` CPU) | In-thread SIMD `libdeflate` (no `PGZIP` tasks) |
| **Liquid optimal flow solver (`11×11` depth-4 ledge & sheet)** | `0.380 µs` | **`0.269 µs`** (`0.260 µs` best) | **1.41× – 1.44×** (`-29.2%` CPU) | Zero `Long2ByteOpenHashMap` allocs |
| **`NetherNet` `16 KiB` zero-TLS stored block (`NO_COMPRESSION` lvl 0)** | `1.967 µs/batch` | **`1.379 µs/batch`** | **1.43×** (`-29.9%` CPU) | Zero `Deflater` / heap copy |
| **Full `Nether.generateChunk` (`3×` 3D `SimplexF` + biomes + lava light)** | `6,003.2 µs/chunk` | **`4,397.9 µs/chunk`** (`4,391.9 µs` best) | **1.37×** (`-26.7%` CPU) | **`-18.7%`** (`27.9 -> 22.7 KiB`) |
| **`SubChunkRequestProcessor.computeHeightMap` (`24`-section column)** | `6.906 µs` | **`5.187 µs`** (`5.137 µs` best) | **1.33×** (`-24.9%` CPU) | `0.0 B` on `TOO_HIGH` / `TOO_LOW` |
| **Slender projectile 10-substep sweep (`256` arrows)** | `106.5 µs` | **`80.6 µs`** | **1.31×** | Skips empty-substep block lists |
| **LevelDB `Data3dSerializer.deserialize` (`24` 3D biome sections)** | `2.953 µs` | **`2.289 µs`** (`1.302 µs` best) | **1.29× – 2.27×** (`-22.5%` CPU) | Single native unpack pass |
| **3D Voxel morphology (`64×48×64 = 196,608` voxels, 3× BFS + 2D Chamfer)** | `927.3 µs` | **`764.8 µs`** (`756.4 µs` best) | **1.21× – 1.24×** (`-17.5%` CPU) | **`-99.984%`** (`3.07 MiB -> 504 B`, `6,388×` less GC) |

> **Honest Trade-Offs (Where Java JIT Stays Default):**
> - **Standalone Perlin Octaves (`-Dnukkit.native.worldgen=true`):** While fusing the entire `65,536`-block `OverworldTerrain.generate` pipeline (`terrain`, enabled by default) wins by **1.70×** whole-chunk (**>3.2×** terrain stage), isolated small octave calls on x86_64 GraalVM already vectorize tightly (`~0.300 ms` vs `~0.328 ms`), so standalone `worldgen` remains opt-in for ARM64 C2.
> - **Polymorphic `List<DataPacket>` marshaling (`-Dnukkit.native.network=true`):** The Rust SoA batch encoder processes 256 pre-packed movement rows in `< 1.5 µs`, whereas extracting fields from 256 polymorphic Java `DataPacket` objects into temporary SoA arrays adds marshaling overhead; kept opt-in so callers with direct SoA buffers or unpooled codecs can enable it explicitly.
> - **Pure Software Crypto (without AES-NI + SHA-NI):** JDK's AES intrinsic stays competitive unless hardware `AES-NI + SHA-NI` are both present, so `crypto` auto-gates on CPU capability bits.

---

## 5. Verification & Testing

1. **Rust crate unit tests (45 tests across `zlib`, `chunk`, `crypto`, `sim`, `worldgen`, `network`, `nbt`, `voxel`):**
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
