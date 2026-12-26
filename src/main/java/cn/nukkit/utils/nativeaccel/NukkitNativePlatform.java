package cn.nukkit.utils.nativeaccel;

import java.io.IOException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Multi-Release JAR swap point for {@code libnukkit_native}.
 * <p>
 * On Java 22+ packaged in a Multi-Release JAR, the JVM automatically loads
 * {@code META-INF/versions/22/cn/nukkit/utils/nativeaccel/NukkitNativePlatform.class}.
 * On Java 17-21 this base class returns {@code null} (graceful pure-Java fallback).
 * When running from an exploded {@code target/classes} directory under Java 22+ (e.g. Maven Surefire),
 * this fallback reads the versioned {@code NukkitNativeFfm*.class} bytecodes into memory with zero
 * retained file handles.
 */
final class NukkitNativePlatform {

    private static final String PKG_PREFIX = "cn.nukkit.utils.nativeaccel.";
    private static final String VERSIONED_IMPL = PKG_PREFIX + "NukkitNativeFfm";
    private static final String VERSIONED_RESOURCE = "META-INF/versions/22/cn/nukkit/utils/nativeaccel/NukkitNativeFfm.class";

    private NukkitNativePlatform() {
    }

    static NukkitNativeBackend tryLoad(StringBuilder diagnostic) {
        if (Runtime.version().feature() < 22) {
            diagnostic.append("JVM ").append(Runtime.version().feature()).append(" < 22");
            return null;
        }
        try {
            URL res = NukkitNativePlatform.class.getClassLoader().getResource(VERSIONED_RESOURCE);
            if (res == null || !"file".equalsIgnoreCase(res.getProtocol())) {
                diagnostic.append("MR-JAR versions/22 not active on classpath");
                return null;
            }
            Path classPath = Path.of(res.toURI());
            Path pkgDir = classPath.getParent();
            if (pkgDir == null || !Files.isDirectory(pkgDir)) {
                diagnostic.append("versions/22 package directory not found");
                return null;
            }
            Map<String, byte[]> classBytes = new HashMap<>();
            try (Stream<Path> files = Files.list(pkgDir)) {
                files.forEach(p -> {
                    String fn = p.getFileName().toString();
                    if (fn.startsWith("NukkitNativeFfm") && fn.endsWith(".class") && Files.isRegularFile(p)) {
                        try {
                            String binaryName = PKG_PREFIX + fn.substring(0, fn.length() - ".class".length());
                            classBytes.put(binaryName, Files.readAllBytes(p));
                        } catch (IOException ignored) {
                        }
                    }
                });
            }
            if (!classBytes.containsKey(VERSIONED_IMPL)) {
                diagnostic.append("NukkitNativeFfm bytecode missing");
                return null;
            }
            ClassLoader memLoader = new ClassLoader(NukkitNativePlatform.class.getClassLoader()) {
                @Override
                protected Class<?> findClass(String name) throws ClassNotFoundException {
                    byte[] bytes = classBytes.get(name);
                    if (bytes == null) {
                        throw new ClassNotFoundException(name);
                    }
                    return defineClass(name, bytes, 0, bytes.length);
                }
            };
            Class<?> implClass = memLoader.loadClass(VERSIONED_IMPL);
            var ctor = implClass.getDeclaredConstructor();
            ctor.setAccessible(true);
            Object instance = ctor.newInstance();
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
