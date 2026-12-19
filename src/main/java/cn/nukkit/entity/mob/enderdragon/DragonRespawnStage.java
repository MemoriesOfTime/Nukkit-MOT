package cn.nukkit.entity.mob.enderdragon;

enum DragonRespawnStage {
    START(1),
    PREPARING_TO_SUMMON_PILLARS(100),
    SUMMONING_PILLARS(400),
    SUMMONING_DRAGON(100),
    END(0);

    final int duration;

    DragonRespawnStage(int duration) {
        this.duration = duration;
    }

    DragonRespawnStage next() {
        return this == END ? END : values()[ordinal() + 1];
    }
}
