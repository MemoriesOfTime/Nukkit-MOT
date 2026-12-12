# Legacy Items and Runtime Palettes

Block registration lets the server resolve a numeric ID. Clients also need consistent legacy item mappings and protocol-specific palettes to render, place, and reverse-resolve the block.

## 1. Legacy Item ID

Add the namespaced identifier to MOT's `src/main/resources/legacy_item_ids.json`:

```json
"minecraft:example_block": -1039
```

Under the current `Item.getBlockItem` rule, a `blockId > 255` uses the negative item ID `legacy_id = 255 - blockId`. Check that the mapping does not already exist or conflict with another identifier; do not copy values blindly from another project. Low IDs, technical aliases, and special mappings must follow MOT's current family entries and loading code rather than this formula.

## 2. DataConvert IDs and Converters

Use a [DataConvert](https://github.com/MemoriesOfTime/DataConvert) checkout. Run the following setup from the Nukkit-MOT repository root. `DATA_CONVERT` is mandatory, so no particular parent directory or checkout name is assumed:

```bash
: "${DATA_CONVERT:?Set DATA_CONVERT to the DataConvert repository root}"
CACHE="$PWD/.agents/skills/add-block/.cache/dataconvert"
```

The cache is absolute and belongs to this skill's Git-ignored `.cache` directory. Pass `-Ddataconvert.cache.dir="$CACHE"` to every command that may access external data; do not write downloads into DataConvert's own `cache/`. When local data checkouts are available, use DataConvert's current `nukkitmot.dir` / `bindata.dir` options to avoid duplicate downloads.

1. Map the numeric ID to the identifier in DataConvert's `src/main/resources/block_ids.csv`.
2. Register a converter in `RuntimeBlockStateConvertOld.java`'s `dataConvertMap`, reusing a family implementation from `convert/data/`.
3. Select converters by vanilla block state, not Java base class:

| Vanilla state | Converter reference |
|---|---|
| Stateless | `BlockEmptyStatesDataConvert` |
| Slab / double slab | `BlockSlabDataConvert` / `BlockDoubleSlabDataConvert` |
| Stairs | `BlockStairsDataConvert` |
| Door / trapdoor / fence gate | The corresponding Door / Trapdoor / FenceGate converter |
| Wall | `BlockWallDataConvert` |
| Log / stripped log | The corresponding Log / StrippedLog converter |
| Direction, waterlogging, connections, or custom state | The closest family-specific converter |

A converter must preserve the target version's complete `name`, `states`, `runtimeId`, numeric `id`, and legacy `data`. NBT tag types are part of state identity: byte, short, int, and long are not interchangeable. Never infer meta from palette order or apply an empty-state converter to a stateful block. If source data has an incorrect ID, correct it explicitly in the family converter and record the evidence.

## 3. Add a Block to Existing Protocol Palettes

`RuntimeBlockStateConvertOld` accepts one or more versions; prefix NetEase versions with `netease:`. Pass only versions in which the block exists and whose data needs updating:

```bash
(
  cd "$DATA_CONVERT"
  mvn compile exec:java \
    -Ddataconvert.cache.dir="$CACHE" \
    -Dexec.mainClass="cn.lanink.dataconvert.convert.RuntimeBlockStateConvertOld" \
    -Dexec.args="<protocol> [netease:<protocol> ...]"
)
```

Outputs are written under DataConvert's `src/main/resources/`:

- `Target_Data/new/runtime_block_states_<protocol>.dat`
- `Target_Data/new/runtime_block_states_netease_<protocol>.dat` for NetEase
- `Target_Data/vanilla_palette_<protocol>.nbt` and other generator reference outputs

Inspect DataConvert's `git status` and the generated files. Do not overwrite every palette with a wildcard or include unrelated generated files in the change.

## 4. Alignment Gate

After comparing the outputs, place the DAT files generated for this task back into DataConvert's `Target_Data/`, then verify each version:

```bash
(
  cd "$DATA_CONVERT"
  mvn compile exec:java \
    -Ddataconvert.cache.dir="$CACHE" \
    -Dexec.mainClass="cn.lanink.dataconvert.utils.CheckBlockStatesCount" \
    -Dexec.args="<protocol> [netease:<protocol> ...]"
)
```

Omit `exec.args` to check every DAT. Success requires exit code 0, zero misaligned entries, zero NBT tag-type mismatches, and coverage of the new identifier's states. Version-specific runs do not necessarily print the literal `PASS`; do not use that string as the only criterion.

- A skipped check (internal result `SKIPPED`) means no authoritative baseline was available. It is not a pass even when the process exits 0; provide the baseline or report the version as unverified.
- Entries outside the vanilla palette only produce warnings, but the server discards them. Any such warning for a new entry still requires a fix.
- Equal state counts are insufficient. Every `runtimeId` must point to the identical `name + states` in the vanilla palette.

Only after alignment succeeds, copy the **affected DAT versions** into MOT's `src/main/resources/`. These are binary NBT files; do not edit them with text tools. Use the project's `minecraft-nbt` skill for inspection.

## 5. Generate a Palette for a New Protocol Version

Upgrading from an old protocol to a new one uses a different entry point:

```bash
(
  cd "$DATA_CONVERT"
  mvn compile exec:java \
    -Ddataconvert.cache.dir="$CACHE" \
    -Dexec.mainClass="cn.lanink.dataconvert.convert.RuntimeBlockStateConvert" \
    -Dexec.args="<old-protocol> <target-protocol>"
)
```

This entry point upgrades old entries, matches target-version states, and generates the standard `vanilla_palette`. It does not automatically add every new block. If the log says an old entry lacked newly introduced state keys and received values from the first same-name variant, review every default instead of ignoring the warning. New target-version identifiers still require explicit additions and the same alignment gate.

NetEase palettes have different sources and generation paths. Follow the current dedicated methods only when the task includes a new NetEase version; never rename standard output and treat it as NetEase data.

## 6. Data Delivery Checklist

- MOT and DataConvert agree on IDs, identifiers, and legacy data.
- The block is absent before its first supported version and complete from that version onward.
- Every affected standard version and every intentionally modified NetEase version passes alignment.
- MOT palette tests, block behavior tests, and the full suite have run. Any missing real-client verification is reported explicitly.
- Final diffs contain only the target blocks and required data, with no temporary output, cache, or unrelated version files.
