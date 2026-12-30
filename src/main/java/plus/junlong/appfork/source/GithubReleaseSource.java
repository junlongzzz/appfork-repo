package plus.junlong.appfork.source;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import plus.junlong.appfork.script.ScriptVars;

import java.net.http.HttpClient;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * GitHub Release 更新源：通过 Releases API 获取版本与附件
 */
public final class GithubReleaseSource implements UpdateSource {

    private final HttpClient client;

    public GithubReleaseSource(HttpClient client) {
        this.client = client;
    }

    @Override
    public FetchResult fetch(UpdateContext context, JSONObject recipe) {
        String repo = recipe.getString("repo");
        boolean prerelease = Boolean.TRUE.equals(recipe.getBoolean("prerelease"));
        JSONObject release = fetchRelease(repo, prerelease);
        if (release == null) {
            return null;
        }
        String tag = release.getString("tag_name");
        if (tag == null || tag.isBlank()) {
            throw new UpdateException("github-release " + repo + " 响应缺少 tag_name");
        }
        String version = extractVersion(tag, recipe.getString("tagRegex"));
        if (version == null) {
            return null;
        }
        List<Asset> assets = new ArrayList<>();
        JSONArray assetsJson = release.getJSONArray("assets");
        if (assetsJson != null) {
            for (int i = 0; i < assetsJson.size(); i++) {
                JSONObject asset = assetsJson.getJSONObject(i);
                String digest = asset.getString("digest");
                String sha256 = digest != null && digest.startsWith("sha256:") ? digest.substring("sha256:".length()) : null;
                Long size = asset.getLong("size");
                assets.add(new Asset(asset.getString("name"), asset.getString("label"),
                        asset.getString("browser_download_url"), sha256, size));
            }
        }
        return new FetchResult(version, null, assets);
    }

    private JSONObject fetchRelease(String repo, boolean prerelease) {
        String token = firstNonBlank(System.getenv("GITHUB_TOKEN"), System.getenv("GH_TOKEN"));
        String url = prerelease
                ? "https://api.github.com/repos/" + repo + "/releases?per_page=50"
                : "https://api.github.com/repos/" + repo + "/releases/latest";
        java.net.http.HttpRequest.Builder builder = ScriptVars.newRequestBuilder()
                .uri(java.net.URI.create(url))
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .GET();
        if (token != null) {
            builder.setHeader("Authorization", "Bearer " + token);
        }
        HttpResponse<String> response = HttpSupport.send(client, builder);
        HttpSupport.require2xx(response, "github-release " + repo);
        if (prerelease) {
            JSONArray releases = JSON.parseArray(response.body());
            if (releases != null) {
                for (int i = 0; i < releases.size(); i++) {
                    JSONObject item = releases.getJSONObject(i);
                    if (item != null && Boolean.TRUE.equals(item.getBoolean("prerelease"))
                            && !Boolean.TRUE.equals(item.getBoolean("draft"))) {
                        return item;
                    }
                }
            }
            return null;
        }
        return JSON.parseObject(response.body());
    }

    private String extractVersion(String tag, String tagRegex) {
        if (tagRegex != null && !tagRegex.isBlank()) {
            Matcher matcher = Pattern.compile(tagRegex).matcher(tag);
            if (!matcher.find()) {
                return null;
            }
            String version;
            try {
                version = matcher.group("version");
            } catch (IllegalArgumentException e) {
                version = matcher.group(1);
            }
            return version;
        }
        return HttpSupport.stripLeadingV(tag);
    }

    private static String firstNonBlank(String a, String b) {
        if (a != null && !a.isBlank()) {
            return a;
        }
        return b != null && !b.isBlank() ? b : null;
    }
}
