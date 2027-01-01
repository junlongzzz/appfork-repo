package plus.junlong.appfork;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import lombok.extern.slf4j.Slf4j;
import plus.junlong.appfork.manifest.Artifact;
import plus.junlong.appfork.manifest.ArtifactInfer;
import plus.junlong.appfork.manifest.ManifestDictionary;
import plus.junlong.appfork.source.Asset;
import plus.junlong.appfork.source.FetchResult;
import plus.junlong.appfork.source.GiteeReleaseSource;
import plus.junlong.appfork.source.GithubReleaseSource;
import plus.junlong.appfork.source.HttpSource;
import plus.junlong.appfork.source.HttpSupport;
import plus.junlong.appfork.source.ScriptSource;
import plus.junlong.appfork.source.TencentSoftwareSource;
import plus.junlong.appfork.source.UpdateContext;
import plus.junlong.appfork.source.UpdateException;
import plus.junlong.appfork.source.UpdateSource;
import plus.junlong.appfork.script.ScriptVars;
import plus.junlong.appfork.util.PlaceholderUtil;
import plus.junlong.appfork.util.UrlUtil;
import plus.junlong.appfork.util.VersionUtil;
import plus.junlong.appfork.writer.ManifestWriter;

import java.net.http.HttpClient;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 更新引擎：checkver 取版本 → autoupdate 生成 artifacts → 校验和 → 应用
 */
@Slf4j
public final class UpdateEngine implements AutoCloseable {

    private final Path repoPath;
    private final Path scriptsDir;
    private final HttpClient client = ScriptVars.HTTP_CLIENT;
    private final ScriptSource scriptSource = new ScriptSource();
    private final Map<String, UpdateSource> sources;

    public UpdateEngine(Path repoPath, Path scriptsDir) {
        this.repoPath = repoPath;
        this.scriptsDir = scriptsDir;
        this.sources = Map.of(
                "github-release", new GithubReleaseSource(client),
                "gitee-release", new GiteeReleaseSource(client),
                "http", new HttpSource(client),
                "tencent-software", new TencentSoftwareSource(client),
                "script", scriptSource);
    }

    /**
     * 处理单个清单
     *
     * @return 清单是否有变更（调用方负责写回）
     */
    public boolean process(Path manifestFile, JSONObject manifest) {
        String code = manifest.getString("id") != null
                ? manifest.getString("id")
                : manifestFile.getFileName().toString().replaceFirst("\\.yaml$", "");
        boolean changed = false;
        JSONObject platforms = manifest.getJSONObject("platforms");
        if (platforms == null) {
            return false;
        }
        for (String platform : ManifestDictionary.PLATFORMS.keySet()) {
            Object blockValue = platforms.get(platform);
            if (!(blockValue instanceof Map<?, ?> blockMap)) {
                continue;
            }
            JSONObject block = blockMap instanceof JSONObject json ? json : new JSONObject((Map<String, Object>) blockMap);
            JSONObject checkver = block.get("checkver") instanceof Map<?, ?> cv
                    ? toJson(cv)
                    : manifest.get("checkver") instanceof Map<?, ?> topCv ? toJson(topCv) : null;
            if (checkver == null) {
                continue;
            }
            JSONObject autoupdate = block.get("autoupdate") instanceof Map<?, ?> ad
                    ? toJson(ad)
                    : manifest.get("autoupdate") instanceof Map<?, ?> topAd ? toJson(topAd) : null;
            String version = block.getString("version");
            List<Artifact> artifacts = readArtifacts(block);
            UpdateContext context = new UpdateContext(repoPath, scriptsDir, code, manifest, platform, version, artifacts);
            UpdateSource source = sources.get(checkver.getString("type"));
            if (source == null) {
                throw new UpdateException("不支持的 checkver.type: " + checkver.getString("type"));
            }
            FetchResult fetched = source.fetch(context, checkver);
            if (fetched == null) {
                continue;
            }
            String targetVersion = fetched.version() != null ? fetched.version() : version;

            List<Artifact> candidateArtifacts;
            if (fetched.explicitArtifacts() != null) {
                candidateArtifacts = fetched.explicitArtifacts();
            } else if (autoupdate == null) {
                // 没有 autoupdate：只更新版本号，保留现有 artifacts
                candidateArtifacts = null;
            } else {
                candidateArtifacts = resolveAutoupdate(autoupdate, platform, targetVersion, fetched.assets());
                if (candidateArtifacts == null) {
                    candidateArtifacts = null;
                } else if (candidateArtifacts.isEmpty()) {
                    log.info("manifest [{}] platform [{}] 无匹配产物，跳过更新", code, platform);
                    continue;
                } else {
                    candidateArtifacts = applyChecksum(autoupdate.getJSONObject("checksum"),
                            candidateArtifacts, targetVersion, fetched.assets());
                }
            }
            if (candidateArtifacts != null && candidateArtifacts.isEmpty()) {
                log.warn("manifest [{}] platform [{}] 未获取到有效产物，跳过更新", code, platform);
                continue;
            }
            if (applyUpdate(manifest, block, code, platform, fetched.version(), candidateArtifacts)) {
                changed = true;
            }
        }
        return changed;
    }

    @SuppressWarnings("unchecked")
    private static JSONObject toJson(Map<?, ?> map) {
        return map instanceof JSONObject json ? json : new JSONObject((Map<String, Object>) map);
    }

    static List<Artifact> readArtifacts(JSONObject block) {
        List<Artifact> result = new ArrayList<>();
        JSONArray artifacts = block.getJSONArray("artifacts");
        if (artifacts != null) {
            for (int i = 0; i < artifacts.size(); i++) {
                Artifact artifact = Artifact.from(artifacts.get(i));
                if (artifact != null) {
                    result.add(artifact);
                }
            }
        }
        return result;
    }

    List<Artifact> resolveAutoupdateForTest(JSONObject autoupdate, String platform, String version, List<Asset> assets) {
        return resolveAutoupdate(autoupdate, platform, version, assets);
    }

    List<Artifact> applyChecksumForTest(JSONObject checksum, List<Artifact> artifacts, String version, List<Asset> assets) {
        return applyChecksum(checksum, artifacts, version, assets);
    }

    private List<Artifact> resolveAutoupdate(JSONObject autoupdate, String platform, String version, List<Asset> assets) {
        String strategy = autoupdate.getString("strategy");
        if ("matrix".equals(strategy)) {
            return resolveMatrix(autoupdate, platform, version);
        }
        Object artifactsValue = autoupdate.get("artifacts");
        List<JSONObject> recipeList = selectRecipeList(artifactsValue, platform);
        if (recipeList == null) {
            return null;
        }
        return expandRecipeList(recipeList, version, assets);
    }

    private List<JSONObject> selectRecipeList(Object artifactsValue, String platform) {
        if (artifactsValue instanceof List<?> list) {
            return toRecipeList(list);
        }
        if (artifactsValue instanceof Map<?, ?> map && map.get(platform) instanceof List<?> list) {
            return toRecipeList(list);
        }
        return null;
    }

    private static List<JSONObject> toRecipeList(List<?> list) {
        List<JSONObject> result = new ArrayList<>();
        for (Object item : list) {
            if (item instanceof Map<?, ?> map) {
                result.add(toJson(map));
            }
        }
        return result;
    }

    private List<Artifact> expandRecipeList(List<JSONObject> recipeList, String version, List<Asset> assets) {
        List<Artifact> result = new ArrayList<>();
        for (JSONObject entry : recipeList) {
            String nameTemplate = entry.getString("name");
            String typeOverride = entry.getString("type");
            String archOverride = entry.getString("arch");
            String scope = entry.getString("scope");
            String sha256 = entry.getString("sha256");
            if (entry.getString("assetPattern") != null) {
                if (assets == null) {
                    throw new UpdateException("assetPattern 仅支持 github-release 更新源");
                }
                Pattern pattern = Pattern.compile(entry.getString("assetPattern"));
                List<Asset> matchedAssets = new ArrayList<>();
                for (Asset asset : assets) {
                    boolean matched = (asset.name() != null && pattern.matcher(asset.name()).find())
                            || (asset.label() != null && pattern.matcher(asset.label()).find());
                    if (matched) {
                        matchedAssets.add(asset);
                    }
                }
                for (Asset asset : matchedAssets) {
                    String name;
                    if (nameTemplate != null) {
                        name = PlaceholderUtil.expand(nameTemplate, version);
                    } else if (matchedAssets.size() > 1) {
                        name = asset.displayName();
                    } else {
                        name = null;
                    }
                    String type = typeOverride != null ? typeOverride : ArtifactInfer.inferType(asset.name());
                    String arch = archOverride != null
                            ? archOverride
                            : ArtifactInfer.inferArch(asset.name() + " " + asset.label());
                    result.add(new Artifact(name, asset.url(), arch, type, scope,
                            sha256 != null ? sha256 : asset.sha256(),
                            asset.size()));
                }
            } else if (entry.getString("url") != null) {
                String url = PlaceholderUtil.expand(entry.getString("url"), version);
                String name = nameTemplate != null
                        ? PlaceholderUtil.expand(nameTemplate, version)
                        : null;
                String type = typeOverride != null ? typeOverride : ArtifactInfer.inferType(url);
                String arch = archOverride != null
                        ? archOverride
                        : ArtifactInfer.inferArch((name != null ? name : "") + " " + url);
                result.add(new Artifact(name, url, arch, type, scope,
                        sha256 != null ? PlaceholderUtil.expand(sha256, version) : null, null));
            }
        }
        return result;
    }

    /**
     * aqua 风格矩阵：平台 × 架构展开，支持 overrides / exclude
     */
    private List<Artifact> resolveMatrix(JSONObject autoupdate, String platform, String version) {
        JSONObject platformMap = autoupdate.getJSONObject("platforms");
        if (platformMap == null || !platformMap.containsKey(platform)) {
            return null;
        }
        JSONObject archMap = autoupdate.getJSONObject("archs");
        if (archMap == null) {
            return null;
        }
        String osValue = platformMap.getString(platform);
        Set<String> excluded = new HashSet<>();
        JSONArray exclude = autoupdate.getJSONArray("exclude");
        if (exclude != null) {
            for (int i = 0; i < exclude.size(); i++) {
                JSONObject item = exclude.getJSONObject(i);
                if (item != null && (item.getString("platform") == null || platform.equals(item.getString("platform")))
                        && item.getString("arch") != null) {
                    excluded.add(item.getString("arch"));
                }
            }
        }
        List<JSONObject> overrides = new ArrayList<>();
        JSONArray overrideArr = autoupdate.getJSONArray("overrides");
        if (overrideArr != null) {
            for (int i = 0; i < overrideArr.size(); i++) {
                JSONObject item = overrideArr.getJSONObject(i);
                if (item != null) {
                    overrides.add(item);
                }
            }
        }
        List<Artifact> result = new ArrayList<>();
        for (String archKey : archMap.keySet()) {
            if (excluded.contains(archKey)) {
                continue;
            }
            String sourceArch = archMap.getString(archKey);
            String name = autoupdate.getString("name");
            String url = autoupdate.getString("url");
            String type = autoupdate.getString("type");
            String scope = autoupdate.getString("scope");
            for (JSONObject override : overrides) {
                String oPlatform = override.getString("platform");
                String oArch = override.getString("arch");
                if ((oPlatform == null || oPlatform.equals(platform))
                        && (oArch == null || oArch.equals(archKey))) {
                    if (override.getString("name") != null) name = override.getString("name");
                    if (override.getString("url") != null) url = override.getString("url");
                    if (override.getString("type") != null) type = override.getString("type");
                    if (override.getString("scope") != null) scope = override.getString("scope");
                }
            }
            if (url == null || type == null) {
                throw new UpdateException("matrix 缺少 url/type 配置");
            }
            Map<String, String> vars = new HashMap<>();
            vars.put("os", osValue);
            vars.put("arch", sourceArch);
            vars.put("ext", type);
            vars.put("platform", platform);
            String expandedUrl = PlaceholderUtil.expand(url, version, vars);
            String defaultName = ManifestDictionary.PLATFORMS.getOrDefault(platform, platform)
                    + " " + archKey + " " + type;
            String expandedName = name != null ? PlaceholderUtil.expand(name, version, vars) : defaultName;
            result.add(new Artifact(expandedName, expandedUrl, archKey, type, scope, null, null));
        }
        return result;
    }

    private List<Artifact> applyChecksum(JSONObject checksum, List<Artifact> artifacts,
                                         String version, List<Asset> assets) {
        if (checksum == null) {
            return artifacts;
        }
        String type = checksum.getString("type");
        if ("github-asset-digest".equals(type)) {
            if (assets == null) {
                return artifacts;
            }
            List<Artifact> result = new ArrayList<>();
            for (Artifact artifact : artifacts) {
                Artifact updated = artifact;
                if (artifact.sha256() == null) {
                    String fileName = UrlUtil.fileName(artifact.url());
                    for (Asset asset : assets) {
                        if ((asset.url() != null && asset.url().equals(artifact.url()))
                                || (asset.name() != null && asset.name().equals(fileName))) {
                            updated = artifact.withSha256(asset.sha256(), asset.size());
                            break;
                        }
                    }
                }
                result.add(updated);
            }
            return result;
        }
        if ("file".equals(type)) {
            String url = PlaceholderUtil.expand(checksum.getString("url"), version);
            HttpResponse<String> response = HttpSupport.get(client, url);
            HttpSupport.require2xx(response, "checksum " + url);
            Map<String, String> hashes = new HashMap<>();
            for (String line : response.body().split("\\R")) {
                String trimmed = line.trim();
                if (trimmed.isEmpty()) {
                    continue;
                }
                String[] parts = trimmed.split("\\s+");
                if (parts.length >= 2) {
                    String fileName = parts[parts.length - 1].replaceFirst("^\\*", "");
                    hashes.put(fileName, parts[0].toLowerCase());
                } else if (parts.length == 1 && parts[0].length() == 64) {
                    hashes.put("*", parts[0].toLowerCase());
                }
            }
            List<Artifact> result = new ArrayList<>();
            for (Artifact artifact : artifacts) {
                if (artifact.sha256() != null) {
                    result.add(artifact);
                    continue;
                }
                String hash = hashes.get(UrlUtil.fileName(artifact.url()));
                if (hash == null) {
                    hash = hashes.get("*");
                }
                if (hash == null) {
                    throw new UpdateException("校验文件中未找到 " + UrlUtil.fileName(artifact.url()));
                }
                result.add(artifact.withSha256(hash, artifact.size()));
            }
            return result;
        }
        throw new UpdateException("不支持的 checksum.type: " + type);
    }

    /**
     * 应用更新：版本降级保护、产物校验、只写变化字段
     */
    boolean applyUpdate(JSONObject manifest, JSONObject block, String code, String platform,
                        String newVersion, List<Artifact> newArtifacts) {
        String oldVersion = block.getString("version");
        boolean updateVersion = newVersion != null && !newVersion.isBlank() && !newVersion.equals(oldVersion);
        if (updateVersion) {
            Integer cmp = VersionUtil.compare(newVersion, oldVersion);
            if (cmp != null && cmp < 0) {
                log.warn("manifest [{}] platform [{}] 版本降级被忽略: {} -> {}", code, platform, oldVersion, newVersion);
                return false;
            }
        }
        boolean updateArtifacts = false;
        if (newArtifacts != null) {
            for (Artifact artifact : newArtifacts) {
                if ((artifact.name() != null && artifact.name().isBlank())
                        || !UrlUtil.isValidUrl(artifact.url())
                        || !ArtifactInfer.TYPES.contains(artifact.type())
                        || (artifact.arch() != null && !ArtifactInfer.ARCHES.contains(artifact.arch()))) {
                    log.warn("manifest [{}] platform [{}] 产物非法，忽略本次更新: {} -> {}",
                            code, platform, artifact.name(), artifact.url());
                    return false;
                }
            }
            updateArtifacts = !sameArtifacts(readArtifacts(block), newArtifacts);
        }
        if (!updateVersion && !updateArtifacts) {
            return false;
        }
        boolean changed = false;
        if (updateVersion) {
            block.put("version", newVersion);
            changed = true;
            log.info("manifest [{}] platform [{}] 版本更新: {} -> {}", code, platform, oldVersion, newVersion);
        }
        if (updateArtifacts) {
            JSONArray array = new JSONArray();
            for (Artifact artifact : newArtifacts) {
                array.add(artifact.toJson());
            }
            block.put("artifacts", array);
            changed = true;
            log.info("manifest [{}] platform [{}] 产物更新，共 {} 项", code, platform, newArtifacts.size());
        }
        return changed;
    }

    private static boolean sameArtifacts(List<Artifact> left, List<Artifact> right) {
        if (left.size() != right.size()) {
            return false;
        }
        for (int i = 0; i < left.size(); i++) {
            if (!left.get(i).equals(right.get(i))) {
                return false;
            }
        }
        return true;
    }

    public void write(Path manifestFile, JSONObject manifest) throws Exception {
        ManifestWriter.write(manifestFile, manifest);
    }

    @Override
    public void close() throws Exception {
        scriptSource.close();
    }
}
