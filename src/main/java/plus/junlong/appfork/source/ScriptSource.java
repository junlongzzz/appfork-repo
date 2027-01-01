package plus.junlong.appfork.source;

import cn.hutool.core.io.FileUtil;
import cn.hutool.crypto.digest.DigestUtil;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import groovy.lang.GroovyClassLoader;
import lombok.extern.slf4j.Slf4j;
import plus.junlong.appfork.manifest.Artifact;
import plus.junlong.appfork.manifest.ArtifactInfer;
import plus.junlong.appfork.script.ScriptUpdater;
import plus.junlong.appfork.util.UrlUtil;

import java.lang.reflect.Modifier;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Groovy 脚本更新源：脚本同时负责版本检测与产物生成，作为声明式配置的逃生舱
 */
@Slf4j
public final class ScriptSource implements UpdateSource, AutoCloseable {

    private final GroovyClassLoader classLoader = new GroovyClassLoader();
    private final Map<String, Class<? extends ScriptUpdater>> cache = new ConcurrentHashMap<>();
    private final Object lock = new Object();

    @Override
    public FetchResult fetch(UpdateContext context, JSONObject recipe) {
        String scriptName = recipe.getString("script");
        Path scriptFile = context.scriptsDir().resolve(scriptName + ".groovy");
        if (!scriptFile.toFile().isFile()) {
            throw new UpdateException("脚本不存在: " + scriptFile);
        }
        Class<? extends ScriptUpdater> scriptClass = load(scriptFile);
        JSONObject view = buildView(context);
        JSONObject args = recipe.getJSONObject("args");
        Object result;
        try {
            result = scriptClass.getDeclaredConstructor().newInstance().checkUpdate(view, args);
        } catch (Exception e) {
            throw new UpdateException("脚本 [" + scriptName + "] 执行异常: " + e, e);
        }
        if (result == null) {
            return null;
        }
        if (!(result instanceof Map<?, ?> map)) {
            throw new UpdateException("脚本 [" + scriptName + "] 返回类型非法: " + result.getClass().getName());
        }
        if (map.containsKey("error")) {
            throw new UpdateException(String.valueOf(map.get("error")));
        }
        String version = map.get("version") instanceof String s ? s : null;
        List<Artifact> artifacts;
        if (map.containsKey("artifacts")) {
            artifacts = convertArtifacts(map.get("artifacts"), context.artifacts(), scriptName);
        } else {
            artifacts = mergeLegacyMetadata(convertLegacyUrl(map.get("url")), context.artifacts());
        }
        for (Object key : map.keySet()) {
            String name = String.valueOf(key);
            if (!List.of("version", "url", "artifacts", "error").contains(name)) {
                log.warn("脚本 [{}] 返回未知字段 [{}]，已忽略", scriptName, name);
            }
        }
        return new FetchResult(version, artifacts, null);
    }

    private JSONObject buildView(UpdateContext context) {
        JSONObject manifest = context.manifest();
        JSONObject view = new JSONObject();
        view.put("id", context.code());
        view.put("code", context.code());
        view.put("platform", context.platform());
        view.put("version", context.version());
        for (String key : List.of("name", "author", "homepage", "description", "logo", "categories")) {
            if (manifest.containsKey(key)) {
                view.put(key, manifest.get(key));
            }
        }
        JSONArray artifacts = new JSONArray();
        for (Artifact artifact : context.artifacts()) {
            artifacts.add(artifact.toJson());
        }
        view.put("artifacts", artifacts);
        // 兼容旧脚本读取的 url 字段（单产物为字符串，多产物为 名称->地址 映射）
        if (context.artifacts().size() == 1) {
            view.put("url", context.artifacts().get(0).url());
        } else {
            JSONObject urlMap = new JSONObject();
            for (Artifact artifact : context.artifacts()) {
                urlMap.put(artifact.name(), artifact.url());
            }
            view.put("url", urlMap);
        }
        return view;
    }

    private List<Artifact> convertArtifacts(Object value, List<Artifact> existing, String scriptName) {
        if (value == null) {
            return null;
        }
        if (!(value instanceof List<?> list)) {
            throw new UpdateException("脚本 [" + scriptName + "] 返回的 artifacts 不是列表");
        }
        Map<String, Artifact> existingByUrl = indexByUrl(existing);
        List<Artifact> result = new ArrayList<>();
        for (Object item : list) {
            Artifact artifact = Artifact.from(item);
            if (artifact == null) {
                throw new UpdateException("脚本 [" + scriptName + "] 返回的产物缺少 url: " + item);
            }
            // 相同 URL 时保留旧元数据；脚本显式声明的字段优先
            if (item instanceof Map<?, ?> itemMap) {
                Artifact old = existingByUrl.get(artifact.url());
                if (old != null) {
                    String name = hasText(itemMap.get("name")) ? artifact.name() : old.name();
                    String type = hasText(itemMap.get("type")) ? artifact.type()
                            : (old.type() != null ? old.type() : artifact.type());
                    String arch = hasText(itemMap.get("arch")) ? artifact.arch()
                            : (old.arch() != null ? old.arch() : artifact.arch());
                    String scope = hasText(itemMap.get("scope")) ? artifact.scope() : old.scope();
                    String sha = hasText(itemMap.get("sha256")) ? artifact.sha256() : old.sha256();
                    Long size = itemMap.get("size") instanceof Number ? artifact.size() : old.size();
                    artifact = new Artifact(name, artifact.url(), arch, type, scope, sha, size);
                }
            }
            if (!ArtifactInfer.TYPES.contains(artifact.type())) {
                throw new UpdateException("脚本 [" + scriptName + "] 返回了未知产物类型: " + artifact.type());
            }
            if (artifact.arch() != null && !ArtifactInfer.ARCHES.contains(artifact.arch())) {
                throw new UpdateException("脚本 [" + scriptName + "] 返回了未知架构: " + artifact.arch());
            }
            result.add(normalizeProtocolRelative(artifact));
        }
        return result;
    }

    private List<Artifact> mergeLegacyMetadata(List<Artifact> candidates, List<Artifact> existing) {
        if (candidates == null || candidates.isEmpty() || existing == null || existing.isEmpty()) {
            return candidates;
        }
        Map<String, Artifact> existingByUrl = indexByUrl(existing);
        List<Artifact> result = new ArrayList<>(candidates.size());
        for (Artifact candidate : candidates) {
            Artifact old = existingByUrl.get(candidate.url());
            if (old == null) {
                result.add(candidate);
                continue;
            }
            result.add(new Artifact(
                    old.name() != null ? old.name() : candidate.name(),
                    candidate.url(),
                    old.arch() != null ? old.arch() : candidate.arch(),
                    old.type() != null ? old.type() : candidate.type(),
                    old.scope() != null ? old.scope() : candidate.scope(),
                    old.sha256() != null ? old.sha256() : candidate.sha256(),
                    old.size() != null ? old.size() : candidate.size()));
        }
        return result;
    }

    private static Map<String, Artifact> indexByUrl(List<Artifact> artifacts) {
        Map<String, Artifact> map = new java.util.HashMap<>();
        if (artifacts != null) {
            for (Artifact artifact : artifacts) {
                if (artifact != null && artifact.url() != null) {
                    map.putIfAbsent(artifact.url(), artifact);
                }
            }
        }
        return map;
    }

    private static boolean hasText(Object value) {
        return value instanceof String text && !text.isBlank();
    }

    private static Artifact normalizeProtocolRelative(Artifact artifact) {
        if (artifact.url() != null && artifact.url().startsWith("//")) {
            return new Artifact(artifact.name(), "https:" + artifact.url(), artifact.arch(), artifact.type(),
                    artifact.scope(), artifact.sha256(), artifact.size());
        }
        return artifact;
    }

    private List<Artifact> convertLegacyUrl(Object urlValue) {
        if (urlValue == null) {
            return null;
        }
        List<Artifact> result = new ArrayList<>();
        if (urlValue instanceof String url) {
            result.add(legacy(url, null));
        } else if (urlValue instanceof List<?> list) {
            for (Object item : list) {
                if (!(item instanceof String url)) {
                    throw new UpdateException("脚本返回的 url 列表元素不是字符串: " + item);
                }
                result.add(legacy(url, UrlUtil.fileName(url)));
            }
        } else if (urlValue instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (!(entry.getValue() instanceof String url)) {
                    throw new UpdateException("脚本返回的 url 映射值不是字符串: " + entry.getKey());
                }
                result.add(legacy(url, String.valueOf(entry.getKey())));
            }
        } else {
            throw new UpdateException("脚本返回的 url 类型非法: " + urlValue.getClass().getName());
        }
        return result;
    }

    private Artifact legacy(String url, String name) {
        String normalized = url != null && url.startsWith("//") ? "https:" + url : url;
        return new Artifact(name, normalized, ArtifactInfer.inferArch(name + " " + normalized),
                ArtifactInfer.inferType(normalized), null, null, null);
    }

    private Class<? extends ScriptUpdater> load(Path scriptFile) {
        String key = scriptFile.toAbsolutePath().toString();
        return cache.computeIfAbsent(key, k -> {
            synchronized (lock) {
                String original = FileUtil.readUtf8String(scriptFile.toFile());
                if (!original.trim().startsWith("package ")) {
                    original = "package scripts.auto.p" + DigestUtil.md5Hex(k) + ";" + original;
                }
                Class<?> clazz = classLoader.parseClass(original, scriptFile.getFileName().toString());
                if (!ScriptUpdater.class.isAssignableFrom(clazz)) {
                    throw new UpdateException("脚本文件 [" + scriptFile.getFileName() + "] 必须实现 " + ScriptUpdater.class.getName());
                }
                if (Modifier.isAbstract(clazz.getModifiers())) {
                    throw new UpdateException("脚本文件 [" + scriptFile.getFileName() + "] 不能是抽象类");
                }
                try {
                    clazz.getDeclaredConstructor();
                } catch (NoSuchMethodException e) {
                    throw new UpdateException("脚本文件 [" + scriptFile.getFileName() + "] 必须提供 public 无参构造器");
                }
                return clazz.asSubclass(ScriptUpdater.class);
            }
        });
    }

    @Override
    public void close() throws Exception {
        classLoader.close();
    }
}
