package cn.nukkit.nbt.stream;

import java.io.ByteArrayOutputStream;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;

public class PGZIPState {

    protected final DeflaterOutputStream str;
    protected final ByteArrayOutputStream buf;
    protected final Deflater def;
    private int level;
    private int strategy;

    PGZIPState() {
        this.level = Deflater.BEST_SPEED;
        this.strategy = Deflater.DEFAULT_STRATEGY;
        this.def = new Deflater(this.level, true);
        this.def.setStrategy(this.strategy);
        this.buf = new ByteArrayOutputStream(PGZIPBlock.SIZE);
        this.str = PGZIPOutputStream.newDeflaterOutputStream(buf, def);
    }

    public PGZIPState(PGZIPOutputStream parent) {
        this.level = parent.getLevel();
        this.strategy = parent.getStrategy();
        this.def = parent.newDeflater();
        this.buf = new ByteArrayOutputStream(PGZIPBlock.SIZE);
        this.str = PGZIPOutputStream.newDeflaterOutputStream(buf, def);
    }

    void prepare(int targetLevel, int targetStrategy) {
        this.def.reset();
        if (this.level != targetLevel) {
            this.def.setLevel(targetLevel);
            this.level = targetLevel;
        }
        if (this.strategy != targetStrategy) {
            this.def.setStrategy(targetStrategy);
            this.strategy = targetStrategy;
        }
        this.buf.reset();
    }
}
