package plus.junlong.appfork.manifest;

import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 从 URL / 文件名推断产物类型与架构
 */
public final class ArtifactInfer {

    public static final Set<String> ARCHES = Set.of("x64", "arm64", "x86", "armv7", "universal", "other");
    public static final Set<String> TYPES = Set.of(
            "exe", "msi", "msix", "zip", "7z", "tar.gz", "tar.xz", "tgz", "dmg", "pkg",
            "deb", "rpm", "appimage", "apk", "aab", "ipa", "jar", "iso", "sh", "ps1", "other", "web");

    private static final Pattern ARM64 = Pattern.compile("(?i)(arm64|aarch64|arm-?v?8)");
    private static final Pattern ARMV7 = Pattern.compile("(?i)(armv7|armeabi-v7a|armhf|arm32)");
    private static final Pattern X64 = Pattern.compile("(?i)(x86[_-]?64|amd64|x64|win64|64[_-]?bit|64bit)");
    private static final Pattern X86 = Pattern.compile("(?i)(x86|i[3-6]86|win32|32[_-]?bit|32bit)");
    private static final Pattern UNIVERSAL = Pattern.compile("(?i)universal");

    private ArtifactInfer() {
    }

    public static String inferType(String url) {
        if (url == null) {
            return "other";
        }
        String lower = stripQuery(url).toLowerCase();
        if (lower.endsWith(".tar.gz")) return "tar.gz";
        if (lower.endsWith(".tar.xz")) return "tar.xz";
        if (lower.endsWith(".tgz")) return "tgz";
        String ext = lower.substring(lower.lastIndexOf('.') + 1);
        return switch (ext) {
            case "exe" -> "exe";
            case "msi" -> "msi";
            case "msix", "msixbundle" -> "msix";
            case "zip" -> "zip";
            case "7z" -> "7z";
            case "dmg" -> "dmg";
            case "pkg" -> "pkg";
            case "deb" -> "deb";
            case "rpm" -> "rpm";
            case "appimage" -> "appimage";
            case "apk" -> "apk";
            case "aab" -> "aab";
            case "ipa" -> "ipa";
            case "jar" -> "jar";
            case "iso" -> "iso";
            case "sh" -> "sh";
            case "ps1" -> "ps1";
            default -> "other";
        };
    }

    public static String inferArch(String text) {
        if (text == null) {
            return null;
        }
        if (UNIVERSAL.matcher(text).find()) {
            return "universal";
        }
        if (ARM64.matcher(text).find()) {
            return "arm64";
        }
        if (ARMV7.matcher(text).find()) {
            return "armv7";
        }
        if (X64.matcher(text).find()) {
            return "x64";
        }
        if (X86.matcher(text).find()) {
            return "x86";
        }
        return null;
    }

    private static String stripQuery(String url) {
        int hash = url.indexOf('#');
        if (hash >= 0) url = url.substring(0, hash);
        int q = url.indexOf('?');
        if (q >= 0) url = url.substring(0, q);
        return url;
    }
}
