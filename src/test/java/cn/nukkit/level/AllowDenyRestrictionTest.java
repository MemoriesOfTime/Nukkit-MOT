package cn.nukkit.level;

import cn.nukkit.MockServer;
import cn.nukkit.Player;
import cn.nukkit.block.BlockID;
import cn.nukkit.item.ItemBucket;
import cn.nukkit.item.ItemFireCharge;
import cn.nukkit.item.ItemFlintSteel;
import cn.nukkit.item.ItemHoeStone;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.math.Vector3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 拒绝方块只保护其上方（到建筑高度上限）的区域，同列最高的允许/拒绝方块生效，管理员豁免；
 * 水桶/打火石/火焰弹的激活与床的另一半同样受该列限制。
 * <p>
 * Deny blocks protect only the area above them (up to the build limit), the highest
 * allow/deny marker in the column wins, and operators are exempt; block-placing item
 * activations and the other half of a bed are restricted by the same column.
 */
class AllowDenyRestrictionTest {

    private static final int TARGET_Y = 20;

    private Level level;
    private BaseFullChunk chunk;

    @BeforeAll
    static void init() {
        MockServer.init();
    }

    @BeforeEach
    void setUp() {
        level = mock(Level.class);
        chunk = mock(BaseFullChunk.class);
        doCallRealMethod().when(level).isAllowDenyRestricted(anyInt(), any(Vector3.class), nullable(Player.class));
        doCallRealMethod().when(level).isDenyProtected(any(Vector3.class), nullable(Player.class));
        when(level.getMinBlockY()).thenReturn(-64);
        when(level.getChunkIfLoaded(0, 0)).thenReturn(chunk);
        when(chunk.getBlockId(anyInt(), anyInt(), anyInt())).thenReturn(BlockID.AIR);
    }

    @Test
    void denyBelowBlocksSurvivalChanges() {
        markerAt(10, BlockID.DENY);

        assertTrue(level.isAllowDenyRestricted(BlockID.STONE, pos(TARGET_Y), survival()),
                "survival players must not place or break above a deny block");
    }

    @Test
    void operatorsBypassDenyBlocks() {
        markerAt(10, BlockID.DENY);

        assertFalse(level.isAllowDenyRestricted(BlockID.STONE, pos(TARGET_Y), operator()),
                "world builders are exempt from deny blocks");
    }

    @Test
    void allowAboveDenyWins() {
        markerAt(10, BlockID.DENY);
        markerAt(16, BlockID.ALLOW);

        assertFalse(level.isAllowDenyRestricted(BlockID.STONE, pos(TARGET_Y), survival()),
                "the highest marker in the column is an allow block");
    }

    @Test
    void denyAboveAllowWins() {
        markerAt(10, BlockID.ALLOW);
        markerAt(16, BlockID.DENY);

        assertTrue(level.isAllowDenyRestricted(BlockID.STONE, pos(TARGET_Y), survival()),
                "the highest marker in the column is a deny block");
    }

    @Test
    void areaBelowAMarkerIsNotProtected() {
        markerAt(TARGET_Y + 10, BlockID.DENY);

        assertFalse(level.isAllowDenyRestricted(BlockID.STONE, pos(TARGET_Y), survival()),
                "deny blocks only cover the area above them");
    }

    @Test
    void markersThemselvesAreOperatorOnly() {
        assertTrue(level.isAllowDenyRestricted(BlockID.DENY, pos(TARGET_Y), survival()));
        assertTrue(level.isAllowDenyRestricted(BlockID.ALLOW, pos(TARGET_Y), survival()));
        assertFalse(level.isAllowDenyRestricted(BlockID.DENY, pos(TARGET_Y), operator()));
    }

    @Test
    void unrestrictedColumnsAndMissingContextsPass() {
        assertFalse(level.isAllowDenyRestricted(BlockID.STONE, pos(TARGET_Y), survival()),
                "columns without markers are unrestricted");

        when(level.getChunkIfLoaded(0, 0)).thenReturn(null);
        assertFalse(level.isAllowDenyRestricted(BlockID.STONE, pos(TARGET_Y), survival()),
                "an unloaded chunk cannot enforce anything");

        assertFalse(level.isAllowDenyRestricted(BlockID.DENY, pos(TARGET_Y), null),
                "a null player is not a player-initiated change");
    }

    @Test
    void denyProtectionLookupIsSharedWithItemAndBedPlacement() {
        markerAt(10, BlockID.DENY);

        assertTrue(level.isDenyProtected(pos(TARGET_Y), survival()));
        assertFalse(level.isDenyProtected(pos(TARGET_Y), operator()));
        assertFalse(level.isDenyProtected(pos(TARGET_Y), null),
                "a null player is not a player-initiated change");
    }

    @Test
    void onlyBlockPlacingActivationsOptIntoTheDenyCheck() {
        assertTrue(new ItemBucket().placesBlockOnActivate());
        assertTrue(new ItemFlintSteel().placesBlockOnActivate());
        assertTrue(new ItemFireCharge().placesBlockOnActivate());
        assertFalse(new ItemHoeStone().placesBlockOnActivate(),
                "tilling changes the block state, it does not place a block");
    }

    private void markerAt(int y, int blockId) {
        when(chunk.getBlockId(0, y, 0)).thenReturn(blockId);
    }

    private static Vector3 pos(int y) {
        return new Vector3(0.5, y + 0.5, 0.5);
    }

    private static Player survival() {
        Player player = mock(Player.class);
        when(player.isOp()).thenReturn(false);
        return player;
    }

    private static Player operator() {
        Player player = mock(Player.class);
        when(player.isOp()).thenReturn(true);
        return player;
    }
}
