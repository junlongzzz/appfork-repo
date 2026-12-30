package plus.junlong.appfork.util;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 版本号工具：支持数字点分版本比较（可带后缀），无法比较时返回 null
 */
public final class VersionUtil {

    private static final Pattern NUMERIC_PREFIX = Pattern.compile("^(\\d+(?:\\.\\d+)*).*$");

    private VersionUtil() {
    }

    /**
     * 比较两个版本号。
     *
     * @return 负数 / 0 / 正数；任一方不是数字点分版本时返回 null
     */
    public static Integer compare(String left, String right) {
        List<Integer> l = parse(left);
        List<Integer> r = parse(right);
        if (l == null || r == null) {
            return null;
        }
        int max = Math.max(l.size(), r.size());
        for (int i = 0; i < max; i++) {
            int lv = i < l.size() ? l.get(i) : 0;
            int rv = i < r.size() ? r.get(i) : 0;
            if (lv != rv) {
                return Integer.compare(lv, rv);
            }
        }
        return 0;
    }

    private static List<Integer> parse(String version) {
        if (version == null) {
            return null;
        }
        Matcher matcher = NUMERIC_PREFIX.matcher(version.trim());
        if (!matcher.matches()) {
            return null;
        }
        String[] parts = matcher.group(1).split("\\.");
        List<Integer> result = new ArrayList<>(parts.length);
        try {
            for (String part : parts) {
                result.add(Integer.parseInt(part));
            }
        } catch (NumberFormatException e) {
            return null;
        }
        return result;
    }
}
