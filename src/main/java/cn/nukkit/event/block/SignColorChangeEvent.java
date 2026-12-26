package cn.nukkit.event.block;

import cn.nukkit.Player;
import cn.nukkit.block.Block;
import cn.nukkit.event.Cancellable;
import cn.nukkit.event.HandlerList;
import cn.nukkit.utils.BlockColor;

public class SignColorChangeEvent extends BlockEvent implements Cancellable {

    private static final HandlerList handlers = new HandlerList();

    public static HandlerList getHandlers() {
        return handlers;
    }

    private final Player player;
    private final BlockColor color;
    private final boolean frontSide;

    public SignColorChangeEvent(Block block, Player player, BlockColor color) {
        this(block, player, color, true);
    }

    public SignColorChangeEvent(Block block, Player player, BlockColor color, boolean frontSide) {
        super(block);
        this.player = player;
        this.color = color;
        this.frontSide = frontSide;
    }

    public Player getPlayer() {
        return player;
    }

    public BlockColor getColor() {
        return this.color;
    }

    public boolean isFrontSide() {
        return this.frontSide;
    }
}
