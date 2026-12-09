package cn.nukkit.network.protocol;

import cn.nukkit.Server;
import cn.nukkit.block.custom.CustomBlockDefinition;
import cn.nukkit.block.custom.CustomBlockManager;
import cn.nukkit.block.custom.serializer.CustomBlockDefinitionSerializer;
import cn.nukkit.item.RuntimeItems;
import cn.nukkit.level.GameRules;
import cn.nukkit.level.GlobalBlockPalette;
import cn.nukkit.nbt.NBTIO;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.network.protocol.types.AuthoritativeMovementMode;
import cn.nukkit.network.protocol.types.ExperimentData;
import cn.nukkit.network.protocol.types.NetworkPermissions;
import cn.nukkit.utils.Binary;
import cn.nukkit.utils.BinaryStream;
import cn.nukkit.utils.Utils;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import lombok.ToString;
import lombok.Value;
import lombok.extern.log4j.Log4j2;
import org.cloudburstmc.nbt.NBTInputStream;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.nbt.NbtUtils;

import java.io.IOException;
import java.nio.ByteOrder;
import java.util.*;

@Log4j2
@ToString
public class StartGamePacket extends DataPacket {

    public static final byte NETWORK_ID = ProtocolInfo.START_GAME_PACKET;

    public static final int GAME_PUBLISH_SETTING_NO_MULTI_PLAY = 0;
    public static final int GAME_PUBLISH_SETTING_INVITE_ONLY = 1;
    public static final int GAME_PUBLISH_SETTING_FRIENDS_ONLY = 2;
    public static final int GAME_PUBLISH_SETTING_FRIENDS_OF_FRIENDS = 3;
    public static final int GAME_PUBLISH_SETTING_PUBLIC = 4;

    private static final byte[] EMPTY_UUID;

    /**
     * v2192 起 vanilla 数据驱动方块属性需随 StartGame 下发（data_driven_blocks_2193.nbt，BDS 抓包快照，
     * 2192 预览与 2193 正式共用同一份数据，按正式版号归档）。必须以 NBT 原格式存储：布尔字段是
     * TAG_Byte、秒数是 TAG_Float，若从 JSON 重建（Int/Double）会改变 NBT 字节布局，客户端按字节读
     * 属性流时错位，double slab 的 is_double 丢失导致渲染成半块。
     * <p>
     * Since v2192 the vanilla data-driven block properties must be sent in StartGame
     * (data_driven_blocks_2193.nbt, a BDS capture shared by the 2192 preview and the 2193 stable
     * release, archived under the stable number). The NBT must be kept verbatim: boolean fields
     * are TAG_Byte and destroy-time values TAG_Float; rebuilding from JSON (Int/Double) shifts
     * the NBT byte layout, so the client misreads the property stream and double slabs lose
     * is_double, rendering as half blocks.
     * <p>
     * Adapted from NukkitPetteriM1Edition (<a href="https://github.com/PetteriM1/NukkitPetteriM1Edition">Nukkit PM1E</a>)
     */
    private static final BlockPropertySet VANILLA_BLOCK_PROPERTIES_2193;

    /**
     * 1.26.70 (2259) 的 vanilla 数据驱动方块属性；2259 以下继续使用 2193 那份。
     * <p>
     * Data-driven block properties for 1.26.70 (2259); clients below 2259 keep the 2193 set.
     */
    private static final BlockPropertySet VANILLA_BLOCK_PROPERTIES_2259;

    @Value
    private static class BlockPropertyData {
        String name;
        NbtMap properties;
    }

    private record BlockPropertySet(List<Map.Entry<String, NbtMap>> entries, byte[] bytes) {
    }

    private static BlockPropertySet loadBlockProperties(String resource) {
        try (NBTInputStream reader = NbtUtils.createGZIPReader(
                Objects.requireNonNull(StartGamePacket.class.getClassLoader().getResourceAsStream(resource),
                        resource + " is missing"))) {
            NbtMap properties = (NbtMap) reader.readTag();
            List<Map.Entry<String, NbtMap>> entries = new ObjectArrayList<>(properties.size());
            for (Map.Entry<String, Object> entry : properties.entrySet()) {
                entries.add(Map.entry(entry.getKey(), (NbtMap) entry.getValue()));
            }
            BinaryStream compiled = new BinaryStream();
            for (Map.Entry<String, NbtMap> entry : entries) {
                compiled.putString(entry.getKey());
                compiled.putNbtTag(entry.getValue());
            }
            return new BlockPropertySet(entries, compiled.getBuffer());
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    static {
        EMPTY_UUID = Binary.writeUUID(new UUID(0, 0));
        VANILLA_BLOCK_PROPERTIES_2193 = loadBlockProperties("data_driven_blocks_2193.nbt");
        VANILLA_BLOCK_PROPERTIES_2259 = loadBlockProperties("data_driven_blocks_2259.nbt");
    }

    @Override
    public byte pid() {
        return NETWORK_ID;
    }

    public String version;

    public long entityUniqueId;
    public long entityRuntimeId;
    public int playerGamemode;
    public float x;
    public float y;
    public float z;
    public float yaw;
    public float pitch;
    public int seed;
    public byte dimension;
    /**
     * generator is the generator used for the world. It is a value from 0-4, with 0 being old limited worlds,
     * 1 being infinite worlds, 2 being flat worlds, 3 being nether worlds and 4 being end worlds. A value of
     * 0 will actually make the client stop rendering chunks you send beyond the world limit.
     * <p>
     * 防止主世界不渲染384高度，这里始终保持1
     */
    public int generator = 1;
    public int worldGamemode;
    public int difficulty;
    public int spawnX;
    public int spawnY;
    public int spawnZ;
    public boolean hasAchievementsDisabled = true;
    public int editorWorldType;
    public int dayCycleStopTime = -1;
    public boolean eduMode = false;
    public int eduEditionOffer = 0;
    public boolean hasEduFeaturesEnabled = false;
    public float rainLevel;
    public float lightningLevel;
    public boolean hasConfirmedPlatformLockedContent = false;
    public boolean multiplayerGame = true;
    public boolean broadcastToLAN = true;
    public boolean broadcastToXboxLive = true;
    public int xblBroadcastIntent = GAME_PUBLISH_SETTING_PUBLIC;
    public int platformBroadcastIntent = GAME_PUBLISH_SETTING_PUBLIC;
    public boolean commandsEnabled;
    public boolean isTexturePacksRequired = false;
    public final List<ExperimentData> experiments = new ObjectArrayList<>();
    public GameRules gameRules;
    public boolean bonusChest = false;
    public boolean hasStartWithMapEnabled = false;
    public boolean trustPlayers = false;
    public int permissionLevel = 1;
    public int gamePublish = 4;
    public int serverChunkTickRange = 4;
    public boolean broadcastToPlatform;
    public int platformBroadcastMode = 4;
    public boolean xblBroadcastIntentOld = true;
    public boolean hasLockedBehaviorPack = false;
    public boolean hasLockedResourcePack = false;
    public boolean isFromLockedWorldTemplate = false;
    public boolean isUsingMsaGamertagsOnly = false;
    public boolean isFromWorldTemplate = false;
    public boolean isWorldTemplateOptionLocked = false;
    public boolean isOnlySpawningV1Villagers = false;
    public String vanillaVersion = Utils.getVersionByProtocol(ProtocolInfo.CURRENT_PROTOCOL);
    public String levelId = "";
    public String worldName;
    public String premiumWorldTemplateId = "";
    public boolean isTrial = false;
    /**
     * @deprecated use {@link #authoritativeMovementMode} instead.
     */
    @Deprecated
    public boolean isMovementServerAuthoritative;
    /**
     * @deprecated since v818. {@link AuthoritativeMovementMode#SERVER_WITH_REWIND} is now the default movement mode.
     */
    @SuppressWarnings("dep-ann")
    public AuthoritativeMovementMode authoritativeMovementMode;
    public int rewindHistorySize;
    public boolean isServerAuthoritativeBlockBreaking;
    /**
     * Server authoritative inventory mode
     * @since v1.16.100 (protocol 407+)
     */
    public boolean isInventoryServerAuthoritative;
    public long currentTick;
    public int enchantmentSeed;
    public Collection<CustomBlockDefinition> blockDefinitions = CustomBlockManager.get().getBlockDefinitions();
    public String multiplayerCorrelationId = "00000000-0000-0000-0000-000000000000";
    public boolean isDisablingPersonas;
    public boolean isDisablingCustomSkins;
    /**
     * @since v527
     */
    public CompoundTag playerPropertyData = new CompoundTag("");
    /**
     * If true, the server will inform clients that they have the ability to generate visual level chunks outside of player interaction distances.
     */
    public boolean clientSideGenerationEnabled;
    public byte chatRestrictionLevel;
    public boolean disablePlayerInteractions;
    /**
     * @since v567
     */
    public boolean emoteChatMuted;
    /**
     * Whether block runtime IDs should be replaced by 32-bit integer hashes of NBT block state.
     * Unlike runtime IDs, this hashes should be persistent across versions and should make support for data-driven/custom blocks easier.
     *
     * @since v582
     */
    public boolean blockNetworkIdsHashed;
    /**
     * @since v582
     */
    public boolean createdInEditor;
    /**
     * @since v582
     */
    public boolean exportedFromEditor;
    /**
     * @since v588
     */
    public NetworkPermissions networkPermissions = NetworkPermissions.DEFAULT;
    /**
     * @since v671
     */
    public boolean hardcore;
    /**
     * @since v685
     */
    public String serverId = "";
    /**
     * @since v685
     */
    public String worldId = "";
    /**
     * @since v685
     */
    public String scenarioId = "";
    /**
     * @since v818
     */
    public String ownerIdentifier = "";
    /**
     * @since v827
     * @deprecated v897
     */
    @SuppressWarnings("dep-ann")
    public boolean tickDeathSystemsEnabled;
    /**
     * @since v1001
     */
    public int serverEditorConnectionPolicy;
    /**
     * @since v1001
     */
    public boolean allowAnonymousBlockDropsInEditorWorlds;
    /**
     * @since v1001
     */
    public boolean loggingChat;

    @Override
    public void decode() {
        this.decodeUnsupported();
    }

    @Override
    public void encode() {
        if (this.authoritativeMovementMode == null) { //兼容插件
            this.authoritativeMovementMode = (this.isMovementServerAuthoritative || this.protocol >= ProtocolInfo.v1_21_80) ? AuthoritativeMovementMode.SERVER : AuthoritativeMovementMode.CLIENT;
        }

        this.reset();
        if (this.protocol < ProtocolInfo.v1_2_0) {
            this.encodeLegacyStartGame();
            return;
        }

        this.putEntityUniqueId(this.entityUniqueId);
        this.putEntityRuntimeId(this.entityRuntimeId);
        this.putVarInt(this.playerGamemode);
        this.putVector3f(this.x, this.y, this.z);
        this.putLFloat(this.yaw);
        this.putLFloat(this.pitch);

        /* Level settings start */
        if (protocol >= ProtocolInfo.v1_18_30) {
            this.putLLong(this.seed);
        }else {
            this.putVarInt(this.seed);
        }
        if (protocol >= 407) {
            this.putLShort(0x00); // SpawnBiomeType - Default
            this.putString(protocol >= ProtocolInfo.v1_16_100 ? "plains" : ""); // UserDefinedBiomeName
        }
        this.putVarInt(this.dimension);
        this.putVarInt(this.generator);
        this.putVarInt(this.worldGamemode);
        if (this.protocol >= ProtocolInfo.v1_20_80) {
            this.putBoolean(this.hardcore);
        }
        this.putVarInt(this.difficulty);
        this.putBlockVector3(this.spawnX, this.spawnY, this.spawnZ);
        this.putBoolean(this.hasAchievementsDisabled);
        if (protocol >= ProtocolInfo.v1_19_10) {
            this.putVarInt(this.editorWorldType);
            if (protocol >= ProtocolInfo.v1_19_80) {
                this.putBoolean(this.createdInEditor);
                this.putBoolean(this.exportedFromEditor);
            }
            if (protocol >= ProtocolInfo.v1_26_60) {
                this.putByte((byte) 0); // EditorLevelMigrationVersion.LEGACY
            }
        }
        this.putVarInt(this.dayCycleStopTime);
        if (protocol >= 388) {
            if (protocol >= ProtocolInfo.v1_26_40) {
                this.putUnsignedVarInt(this.eduEditionOffer);
            } else {
                this.putVarInt(this.eduEditionOffer);
            }
        } else {
            this.putBoolean(this.eduMode);
        }
        if (protocol > 224) {
            this.putBoolean(this.hasEduFeaturesEnabled);
            if (protocol >= 407) {
                this.putString(""); // Education Edition Product ID
            }
        }
        this.putLFloat(this.rainLevel);
        this.putLFloat(this.lightningLevel);
        if (protocol >= 332) {
            this.putBoolean(this.hasConfirmedPlatformLockedContent);
        }
        if (protocol >= ProtocolInfo.v1_2_0) {
            this.putBoolean(this.multiplayerGame);
            this.putBoolean(this.broadcastToLAN);
        }
        if (protocol >= 332) {
            this.putVarInt(this.xblBroadcastIntent);
            this.putVarInt(this.platformBroadcastIntent);
        } else if (protocol >= ProtocolInfo.v1_2_0) {
            this.putBoolean(this.broadcastToXboxLive);
        }
        this.putBoolean(this.commandsEnabled);
        this.putBoolean(this.isTexturePacksRequired);
        this.putGameRules(this.gameVersion, gameRules, true);
        if (protocol >= ProtocolInfo.v1_16_100) {
            if (Server.getInstance().enableExperimentMode && !this.experiments.isEmpty()) {
                this.putLInt(this.experiments.size()); // Experiment count
                for (ExperimentData experiment : this.experiments) {
                    this.putString(experiment.getName());
                    this.putBoolean(experiment.isEnabled());
                }
                this.putBoolean(true); // Were experiments previously toggled
            } else {
                this.putLInt(0); // Experiment count
                this.putBoolean(false); // Were experiments previously toggled
            }
        }
        if (protocol >= ProtocolInfo.v1_2_0) {
            this.putBoolean(this.bonusChest);
            if (protocol > 201) {
                this.putBoolean(this.hasStartWithMapEnabled);
            }
            if (protocol < 332) {
                this.putBoolean(this.trustPlayers);
            }
            if (protocol >= ProtocolInfo.v1_26_40) {
                this.putByte((byte) this.permissionLevel);
            } else {
                this.putVarInt(this.permissionLevel);
            }
            if (protocol < 332) {
                this.putVarInt(this.gamePublish);
            }
        }
        if (protocol >= 201) {
            this.putLInt(this.serverChunkTickRange);
        }
        if (protocol >= 223 && protocol < 332) {
            this.putBoolean(this.broadcastToPlatform);
            this.putVarInt(this.platformBroadcastMode);
            this.putBoolean(this.xblBroadcastIntentOld);
        }
        if (protocol > 224) {
            this.putBoolean(this.hasLockedBehaviorPack);
            this.putBoolean(this.hasLockedResourcePack);
            this.putBoolean(this.isFromLockedWorldTemplate);
        }
        if (protocol >= 291) {
            this.putBoolean(this.isUsingMsaGamertagsOnly);
            if (protocol >= 313) {
                this.putBoolean(this.isFromWorldTemplate);
                this.putBoolean(this.isWorldTemplateOptionLocked);
                if (protocol >= 361) {
                    this.putBoolean(this.isOnlySpawningV1Villagers);
                    if (protocol >= ProtocolInfo.v1_13_0) {
                        if (protocol >= ProtocolInfo.v1_19_20) {
                            this.putBoolean(this.isDisablingPersonas);
                            this.putBoolean(this.isDisablingCustomSkins);
                            if (protocol >= ProtocolInfo.v1_19_60) {
                                this.putBoolean(this.emoteChatMuted);
                            }
                        }
                        this.putString(this.vanillaVersion);
                    }
                }
            }
            if (protocol >= ProtocolInfo.v1_16_0) {
                this.putLInt(protocol >= ProtocolInfo.v1_16_100 ? 16 : 0); // Limited world width
                this.putLInt(protocol >= ProtocolInfo.v1_16_100 ? 16 : 0); // Limited world height
                this.putBoolean(false); // Nether type
                if (protocol >= ProtocolInfo.v1_17_30) { // EduSharedUriResource
                    this.putString(""); // buttonName
                    this.putString(""); // linkUri
                }
                this.putBoolean(/*Server.getInstance().enableExperimentMode*/ false); //Force Experimental Gameplay (exclusive to debug clients)
                if (protocol >= ProtocolInfo.v1_19_20) {
                    this.putByte(this.chatRestrictionLevel);
                    this.putBoolean(this.disablePlayerInteractions);
                    if (protocol >= ProtocolInfo.v1_21_0 && protocol < ProtocolInfo.v1_26_0) {
                        this.putString(this.serverId);
                        this.putString(this.worldId);
                        this.putString(this.scenarioId);
                        if (protocol >= ProtocolInfo.v1_21_90) {
                            this.putString(this.ownerIdentifier); // OwnerId
                        }
                    }
                }
            }
        }
        if (protocol >= ProtocolInfo.v1_26_30) {
            this.putVarInt(this.serverEditorConnectionPolicy);
            this.putBoolean(this.allowAnonymousBlockDropsInEditorWorlds);
        }
        /* Level settings end */

        this.putString(this.levelId);
        this.putString(this.worldName);
        this.putString(this.premiumWorldTemplateId);
        this.putBoolean(this.isTrial);
        if (protocol >= ProtocolInfo.v1_13_0) {
            if (protocol >= ProtocolInfo.v1_16_100) {
                if (protocol >= ProtocolInfo.v1_16_210) {
                    if (protocol < ProtocolInfo.v1_21_90) {
                        this.putVarInt(this.authoritativeMovementMode.ordinal());
                    }
                    this.putVarInt(this.rewindHistorySize);
                    this.putBoolean(this.isServerAuthoritativeBlockBreaking);
                } else {
                    this.putVarInt(this.authoritativeMovementMode.ordinal());
                }
            } else {
                this.putBoolean(this.authoritativeMovementMode != AuthoritativeMovementMode.CLIENT);
            }
        }
        this.putLLong(this.currentTick);
        if (protocol >= ProtocolInfo.v1_2_0) {
            this.putVarInt(this.enchantmentSeed);
        }
        if (protocol > ProtocolInfo.v1_5_0) {
            if (protocol >= ProtocolInfo.v1_26_50_27) {
                // v2192 起 vanilla 数据驱动方块属性与自定义方块合并在同一列表下发
                // Since v2192 vanilla data-driven block properties and custom blocks share one list
                BlockPropertySet vanillaBlockProperties = protocol >= ProtocolInfo.v1_26_70
                        ? VANILLA_BLOCK_PROPERTIES_2259
                        : VANILLA_BLOCK_PROPERTIES_2193;
                boolean hasCustomBlocks = this.blockDefinitions != null && !this.blockDefinitions.isEmpty();
                this.putUnsignedVarInt(vanillaBlockProperties.entries().size() + (hasCustomBlocks ? this.blockDefinitions.size() : 0));
                if (this.getClass() == StartGamePacket.class) {
                    this.put(vanillaBlockProperties.bytes());
                } else {
                    // Packet subclasses retain their existing virtual string/NBT writer hooks.
                    for (Map.Entry<String, NbtMap> entry : vanillaBlockProperties.entries()) {
                        this.putString(entry.getKey());
                        this.putNbtTag(entry.getValue());
                    }
                }
                if (hasCustomBlocks) {
                    for (CustomBlockDefinition definition : this.blockDefinitions) {
                        this.putString(definition.identifier());
                        try {
                            CompoundTag serializedNbt = CustomBlockDefinitionSerializer.serialize(definition.nbt(), protocol);
                            this.put(NBTIO.write(serializedNbt, ByteOrder.LITTLE_ENDIAN, true));
                        } catch (Exception e) {
                            log.error("Error while encoding NBT data of CustomBlockDefinition", e);
                        }
                    }
                }
            } else if (protocol >= ProtocolInfo.v1_16_100) {
                if (this.blockDefinitions != null && !this.blockDefinitions.isEmpty()) {
                    this.putUnsignedVarInt(this.blockDefinitions.size());
                    for (CustomBlockDefinition definition : this.blockDefinitions) {
                        this.putString(definition.identifier());
                        try {
                            CompoundTag serializedNbt = CustomBlockDefinitionSerializer.serialize(definition.nbt(), protocol);
                            this.put(NBTIO.write(serializedNbt, ByteOrder.LITTLE_ENDIAN, true));
                        } catch (Exception e) {
                             log.error("Error while encoding NBT data of CustomBlockDefinition", e);
                        }
                    }
                } else {
                    this.putUnsignedVarInt(0); // No custom blocks
                }
            } else {
                this.put(GlobalBlockPalette.getCompiledTable(this.protocol));
            }
            if (protocol >= ProtocolInfo.v1_12_0 && protocol < ProtocolInfo.v1_21_60) {
                this.put(RuntimeItems.getMapping(gameVersion).getItemPalette());
            }
            this.putString(this.multiplayerCorrelationId);
            if (protocol == 354 && version != null && version.startsWith("1.11.4")) {
                this.putBoolean(this.isOnlySpawningV1Villagers);
            } else if (protocol >= ProtocolInfo.v1_16_0) {
                this.putBoolean(protocol >= ProtocolInfo.v1_16_100 && this.isInventoryServerAuthoritative);
                if (protocol >= ProtocolInfo.v1_16_230_50) {
                    this.putString(""); // serverEngine
                    if (protocol >= ProtocolInfo.v1_18_0) {
                        if (protocol >= ProtocolInfo.v1_19_0_29) {
                            try {
                                this.put(NBTIO.writeNetwork(this.playerPropertyData));
                            } catch (IOException e) {
                                throw new RuntimeException(e);
                            }
                        }
                        this.putLLong(0L); // BlockRegistryChecksum
                        if (protocol >= ProtocolInfo.v1_19_0_29) {
                            //this.putUUID(new UUID(0, 0)); // worldTemplateId
                            this.put(EMPTY_UUID); // worldTemplateId
                            if (protocol >= ProtocolInfo.v1_19_20) {
                                this.putBoolean(this.clientSideGenerationEnabled);
                                if (protocol >= ProtocolInfo.v1_19_80) {
                                    this.putBoolean(this.blockNetworkIdsHashed);
                                    if (protocol >= ProtocolInfo.v1_20_0_23) {
                                        if (protocol >= ProtocolInfo.v1_21_100 && protocol < ProtocolInfo.v1_21_130_28) {
                                            this.putBoolean(this.tickDeathSystemsEnabled);
                                        }
                                        this.putBoolean(this.networkPermissions.isServerAuthSounds());
                                        if (protocol >= ProtocolInfo.v1_26_30 && protocol < ProtocolInfo.v1_26_40) {
                                            this.putBoolean(this.loggingChat);
                                        }
                                        if (protocol >= ProtocolInfo.v1_26_0) {
                                            // v924: Server telemetry data
                                            this.putBoolean(false); // containServerJoinInformation
                                            this.putString(this.serverId); // serverIdentifier
                                            this.putString(this.scenarioId); // scenarioIdentifier
                                            this.putString(this.worldId); // worldIdentifier
                                            this.putString(this.ownerIdentifier); // ownerIdentifier
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private void encodeLegacyStartGame() {
        this.putEntityUniqueId(this.entityUniqueId);
        this.putEntityRuntimeId(this.entityRuntimeId);
        this.putVarInt(this.playerGamemode);
        this.putVector3f(this.x, this.y, this.z);
        this.putLFloat(this.pitch);
        this.putLFloat(this.yaw);
        this.putVarInt(this.seed);
        this.putVarInt(this.dimension);
        this.putVarInt(this.generator);
        this.putVarInt(this.worldGamemode);
        this.putVarInt(this.difficulty);
        this.putBlockVector3(this.spawnX, this.spawnY, this.spawnZ);
        this.putBoolean(this.hasAchievementsDisabled);
        this.putVarInt(this.dayCycleStopTime);
        this.putBoolean(this.eduMode);
        this.putLFloat(this.rainLevel);
        this.putLFloat(this.lightningLevel);
        this.putBoolean(this.commandsEnabled);
        this.putBoolean(this.isTexturePacksRequired);
        this.putGameRules(this.gameVersion, this.gameRules, true);
        this.putString(this.levelId);
        this.putString(this.worldName);
        this.putString(this.premiumWorldTemplateId);
    }

    @SuppressWarnings("unused")
    private static class ItemData {
        private String name;
        private int id;
    }
}
