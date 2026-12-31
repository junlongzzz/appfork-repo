package plus.junlong.appfork.manifest;

import com.alibaba.fastjson2.JSONObject;

import java.util.Map;

/**
 * 类型化产物：展示名称、绝对地址与架构/类型等元数据
 */
public record Artifact(String name, String url, String arch, String type, String scope, String sha256, Long size) {

    public JSONObject toJson() {
        JSONObject json = new JSONObject();
        if (name != null) {
            json.put("name", name);
        }
        json.put("url", url);
        if (arch != null) {
            json.put("arch", arch);
        }
        if (type != null) {
            json.put("type", type);
        }
        if (scope != null) {
            json.put("scope", scope);
        }
        if (sha256 != null) {
            json.put("sha256", sha256);
        }
        if (size != null) {
            json.put("size", size);
        }
        return json;
    }

    public static Artifact from(Object value) {
        if (value instanceof Artifact a) {
            return a;
        }
        if (value instanceof Map<?, ?> map) {
            Object nameValue = map.get("name");
            String name = nameValue instanceof String n && !n.isBlank() ? n : null;
            if (!(map.get("url") instanceof String u)) {
                return null;
            }
            String type = map.get("type") instanceof String s ? s : ArtifactInfer.inferType(u);
            String arch = map.get("arch") instanceof String s ? s : ArtifactInfer.inferArch((name != null ? name : "") + " " + u);
            String scope = map.get("scope") instanceof String s ? s : null;
            String sha256 = map.get("sha256") instanceof String s ? s : null;
            Long size = map.get("size") instanceof Number num ? num.longValue() : null;
            return new Artifact(name, u, arch, type, scope, sha256, size);
        }
        return null;
    }

    public Artifact withSha256(String newSha256, Long newSize) {
        return new Artifact(name, url, arch, type, scope, newSha256 != null ? newSha256 : sha256,
                newSize != null ? newSize : size);
    }
}
