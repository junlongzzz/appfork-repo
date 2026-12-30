package plus.junlong.appfork;

import cn.hutool.core.date.BetweenFormatter;
import cn.hutool.core.date.DateUtil;
import com.alibaba.fastjson2.JSONObject;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;
import plus.junlong.appfork.manifest.ManifestLoader;
import plus.junlong.appfork.manifest.ManifestSchemaValidator;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.LongAdder;

/**
 * 入口：扫描清单目录，校验并执行更新（或仅校验）
 */
@Component
@Slf4j
public final class Updater implements CommandLineRunner {

    private static final int SYNC_NONE = 0;
    private static final int SYNC_UPDATE = 1;
    private static final int SYNC_ERROR = 2;

    @Value("${config.repo-path}")
    private String repoPath;

    @Value("${spring.profiles.active}")
    private String activeProfile;

    @Value("${config.mode:update}")
    private String mode;

    @Override
    public void run(String... args) throws Exception {
        Path plateDir = Path.of(repoPath);
        Path manifestsDir = plateDir.resolve("manifests" + ("test".equals(activeProfile) ? "-test" : ""));
        Path scriptsDir = plateDir.resolve("scripts");
        Path schemaFile = ManifestSchemaValidator.defaultSchemaPath(plateDir);

        if (!Files.isDirectory(manifestsDir)) {
            throw new IllegalStateException("清单文件目录不存在: " + manifestsDir.toAbsolutePath());
        }
        List<Path> manifests = ManifestLoader.scan(manifestsDir);
        if (manifests.isEmpty()) {
            throw new IllegalStateException("目录内无清单文件: " + manifestsDir.toAbsolutePath());
        }
        ManifestSchemaValidator validator = new ManifestSchemaValidator(schemaFile, scriptsDir);
        checkUniqueIds(manifests);
        log.info("扫描到清单 {} 个，模式 {}", manifests.size(), mode);

        if ("validate".equalsIgnoreCase(mode)) {
            validateAll(manifests, validator);
            return;
        }

        long startTime = System.currentTimeMillis();
        LongAdder[] counters = {new LongAdder(), new LongAdder(), new LongAdder()};
        Semaphore semaphore = new Semaphore(20);
        ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
        try (UpdateEngine engine = new UpdateEngine(plateDir, scriptsDir)) {
            List<CompletableFuture<Void>> futures = manifests.stream()
                    .map(file -> CompletableFuture.runAsync(() -> {
                        try {
                            semaphore.acquire();
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            return;
                        }
                        try {
                            counters[sync(engine, validator, file)].increment();
                        } catch (Exception e) {
                            log.error("处理清单 [{}] 失败: {}", file.getFileName(), e.toString());
                            counters[SYNC_ERROR].increment();
                        } finally {
                            semaphore.release();
                        }
                    }, executor))
                    .toList();
            try {
                CompletableFuture.allOf(futures.toArray(new CompletableFuture[0])).get(3, TimeUnit.HOURS);
            } catch (TimeoutException e) {
                log.error("同步超时（3 小时），强制终止未完成的任务");
                counters[SYNC_ERROR].increment();
            }
        } finally {
            executor.shutdownNow();
        }
        log.info("同步完成: 更新 {} 个, 失败 {} 个, 未更新 {} 个",
                counters[SYNC_UPDATE].sum(), counters[SYNC_ERROR].sum(), counters[SYNC_NONE].sum());
        log.info("同步耗时: {}", DateUtil.formatBetween(System.currentTimeMillis() - startTime, BetweenFormatter.Level.MILLISECOND));
        if (counters[SYNC_ERROR].sum() > 0) {
            throw new IllegalStateException("有 " + counters[SYNC_ERROR].sum() + " 个清单同步失败");
        }
    }

    /**
     * 全局校验 id 唯一：id 是应用稳定标识，改名不影响身份
     */
    private void checkUniqueIds(List<Path> manifests) {
        java.util.Map<String, Path> seen = new java.util.HashMap<>();
        java.util.List<String> duplicates = new java.util.ArrayList<>();
        for (Path file : manifests) {
            try {
                JSONObject manifest = ManifestLoader.read(file);
                Object idValue = manifest == null ? null : manifest.get("id");
                if (idValue instanceof String id && !id.isBlank()) {
                    Path existing = seen.putIfAbsent(id, file);
                    if (existing != null) {
                        duplicates.add(id + " (" + existing.getFileName() + " / " + file.getFileName() + ")");
                    }
                }
            } catch (Exception ignored) {
                // 解析失败由后续校验处理
            }
        }
        if (!duplicates.isEmpty()) {
            throw new IllegalStateException("重复的清单 id: " + String.join(", ", duplicates));
        }
    }

    private void validateAll(List<Path> manifests, ManifestSchemaValidator validator) throws Exception {
        int errorCount = 0;
        for (Path file : manifests) {
            try {
                JSONObject manifest = ManifestLoader.read(file);
                List<String> errors = manifest == null
                        ? List.of("清单内容为空")
                        : validator.validate(manifest, file);
                if (!errors.isEmpty()) {
                    errorCount++;
                    log.error("清单 [{}] 校验失败:", file.getFileName());
                    for (String error : errors) {
                        log.error("  - {}", error);
                    }
                }
            } catch (Exception e) {
                errorCount++;
                log.error("清单 [{}] 解析失败: {}", file.getFileName(), e.toString());
            }
        }
        log.info("校验完成: 共 {} 个清单, 失败 {} 个", manifests.size(), errorCount);
        if (errorCount > 0) {
            throw new IllegalStateException("有 " + errorCount + " 个清单校验失败");
        }
    }

    private int sync(UpdateEngine engine, ManifestSchemaValidator validator, Path file) throws Exception {
        JSONObject manifest = ManifestLoader.read(file);
        List<String> errors = manifest == null
                ? List.of("清单内容为空")
                : validator.validate(manifest, file);
        if (!errors.isEmpty()) {
            log.error("清单 [{}] 校验失败: {}", file.getFileName(), String.join("; ", errors));
            return SYNC_ERROR;
        }
        if (engine.process(file, manifest)) {
            engine.write(file, manifest);
            return SYNC_UPDATE;
        }
        return SYNC_NONE;
    }
}
