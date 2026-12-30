package plus.junlong.appfork.util;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 模板占位符替换：${version}/${clean}/${major}/${minor}/${patch}/${prerelease}/${buildmetadata}，
 * 以及自定义变量（如 ${os}/${arch}/${ext}）
 */
public final class PlaceholderUtil {

    private static final Pattern PLACEHOLDER = Pattern.compile("\\$\\{?(?<type>[a-zA-Z]+)}?");
    private static final Pattern SEMVER = Pattern.compile(
            "^(?<major>0|[1-9]\\d*)\\.(?<minor>0|[1-9]\\d*)\\.(?<patch>0|[1-9]\\d*)"
                    + "(?:-(?<prerelease>(?:0|[1-9]\\d*|\\d*[a-zA-Z-][0-9a-zA-Z-]*)"
                    + "(?:\\.(?:0|[1-9]\\d*|\\d*[a-zA-Z-][0-9a-zA-Z-]*))*))?"
                    + "(?:\\+(?<buildmetadata>[0-9a-zA-Z-]+(?:\\.[0-9a-zA-Z-]+)*))?$");

    private PlaceholderUtil() {
    }

    public static String expand(String template, String version) {
        return expand(template, version, Map.of());
    }

    public static String expand(String template, String version, Map<String, String> vars) {
        if (template == null || template.isEmpty()) {
            return template;
        }
        Matcher semVer = version == null ? null : SEMVER.matcher(version);
        boolean isSemVer = semVer != null && semVer.find();
        Matcher matcher = PLACEHOLDER.matcher(template);
        StringBuilder sb = new StringBuilder();
        while (matcher.find()) {
            String type = matcher.group("type").toLowerCase();
            String replacement = null;
            if (vars != null && vars.containsKey(type)) {
                replacement = vars.get(type);
            } else if (version != null) {
                replacement = switch (type) {
                    case "version" -> version;
                    case "cleanversion", "clean" -> version.replaceAll("\\D", "");
                    case "majorversion", "major" -> isSemVer ? semVer.group("major") : null;
                    case "minorversion", "minor" -> isSemVer ? semVer.group("minor") : null;
                    case "patchversion", "patch" -> isSemVer ? semVer.group("patch") : null;
                    case "prereleaseversion", "prerelease" -> isSemVer ? semVer.group("prerelease") : null;
                    case "buildmetadataversion", "buildmetadata" -> isSemVer ? semVer.group("buildmetadata") : null;
                    default -> null;
                };
            }
            matcher.appendReplacement(sb, Matcher.quoteReplacement(replacement != null ? replacement : matcher.group()));
        }
        matcher.appendTail(sb);
        return sb.toString();
    }
}
