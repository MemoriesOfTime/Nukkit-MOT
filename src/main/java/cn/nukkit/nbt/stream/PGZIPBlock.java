package cn.nukkit.nbt.stream;

import java.io.ByteArrayOutputStream;
import java.util.concurrent.Callable;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;

public class PGZIPBlock implements Callable<byte[]> {

    private static final ThreadLocal<PGZIPState> SHARED_STATE = ThreadLocal.withInitial(PGZIPState::new);

    private final PGZIPOutputStream parent;

    public PGZIPBlock(final PGZIPOutputStream parent) {
        this.parent = parent;
        this.STATE = SHARED_STATE;
    }

    /**
     * Shared static ThreadLocal so per-block instances never leak entries or native Deflaters
     * into worker thread-local maps.
     */
    protected final ThreadLocal<PGZIPState> STATE;
    public static final int SIZE = 65536; // 64 * 1024
    protected final byte[] in = new byte[SIZE];
    protected int in_length = 0;

    @Override
    public byte[] call() throws Exception {
        if (parent.usesDefaultDeflater()) {
            PGZIPState state = STATE.get();
            state.prepare(parent.getLevel(), parent.getStrategy());
            state.str.write(in, 0, in_length);
            state.str.flush();
            return state.buf.toByteArray();
        }
        Deflater def = parent.newDeflater();
        try {
            ByteArrayOutputStream buf = new ByteArrayOutputStream(Math.max(1024, in_length));
            DeflaterOutputStream str = PGZIPOutputStream.newDeflaterOutputStream(buf, def);
            str.write(in, 0, in_length);
            str.flush();
            return buf.toByteArray();
        } finally {
            def.end();
        }
    }

    @Override
    public String toString() {
        return "Block" + '(' + in_length + '/' + in.length + " bytes)";
    }
}
