package plus.junlong.appfork.util;

import java.util.regex.Pattern;

/**
 * URL 工具：仅接受 http/https 绝对地址
 */
public final class UrlUtil {

    private static final Pattern URL_PATTERN = Pattern.compile("^https?://[\\w.-]+(?:\\.[\\w.-]+)+[\\w\\-._~:/?#\\[\\]@!$&'()*+,;=%]*$");

    private UrlUtil() {
    }

    public static boolean isValidUrl(String url) {
        return url != null && URL_PATTERN.matcher(url).matches();
    }

    public static boolean isValidUrl(Object value) {
        return value instanceof String s && isValidUrl(s);
    }

    /**
     * 取 URL 最后一段作为下载文件名
     */
    public static String fileName(String url) {
        if (url == null || url.isBlank()) {
            return "下载";
        }
        String path = url;
        int hash = path.indexOf('#');
        if (hash >= 0) {
            path = path.substring(0, hash);
        }
        int query = path.indexOf('?');
        if (query >= 0) {
            path = path.substring(0, query);
        }
        int slash = path.lastIndexOf('/');
        String name = slash >= 0 ? path.substring(slash + 1) : path;
        return name.isBlank() ? "下载" : name;
    }
}
