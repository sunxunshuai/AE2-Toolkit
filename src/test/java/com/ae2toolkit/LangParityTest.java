package com.ae2toolkit;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 校验 zh_cn.json 与 en_us.json 的语言键完全一致、无空值，
 * 并扫描 src/main/java 中所有字面量语言键（ae2toolkit.* / config.jade.plugin_ae2toolkit.*），
 * 确保没有任何代码引用了缺失的语言键。
 */
class LangParityTest {
    private static final Pattern LANG_KEY_LITERAL = Pattern.compile(
            "\"((?:ae2toolkit|item\\.ae2toolkit|itemGroup\\.ae2toolkit|config\\.jade\\.plugin_ae2toolkit)(?:\\.[a-z0-9_]+)+)\""
    );

    @Test
    void zhCnAndEnUsHaveIdenticalKeys() throws Exception {
        JsonObject zh = loadLang("/assets/ae2toolkit/lang/zh_cn.json");
        JsonObject en = loadLang("/assets/ae2toolkit/lang/en_us.json");

        Set<String> zhKeys = new TreeSet<>(zh.keySet());
        Set<String> enKeys = new TreeSet<>(en.keySet());

        assertEquals(zhKeys, enKeys, "zh_cn.json and en_us.json must contain identical translation keys");
        assertFalse(zhKeys.isEmpty());
        for (String key : zhKeys) {
            assertFalse(zh.get(key).getAsString().isBlank(), "Empty zh_cn value for " + key);
            assertFalse(en.get(key).getAsString().isBlank(), "Empty en_us value for " + key);
        }
    }

    @Test
    void allJavaReferencedLangKeysExistInBothLocaleFiles() throws Exception {
        JsonObject zh = loadLang("/assets/ae2toolkit/lang/zh_cn.json");
        JsonObject en = loadLang("/assets/ae2toolkit/lang/en_us.json");

        Path mainJava = Path.of("src", "main", "java");
        assertTrue(Files.isDirectory(mainJava), "Expected src/main/java directory at " + mainJava.toAbsolutePath());

        Set<String> missingInZh = new TreeSet<>();
        Set<String> missingInEn = new TreeSet<>();
        int scannedKeys = 0;

        try (Stream<Path> walk = Files.walk(mainJava)) {
            for (Path file : walk.filter(p -> p.toString().endsWith(".java")).toList()) {
                String content = Files.readString(file, StandardCharsets.UTF_8);
                Matcher matcher = LANG_KEY_LITERAL.matcher(content);
                while (matcher.find()) {
                    String key = matcher.group(1);
                    // 跳过动态拼接前缀（后面紧跟 "." 或 '+'）
                    int endQuote = matcher.end();
                    if (key.endsWith(".") || isPrefixConcatenation(content, endQuote)) {
                        continue;
                    }
                    // 跳过非语言键的资源路径/配置键（如 ae2toolkit.server.toml 或文件扩展名）
                    if (key.endsWith(".toml") || key.endsWith(".json") || key.endsWith(".log") || key.endsWith(".md")) {
                        continue;
                    }
                    scannedKeys++;
                    if (!zh.has(key)) {
                        missingInZh.add(key + " (" + file.getFileName() + ")");
                    }
                    if (!en.has(key)) {
                        missingInEn.add(key + " (" + file.getFileName() + ")");
                    }
                }
            }
        }

        assertTrue(scannedKeys > 100, "Expected to scan >100 translation key literals, scanned=" + scannedKeys);
        assertTrue(missingInZh.isEmpty(), "Missing keys in zh_cn.json: " + missingInZh);
        assertTrue(missingInEn.isEmpty(), "Missing keys in en_us.json: " + missingInEn);
    }

    private static boolean isPrefixConcatenation(String content, int afterClosingQuoteIdx) {
        int i = afterClosingQuoteIdx;
        while (i < content.length() && Character.isWhitespace(content.charAt(i))) {
            i++;
        }
        return i < content.length() && content.charAt(i) == '+';
    }

    private static JsonObject loadLang(String resourcePath) throws IOException {
        try (InputStream is = LangParityTest.class.getResourceAsStream(resourcePath)) {
            assertNotNull(is, "Missing lang resource: " + resourcePath);
            JsonElement parsed = JsonParser.parseReader(new InputStreamReader(is, StandardCharsets.UTF_8));
            return parsed.getAsJsonObject();
        }
    }
}
