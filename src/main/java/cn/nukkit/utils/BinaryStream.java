package cn.nukkit.utils;

import cn.nukkit.GameVersion;
import cn.nukkit.Server;
import cn.nukkit.block.Block;
import cn.nukkit.block.BlockID;
import cn.nukkit.entity.Attribute;
import cn.nukkit.entity.data.Skin;
import cn.nukkit.item.*;
import cn.nukkit.item.RuntimeItemMapping.LegacyEntry;
import cn.nukkit.item.RuntimeItemMapping.RuntimeEntry;
import cn.nukkit.item.enchantment.Enchantment;
import cn.nukkit.level.GameRule;
import cn.nukkit.level.GameRules;
import cn.nukkit.level.GlobalBlockPalette;
import cn.nukkit.math.*;
import cn.nukkit.nbt.NBTIO;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;
import cn.nukkit.nbt.tag.StringTag;
import cn.nukkit.network.LittleEndianByteBufInputStream;
import cn.nukkit.network.LittleEndianByteBufOutputStream;
import cn.nukkit.network.protocol.ProtocolInfo;
import cn.nukkit.network.protocol.types.EntityLink;
import cn.nukkit.network.protocol.types.inventory.ContainerSlotType;
import cn.nukkit.network.protocol.types.inventory.FullContainerName;
import cn.nukkit.network.protocol.types.inventory.descriptor.*;
import cn.nukkit.network.protocol.types.inventory.itemstack.request.ItemStackRequest;
import cn.nukkit.network.protocol.types.inventory.itemstack.request.ItemStackRequestSlotData;
import cn.nukkit.network.protocol.types.inventory.itemstack.request.TextProcessingEventOrigin;
import cn.nukkit.network.protocol.types.inventory.itemstack.request.action.*;
import com.google.common.base.Preconditions;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.PooledByteBufAllocator;
import io.netty.buffer.Unpooled;
import it.unimi.dsi.fastutil.io.FastByteArrayInputStream;
import lombok.SneakyThrows;
import org.cloudburstmc.nbt.NBTOutputStream;
import org.cloudburstmc.nbt.NbtUtils;
import org.jetbrains.annotations.NotNull;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.lang.reflect.Array;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.*;

import static org.cloudburstmc.protocol.common.util.Preconditions.checkArgument;

/**
 * BinaryStream
 *
 * @author MagicDroidX
 * Nukkit Project
 */
public class BinaryStream {

    public int offset;
    private byte[] buffer;
    protected int count;

    private static final int MAX_ARRAY_SIZE = 2147483639;
    private static final int MAX_ITEM_STACK_REQUEST_ACTIONS = 128;
    private static final int MAX_ITEM_STACK_REQUEST_FILTER_STRINGS = 128;
    private static final int MAX_ITEM_STACK_REQUEST_CRAFT_ITEMS = 128;

    private static final ClassValue<Boolean> DIRECT_BYTE_WRITE = new ClassValue<>() {
        @Override
        protected Boolean computeValue(Class<?> type) {
            try {
                return type.getMethod("put", byte[].class).getDeclaringClass() == BinaryStream.class;
            } catch (ReflectiveOperationException | SecurityException | LinkageError failure) {
                return false;
            }
        }
    };

    private static final ClassValue<Boolean> DIRECT_BYTE_READ = new ClassValue<>() {
        @Override
        protected Boolean computeValue(Class<?> type) {
            try {
                return type.getMethod("get", int.class).getDeclaringClass() == BinaryStream.class;
            } catch (ReflectiveOperationException | SecurityException | LinkageError failure) {
                return false;
            }
        }
    };

    private final boolean directByteWrite = DIRECT_BYTE_WRITE.get(getClass());

    public BinaryStream() {
        this.buffer = new byte[32];
        this.offset = 0;
        this.count = 0;
    }

    public BinaryStream(int initialCapacity) {
        this.buffer = new byte[initialCapacity];
        this.offset = 0;
        this.count = 0;
    }

    public BinaryStream(byte[] buffer) {
        this(buffer, 0);
    }

    public BinaryStream(byte[] buffer, int offset) {
        this.buffer = buffer;
        this.offset = offset;
        this.count = buffer.length;
    }

    public void reuse() {
        this.offset = 0;
        this.count = 0;
    }

    public BinaryStream reset() {
        this.offset = 0;
        this.count = 0;
        return this;
    }

    public void setBuffer(byte[] buffer) {
        this.buffer = buffer;
        this.count = buffer == null ? -1 : buffer.length;
        this.onBufferChanged();
    }

    public void setBuffer(byte[] buffer, int offset) {
        this.setBuffer(buffer);
        this.setOffset(offset);
    }

    public int getOffset() {
        return offset;
    }

    public void setOffset(int offset) {
        this.offset = offset;
    }

    public byte[] getBuffer() {
        return Arrays.copyOf(buffer, count);
    }

    public byte[] getBufferUnsafe() {
        return buffer;
    }

    public int getCount() {
        return count;
    }

    public void setCount(int count) {
        this.count = count;
    }

    public byte[] get() {
        return this.get(this.count - this.offset);
    }

    public byte[] get(int len) {
        if (len < 0) {
            this.offset = this.count - 1;
            return new byte[0];
        }
        len = Math.min(len, this.count - this.offset);
        this.offset += len;
        return Arrays.copyOfRange(this.buffer, this.offset - len, this.offset);
    }

    public void skip(int len) {
        if (len <= 0) {
            return;
        }
        this.offset += Math.min(len, this.count - this.offset);
    }

    /**
     * 为后续写入预留额外容量，不改变已有字节或读写位置。
     * <p>
     * Reserves additional writable bytes without changing existing bytes or read/write positions.
     */
    public void reserve(int additionalBytes) {
        if (additionalBytes < 0) {
            throw new IllegalArgumentException("Negative additional capacity: " + additionalBytes);
        }
        if (additionalBytes == 0) {
            return;
        }
        long required = (long) this.count + additionalBytes;
        if (required > Integer.MAX_VALUE) {
            throw new OutOfMemoryError("Required array size too large");
        }
        this.ensureCapacity((int) required);
    }

    public void put(byte[] bytes) {
        if (bytes == null) {
            return;
        }

        this.ensureCapacity(this.count + bytes.length);

        System.arraycopy(bytes, 0, this.buffer, this.count, bytes.length);
        this.count += bytes.length;
    }

    public void put(byte[] bytes, int offset, int length) {
        if (bytes == null) {
            return;
        }
        Objects.checkFromIndexSize(offset, length, bytes.length);
        if (!directByteWrite) {
            this.put(Arrays.copyOfRange(bytes, offset, offset + length));
            return;
        }
        if (length == 0) {
            return;
        }
        this.ensureCapacity(Math.addExact(this.count, length));
        System.arraycopy(bytes, offset, this.buffer, this.count, length);
        this.count += length;
    }

    public long getLong() {
        if (canReadDirect(8)) {
            int index = this.offset;
            long value = ((long) this.buffer[index] << 56) |
                    ((this.buffer[index + 1] & 0xffL) << 48) |
                    ((this.buffer[index + 2] & 0xffL) << 40) |
                    ((this.buffer[index + 3] & 0xffL) << 32) |
                    ((this.buffer[index + 4] & 0xffL) << 24) |
                    ((this.buffer[index + 5] & 0xffL) << 16) |
                    ((this.buffer[index + 6] & 0xffL) << 8) |
                    (this.buffer[index + 7] & 0xffL);
            this.offset = index + 8;
            return value;
        }
        return Binary.readLong(this.get(8));
    }

    public void putLong(long l) {
        this.put(Binary.writeLong(l));
    }

    public int getInt() {
        return readBigEndianInt();
    }

    private int readBigEndianInt() {
        if (canReadDirect(4)) {
            int index = this.offset;
            int value = (this.buffer[index] << 24) |
                    ((this.buffer[index + 1] & 0xff) << 16) |
                    ((this.buffer[index + 2] & 0xff) << 8) |
                    (this.buffer[index + 3] & 0xff);
            this.offset = index + 4;
            return value;
        }
        return Binary.readInt(this.get(4));
    }

    private boolean canReadDirect(int width) {
        // Keep get(int) interception and its original malformed/padded-read behavior.
        return (getClass() == BinaryStream.class || DIRECT_BYTE_READ.get(getClass()))
                && this.offset >= 0 && this.count >= width
                && this.offset <= this.count - width && this.buffer != null
                && this.offset <= this.buffer.length - width;
    }

    public void putInt(int i) {
        this.put(Binary.writeInt(i));
    }

    public long getLLong() {
        if (canReadDirect(8)) {
            int index = this.offset;
            long value = ((long) this.buffer[index + 7] << 56) |
                    ((this.buffer[index + 6] & 0xffL) << 48) |
                    ((this.buffer[index + 5] & 0xffL) << 40) |
                    ((this.buffer[index + 4] & 0xffL) << 32) |
                    ((this.buffer[index + 3] & 0xffL) << 24) |
                    ((this.buffer[index + 2] & 0xffL) << 16) |
                    ((this.buffer[index + 1] & 0xffL) << 8) |
                    (this.buffer[index] & 0xffL);
            this.offset = index + 8;
            return value;
        }
        return Binary.readLLong(this.get(8));
    }

    public void putLLong(long l) {
        this.put(Binary.writeLLong(l));
    }

    public int getLInt() {
        return readLittleEndianInt();
    }

    private int readLittleEndianInt() {
        // Keep the old short-read/padded-buffer behavior on malformed input.
        if (this.offset >= 0 && this.count >= 4 && this.offset <= this.count - 4
                && this.buffer != null && this.offset <= this.buffer.length - 4) {
            int value = Binary.readLInt(this.buffer, this.offset);
            this.offset += 4;
            return value;
        }
        return Binary.readLInt(this.get(4));
    }

    public void putLInt(int i) {
        if (!directByteWrite) {
            this.put(Binary.writeLInt(i));
            return;
        }
        this.ensureCapacity(this.count + Integer.BYTES);
        int index = this.count;
        this.buffer[index] = (byte) i;
        this.buffer[index + 1] = (byte) (i >>> 8);
        this.buffer[index + 2] = (byte) (i >>> 16);
        this.buffer[index + 3] = (byte) (i >>> 24);
        this.count = index + Integer.BYTES;
    }

    public int getShort() {
        if (canReadDirect(2)) {
            int index = this.offset;
            int value = ((this.buffer[index] & 0xff) << 8) | (this.buffer[index + 1] & 0xff);
            this.offset = index + 2;
            return value;
        }
        return Binary.readShort(this.get(2));
    }

    public void putShort(int s) {
        this.put(Binary.writeShort(s));
    }

    public int getLShort() {
        if (canReadDirect(2)) {
            int index = this.offset;
            int value = ((this.buffer[index + 1] & 0xff) << 8) | (this.buffer[index] & 0xff);
            this.offset = index + 2;
            return value;
        }
        return Binary.readLShort(this.get(2));
    }

    public void putLShort(int s) {
        this.put(Binary.writeLShort(s));
    }

    public float getFloat() {
        return getFloat(-1);
    }

    public float getFloat(int accuracy) {
        float value = Float.intBitsToFloat(readBigEndianInt());
        return accuracy > -1 ? (float) NukkitMath.round(value, accuracy) : value;
    }

    public void putFloat(float v) {
        this.put(Binary.writeFloat(v));
    }

    public float getLFloat() {
        return getLFloat(-1);
    }

    public float getLFloat(int accuracy) {
        float value = Float.intBitsToFloat(readLittleEndianInt());
        return accuracy > -1 ? (float) NukkitMath.round(value, accuracy) : value;
    }

    public void putLFloat(float v) {
        this.put(Binary.writeLFloat(v));
    }

    public void putLDouble(double v) {
        this.put(Binary.writeLDouble(v));
    }

    public int getTriad() {
        if (canReadDirect(3)) {
            int index = this.offset;
            int value = ((this.buffer[index] & 0xff) << 16) |
                    ((this.buffer[index + 1] & 0xff) << 8) | (this.buffer[index + 2] & 0xff);
            this.offset = index + 3;
            return value;
        }
        return Binary.readTriad(this.get(3));
    }

    public void putTriad(int triad) {
        this.put(Binary.writeTriad(triad));
    }

    public int getLTriad() {
        if (canReadDirect(3)) {
            int index = this.offset;
            int value = ((this.buffer[index + 2] & 0xff) << 16) |
                    ((this.buffer[index + 1] & 0xff) << 8) | (this.buffer[index] & 0xff);
            this.offset = index + 3;
            return value;
        }
        return Binary.readLTriad(this.get(3));
    }

    public void putLTriad(int triad) {
        this.put(Binary.writeLTriad(triad));
    }

    public boolean getBoolean() {
        return this.getByte() == 0x01;
    }

    public void putBoolean(boolean bool) {
        this.putByte((byte) (bool ? 1 : 0));
    }

    public byte getSingedByte() {
        return this.buffer[this.offset++];
    }

    public int getByte() {
        return this.buffer[this.offset++] & 0xff;
    }

    public void putByte(byte b) {
        if (!directByteWrite) {
            this.put(new byte[]{b});
            return;
        }
        this.ensureCapacity(this.count + 1);
        this.buffer[this.count] = b;
        this.count += 1;
    }

    public void putByte(int b) {
        putByte((byte) b);
    }

    /**
     * Reads a list of Attributes from the stream.
     *
     * @return Attribute[]
     */
    public Attribute[] getAttributeList() throws Exception {
        List<Attribute> list = new ArrayList<>();
        long count = this.getUnsignedVarInt();

        for (int i = 0; i < count; ++i) {
            String name = this.getString();
            Attribute attr = Attribute.getAttributeByName(name);
            if (attr != null) {
                attr.setMinValue(this.getLFloat());
                attr.setValue(this.getLFloat());
                attr.setMaxValue(this.getLFloat());
                list.add(attr);
            } else {
                throw new Exception("Unknown attribute type \"" + name + '"');
            }
        }

        return list.toArray(new Attribute[0]);
    }

    /**
     * Writes a list of Attributes to the packet buffer using the standard format.
     */
    public void putAttributeList(Attribute[] attributes) {
        this.putUnsignedVarInt(attributes.length);
        for (Attribute attribute : attributes) {
            this.putString(attribute.getName());
            this.putLFloat(attribute.getMinValue());
            this.putLFloat(attribute.getValue());
            this.putLFloat(attribute.getMaxValue());
        }
    }

    public void putUUID(UUID uuid) {
        this.put(Binary.writeUUID(uuid));
    }

    public UUID getUUID() {
        return Binary.readUUID(this.get(16));
    }

    @Deprecated
    public void putSkin(Skin skin) {
        Server.mvw("BinaryStream#putSkin(Skin)");
        this.putSkin(GameVersion.getLastVersion(), skin);
    }

    @Deprecated
    public void putSkin(int protocol, Skin skin) {
        this.putSkin(GameVersion.byProtocol(protocol, Server.getInstance().onlyNetEaseMode), skin);
    }

    private static byte[] steveSkinDecoded;

    public void putSkin(GameVersion gameVersion, Skin skin) {
        int protocol = gameVersion.getProtocol();
        if (protocol < ProtocolInfo.v1_2_0) {
            boolean useSteve = skin.isPersona();
            if (!useSteve) {
                int skinLen = skin.getSkinData().data.length;
                useSteve = skinLen != Skin.SINGLE_SKIN_SIZE && skinLen != Skin.DOUBLE_SKIN_SIZE;
            }
            if (useSteve) {
                this.putString("Standard_Steve");
                this.putByteArray(steveSkinDecoded != null ? steveSkinDecoded : (steveSkinDecoded = Base64.getDecoder().decode(Skin.STEVE_SKIN)));
            } else {
                this.putString(skin.isSlim() ? "Standard_CustomSlim" : "Standard_Custom");
                this.putByteArray(skin.getSkinData().data);
            }
            return;
        }

        this.putString(skin.getSkinId());

        if (protocol < ProtocolInfo.v1_13_0) {
            boolean useSteve = skin.isPersona();
            if (!useSteve && protocol < ProtocolInfo.v1_2_13) {
                useSteve = skin.getSkinData().data.length != Skin.SINGLE_SKIN_SIZE && skin.getSkinData().data.length != Skin.DOUBLE_SKIN_SIZE;
            }
            if (useSteve) {
                this.putByteArray(steveSkinDecoded != null ? steveSkinDecoded : (steveSkinDecoded = Base64.getDecoder().decode(Skin.STEVE_SKIN)));
                this.putByteArray(skin.getCapeData().data);
                this.putString("geometry.humanoid.custom");
                this.putString(Skin.STEVE_GEOMETRY_OLD);
            } else {
                this.putByteArray(skin.getSkinData().data);
                this.putByteArray(skin.getCapeData().data);
                this.putString(skin.isSlim() ? "geometry.humanoid.customSlim" : "geometry.humanoid.custom");
                this.putString(skin.getGeometryData());
            }
        } else {
            if (protocol >= ProtocolInfo.v1_16_210 && protocol < ProtocolInfo.v1_26_60) {
                this.putString(skin.getPlayFabId());
            }
            this.putString(skin.getSkinResourcePatch());
            this.putImage(skin.getSkinData());

            List<SkinAnimation> animations = skin.getAnimations();
            if (protocol >= ProtocolInfo.v1_26_40) {
                this.putUnsignedVarInt(animations.size());
            } else {
                this.putLInt(animations.size());
            }
            for (SkinAnimation animation : animations) {
                this.putImage(animation.image);
                if (protocol >= ProtocolInfo.v1_26_40) {
                    this.putUnsignedVarInt(animation.type);
                    this.putLFloat(animation.frames);
                    this.putUnsignedVarInt(animation.expression);
                } else {
                    this.putLInt(animation.type);
                    this.putLFloat(animation.frames);
                    if (protocol >= ProtocolInfo.v1_16_100) {
                        this.putLInt(animation.expression);
                    }
                }
            }

            this.putImage(skin.getCapeData());
            String geometryData = skin.getGeometryData();
            if (protocol >= ProtocolInfo.v1_26_30 && skin.isLegacyGeometry()) {
                geometryData = Skin.STEVE_GEOMETRY;
            }
            this.putString(geometryData);
            if (protocol >= ProtocolInfo.v1_17_30) {
                this.putString(skin.getGeometryDataEngineVersion());
            }
            this.putString(skin.getAnimationData());
            if (protocol < ProtocolInfo.v1_17_30) {
                this.putBoolean(skin.isPremium());
                this.putBoolean(skin.isPersona());
                this.putBoolean(skin.isCapeOnClassic());
            }
            this.putString(skin.getCapeId());
            this.putString(skin.getFullSkinId());
            if (protocol >= ProtocolInfo.v1_14_60) {
                boolean v2168 = protocol >= ProtocolInfo.v1_26_40;
                if (v2168) {
                    this.putByte((byte) (skin.isSlim() ? 0 : 1));
                    this.putLInt(skinColorToInt(skin.getSkinColor()));
                } else {
                    this.putString(skin.isSlim() ? "slim" : "wide");
                    this.putString(skin.getSkinColor());
                }

                List<PersonaPiece> pieces = skin.getPersonaPieces();
                if (v2168) {
                    this.putUnsignedVarInt(pieces.size());
                } else {
                    this.putLInt(pieces.size());
                }
                for (PersonaPiece piece : pieces) {
                    this.putString(piece.id);
                    if (v2168) {
                        this.putLInt(piece.type.ordinal());
                        this.putUUID(piece.packId);
                    } else {
                        this.putString(piece.type.getSerializeName());
                        this.putString(piece.packId.toString());
                    }
                    this.putBoolean(piece.isDefault);
                    this.putString(piece.productId);
                }

                List<PersonaPieceTint> tints = skin.getTintColors();
                if (v2168) {
                    this.putUnsignedVarInt(tints.size());
                } else {
                    this.putLInt(tints.size());
                }
                for (PersonaPieceTint tint : tints) {
                    this.putString(tint.pieceType.getSerializeName());
                    if (v2168) {
                        for (int i = 0; i < 4; i++) {
                            this.putLInt(i < tint.colors.size() ? skinColorToInt(tint.colors.get(i)) : 0);
                        }
                    } else {
                        List<String> colors = tint.colors;
                        this.putLInt(colors.size());
                        for (String color : colors) {
                            this.putString(color);
                        }
                    }
                }

                if (protocol >= ProtocolInfo.v1_17_30) {
                    this.putBoolean(skin.isPremium());
                    this.putBoolean(skin.isPersona());
                    this.putBoolean(skin.isCapeOnClassic());
                    this.putBoolean(skin.isPrimaryUser());
                    if (protocol >= ProtocolInfo.v1_19_63) {
                        this.putBoolean(skin.isOverridingPlayerAppearance());
                    }
                    if (v2168) {
                        this.putString(Boolean.toString(skin.isTrusted()));
                        this.putString(skin.getProfileHash());
                    }
                }
            }
        }
    }

    public void putImage(SerializedImage image) {
        this.putLInt(image.width);
        this.putLInt(image.height);
        this.putByteArray(image.data);
    }

    /**
     * Estimates the encoded byte size of {@link #putSkin(GameVersion, Skin)} so callers
     * such as {@code PlayerListPacket} and {@code PlayerSkinPacket} can reserve the target
     * buffer upfront instead of geometrically doubling multi-megabyte byte arrays.
     */
    public static int estimatedSkinSize(GameVersion gameVersion, Skin skin) {
        if (skin == null || gameVersion == null) {
            return 0;
        }
        int protocol = gameVersion.getProtocol();
        long size = estimatedStringBytes(skin.getSkinId()) + 64L;
        if (protocol < ProtocolInfo.v1_13_0) {
            boolean useSteve = skin.isPersona();
            SerializedImage skinImage = skin.getSkinData();
            int skinLen = skinImage != null && skinImage.data != null ? skinImage.data.length : 0;
            if (!useSteve && protocol < ProtocolInfo.v1_2_13) {
                useSteve = skinLen != Skin.SINGLE_SKIN_SIZE && skinLen != Skin.DOUBLE_SKIN_SIZE;
            }
            int steveLen = steveSkinDecoded != null ? steveSkinDecoded.length : Skin.DOUBLE_SKIN_SIZE;
            size += (useSteve ? steveLen : skinLen) + 5L;
            SerializedImage cape = skin.getCapeData();
            size += (cape != null && cape.data != null ? cape.data.length : 0) + 5L;
            size += 36L + (useSteve ? Skin.STEVE_GEOMETRY_OLD.length() + 5L : estimatedStringBytes(skin.getGeometryData()));
            return saturatedCapacity(size);
        }

        if (protocol >= ProtocolInfo.v1_16_210 && protocol < ProtocolInfo.v1_26_60) {
            size += estimatedStringBytes(skin.getPlayFabId());
        }
        size += estimatedStringBytes(skin.getSkinResourcePatch());
        size += estimatedImageBytes(skin.getSkinData());

        List<SkinAnimation> animations = skin.getAnimations();
        if (animations != null) {
            for (SkinAnimation animation : animations) {
                if (animation != null) {
                    size += estimatedImageBytes(animation.image) + 16L;
                }
            }
        }

        size += estimatedImageBytes(skin.getCapeData());
        size += estimatedStringBytes(skin.getGeometryData());
        if (protocol >= ProtocolInfo.v1_17_30) {
            size += estimatedStringBytes(skin.getGeometryDataEngineVersion());
        }
        size += estimatedStringBytes(skin.getAnimationData());
        size += estimatedStringBytes(skin.getCapeId());
        size += estimatedStringBytes(skin.getFullSkinId());

        if (protocol >= ProtocolInfo.v1_14_60) {
            size += estimatedStringBytes(skin.getArmSize());
            size += estimatedStringBytes(skin.getSkinColor());
            List<PersonaPiece> pieces = skin.getPersonaPieces();
            if (pieces != null) {
                for (PersonaPiece piece : pieces) {
                    if (piece != null) {
                        size += estimatedStringBytes(piece.id) + estimatedStringBytes(piece.productId) + 64L;
                    }
                }
            }
            List<PersonaPieceTint> tints = skin.getTintColors();
            if (tints != null) {
                for (PersonaPieceTint tint : tints) {
                    if (tint != null) {
                        int colors = tint.colors != null ? tint.colors.size() : 0;
                        size += 64L + colors * 20L;
                    }
                }
            }
            if (protocol >= ProtocolInfo.v1_26_40) {
                size += 10L + estimatedStringBytes(skin.getProfileHash());
            }
        }
        return saturatedCapacity(size);
    }

    public static int estimatedStringBytes(String value) {
        if (value == null || value.isEmpty()) {
            return 5;
        }
        int len = value.length();
        if (len <= 64) {
            return len * 3 + 5;
        }
        long est = (long) len + (len >>> 4) + 16L;
        return est > MAX_ARRAY_SIZE ? MAX_ARRAY_SIZE : (int) est;
    }

    private static long estimatedImageBytes(SerializedImage image) {
        return 13L + (image != null && image.data != null ? image.data.length : 0);
    }

    private static int saturatedCapacity(long size) {
        if (size <= 0L) {
            return 0;
        }
        return size > MAX_ARRAY_SIZE ? MAX_ARRAY_SIZE : (int) size;
    }

    // v2168: skin 字段类型转换辅助 / v2168 skin field-type conversion helpers
    private static int skinColorToInt(String color) {
        // 颜色字符串形如 "#RRGGBB" / "#RRGGBBAA" / "#0"，转 intLE ARGB（默认 0）
        if (color == null || color.isEmpty()) {
            return 0;
        }
        String hex = color.startsWith("#") ? color.substring(1) : color;
        try {
            int rgba;
            if (hex.length() <= 4) {
                // 短色码（无前缀的纯数字/简写）按十进制处理
                return Integer.parseInt(color.startsWith("#") ? hex : color);
            }
            if (hex.length() == 6) {
                rgba = (int) (Long.parseLong(hex, 16) | 0xFF000000L);
            } else {
                rgba = (int) Long.parseLong(hex, 16);
            }
            return rgba;
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    private static String intToSkinColor(int argb) {
        char[] color = new char[9];
        color[0] = '#';
        for (int index = 8; index > 0; index--) {
            int digit = argb & 0xf;
            color[index] = (char) (digit < 10 ? '0' + digit : 'A' + digit - 10);
            argb >>>= 4;
        }
        return new String(color);
    }

    public SerializedImage getImage() {
        int width = this.getLInt();
        int height = this.getLInt();
        byte[] data = this.getByteArray();
        return new SerializedImage(width, height, data);
    }

    public SerializedImage getImage(int maxSize) {
        int width = this.getLInt();
        int height = this.getLInt();
        byte[] data = this.getByteArray(maxSize);
        return new SerializedImage(width, height, data);
    }

    @Deprecated
    public Skin getSkin() {
        Server.mvw("BinaryStream#getSkin()");
        return getSkin(ProtocolInfo.CURRENT_PROTOCOL);
    }

    public Skin getSkin(int protocol) { // Can be used only with protocol >= 388
        Skin skin = new Skin();
        skin.setSkinId(this.getString());
        if (protocol >= ProtocolInfo.v1_16_210 && protocol < ProtocolInfo.v1_26_60) {
            skin.setPlayFabId(this.getString());
        }
        skin.setSkinResourcePatch(this.getString());
        skin.setSkinData(this.getImage(Skin.SKIN_PERSONA_SIZE));

        int animationCount = protocol >= ProtocolInfo.v1_26_40 ? (int) this.getUnsignedVarInt() : this.getLInt();
        for (int i = 0; i < Math.min(animationCount, 1024); i++) {
            SerializedImage image = this.getImage(Skin.SKIN_128_128_SIZE);
            int type;
            float frames;
            int expression;
            if (protocol >= ProtocolInfo.v1_26_40) {
                type = (int) this.getUnsignedVarInt();
                frames = this.getLFloat();
                expression = (int) this.getUnsignedVarInt();
            } else {
                type = this.getLInt();
                frames = this.getLFloat();
                expression = protocol >= ProtocolInfo.v1_16_100 ? this.getLInt() : 0;
            }
            skin.getAnimations().add(new SkinAnimation(image, type, frames, expression));
        }

        skin.setCapeData(this.getImage(Skin.SINGLE_SKIN_SIZE));
        skin.setGeometryData(this.getString());
        if (protocol >= ProtocolInfo.v1_17_30) {
            skin.setGeometryDataEngineVersion(this.getString());
        }
        skin.setAnimationData(this.getString());
        if (protocol < ProtocolInfo.v1_17_30) {
            skin.setPremium(this.getBoolean());
            skin.setPersona(this.getBoolean());
            skin.setCapeOnClassic(this.getBoolean());
        }
        skin.setCapeId(this.getString());
        skin.setFullSkinId(this.getString());
        if (protocol >= ProtocolInfo.v1_14_60) {
            boolean v2168 = protocol >= ProtocolInfo.v1_26_40;
            if (v2168) {
                skin.setArmSize(this.getByte() != 0 ? "wide" : "slim");
                skin.setSkinColor(intToSkinColor(this.getLInt()));
            } else {
                skin.setArmSize(this.getString());
                skin.setSkinColor(this.getString());
            }

            int piecesLength = v2168 ? (int) this.getUnsignedVarInt() : this.getLInt();
            for (int i = 0; i < Math.min(piecesLength, 1024); i++) {
                String pieceId = this.getString();
                String pieceType;
                String packId;
                if (v2168) {
                    pieceType = PersonaPieceType.fromOrdinal(this.getLInt()).getSerializeName();
                    packId = this.getUUID().toString();
                } else {
                    pieceType = this.getString();
                    packId = this.getString();
                }
                boolean isDefault = this.getBoolean();
                String productId = this.getString();
                skin.getPersonaPieces().add(new PersonaPiece(pieceId, pieceType, packId, isDefault, productId));
            }

            int tintsLength = v2168 ? (int) this.getUnsignedVarInt() : this.getLInt();
            for (int i = 0; i < Math.min(tintsLength, 1024); i++) {
                String pieceType = this.getString();
                List<String> colors = new ArrayList<>();
                if (v2168) {
                    for (int i2 = 0; i2 < 4; i2++) {
                        colors.add(intToSkinColor(this.getLInt()));
                    }
                } else {
                    int colorsLength = this.getLInt();
                    for (int i2 = 0; i2 < Math.min(colorsLength, 1024); i2++) {
                        colors.add(this.getString());
                    }
                }
                skin.getTintColors().add(new PersonaPieceTint(pieceType, colors));
            }

            if (protocol >= ProtocolInfo.v1_17_30) {
                skin.setPremium(this.getBoolean());
                skin.setPersona(this.getBoolean());
                skin.setCapeOnClassic(this.getBoolean());
                skin.setPrimaryUser(this.getBoolean());
                if (protocol >= ProtocolInfo.v1_19_63) {
                    skin.setOverridingPlayerAppearance(this.getBoolean());
                }
                if (v2168) {
                    skin.setTrusted(Boolean.parseBoolean(this.getString()));
                    skin.setProfileHash(this.getString());
                }
            }
        }
        return skin;
    }

    private static final int CAMPFIRE_BLOCK_ITEM = 255 - BlockID.CAMPFIRE_BLOCK;
    private static final String MV_CAMPFIRE_BLOCK = "mv_campfire_block";
    private static final String MV_ORIGIN_NBT = "mv_origin_nbt";
    private static final String MV_ORIGIN_ID = "mv_origin_id";
    private static final String MV_ORIGIN_NAMESPACE = "mv_origin_namespace";
    private static final String MV_ORIGIN_META = "mv_origin_meta";

    private static Item markCampfire(Item item) {
        boolean block = item.getId() == CAMPFIRE_BLOCK_ITEM;
        if (!block && item.getNamedTagEntry(MV_CAMPFIRE_BLOCK) == null) {
            return item;
        }

        Item copy = item.clone();
        CompoundTag tag = copy.getOrCreateNamedTag();
        CompoundTag marker = new CompoundTag().putBoolean("block", block);
        if (tag.contains(MV_CAMPFIRE_BLOCK)) {
            marker.put("original", tag.removeAndGet(MV_CAMPFIRE_BLOCK));
        }
        return copy.setNamedTag(tag.putCompound(MV_CAMPFIRE_BLOCK, marker));
    }

    private static int restoreCampfireId(CompoundTag tag, CompoundTag marker) {
        tag.remove(MV_CAMPFIRE_BLOCK);
        if (marker.contains("original")) {
            tag.put(MV_CAMPFIRE_BLOCK, marker.removeAndGet("original"));
        }
        return marker.getBoolean("block") ? CAMPFIRE_BLOCK_ITEM : Item.CAMPFIRE;
    }

    @Deprecated
    public Item getSlot() {
        Server.mvw("BinaryStream#getSlot()");
        return this.getSlot(GameVersion.getLastVersion());
    }

    @Deprecated
    public Item getSlot(int protocolId) {
        return this.getSlot(GameVersion.byProtocol(protocolId, false));
    }

    public Item getSlot(GameVersion gameVersion) {
        int protocolId = gameVersion.getProtocol();
        if (protocolId >= ProtocolInfo.v1_16_220) {
            return this.getSlotNew(gameVersion);
        }

        int runtimeId = this.getVarInt();
        if (runtimeId == 0) {
            return Item.get(Item.AIR, 0, 0);
        }

        int auxValue = this.getVarInt();
        int damage = auxValue >> 8;
        if (damage == Short.MAX_VALUE) {
            damage = -1;
        }

        boolean campfireAlias = protocolId == ProtocolInfo.v1_10_0 && runtimeId == CAMPFIRE_BLOCK_ITEM;
        Integer id = null;
        String stringId = null;
        if (protocolId < ProtocolInfo.v1_16_100) {
            id = campfireAlias ? Item.CAMPFIRE : runtimeId;
        } else {
            RuntimeItemMapping mapping = RuntimeItems.getMapping(gameVersion);
            stringId = getRegisteredStringItemIdentifier(mapping, runtimeId);
            try {
                if (stringId == null) {
                    LegacyEntry legacyEntry = mapping.fromRuntime(runtimeId);
                    id = legacyEntry.getLegacyId();
                    if (legacyEntry.isHasDamage()) {
                        damage = legacyEntry.getDamage();
                    }
                }
            } catch (IllegalArgumentException e) {

            }

            if (id == null || !Utils.hasItemOrBlock(id)) {
                if (stringId == null) {
                    stringId = mapping.getNamespacedIdByNetworkId(runtimeId);
                }
                if (stringId == null) {
                    throw new IllegalArgumentException("Unknown item: runtimeID=" + runtimeId + " protocol=" + protocolId);
                }
                id = null;
            }
        }

        int cnt = auxValue & 0xff;

        int nbtLen = this.getLShort();
        byte[] nbt = new byte[0];
        if (nbtLen < Short.MAX_VALUE) {
            nbt = this.get(nbtLen);
        } else if (nbtLen == 65535) {
            int nbtTagCount = (int) getUnsignedVarInt();
            int offset = this.offset;
            FastByteArrayInputStream stream = new FastByteArrayInputStream(get());
            for (int i = 0; i < nbtTagCount; i++) {
                try {
                    // TODO: 05/02/2019 This hack is necessary because we keep the raw NBT tag. Try to remove it.
                    CompoundTag tag = NBTIO.readSafely(stream, ByteOrder.LITTLE_ENDIAN, true);
                    // Hack for tool damage
                    if (tag.contains("Damage")) {
                        boolean isOriginStringItem = id != null
                                && id == Item.INFO_UPDATE
                                && tag.contains(MV_ORIGIN_ID)
                                && tag.getInt(MV_ORIGIN_ID) == ItemID.STRING_IDENTIFIED_ITEM
                                && tag.contains(MV_ORIGIN_NAMESPACE);
                        if (!isOriginStringItem) {
                            damage = tag.getInt("Damage");
                        }
                        tag.remove("Damage");
                    }
                    if (tag.contains("__DamageConflict__")) {
                        tag.put("Damage", tag.removeAndGet("__DamageConflict__"));
                    }
                    if (tag.containsList("ench")) {
                        int enchCount = tag.getList("ench", CompoundTag.class).getAll().size();
                        if (enchCount > Enchantment.getEnchantments().length * 1.5) {
                            throw new RuntimeException("Too many enchantment: " + enchCount);
                        }
                    }
                    if (!tag.getAllTags().isEmpty()) {
                        nbt = NBTIO.write(tag, ByteOrder.LITTLE_ENDIAN, false);
                    }
                } catch (IOException e) {
                    throw new RuntimeException(e);
                }
            }
            setOffset(offset + (int) stream.position());
        }

        int canPlaceCount = this.getVarInt();
        if (canPlaceCount > 4096) {
            throw new RuntimeException("Too many CanPlaceOn blocks: " + canPlaceCount);
        }

        String[] canPlaceOn = new String[canPlaceCount];
        for (int i = 0; i < canPlaceOn.length; ++i) {
            canPlaceOn[i] = this.getString();
        }

        int canBreakCount = this.getVarInt();
        if (canBreakCount > 4096) {
            throw new RuntimeException("Too many CanDestroy blocks: " + canBreakCount);
        }

        String[] canDestroy = new String[canBreakCount];
        for (int i = 0; i < canDestroy.length; ++i) {
            canDestroy[i] = this.getString();
        }

        try {
            if (nbt.length > 0) { // Protocol always < v1_16_220
                CompoundTag tag = Item.parseCompoundTag(nbt.clone());
                if (campfireAlias && tag.get(MV_CAMPFIRE_BLOCK) instanceof CompoundTag marker
                        && marker.containsByte("block")) {
                    id = restoreCampfireId(tag, marker);
                    nbt = tag.isEmpty() ? new byte[0] : NBTIO.write(tag, ByteOrder.LITTLE_ENDIAN);
                } else if (!campfireAlias && tag.contains(MV_ORIGIN_ID) && tag.contains(MV_ORIGIN_META)) {
                    int originID = tag.getInt(MV_ORIGIN_ID);
                    int originMeta = tag.getInt(MV_ORIGIN_META);

                    Item item;
                    if (protocolId >= ProtocolInfo.v1_2_0 && protocolId < ProtocolInfo.v1_2_13
                            && id == Item.INFO_UPDATE && originID < 0) {
                        id = originID;
                        damage = originMeta;
                    } else if (protocolId < ProtocolInfo.v1_16_100
                            && id == Item.INFO_UPDATE
                            && originID == ItemID.STRING_IDENTIFIED_ITEM
                            && tag.contains(MV_ORIGIN_NAMESPACE)) {
                        stringId = tag.getString(MV_ORIGIN_NAMESPACE);
                        id = null;
                    } else if (id != null) { //数字id
                        if ((id == Item.INFO_UPDATE && (originID >= Item.SUSPICIOUS_STEW
                                || (originID != Item.STRING_IDENTIFIED_ITEM
                                && !Item.get(originID, originMeta, 1).isSupportedOn(gameVersion)))) ||
                                (id == Item.DIAMOND_SWORD && originID == Item.NETHERITE_SWORD) ||
                                (id == Item.DIAMOND_SHOVEL && originID == Item.NETHERITE_SHOVEL) ||
                                (id == Item.DIAMOND_PICKAXE && originID == Item.NETHERITE_PICKAXE) ||
                                (id == Item.DIAMOND_AXE && originID == Item.NETHERITE_AXE) ||
                                (id == Item.DIAMOND_HOE && originID == Item.NETHERITE_HOE) ||
                                (id == Item.DIAMOND_HELMET && originID == Item.NETHERITE_HELMET) ||
                                (id == Item.DIAMOND_CHESTPLATE && originID == Item.NETHERITE_CHESTPLATE) ||
                                (id == Item.DIAMOND_LEGGINGS && originID == Item.NETHERITE_LEGGINGS) ||
                                (id == Item.DIAMOND_BOOTS && originID == Item.NETHERITE_BOOTS) ||
                                (id == Item.CARROT_ON_A_STICK && originID == Item.WARPED_FUNGUS_ON_A_STICK) ||
                                (id == Item.RECORD_13 && originID == Item.RECORD_PIGSTEP)) {
                            id = originID;
                        }
                    }

                    if (tag.contains(MV_ORIGIN_NBT)) {
                        nbt = NBTIO.write(tag.getCompound(MV_ORIGIN_NBT), ByteOrder.LITTLE_ENDIAN);
                    } else {
                        nbt = new byte[0];
                    }
                }
            }
        } catch (Exception e) {
            Server.getInstance().getLogger().logException(e);
        }

        Item item;
        if (id != null) {
            item = Item.get(id, damage, cnt, nbt);
        } else {
            item = Item.fromString(stringId);
            item.setDamage(damage);
            item.setCount(cnt);
            item.setCompoundTag(nbt);
        }

        if (canDestroy.length > 0 || canPlaceOn.length > 0) {
            CompoundTag namedTag = item.getNamedTag();
            if (namedTag == null) {
                namedTag = new CompoundTag();
            }

            if (canDestroy.length > 0) {
                ListTag<StringTag> listTag = new ListTag<>("CanDestroy");
                for (String blockName : canDestroy) {
                    listTag.add(new StringTag("", blockName));
                }
                namedTag.put("CanDestroy", listTag);
            }

            if (canPlaceOn.length > 0) {
                ListTag<StringTag> listTag = new ListTag<>("CanPlaceOn");
                for (String blockName : canPlaceOn) {
                    listTag.add(new StringTag("", blockName));
                }
                namedTag.put("CanPlaceOn", listTag);
            }

            item.setNamedTag(namedTag);
        }

        if (item.getId() == ItemID.SHIELD && protocolId >= ProtocolInfo.v1_10_0) {
            this.getVarLong();
        }

        return item;
    }

    private Item getSlotNew(GameVersion gameVersion) {
        return this.getSlotNew(gameVersion, false);
    }

    /**
     * v2168 物品实例描述符解码，对应 {@code BedrockCodecHelper_v2168.readItemStackRequestNetworkItemInstanceDescriptor}：
     * VarUInt 描述符类型 + 重复类型字节 + (非 INVALID 时) 标识符字符串 + VarInt aux + LShort count
     * + VarUInt blockRuntimeId + VarUInt userData 长度 + userData。
     * <p>
     * v2168 item instance descriptor decode mirroring
     * {@code BedrockCodecHelper_v2168.readItemStackRequestNetworkItemInstanceDescriptor}.
     */
    private Item readItemInstanceDescriptorV2168() {
        int descriptorType = (int) this.getUnsignedVarInt();
        this.getByte(); // 重复类型字节，丢弃 / duplicate type byte, discarded

        String identifier = null;
        int damage = 0;
        if (descriptorType != 0) { // 非 INVALID / non-INVALID
            identifier = this.getString();
            damage = this.getVarInt();
        }

        int count = this.getLShort();
        this.getUnsignedVarInt(); // blockRuntimeId, 丢弃 / discarded

        byte[] userData = this.getByteArray();

        if (identifier == null) {
            return Item.get(Item.AIR, 0, 0);
        }
        Item item = Item.fromString(identifier);
        if (item == null) {
            return Item.get(Item.AIR, 0, 0);
        }
        item.setDamage(damage);
        item.setCount(count);

        if (userData.length > 0) {
            ByteBuf buf = Unpooled.wrappedBuffer(userData);
            try (LittleEndianByteBufInputStream stream = new LittleEndianByteBufInputStream(buf)) {
                int nbtSize = stream.readShort();
                CompoundTag compoundTag = null;
                if (nbtSize > 0) {
                    compoundTag = NBTIO.readSafely(stream, ByteOrder.LITTLE_ENDIAN);
                } else if (nbtSize == -1) {
                    int tagCount = stream.readUnsignedByte();
                    if (tagCount != 1) throw new IllegalArgumentException("Expected 1 tag but got " + tagCount);
                    compoundTag = NBTIO.readSafely(stream, ByteOrder.LITTLE_ENDIAN);
                }
                if (compoundTag != null && !compoundTag.getAllTags().isEmpty()) {
                    item.setCompoundTag(NBTIO.write(compoundTag, ByteOrder.LITTLE_ENDIAN));
                }
                // canPlaceOn/canDestroy/blockingTicks 剩余字节随切片丢弃 / remaining bytes discarded with the slice
            } catch (IOException e) {
                throw new IllegalStateException("Unable to read item user data", e);
            } finally {
                buf.release();
            }
        }
        return item;
    }

    private Item getSlotNew(GameVersion gameVersion, boolean instanceItem) {
        int protocolId = gameVersion.getProtocol();
        if (protocolId >= ProtocolInfo.v1_26_40) {
            return this.getNetworkItemStackDescriptor(gameVersion, instanceItem);
        }
        int runtimeId = this.getVarInt();
        if (runtimeId == 0) {
            return Item.get(Item.AIR, 0, 0);
        }

        int cnt = this.getLShort();
        int damage = (int) this.getUnsignedVarInt();

        RuntimeItemMapping mapping = RuntimeItems.getMapping(gameVersion);

        Integer id = null;
        String stringId = null;
        try {
            stringId = getRegisteredStringItemIdentifier(mapping, runtimeId);
            if (stringId == null) {
                LegacyEntry legacyEntry = mapping.fromRuntime(runtimeId);
                id = legacyEntry.getLegacyId();
                if (legacyEntry.isHasDamage()) {
                    damage = legacyEntry.getDamage();
                }
            }
        } catch (IllegalArgumentException e) {

        }

        if (id == null || !Utils.hasItemOrBlock(id)) {
            if (stringId == null) {
                stringId = mapping.getNamespacedIdByNetworkId(runtimeId);
            }
            if (stringId == null) {
                throw new IllegalArgumentException("Unknown item: runtimeID=" + runtimeId + " protocol=" + protocolId);
            }
            id = null;
        }

        int stackNetId = 0;
        if (!instanceItem && this.getBoolean()) { // hasStackNetId
            stackNetId = this.getVarInt();
        }

        int blockRuntimeId = this.getVarInt();// blockRuntimeId
        damage = mushroomBlockDamage(gameVersion, id, damage, blockRuntimeId);
        //TODO 在1.21.30会得到错误数据
        if (protocolId < ProtocolInfo.v1_19_0_31) {
            if (id != null && id < 256 && id != 166) { // ItemBlock
                int fullId = GlobalBlockPalette.getLegacyFullId(gameVersion, blockRuntimeId);
                if (fullId != -1) {
                    damage = fullId & Block.DATA_MASK;
                }
            }
        }

        byte[] bytes = this.getByteArray();
        ByteBuf buf = Unpooled.wrappedBuffer(bytes);

        byte[] nbt = new byte[0];
        String[] canPlace;
        String[] canBreak;

        try (LittleEndianByteBufInputStream stream = new LittleEndianByteBufInputStream(buf)) {
            int nbtSize = stream.readShort();

            CompoundTag compoundTag = null;
            if (nbtSize > 0) {
                compoundTag = NBTIO.readSafely(stream, ByteOrder.LITTLE_ENDIAN);
            } else if (nbtSize == -1) {
                int tagCount = stream.readUnsignedByte();
                if (tagCount != 1) throw new IllegalArgumentException("Expected 1 tag but got " + tagCount);
                compoundTag = NBTIO.readSafely(stream, ByteOrder.LITTLE_ENDIAN);
            }

            if (compoundTag != null && !compoundTag.getAllTags().isEmpty()) {
                if (compoundTag.contains("Damage")) {
                    if (stringId != null || (id != null && id > 255) || protocolId >= ProtocolInfo.v1_19_0_31) {
                        damage = compoundTag.getInt("Damage");
                    }
                    compoundTag.remove("Damage");
                }
                if (compoundTag.contains("__DamageConflict__")) {
                    compoundTag.put("Damage", compoundTag.removeAndGet("__DamageConflict__"));
                }
                if (compoundTag.containsList("ench")) {
                    int enchCount = compoundTag.getList("ench", CompoundTag.class).getAll().size();
                    if (enchCount > Enchantment.getEnchantments().length * 1.5) {
                        throw new RuntimeException("Too many enchantment: " + enchCount);
                    }
                }
                if (!compoundTag.isEmpty()) {
                    nbt = NBTIO.write(compoundTag, ByteOrder.LITTLE_ENDIAN);
                }
            }

            int canPlaceCount = stream.readInt();
            if (canPlaceCount > 4096) {
                throw new RuntimeException("Too many CanPlaceOn blocks: " + canPlaceCount);
            }

            canPlace = new String[canPlaceCount];
            for (int i = 0; i < canPlace.length; i++) {
                canPlace[i] = stream.readUTF();
            }

            int canBreakCount = stream.readInt();
            if (canBreakCount > 4096) {
                throw new RuntimeException("Too many CanDestroy blocks: " + canBreakCount);
            }

            canBreak = new String[canBreakCount];
            for (int i = 0; i < canBreak.length; i++) {
                canBreak[i] = stream.readUTF();
            }

            if (isUnsupportedSpearDisplay(gameVersion, runtimeId, compoundTag)) {
                id = Item.INFO_UPDATE;
            }
            if (id != null) {
                if (id == ItemID.SHIELD) {
                    stream.readLong();
                }

                if (id == Item.INFO_UPDATE && compoundTag != null && compoundTag.contains(MV_ORIGIN_ID) && compoundTag.contains(MV_ORIGIN_META)) {
                    int originID = compoundTag.getInt(MV_ORIGIN_ID);
                    int originMeta = compoundTag.getInt(MV_ORIGIN_META);
                    Item item;
                    if (originID == ItemID.STRING_IDENTIFIED_ITEM && compoundTag.contains(MV_ORIGIN_NAMESPACE)) {
                        item = Item.fromString(compoundTag.getString(MV_ORIGIN_NAMESPACE));
                        item.setDamage(originMeta);
                        item.setCount(cnt);
                    } else {
                        item = Item.get(originID, originMeta, cnt);
                    }
                    if (compoundTag.contains(MV_ORIGIN_NBT)) {
                        item.setNamedTag(compoundTag.getCompound(MV_ORIGIN_NBT));
                    }
                    if (!instanceItem && stackNetId != 0) {
                        item.setStackNetId(stackNetId);
                    }
                    return item;
                }
            }
        } catch (IOException e) {
            throw new IllegalStateException("Unable to read item user data", e);
        } finally {
            buf.release();
        }

        Item item;
        if (id != null) {
            item = Item.get(id, damage, cnt, nbt);
        } else {
            item = Item.fromString(stringId);
            item.setDamage(damage);
            item.setCount(cnt);
            item.setCompoundTag(nbt);
        }

        if (canBreak.length > 0 || canPlace.length > 0) {
            CompoundTag namedTag = item.getNamedTag();
            if (namedTag == null) {
                namedTag = new CompoundTag();
            }

            if (canBreak.length > 0) {
                ListTag<StringTag> listTag = new ListTag<>("CanDestroy");
                for (String blockName : canBreak) {
                    listTag.add(new StringTag("", blockName));
                }
                namedTag.put("CanDestroy", listTag);
            }

            if (canPlace.length > 0) {
                ListTag<StringTag> listTag = new ListTag<>("CanPlaceOn");
                for (String blockName : canPlace) {
                    listTag.add(new StringTag("", blockName));
                }
                namedTag.put("CanPlaceOn", listTag);
            }

            item.setNamedTag(namedTag);
        }

        if (!instanceItem && stackNetId != 0) {
            item.setStackNetId(stackNetId);
        }
        return item;
    }

    @Deprecated
    public void putSlot(Item item) {
        Server.mvw("BinaryStream#putSlot(Item)");
        this.putSlot(GameVersion.getLastVersion(), item);
    }

    @Deprecated
    public void putSlot(int protocolId, Item item) {
        this.putSlot(protocolId, item, false);
    }

    @Deprecated
    public void putSlot(int protocolId, Item item, boolean crafting) {
        this.putSlot(GameVersion.byProtocol(protocolId, Server.getInstance().onlyNetEaseMode), item, crafting);
    }

    public void putSlot(GameVersion protocolId, Item item) {
        this.putSlot(protocolId, item, false);
    }

    public void putSlot(GameVersion gameVersion, Item item, boolean crafting) {
        int protocolId = gameVersion.getProtocol();
        if (protocolId >= ProtocolInfo.v1_16_220) {
            this.putSlotNew(gameVersion, item, crafting);
            return;
        }

        if (protocolId < ProtocolInfo.v1_2_0) {
            this.putSlotV113(item);
            return;
        }

        if (item == null || item.getId() == Item.AIR || (crafting && protocolId < ProtocolInfo.v1_2_13 && item.getId() < 0)) {
            this.putVarInt(0);
            return;
        }

        int runtimeId = item.getId();
        boolean isStringItem = item instanceof StringItem;

        // Multiversion: Replace unsupported items
        boolean saveOriginalID = false;
        if (protocolId < ProtocolInfo.v1_2_13 && runtimeId < 0) {
            item = degradeToInfoUpdate(gameVersion, item.clone(), false);
            // 旧版 NBT 长度超出可读范围时，不能让数据溢出到下一格。
            // An oversized legacy NBT length would desynchronize the next slot.
            if (item.getCompoundTag().length >= Short.MAX_VALUE) {
                this.putVarInt(0);
                return;
            }
            runtimeId = Item.INFO_UPDATE;
        } else if (!crafting) {
            if (runtimeId == Item.SPYGLASS || // Protocol always < v1_16_220
                    (protocolId < ProtocolInfo.v1_16_100 && (isStringItem || runtimeId >= 10000))) { //StringItem & CustomItem
                saveOriginalID = true;
                runtimeId = Item.INFO_UPDATE;
            } else if (protocolId < ProtocolInfo.v1_16_0) {
                if (runtimeId >= Item.LODESTONECOMPASS) {
                    saveOriginalID = true;
                    switch (runtimeId) {
                        case Item.NETHERITE_SWORD:
                            runtimeId = Item.DIAMOND_SWORD;
                            break;
                        case Item.NETHERITE_SHOVEL:
                            runtimeId = Item.DIAMOND_SHOVEL;
                            break;
                        case Item.NETHERITE_PICKAXE:
                            runtimeId = Item.DIAMOND_PICKAXE;
                            break;
                        case Item.NETHERITE_AXE:
                            runtimeId = Item.DIAMOND_AXE;
                            break;
                        case Item.NETHERITE_HOE:
                            runtimeId = Item.DIAMOND_HOE;
                            break;
                        case Item.NETHERITE_HELMET:
                            runtimeId = Item.DIAMOND_HELMET;
                            break;
                        case Item.NETHERITE_CHESTPLATE:
                            runtimeId = Item.DIAMOND_CHESTPLATE;
                            break;
                        case Item.NETHERITE_LEGGINGS:
                            runtimeId = Item.DIAMOND_LEGGINGS;
                            break;
                        case Item.NETHERITE_BOOTS:
                            runtimeId = Item.DIAMOND_BOOTS;
                            break;
                        default:
                            runtimeId = Item.INFO_UPDATE;
                            break;
                    }
                } else {
                    if (protocolId < ProtocolInfo.v1_14_0) {
                        if (runtimeId == Item.HONEYCOMB || runtimeId == Item.HONEY_BOTTLE) {
                            saveOriginalID = true;
                            runtimeId = Item.INFO_UPDATE;
                        } else if (protocolId < ProtocolInfo.v1_13_0) {
                            if (runtimeId == Item.SUSPICIOUS_STEW) {
                                saveOriginalID = true;
                                runtimeId = Item.INFO_UPDATE;
                            }
                        }
                    }
                }
            }
            // 旧协议直接以 legacy 数字 id 发包，不支持的物品必须降级为占位物，否则老客户端会崩。
            // Legacy protocols send raw numeric ids; unsupported items must degrade or old clients crash.
            if (protocolId < ProtocolInfo.v1_16_100 && !saveOriginalID && !item.isSupportedOn(gameVersion)) {
                saveOriginalID = true;
                runtimeId = Item.INFO_UPDATE;
            }
        }

        if (protocolId == ProtocolInfo.v1_10_0 && (runtimeId == Item.CAMPFIRE || runtimeId == CAMPFIRE_BLOCK_ITEM)) {
            // 客户端只认识 -209，区分服务端已有的方块物品和普通营火以便校验背包事务。
            // Both stacks use -209 on the wire, but inventory transactions compare their original IDs.
            runtimeId = CAMPFIRE_BLOCK_ITEM;
            if (!crafting) {
                item = markCampfire(item);
            }
        }

        int damage = item.hasMeta() ? item.getDamage() : -1;
        if (protocolId >= ProtocolInfo.v1_16_100) {
            RuntimeItemMapping mapping = RuntimeItems.getMapping(gameVersion);
            RuntimeEntry runtimeEntry;
            if (runtimeId == Item.INFO_UPDATE) { // Fix unknown item mapping errors with 1.16.100+ item replacements
                runtimeEntry = mapping.toRuntime(Item.INFO_UPDATE, item.getDamage());
            } else {
                try {
                    runtimeEntry = mapping.toRuntime(item.getId(), item.getDamage());
                } catch (IllegalArgumentException e) {
                    runtimeEntry = mapping.toRuntime(Item.INFO_UPDATE, item.getDamage());
                    saveOriginalID = true;
                    Server.getInstance().getLogger().debug("Unknown Item", e);
                }
            }
            runtimeId = runtimeEntry.getRuntimeId();
            damage = runtimeEntry.isHasDamage() ? 0 : item.getDamage();
        }

        this.putVarInt(runtimeId);

        int auxValue;
        boolean isDurable = item instanceof ItemDurable;

        if (protocolId >= ProtocolInfo.v1_12_0) {
            auxValue = item.getCount();
            if (!isDurable) {
                int meta;
                if (protocolId < ProtocolInfo.v1_16_100) {
                    meta = item.hasMeta() ? item.getDamage() : -1;
                } else {
                    meta = damage;
                }
                auxValue |= ((meta & 0x7fff) << 8);
            }
        } else {
            auxValue = (((item.hasMeta() ? item.getDamage() : -1) & 0x7fff) << 8) | item.getCount();
        }

        this.putVarInt(auxValue);

        // Hack: fix recipe list not displaying some items
        if (crafting) {
            this.putLShort(0);
            this.putVarInt(0);
            this.putVarInt(0);
            if (item.getId() == ItemID.SHIELD && protocolId >= ProtocolInfo.v1_10_0) {
                this.putVarLong(0);
            }
            return;
        }

        if ((isDurable && protocolId >= ProtocolInfo.v1_12_0)
                || saveOriginalID
                || item.hasCompoundTag()) {
            if (protocolId < ProtocolInfo.v1_12_0) {
                if (saveOriginalID) {
                    item = item.clone();
                    try {
                        CompoundTag compoundTag = item.getNamedTag();
                        if (compoundTag != null) {
                            item.setNamedTag(new CompoundTag().putCompound(MV_ORIGIN_NBT, compoundTag));
                        }
                        item.setCustomName(item.getName());
                        item.setNamedTag(item.getNamedTag().putInt(MV_ORIGIN_ID, item.getId()).putInt(MV_ORIGIN_META, item.getDamage()));
                        if (isStringItem) {
                            item.setNamedTag(item.getNamedTag().putString(MV_ORIGIN_NAMESPACE, item.getNamespaceId(protocolId)));
                        }
                    } catch (Exception e) {
                        throw new RuntimeException(e);
                    }
                }
                byte[] nbt = item.getCompoundTag();
                this.putLShort(nbt.length);
                this.put(nbt);
            } else {
                try {
                    // Hack for tool damage
                    byte[] nbt = item.getCompoundTag();
                    CompoundTag tag;
                    if (nbt == null || nbt.length == 0) {
                        tag = new CompoundTag();
                    } else {
                        tag = NBTIO.read(nbt, ByteOrder.LITTLE_ENDIAN, false);
                    }
                    if (tag.contains("Damage")) {
                        tag.put("__DamageConflict__", tag.removeAndGet("Damage"));
                    }
                    if (isDurable) {
                        tag.putInt("Damage", item.getDamage());
                    }

                    if (saveOriginalID) {
                        item = item.clone();
                        try {
                            item.setNamedTag(new CompoundTag().putCompound(MV_ORIGIN_NBT, tag));
                            item.setCustomName(item.getName());
                            item.setNamedTag(item.getNamedTag().putInt(MV_ORIGIN_ID, item.getId()).putInt(MV_ORIGIN_META, item.getDamage()));
                            if (isStringItem) {
                                item.setNamedTag(item.getNamedTag().putString(MV_ORIGIN_NAMESPACE, item.getNamespaceId(protocolId)));
                            }
                            tag = item.getNamedTag();
                        } catch (Exception e) {
                            throw new RuntimeException(e);
                        }
                    }

                    this.putLShort(0xffff);
                    this.putByte((byte) 1);
                    this.put(NBTIO.write(tag, ByteOrder.LITTLE_ENDIAN, true));
                } catch (IOException e) {
                    throw new RuntimeException(e);
                }
            }
        } else {
            this.putLShort(0);
        }
        List<String> canPlaceOn = extractStringList(item, "CanPlaceOn");
        List<String> canDestroy = extractStringList(item, "CanDestroy");
        this.putVarInt(canPlaceOn.size());
        for (String block : canPlaceOn) {
            this.putString(block);
        }
        this.putVarInt(canDestroy.size());
        for (String block : canDestroy) {
            this.putString(block);
        }

        if (item.getId() == ItemID.SHIELD && protocolId >= ProtocolInfo.v1_10_0) {
            this.putVarLong(0); //"blocking tick" (ffs mojang)
        }
    }

    private void putSlotV113(Item item) {
        if (item == null || item.getId() <= Item.AIR || !item.isSupportedOn(GameVersion.V1_1_0)) {
            this.putVarInt(0);
            return;
        }

        this.putVarInt(item.getId());
        int auxValue = (((item.hasMeta() ? item.getDamage() : -1) & 0x7fff) << 8) | item.getCount();
        this.putVarInt(auxValue);
        byte[] nbt = item.getCompoundTag();
        if (item instanceof ItemMap map) {
            CompoundTag converted = ItemMap.withStringMapUuid(map.getNamedTag());
            if (converted != null) {
                try {
                    nbt = NBTIO.write(converted, ByteOrder.LITTLE_ENDIAN);
                } catch (IOException e) {
                    throw new RuntimeException(e);
                }
            }
        }
        this.putLShort(nbt.length);
        this.put(nbt);
        this.putVarInt(0); //CanPlaceOn entry count
        this.putVarInt(0); //CanDestroy entry count
    }

    private void putSlotNew(GameVersion gameVersion, Item item, boolean instanceItem) {
        if (gameVersion.getProtocol() >= ProtocolInfo.v1_26_40) {
            this.putNetworkItemStackDescriptor(gameVersion, item, instanceItem);
            return;
        }
        if (item == null || item.getId() == Item.AIR) {
            this.putByte((byte) 0);
            return;
        }

        RuntimeItemMapping mapping = RuntimeItems.getMapping(gameVersion);
        boolean isErrorItem = false;
        boolean isStringItem = item instanceof StringItem;
        try {
            if (isStringItem && mapping.getNetworkIdByNamespaceId(item.getNamespaceId()).isEmpty()) {
                throw new IllegalArgumentException("Unknown StringItem : NamespaceId=" + item.getNamespaceId() + " protocol=" + gameVersion);
            } else {
                mapping.toRuntime(item.getId(), item.getDamage());
            }
        } catch (Exception e) {
            Server.getInstance().getLogger().debug("Unknown Item", e);
            isErrorItem = true;
        }

        if (!item.isSupportedOn(gameVersion) || isErrorItem) {
            item = degradeToInfoUpdate(gameVersion, item, isStringItem);
            if (item.getId() != Item.INFO_UPDATE) {
                isStringItem = item instanceof StringItem;
                isErrorItem = false;
            }
        }

        int id = item.getId();
        int meta = item.getDamage();
        boolean isBlock = item instanceof ItemBlock;
        boolean isDurable = item instanceof ItemDurable;

        int runtimeId;
        int damage = 0;
        if (isStringItem && !isErrorItem) {
            runtimeId = mapping.getNetworkId(item);
            damage = item.getDamage();
        } else {
            RuntimeEntry runtimeEntry = mapping.toRuntime(id, meta);
            runtimeId = runtimeEntry.getRuntimeId();
            damage = isBlock || isDurable || runtimeEntry.isHasDamage() ? 0 : meta;
        }

        this.putVarInt(runtimeId);
        this.putLShort(item.getCount());
        this.putUnsignedVarInt(damage);

        if (!instanceItem) {
            this.putBoolean(item.isUsingStackNetId());
            if (item.isUsingStackNetId()) {
                this.putVarInt(item.getStackNetId());
            }
        }

        this.putVarInt(getBlockRuntimeId(gameVersion, item));

        // Invocation-owned pooled scratch; only its bytes are copied into the packet.
        ByteBuf userDataBuf = this.newUserDataScratch();
        try (LittleEndianByteBufOutputStream stream = new LittleEndianByteBufOutputStream(userDataBuf)) {
            if (!instanceItem && isDurable) {
                byte[] nbt = item.getCompoundTag();
                CompoundTag tag;
                if (nbt == null || nbt.length == 0) {
                    tag = new CompoundTag();
                } else {
                    tag = NBTIO.read(nbt, ByteOrder.LITTLE_ENDIAN);
                }
                if (tag.contains("Damage")) {
                    tag.put("__DamageConflict__", tag.removeAndGet("Damage"));
                }
                tag.putInt("Damage", meta);
                stream.writeShort(-1);
                stream.writeByte(1); // Hardcoded in current version
                stream.write(NBTIO.write(tag, ByteOrder.LITTLE_ENDIAN));
            } else if (item.hasCompoundTag()) {
                stream.writeShort(-1);
                stream.writeByte(1); // Hardcoded in current version
                stream.write(item.getCompoundTag());
            } else {
                userDataBuf.writeShortLE(0);
            }

            List<String> canPlaceOn = extractStringList(item, "CanPlaceOn");
            stream.writeInt(canPlaceOn.size());
            for (String string : canPlaceOn) {
                stream.writeUTF(string);
            }

            List<String> canDestroy = extractStringList(item, "CanDestroy");
            stream.writeInt(canDestroy.size());
            for (String string : canDestroy) {
                stream.writeUTF(string);
            }

            if (id == ItemID.SHIELD) {
                stream.writeLong(0);
            }

            byte[] bytes = Utils.convertByteBuf2Array(userDataBuf);
            putByteArray(bytes);
        } catch (IOException e) {
            throw new IllegalStateException("Unable to write item user data", e);
        } finally {
            userDataBuf.release();
        }
    }

    /**
     * 物品 user data 的每次调用暂存缓冲；池化复用，子类/测试可覆写观察。
     * <p>Per-call scratch buffer for item user data; pooled and overridable so tests can observe it.
     */
    ByteBuf newUserDataScratch() {
        return PooledByteBufAllocator.DEFAULT.heapBuffer(64);
    }

    /**
     * 把当前协议无法解析的物品降级为 INFO_UPDATE 占位物品，原始 id/meta/NBT 保存在
     * MV_ORIGIN_* 标签里供解码端还原（见 getSlotNew / getNetworkItemStackDescriptor）。
     * putSlotNew 与 putNetworkItemStackDescriptor 共用，保证两条序列化路径行为一致。
     */
    private static String unsupportedSpearDisplayNamespace(GameVersion gameVersion, String namespace) {
        if (gameVersion.getProtocol() < ProtocolInfo.v1_20_0
                || gameVersion.getProtocol() >= ProtocolInfo.v1_21_130_28) {
            return null;
        }
        return switch (namespace) {
            case "minecraft:wooden_spear" -> "minecraft:wooden_sword";
            case "minecraft:stone_spear" -> "minecraft:stone_sword";
            case "minecraft:copper_spear" -> gameVersion.getProtocol() >= ProtocolInfo.v1_21_100
                    ? "minecraft:copper_sword" : "minecraft:iron_sword";
            case "minecraft:iron_spear" -> "minecraft:iron_sword";
            case "minecraft:golden_spear" -> "minecraft:golden_sword";
            case "minecraft:diamond_spear" -> "minecraft:diamond_sword";
            case "minecraft:netherite_spear" -> "minecraft:netherite_sword";
            default -> null;
        };
    }

    private static boolean isUnsupportedSpearDisplay(GameVersion gameVersion, int runtimeId, CompoundTag tag) {
        if (tag == null || !tag.containsInt(MV_ORIGIN_ID) || !tag.containsInt(MV_ORIGIN_META)
                || tag.getInt(MV_ORIGIN_ID) != ItemID.STRING_IDENTIFIED_ITEM
                || !tag.containsString(MV_ORIGIN_NAMESPACE)
                || (tag.contains(MV_ORIGIN_NBT) && !tag.containsCompound(MV_ORIGIN_NBT))) {
            return false;
        }
        String namespace = tag.getString(MV_ORIGIN_NAMESPACE);
        String expected = unsupportedSpearDisplayNamespace(gameVersion, namespace);
        if (expected == null || !expected.equals(RuntimeItems.getMapping(gameVersion).getNamespacedIdByNetworkId(runtimeId))) {
            return false;
        }
        Item origin = Item.fromString(namespace);
        return origin instanceof ItemSpear && !origin.isSupportedOn(gameVersion);
    }

    private static Item degradeToInfoUpdate(GameVersion gameVersion, Item originItem, boolean isStringItem) {
        String fallback = originItem instanceof ItemSpear ? unsupportedSpearDisplayNamespace(gameVersion, originItem.getNamespaceId()) : null;
        Item item = fallback == null ? Item.get(Item.INFO_UPDATE, 0, originItem.getCount()) : Item.fromString(fallback);
        item.setCount(originItem.getCount());
        if (fallback != null) {
            item.setDamage(originItem.getDamage());
        }
        CompoundTag compoundTag = originItem.getNamedTag();
        if (compoundTag != null) {
            item.setNamedTag(new CompoundTag().putCompound(MV_ORIGIN_NBT, compoundTag));
        }
        item.setCustomName(originItem.getName());
        item.setNamedTag(item.getNamedTag().putInt(MV_ORIGIN_ID, originItem.getId()).putInt(MV_ORIGIN_META, originItem.getDamage()));
        if (isStringItem) {
            item.setNamedTag(item.getNamedTag().putString(MV_ORIGIN_NAMESPACE, originItem.getNamespaceId(gameVersion)));
        }
        return item;
    }

    public void putNetworkItemStackDescriptor(GameVersion gameVersion, Item item) {
        this.putNetworkItemStackDescriptor(gameVersion, item, false);
    }

    public void putNetworkItemStackDescriptor(GameVersion gameVersion, Item item, boolean instanceItem) {
        int protocolId = gameVersion.getProtocol();
        if (protocolId < ProtocolInfo.v1_26_20_26) {
            this.putSlot(gameVersion, item, instanceItem);
            return;
        }

        if (item == null) {
            item = Item.get(Item.AIR);
        }

        boolean isStringItem = item instanceof StringItem;
        boolean isErrorItem = false;
        if (item.getId() != Item.AIR) {
            // 与 putSlotNew 保持一致：无法在当前协议映射表中解析的物品必须降级为
            // INFO_UPDATE 占位物品，而不是让异常炸掉整个 InventoryContentPacket——
            // 后者会让玩家背包从此无法同步（每次右键方块都会触发 needSendInventory 重发）。
            try {
                RuntimeItemMapping mapping = RuntimeItems.getMapping(gameVersion);
                if (isStringItem && mapping.getNetworkIdByNamespaceId(item.getNamespaceId()).isEmpty()) {
                    throw new IllegalArgumentException("Unknown StringItem : NamespaceId=" + item.getNamespaceId() + " protocol=" + gameVersion);
                } else {
                    mapping.toRuntime(item.getId(), item.getDamage());
                }
            } catch (Exception e) {
                Server.getInstance().getLogger().debug("Unknown Item", e);
                isErrorItem = true;
            }
        }

        if (item.getId() != Item.AIR && (!item.isSupportedOn(gameVersion) || isErrorItem)) {
            item = degradeToInfoUpdate(gameVersion, item, isStringItem);
            if (item.getId() != Item.INFO_UPDATE) {
                isStringItem = item instanceof StringItem;
                isErrorItem = false;
            }
        }

        int id = item.getId();
        int meta = item.getDamage();
        boolean isBlock = item instanceof ItemBlock;
        boolean isDurable = item instanceof ItemDurable;

        RuntimeEntry runtimeEntry = null;
        int runtimeId = 0;
        int damage = 0;
        if (id != Item.AIR) {
            RuntimeItemMapping mapping = RuntimeItems.getMapping(gameVersion);
            if (isStringItem && !isErrorItem) {
                runtimeId = mapping.getNetworkId(item);
                damage = item.getDamage();
            } else {
                runtimeEntry = mapping.toRuntime(id, meta);
                runtimeId = runtimeEntry.getRuntimeId();
                damage = isBlock || isDurable || runtimeEntry.isHasDamage() ? 0 : meta;
            }
        }

        if (instanceItem) {
            this.putVarInt(runtimeId);
        } else {
            this.putLShort(runtimeId);
        }
        this.putLShort(item.getCount());
        this.putUnsignedVarInt(damage);

        if (!instanceItem) {
            boolean hasNetId = item.isUsingStackNetId();
            this.putBoolean(hasNetId);
            if (hasNetId) {
                if (protocolId < ProtocolInfo.v1_26_40) {
                    this.putUnsignedVarInt(0);
                }
                this.putVarInt(item.getStackNetId());
            }
        }

        if (instanceItem) {
            this.putVarInt(getBlockRuntimeId(gameVersion, item));
        } else {
            this.putUnsignedVarInt(getBlockRuntimeId(gameVersion, item));
        }

        if (id == Item.AIR) {
            this.putUnsignedVarInt(0);
            return;
        }

        // Keep the same little-endian writer without per-item native allocations.
        ByteBuf userDataBuf = this.newUserDataScratch();
        try (LittleEndianByteBufOutputStream stream = new LittleEndianByteBufOutputStream(userDataBuf)) {
            if (!instanceItem && isDurable && (runtimeEntry == null || !runtimeEntry.isHasDamage())) {
                byte[] nbt = item.getCompoundTag();
                CompoundTag tag;
                if (nbt == null || nbt.length == 0) {
                    tag = new CompoundTag();
                } else {
                    tag = NBTIO.read(nbt, ByteOrder.LITTLE_ENDIAN);
                }
                if (tag.contains("Damage")) {
                    tag.put("__DamageConflict__", tag.removeAndGet("Damage"));
                }
                tag.putInt("Damage", meta);
                stream.writeShort(-1);
                stream.writeByte(1);
                stream.write(NBTIO.write(tag, ByteOrder.LITTLE_ENDIAN));
            } else if (item.hasCompoundTag()) {
                stream.writeShort(-1);
                stream.writeByte(1);
                stream.write(item.getCompoundTag());
            } else {
                userDataBuf.writeShortLE(0);
            }

            List<String> canPlaceOn = extractStringList(item, "CanPlaceOn");
            stream.writeInt(canPlaceOn.size());
            for (String string : canPlaceOn) {
                stream.writeUTF(string);
            }

            List<String> canDestroy = extractStringList(item, "CanDestroy");
            stream.writeInt(canDestroy.size());
            for (String string : canDestroy) {
                stream.writeUTF(string);
            }

            if (id == ItemID.SHIELD) {
                stream.writeLong(0);
            }

            byte[] bytes = Utils.convertByteBuf2Array(userDataBuf);
            putByteArray(bytes);
        } catch (IOException e) {
            throw new IllegalStateException("Unable to write item user data", e);
        } finally {
            userDataBuf.release();
        }
    }

    // Mushroom variants share one item runtime ID; their state lives in the block palette ID.
    // Keep this narrow: other item families have different metadata canonicalization rules.
    private static int mushroomBlockDamage(GameVersion version, Integer id, int damage, int blockRuntimeId) {
        if (version.getProtocol() < ProtocolInfo.v1_19_0_31 || id == null
                || (id != Block.BROWN_MUSHROOM_BLOCK && id != Block.RED_MUSHROOM_BLOCK)) {
            return damage;
        }
        int fullId = GlobalBlockPalette.shouldUseHashedBlockNetworkIds(version)
                ? GlobalBlockPalette.getLegacyFullIdFromHashId(version, blockRuntimeId)
                : GlobalBlockPalette.getLegacyFullId(version, blockRuntimeId);
        // A client's unrelated/unknown palette entry must not graft metadata onto this item.
        return fullId != -1 && (fullId >> Block.DATA_BITS) == id
                ? fullId & Block.DATA_MASK : damage;
    }

    public Item getNetworkItemStackDescriptor(GameVersion gameVersion) {
        return this.getNetworkItemStackDescriptor(gameVersion, false);
    }

    public Item getNetworkItemStackDescriptor(GameVersion gameVersion, boolean instanceItem) {
        int protocolId = gameVersion.getProtocol();
        if (protocolId < ProtocolInfo.v1_26_20_26) {
            return this.getSlot(gameVersion);
        }

        Integer id = null;
        String stringId = null;
        int runtimeId;
        if (instanceItem) {
            runtimeId = this.getVarInt();
        } else {
            runtimeId = (short) this.getLShort();
        }
        int count = this.getLShort();
        int damage = (int) this.getUnsignedVarInt();
        int stackNetId = 0;

        RuntimeItemMapping mapping = RuntimeItems.getMapping(gameVersion);
        LegacyEntry legacyEntry = null;

        if (runtimeId != 0) {
            try {
                stringId = getRegisteredStringItemIdentifier(mapping, runtimeId);
                if (stringId == null) {
                    legacyEntry = mapping.fromRuntime(runtimeId);
                    id = legacyEntry.getLegacyId();
                    if (legacyEntry.isHasDamage()) {
                        damage = legacyEntry.getDamage();
                    }
                }
            } catch (IllegalArgumentException e) {
                // Custom items are not in runtime2Legacy map
            }

            if (id == null || !Utils.hasItemOrBlock(id)) {
                if (stringId == null) {
                    stringId = mapping.getNamespacedIdByNetworkId(runtimeId);
                }
                if (stringId == null) {
                    throw new IllegalArgumentException("Unknown item: runtimeID=" + runtimeId + " protocol=" + gameVersion.getProtocol());
                }
                id = null;
            }
        } else {
            id = 0;
        }

        if (!instanceItem && this.getBoolean()) {
            // v2168: 移除 NetId variant VarUInt（仅保留 boolean + 可选 VarInt netId）
            // v2168: NetId variant VarUInt removed (only boolean + optional VarInt netId)
            if (protocolId < ProtocolInfo.v1_26_40) {
                this.getUnsignedVarInt();
            }
            int netId = this.getVarInt();
            if (!instanceItem) {
                stackNetId = netId;
            }
        }

        int blockRuntimeId;
        if (instanceItem) {
            blockRuntimeId = this.getVarInt();
        } else {
            blockRuntimeId = (int) this.getUnsignedVarInt();
        }

        damage = mushroomBlockDamage(gameVersion, id, damage, blockRuntimeId);

        byte[] nbt = new byte[0];
        String[] canPlace = null;
        String[] canBreak = null;

        byte[] bytes = this.getByteArray();

        if (bytes.length != 0) {
            ByteBuf buf = Unpooled.wrappedBuffer(bytes);

            try (LittleEndianByteBufInputStream stream = new LittleEndianByteBufInputStream(buf)) {
                int nbtSize = stream.readShort();

                CompoundTag compoundTag = null;
                if (nbtSize > 0) {
                    compoundTag = NBTIO.readSafely(stream, ByteOrder.LITTLE_ENDIAN);
                } else if (nbtSize == -1) {
                    int tagCount = stream.readUnsignedByte();
                    if (tagCount != 1) throw new IllegalArgumentException("Expected 1 tag but got " + tagCount);
                    compoundTag = NBTIO.readSafely(stream, ByteOrder.LITTLE_ENDIAN);
                }

                if (compoundTag != null && !compoundTag.getAllTags().isEmpty()) {
                    if (compoundTag.contains("Damage")) {
                        if (stringId != null || (legacyEntry != null && !legacyEntry.isHasDamage()) || (id != null && id > 255) || protocolId >= ProtocolInfo.v1_19_0_31) {
                            damage = compoundTag.getInt("Damage");
                        }
                        compoundTag.remove("Damage");
                    }
                    if (compoundTag.contains("__DamageConflict__")) {
                        compoundTag.put("Damage", compoundTag.removeAndGet("__DamageConflict__"));
                    }
                    if (!compoundTag.isEmpty()) {
                        nbt = NBTIO.write(compoundTag, ByteOrder.LITTLE_ENDIAN);
                    }
                }

                int canPlaceCount = stream.readInt();
                if (canPlaceCount < 0 || canPlaceCount > 4096) {
                    throw new RuntimeException("Too many CanPlaceOn blocks: " + canPlaceCount);
                }

                canPlace = new String[canPlaceCount];
                for (int i = 0; i < canPlace.length; i++) {
                    canPlace[i] = stream.readUTF();
                }

                int canBreakCount = stream.readInt();
                if (canBreakCount < 0 || canBreakCount > 4096) {
                    throw new RuntimeException("Too many CanDestroy blocks: " + canBreakCount);
                }

                canBreak = new String[canBreakCount];
                for (int i = 0; i < canBreak.length; i++) {
                    canBreak[i] = stream.readUTF();
                }

                if (id != null && id == ItemID.SHIELD) {
                    stream.readLong();
                }

                if (compoundTag != null && compoundTag.contains(MV_ORIGIN_ID) && compoundTag.contains(MV_ORIGIN_META)) {
                    Item mvItem;
                    if (compoundTag.getInt(MV_ORIGIN_ID) == ItemID.STRING_IDENTIFIED_ITEM && compoundTag.contains(MV_ORIGIN_NAMESPACE)) {
                        // 与 getSlotNew 的还原逻辑配对：降级前是 StringItem（含自定义物品），
                        // 必须按命名空间还原，否则会变成裸的 STRING_IDENTIFIED_ITEM(255)
                        mvItem = Item.fromString(compoundTag.getString(MV_ORIGIN_NAMESPACE));
                        mvItem.setDamage(compoundTag.getInt(MV_ORIGIN_META));
                        mvItem.setCount(count);
                    } else {
                        mvItem = Item.get(compoundTag.getInt(MV_ORIGIN_ID), compoundTag.getInt(MV_ORIGIN_META), count);
                    }
                    if (compoundTag.contains(MV_ORIGIN_NBT)) {
                        mvItem.setNamedTag(compoundTag.getCompound(MV_ORIGIN_NBT));
                    }
                    if (stackNetId > 0) {
                        mvItem.setStackNetId(stackNetId);
                    }
                    return mvItem;
                }
            } catch (IOException e) {
                throw new IllegalStateException("Unable to read item user data", e);
            } finally {
                buf.release();
            }
        }

        Item item;
        if (stringId != null) {
            item = Item.fromString(stringId);
            item.setDamage(damage);
            item.setCount(count);
            item.setCompoundTag(nbt);
        } else {
            item = Item.get(id != null ? id : 0, damage, count, nbt);
        }

        if ((canBreak != null && canBreak.length > 0) || (canPlace != null && canPlace.length > 0)) {
            CompoundTag namedTag = item.getNamedTag();
            if (namedTag == null) {
                namedTag = new CompoundTag();
            }

            if (canBreak != null && canBreak.length > 0) {
                ListTag<StringTag> listTag = new ListTag<>("CanDestroy");
                for (String blockName : canBreak) {
                    listTag.add(new StringTag("", blockName));
                }
                namedTag.putList(listTag);
            }

            if (canPlace != null && canPlace.length > 0) {
                ListTag<StringTag> listTag = new ListTag<>("CanPlaceOn");
                for (String blockName : canPlace) {
                    listTag.add(new StringTag("", blockName));
                }
                namedTag.putList(listTag);
            }

            item.setNamedTag(namedTag);
        }

        if (stackNetId > 0) {
            item.setStackNetId(stackNetId);
        }

        return item;
    }

    @Deprecated
    public Item getRecipeIngredient(int protocolId) {
        return this.getRecipeIngredient(GameVersion.byProtocol(protocolId, false));
    }

    public Item getRecipeIngredient(GameVersion gameVersion) {
        int protocolId = gameVersion.getProtocol();
        int runtimeId = this.getVarInt();
        if (runtimeId == 0) {
            return Item.get(0, 0, 0);
        }

        int damage = this.getVarInt();
        if (damage == 0x7fff) {
            damage = -1;
        }

        int id;
        if (protocolId < ProtocolInfo.v1_16_100) {
            id = runtimeId;
        } else {
            RuntimeItemMapping mapping = RuntimeItems.getMapping(gameVersion);
            String stringId = getRegisteredStringItemIdentifier(mapping, runtimeId);
            if (stringId != null) {
                int count = this.getVarInt();
                Item item = Item.fromString(stringId);
                item.setDamage(damage);
                item.setCount(count);
                return item;
            } else {
                LegacyEntry legacyEntry = mapping.fromRuntime(runtimeId);
                id = legacyEntry.getLegacyId();
                if (legacyEntry.isHasDamage()) {
                    damage = legacyEntry.getDamage();
                }
            }
        }

        int count = this.getVarInt();
        return Item.get(id, damage, count);
    }

    @Deprecated
    public void putRecipeIngredient(int protocolId, Item item) {
        this.putRecipeIngredient(GameVersion.byProtocol(protocolId, Server.getInstance().onlyNetEaseMode), item);
    }

    public void putRecipeIngredient(GameVersion gameVersion, Item item) {
        int protocolId = gameVersion.getProtocol();
        if (item == null || item.getId() == 0) {
            if (protocolId >= ProtocolInfo.v1_26_40) {
                // v2168 ingredient: VarUInt(type ordinal) + VarInt(aux=0) + VarInt(count)
                this.putUnsignedVarInt(0); // ItemDescriptorType.INVALID ordinal
                this.putVarInt(0);
                this.putVarInt(item == null ? 0 : item.getCount());
            } else if (protocolId >= ProtocolInfo.v1_19_30_23) {
                this.putByte((byte) 0); //ItemDescriptorType.INVALID
                this.putVarInt(item == null ? 0 : item.getCount());
            } else {
                this.putVarInt(0);
            }
            return;
        }

        int runtimeId = item.getId();
        int damage = item.hasMeta() ? item.getDamage() : Short.MAX_VALUE;
        RuntimeItemMapping mapping = null;

        if (protocolId >= ProtocolInfo.v1_16_100) {
            mapping = RuntimeItems.getMapping(gameVersion);
            if (item instanceof StringItem) {
                runtimeId = mapping.getNetworkId(item);
            } else if (!item.hasMeta()) {
                RuntimeEntry runtimeEntry = mapping.toRuntime(item.getId(), 0);
                runtimeId = runtimeEntry.getRuntimeId();
                damage = Short.MAX_VALUE;
            } else {
                RuntimeEntry runtimeEntry = mapping.toRuntime(item.getId(), item.getDamage());
                runtimeId = runtimeEntry.getRuntimeId();
                damage = runtimeEntry.isHasDamage() ? 0 : item.getDamage();
            }
        }

        if (protocolId >= ProtocolInfo.v1_26_40) {
            // v2168 ingredient: VarUInt(min(ordinal,1)) + serializeName + namespacedId + aux(damage)
            this.putUnsignedVarInt(1); // ItemDescriptorType.DEFAULT ordinal
            this.putString("name");
            this.putString(mapping.getNamespacedIdByNetworkId(runtimeId));
            // v2168 客户端不接受 32767 通配符, 无 meta 时归 0 / v2168 rejects 32767 wildcard; write 0 when no meta
            this.putVarInt(damage == Short.MAX_VALUE ? 0 : damage);
        } else if (protocolId >= ProtocolInfo.v1_19_30_23) {
            this.putByte((byte) 1); //ItemDescriptorType.DEFAULT
            this.putLShort(runtimeId);
            this.putLShort(damage);
        } else {
            this.putVarInt(runtimeId);
            this.putVarInt(damage);
        }
        this.putVarInt(item.getCount());
    }

    //TODO 改成ItemDescriptor 合并两个putRecipeIngredient方法
    public void putRecipeIngredient(int protocolId, String itemTag, int count) {
        if (protocolId < ProtocolInfo.v1_19_30_23) {
            throw new UnsupportedOperationException("This method is only supported on protocol 553+");
        }
        if (protocolId >= ProtocolInfo.v1_26_40) {
            // v2168 ingredient: VarUInt(min(ordinal,1)) + serializeName + tag + aux(0, unused)
            this.putUnsignedVarInt(1); // ItemDescriptorType.ITEM_TAG ordinal
            this.putString("item_tag");
            this.putString(itemTag);
            this.putVarInt(0);
        } else {
            this.putByte((byte) 3);
            this.putString(itemTag);
        }
        this.putVarInt(count);
    }

    private static List<String> extractStringList(Item item, String tagName) {
        CompoundTag namedTag = item.getNamedTag();
        if (namedTag == null) {
            return Collections.emptyList();
        }

        ListTag<StringTag> listTag = namedTag.getList(tagName, StringTag.class);
        if (listTag == null) {
            return Collections.emptyList();
        }

        int size = listTag.size();
        List<String> values = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            StringTag stringTag = listTag.get(i);
            if (stringTag != null) {
                values.add(stringTag.data);
            }
        }

        return values;
    }

    public byte[] getByteArray() {
        return this.get((int) this.getUnsignedVarInt());
    }

    public byte[] getByteArray(int maxLength) {
        int end = this.buffer == null ? 0 : Math.min(this.count, this.buffer.length);
        checkArgument(this.count >= 0 && this.offset >= 0 && this.offset < end,
                "Missing byte array length prefix");
        long length = this.getUnsignedVarInt();
        checkArgument(this.offset <= end && length <= Integer.MAX_VALUE
                        && length <= end - (long) this.offset,
                "Tried to read %s bytes but only has %s readable", length, end - (long) this.offset);
        checkArgument(maxLength <= 0 || length <= maxLength, "Tried to read %s bytes but maximum is %s", length, maxLength);
        return this.get((int) length);
    }

    public void putByteArray(byte[] b) {
        this.putUnsignedVarInt(b.length);
        this.put(b);
    }

    public String getString() {
        return new String(this.getByteArray(), StandardCharsets.UTF_8);
    }

    /**
     * 读取 UTF-8 字符串，code point 数超过 {@code maxChars} 时抛出 {@link IllegalArgumentException}，
     * 用于解码阶段按 protocol-docs / JSON Schema 的 maxLength 字符语义拒绝超长伪造数据包。
     * <p>
     * Reads a length-prefixed UTF-8 string, throwing {@link IllegalArgumentException} if the code point
     * count exceeds {@code maxChars} (protocol-docs / JSON-Schema maxLength character semantics). A
     * byte-level fast-fail guard (≤ {@code maxChars * 4}) rejects oversized forged packets before the
     * payload is allocated. {@code maxChars <= 0} disables the check.
     */
    public String getString(int maxChars) {
        // Fast-fail on the varint length prefix first: 4 bytes is the largest UTF-8 encoding of one
        // code point, so maxChars code points fit in at most maxChars*4 bytes.
        byte[] raw = this.getByteArray(maxChars <= 0 ? 0 : maxChars * 4);
        String s = new String(raw, StandardCharsets.UTF_8);
        if (maxChars > 0 && Character.codePointCount(s, 0, s.length()) > maxChars) {
            throw new IllegalArgumentException(
                    "String length " + Character.codePointCount(s, 0, s.length()) + " exceeds maximum " + maxChars);
        }
        return s;
    }

    public void putString(String string) {
        byte[] b = string.getBytes(StandardCharsets.UTF_8);
        this.putByteArray(b);
    }

    public long getUnsignedVarInt() {
        return VarInt.readUnsignedVarInt(this);
    }

    /** Reads an untrusted collection length without narrowing it before validation. */
    public int getUnsignedVarInt(int maxValue, String fieldName) {
        long value = this.getUnsignedVarInt();
        if (value > maxValue) {
            throw new IllegalArgumentException(fieldName + " exceeds maximum " + maxValue + ": " + value);
        }
        return (int) value;
    }

    /**
     * Reads a collection count whose elements each consume at least one wire byte.
     * Check the remaining payload before narrowing or allocating; unlike a fixed
     * policy limit, this accepts every collection that can fit in the packet.
     */
    protected int getUnsignedVarIntCount(String fieldName) {
        long value = this.getUnsignedVarInt();
        long remaining = this.buffer == null ? 0
                : Math.max(0L, Math.min(this.count, this.buffer.length) - (long) this.offset);
        if (value > remaining) {
            throw new IllegalArgumentException(fieldName + " exceeds remaining payload: " + value);
        }
        return (int) value;
    }

    public void putUnsignedVarInt(long v) {
        VarInt.writeUnsignedVarInt(this, v);
    }

    public int getVarInt() {
        return VarInt.readVarInt(this);
    }

    public void putVarInt(int v) {
        VarInt.writeVarInt(this, v);
    }

    public long getVarLong() {
        return VarInt.readVarLong(this);
    }

    public void putVarLong(long v) {
        VarInt.writeVarLong(this, v);
    }

    public long getUnsignedVarLong() {
        return VarInt.readUnsignedVarLong(this);
    }

    public void putUnsignedVarLong(long v) {
        VarInt.writeUnsignedVarLong(this, v);
    }

    public BlockVector3 getBlockVector3() {
        return new BlockVector3(this.getVarInt(), (int) this.getUnsignedVarInt(), this.getVarInt());
    }

    public BlockVector3 getBlockVector3(GameVersion version) {
        return new BlockVector3(this.getVarInt(), version.getProtocol() >= GameVersion.V1_26_10.getProtocol() ? this.getVarInt() : (int) this.getUnsignedVarInt(), this.getVarInt());
    }

    public BlockVector3 getSignedBlockPosition() {
        return new BlockVector3(getVarInt(), getVarInt(), getVarInt());
    }

    public void putSignedBlockPosition(BlockVector3 v) {
        putVarInt(v.x);
        putVarInt(v.y);
        putVarInt(v.z);
    }

    public void putBlockVector3(BlockVector3 v) {
        this.putBlockVector3(v.x, v.y, v.z);
    }

    public void putBlockVector3(GameVersion version, BlockVector3 v) {
        this.putBlockVector3(version, v.x, v.y, v.z);
    }

    public void putBlockVector3(int x, int y, int z) {
        this.putVarInt(x);
        this.putUnsignedVarInt(y);
        this.putVarInt(z);
    }

    public void putBlockVector3(GameVersion version, int x, int y, int z) {
        this.putVarInt(x);
        if (version.getProtocol() >= GameVersion.V1_26_10.getProtocol()) {
            this.putVarInt(y);
        } else {
            this.putUnsignedVarInt(y);
        }
        this.putVarInt(z);
    }

    public Vector3f getVector3f() {
        return new Vector3f(this.getLFloat(), this.getLFloat(), this.getLFloat());
    }

    public void putVector3f(Vector3f v) {
        this.putVector3f(v.x, v.y, v.z);
    }

    public void putVector3f(float x, float y, float z) {
        this.putLFloat(x);
        this.putLFloat(y);
        this.putLFloat(z);
    }

    public Vector2f getVector2f() {
        return new Vector2f(this.getLFloat(), this.getLFloat());
    }

    public void putVector2f(Vector2f v) {
        this.putVector2f(v.x, v.y);
    }

    public void putVector2f(float x, float y) {
        this.putLFloat(x);
        this.putLFloat(y);
    }

    public double getRotationByte() {
        return this.getByte() * (360d / 256d);
    }

    public void putRotationByte(double rotation) {
        this.putByte((byte) (rotation / (360d / 256d)));
    }

    @Deprecated
    public void putGameRules(GameRules gameRules, boolean startGame) {
        Server.mvw("BinaryStream#putGameRules(GameRules, boolean)");
        this.putGameRules(ProtocolInfo.CURRENT_PROTOCOL, gameRules, startGame);
    }

    @Deprecated
    public void putGameRules(int protocol, GameRules gameRules, boolean startGame) {
        this.putGameRules(GameVersion.byProtocol(protocol, Server.getInstance().onlyNetEaseMode), gameRules, startGame);
    }

    public void putGameRules(GameVersion gameVersion, GameRules gameRules, boolean startGame) {
        Map<GameRule, GameRules.Value> allGameRules = gameRules.getGameRules();
        Map<GameRule, GameRules.Value> rulesToSend = new HashMap<>();
        allGameRules.forEach((gameRule, value) -> {
            int protocol = gameVersion.getProtocol();
            if (protocol >= value.getMinProtocol() && protocol < value.getMaxProtocol()) {
                rulesToSend.put(gameRule, value);
            }
        });
        this.putUnsignedVarInt(rulesToSend.size());
        rulesToSend.forEach((gameRule, value) -> {
            putString(gameRule.getName().toLowerCase(Locale.ROOT));
            value.write(gameVersion, this, startGame);
        });
    }

    @Deprecated
    public void putGameRulesMap(int protocol, Map<GameRule, GameRules.Value> allGameRules, boolean startGame) {
        this.putGameRulesMap(GameVersion.byProtocol(protocol, Server.getInstance().onlyNetEaseMode), allGameRules, startGame);
    }

    public void putGameRulesMap(GameVersion gameVersion, Map<GameRule, GameRules.Value> allGameRules, boolean startGame) {
        Map<GameRule, GameRules.Value> rulesToSend = new HashMap<>();
        allGameRules.forEach((gameRule, value) -> {
            int protocol = gameVersion.getProtocol();
            if (protocol >= value.getMinProtocol() && protocol < value.getMaxProtocol()) {
                rulesToSend.put(gameRule, value);
            }
        });
        this.putUnsignedVarInt(rulesToSend.size());
        rulesToSend.forEach((gameRule, value) -> {
            putString(gameRule.getName().toLowerCase(Locale.ROOT));
            value.write(gameVersion, this, startGame);
        });
    }

    /**
     * Reads and returns an EntityUniqueID
     *
     * @return int
     */
    public long getEntityUniqueId() {
        return this.getVarLong();
    }

    /**
     * Writes an EntityUniqueID
     */
    public void putEntityUniqueId(long eid) {
        this.putVarLong(eid);
    }

    /**
     * Reads and returns an EntityRuntimeID
     */
    public long getEntityRuntimeId() {
        return this.getUnsignedVarLong();
    }

    /**
     * Writes an EntityUniqueID
     */
    public void putEntityRuntimeId(long eid) {
        this.putUnsignedVarLong(eid);
    }

    public BlockFace getBlockFace() {
        return BlockFace.fromIndex(this.getVarInt());
    }

    public void putBlockFace(BlockFace face) {
        this.putVarInt(face.getIndex());
    }

    public void putEntityLink(int protocol, EntityLink link) {
        this.putEntityUniqueId(link.fromEntityUniquieId);
        this.putEntityUniqueId(link.toEntityUniquieId);
        this.putByte(link.type);
        if (protocol >= ProtocolInfo.v1_2_0) {
            this.putBoolean(link.immediate);
            if (protocol >= ProtocolInfo.v1_16_0) {
                this.putBoolean(link.riderInitiated);
                if (protocol >= ProtocolInfo.v1_21_20) {
                    this.putLFloat(link.vehicleAngularVelocity);
                }
            }
        }
    }

    public EntityLink getEntityLink() {
        return new EntityLink(
                getEntityUniqueId(),
                getEntityUniqueId(),
                (byte) getByte(),
                getBoolean(),
                getBoolean(), //1.16+
                getLFloat() //1.21.20+
        );
    }

    @SuppressWarnings("unchecked")
    public <T> T[] getArray(Class<T> clazz, Function<BinaryStream, T> function) {
        ArrayDeque<T> deque = new ArrayDeque<>();
        int count = (int) getUnsignedVarInt();
        for (int i = 0; i < count; i++) {
            deque.add(function.apply(this));
        }
        return deque.toArray((T[]) Array.newInstance(clazz, 0));
    }

    @SuppressWarnings("unchecked")
    public <T> T[] getArray(Class<T> clazz, Function<BinaryStream, T> function, int maxLength, String fieldName) {
        ArrayDeque<T> deque = new ArrayDeque<>();
        int count = this.getUnsignedVarInt(maxLength, fieldName);
        for (int i = 0; i < count; i++) {
            deque.add(function.apply(this));
        }
        return deque.toArray((T[]) Array.newInstance(clazz, 0));
    }

    public <T> void getArray(Collection<T> array, Function<BinaryStream, T> function) {
        getArray(array, BinaryStream::getUnsignedVarInt, function);
    }

    public <T> void getArray(Collection<T> array, ToLongFunction<BinaryStream> lengthReader, Function<BinaryStream, T> function) {
        long length = lengthReader.applyAsLong(this);
        for (int i = 0; i < length; i++) {
            array.add(function.apply(this));
        }
    }

    public <T> void putArray(Collection<T> collection, Consumer<T> writer) {
        if (collection == null) {
            putUnsignedVarInt(0);
            return;
        }
        putUnsignedVarInt(collection.size());
        collection.forEach(writer);
    }

    public <T> void putArray(T[] collection, Consumer<T> writer) {
        if (collection == null) {
            putUnsignedVarInt(0);
            return;
        }
        putUnsignedVarInt(collection.length);
        for (T t : collection) {
            writer.accept(t);
        }
    }

    public <T> void putArray(@NotNull Collection<T> array, BiConsumer<BinaryStream, T> biConsumer) {
        this.putUnsignedVarInt(array.size());
        for (T val : array) {
            biConsumer.accept(this, val);
        }
    }

    public <O> O getOptional(O emptyValue, Function<BinaryStream, O> function) {
        if (this.getBoolean()) {
            return function.apply(this);
        }
        return emptyValue;
    }

    public <T> void putOptional(@NotNull Predicate<T> isPresent, T object, Consumer<T> consumer) {
        Preconditions.checkNotNull(consumer, "read consumer");

        boolean exists = isPresent.test(object);
        this.putBoolean(exists);
        if (exists) {
            consumer.accept(object);
        }
    }

    public <T> void putOptional(@NotNull Predicate<T> isPresent, T object, BiConsumer<BinaryStream, T> consumer) {
        Preconditions.checkNotNull(consumer, "read consumer");

        boolean exists = isPresent.test(object);
        this.putBoolean(exists);
        if (exists) {
            consumer.accept(this, object);
        }
    }

    public <T> void putOptionalNull(T object, Consumer<@NotNull T> consumer) {
        this.putOptional(Objects::nonNull, object, consumer);
    }

    public <T> void putOptionalNull(T object, BiConsumer<BinaryStream, @NotNull T> consumer) {
        this.putOptional(Objects::nonNull, object, consumer);
    }

    public void writeFullContainerName(FullContainerName fullContainerName) {
        this.writeFullContainerName(fullContainerName, GameVersion.getLastVersion());
    }

    public void writeFullContainerName(FullContainerName fullContainerName, GameVersion gameVersion) {
        int protocol = gameVersion.getProtocol();
        this.putByte((byte) fullContainerName.getContainer().getId(gameVersion));
        if (protocol >= ProtocolInfo.v1_21_30) {
            this.putOptionalNull(fullContainerName.getDynamicId(), this::putLInt);
        } else {
            this.putLInt(fullContainerName.getDynamicId() == null ? 0 : fullContainerName.getDynamicId());
        }
    }

    public boolean isReadable(int length) {
        return this.count - this.offset >= length;
    }

    public int readableBytes() {
        return this.count - this.offset;
    }

    public boolean feof() {
        return this.offset < 0 || this.offset >= this.buffer.length;
    }

    public CompoundTag getTag() {
        return getTag(ByteOrder.BIG_ENDIAN, false);
    }

    public CompoundTag getTagNetworkLE() {
        return getTag(ByteOrder.LITTLE_ENDIAN, true);
    }

    /**
     * Reads a headerless (no root type id / name) network little-endian NBT value, as written by
     * {@code LevelEventGenericPacket} (see {@link NBTIO#writeValue}).
     */
    @SneakyThrows(IOException.class)
    public CompoundTag getTagValueNetworkLE() {
        ByteArrayInputStream is = new ByteArrayInputStream(buffer, offset, buffer.length);
        int initial = is.available();
        try {
            return NBTIO.readValue(is, ByteOrder.LITTLE_ENDIAN, true);
        } finally {
            offset += initial - is.available();
        }
    }

    @SneakyThrows(IOException.class)
    public CompoundTag getTag(ByteOrder endianness, boolean network) {
        ByteArrayInputStream is = new ByteArrayInputStream(buffer, offset, buffer.length);
        int initial = is.available();
        try {
            return NBTIO.read(is, endianness, network);
        } finally {
            offset += initial - is.available();
        }
    }

    private void ensureCapacity(int minCapacity) {
        // overflow-conscious code
        if (minCapacity - buffer.length > 0) {
            grow(minCapacity);
        }
    }

    private void grow(int minCapacity) {
        // overflow-conscious code
        int oldCapacity = buffer.length;
        int newCapacity = oldCapacity << 1;

        if (newCapacity - minCapacity < 0) {
            newCapacity = minCapacity;
        }

        if (newCapacity - MAX_ARRAY_SIZE > 0) {
            newCapacity = hugeCapacity(minCapacity);
        }
        this.buffer = Arrays.copyOf(buffer, newCapacity);
        this.onBufferChanged();
    }

    void onBufferChanged() {
    }

    private static int hugeCapacity(int minCapacity) {
        if (minCapacity < 0) { // overflow
            throw new OutOfMemoryError();
        }
        return (minCapacity > MAX_ARRAY_SIZE) ?
                Integer.MAX_VALUE :
                MAX_ARRAY_SIZE;
    }

    public <T> void putNbtTag(T tag) {
        ByteArrayOutputStream stream = new ByteArrayOutputStream();
        try (NBTOutputStream writer = NbtUtils.createNetworkWriter(stream)) {
            writer.writeTag(tag);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
        this.put(stream.toByteArray());
    }

    public ItemStackRequest readItemStackRequest() {
        return readItemStackRequest(GameVersion.getLastVersion());
    }

    public ItemStackRequest readItemStackRequest(GameVersion gameVersion) {
        int protocol = gameVersion.getProtocol();
        int requestId = getVarInt();
        boolean v2168 = protocol >= ProtocolInfo.v1_26_40;
        ItemStackRequestAction[] actions = getArray(ItemStackRequestAction.class, (s) -> {
            // v2168: 主类型为 VarUInt，随后附带一个跳 7 编号的重复类型字节
            // v2168: primary type is VarUInt, followed by a duplicate type byte using the skip-7 scheme
            int typeId = v2168 ? (int) s.getUnsignedVarInt() : s.getByte();
            ItemStackRequestActionType itemStackRequestActionType = ItemStackRequestActionType.fromId(typeId, gameVersion);
            if (itemStackRequestActionType == null) {
                throw new UnsupportedOperationException("Unhandled stack request action type id for protocol "
                        + protocol + " at offset " + (s.getOffset() - 1));
            }
            if (v2168) {
                s.getByte(); // 重复类型字节，丢弃 / duplicate type byte, discarded
            }
            return readRequestActionData(gameVersion, itemStackRequestActionType);
        }, MAX_ITEM_STACK_REQUEST_ACTIONS, "item stack request action count");
        String[] filteredStrings = protocol >= ProtocolInfo.v1_16_200
                ? getArray(String.class, BinaryStream::getString, MAX_ITEM_STACK_REQUEST_FILTER_STRINGS,
                "item stack request filtered string count")
                : new String[0];

        if (protocol >= ProtocolInfo.v1_19_30) {
            int originVal = getLInt();
            TextProcessingEventOrigin origin = originVal == -1 ? null : TextProcessingEventOrigin.fromId(originVal);  // new for v552
            return new ItemStackRequest(requestId, actions, filteredStrings, origin);
        }
        return new ItemStackRequest(requestId, actions, filteredStrings);
    }

    protected ItemStackRequestAction readRequestActionData(GameVersion gameVersion, ItemStackRequestActionType type) {
        int protocol = gameVersion.getProtocol();
        boolean hasNumberOfCrafts = protocol >= ProtocolInfo.v1_21_20;
        return switch (type) {
            case CRAFT_REPAIR_AND_DISENCHANT -> {
                // v2168: recipeNetworkId 改为 LInt / recipeNetworkId changed to LInt
                int recipeId = protocol >= ProtocolInfo.v1_26_40 ? getLInt() : (int) getUnsignedVarInt();
                int numberOfRequestedCrafts = hasNumberOfCrafts ? (getByte() & 0xFF) : 0;
                int repairCost = getVarInt();
                yield new CraftGrindstoneAction(recipeId, numberOfRequestedCrafts, repairCost);
            }
            case CRAFT_LOOM -> {
                String patternId = getString();
                int timesCrafted = hasNumberOfCrafts ? (getByte() & 0xFF) : 0;
                yield new CraftLoomAction(patternId, timesCrafted);
            }
            case CRAFT_RESERVED -> {
                yield new CraftReservedAction(getString(256), getByte() & 0xFF);
            }
            case CRAFT_RECIPE_AUTO -> {
                int recipeId = (int) getUnsignedVarInt();
                int numberOfRequestedCrafts = hasNumberOfCrafts ? (getByte() & 0xFF) : 0;
                // v2168 起不再有独立 timesCrafted 字节（CB 26.50 起对齐其读取端：timesCrafted 回填 numberOfRequestedCrafts）
                // No separate timesCrafted byte since v2168 (aligned with CB's reader since its 26.50
                // commit removed the duplicated count byte): timesCrafted mirrors numberOfRequestedCrafts
                int timesCrafted = protocol >= ProtocolInfo.v1_17_10 && protocol < ProtocolInfo.v1_26_40 ? (getByte() & 0xFF) : numberOfRequestedCrafts;
                List<ItemDescriptorWithCount> ingredients = new ArrayList<>();
                if (protocol >= ProtocolInfo.v1_19_40) {
                    // v2168: ingredients 数组 count 改用 VarUInt / ingredients array count uses VarUInt
                    int size = protocol >= ProtocolInfo.v1_26_40
                            ? getUnsignedVarInt(MAX_ITEM_STACK_REQUEST_CRAFT_ITEMS, "item stack recipe ingredient count")
                            : getByte() & 0xFF;
                    if (size > MAX_ITEM_STACK_REQUEST_CRAFT_ITEMS) {
                        throw new IllegalArgumentException("Item stack recipe ingredient count exceeds maximum "
                                + MAX_ITEM_STACK_REQUEST_CRAFT_ITEMS + ": " + size);
                    }
                    for (int i = 0; i < size; i++) {
                        ingredients.add(readIngredientDescriptor(gameVersion));
                    }
                }
                yield new AutoCraftRecipeAction(recipeId, numberOfRequestedCrafts, timesCrafted, ingredients);
            }
            case CRAFT_RESULTS_DEPRECATED -> new CraftResultsDeprecatedAction(
                    getArray(Item.class, (s) -> {
                        // v2168: 结果物品改用字符串标识符描述符 / result items use string-identifier descriptors
                        if (gameVersion.getProtocol() >= ProtocolInfo.v1_26_40) {
                            return this.readItemInstanceDescriptorV2168();
                        }
                        if (gameVersion.getProtocol() >= ProtocolInfo.v1_16_220) {
                            return this.getSlotNew(gameVersion, true);
                        }
                        return this.getSlot(gameVersion);
                    }, MAX_ITEM_STACK_REQUEST_CRAFT_ITEMS, "item stack craft result count"),
                    getByte() & 0xFF
            );
            // v2168: stackNetworkId 改为 LInt / stackNetworkId changed to LInt
            case MINE_BLOCK -> new MineBlockAction(getVarInt(), getVarInt(),
                    protocol >= ProtocolInfo.v1_26_40 ? getLInt() : getVarInt());
            case CRAFT_RECIPE_OPTIONAL -> new CraftRecipeOptionalAction((int) getUnsignedVarInt(), getLInt());
            case TAKE -> new TakeAction(
                    getByte() & 0xFF,
                    readStackRequestSlotInfo(gameVersion),
                    readStackRequestSlotInfo(gameVersion)
            );
            case TAKE_FROM_ITEM_CONTAINER -> new TakeFromItemContainerAction(
                    getByte() & 0xFF,
                    readStackRequestSlotInfo(gameVersion),
                    readStackRequestSlotInfo(gameVersion)
            );
            case PLACE -> new PlaceAction(
                    getByte() & 0xFF,
                    readStackRequestSlotInfo(gameVersion),
                    readStackRequestSlotInfo(gameVersion)
            );
            case PLACE_IN_ITEM_CONTAINER -> new PlaceInItemContainerAction(
                    getByte() & 0xFF,
                    readStackRequestSlotInfo(gameVersion),
                    readStackRequestSlotInfo(gameVersion)
            );
            case SWAP -> new SwapAction(
                    readStackRequestSlotInfo(gameVersion),
                    readStackRequestSlotInfo(gameVersion)
            );
            case DROP -> new DropAction(
                    getByte() & 0xFF,
                    readStackRequestSlotInfo(gameVersion),
                    getBoolean()
            );
            case DESTROY -> new DestroyAction(
                    getByte() & 0xFF,
                    readStackRequestSlotInfo(gameVersion)
            );
            case CONSUME -> new ConsumeAction(
                    getByte() & 0xFF,
                    readStackRequestSlotInfo(gameVersion)
            );
            case CREATE -> new CreateAction(
                    getByte() & 0xFF
            );
            case LAB_TABLE_COMBINE -> new LabTableCombineAction();
            case BEACON_PAYMENT -> new BeaconPaymentAction(
                    getVarInt(),
                    getVarInt()
            );
            case CRAFT_RECIPE -> {
                int recipeId = (int) getUnsignedVarInt();
                int numberOfRequestedCrafts = hasNumberOfCrafts ? (getByte() & 0xFF) : 0;
                yield new CraftRecipeAction(recipeId, numberOfRequestedCrafts);
            }
            case CRAFT_CREATIVE -> {
                int creativeItemId = (int) getUnsignedVarInt();
                int numberOfRequestedCrafts = hasNumberOfCrafts ? (getByte() & 0xFF) : 0;
                yield new CraftCreativeAction(creativeItemId, numberOfRequestedCrafts);
            }
            case CRAFT_NON_IMPLEMENTED_DEPRECATED -> new CraftNonImplementedAction();
            default -> throw new UnsupportedOperationException("Unhandled stack request action type: " + type);
        };
    }

    private ItemStackRequestSlotData readStackRequestSlotInfo(GameVersion gameVersion) {
        int protocol = gameVersion.getProtocol();
        ContainerSlotType containerSlotType = ContainerSlotType.fromId(getByte(), gameVersion);
        if (containerSlotType == null) {
            throw new UnsupportedOperationException("Unhandled container slot type id for protocol "
                    + gameVersion + " at offset " + (getOffset() - 1));
        }
        Integer dynamicId;
        if (protocol >= ProtocolInfo.v1_21_30) {
            // FullContainerName dynamicId is optional
            dynamicId = getBoolean() ? getLInt() : null;
        } else if (protocol >= ProtocolInfo.v1_21_20) {
            // FullContainerName dynamicId is always present
            dynamicId = getLInt();
        } else {
            // No FullContainerName wrapper before v712
            dynamicId = null;
        }
        int slot = getByte() & 0xFF;
        // v2168: stackNetworkId 改为 LInt / stackNetworkId changed to LInt
        int stackNetworkId = protocol >= ProtocolInfo.v1_26_40 ? getLInt() : getVarInt();
        return new ItemStackRequestSlotData(
                containerSlotType,
                slot,
                stackNetworkId,
                dynamicId
        );
    }

    private ItemDescriptorWithCount readIngredientDescriptor(GameVersion gameVersion) {
        int protocol = gameVersion.getProtocol();
        RuntimeItemMapping mapping = RuntimeItems.getMapping(gameVersion);
        if (protocol < ProtocolInfo.v1_19_30_23) {
            // Legacy default descriptor: runtimeId(LShort) + auxValue(LShort) + count(VarInt)
            int runtimeId = getLShort();
            if (runtimeId == 0) {
                return ItemDescriptorWithCount.empty();
            }
            int auxValue = getLShort();
            int count = (int) getVarInt();
            return new ItemDescriptorWithCount(new DefaultDescriptor(toLegacyItemId(mapping, runtimeId), auxValue), count);
        }
        if (protocol >= ProtocolInfo.v1_26_40) {
            int descriptorType = (int) getUnsignedVarInt();
            getByte(); // 重复 type byte，丢弃 / duplicate type byte, discarded
            ItemDescriptor descriptor;
            switch (descriptorType) {
                case 0: // INVALID —— 无 serializeName、无 aux / no serializeName, no aux
                    descriptor = InvalidDescriptor.INSTANCE;
                    break;
                case 1: // DEFAULT
                    String idName = getString();
                    int auxValue = getVarInt();
                    int itemId;
                    try {
                        cn.nukkit.item.Item descriptorItem = cn.nukkit.item.Item.fromString(idName);
                        itemId = descriptorItem == null ? cn.nukkit.item.Item.AIR : descriptorItem.getId();
                    } catch (NumberFormatException e) {
                        // Invalid numeric metadata must not abort the entire request batch.
                        itemId = cn.nukkit.item.Item.AIR;
                    }
                    descriptor = new DefaultDescriptor(itemId, auxValue);
                    break;
                case 2: // MOLANG
                    String expression = getString();
                    int version = getLShort();
                    descriptor = new MolangDescriptor(expression, version);
                    break;
                case 3: // ITEM_TAG —— 无 aux / no aux
                    String tag = getString();
                    descriptor = new ItemTagDescriptor(tag);
                    break;
                default:
                    throw new UnsupportedOperationException("Unhandled v2168 item descriptor type: " + descriptorType);
            }
            int count = getLShort() & 0xFFFF;
            return new ItemDescriptorWithCount(descriptor, count);
        }
        int descriptorType = getByte() & 0xFF;
        ItemDescriptor descriptor = switch (descriptorType) {
            case 0 -> { // INVALID
                yield InvalidDescriptor.INSTANCE;
            }
            case 1 -> { // DEFAULT
                int runtimeId = getLShort();
                if (runtimeId == 0) {
                    yield InvalidDescriptor.INSTANCE;
                }
                int auxValue = getLShort();
                yield new DefaultDescriptor(toLegacyItemId(mapping, runtimeId), auxValue);
            }
            case 2 -> { // MOLANG
                String expression = getString();
                int version = getByte() & 0xFF;
                yield new MolangDescriptor(expression, version);
            }
            case 3 -> { // ITEM_TAG
                String tag = getString();
                yield new ItemTagDescriptor(tag);
            }
            case 4 -> { // DEFERRED
                String name = getString();
                int auxValue = getLShort();
                yield new DeferredDescriptor(name, auxValue);
            }
            case 5 -> { // COMPLEX_ALIAS (since v582)
                String name = getString();
                yield new ComplexAliasDescriptor(name);
            }
            default -> throw new UnsupportedOperationException("Unhandled item descriptor type: " + descriptorType);
        };
        int count = (int) getVarInt();
        return new ItemDescriptorWithCount(descriptor, count);
    }

    private int toLegacyItemId(RuntimeItemMapping mapping, int runtimeId) {
        try {
            return mapping.fromRuntime(runtimeId).getLegacyId();
        } catch (IllegalArgumentException ignored) {
            return runtimeId;
        }
    }

    private static String getRegisteredStringItemIdentifier(RuntimeItemMapping mapping, int runtimeId) {
        String identifier = mapping.getNamespacedIdByNetworkId(runtimeId);
        if (identifier == null) {
            return null;
        }
        return Item.isRegisteredStringItemIdentifier(identifier) ? identifier : null;
    }

    private static int getBlockRuntimeId(GameVersion gameVersion, Item item) {
        if (item == null || item.getId() == Item.AIR) {
            return 0;
        }

        Block block = item.getBlockUnsafe();
        return block == null ? 0 : GlobalBlockPalette.getOrCreateRuntimeId(gameVersion, block.getId(), block.getDamage());
    }
}
