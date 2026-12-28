package cn.nukkit.item;

import cn.nukkit.GameVersion;
import cn.nukkit.Nukkit;
import cn.nukkit.Server;
import cn.nukkit.block.Block;
import cn.nukkit.block.BlockID;
import cn.nukkit.item.RuntimeItems.MappingEntry;
import cn.nukkit.item.customitem.CustomItem;
import cn.nukkit.item.customitem.CustomItemDefinition;
import cn.nukkit.level.GlobalBlockPalette;
import cn.nukkit.nbt.NBTIO;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.network.protocol.ItemComponentPacket;
import cn.nukkit.network.protocol.ProtocolInfo;
import cn.nukkit.utils.BinaryStream;
import cn.nukkit.utils.NetEaseConverter;
import cn.nukkit.utils.Utils;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import lombok.Data;
import lombok.extern.log4j.Log4j2;
import org.jetbrains.annotations.NotNull;

import javax.annotation.Nullable;
import java.io.BufferedInputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.GZIPInputStream;

@Log4j2
public class RuntimeItemMapping {

    private final int protocolId;
    private final GameVersion gameVersion;

    private final Int2ObjectMap<LegacyEntry> runtime2Legacy = new Int2ObjectOpenHashMap<>();
    private final Int2ObjectMap<RuntimeEntry> legacy2Runtime = new Int2ObjectOpenHashMap<>();
    private final Map<String, LegacyEntry> identifier2Legacy = new HashMap<>();

    private final Map<String, ItemComponentPacket.ItemDefinition> vanillaItems = new HashMap<>();

    private final List<RuntimeEntry> itemPaletteEntries = new ArrayList<>();
    private final Int2ObjectMap<String> runtimeId2Name = new Int2ObjectOpenHashMap<>();
    private final Object2IntMap<String> name2RuntimeId = new Object2IntOpenHashMap<>();

    private final ArrayList<String> customItems = new ArrayList<>();

    private byte[] itemPalette;
    // Guarded by this, together with palette mutations and publication.
    private boolean itemPaletteDirty;

    private static final ByteOrder[] BLOCK_STATE_BYTE_ORDERS = {
            ByteOrder.LITTLE_ENDIAN,
            ByteOrder.BIG_ENDIAN
    };

    @Deprecated
    public RuntimeItemMapping(Map<String, MappingEntry> mappings, int protocolId) {
        this(mappings, GameVersion.byProtocol(protocolId, Server.getInstance().onlyNetEaseMode));
    }

    public RuntimeItemMapping(Map<String, MappingEntry> mappings, GameVersion gameVersion) {
        this(mappings, gameVersion, false);
    }

    RuntimeItemMapping(Map<String, MappingEntry> mappings, GameVersion gameVersion, boolean deferPalette) {
        this.protocolId = gameVersion.getProtocol();
        this.gameVersion = gameVersion;
        String itemStatesFile = "runtime_item_states_" + protocolId + ".json";
        boolean useNetEaseConversion = false;

        if (gameVersion.isNetEase()) {
            String neteaseFile = "runtime_item_states_netease_" + protocolId + ".json";
            InputStream neteaseStream = Server.class.getClassLoader().getResourceAsStream(neteaseFile);
            if (neteaseStream != null) {
                itemStatesFile = neteaseFile;
                try {
                    neteaseStream.close();
                } catch (Exception ignored) {
                }
            } else {
                log.debug("NetEase resource file not found: {}, will convert from standard version", neteaseFile);
                useNetEaseConversion = true;
            }
        }

        InputStream stream = Server.class.getClassLoader().getResourceAsStream(itemStatesFile);
        if (stream == null) {
            throw new AssertionError("Unable to load " + itemStatesFile);
        }
        JsonArray json = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonArray();

        if (useNetEaseConversion) {
            json = NetEaseConverter.convertItemStates(json);
            log.info("Converted {} item states to NetEase version", json.size());
        }

        CompoundTag itemComponents = null;
        if (protocolId >= ProtocolInfo.v1_21_60) {
            String componentsFile = "ItemComponents/item_components_" + protocolId + ".nbt";
            if (gameVersion.isNetEase()) {
                String neteaseFile = "ItemComponents/item_components_netease_" + protocolId + ".nbt";
                try (InputStream neteaseStream = RuntimeItemMapping.class.getClassLoader().getResourceAsStream(neteaseFile)) {
                    if (neteaseStream != null) {
                        componentsFile = neteaseFile;
                    }
                } catch (Exception ignored) {
                }
            }
            try (InputStream inputStream = RuntimeItemMapping.class.getClassLoader().getResourceAsStream(componentsFile)) {
                itemComponents = NBTIO.read(new BufferedInputStream(new GZIPInputStream(inputStream)), ByteOrder.BIG_ENDIAN, false);
            } catch (Exception e) {
                throw new AssertionError("Error while loading " + componentsFile, e);
            }
        }

        for (JsonElement element : json) {
            if (!element.isJsonObject()) {
                throw new IllegalStateException("Invalid entry");
            }
            JsonObject entry = element.getAsJsonObject();
            String identifier = entry.get("name").getAsString();
            int runtimeId = entry.get("id").getAsInt();
            int version = entry.has("version") ? entry.get("version").getAsInt() : 0;
            boolean componentBased = entry.has("componentBased") && entry.get("componentBased").getAsBoolean();
            if (protocolId >= ProtocolInfo.v1_21_60) {
                CompoundTag components = (CompoundTag) itemComponents.get(identifier);
                this.vanillaItems.put(identifier, ItemComponentPacket.ItemDefinition.vanilla(
                        identifier,
                        runtimeId,
                        componentBased,
                        version,
                        components
                ));
            }

            //高版本"minecraft:wool"的名称改为"minecraft:white_wool"
            //他们的legacyId均为35，这里避免冲突忽略"minecraft:wool"
            if (protocolId >= ProtocolInfo.v1_19_63 && "minecraft:wool".equalsIgnoreCase(identifier)) {
                continue;
            }

            if (this.protocolId < ProtocolInfo.v1_16_100) {
                this.registerOldItem(identifier, runtimeId);
                continue;
            }

            this.runtimeId2Name.put(runtimeId, identifier);
            this.name2RuntimeId.put(identifier, runtimeId);

            boolean hasDamage = false;
            int damage = 0;
            int legacyId;

            if (mappings.containsKey(identifier)) {
                MappingEntry mapping = mappings.get(identifier);
                legacyId = RuntimeItems.getLegacyIdFromLegacyString(mapping.getLegacyName());
                if(!(mapping.getProtocol() > protocolId)) {
                    if (legacyId == -1) {
                        throw new IllegalStateException("Unable to match  " + mapping + " with legacyId");
                    }
                    damage = mapping.getDamage();
                    hasDamage = true;
                } else {
                    legacyId = RuntimeItems.getLegacyIdFromLegacyString(identifier);
                    if (legacyId == -1) {
                        log.trace("Unable to find legacyId for " + identifier);
                        continue;
                    }
                }
            } else {
                legacyId = RuntimeItems.getLegacyIdFromLegacyString(identifier);
                if (legacyId == -1) {
                    log.trace("Unable to find legacyId for " + identifier);
                    continue;
                }
            }

            this.registerItem(identifier, runtimeId, legacyId, damage, hasDamage);
        }

        if (!deferPalette) {
            this.generatePalette();
        }
    }

    Object2IntMap<String> getName2RuntimeId() {
        return name2RuntimeId;
    }

    public void registerItem(String identifier, int runtimeId, int legacyId, int damage) {
        this.registerItem(identifier, runtimeId, legacyId, damage, false);
    }

    public synchronized void registerItem(String identifier, int runtimeId, int legacyId, int damage, boolean hasDamage) {
        int fullId = this.getFullId(legacyId, damage);
        LegacyEntry legacyEntry = new LegacyEntry(legacyId, hasDamage, damage);

        if (Nukkit.DEBUG > 1) {
            if (this.runtime2Legacy.containsKey(runtimeId)) {
                log.warn("RuntimeItemMapping: Registering " + identifier + " but runtime id " + runtimeId + " is already used");
            }
        }

        this.runtimeId2Name.put(runtimeId, identifier);
        this.name2RuntimeId.put(identifier, runtimeId);

        this.runtime2Legacy.put(runtimeId, legacyEntry);
        this.identifier2Legacy.put(identifier, legacyEntry);
        if (!hasDamage && this.legacy2Runtime.containsKey(fullId)) {
            log.debug("RuntimeItemMapping contains duplicated legacy item state runtimeId=" + runtimeId + " identifier=" + identifier);
        } else {
            RuntimeEntry runtimeEntry = new RuntimeEntry(identifier, runtimeId, hasDamage);
            this.legacy2Runtime.put(fullId, runtimeEntry);
            this.itemPaletteEntries.add(runtimeEntry);
            this.itemPaletteDirty = true;
        }
    }

    public synchronized void registerCustomBlockItem(String identifier, int legacyId, int damage) {
        int fullId = this.getFullId(legacyId, damage);
        LegacyEntry legacyEntry = new LegacyEntry(legacyId, false, damage);

        if (Nukkit.DEBUG > 1) {
            if (this.runtime2Legacy.containsKey(legacyId)) {
                log.warn("RuntimeItemMapping: Registering " + identifier + " but runtime id " + legacyId + " is already used");
            }
        }

        this.customItems.add(identifier);

        this.runtimeId2Name.put(legacyId, identifier);
        this.name2RuntimeId.put(identifier, legacyId);

        this.runtime2Legacy.put(legacyId, legacyEntry);
        this.identifier2Legacy.put(identifier, legacyEntry);
        if (this.legacy2Runtime.containsKey(fullId)) {
            log.debug("RuntimeItemMapping contains duplicated legacy item state runtimeId=" + legacyId + " identifier=" + identifier);
        } else {
            RuntimeEntry runtimeEntry = new RuntimeEntry(identifier, legacyId, false, true);
            this.legacy2Runtime.put(fullId, runtimeEntry);
            this.itemPaletteEntries.add(runtimeEntry);
            this.itemPaletteDirty = true;
        }
    }

    synchronized boolean registerCustomItem(CustomItem customItem) {
        int runtimeId = CustomItemDefinition.getRuntimeId(customItem.getNamespaceId());
        String namespaceId = customItem.getNamespaceId();
        if (!this.customItems.contains(namespaceId)) { //多个版本共用一个RuntimeItemMapping时，重复不返回false
            this.customItems.add(namespaceId);

            RuntimeEntry entry = new RuntimeEntry(
                    customItem.getNamespaceId(),
                    runtimeId,
                    false,
                    true
            );
            this.itemPaletteEntries.add(entry);
            this.runtimeId2Name.put(runtimeId, namespaceId);
            this.name2RuntimeId.put(namespaceId, runtimeId);

            this.itemPaletteDirty = true;
        }
        return true;
    }

    synchronized void deleteCustomItem(CustomItem customItem) {
        String namespaceId = customItem.getNamespaceId();
        if (!this.customItems.contains(namespaceId)) {
            return;
        }
        this.customItems.remove(namespaceId);

        // runtimeId2Name 以 CustomItemDefinition 分配的 runtimeId 为 key；
        // customItem.getId() 是共享的 STRING_IDENTIFIED_ITEM，会误删原版物品的映射
        // runtimeId2Name is keyed by the CustomItemDefinition-assigned runtimeId;
        // customItem.getId() is the shared STRING_IDENTIFIED_ITEM and would delete a vanilla entry
        int runtimeId = CustomItemDefinition.getRuntimeId(namespaceId);
        this.runtimeId2Name.remove(runtimeId);
        this.name2RuntimeId.removeInt(customItem.getNamespaceId());
        this.itemPaletteEntries.removeIf(next -> next.getIdentifier().equals(customItem.getNamespaceId()));

        this.itemPaletteDirty = true;
    }

    public ArrayList<String> getCustomItems() {
        return new ArrayList<>(customItems);
    }

    private void registerOldItem(String identifier, int legacyId) {
        int fullId = this.getFullId(legacyId, 0);
        LegacyEntry legacyEntry = new LegacyEntry(legacyId, false, 0);

        this.runtime2Legacy.put(legacyId, legacyEntry);
        this.identifier2Legacy.put(identifier, legacyEntry);
        this.legacy2Runtime.put(fullId, new RuntimeEntry(identifier, legacyId, false));
    }

    public synchronized void generatePalette() {
        BinaryStream paletteBuffer = new BinaryStream();
        int size = 0;
        for (RuntimeEntry entry : this.itemPaletteEntries) {
            if (entry.isCustomItem() && protocolId < ProtocolInfo.v1_16_100) {
                break;
            }
            size++;
        }
        paletteBuffer.putUnsignedVarInt(size);
        for (RuntimeEntry entry : this.itemPaletteEntries) {
            if (entry.isCustomItem()) {
                if (protocolId >= ProtocolInfo.v1_16_100) {
                    paletteBuffer.putString(entry.getIdentifier());
                    paletteBuffer.putLShort(entry.getRuntimeId());
                    var def = Item.getCustomItemDefinition(entry.getIdentifier());
                    paletteBuffer.putBoolean(def != null && def.isComponentBased());
                }
            } else {
                paletteBuffer.putString(entry.getIdentifier());
                paletteBuffer.putLShort(entry.getRuntimeId());
                if (this.protocolId >= ProtocolInfo.v1_16_100) {
                    paletteBuffer.putBoolean(false); // Component item
                }
            }
        }
        this.itemPalette = paletteBuffer.getBuffer();
        this.itemPaletteDirty = false;
    }

    public LegacyEntry fromRuntime(int runtimeId) {
        LegacyEntry legacyEntry = this.runtime2Legacy.get(runtimeId);
        if (legacyEntry == null) {
            throw new IllegalArgumentException("Unknown runtime2Legacy mapping: runtimeID=" + runtimeId + " protocol=" + this.protocolId);
        }
        return legacyEntry;
    }

    public RuntimeEntry toRuntime(int id, int meta) {
        RuntimeEntry runtimeEntry = this.legacy2Runtime.get(this.getFullId(id, meta));
        if (runtimeEntry == null) {
            runtimeEntry = this.legacy2Runtime.get(this.getFullId(id, 0));
        }

        if (runtimeEntry == null) {
            throw new IllegalArgumentException("Unknown legacy2Runtime mapping: id=" + id + " meta=" + meta + " protocol=" + this.protocolId);
        }
        return runtimeEntry;
    }

    boolean isRegistered(int id, int meta) {
        boolean containsKey = this.legacy2Runtime.containsKey(this.getFullId(id, meta));
        if (!containsKey) {
            containsKey = this.legacy2Runtime.containsKey(this.getFullId(id, 0));
        }
        return containsKey;
    }

    public Item parseCreativeItem(JsonObject json, boolean ignoreUnknown) {
        return this.parseCreativeItem(json, ignoreUnknown, this.gameVersion);
    }

    @Deprecated
    public Item parseCreativeItem(JsonObject json, boolean ignoreUnknown, int protocolId) {
        return this.parseCreativeItem(json, ignoreUnknown, GameVersion.byProtocol(protocolId, Server.getInstance().onlyNetEaseMode));
    }

    public Item parseCreativeItem(JsonObject json, boolean ignoreUnknown, GameVersion gameVersion) {
        int protocolId = gameVersion.getProtocol();
        String identifier = json.get("id").getAsString();
        LegacyEntry legacyEntry = this.fromIdentifier(identifier);
        int[] flattenedEntry = null;
        if (legacyEntry == null || !Utils.hasItemOrBlock(legacyEntry.getLegacyId())) {
            flattenedEntry = RuntimeItems.getLegacyFromFlattenedId(identifier);
            if (flattenedEntry != null && !Utils.hasItemOrBlock(flattenedEntry[0])) {
                flattenedEntry = null;
            }
            OptionalInt networkId = this.getNetworkIdByNamespaceId(identifier);
            if (flattenedEntry == null && (networkId.isEmpty() || !Item.NAMESPACED_ID_ITEM.containsKey(identifier))) {
                if (!ignoreUnknown) {
                    throw new IllegalStateException("Can not find legacyEntry for " + identifier);
                }
                log.trace("Can not find legacyEntry for " + identifier);
                return null;
            } else if (flattenedEntry == null) {
                legacyEntry = null;
            }
        }

        byte[] nbtBytes;
        if (json.has("nbt_b64")) {
            nbtBytes = Base64.getDecoder().decode(json.get("nbt_b64").getAsString());
        } else if (json.has("nbt_hex")) {
            nbtBytes = Utils.parseHexBinary(json.get("nbt_hex").getAsString());
        } else {
            nbtBytes = new byte[0];
        }

        Item stringItem = parseCreativeStringItem(identifier, json, nbtBytes);
        if (stringItem != null) {
            return normalizeCreativeItemForTargetVersion(gameVersion, stringItem);
        }

        int legacyId = ItemID.STRING_IDENTIFIED_ITEM;
        if (legacyEntry != null) {
            legacyId = legacyEntry.getLegacyId();
        } else if (flattenedEntry != null) {
            legacyId = flattenedEntry[0];
        }
        int damage = 0;
        if (json.has("damage")) {
            damage = json.get("damage").getAsInt();
        } else if (legacyEntry != null && legacyEntry.isHasDamage()) {
            damage = legacyEntry.getDamage();
        } else if (json.has("block_state_b64")) {
            byte[] blockStateBytes = Base64.getDecoder().decode(json.get("block_state_b64").getAsString());
            int fullId = resolveLegacyFullIdFromBlockState(gameVersion, identifier, blockStateBytes, ignoreUnknown);
            if (fullId == -1) {
                if (flattenedEntry != null) {
                    damage = flattenedEntry[1];
                } else if (legacyEntry == null) {
                    return null;
                }
                damage = resolveLegacyDamageFromBlockStateFallback(legacyId, damage, blockStateBytes);
            } else {
                damage = fullId & Block.DATA_MASK;
            }
        } else if (json.has("blockRuntimeId")) {
            int runtimeId = json.get("blockRuntimeId").getAsInt();
            if (runtimeId != 0) {
                int fullId = GlobalBlockPalette.getLegacyFullId(gameVersion, runtimeId);
                if (fullId == -1) {
                    if (flattenedEntry != null) {
                        damage = flattenedEntry[1];
                    } else if (legacyEntry != null) {
                        // Keep the default item meta when the runtime block state no longer
                        // matches the target protocol's block palette.
                    } else {
                        if (ignoreUnknown) {
                            return null;
                        } else {
                            throw new IllegalStateException("Can not find blockRuntimeId for " + identifier + " (" + runtimeId + ")");
                        }
                    }
                } else {
                    damage = fullId & Block.DATA_MASK;
                }
            }
        } else if (flattenedEntry != null) {
            damage = flattenedEntry[1];
        }

        // 蘑菇方块共用一个物品 id，创造栏条目靠 block_state 提供状态；早期协议解析不出状态时
        // 退回 all_outside，但已解析出的状态（如菌柄的 all_stem=15）不得被覆盖。
        //
        // Huge mushroom blocks share one item id and the creative entry carries the state in
        // block_state; fall back to all_outside only when nothing was resolved, never clobber a
        // resolved state (e.g. the stem's all_stem=15).
        if (damage == 0 && (legacyId == BlockID.RED_MUSHROOM_BLOCK || legacyId == BlockID.BROWN_MUSHROOM_BLOCK)) {
            damage = 14;
        }

        int count = json.has("count") ? json.get("count").getAsInt() : 1;
        Item item;
        if (legacyEntry != null) {
            item = Item.get(legacyId, damage, count, nbtBytes);
        } else {
            item = Item.fromString(identifier);
            item.setDamage(damage);
            item.setCount(count);
            item.setCompoundTag(nbtBytes);
        }
        if (item instanceof ItemBlock) {
            item.setDamage(item.getBlock().toItem().getDamage());
        }
        return normalizeCreativeItemForTargetVersion(gameVersion, item);
    }

    private Item parseCreativeStringItem(String identifier, JsonObject json, byte[] nbtBytes) {
        if (this.getNetworkIdByNamespaceId(identifier).isEmpty()) {
            return null;
        }

        Item item = Item.fromString(identifier);
        if (item.getId() != Item.STRING_IDENTIFIED_ITEM) {
            return null;
        }

        if (json.has("damage")) {
            item.setDamage(json.get("damage").getAsInt());
        }
        item.setCount(json.has("count") ? json.get("count").getAsInt() : 1);
        item.setCompoundTag(nbtBytes);
        return item;
    }

    private int resolveLegacyFullIdFromBlockState(GameVersion gameVersion, String identifier, byte[] blockStateBytes, boolean ignoreUnknown) {
        Exception decodeFailure = null;
        boolean decodedAny = false;
        for (ByteOrder byteOrder : BLOCK_STATE_BYTE_ORDERS) {
            try {
                CompoundTag blockState = NBTIO.read(blockStateBytes, byteOrder, false);
                decodedAny = true;
                int fullId = GlobalBlockPalette.getLegacyFullId(gameVersion, blockState);
                if (fullId != -1) {
                    return fullId;
                }
            } catch (Exception e) {
                if (decodeFailure == null) {
                    decodeFailure = e;
                } else {
                    decodeFailure.addSuppressed(e);
                }
            }
        }

        if (decodeFailure != null && !decodedAny) {
            if (!ignoreUnknown) {
                throw new IllegalStateException("Can not decode block_state_b64 for " + identifier, decodeFailure);
            }
            log.trace("Can not decode block_state_b64 for {}", identifier, decodeFailure);
            return -1;
        }

        if (!ignoreUnknown) {
            throw new IllegalStateException("Can not find block state for " + identifier + " on " + gameVersion);
        }
        log.trace("Can not find block state for {} on {}", identifier, gameVersion);
        return -1;
    }

    private int resolveLegacyDamageFromBlockStateFallback(int legacyId, int currentDamage, byte[] blockStateBytes) {
        if (blockStateBytes.length == 0) {
            return currentDamage;
        }

        for (ByteOrder byteOrder : BLOCK_STATE_BYTE_ORDERS) {
            try {
                CompoundTag blockState = NBTIO.read(blockStateBytes, byteOrder, false);
                CompoundTag states = blockState.getCompound("states");
                int facingDirection;
                if (states.containsInt("facing_direction")) {
                    facingDirection = states.getInt("facing_direction");
                } else if (states.containsByte("facing_direction")) {
                    facingDirection = states.getByte("facing_direction");
                } else {
                    continue;
                }

                return switch (legacyId) {
                    case BlockID.DROPPER, BlockID.DISPENSER, BlockID.PISTON, BlockID.STICKY_PISTON -> facingDirection;
                    default -> currentDamage;
                };
            } catch (Exception e) {
                log.trace("Can not derive legacy damage from block_state_b64 for legacy id {} using {} byte order", legacyId, byteOrder, e);
            }
        }
        return currentDamage;
    }

    private Item normalizeCreativeItemForTargetVersion(GameVersion gameVersion, Item item) {
        if (gameVersion.getProtocol() > ProtocolInfo.v1_17_40 || item.getId() != Item.BANNER || !item.hasCompoundTag()) {
            return item;
        }

        CompoundTag tag = item.getNamedTag();
        if (tag != null && tag.getTags().size() == 1 && tag.containsInt("Type") && tag.getInt("Type") == 0) {
            item.clearNamedTag();
        }
        return item;
    }


    public LegacyEntry fromIdentifier(String identifier) {
        return this.identifier2Legacy.get(identifier);
    }

    public int getFullId(int id, int data) {
        return (((short) id) << 16) | ((data & 0x7fff) << 1);
    }

    /**
     * Returns the <b>namespaced id</b> of a given <b>network id</b>.
     *
     * @param networkId The given <b>network id</b>
     * @return The <b>namespace id</b> or {@code null} if it is unknown
     */
    @Nullable
    public String getNamespacedIdByNetworkId(int networkId) {
        return this.runtimeId2Name.get(networkId);
    }

    /**
     * Returns the <b>network id</b> of a given <b>namespaced id</b>.
     *
     * @param namespaceId The given <b>namespaced id</b>
     * @return A <b>network id</b> wrapped in {@link OptionalInt} or an empty {@link OptionalInt} if it is unknown
     */
    @NotNull
    public OptionalInt getNetworkIdByNamespaceId(@NotNull String namespaceId) {
        int id = this.name2RuntimeId.getOrDefault(namespaceId, -1);
        if (id == -1) {
            return OptionalInt.empty();
        }
        return OptionalInt.of(id);
    }

    public int getNetworkId(Item item) {
        if (item instanceof StringItem) {
            OptionalInt networkIdByNamespaceId = getNetworkIdByNamespaceId(item.getNamespaceId());
            if (networkIdByNamespaceId.isEmpty()) {
                throw new IllegalArgumentException("Unknown item mapping " + item + " protocol=" + this.protocolId);
            }
            return networkIdByNamespaceId.getAsInt();
        }
        RuntimeEntry runtimeEntry = toRuntime(item.getId(), item.getDamage());
        if (runtimeEntry == null) {
            throw new IllegalArgumentException("Unknown item mapping " + item + " protocol=" + this.protocolId);
        }
        return runtimeEntry.runtimeId;
    }

    public synchronized byte[] getItemPalette() {
        if (this.itemPalette == null || this.itemPaletteDirty) {
            this.generatePalette();
        }
        return this.itemPalette;
    }

    public List<RuntimeEntry> getItemPaletteEntries() {
        return this.itemPaletteEntries;
    }

    public Collection<ItemComponentPacket.ItemDefinition> getVanillaItemDefinitions() {
        return this.vanillaItems.values();
    }

    public int getProtocolId() {
        return this.protocolId;
    }

    GameVersion getGameVersion() {
        return this.gameVersion;
    }

    @Data
    public static class LegacyEntry {
        private final int legacyId;
        private final boolean hasDamage;
        private final int damage;

        public int getDamage() {
            return this.hasDamage ? this.damage : 0;
        }
    }

    @Data
    public static class RuntimeEntry {
        private final String identifier;
        private final int runtimeId;
        private final boolean hasDamage;
        private final boolean isCustomItem;

        public RuntimeEntry(String identifier, int runtimeId, boolean hasDamage) {
            this(identifier, runtimeId, hasDamage, false);
        }

        public RuntimeEntry(String identifier, int runtimeId, boolean hasDamage, boolean isCustomItem) {
            this.identifier = identifier;
            this.runtimeId = runtimeId;
            this.hasDamage = hasDamage;
            this.isCustomItem = isCustomItem;
        }
    }
}
