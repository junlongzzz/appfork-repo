package plus.junlong.appfork.source;

import com.alibaba.fastjson2.JSONObject;
import plus.junlong.appfork.script.ScriptVars;

import java.net.http.HttpClient;
import java.net.http.HttpResponse;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Gitee Release 更新源
 */
public final class GiteeReleaseSource implements UpdateSource {

    private static final String DEFAULT_REGEX = "/releases/tag/(?<version>[\\w.-]+)";

    private final HttpClient client;

    public GiteeReleaseSource(HttpClient client) {
        this.client = client;
    }

    @Override
    public FetchResult fetch(UpdateContext context, JSONObject recipe) {
        String repo = recipe.getString("repo");
        String url = "https://gitee.com/" + repo + "/releases/latest";
        HttpResponse<String> response = HttpSupport.send(client,
                ScriptVars.newRequestBuilder().uri(java.net.URI.create(url)).GET());
        HttpSupport.require2xx(response, "gitee-release " + repo);
        String regex = recipe.getString("tagRegex");
        if (regex == null || regex.isBlank()) {
            regex = DEFAULT_REGEX;
        }
        Matcher matcher = Pattern.compile(regex).matcher(response.body());
        if (!matcher.find()) {
            return null;
        }
        String version;
        try {
            version = matcher.group("version");
        } catch (IllegalArgumentException e) {
            version = matcher.group(1);
        }
        return FetchResult.ofVersion(HttpSupport.stripLeadingV(version));
    }
}
