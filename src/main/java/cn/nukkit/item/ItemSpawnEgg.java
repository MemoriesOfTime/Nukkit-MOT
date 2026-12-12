package cn.nukkit.item;

import cn.nukkit.GameVersion;
import cn.nukkit.Player;
import cn.nukkit.Server;
import cn.nukkit.block.Block;
import cn.nukkit.block.BlockMobSpawner;
import cn.nukkit.blockentity.BlockEntity;
import cn.nukkit.blockentity.BlockEntitySpawner;
import cn.nukkit.entity.BaseEntity;
import cn.nukkit.entity.Entity;
import cn.nukkit.entity.mob.EntityZombie;
import cn.nukkit.entity.passive.EntityChicken;
import cn.nukkit.entity.passive.EntityCow;
import cn.nukkit.entity.passive.EntityPig;
import cn.nukkit.entity.passive.EntitySheep;
import cn.nukkit.event.entity.CreatureSpawnEvent;
import cn.nukkit.level.Level;
import cn.nukkit.level.Location;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.math.BlockFace;
import cn.nukkit.math.Vector3;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.DoubleTag;
import cn.nukkit.nbt.tag.FloatTag;
import cn.nukkit.nbt.tag.ListTag;
import cn.nukkit.network.protocol.ProtocolInfo;
import cn.nukkit.utils.Utils;

/**
 * @author MagicDroidX
 * Nukkit Project
 */
public class ItemSpawnEgg extends Item {

    public ItemSpawnEgg() {
        this(0, 1);
    }

    public ItemSpawnEgg(Integer meta) {
        this(meta, 1);
    }

    public ItemSpawnEgg(Integer meta, int count) {
        super(SPAWN_EGG, meta, count, "Spawn Entity Egg");
    }

    @Override
    public boolean canBeActivated() {
        return true;
    }

    @Override
    public boolean onActivate(Level level, Player player, Block block, Block target, BlockFace face, double fx, double fy, double fz) {
        if (player.isAdventure()) {
            return false;
        }

        if (!Server.getInstance().spawnEggsEnabled) {
            player.sendMessage("§cSpawn eggs are disabled on this server");
            return false;
        }

        if (target instanceof BlockMobSpawner) {
            BlockEntity blockEntity = level.getBlockEntity(target);
            if (blockEntity instanceof BlockEntitySpawner) {
                if (((BlockEntitySpawner) blockEntity).getSpawnEntityType() != this.getDamage()) {
                    ((BlockEntitySpawner) blockEntity).setSpawnEntityType(this.getDamage());

                    if (!player.isCreative()) {
                        player.getInventory().decreaseCount(player.getInventory().getHeldItemIndex());
                    }
                }
            } else {
                if (blockEntity != null) {
                    blockEntity.close();
                }

                CompoundTag nbt = new CompoundTag()
                        .putString("id", BlockEntity.MOB_SPAWNER)
                        .putInt("EntityId", this.getDamage())
                        .putInt("x", (int) target.x)
                        .putInt("y", (int) target.y)
                        .putInt("z", (int) target.z);
                BlockEntity.createBlockEntity(BlockEntity.MOB_SPAWNER, level.getChunk(target.getChunkX(), target.getChunkZ()), nbt);

                if (!player.isCreative()) {
                    player.getInventory().decreaseCount(player.getInventory().getHeldItemIndex());
                }
            }

            return true;
        }

        Location spawnLocation = getSpawnLocation(level, block, target, player);
        FullChunk chunk = level.getChunk(spawnLocation.getChunkX(), spawnLocation.getChunkZ());

        if (chunk == null) {
            return false;
        }

        CompoundTag nbt = new CompoundTag()
                .putList(new ListTag<DoubleTag>("Pos")
                        .add(new DoubleTag("", spawnLocation.x))
                        .add(new DoubleTag("", spawnLocation.y))
                        .add(new DoubleTag("", spawnLocation.z)))
                .putList(new ListTag<DoubleTag>("Motion")
                        .add(new DoubleTag("", 0))
                        .add(new DoubleTag("", 0))
                        .add(new DoubleTag("", 0)))
                .putList(new ListTag<FloatTag>("Rotation")
                        .add(new FloatTag("", (float) spawnLocation.yaw))
                        .add(new FloatTag("", (float) spawnLocation.pitch)));

        if (this.hasCustomName()) {
            nbt.putString("CustomName", this.getCustomName());
        }

        CreatureSpawnEvent ev = new CreatureSpawnEvent(this.meta, block, nbt, CreatureSpawnEvent.SpawnReason.SPAWN_EGG, player);
        level.getServer().getPluginManager().callEvent(ev);

        if (ev.isCancelled()) {
            return false;
        }

        Entity entity = Entity.createEntity(this.meta, chunk, nbt);

        if (entity != null) {
            if (!player.isCreative()) {
                player.getInventory().decreaseCount(player.getInventory().getHeldItemIndex());
            }

            entity.spawnToAll();

            if (Utils.rand(1, 20) == 1 &&
                    (entity instanceof EntityCow ||
                    entity instanceof EntityChicken ||
                    entity instanceof EntityPig ||
                    entity instanceof EntitySheep ||
                    entity instanceof EntityZombie)) {

                ((BaseEntity) entity).setBaby(true);
            }

            return true;
        }
        return false;
    }

    static Location getSpawnLocation(Level level, Block block, Block target, Vector3 facingTarget) {
        double spawnY = target.getBoundingBox() == null ? block.getY() : target.getBoundingBox().getMaxY() + 0.0001f;
        Location spawnLocation = new Location(block.getX() + 0.5, spawnY, block.getZ() + 0.5, 0, 0, level);
        return facingTarget == null ? spawnLocation : spawnLocation.setYawFacing(facingTarget);
    }

    @Override
    public boolean isSupportedOn(GameVersion protocolId) {
        int meta = this.getDamage();
        if (protocolId.getProtocol() < ProtocolInfo.v1_2_0) {
            return (meta >= 10 && meta <= 19)
                    || (meta >= 22 && meta <= 29)   // 20/21（铁傀儡/雪傀儡）1.19.60 才有
                    || (meta >= 32 && meta <= 43)
                    || (meta >= 45 && meta <= 50)
                    || meta == 54 || meta == 55 || meta == 57
                    || meta == 104 || meta == 105;
        }
        return switch (meta) {
            case 20, 21 -> protocolId.getProtocol() >= ProtocolInfo.v1_19_60;
            case 121 -> protocolId.getProtocol() >= ProtocolInfo.v1_13_0;
            case 122 -> protocolId.getProtocol() >= ProtocolInfo.v1_14_0;
            case 123, 124, 125, 126 -> protocolId.getProtocol() >= ProtocolInfo.v1_16_0;
            case 127 -> protocolId.getProtocol() >= ProtocolInfo.v1_16_20;
            case 128, 129, 130 -> protocolId.getProtocol() >= ProtocolInfo.v1_17_0;
            case 131 -> protocolId.getProtocol() >= ProtocolInfo.v1_18_30;
            case 132, 133, 134 -> protocolId.getProtocol() >= ProtocolInfo.v1_18_10;
            case 138, 139 -> protocolId.getProtocol() >= ProtocolInfo.v1_20_0_23;
            case 142 -> protocolId.getProtocol() >= ProtocolInfo.v1_20_80;
            case 140, 144 -> protocolId.getProtocol() >= ProtocolInfo.v1_21_0;
            case 141, 143, 145, 146 -> protocolId.getProtocol() >= ProtocolInfo.v1_21_50;
            case 147 -> protocolId.getProtocol() >= ProtocolInfo.v1_21_90;
            case 148 -> protocolId.getProtocol() >= ProtocolInfo.v1_21_100;
            case 149, 150, 151, 152 -> protocolId.getProtocol() >= ProtocolInfo.v1_21_130;
            case 153 -> protocolId.getProtocol() >= ProtocolInfo.v1_26_20;
            case 155 -> protocolId.getProtocol() >= ProtocolInfo.v1_26_70;
            case 157 -> protocolId.getProtocol() >= ProtocolInfo.v1_19_10;
            default -> meta < 138;
        };
    }
}
