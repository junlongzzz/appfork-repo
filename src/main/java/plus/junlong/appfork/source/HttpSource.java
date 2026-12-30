package plus.junlong.appfork.source;

import com.alibaba.fastjson2.JSONObject;
import com.jayway.jsonpath.JsonPath;
import org.dom4j.DocumentHelper;
import org.dom4j.Node;
import plus.junlong.appfork.script.ScriptVars;

import java.net.http.HttpClient;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 通用 HTTP 更新源：regex / jsonpath / xpath 提取版本号
 */
public final class HttpSource implements UpdateSource {

    private final HttpClient client;

    public HttpSource(HttpClient client) {
        this.client = client;
    }

    @Override
    public FetchResult fetch(UpdateContext context, JSONObject recipe) {
        String url = recipe.getString("url");
        HttpResponse<String> response = HttpSupport.send(client,
                ScriptVars.newRequestBuilder().uri(java.net.URI.create(url)).GET());
        HttpSupport.require2xx(response, "http " + url);
        String body = response.body();
        JSONObject extract = recipe.getJSONObject("extract");
        if (extract == null) {
            throw new UpdateException("http 更新源缺少 extract 配置");
        }
        String version = null;
        if (extract.getString("regex") != null) {
            String regex = extract.getString("regex");
            Matcher matcher = Pattern.compile(regex).matcher(body);
            if (!matcher.find()) {
                return null;
            }
            version = regex.contains("?<version>") ? matcher.group("version") : matcher.group(1);
        } else if (extract.getString("jsonpath") != null) {
            Object value = JsonPath.read(body, extract.getString("jsonpath"));
            if (value instanceof List<?> list) {
                version = list.isEmpty() ? null : String.valueOf(list.get(0));
            } else if (value != null) {
                version = String.valueOf(value);
            }
        } else if (extract.getString("xpath") != null) {
            Node node;
            try {
                node = DocumentHelper.parseText(body).selectSingleNode(extract.getString("xpath"));
            } catch (org.dom4j.DocumentException e) {
                throw new UpdateException("xpath 解析失败: " + e.getMessage(), e);
            }
            if (node == null) {
                return null;
            }
            version = node.getText();
        }
        if (version == null || version.isBlank()) {
            return null;
        }
        return FetchResult.ofVersion(HttpSupport.stripLeadingV(version));
    }
}
