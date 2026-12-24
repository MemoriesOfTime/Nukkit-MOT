package cn.nukkit.utils.nativeaccel;

import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Multi-Release JAR swap point for {@code libnukkit_native}.
 * <p>
 * On Java 22+ packaged in a Multi-Release JAR, the JVM automatically loads
 * {@code META-INF/versions/22/cn/nukkit/utils/nativeaccel/NukkitNativePlatform.class}.
 * On Java 17-21 this base class returns {@code null} (graceful pure-Java fallback).
 * When running from an exploded {@code target/classes} directory under Java 22+ (e.g. Maven Surefire),
 * this fallback loads the versioned {@code NukkitNativeFfm} class directly from {@code META-INF/versions/22}.
 */
final class NukkitNativePlatform {

    private static final String VERSIONED_IMPL = "cn.nukkit.utils.nativeaccel.NukkitNativeFfm";
    private static final String VERSIONED_RESOURCE = "META-INF/versions/22/cn/nukkit/utils/nativeaccel/NukkitNativeFfm.class";

    private NukkitNativePlatform() {
    }

    static NukkitNativeBackend tryLoad(StringBuilder diagnostic) {
        if (Runtime.version().feature() < 22) {
            diagnostic.append("JVM ").append(Runtime.version().feature()).append(" < 22");
            return null;
        }
        // Exploded classes directory fallback (Surefire / IDE without MR-JAR dispatch)
        try {
            URL res = NukkitNativePlatform.class.getClassLoader().getResource(VERSIONED_RESOURCE);
            if (res == null || !"file".equalsIgnoreCase(res.getProtocol())) {
                diagnostic.append("MR-JAR versions/22 not active on classpath");
                return null;
            }
            Path classPath = Path.of(res.toURI());
            Path v22Root = classPath.getParent().getParent().getParent().getParent().getParent();
            if (!Files.isDirectory(v22Root)) {
                diagnostic.append("versions/22 directory not found");
                return null;
            }
            URLClassLoader loader = new URLClassLoader(
                    new URL[]{v22Root.toUri().toURL()},
                    NukkitNativePlatform.class.getClassLoader());
            Class<?> implClass = loader.loadClass(VERSIONED_IMPL);
            Object instance = implClass.getConstructor().newInstance();
            if (instance instanceof NukkitNativeBackend backend) {
                return backend;
            }
            diagnostic.append("unexpected backend type: ").append(implClass.getName());
            return null;
        } catch (Throwable t) {
            Throwable cause = t.getCause() != null ? t.getCause() : t;
            diagnostic.append(cause.getClass().getSimpleName()).append(": ").append(cause.getMessage());
            return null;
        }
    }
}
