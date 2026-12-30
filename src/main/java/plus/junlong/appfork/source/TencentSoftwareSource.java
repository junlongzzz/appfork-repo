package plus.junlong.appfork.source;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import plus.junlong.appfork.script.ScriptVars;

import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

/**
 * 腾讯软件中心更新源：仅更新版本号，下载项保留清单中的详情页链接
 */
public final class TencentSoftwareSource implements UpdateSource {

    private final HttpClient client;

    public TencentSoftwareSource(HttpClient client) {
        this.client = client;
    }

    @Override
    public FetchResult fetch(UpdateContext context, JSONObject recipe) {
        String category = recipe.getString("category");
        String app = recipe.getString("app");
        HttpRequest.Builder requestBuilder = ScriptVars.newRequestBuilder()
                .uri(java.net.URI.create("https://luban.m.qq.com/api/public/software-manager/softwareProxy"))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8,en-GB;q=0.7,en-US;q=0.6")
                .POST(HttpRequest.BodyPublishers.ofString(
                        "cmdid=3318&jprxReq[req][soft_id_list][]=" + app));
        HttpResponse<String> response = HttpSupport.send(client, requestBuilder);
        HttpSupport.require2xx(response, "tencent-software");
        JSONObject json = JSON.parseObject(response.body());
        JSONObject resp = json == null ? null : json.getJSONObject("resp");
        if (resp == null || !Integer.valueOf(0).equals(resp.getInteger("retCode"))) {
            return null;
        }
        var softList = resp.getJSONArray("soft_list");
        if (softList == null || softList.isEmpty()) {
            return null;
        }
        JSONObject softInfo = softList.getJSONObject(0);
        return softInfo == null ? null : FetchResult.ofVersion(softInfo.getString("ver_name"));
    }
}
