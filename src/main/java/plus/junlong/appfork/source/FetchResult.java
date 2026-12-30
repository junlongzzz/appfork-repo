package plus.junlong.appfork.source;

import plus.junlong.appfork.manifest.Artifact;

import java.util.List;

/**
 * checkver 抓取结果
 *
 * @param version           新版本号（null 表示不更新版本）
 * @param explicitArtifacts 脚本直接返回的产物（null 表示由 autoupdate 生成）
 * @param assets            远端附件（GitHub Release 等，用于 assetPattern / 校验和）
 */
public record FetchResult(String version, List<Artifact> explicitArtifacts, List<Asset> assets) {

    public static FetchResult ofVersion(String version) {
        return new FetchResult(version, null, null);
    }
}
