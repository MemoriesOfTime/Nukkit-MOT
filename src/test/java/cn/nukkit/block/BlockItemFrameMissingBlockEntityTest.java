package cn.nukkit.block;

import cn.nukkit.Player;
import cn.nukkit.blockentity.BlockEntity;
import cn.nukkit.blockentity.BlockEntityItemFrame;
import cn.nukkit.item.Item;
import cn.nukkit.level.Level;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class BlockItemFrameMissingBlockEntityTest {

    @Test
    void onActivateReturnsFalseWhenBlockEntityIsMissing() {
        Level level = mock(Level.class);
        BlockItemFrame frame = new BlockItemFrame();
        frame.setComponents(10, 64, 10);
        frame.setLevel(level);
        when(level.getBlockEntity(frame)).thenReturn(null);

        assertFalse(frame.onActivate(mock(Item.class), mock(Player.class)));
    }

    @Test
    void onActivateReturnsFalseWhenBlockEntityHasUnexpectedType() {
        Level level = mock(Level.class);
        BlockItemFrame frame = new BlockItemFrame();
        frame.setComponents(11, 64, 10);
        frame.setLevel(level);
        when(level.getBlockEntity(frame)).thenReturn(mock(BlockEntity.class));

        assertFalse(frame.onActivate(mock(Item.class), mock(Player.class)));
    }

    @Test
    void getDropsIgnoresMissingAndUnexpectedBlockEntityType() {
        Level level = mock(Level.class);
        BlockItemFrame frame = new BlockItemFrame();
        frame.setComponents(12, 64, 10);
        frame.setLevel(level);
        when(level.getBlockEntity(frame)).thenReturn(null);
        assertEquals(1, frame.getDrops(mock(Item.class)).length);

        when(level.getBlockEntity(frame)).thenReturn(mock(BlockEntity.class));
        assertEquals(1, frame.getDrops(mock(Item.class)).length);
    }

    @Test
    void getDropsHandlesNullFrameItemSafely() {
        Level level = mock(Level.class);
        BlockEntityItemFrame itemFrame = mock(BlockEntityItemFrame.class);
        when(itemFrame.getItemDropChance()).thenReturn(1.0f);
        when(itemFrame.getItem()).thenReturn(null);

        BlockItemFrame frame = new BlockItemFrame();
        frame.setComponents(13, 64, 10);
        frame.setLevel(level);
        when(level.getBlockEntity(frame)).thenReturn(itemFrame);

        Item[] drops = frame.getDrops(mock(Item.class));
        assertEquals(1, drops.length);
    }
}
