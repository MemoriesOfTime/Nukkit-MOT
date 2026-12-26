---
name: add-block
description: Implement vanilla Minecraft blocks in Nukkit-MOT end to end — BlockID allocation, block classes and registration, block entities, random ticks, creative items, legacy item IDs, DataConvert runtime palettes, and alignment/regression checks. Use when adding, porting, or completing missing blocks or block variants, adding block-entity-backed blocks such as jigsaw/trial spawner/vault, or changing BlockID.java, Blocks.java, legacy_item_ids.json, or runtime_block_states_*.dat. Chinese triggers: 添加方块、补齐/移植方块、方块状态、方块实体、方块调色板、legacy item ID。
---

# Adding a Block to Nukkit-MOT

Deliver the complete chain: **identifier ↔ numeric ID ↔ Java class ↔ legacy item ↔ runtime states for every affected protocol**. Adding only a `BlockID` and a Java class does not make the block usable by clients.

## Required References

- Read [implementation patterns](references/implementation.md) before creating classes, state variants, or block entities.
- Read the [palette workflow](references/palette.md) before changing `legacy_item_ids.json`, DataConvert, or any palette.
- Load the project's `minecraft-nbt` skill when binary NBT inspection is necessary. Never read or write DAT/NBT files as text.

## Hard Rules

1. Establish the identifier, all variants, first supported protocol, states, and legacy meta before allocating an ID or writing a converter.
2. Use a current MOT block from the same family as the implementation template. EC, PNX, JE, and other projects are semantic references only; verify APIs and values against MOT and target-version vanilla data.
3. Keep each variant's ID, registration, item mapping, and palette consistent. Do not create duplicate classes for technical aliases or states already represented by another class.
4. Wire block entities, random ticks, creative inventory, recipes, interactions, and drops only when the block actually needs them. Do not add empty hooks or speculative extension points.
5. Generate palettes with DataConvert and verify every affected version. Never hand-edit binary DAT files or validate only the latest version.
6. Do not refactor neighboring families, regenerate unrelated protocol palettes, or commit changes unless requested.

## Workflow

### 1. Build a Block Matrix

Use a short table with one row per identifier:

```text
BlockID | first protocol | states / legacy meta | base class and family template | behavior | BlockEntity | random tick | creative / recipes
```

Determine whether each entry is an independent block, a state of an existing class, or a technical alias. Search current palettes, runtime item data, and `BlockID` first: if the identifier already has a numeric ID, reuse it. An external missing-block audit can seed the matrix, but every entry must be checked against current code and target-version vanilla data.

### 2. Define IDs and Implement Classes

- Allocate a contiguous, unused ID range for the family in `BlockID.java`; register each class at the corresponding slot in `Blocks.java` and follow the numeric comment convention.
- Select the base class according to solidity, transparency, meta storage, block entities, and actual behavior. `Block.init()` requires a public no-arg constructor; meta-backed classes also need an `(int meta)` constructor.
- Implement hardness, resistance, collision, support, drops, placement, interaction, and updates according to vanilla semantics. Override only real differences.
- Verify the default state and every valid meta through storage, palette, `toItem()`, and held-item round trips. Handle property order, bit widths, and non-power-of-two combinations as described in the implementation reference.

### 3. Wire Conditional Systems

- **Block entity:** implement `BlockEntityHolder<E>`, create the entity class, define its type in `BlockEntity.java`, and register it in `Server`. Close the loop for placement, loading, validity, saved NBT, and spawn NBT.
- **Random ticks:** add IDs that handle `BLOCK_UPDATE_RANDOM` to `Level.randomTickBlocks` and implement `onUpdate()`. Scheduled ticks do not use this array.
- **Availability:** check creative inventory, recipes, smelting, item form, and relevant events. Verify existing data instead of duplicating it.
- **Version resources:** inspect `runtime_item_states_<protocol>.json`, `creative_items.json`, and `data_driven_blocks_<protocol>.nbt`. For protocol or storage-schema upgrades, also inspect `leveldb_palette.nbt`, `STATE_VERSION`, and block-state updaters.
- **Cross-version behavior:** gate the first supported protocol. If an older version exposes only some states, override `isStateSupportedOn(GameVersion)` so older clients cannot receive unrenderable meta. Validate NetEase paths against their actual data.

### 4. Update Item and Palette Data

Follow the [palette workflow](references/palette.md) for `legacy_item_ids.json`, DataConvert `block_ids.csv`, state converters, generation, alignment checks, and MOT DAT updates. Palettes predating the block's first supported version must not contain it.

### 5. Verify from Focused to Broad

Cover default and all variant registrations, ID/item round trips, storage/palette round trips, placement, breaking, and applicable interactions. For block entities, also cover NBT save/load and the spawn compound.

Run from the Nukkit-MOT repository root:

```bash
mvn test -Dtest='<FocusedBlockTests>,RuntimeBlockStatesNewBlocksTest,BlockPaletteTest,ItemSupportedOnTest'
mvn test
```

Maintain expected state counts by protocol threshold in `RuntimeBlockStatesNewBlocksTest`. That test counts names only; it does not validate IDs, tag types, or runtime IDs. Use semantic `BlockPaletteTest` assertions for reverse mapping and fallback, `ItemSupportedOnTest` for item encoding across versions, and DataConvert's version-specific `CheckBlockStatesCount` gate. Do not add tests tied to DAT byte hashes or fixed row numbers.

Finally, use real clients to check placement, rendering, breaking, interaction, and persistence after rejoining. Cover at least the first and latest affected versions, sampling older and NetEase versions according to the change. Report any real-client coverage that remains unverified.

## Completion Criteria

- Every identifier in the matrix has an explicit implementation, with no ID conflict, missing registration, or duplicate class.
- Behavior, item data, version resources, block entities, and random ticks are complete where required.
- Every affected standard and NetEase palette passes version-specific alignment: exit code 0, not skipped, and zero misaligned or tag-type-mismatched states.
- Focused tests, palette regressions, and the full suite have actually run and passed; pre-existing failures are distinguished from new ones.
- Final MOT and DataConvert diffs contain no caches, temporary outputs, or unrelated changes. The final report lists verification commands, results, and remaining real-client gaps.
