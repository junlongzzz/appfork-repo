package plus.junlong.appfork.source;

/**
 * 远端发布附件
 */
public record Asset(String name, String label, String url, String sha256, Long size) {

    public String displayName() {
        return label != null && !label.isBlank() ? label : name;
    }
}
