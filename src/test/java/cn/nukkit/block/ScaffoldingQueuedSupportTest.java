package cn.nukkit.block;

import cn.nukkit.MockServer;
import cn.nukkit.item.Item;
import cn.nukkit.level.Level;
import cn.nukkit.math.BlockFace;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.EnumMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class ScaffoldingQueuedSupportTest {
 @BeforeAll static void boot(){MockServer.init();}
 static final class Scaffold extends BlockScaffolding {
  final EnumMap<BlockFace,Block> neighbors=new EnumMap<>(BlockFace.class);
  @Override public Block getSide(BlockFace face){return neighbors.getOrDefault(face,Block.get(Block.AIR));}
  @Override public Block down(){return getSide(BlockFace.DOWN);}
 }
 Scaffold source(){Scaffold s=new Scaffold();s.level=mock(Level.class);s.setStability(7);return s;}
 @Test void restoredSolidSupportSurvivesQueuedBreak(){
  Scaffold s=source();s.neighbors.put(BlockFace.DOWN,Block.get(Block.STONE));
  assertEquals(Level.BLOCK_UPDATE_SCHEDULED,s.onUpdate(Level.BLOCK_UPDATE_SCHEDULED));verify(s.level,never()).useBreakOn(s);assertEquals(0,s.getStability());
 }
 @Test void restoredHorizontalSupportSurvivesQueuedBreak(){
  Scaffold s=source();BlockScaffolding neighbor=new BlockScaffolding();neighbor.setStability(2);s.neighbors.put(BlockFace.EAST,neighbor);
  s.onUpdate(Level.BLOCK_UPDATE_SCHEDULED);verify(s.level,never()).useBreakOn(s);assertEquals(3,s.getStability());
 }
 @Test void stillUnsupportedSourceBreaksOnce(){Scaffold s=source();s.onUpdate(Level.BLOCK_UPDATE_SCHEDULED);verify(s.level,times(1)).useBreakOn(s);}
 @Test void excessiveHorizontalDistanceStillBreaks(){
  Scaffold s=source();BlockScaffolding neighbor=new BlockScaffolding();neighbor.setStability(6);s.neighbors.put(BlockFace.WEST,neighbor);
  s.onUpdate(Level.BLOCK_UPDATE_SCHEDULED);verify(s.level,times(1)).useBreakOn(s);
 }
 @Test void normalSupportUsesExistingDistanceAndWrite(){
  Scaffold s=source();BlockScaffolding neighbor=new BlockScaffolding();neighbor.setStability(4);s.neighbors.put(BlockFace.DOWN,neighbor);
  s.onUpdate(Level.BLOCK_UPDATE_NORMAL);assertEquals(4,s.getStability());verify(s.level).setBlock(eq(s),eq(s),eq(true),eq(true));verify(s.level,never()).useBreakOn(s);
 }
 @Test void sideSupportedScaffoldingGetsBottomBit(){
  Scaffold s=source();BlockScaffolding neighbor=new BlockScaffolding();neighbor.setStability(2);s.neighbors.put(BlockFace.EAST,neighbor);
  s.onUpdate(Level.BLOCK_UPDATE_NORMAL);assertEquals(3,s.getStability());assertEquals(0x10,s.getDamage()&0x10);
 }
 @Test void scaffoldingBelowClearsBottomBit(){
  Scaffold s=source();s.setDamage(0x18);BlockScaffolding neighbor=new BlockScaffolding();neighbor.setStability(2);s.neighbors.put(BlockFace.DOWN,neighbor);
  s.onUpdate(Level.BLOCK_UPDATE_NORMAL);assertEquals(0,s.getDamage()&0x10);
 }
 @Test void placementComputesBottomBit(){
  Scaffold s=source();BlockScaffolding neighbor=new BlockScaffolding();neighbor.setStability(2);s.neighbors.put(BlockFace.EAST,neighbor);
  s.place(mock(Item.class),s,Block.get(Block.STONE),BlockFace.UP,0,0,0,null);
  assertEquals(0x18,s.getDamage());
 }
}
