package cn.nukkit.entity.item;

import cn.nukkit.Player;
import cn.nukkit.entity.Entity;
import cn.nukkit.entity.data.IntEntityData;
import cn.nukkit.event.entity.EntityDamageByEntityEvent;
import cn.nukkit.item.Item;
import cn.nukkit.item.ItemCushion;
import cn.nukkit.level.GameRule;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.math.AxisAlignedBB;
import cn.nukkit.math.SimpleAxisAlignedBB;
import cn.nukkit.math.Vector3;
import cn.nukkit.math.Vector3f;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.utils.DyeColor;

/**
 * 可坐的染色垫子。客户端只认识实体，没有对应的方块。
 * <p>
 * A dyed seat that a player can sit on. The client only knows it as an entity, there is no cushion block.
 * <p>
 * 改编自 PowerNukkitX（<a href="https://github.com/PowerNukkitX/PowerNukkitX">PowerNukkitX</a>）。
 * <p>
 * Adapted from PowerNukkitX (<a href="https://github.com/PowerNukkitX/PowerNukkitX">PowerNukkitX</a>)
 */
public class EntityCushion extends EntityVehicle {

    public static final int NETWORK_ID = 154;

    private static final String TAG_COLOR = "Color";
    private static final int SUPPORT_CHECK_PERIOD = 100;

    /**
     * 原版 cushion 的座位高度（seats.position[1]）。
     * <p>
     * The vanilla cushion seat height (seats.position[1]).
     */
    private static final float SEAT_OFFSET = 0.0625f;

    /**
     * 客户端把 SeatOffset 当原生原点直接使用，玩家乘客还要加上骑乘高度：玩家原生原点 1.62001 减坐姿下沉 0.4，
     * 与 {@link EntityBoat} 的 1.02001 是同一约定。
     * <p>
     * The client consumes the streamed SeatOffset as a native origin, so player passengers also carry
     * the riding height: the player native origin 1.62001 minus the 0.4 sitting drop, the same
     * convention as {@link EntityBoat}'s 1.02001.
     */
    private static final float PLAYER_SEAT_OFFSET = SEAT_OFFSET + 1.22001f;

    private int color;
    private int supportCheckTicks;

    public EntityCushion(FullChunk chunk, CompoundTag nbt) {
        super(chunk, nbt);
        this.setMaxHealth(1);
        this.setHealth(1);
    }

    @Override
    public int getNetworkId() {
        return NETWORK_ID;
    }

    @Override
    protected void initEntity() {
        super.initEntity();

        this.color = this.namedTag.getByte(TAG_COLOR) & 0x0f;
        this.setDataProperty(new IntEntityData(DATA_VARIANT, this.color));
    }

    @Override
    public void saveNBT() {
        super.saveNBT();
        this.namedTag.putByte(TAG_COLOR, this.color);
    }

    @Override
    public float getWidth() {
        return 1.0f;
    }

    @Override
    public float getHeight() {
        return 0.25f;
    }

    @Override
    protected float getGravity() {
        return 0;
    }

    @Override
    public String getInteractButtonText() {
        return "action.interact.sit";
    }

    @Override
    public boolean onInteract(Player player, Item item, Vector3 clickedPos) {
        if (!this.passengers.isEmpty()) {
            return false;
        }
        this.mountEntity(player);
        return super.onInteract(player, item, clickedPos);
    }

    @Override
    public Vector3f getMountedOffset(Entity entity) {
        return new Vector3f(0, entity instanceof Player ? PLAYER_SEAT_OFFSET : SEAT_OFFSET, 0);
    }

    @Override
    public boolean onUpdate(int currentTick) {
        if (this.closed) {
            return false;
        }

        if (++this.supportCheckTicks >= SUPPORT_CHECK_PERIOD) {
            this.supportCheckTicks = 0;
            if (this.level != null && !this.hasSupport()) {
                // 交给基类更新，确保死亡实体仍会 despawn/close；kill() 只掉落一次。
                // Let the base update run so the dead entity still despawns and closes; kill() drops once.
                this.kill();
            }
        }

        return super.onUpdate(currentTick);
    }

    private boolean hasSupport() {
        AxisAlignedBB check = new SimpleAxisAlignedBB(
                this.x - 0.45, this.y - 0.05, this.z - 0.45,
                this.x + 0.45, this.y, this.z + 0.45
        );
        return this.level.getCollisionBlocks(check).length != 0;
    }

    public DyeColor getColor() {
        return DyeColor.getByDyeData(this.color);
    }

    public void setColor(DyeColor color) {
        this.color = color.getDyeData();
        this.setDataProperty(new IntEntityData(DATA_VARIANT, this.color));
    }

    @Override
    public void kill() {
        if (!this.isAlive()) {
            return;
        }

        super.kill();

        if (this.lastDamageCause instanceof EntityDamageByEntityEvent event
                && event.getDamager() instanceof Player player && player.isCreative()) {
            return;
        }

        if (this.level != null && this.level.getGameRules().getBoolean(GameRule.DO_ENTITY_DROPS)) {
            this.level.dropItem(this, ItemCushion.of(this.getColor()));
        }
    }
}
