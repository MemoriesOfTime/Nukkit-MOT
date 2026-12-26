package cn.nukkit.command;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 校验内置命令引用的语言键在全部语言文件中都存在，避免命令列表或反馈显示原始键名。
 * <p>
 * Guards that language keys referenced by built-in commands exist in every bundled {@code lang.ini},
 * so a missing entry cannot surface as a raw key in the command list or command feedback.
 */
class CommandLanguageKeysTest {

    private static final String[] LANGUAGES = {"eng", "chs", "deu", "jpn", "rus", "vie"};

    /** 命令构造函数中的描述与用法键 */
    private static final Pattern CONSTRUCTOR_KEYS =
            Pattern.compile("super\\(\\s*name\\s*,\\s*\"([^\"]+)\"(?:\\s*,\\s*\"([^\"]+)\")?");

    /** 反馈调用中的消息键字面量 */
    private static final Pattern FEEDBACK_KEY =
            Pattern.compile("\\b(?:addSuccess|addError|addMessage|error|new CommandOutputMessage|new TranslationContainer)\\(\\s*\"([^\"]+)\"");

    @Test
    void referencedKeysExistInEveryLanguage() throws IOException {
        Path repo = findRepoRoot();
        Map<String, String> referenced = collectReferencedKeys(repo.resolve("src/main/java/cn/nukkit/command"));
        Map<String, Map<String, String>> languages = loadLanguages(repo);

        List<String> missing = new ArrayList<>();
        languages.forEach((language, entries) -> referenced.forEach((key, origin) -> {
            if (!entries.containsKey(key)) {
                missing.add(language + ": " + key + "  <- " + origin);
            }
        }));
        missing.sort(String::compareTo);

        assertTrue(missing.isEmpty(), () -> "以下语言文件缺少命令引用的文本键 / Missing command language keys:\n"
                + String.join("\n", missing));
    }

    private static Map<String, String> collectReferencedKeys(Path commandDir) throws IOException {
        Map<String, String> keys = new LinkedHashMap<>();
        try (Stream<Path> files = Files.walk(commandDir)) {
            for (Path file : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                List<String> lines = Files.readAllLines(file);
                for (int i = 0; i < lines.size(); i++) {
                    String origin = commandDir.relativize(file) + ":" + (i + 1);
                    Matcher constructor = CONSTRUCTOR_KEYS.matcher(lines.get(i));
                    if (constructor.find()) {
                        addKey(keys, constructor.group(1), origin);
                        addKey(keys, constructor.group(2), origin);
                    }
                    Matcher feedback = FEEDBACK_KEY.matcher(lines.get(i));
                    while (feedback.find()) {
                        addKey(keys, feedback.group(1), origin);
                    }
                }
            }
        }
        return keys;
    }

    private static void addKey(Map<String, String> keys, String literal, String origin) {
        String key = normalize(literal);
        if (key != null) {
            keys.putIfAbsent(key, origin);
        }
    }

    /**
     * 只保留形如 {@code %prefix.key} 的字面量：去掉前缀，跳过纯文本和拼接前缀；
     * 保留首尾空白，使 {@code "key "} 这类笔误无法命中语言文件。
     * <p>
     * Keeps only key-shaped literals such as {@code %prefix.key}: strips the {@code %} marker and
     * skips plain text plus concatenation prefixes. Leading/trailing whitespace is preserved so a
     * typo like {@code "key "} cannot match a language entry.
     */
    private static String normalize(String literal) {
        if (literal == null) {
            return null;
        }
        String key = literal.startsWith("%") ? literal.substring(1) : literal;
        if (!key.contains(".") || key.endsWith(".") || key.strip().indexOf(' ') >= 0) {
            return null;
        }
        return key;
    }

    private static Map<String, Map<String, String>> loadLanguages(Path repo) throws IOException {
        Map<String, Map<String, String>> result = new LinkedHashMap<>();
        for (String language : LANGUAGES) {
            Map<String, String> entries = new LinkedHashMap<>();
            for (String line : Files.readAllLines(repo.resolve("src/main/resources/lang/" + language + "/lang.ini"))) {
                line = line.trim();
                if (line.isEmpty() || line.charAt(0) == '#') {
                    continue;
                }
                int separator = line.indexOf('=');
                if (separator > 0) {
                    entries.put(line.substring(0, separator), line.substring(separator + 1));
                }
            }
            result.put(language, entries);
        }
        return result;
    }

    private static Path findRepoRoot() {
        Path current = Path.of(".").toAbsolutePath();
        while (current != null) {
            if (Files.isDirectory(current.resolve("src/main/resources/lang"))) {
                return current;
            }
            current = current.getParent();
        }
        throw new IllegalStateException("找不到仓库根目录 / Repository root not found");
    }
}
