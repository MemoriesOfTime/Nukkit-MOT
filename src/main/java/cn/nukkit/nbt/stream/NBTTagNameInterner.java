package cn.nukkit.nbt.stream;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicReferenceArray;

/**
 * Collision-safe, bounded tag-name interner for NBT deserialization.
 * <p>
 * Standard Bedrock and Nukkit tag names live in an immutable open-addressed table backed
 * by Java string literals (so {@link java.util.HashMap} lookups on {@code CompoundTag} hit the
 * {@code k == key} identity fast path with cached {@code String.hash} and {@code 0 B} allocated).
 * Unlisted short tag names ({@code <= 48} UTF-8 bytes) use a fixed-size write-once 2-way table
 * that never evicts or grows, preventing adversarial hash-thrashing and unbounded retention.
 */
@org.jetbrains.annotations.ApiStatus.Internal
public final class NBTTagNameInterner {

    static final int MAX_INTERN_BYTES = 48;

    private static final int STATIC_SIZE = 1024;
    private static final int STATIC_MASK = STATIC_SIZE - 1;

    private static final int DYNAMIC_SIZE = 512;
    private static final int DYNAMIC_MASK = DYNAMIC_SIZE - 1;

    private static final Entry[] STATIC_TABLE = new Entry[STATIC_SIZE];
    private static final AtomicReferenceArray<Entry> DYNAMIC_TABLE = new AtomicReferenceArray<>(DYNAMIC_SIZE);

    private static final class Entry {
        final byte[] utf8;
        final String interned;

        Entry(byte[] utf8, String interned) {
            this.utf8 = utf8;
            this.interned = interned;
        }
    }

    static {
        String[] canonical = {
                // Core item & enchantment tags
                "id", "Count", "Damage", "Name", "tag", "Slot", "ench", "lvl",
                "StoredEnchantments", "custom_ench", "display", "Lore", "CustomName",
                "RepairCost", "Unbreakable", "WasPickedUp", "BlockEntityTag",
                "minecraft:item_lock", "storage_item_component_content",
                "CanDestroy", "CanPlaceOn", "KeepOnDeath", "customColor", "CustomColor",
                // Block states, palettes, chunks
                "Block", "states", "version", "name", "val", "meta", "data", "Data",
                "facing_direction", "minecraft:cardinal_direction", "minecraft:facing_direction",
                "pillar_axis", "upside_down_bit", "weirdo_direction", "open_bit", "upper_block_bit",
                "door_hinge_bit", "infiniburn_bit", "output_lit_bit", "output_subtract_bit",
                "powered_bit", "button_pressed_bit", "attached_bit", "suspended_bit",
                "disarmed_bit", "toggle_bit", "stripped_bit", "age_bit", "growth",
                "moistureized_amount", "liquid_depth", "wood_type", "stone_type", "color", "Color",
                // Block entities & containers
                "Items", "EnderItems", "Inventory", "Armor", "Offhand", "SelectedInventorySlot",
                "x", "y", "z", "isMovable", "CustomNameVisible", "Findable", "Lock",
                "pairx", "pairz", "CookTime", "BurnTime", "MaxTime", "BurnDuration",
                "TransferCooldown", "SplashPotion", "PotionId", "PotionType",
                "Patterns", "Base", "Type", "SkullType", "Rot", "MouthMoving", "MouthTickCount",
                "Item", "ItemRotation", "ItemDropChance", "Text", "Text1", "Text2", "Text3", "Text4",
                "FrontText", "BackText", "IgnoreLighting", "PersistFormatting", "TextOwner", "HideGlowOutline",
                "RecordItem", "SuccessCount", "Command", "LastOutput", "TrackOutput",
                "ExecuteOnFirstTick", "TickDelay", "conditionalMode", "auto", "powered",
                "HoneyLevel", "Occupants", "sherds", "pages", "photoname", "author", "title", "generation", "xuid",
                // Entities & players
                "Pos", "Motion", "Rotation", "OnGround", "FallDistance", "Fire", "Air",
                "Health", "Invulnerable", "Scale", "Variant", "variant", "MarkVariant",
                "Age", "InLove", "ForcedAge", "PickupDelay", "OwnerNew", "Sitting", "Angry",
                "Sheared", "Saddle", "Chested", "Strength", "Facing", "TileX", "TileY", "TileZ",
                "TileID", "Tile", "Tags", "tags", "LeasherID", "Dead", "Experience", "ExperienceOrb",
                "Attributes", "Current", "Default", "Max", "Min", "Modifiers", "Amount", "Operation",
                "ActiveEffects", "Id", "Amplifier", "Duration", "Ambient", "ShowParticles",
                "UUIDMost", "UUIDLeast", "uuid", "ActorIdentifier", "identifier", "EntityId",
                "playerGameType", "DimensionId", "SpawnX", "SpawnY", "SpawnZ", "SpawnLevel",
                "Level", "Primary", "Secondary",
                "foodLevel", "foodSaturationLevel", "foodTickTimer", "foodExhaustionLevel",
                "XpLevel", "XpP", "XpTotal", "XpSeed", "abilities", "flying", "instabuild", "mayfly",
                "walkSpeed", "flySpeed", "firstPlayed", "lastPlayed", "achievements",
                // Fireworks, crossbows, bundles, components, level.dat
                "Fireworks", "FireworkItem", "FireworksItem", "Explosions", "FireworkColor",
                "FireworkFade", "FireworkFlicker", "FireworkTrail", "FireworkType", "Flight",
                "Charged", "chargedItem", "launchCount", "Recipes", "buyA", "buyB", "sell", "tier", "uses",
                "components", "item_properties", "item_tags", "menu_category", "category", "group",
                "permutations", "destroy_speeds", "can_destroy_in_creative", "enchantable_slot",
                "minecraft:icon", "minecraft:geometry", "minecraft:wearable",
                "RandomSeed", "generatorName", "generatorOptions", "Time", "time", "raining", "thundering",
                "unknown"
        };

        for (String s : canonical) {
            String interned = s.intern();
            interned.hashCode();
            byte[] utf8 = interned.getBytes(StandardCharsets.UTF_8);
            int h = hashBytes(utf8, 0, utf8.length);
            int slot = h & STATIC_MASK;
            while (STATIC_TABLE[slot] != null) {
                if (Arrays.equals(STATIC_TABLE[slot].utf8, utf8)) {
                    slot = -1;
                    break;
                }
                slot = (slot + 1) & STATIC_MASK;
            }
            if (slot >= 0) {
                STATIC_TABLE[slot] = new Entry(utf8, interned);
            }
        }
    }

    private NBTTagNameInterner() {
    }

    public static String intern(byte[] buf, int offset, int len) {
        return intern(buf, offset, len, false);
    }

    public static String intern(byte[] buf, int offset, int len, boolean knownAscii) {
        if (len == 0) {
            return "";
        }
        if (len > MAX_INTERN_BYTES) {
            return new String(buf, offset, len,
                    knownAscii ? StandardCharsets.ISO_8859_1 : StandardCharsets.UTF_8);
        }

        int h = hashBytes(buf, offset, len);

        int slot = h & STATIC_MASK;
        while (true) {
            Entry e = STATIC_TABLE[slot];
            if (e == null) {
                break;
            }
            if (matches(e.utf8, buf, offset, len)) {
                return e.interned;
            }
            slot = (slot + 1) & STATIC_MASK;
        }

        int d1 = h & DYNAMIC_MASK;
        Entry e1 = DYNAMIC_TABLE.get(d1);
        if (e1 != null && matches(e1.utf8, buf, offset, len)) {
            return e1.interned;
        }
        int d2 = ((h >>> 10) ^ (h >>> 19)) & DYNAMIC_MASK;
        Entry e2 = DYNAMIC_TABLE.get(d2);
        if (e2 != null && matches(e2.utf8, buf, offset, len)) {
            return e2.interned;
        }

        String decoded = new String(buf, offset, len,
                knownAscii ? StandardCharsets.ISO_8859_1 : StandardCharsets.UTF_8);
        decoded.hashCode();
        if (e1 == null) {
            Entry candidate = new Entry(Arrays.copyOfRange(buf, offset, offset + len), decoded);
            if (!DYNAMIC_TABLE.compareAndSet(d1, null, candidate)) {
                Entry existing = DYNAMIC_TABLE.get(d1);
                if (existing != null && matches(existing.utf8, buf, offset, len)) {
                    return existing.interned;
                }
            }
        } else if (e2 == null && d2 != d1) {
            Entry candidate = new Entry(Arrays.copyOfRange(buf, offset, offset + len), decoded);
            if (!DYNAMIC_TABLE.compareAndSet(d2, null, candidate)) {
                Entry existing = DYNAMIC_TABLE.get(d2);
                if (existing != null && matches(existing.utf8, buf, offset, len)) {
                    return existing.interned;
                }
            }
        }
        return decoded;
    }

    private static int hashBytes(byte[] buf, int offset, int len) {
        int h = 0x811C9DC5;
        for (int i = offset, end = offset + len; i < end; i++) {
            h ^= (buf[i] & 0xFF);
            h *= 0x01000193;
        }
        return h ^ (h >>> 16);
    }

    private static boolean matches(byte[] expected, byte[] buf, int offset, int len) {
        if (expected.length != len) {
            return false;
        }
        return Arrays.equals(expected, 0, len, buf, offset, offset + len);
    }
}
