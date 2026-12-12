package cn.nukkit.utils;

import cn.nukkit.Server;
import cn.nukkit.lang.BaseLang;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import lombok.extern.log4j.Log4j2;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Downloads vanilla block palettes ({@code vanilla_palette_*.nbt}) from the official mirrors
 * ({@code https://bin-data.nkmot.com/} global, {@code https://bin-data.nukkit-mot.com/} China;
 * backed by {@code MemoriesOfTime/Bin_Data}). The mirrors serve identical, SHA-256-verified files.
 * <p>
 * The small {@code palettes.json} manifest is fetched from every mirror concurrently and the
 * first <em>valid</em> response wins, so each server automatically picks the mirror that is
 * reachable and fast from its region. The China domain may be NXDOMAIN outside China; such a
 * failed branch loses in milliseconds without affecting the global mirror. The winning mirror
 * serves the rest of the run, and individual files retry on the other mirrors when a download or
 * hash check fails.
 * <p>
 * The mirror serves both individual {@code .nbt} files and a {@code palettes.zip} bundle
 * (~2.6 MB). A {@code palettes.json} manifest lists the bundle's size/SHA-256 and every
 * member's size/SHA-256. This class picks the cheaper path per run: fetch files individually
 * when only a few are missing, otherwise pull and extract the bundle (then delete it).
 * Idempotent and safe to run on every startup.
 * <p>
 * HTTP transport is handled by {@link HttpUtils}.
 * <p>
 * 日志文案经 BaseLang 本地化（lang.ini 键前缀 {@code nukkit.palette.*}）。
 * Log messages are localized via the server's {@link BaseLang} (lang.ini prefix {@code nukkit.palette.*}).
 */
@Log4j2
public final class VanillaPaletteDownloader {

    /** Mirror base URLs raced on startup; order carries no priority. */
    private static final List<String> MIRRORS = List.of(
            "https://bin-data.nkmot.com/",       // 全球镜像：Cloudflare → GitHub / global mirror
            "https://bin-data.nukkit-mot.com/"); // 中国镜像：腾讯 EdgeOne，仅中国解析 / China-only mirror

    /** Upstream GitHub repo backing the mirror; users can download the bundle manually from here. */
    public static final String SOURCE_REPO_URL = "https://github.com/MemoriesOfTime/Bin_Data";

    private static final String MANIFEST_FILE = "palettes.json";

    /** Above this many missing files, the bundle beats individual requests. */
    private static final int INCREMENTAL_THRESHOLD = 5;

    /** 无 Server 上下文（单元测试）时的英文兜底 / English fallback when no server is running. */
    private static volatile BaseLang fallbackLang;

    private VanillaPaletteDownloader() {
    }

    private static BaseLang getLang() {
        Server server = Server.getInstance();
        if (server != null) {
            return server.getLanguage();
        }
        BaseLang lang = fallbackLang;
        if (lang == null) {
            fallbackLang = lang = new BaseLang("eng");
        }
        return lang;
    }

    /**
     * Ensure {@code binDir} holds a complete, verified set of vanilla palettes matching the
     * remote manifest. Downloads only what is missing or fails verification.
     *
     * @param binDir local {@code bin/} directory (must exist)
     * @return a summary of the run, never {@code null}
     */
    public static Result downloadMissing(Path binDir) {
        return downloadMissing(binDir, MIRRORS);
    }

    /**
     * Testable entry point with an explicit mirror list.
     *
     * @param binDir  local {@code bin/} directory (must exist)
     * @param mirrors mirror base URLs, raced for the manifest and used as mutual fallbacks
     * @return a summary of the run, never {@code null}
     */
    static Result downloadMissing(Path binDir, List<String> mirrors) {
        logDownloadIntro();
        try {
            Selected selected = fetchManifest(mirrors);
            MirrorPlan plan = new MirrorPlan(selected.baseUrl(), mirrors);
            return processManifest(binDir, selected.manifest(), plan);
        } catch (Exception e) {
            Throwable cause = e instanceof ExecutionException && e.getCause() != null ? e.getCause() : e;
            String attempted = String.join(", ", mirrors.stream().map(mirror -> mirror + MANIFEST_FILE).toList());
            log.warn(getLang().translateString("nukkit.palette.downloadFailed", new String[]{attempted, cause.toString()}));
            return new Result(0, 0, 0, false);
        }
    }

    /**
     * 并发请求所有镜像，首个返回有效 manifest 的镜像胜出，其余请求取消。
     * 失败/超时/返回垃圾的镜像只是落败——中国域名在境外不解析，毫秒级失败，不影响全球镜像。
     * <p>
     * Race all mirrors for the manifest; the first 200 response carrying a valid manifest wins and
     * the remaining requests are cancelled. A mirror that fails, times out, or returns garbage
     * simply loses (the China domain may be NXDOMAIN outside China, which fails in milliseconds).
     */
    private static Selected fetchManifest(List<String> mirrors) throws Exception {
        if (mirrors.isEmpty()) {
            throw new IOException("No palette mirrors configured");
        }
        CompletableFuture<Selected> winner = new CompletableFuture<>();
        AtomicInteger pending = new AtomicInteger(mirrors.size());
        List<CompletableFuture<String>> fetches = new ArrayList<>(mirrors.size());
        for (String base : mirrors) {
            CompletableFuture<String> fetch = HttpUtils.fetchStringAsync(base + MANIFEST_FILE);
            fetches.add(fetch);
            fetch.whenComplete((body, error) -> {
                if (error != null) {
                    if (pending.decrementAndGet() == 0) {
                        winner.completeExceptionally(error);
                    }
                    return;
                }
                try {
                    winner.complete(new Selected(base, parseMirrorManifest(body, base)));
                } catch (RuntimeException e) {
                    if (pending.decrementAndGet() == 0) {
                        winner.completeExceptionally(e);
                    }
                }
            });
        }
        try {
            return winner.get();
        } finally {
            for (CompletableFuture<String> fetch : fetches) {
                fetch.cancel(true);
            }
        }
    }

    /** 200 + 错误内容不能赢得竞速 / A mirror returning HTTP 200 with a wrong body must not win. */
    private static JsonObject parseMirrorManifest(String body, String base) {
        try {
            JsonObject manifest = JsonParser.parseString(body).getAsJsonObject();
            if (!manifest.has("zip") || parseMembers(manifest).isEmpty()) {
                throw new IllegalArgumentException("missing palette entries or the 'zip' bundle");
            }
            return manifest;
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("Invalid manifest from " + base + ": " + e.getMessage(), e);
        }
    }

    private static void logDownloadIntro() {
        for (String line : getLang().translateString("nukkit.palette.manualHint", SOURCE_REPO_URL).replace("\\n", "\n").split("\n")) {
            log.info(line);
        }
    }

    private static Result processManifest(Path binDir, JsonObject manifest, MirrorPlan plan) {
        List<Artifact> members = parseMembers(manifest);
        if (members.isEmpty()) {
            log.warn(getLang().translateString("nukkit.palette.manifestInvalid"));
            return new Result(0, 0, 0, false);
        }

        List<Artifact> missing = new ArrayList<>();
        for (Artifact member : members) {
            if (!verify(binDir.resolve(member.file()), member.sha256(), member.size())) {
                missing.add(member);
            }
        }
        return download(binDir, new Manifest(manifest, members, missing), plan);
    }

    private static Result download(Path binDir, Manifest manifest, MirrorPlan plan) {
        List<Artifact> members = manifest.members();
        List<Artifact> missing = manifest.missing();
        int present = members.size() - missing.size();

        if (missing.isEmpty()) {
            log.info(getLang().translateString("nukkit.palette.summary", 0, present, 0, members.size()));
            return new Result(0, present, 0, true);
        }
        if (missing.size() <= INCREMENTAL_THRESHOLD) {
            return downloadFilesIndividually(binDir, missing, members.size(), plan);
        }
        return downloadBundleAndExtract(binDir, manifest, plan);
    }

    private static Result downloadBundleAndExtract(Path binDir, Manifest manifest, MirrorPlan plan) {
        List<Artifact> missing = manifest.missing();
        int present = manifest.members().size() - missing.size();

        Artifact bundle;
        try {
            bundle = parseBundle(manifest.json());
        } catch (Exception e) {
            log.warn(getLang().translateString("nukkit.palette.manifestInvalid"));
            return new Result(0, present, missing.size(), true);
        }

        Path bundlePath = binDir.resolve(bundle.file());
        log.info(getLang().translateString("nukkit.palette.bundleDownloading", missing.size(), manifest.members().size(), formatBytes(bundle.size())));
        try {
            downloadBundle(bundlePath, bundle, plan);
        } catch (Exception e) {
            log.warn(getLang().translateString("nukkit.palette.downloadFailed", new String[]{plan.primary() + bundle.file(), e.toString()}));
            return new Result(0, present, missing.size(), true);
        }

        try {
            return extractMembers(binDir, bundlePath, missing, manifest.members().size(), present);
        } finally {
            tryDelete(bundlePath);
        }
    }

    private static List<Artifact> parseMembers(JsonObject manifest) {
        List<Artifact> members = new ArrayList<>();
        if (!manifest.has("palettes")) {
            return members;
        }
        for (JsonElement element : manifest.getAsJsonArray("palettes")) {
            JsonObject entry = element.getAsJsonObject();
            String file = entry.get("file").getAsString();
            int size = entry.get("size").getAsInt();
            String sha256 = entry.get("sha256").getAsString();
            members.add(new Artifact(file, sha256, size));
        }
        return members;
    }

    private static Artifact parseBundle(JsonObject manifest) {
        JsonObject zip = manifest.getAsJsonObject("zip");
        String file = zip.get("file").getAsString();
        long size = zip.get("size").getAsLong();
        String sha256 = zip.get("sha256").getAsString();
        return new Artifact(file, sha256, size);
    }

    private static void downloadBundle(Path bundlePath, Artifact bundle, MirrorPlan plan)
            throws Exception {
        Path temp = bundlePath.resolveSibling(bundlePath.getFileName().toString() + ".part");
        try {
            downloadVerified(bundle, temp, plan);
            Files.move(temp, bundlePath, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            tryDelete(temp);
        }
    }

    private static Result downloadFilesIndividually(Path binDir, List<Artifact> missing, int total, MirrorPlan plan) {
        int downloaded = 0;
        int failed = 0;
        int index = 0;
        for (Artifact member : missing) {
            log.info(getLang().translateString("nukkit.palette.fileDownloading", ++index, missing.size(), member.file()));
            Path target = binDir.resolve(member.file());
            Path temp = target.resolveSibling(target.getFileName().toString() + ".part");
            try {
                downloadVerified(member, temp, plan);
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                downloaded++;
            } catch (Exception e) {
                log.warn(getLang().translateString("nukkit.palette.fileFailed", new String[]{member.file(), e.toString()}));
                failed++;
            } finally {
                tryDelete(temp);
            }
        }

        int present = total - missing.size();
        log.info(getLang().translateString("nukkit.palette.summary", downloaded, present, failed, total));
        return new Result(downloaded, present, failed, true);
    }

    /**
     * Download one artifact from {@link MirrorPlan#primary()}, retrying on the other mirrors when
     * the request or the size/SHA-256 check fails. The scratch file is deleted before every attempt
     * so a stale {@code .part} can never pollute a retry.
     *
     * @param artifact expected file name, size and SHA-256 from the manifest
     * @param temp     scratch file the response body is written to
     * @param plan     winning mirror first, then the remaining mirrors as fallbacks
     */
    private static void downloadVerified(Artifact artifact, Path temp, MirrorPlan plan) throws Exception {
        List<String> candidates = new ArrayList<>(plan.all().size());
        candidates.add(plan.primary());
        for (String mirror : plan.all()) {
            if (!mirror.equals(plan.primary())) {
                candidates.add(mirror);
            }
        }

        Exception last = null;
        for (String mirror : candidates) {
            try {
                Files.deleteIfExists(temp);
                HttpUtils.downloadFile(mirror + artifact.file(), temp);
                if (!verify(temp, artifact.sha256(), artifact.size())) {
                    throw new IOException("SHA-256/size verification failed");
                }
                return;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw e;
            } catch (Exception e) {
                last = e;
            }
        }
        throw last != null ? last : new IOException("No mirror could download " + artifact.file());
    }

    private static Result extractMembers(Path binDir, Path bundlePath,
                                         List<Artifact> missing, int total, int present) {
        Map<String, Artifact> byFile = new HashMap<>(missing.size() * 2);
        for (Artifact member : missing) {
            byFile.put(member.file(), member);
        }

        int downloaded = 0;
        int failed = 0;
        int processed = 0;

        try (InputStream raw = Files.newInputStream(bundlePath);
             ZipInputStream zip = new ZipInputStream(raw)) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (entry.isDirectory()) {
                    continue;
                }
                Artifact member = byFile.get(entry.getName());
                if (member == null) {
                    continue;
                }
                processed++;

                Path target = binDir.resolve(member.file());
                Path temp = target.resolveSibling(target.getFileName().toString() + ".part");
                try {
                    writeAndVerify(zip, temp, member.sha256(), member.size());
                    Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                    downloaded++;
                } catch (Exception e) {
                    log.warn(getLang().translateString("nukkit.palette.extractFailed", new String[]{member.file(), e.toString()}));
                    failed++;
                    Files.deleteIfExists(temp);
                }
            }
        } catch (IOException e) {
            log.warn(getLang().translateString("nukkit.palette.bundleInvalid", e.toString()));
        }

        if (processed < missing.size()) {
            int absent = missing.size() - processed;
            log.warn(getLang().translateString("nukkit.palette.bundleInvalid", "zip lacks " + absent + " expected entries"));
            failed += absent;
        }

        log.info(getLang().translateString("nukkit.palette.summary", downloaded, present, failed, total));
        return new Result(downloaded, present, failed, true);
    }

    private static void tryDelete(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException e) {
            log.warn(getLang().translateString("nukkit.palette.deleteFailed", path, e.toString()));
        }
    }

    private static void writeAndVerify(InputStream zip, Path temp, String expectedSha256, long expectedSize)
            throws IOException {
        MessageDigest digest = newSha256();
        long written = 0;
        try (var out = Files.newOutputStream(temp)) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = zip.read(buffer)) != -1) {
                out.write(buffer, 0, read);
                digest.update(buffer, 0, read);
                written += read;
            }
        }
        if (written != expectedSize) {
            throw new IOException("Size mismatch: expected " + expectedSize + ", got " + written);
        }
        String actual = HexFormat.of().formatHex(digest.digest());
        if (!actual.equalsIgnoreCase(expectedSha256)) {
            throw new IOException("SHA-256 mismatch: expected " + expectedSha256 + ", got " + actual);
        }
    }

    /**
     * Verify {@code file} exists, matches {@code expectedSize} bytes, and has the given SHA-256.
     *
     * @return {@code true} if present and matching, {@code false} otherwise
     */
    static boolean verify(Path file, String expectedSha256, long expectedSize) {
        if (!Files.isRegularFile(file)) {
            return false;
        }
        try {
            if (Files.size(file) != expectedSize) {
                return false;
            }
            return sha256(file).equalsIgnoreCase(expectedSha256);
        } catch (IOException e) {
            return false;
        }
    }

    private static String sha256(Path file) throws IOException {
        MessageDigest digest = newSha256();
        try (InputStream in = Files.newInputStream(file)) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) {
                digest.update(buffer, 0, read);
            }
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private static MessageDigest newSha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError("SHA-256 unavailable", e);
        }
    }

    /** Human-readable byte size, e.g. {@code "2.6 MB"}. */
    private static String formatBytes(long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        }
        double kb = bytes / 1024.0;
        if (kb < 1024) {
            return String.format(java.util.Locale.ROOT, "%.1f KB", kb);
        }
        return String.format(java.util.Locale.ROOT, "%.1f MB", kb / 1024.0);
    }

    /** A manifest entry: file name relative to a mirror, expected SHA-256 and size in bytes. */
    private record Artifact(String file, String sha256, long size) {
    }

    /** Parsed manifest plus the members still missing locally. */
    private record Manifest(JsonObject json, List<Artifact> members, List<Artifact> missing) {
    }

    /** The winning mirror and every configured mirror (used as fallbacks). */
    private record MirrorPlan(String primary, List<String> all) {
    }

    /** The winning mirror and the manifest it served. */
    private record Selected(String baseUrl, JsonObject manifest) {
    }

    /**
     * Summary of a download run.
     *
     * @param downloaded number of palettes newly fetched and verified
     * @param skipped    number of palettes already present and valid
     * @param failed     number of palettes that could not be downloaded or verified
     * @param manifestOk whether the manifest was successfully fetched
     */
    public record Result(int downloaded, int skipped, int failed, boolean manifestOk) {
    }
}
