package plus.junlong.appfork.manifest;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * 清单加载：只支持 YAML，解析结果保持字段插入顺序
 */
public final class ManifestLoader {

    private ManifestLoader() {
    }

    public static JSONObject read(Path file) throws IOException {
        String content = Files.readString(file);
        Object raw = new Yaml().load(content);
        if (raw == null) {
            return null;
        }
        return JSON.parseObject(JSON.toJSONString(raw));
    }

    /**
     * 扫描目录下所有 .yaml 清单
     */
    public static List<Path> scan(Path manifestsDir) throws IOException {
        try (var stream = Files.walk(manifestsDir)) {
            return stream.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().toLowerCase().endsWith(".yaml"))
                    .sorted()
                    .toList();
        }
    }
}
