package plus.junlong.appfork.source;

import com.alibaba.fastjson2.JSONObject;
import plus.junlong.appfork.manifest.Artifact;

import java.nio.file.Path;
import java.util.List;

/**
 * 单个平台当前的检查上下文
 */
public record UpdateContext(
        Path repoPath,
        Path scriptsDir,
        String code,
        JSONObject manifest,
        String platform,
        String version,
        List<Artifact> artifacts) {
}
