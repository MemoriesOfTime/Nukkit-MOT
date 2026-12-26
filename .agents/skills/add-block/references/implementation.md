# Block Implementation Patterns

## 1. Find the Family Before Choosing a Base Class

Start with the closest behavioral implementation under `src/main/java/cn/nukkit/block/`, not merely a class with a similar name.

| Requirement | Common base class / interface |
|---|---|
| Solid, no meta | `BlockSolid` |
| Transparent, no meta | `BlockTransparent` |
| Solid with facing or other meta | `BlockSolidMeta` |
| Transparent with facing or other meta | `BlockTransparentMeta` |
| Slab / stairs / independent-ID wall | `BlockSlab` / `BlockStairs` / `BlockWallIndependentID` |
| Speleothem attachment, thickness, and growth | The current `BlockSpeleothem` family |
| Copper without extra state | The corresponding `BlockCopperBase` family base |
| Copper with extra state | An appropriate Meta base + `Oxidizable` / `Waxable` |
| Block entity | `BlockEntityHolder<E extends BlockEntity>` |
| Directional | `Faceable` plus the current family's placement logic |

Do not invent reference-project APIs such as `canProvideSupport()` or `canContainWater()`; first search for MOT's equivalent primitive. If a transparent block must persist meta, do not discard that state merely because plain `BlockTransparent` is easier to construct.

## 2. Classes, Constructors, and Registration

A basic class implements at least `getId()` and `getName()`. `Block.init()` creates default states reflectively: a public no-arg constructor is required, and meta prototype caching is enabled only when an `(int meta)` constructor exists. Meta-backed classes follow this two-constructor pattern:

```java
public class BlockExample extends BlockTransparentMeta {
    public BlockExample() {
        this(0);
    }

    public BlockExample(int meta) {
        super(meta);
    }

    @Override
    public int getId() {
        return EXAMPLE;
    }

    @Override
    public String getName() {
        return "Example Block";
    }
}
```

Register the class in `Blocks.java`:

```java
list[EXAMPLE] = BlockExample.class; // Numeric ID, following neighboring registrations
```

If a palette or versioned resource already assigns a numeric ID to the identifier, reuse it. Before creating a class, also determine whether an existing class plus meta should represent the entry. Mushroom stems, technical aliases, and legacy compatibility aliases do not automatically need separate classes.

## 3. Behavior and State

Compare each behavior with target-version vanilla semantics and the current MOT family:

- `getHardness()`, `getResistance()`, tool tier, breaking time, and drops;
- collision/bounding boxes, opacity, lighting, support, flammability, and water behavior;
- facing, click position, neighboring blocks, and player state in `place()`;
- interaction, event dispatch, and update types in `onActivate()` / `onUpdate()`;
- `getDrops()`, `toItem()`, item damage, and the embedded block state;
- every state transition for connections, oxidation, waxing, growth, or decay.

Add methods only for real behavior. Do not add `BlockEntityHolder` to blocks without block entities, add empty `onUpdate()` methods to blocks without random behavior, or duplicate implementations already inherited by MOT.

Verify update ordering for special structures. A multi-block object may need to write all parts with `update=false` and then issue neighbor updates, preventing orphan cleanup from running before the other half exists. Face-attached blocks need support checks and NORMAL-update handling. Stateful block items usually return to the default state, and blocks without vanilla loot must not automatically drop themselves.

For every meta-backed class, test `meta -> Block -> item/block state -> meta`. Losing meta in a constructor, returning the wrong fixed state from `toItem()`, or retaining an old mask at an array consumer can revert variants or corrupt item materials.

## 4. Properties and LevelDB State Serialization

When a block implements `BlockPropertiesHelper` / `BlockStorageContainer`, LevelDB prefers `getStateNbt()`. Handling only the runtime palette while ignoring disk state is incomplete.

- `BlockProperties` assigns bit offsets in constructor argument order. That order must match the palette's legacy-data bit layout.
- `BlockVault` orders direction, state, and ominous as `direction | state << 2 | ominous << 4`; use it as a bit-layout reference.
- Default property packing uses power-of-two widths. Radix-based combinations such as `BlockTrialSpawner`'s `state + 6 * ominous` (0–11) require a custom `getStateNbt()` following the current implementation, including correct persistence names, NBT tag types, and `LevelDBConstants.STATE_VERSION`.
- Override `isStateSupportedOn(GameVersion)` when an older protocol exposes only a subset of states. Never assume every version has the latest complete state set.
- Hardness, light, and similar values may be cached by ID. State changes do not automatically rebuild those global caches; inspect current `Block.init()` limitations before implementing state-dependent behavior.

Test `getStateNbt()`, LevelDB save/load, and runtimeId/hashId reverse mapping for every valid meta. Assert that no state falls back to `INFO_UPDATE`; testing only meta 0 is insufficient.

## 5. Copper Families

Use `BlockCopperGolemStatue`, `BlockChestCopper`, and their variants as references:

- Keep the complete `getCopperId(waxed, oxidizationLevel)` mapping in the base class.
- Non-waxed variants normally override only ID, name, oxidation stage, and color when necessary.
- Waxed variants return `true` from `isWaxed()`.
- Delegate interaction to the existing `Waxable` / `Oxidizable` defaults. IDs that oxidize randomly still need `Level.randomTickBlocks` registration.
- Preserve facing and other meta through every state conversion.

Reuse the closest existing family structure instead of copying identical logic into every variant.

## 6. Complete Block-Entity Lifecycle

A block implements `BlockEntityHolder<BlockEntityXxx>` and returns the registered class and type:

```java
@Override
public Class<? extends BlockEntityXxx> getBlockEntityClass() {
    return BlockEntityXxx.class;
}

@Override
public String getBlockEntityType() {
    return BlockEntity.XXX;
}
```

Complete all applicable steps:

1. Create the entity under `blockentity/` with a public `(FullChunk, CompoundTag)` constructor. Extend `BlockEntitySpawnable` when the client needs its NBT.
2. Implement `isBlockEntityValid()` and, for spawnable entities, `getSpawnCompound()`.
3. Define the type string in `BlockEntity.java`, matching vanilla or existing network data.
4. Call `BlockEntity.registerBlockEntity(...)` in `Server`'s block-entity registration section.
5. Place through `BlockEntityHolder.setBlockAndCreateEntity(...)`. Build an initial `CompoundTag` for item custom names or custom block data when needed. The helper rolls back the written block if entity creation fails.
6. Implement real defaults, persistence, and ticking in `initBlockEntity()` / `saveNBT()` / `onUpdate()`. Use `getBlockEntity()` for read-only interaction instead of accidentally creating an entity.
7. Verify creation on placement, restoration after chunk load, closure on an invalid block, and correct client spawn NBT.

**Check initialization order:** the `BlockEntity` base constructor calls `initBlockEntity()` before Java runs subclass field initializers. Do not let inline subclass defaults overwrite values just loaded from NBT. `BlockEntitySpawnable.initBlockEntity()` also calls `spawnToAll()` immediately. If the spawn compound depends on subclass fields that are not loaded yet, defer broadcasting until after loading, following `BlockEntityVault`, rather than mechanically calling `super`.

MOT's commonly used `CompoundTag` getters may not expose the default-value overloads found in reference projects. Check `contains()` for optional NBT and preserve numeric tag types.

## 7. Check Versioned Resources by Responsibility

| Resource | When to handle it |
|---|---|
| `runtime_item_states_<protocol>.json` | Source of runtime item mappings for new identifiers; an earlier protocol change may already provide entries, so verify before adding |
| `creative_items.json` | Required for creative-inventory visibility; do not duplicate existing entries |
| `data_driven_blocks_<protocol>.nbt` | Needed when the target protocol's StartGame data must include the vanilla block properties |
| `leveldb_palette.nbt` / `LevelDBConstants.STATE_VERSION` | Protocol or disk-state schema upgrades, not every ordinary block addition |
| Block-state updaters | Existing disk states need upgrading or renaming |
| Recipe / smelting data | Required by the block's actual purpose |

These resources and runtime palettes are separate chains. An entry in one file does not prove that the others are complete.

## 8. Current Implementation Templates

Read the full class and its tests for the relevant category:

| Category | Starting references |
|---|---|
| Stateless block | `BlockPackedIceBricks`, `BlockPolishedCalcite` |
| Slab / stairs / wall | `BlockSlabCalcite`, `BlockDoubleSlabCalcite`, `BlockStairsCalcite`, `BlockWallCalcite` |
| Complex properties / storage | `BlockVault`, `BlockTrialSpawner`, `BlockIcicle` |
| Jigsaw block entity | `BlockJigsaw`, `BlockEntityJigsaw` |
| Trial spawner / vault | Their corresponding Block and BlockEntity classes |
| Speleothem family | `BlockSpeleothem`, `BlockIcicle`, `BlockSulfurSpike` |
| Copper golem statue / copper chest | `BlockCopperGolemStatue`, `BlockChestCopper`, and variants |

These are entry points, not classes to copy wholesale. Confirm that their current behavior matches the new block's actual requirements. When a new class closely adapts another project, add the repository-required attribution in its class-level Javadoc.

## 9. MOT API and Verification Pitfalls

- Use the current `Block.place()` signature for click coordinates; do not copy another fork's `float` parameters.
- The block-entity validity method is `isBlockEntityValid()`, not the `isValidBlock()` found in some references.
- Follow neighboring code for numeric comments, imports, and Lombok. Do not reformat an entire file.
- `RuntimeBlockStatesNewBlocksTest` counts states by identifier only; add semantic palette assertions and the DataConvert alignment gate.
- Unit tests do not prove client rendering. Server registration, item mapping, palettes, creative inventory, and real clients are separate verification layers.
- Review and report MOT and DataConvert changes separately. Do not commit either repository unless requested.
