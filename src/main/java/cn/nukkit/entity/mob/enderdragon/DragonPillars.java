package cn.nukkit.entity.mob.enderdragon;

import cn.nukkit.block.Block;
import cn.nukkit.entity.Entity;
import cn.nukkit.entity.item.EntityEndCrystal;
import cn.nukkit.level.Explosion;
import cn.nukkit.level.Level;
import cn.nukkit.level.Position;
import cn.nukkit.level.format.FullChunk;
import cn.nukkit.level.generator.populator.impl.PopulatorEndObsidianPillar;
import cn.nukkit.level.generator.populator.impl.PopulatorEndObsidianPillar.ObsidianPillar;
import cn.nukkit.math.BlockVector3;
import cn.nukkit.math.Vector3;

final class DragonPillars {
    private final Level level;
    private final ObsidianPillar[] pillars;

    DragonPillars(Level level) {
        this.level = level;
        this.pillars = ObsidianPillar.getObsidianPillars(level.getSeed());
    }

    void populate(FullChunk chunk) {
        for (ObsidianPillar pillar : this.pillars) {
            int x = pillar.getCenterX();
            int z = pillar.getCenterZ();
            if (x >> 4 == chunk.getX() && z >> 4 == chunk.getZ()
                    && this.level.getBlockIdAt(x, pillar.getHeight(), z) == Block.BEDROCK) {
                this.spawnCrystal(pillar, chunk, false);
            }
        }
    }

    int countCrystals() {
        int count = 0;
        for (ObsidianPillar pillar : this.pillars) {
            for (Entity entity : this.level.getNearbyEntities(pillar.getTopBox())) {
                if (entity instanceof EntityEndCrystal && entity.isAlive() && !entity.isClosed()) {
                    count++;
                }
            }
        }
        return count;
    }

    boolean hasRespawnCrystal(int index) {
        ObsidianPillar pillar = this.pillars[index];
        for (Entity entity : this.level.getNearbyEntities(pillar.getTopBox())) {
            if (entity instanceof EntityEndCrystal crystal && !crystal.isClosed() && crystal.isAlive()
                    && crystal.invulnerable && isRespawnCrystal(crystal, pillar)) {
                return true;
            }
        }
        return false;
    }

    BlockVector3 crystalPosition(int index) {
        ObsidianPillar pillar = this.pillars[index];
        return new BlockVector3(pillar.getCenterX(), pillar.getHeight() + 1, pillar.getCenterZ());
    }

    void rebuild(int index, boolean explode) {
        ObsidianPillar pillar = this.pillars[index];
        int x = pillar.getCenterX();
        int y = pillar.getHeight();
        int z = pillar.getCenterZ();
        Block cap = explode ? this.level.getBlock(x, y, z) : null;
        for (Entity entity : this.level.getNearbyEntities(pillar.getTopBox())) {
            if (entity instanceof EntityEndCrystal) {
                entity.close();
            }
        }
        for (int dx = -10; dx <= 10; dx++) {
            for (int dz = -10; dz <= 10; dz++) {
                this.clearColumn(x + dx, y, z + dz);
            }
        }
        if (explode) {
            Position center = new Position(x + 0.5, y, z + 0.5, this.level);
            new Explosion(center, 5, cap).explodeB();
        }
        new PopulatorEndObsidianPillar(pillar).place(this.level);
        FullChunk chunk = this.level.getChunk(x >> 4, z >> 4);
        if (chunk != null && chunk.isGenerated() && chunk.isPopulated()) {
            this.spawnCrystal(pillar, chunk, true);
        }
    }

    private void clearColumn(int x, int centerY, int z) {
        for (int y = centerY - 10; y <= centerY + 10; y++) {
            if (this.level.getBlockIdAt(x, y, z) != Block.AIR) {
                this.level.setBlockAt(x, y, z, Block.AIR);
            }
        }
    }

    private void spawnCrystal(ObsidianPillar pillar, FullChunk chunk, boolean invulnerable) {
        Vector3 position = new Vector3(pillar.getCenterX() + 0.5, pillar.getHeight() + 1, pillar.getCenterZ() + 0.5);
        for (Entity entity : this.level.getNearbyEntities(pillar.getTopBox())) {
            if (entity instanceof EntityEndCrystal && !entity.isClosed() && entity.distanceSquared(position) <= 1) {
                return;
            }
        }
        var nbt = Entity.getDefaultNBT(position).putBoolean("ShowBottom", true)
                .putBoolean("Invulnerable", invulnerable).putBoolean(EntityEndCrystal.TAG_RESPAWN_CRYSTAL, invulnerable);
        new EntityEndCrystal(chunk, nbt).spawnToAll();
    }

    void clearRespawnProtection() {
        for (ObsidianPillar pillar : this.pillars) {
            for (Entity entity : this.level.getNearbyEntities(pillar.getTopBox())) {
                if (!(entity instanceof EntityEndCrystal crystal) || !crystal.invulnerable || !isRespawnCrystal(crystal, pillar)) {
                    continue;
                }
                crystal.invulnerable = false;
                crystal.namedTag.putBoolean(EntityEndCrystal.TAG_RESPAWN_CRYSTAL, false);
                // 光束元数据变更会标记区块，只有无光束的旧水晶需要手动标记。
                // Updating beam metadata dirties the chunk. Legacy crystals without a beam need an explicit mark.
                if (!crystal.setBeamTarget(null)) {
                    crystal.chunk.setChanged();
                }
            }
        }
    }

    private static boolean isRespawnCrystal(EntityEndCrystal crystal, ObsidianPillar pillar) {
        if (crystal.namedTag.contains(EntityEndCrystal.TAG_RESPAWN_CRYSTAL)) {
            return crystal.namedTag.getBoolean(EntityEndCrystal.TAG_RESPAWN_CRYSTAL);
        }
        // 旧存档缺少标记，仅匹配柱顶正中的带底座水晶。
        // Legacy saves lack the marker. Match only a crystal with a base at the exact pillar center.
        return crystal.showBase() && crystal.x == pillar.getCenterX() + 0.5
                && crystal.y == pillar.getHeight() + 1 && crystal.z == pillar.getCenterZ() + 0.5;
    }
}
