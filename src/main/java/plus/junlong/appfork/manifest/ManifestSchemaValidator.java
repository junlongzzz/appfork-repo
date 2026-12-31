package plus.junlong.appfork.manifest;

import com.alibaba.fastjson2.JSONObject;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import com.networknt.schema.ValidationMessage;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * 清单校验：JSON Schema（契约唯一来源）+ 语义校验（文件名/目录/脚本存在/正则合法）
 */
public final class ManifestSchemaValidator {

    private static final Pattern CODE_PATTERN = Pattern.compile("^[a-z0-9][a-z0-9._-]*$");
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final JsonSchema schema;
    private final Path scriptsDir;

    public ManifestSchemaValidator(Path schemaFile, Path scriptsDir) {
        try {
            JsonNode schemaNode = MAPPER.readTree(Files.readString(schemaFile));
            this.schema = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012).getSchema(schemaNode);
            this.scriptsDir = scriptsDir;
        } catch (IOException e) {
            throw new IllegalStateException("读取 schema 失败: " + schemaFile, e);
        }
    }

    /**
     * 默认从仓库根目录 schema/ 定位 schema 文件
     */
    public static Path defaultSchemaPath(Path repoPath) {
        Path parent = repoPath.toAbsolutePath().getParent();
        Path candidate = parent == null ? Path.of("schema", "manifest.schema.json")
                : parent.resolve("schema").resolve("manifest.schema.json");
        return Files.exists(candidate) ? candidate : Path.of("schema", "manifest.schema.json");
    }

    /**
     * 校验单个清单，返回全部错误（空列表表示通过）
     */
    public List<String> validate(JSONObject manifest, Path manifestFile) {
        List<String> errors = new ArrayList<>();
        String content = manifest.toJSONString();
        try {
            JsonNode node = MAPPER.readTree(content);
            Set<ValidationMessage> messages = schema.validate(node);
            for (ValidationMessage message : messages) {
                errors.add(message.getMessage());
            }
        } catch (Exception e) {
            errors.add("schema 校验异常: " + e.getMessage());
        }
        validateSemantics(manifest, manifestFile, errors);
        return errors;
    }

    private void validateSemantics(JSONObject manifest, Path manifestFile, List<String> errors) {
        String fileName = manifestFile.getFileName().toString();
        String code = fileName.endsWith(".yaml") ? fileName.substring(0, fileName.length() - 5) : fileName;
        if (!CODE_PATTERN.matcher(code).matches()) {
            errors.add("文件名必须为小写字母/数字/-/_/. 组合: " + code);
        }
        Path parent = manifestFile.getParent();
        if (parent != null && !code.isEmpty()) {
            String dir = parent.getFileName().toString();
            // 仅对正式清单目录（单字符分桶目录）强制首字母归档，manifests-test 平铺结构不校验
            boolean bucketDir = dir.length() == 1;
            if (bucketDir) {
                char first = code.charAt(0);
                String expectedDir = first >= 'a' && first <= 'z' ? String.valueOf(first) : "#";
                if (!expectedDir.equals(dir)) {
                    errors.add("清单目录应为 [" + expectedDir + "]，实际为 [" + dir + "]");
                }
            }
        }

        if (manifest.get("checkver") instanceof Map<?, ?> checkver) {
            validateCheckver(checkver, "checkver", errors);
        }
        if (manifest.get("autoupdate") instanceof Map<?, ?> autoupdate) {
            validateAutoupdate(autoupdate, "autoupdate", errors);
        }
        if (manifest.get("platforms") instanceof Map<?, ?> platforms) {
            for (Map.Entry<?, ?> entry : platforms.entrySet()) {
                Object block = entry.getValue();
                if (!(block instanceof Map<?, ?> blockMap)) {
                    continue;
                }
                String base = "platforms." + entry.getKey();
                if (blockMap.get("checkver") instanceof Map<?, ?> checkver) {
                    validateCheckver(checkver, base + ".checkver", errors);
                }
                if (blockMap.get("autoupdate") instanceof Map<?, ?> autoupdate) {
                    validateAutoupdate(autoupdate, base + ".autoupdate", errors);
                }
                if (blockMap.get("artifacts") instanceof List<?> artifacts && artifacts.size() > 1) {
                    for (int i = 0; i < artifacts.size(); i++) {
                        Object item = artifacts.get(i);
                        if (!(item instanceof Map<?, ?> itemMap)
                                || !(itemMap.get("name") instanceof String name) || name.isBlank()) {
                            errors.add(base + ".artifacts[" + i + "].name 在多产物平台中必填");
                        }
                    }
                }
            }
        }
    }

    private void validateCheckver(Map<?, ?> checkver, String path, List<String> errors) {
        checkRegex(checkver.get("tagRegex"), path + ".tagRegex", errors);
        if (checkver.get("extract") instanceof Map<?, ?> extract) {
            checkRegex(extract.get("regex"), path + ".extract.regex", errors);
        }
        if (checkver.get("script") instanceof String script) {
            Path scriptFile = scriptsDir.resolve(script + ".groovy");
            if (!Files.isRegularFile(scriptFile)) {
                errors.add(path + ".script 引用的脚本不存在: " + scriptFile);
            }
        }
    }

    private void validateAutoupdate(Map<?, ?> autoupdate, String path, List<String> errors) {
        if ("artifacts".equals(autoupdate.get("strategy"))) {
            checkRecipeArtifacts(autoupdate.get("artifacts"), path + ".artifacts", errors);
        }
    }

    private void checkRecipeArtifacts(Object artifacts, String path, List<String> errors) {
        if (artifacts instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (entry.getValue() instanceof List<?> list) {
                    checkRecipeList(list, path + "." + entry.getKey(), errors);
                }
            }
        } else if (artifacts instanceof List<?> list) {
            checkRecipeList(list, path, errors);
        }
    }

    private void checkRecipeList(List<?> list, String path, List<String> errors) {
        for (int i = 0; i < list.size(); i++) {
            Object item = list.get(i);
            if (item instanceof Map<?, ?> itemMap) {
                checkRegex(itemMap.get("assetPattern"), path + "[" + i + "].assetPattern", errors);
            }
        }
    }

    private void checkRegex(Object value, String path, List<String> errors) {
        if (value instanceof String regex) {
            try {
                Pattern.compile(regex);
            } catch (PatternSyntaxException e) {
                errors.add(path + " 正则非法: " + e.getDescription());
            }
        }
    }
}
