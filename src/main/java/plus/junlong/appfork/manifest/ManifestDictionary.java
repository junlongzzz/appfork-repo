package plus.junlong.appfork.manifest;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 清单平台与分类字典，顺序即规范输出顺序
 */
public final class ManifestDictionary {

    public static final Map<String, String> PLATFORMS;
    public static final Map<String, String> CATEGORIES;

    static {
        Map<String, String> platforms = new LinkedHashMap<>();
        platforms.put("windows", "Windows");
        platforms.put("linux", "Linux");
        platforms.put("mac", "macOS");
        platforms.put("android", "Android");
        platforms.put("extensions", "浏览器扩展");
        platforms.put("other", "Other");
        PLATFORMS = Collections.unmodifiableMap(platforms);

        Map<String, String> categories = new LinkedHashMap<>();
        categories.put("network", "网络应用");
        categories.put("chat", "社交沟通");
        categories.put("music", "音乐欣赏");
        categories.put("video", "视频播放");
        categories.put("graphics", "图形图像");
        categories.put("games", "游戏娱乐");
        categories.put("office", "办公学习");
        categories.put("reading", "阅读翻译");
        categories.put("development", "编程开发");
        categories.put("tools", "系统工具");
        categories.put("beautify", "主题美化");
        categories.put("others", "其他应用");
        categories.put("image", "系统镜像");
        CATEGORIES = Collections.unmodifiableMap(categories);
    }

    private ManifestDictionary() {
    }
}
