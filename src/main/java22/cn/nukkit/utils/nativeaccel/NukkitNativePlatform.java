package cn.nukkit.utils.nativeaccel;

/**
 * Multi-Release JAR Java 22+ override of {@link NukkitNativePlatform}.
 * Directly instantiates the FFM-backed {@link NukkitNativeFfm} implementation.
 */
final class NukkitNativePlatform {

    private NukkitNativePlatform() {
    }

    static NukkitNativeBackend tryLoad(StringBuilder diagnostic) {
        try {
            return new NukkitNativeFfm();
        } catch (Throwable t) {
            Throwable cause = t.getCause() != null ? t.getCause() : t;
            diagnostic.append(cause.getClass().getSimpleName()).append(": ").append(cause.getMessage());
            return null;
        }
    }
}
