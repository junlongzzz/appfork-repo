package plus.junlong.appfork.writer;

import com.alibaba.fastjson2.JSONObject;
import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.Yaml;
import plus.junlong.appfork.manifest.ManifestDictionary;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 清单规范输出：固定字段顺序、幂等 YAML、原子写回
 */
public final class ManifestWriter {

    private static final List<String> TOP_ORDER = List.of(
            "id", "name", "author", "homepage", "description", "logo", "categories",
            "platforms", "checkver", "autoupdate");
    private static final List<String> PLATFORM_ORDER = List.of("version", "artifacts", "checkver", "autoupdate");
    private static final List<String> ARTIFACT_ORDER = List.of("name", "url", "arch", "type", "scope", "sha256", "size");
    private static final List<String> CHECKVER_ORDER = List.of(
            "type", "repo", "prerelease", "tagRegex", "url", "extract", "script", "args", "category", "app");
    private static final List<String> AUTOUPDATE_ORDER = List.of(
            "strategy", "platforms", "archs", "url", "name", "type", "scope",
            "overrides", "exclude", "artifacts", "checksum");
    private static final List<String> OVERRIDE_ORDER = List.of("platform", "arch", "name", "url", "type", "scope");
    private static final List<String> EXTRACT_ORDER = List.of("regex", "jsonpath", "xpath");
    private static final List<String> RECIPE_ARTIFACT_ORDER = List.of(
            "name", "url", "assetPattern", "arch", "type", "scope", "sha256");
    private static final List<String> CHECKSUM_ORDER = List.of("type", "url", "algorithm");

    private ManifestWriter() {
    }

    public static String dump(JSONObject manifest) {
        DumperOptions options = new DumperOptions();
        options.setIndent(2);
        options.setIndicatorIndent(2);
        options.setIndentWithIndicator(true);
        options.setSplitLines(false);
        return new Yaml(options).dumpAsMap(canonical(manifest));
    }

    public static void write(Path file, JSONObject manifest) throws IOException {
        String content = dump(manifest);
        Path temp = file.resolveSibling("." + file.getFileName() + ".tmp");
        Files.writeString(temp, content, StandardCharsets.UTF_8);
        try {
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    public static LinkedHashMap<String, Object> canonical(JSONObject manifest) {
        LinkedHashMap<String, Object> result = new LinkedHashMap<>();
        for (String key : TOP_ORDER) {
            if (!manifest.containsKey(key)) {
                continue;
            }
            Object value = manifest.get(key);
            switch (key) {
                case "platforms" -> result.put(key, value instanceof Map<?, ?> p ? canonicalPlatforms(p) : value);
                case "checkver" -> result.put(key, value instanceof Map<?, ?> c ? canonicalCheckver(c) : value);
                case "autoupdate" -> result.put(key, value instanceof Map<?, ?> a ? canonicalAutoupdate(a) : value);
                default -> result.put(key, value);
            }
        }
        return result;
    }

    private static LinkedHashMap<String, Object> canonicalPlatforms(Map<?, ?> platforms) {
        LinkedHashMap<String, Object> result = new LinkedHashMap<>();
        for (String platform : ManifestDictionary.PLATFORMS.keySet()) {
            if (!(platforms.get(platform) instanceof Map<?, ?> blockMap)) {
                continue;
            }
            LinkedHashMap<String, Object> ordered = new LinkedHashMap<>();
            for (String key : PLATFORM_ORDER) {
                if (!blockMap.containsKey(key)) {
                    continue;
                }
                Object value = blockMap.get(key);
                switch (key) {
                    case "artifacts" -> ordered.put(key, value instanceof List<?> l ? canonicalArtifacts(l) : value);
                    case "checkver" -> ordered.put(key, value instanceof Map<?, ?> c ? canonicalCheckver(c) : value);
                    case "autoupdate" -> ordered.put(key, value instanceof Map<?, ?> a ? canonicalAutoupdate(a) : value);
                    default -> ordered.put(key, value);
                }
            }
            result.put(platform, ordered);
        }
        return result;
    }

    private static List<Object> canonicalArtifacts(List<?> artifacts) {
        List<Object> result = new ArrayList<>();
        for (Object item : artifacts) {
            if (item instanceof Map<?, ?> map) {
                result.add(ordered(map, ARTIFACT_ORDER));
            } else {
                result.add(item);
            }
        }
        return result;
    }

    private static LinkedHashMap<String, Object> canonicalCheckver(Map<?, ?> checkver) {
        LinkedHashMap<String, Object> result = new LinkedHashMap<>();
        for (String key : CHECKVER_ORDER) {
            if (!checkver.containsKey(key)) {
                continue;
            }
            Object value = checkver.get(key);
            if ("extract".equals(key) && value instanceof Map<?, ?> extract) {
                result.put(key, ordered(extract, EXTRACT_ORDER));
            } else {
                result.put(key, value);
            }
        }
        return result;
    }

    private static LinkedHashMap<String, Object> canonicalAutoupdate(Map<?, ?> autoupdate) {
        LinkedHashMap<String, Object> result = new LinkedHashMap<>();
        for (String key : AUTOUPDATE_ORDER) {
            if (!autoupdate.containsKey(key)) {
                continue;
            }
            Object value = autoupdate.get(key);
            switch (key) {
                case "artifacts" -> result.put(key, canonicalRecipeArtifacts(value));
                case "overrides" -> result.put(key, canonicalListOfMaps(value, OVERRIDE_ORDER));
                case "exclude" -> result.put(key, canonicalListOfMaps(value, List.of("platform", "arch")));
                case "checksum" -> result.put(key, value instanceof Map<?, ?> c ? ordered(c, CHECKSUM_ORDER) : value);
                default -> result.put(key, value);
            }
        }
        return result;
    }

    private static List<Object> canonicalListOfMaps(Object value, List<String> order) {
        if (!(value instanceof List<?> list)) {
            return value instanceof List<?> l ? new ArrayList<>(l) : List.of();
        }
        List<Object> result = new ArrayList<>();
        for (Object item : list) {
            if (item instanceof Map<?, ?> map) {
                result.add(ordered(map, order));
            } else {
                result.add(item);
            }
        }
        return result;
    }

    private static Object canonicalRecipeArtifacts(Object artifacts) {
        if (artifacts instanceof List<?> list) {
            return canonicalRecipeList(list);
        }
        if (artifacts instanceof Map<?, ?> map) {
            LinkedHashMap<String, Object> ordered = new LinkedHashMap<>();
            for (String platform : ManifestDictionary.PLATFORMS.keySet()) {
                if (map.get(platform) instanceof List<?> list) {
                    ordered.put(platform, canonicalRecipeList(list));
                }
            }
            return ordered;
        }
        return artifacts;
    }

    private static List<Object> canonicalRecipeList(List<?> list) {
        List<Object> result = new ArrayList<>();
        for (Object item : list) {
            if (item instanceof Map<?, ?> map) {
                result.add(ordered(map, RECIPE_ARTIFACT_ORDER));
            } else {
                result.add(item);
            }
        }
        return result;
    }

    private static LinkedHashMap<String, Object> ordered(Map<?, ?> map, List<String> order) {
        LinkedHashMap<String, Object> result = new LinkedHashMap<>();
        for (String key : order) {
            if (map.containsKey(key)) {
                result.put(key, map.get(key));
            }
        }
        return result;
    }
}
