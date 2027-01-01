package plus.junlong.appfork;

import com.alibaba.fastjson2.JSONObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import plus.junlong.appfork.manifest.Artifact;
import plus.junlong.appfork.manifest.ManifestLoader;
import plus.junlong.appfork.manifest.ManifestSchemaValidator;
import plus.junlong.appfork.source.Asset;
import plus.junlong.appfork.source.FetchResult;
import plus.junlong.appfork.source.ScriptSource;
import plus.junlong.appfork.source.UpdateContext;
import plus.junlong.appfork.source.UpdateException;
import plus.junlong.appfork.writer.ManifestWriter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

public class AppForkTests {

    private static final Path PLATE = Path.of("plate");
    private static final Path MANIFESTS = PLATE.resolve("manifests");
    private static final Path SCRIPTS = PLATE.resolve("scripts");

    private ManifestSchemaValidator validator() {
        return new ManifestSchemaValidator(
                ManifestSchemaValidator.defaultSchemaPath(PLATE), SCRIPTS);
    }

    @Test
    public void allManifestsPassSchemaValidation() throws Exception {
        ManifestSchemaValidator validator = validator();
        List<Path> files = ManifestLoader.scan(MANIFESTS);
        assertFalse(files.isEmpty());
        for (Path file : files) {
            JSONObject manifest = ManifestLoader.read(file);
            assertNotNull(manifest, "清单为空: " + file);
            List<String> errors = validator.validate(manifest, file);
            assertTrue(errors.isEmpty(), file + " 校验失败: " + String.join("; ", errors));
        }
    }

    @Test
    public void unknownFieldIsRejected() throws Exception {
        Path file = MANIFESTS.resolve("b/bing-wallpaper.yaml");
        JSONObject manifest = ManifestLoader.read(file);
        manifest.put("unknownField", "x");
        List<String> errors = validator().validate(manifest, file);
        assertFalse(errors.isEmpty(), "未知字段应校验失败");
    }

    @Test
    public void canonicalDumpIsIdempotent() throws Exception {
        for (Path file : ManifestLoader.scan(MANIFESTS)) {
            JSONObject manifest = ManifestLoader.read(file);
            String original = Files.readString(file);
            String dumped = ManifestWriter.dump(manifest);
            assertEquals(normalize(original), normalize(dumped), "规范输出与文件不一致: " + file);
        }
    }

    private static String normalize(String text) {
        return text.replace("\r\n", "\n").replaceAll("\\s+$", "");
    }

    @Test
    public void applyUpdateWritesVersionAndDownloads() {
        UpdateEngine engine = new UpdateEngine(PLATE, SCRIPTS);
        JSONObject manifest = new JSONObject();
        JSONObject block = new JSONObject();
        block.put("version", "1.2.3");
        JSONObject old = new JSONObject();
        old.put("name", "old");
        old.put("url", "https://example.com/old.zip");
        old.put("type", "zip");
        block.put("artifacts", List.of(old));
        manifest.put("platforms", Map.of("windows", block));

        boolean changed = engine.applyUpdate(manifest, block, "demo", "windows", "1.2.4",
                List.of(new Artifact("new", "https://example.com/new.zip", "x64", "zip", null, null, null)));

        assertTrue(changed);
        assertEquals("1.2.4", block.getString("version"));
        assertEquals("new", block.getJSONArray("artifacts").getJSONObject(0).getString("name"));
    }

    @Test
    public void applyUpdateRejectsDowngrade() {
        UpdateEngine engine = new UpdateEngine(PLATE, SCRIPTS);
        JSONObject block = new JSONObject();
        block.put("version", "2.0.0");
        boolean changed = engine.applyUpdate(new JSONObject(), block, "demo", "windows", "1.9.0", null);
        assertFalse(changed);
        assertEquals("2.0.0", block.getString("version"));
    }

    @Test
    public void applyUpdateRejectsInvalidDownloadUrl() {
        UpdateEngine engine = new UpdateEngine(PLATE, SCRIPTS);
        JSONObject block = new JSONObject();
        block.put("version", "1.0.0");
        boolean changed = engine.applyUpdate(new JSONObject(), block, "demo", "windows", "1.0.0",
                List.of(new Artifact("bad", "//example.com/a.zip", null, "zip", null, null, null)));
        assertFalse(changed);
        assertNull(block.get("artifacts"));
    }

    @Test
    public void scriptSourceConvertsLegacyResult(@TempDir Path tempDir) throws Exception {
        Files.writeString(tempDir.resolve("demo.groovy"), """
                import com.alibaba.fastjson2.JSONObject
                import plus.junlong.appfork.script.ScriptUpdater
                class UpdateScript implements ScriptUpdater {
                    Object checkUpdate(JSONObject manifest, JSONObject args) {
                        return [version: '2.0.0', url: ['安装版': 'https://example.com/demo-2.0.0.exe']]
                    }
                }
                """);
        JSONObject manifest = new JSONObject();
        manifest.put("name", "Demo");
        manifest.put("homepage", "https://example.com");
        JSONObject recipe = new JSONObject();
        recipe.put("script", "demo");
        UpdateContext context = new UpdateContext(PLATE, tempDir, "demo", manifest, "windows", "1.0.0",
                List.of(new Artifact("old", "https://example.com/old.exe", null, "exe", null, null, null)));

        try (ScriptSource source = new ScriptSource()) {
            FetchResult result = source.fetch(context, recipe);
            assertNotNull(result);
            assertEquals("2.0.0", result.version());
            assertEquals(1, result.explicitArtifacts().size());
            assertEquals("安装版", result.explicitArtifacts().get(0).name());
            assertEquals("https://example.com/demo-2.0.0.exe", result.explicitArtifacts().get(0).url());
            assertEquals("exe", result.explicitArtifacts().get(0).type());
        }
    }

    @Test
    public void scriptSourcePreservesExistingMetadataForSameUrl(@TempDir Path tempDir) throws Exception {
        Files.writeString(tempDir.resolve("web.groovy"), """
                import com.alibaba.fastjson2.JSONObject
                import plus.junlong.appfork.script.ScriptUpdater
                class UpdateScript implements ScriptUpdater {
                    Object checkUpdate(JSONObject manifest, JSONObject args) {
                        return [version: '2.0.0', url: 'https://example.com/docs']
                    }
                }
                """);
        Files.writeString(tempDir.resolve("web-artifacts.groovy"), """
                import com.alibaba.fastjson2.JSONObject
                import plus.junlong.appfork.script.ScriptUpdater
                class UpdateScript implements ScriptUpdater {
                    Object checkUpdate(JSONObject manifest, JSONObject args) {
                        return [version: '2.0.0', artifacts: [[url: 'https://example.com/docs']]]
                    }
                }
                """);
        JSONObject manifest = new JSONObject();
        manifest.put("name", "Demo");
        manifest.put("homepage", "https://example.com");
        List<Artifact> existing = List.of(new Artifact("官方文档", "https://example.com/docs", null, "web", null, null, null));
        UpdateContext context = new UpdateContext(PLATE, tempDir, "demo", manifest, "windows", "1.0.0", existing);

        try (ScriptSource source = new ScriptSource()) {
            JSONObject legacyRecipe = new JSONObject();
            legacyRecipe.put("script", "web");
            FetchResult legacy = source.fetch(context, legacyRecipe);
            assertEquals("官方文档", legacy.explicitArtifacts().get(0).name());
            assertEquals("web", legacy.explicitArtifacts().get(0).type());

            JSONObject artifactsRecipe = new JSONObject();
            artifactsRecipe.put("script", "web-artifacts");
            FetchResult explicit = source.fetch(context, artifactsRecipe);
            assertEquals("官方文档", explicit.explicitArtifacts().get(0).name());
            assertEquals("web", explicit.explicitArtifacts().get(0).type());
        }
    }

    @Test
    public void scriptSourcePropagatesError(@TempDir Path tempDir) throws Exception {
        Files.writeString(tempDir.resolve("bad.groovy"), """
                import com.alibaba.fastjson2.JSONObject
                import plus.junlong.appfork.script.ScriptUpdater
                class UpdateScript implements ScriptUpdater {
                    Object checkUpdate(JSONObject manifest, JSONObject args) {
                        return [error: 'boom']
                    }
                }
                """);
        JSONObject recipe = new JSONObject();
        recipe.put("script", "bad");
        UpdateContext context = new UpdateContext(PLATE, tempDir, "bad", new JSONObject(), "windows", "1.0.0", List.of());
        try (ScriptSource source = new ScriptSource()) {
            assertThrows(UpdateException.class, () -> source.fetch(context, recipe));
        }
    }

    @Test
    public void matrixStrategyExpandsPlatformsAndOverrides() {
        UpdateEngine engine = new UpdateEngine(PLATE, SCRIPTS);
        JSONObject autoupdate = JSONObject.parseObject("""
                {
                  "strategy": "matrix",
                  "platforms": {"windows": "win", "linux": "linux"},
                  "archs": {"x64": "amd64", "arm64": "arm64"},
                  "url": "https://example.com/tool-${version}-${os}-${arch}.${ext}",
                  "type": "zip",
                  "exclude": [{"platform": "windows", "arch": "arm64"}],
                  "overrides": [{"platform": "linux", "arch": "x64", "type": "tar.gz"}]
                }
                """);
        List<Artifact> windows = engine.resolveAutoupdateForTest(autoupdate, "windows", "2.0.0", null);
        assertEquals(1, windows.size());
        assertEquals("https://example.com/tool-2.0.0-win-amd64.zip", windows.get(0).url());
        assertEquals("x64", windows.get(0).arch());
        assertEquals("zip", windows.get(0).type());

        List<Artifact> linux = engine.resolveAutoupdateForTest(autoupdate, "linux", "2.0.0", null);
        assertEquals(2, linux.size());
        assertEquals("https://example.com/tool-2.0.0-linux-amd64.tar.gz", linux.get(0).url());
        assertEquals("tar.gz", linux.get(0).type());
        assertEquals("https://example.com/tool-2.0.0-linux-arm64.zip", linux.get(1).url());
    }

    @Test
    public void checksumFillsFromGithubAssetDigest() {
        UpdateEngine engine = new UpdateEngine(PLATE, SCRIPTS);
        JSONObject checksum = JSONObject.parseObject("{\"type\": \"github-asset-digest\"}");
        List<Artifact> artifacts = List.of(
                new Artifact("win", "https://example.com/tool.zip", "x64", "zip", null, null, null));
        List<Asset> assets = List.of(new Asset("tool.zip", null, "https://example.com/tool.zip",
                "a".repeat(64), 123L));
        List<Artifact> result = engine.applyChecksumForTest(checksum, artifacts, "1.0.0", assets);
        assertEquals("a".repeat(64), result.get(0).sha256());
        assertEquals(123L, result.get(0).size());
    }

    @Test
    public void engineGeneratesArtifactsFromAutoupdate(@TempDir Path tempDir) throws Exception {
        Files.writeString(tempDir.resolve("ver.groovy"), """
                import com.alibaba.fastjson2.JSONObject
                import plus.junlong.appfork.script.ScriptUpdater
                class UpdateScript implements ScriptUpdater {
                    Object checkUpdate(JSONObject manifest, JSONObject args) {
                        return [version: '2.0.0']
                    }
                }
                """);
        Path manifestFile = tempDir.resolve("demo.yaml");
        JSONObject manifest = JSONObject.parseObject("""
                {
                  "id": "demo",
                  "name": "Demo",
                  "platforms": {
                    "windows": {
                      "version": "1.0.0",
                      "artifacts": [{"name": "old", "url": "https://example.com/1.0.0/demo.exe", "type": "exe"}]
                    }
                  },
                  "checkver": {"type": "script", "script": "ver"},
                  "autoupdate": {
                    "strategy": "artifacts",
                    "artifacts": {
                      "windows": [{"url": "https://example.com/${version}/demo.exe"}]
                    }
                  }
                }
                """);
        try (UpdateEngine engine = new UpdateEngine(tempDir, tempDir)) {
            assertTrue(engine.process(manifestFile, manifest));
        }
        JSONObject block = manifest.getJSONObject("platforms").getJSONObject("windows");
        assertEquals("2.0.0", block.getString("version"));
        JSONObject artifact = block.getJSONArray("artifacts").getJSONObject(0);
        assertEquals("https://example.com/2.0.0/demo.exe", artifact.getString("url"));
        assertEquals("exe", artifact.getString("type"));
        assertNull(artifact.get("name"));
    }
}
