package cn.nukkit.utils.serverconfig;

import eu.okaeri.configs.ConfigManager;
import eu.okaeri.configs.yaml.snakeyaml.YamlSnakeYamlConfigurer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies that ConfigComments localizes comments on nested sub-config fields
 * (e.g. NetworkSettings.netherNetSettings) through a real create-apply-save round trip.
 */
class ConfigCommentsTest {

    @TempDir
    Path tempDir;

    @Test
    void appliesChineseCommentsToNestedSubConfig() throws IOException {
        String yaml = saveWithComments("chs");

        assertTrue(yaml.contains("NetherNet (WebRTC) 传输设置"), "nested section header should be localized");
        assertTrue(yaml.contains("默认与 RakNet 并行启用"), "nested enabled field should be localized");
        assertTrue(yaml.contains("运营者身份 PEM 文件"), "nested identity-file field should be localized");
        assertFalse(yaml.contains("Operator identity PEM file"), "English annotation fallback should not leak through");
        assertTrue(yaml.contains("为选择启用的异步任务使用虚拟线程"), "virtual-threads comment should be localized");
        assertTrue(yaml.contains("启用客户端区块缓存（blob 哈希"), "client cache field should be localized");
        assertTrue(yaml.contains("启用子区块按需拉取"), "sub-chunk pull field should be localized");
        assertFalse(yaml.contains("requires client support"), "chunk cache English fallback should not leak through");
        assertTrue(yaml.contains("启用玩家移动碰撞校验"));
        assertTrue(yaml.contains("movement-collision-check: true"), "collision gate defaults on in generated config");
        assertTrue(yaml.contains("允许玩家重新编辑告示牌"));
        assertTrue(yaml.contains("vanilla-sign-behavior: false"));
    }

    @Test
    void appliesEnglishCommentsToNestedSubConfig() throws IOException {
        String yaml = saveWithComments("eng");

        assertTrue(yaml.contains("NetherNet (WebRTC) transport settings, runs alongside RakNet"), "nested section header should resolve from eng properties");
        assertTrue(yaml.contains("Extra ICE STUN/TURN servers"), "nested ice-servers field should resolve from eng properties");
        assertTrue(yaml.contains("Use virtual threads for opt-in async tasks"), "virtual-threads comment should resolve from eng properties");
        assertTrue(yaml.contains("Enable client chunk cache (blob hashes"), "client cache field should resolve from eng properties");
        assertTrue(yaml.contains("Enable sub-chunk request pull mode"), "sub-chunk pull field should resolve from eng properties");
        assertTrue(yaml.contains("Enable player movement collision checks"));
    }

    @Test
    void existingConfigsKeepLegacySignBehaviorUntilExplicitlyEnabled() throws IOException {
        Path file = tempDir.resolve("nukkit-mot.yml");
        Files.writeString(file, "game-feature-settings:\n  vanilla-armor-reduction: false\n");
        ServerConfig config = createConfig(file);
        config.load(true);
        assertFalse(config.gameFeatureSettings().vanillaSignBehavior());
        assertFalse(config.gameFeatureSettings().vanillaArmorReduction());

        Files.writeString(file, "game-feature-settings:\n  vanilla-sign-behavior: true\n");
        config.load(true);
        assertTrue(config.gameFeatureSettings().vanillaSignBehavior());
    }

    private ServerConfig createConfig(Path file) {
        return ConfigManager.create(ServerConfig.class, (it) -> it.configure(opt -> {
            opt.configurer(new YamlSnakeYamlConfigurer());
            opt.bindFile(file.toFile());
            opt.removeOrphans(true);
        }));
    }

    private String saveWithComments(String lang) throws IOException {
        Path file = tempDir.resolve("nukkit-mot-" + lang + ".yml");
        ServerConfig config = createConfig(file);
        ConfigComments.apply(config, lang);
        config.save();
        return Files.readString(file, StandardCharsets.UTF_8);
    }
}
