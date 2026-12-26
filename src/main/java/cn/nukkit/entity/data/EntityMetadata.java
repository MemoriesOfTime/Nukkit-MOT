package cn.nukkit.entity.data;

import cn.nukkit.entity.Entity;
import cn.nukkit.item.Item;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.math.Vector3;
import cn.nukkit.math.Vector3f;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.network.protocol.ProtocolInfo;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;

import java.util.Map;
import java.util.TreeMap;

/**
 * @author MagicDroidX
 * Nukkit Project
 */
public class EntityMetadata {

    private Int2ObjectMap<EntityData> map;
    private EntityData nameTag;

    public EntityMetadata() {
        this.map = new Int2ObjectOpenHashMap<>();
    }

    private EntityMetadata(Int2ObjectMap<EntityData> map) {
        this.map = map;
        this.nameTag = map.get(Entity.DATA_NAMETAG);
    }

    public EntityData get(int id) {
        return this.getOrDefault(id, null);
    }

    public synchronized EntityData getOrDefault(int id, EntityData defaultValue) {
        try {
            return this.map.getOrDefault(id, defaultValue).setId(id);
        } catch (Exception e) {
            if (defaultValue != null) {
                return defaultValue.setId(id);
            }
            return null;
        }
    }

    public synchronized boolean exists(int id) {
        return this.map.containsKey(id);
    }

    public synchronized EntityMetadata put(EntityData data) {
        // 确保 LongEntityData 的 dataVersions 被正确初始化
        if (data instanceof LongEntityData longData) {
            int id = data.getId();
            if (id == Entity.DATA_FLAGS) {
                longData.dataVersions = getFlagVersions(longData);
            } else if (id == Entity.DATA_FLAGS_EXTENDED) {
                long legacy = legacyExtendedFlags(ProtocolInfo.v1_19_40, longData.getData());
                long[] cached = longData.dataVersions;
                if (cached == null || cached.length != 1 || cached[0] != legacy) {
                    longData.dataVersions = new long[]{legacy};
                }
            }
        }
        int id = data.getId();
        this.map.put(id, data);
        if (id == Entity.DATA_NAMETAG) {
            this.nameTag = data;
        }
        return this;
    }

    public synchronized EntityData remove(int id) {
        if (id == Entity.DATA_NAMETAG) {
            this.nameTag = null;
        }
        return this.map.remove(id);
    }

    public int getByte(int id) {
        if (getClass() == EntityMetadata.class) {
            EntityData value = this.map.get(id);
            if (value == null) {
                return 0;
            }
            if (value.getClass() == ByteEntityData.class) {
                return ((ByteEntityData) value.setId(id)).data & 0xff;
            }
        }
        return (int) this.getOrDefault(id, new ByteEntityData(id, 0)).getData() & 0xff;
    }

    public int getShort(int id) {
        return (int) this.getOrDefault(id, new ShortEntityData(id, 0)).getData();
    }

    public int getInt(int id) {
        if (getClass() == EntityMetadata.class) {
            EntityData value = this.map.get(id);
            if (value == null) {
                return 0;
            }
            if (value.getClass() == IntEntityData.class) {
                return ((IntEntityData) value.setId(id)).data;
            }
        }
        return (int) this.getOrDefault(id, new IntEntityData(id, 0)).getData();
    }

    public long getLong(int id) {
        if (getClass() == EntityMetadata.class) {
            EntityData value = this.map.get(id);
            if (value == null) {
                return 0L;
            }
            if (value.getClass() == LongEntityData.class) {
                return ((LongEntityData) value.setId(id)).data;
            }
        }
        return (Long) this.getOrDefault(id, new LongEntityData(id, 0)).getData();
    }

    public float getFloat(int id) {
        if (getClass() == EntityMetadata.class) {
            EntityData value = this.map.get(id);
            if (value == null) {
                return 0.0f;
            }
            if (value.getClass() == FloatEntityData.class) {
                return ((FloatEntityData) value.setId(id)).data;
            }
        }
        return (float) this.getOrDefault(id, new FloatEntityData(id, 0)).getData();
    }

    public boolean getBoolean(int id) {
        return this.getByte(id) == 1;
    }

    public CompoundTag getNBT(int id) {
        return (CompoundTag) this.getOrDefault(id, new NBTEntityData(id, new CompoundTag())).getData();
    }

    public String getString(int id) {
        if (getClass() == EntityMetadata.class) {
            // Cache the entry, not its mutable payload: plugins can edit StringEntityData directly.
            EntityData value = id == Entity.DATA_NAMETAG ? this.nameTag : this.map.get(id);
            if (value == null) {
                return "";
            }
            if (value.getClass() == StringEntityData.class) {
                return (String) value.setId(id).getData();
            }
        }
        return (String) this.getOrDefault(id, new StringEntityData(id, "")).getData();
    }

    public Vector3 getPosition(int id) {
        Object value = this.getOrDefault(id, new IntPositionEntityData(id, new Vector3())).getData();
        return value instanceof BlockVector3 pos ? pos.asVector3() : (Vector3) value;
    }

    public Vector3f getFloatPosition(int id) {
        return (Vector3f) this.getOrDefault(id, new Vector3fEntityData(id, new Vector3f())).getData();
    }

    public EntityMetadata putByte(int id, int value) {
        return this.put(new ByteEntityData(id, value));
    }

    public EntityMetadata putShort(int id, int value) {
        return this.put(new ShortEntityData(id, value));
    }

    public EntityMetadata putInt(int id, int value) {
        return this.put(new IntEntityData(id, value));
    }

    public EntityMetadata putLong(int id, long value) {
        return this.put(new LongEntityData(id, value));
    }

    /**
     * 依次移除旧协议尚未引入的标志位，保留各版本可识别的范围。
     * <p>
     * Remove newer flags from highest to lowest so the remaining bit positions stay valid.
     */
    public static long[] getFlagVersions(LongEntityData flags) {
        long data291 = withoutFlag(flags.getData(), Entity.DATA_FLAG_CAN_DASH);
        // Plugins can mutate flags in place. Both older layouts derive entirely from data291.
        long[] cached = flags.dataVersions;
        if (cached != null && cached.length == 3 && cached[2] == data291) {
            return cached;
        }
        long data223 = withoutFlag(data291, Entity.DATA_FLAG_ORPHANED) & ((1L << 57) - 1);
        long data137 = withoutFlag(data223, Entity.DATA_FLAG_WALKER) & ((1L << 49) - 1);
        return new long[]{data137, data223, data291};
    }

    private static long withoutFlag(long flags, int bit) {
        long lower = (1L << bit) - 1;
        return (flags & lower) | ((flags >>> 1) & ~lower);
    }

    /**
     * 旧版移除 CAN_DASH 后，躺下标志移入第一组，其余扩展标志右移一位。
     * <p>
     * Without CAN_DASH, LAYING_DOWN moves to the first word and the remaining flags shift right.
     */
    public static long legacyExtendedFlags(int protocol, long flags) {
        if (protocol >= ProtocolInfo.v1_19_50_20) {
            return flags;
        }
        if (protocol < ProtocolInfo.v1_8_0) {
            return 0L;
        }

        int bits = lastExtendedFlag(protocol) - Long.SIZE;
        long extended = (flags >>> 1) & ((1L << bits) - 1);
        int first = Entity.DATA_FLAG_SNEEZING;
        if (protocol >= ProtocolInfo.v1_16_0) {
            // OUT_OF_CONTROL filled a reserved bit, so later flags do not move.
            return extended & ~(1L << (Entity.DATA_FLAG_OUT_OF_CONTROL - first));
        }
        if (protocol == ProtocolInfo.v1_10_0) {
            // Only one shield-hit animation exists, regardless of shield damage.
            int damaged = Entity.DATA_FLAG_BLOCKED_USING_DAMAGED_SHIELD - first;
            long shieldHit = (extended & (1L << damaged)) >>> 1;
            return withoutFlag(extended, damaged) | shieldHit;
        }
        return withoutFlag(extended, Entity.DATA_FLAG_IS_AVOIDING_BLOCKS - first);
    }

    private static int lastExtendedFlag(int protocol) {
        if (protocol >= ProtocolInfo.v1_19_0) return Entity.DATA_FLAG_SONIC_BOOM;
        if (protocol >= ProtocolInfo.v1_18_30) return Entity.DATA_FLAG_DIGGING;
        if (protocol >= ProtocolInfo.v1_18_10) return Entity.DATA_FLAG_EAT_MOB;
        if (protocol >= ProtocolInfo.v1_17_10) return Entity.DATA_FLAG_OVER_DESCENDABLE_BLOCK;
        if (protocol >= ProtocolInfo.v1_17_0) return Entity.DATA_FLAG_PLAYING_DEAD;
        if (protocol >= ProtocolInfo.v1_16_210) return Entity.DATA_FLAG_RAM_ATTACK;
        if (protocol >= ProtocolInfo.v1_16_0) return Entity.DATA_FLAG_CELEBRATING_SPECIAL;
        if (protocol >= ProtocolInfo.v1_13_0) return Entity.DATA_FLAG_CELEBRATING;
        if (protocol >= ProtocolInfo.v1_12_0) return Entity.DATA_FLAG_HIDDEN_WHEN_INVISIBLE;
        if (protocol >= ProtocolInfo.v1_11_0) return Entity.DATA_FLAG_FACING_TARGET_TO_RANGE_ATTACK;
        if (protocol >= ProtocolInfo.v1_10_0) return Entity.DATA_FLAG_DOOR_OPENER;
        return Entity.DATA_FLAG_FALL_THROUGH_SCAFFOLDING;
    }

    public EntityMetadata putFloat(int id, float value) {
        return this.put(new FloatEntityData(id, value));
    }

    public EntityMetadata putBoolean(int id, boolean value) {
        return this.putByte(id, value ? 1 : 0);
    }

    public EntityMetadata putNBT(int id, CompoundTag tag) {
        return this.put(new NBTEntityData(id, tag));
    }

    public EntityMetadata putSlot(int id, Item value) {
        return this.put(new NBTEntityData(id, value.getNamedTag()));
    }

    public EntityMetadata putString(int id, String value) {
        return this.put(new StringEntityData(id, value));
    }

    public synchronized Map<Integer, EntityData> getMap() {
        return new TreeMap<>(this.map); // Ordered
    }

    @Override
    public synchronized EntityMetadata clone() {
        return new EntityMetadata(new Int2ObjectOpenHashMap<>(this.map));
    }
}
