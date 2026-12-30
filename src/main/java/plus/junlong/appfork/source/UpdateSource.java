package plus.junlong.appfork.source;

import com.alibaba.fastjson2.JSONObject;

/**
 * 更新源：返回 null 表示无更新
 */
public interface UpdateSource {

    FetchResult fetch(UpdateContext context, JSONObject recipe);
}
