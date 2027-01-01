# AGENTS.md

This file provides implementation guidance for coding agents in this repository.

## Project Overview

AppFork is a CLI repository-updater for software manifests.

- Stack: Java 21, Spring Boot 4.0.2, Maven.
- Runtime type: non-web (`spring.main.web-application-type: none`).
- Main job: scan `plate/manifests`, run `checkver` sources, expand `autoupdate` artifacts, and rewrite YAML manifests when versions/artifacts change.
- Concurrency model: virtual threads + bounded concurrency (semaphore) in updater execution.

## Important Paths

- `src/main/java/plus/junlong/appfork/` - application and updater logic.
- `src/main/java/plus/junlong/appfork/manifest/` - dictionary, loader, schema + semantic validation, artifact model/inference.
- `src/main/java/plus/junlong/appfork/source/` - checkver sources (github/gitee/http/tencent/script).
- `src/main/java/plus/junlong/appfork/writer/ManifestWriter.java` - canonical idempotent YAML output + atomic write.
- `src/main/java/plus/junlong/appfork/script/` - script API + shared script variables.
- `src/test/java/plus/junlong/appfork/AppForkTests.java` - tests.
- `src/main/resources/application.yml` - default profile + repo path.
- `src/main/resources/application-test.yml` - test logging config.
- `src/main/resources/application-prod.yml` - prod logging config.
- `plate/manifests/` - active app manifests (YAML only, grouped by first letter/`#`).
- `plate/manifests-test/` - test manifests used when profile is `test`.
- `plate/scripts/` - Groovy scripts used only by `checkver.type: script`.
- `schema/manifest.schema.json` - single source of truth for the manifest contract.
- `.github/workflows/check-update.yml` - scheduled update runner.
- `.github/workflows/sync-to-gitee.yml` - mirror workflow.

## Build, Run, and Test Commands

Prerequisites:

- JDK 21
- Maven 3.9+
- No Maven wrapper in repo

Use these commands from repo root:

```bash
# compile + test + package jar
mvn package

# package only (CI style)
mvn -B -DskipTests=true package --file pom.xml

# run all tests
mvn test

# run a single test class
mvn test -Dtest=AppForkTests

# run a single test method
mvn test -Dtest=AppForkTests#canonicalDumpIsIdempotent

# validate all manifests against schema (no network)
java -jar ./target/appfork-repo-updater.jar --spring.profiles.active=prod --config.mode=validate

# clean artifacts
mvn clean

# run built jar (default profile = test)
java -jar ./target/appfork-repo-updater.jar

# run jar with prod profile
java -jar ./target/appfork-repo-updater.jar --spring.profiles.active=prod
```

Lint/format status:

- No dedicated lint command configured.
- No Checkstyle/Spotless/PMD/formatter plugin configured in `pom.xml`.

## Architecture Notes

- `AppForkApplication` sets timezone to `Asia/Shanghai` in static initializer and boots Spring.
- `Updater` (`@Component`, `CommandLineRunner`) orchestrates scan, validation and concurrent execution; supports `--config.mode=validate`.
- `manifest/` - dictionary, YAML loader, JSON Schema + semantic validator.
- `source/` - update sources: `github-release`, `gitee-release`, `http`, `tencent-software`, `script` (Groovy escape hatch).
- `writer/ManifestWriter` - fixed field order, idempotent YAML output, atomic write.
- `UpdateEngine` - runs checkver, expands autoupdate (artifacts/matrix), fills checksums, applies updates with downgrade guard and artifact validation.
- `ScriptUpdater` is the Groovy script contract: `Object checkUpdate(JSONObject manifest, JSONObject args)`.
- `ScriptVars` exposes shared constants (`USER_AGENT`, `HTTP_CLIENT`, `newHttpClientBuilder`).

Updater flow (high level):

1. Resolve manifest directory (`manifests` or `manifests-test` by profile) and schema (`schema/manifest.schema.json`).
2. Scan `.yaml` manifests; validate each against schema + semantic rules.
3. For each platform resolve checkver (platform-level overrides top-level) and fetch version (+ assets) via its source.
4. Expand autoupdate (`artifacts` templates, `assetPattern`, or `matrix`), fill `sha256`/`size` from checksum config.
5. Apply changes (skip downgrade / invalid artifact), rewrite manifest canonically only when changed.
6. Any manifest failure makes the process exit non-zero.

## Java Style Guidelines

Follow existing style in `Updater` and tests:

- Java version features: Java 21 syntax is allowed and used (`switch` expressions, pattern matching for `instanceof`).
- Class shape: prefer `final` for concrete utility/orchestrator classes when suitable.
- Package naming: lower-case package names under `plus.junlong.appfork`.
- Imports: keep grouped ordering as used in source files:
  1) third-party libs
  2) Spring/framework
  3) project-internal
  4) `java.*`
- Stdlib wildcard imports (`java.util.*`, `java.util.concurrent.*`) are acceptable in this codebase.
- Logging: use Lombok `@Slf4j`; use placeholder style (`{}`), avoid string concatenation.
- Log language: Chinese messages are common and acceptable; keep consistency in changed files.
- Constants: project commonly uses `private final` instance constants in `Updater`.
- Null/blank checks: prefer Hutool `StrUtil.isBlank()`.
- Regex checks: prefer Hutool `ReUtil.isMatch()` with precompiled `Pattern` fields.
- File I/O: prefer Hutool `FileUtil` over raw JDK utilities for read/write convenience.
- JSON: use fastjson2 `JSON` and `JSONObject` for manifest manipulation.
- YAML: use SnakeYAML; manifest output order and formatting are owned by `ManifestWriter` (keep tests/idempotency passing).
- Error handling: in concurrent blocks, catch broad `Exception`, log concise cause; restore interrupt flag when catching `InterruptedException`.
- URL validation: use `UrlUtil.isValidUrl` (absolute `http(s)://` only).
- Reflection/script loading: keep constructor/interface checks when changing script loading logic.

## Groovy Script Conventions

- File location: `plate/scripts/<script-name>.groovy`.
- Class name: always `UpdateScript`.
- Must implement `ScriptUpdater`.
- Method signature: `Object checkUpdate(JSONObject manifest, JSONObject args)`.
- Return conventions:
  - `null` => no update
  - `[version: 'x.y.z', artifacts: [[nameOrNull, url, type, arch?, scope?, sha256?, size?], ...]]` => preferred update payload
  - 网页/非文件链接必须显式返回 `type: 'web'`，不要依赖 URL 扩展名推断；与现有产物同 URL 时，脚本未提供的 name/type/arch/checksum 会沿用原元数据
  - `[version: 'x.y.z', url: ...]` => legacy payload, converted to artifacts by inferring `type`/`arch`
  - `[error: 'message']` => script execution error
- Legacy `url` may be `String`, `Map<String, String>`, or `List<String>`.
- Scripts generally avoid explicit `package`; loader injects package automatically when absent.
- Use `ScriptVars.HTTP_CLIENT` and `ScriptVars.USER_AGENT` for network calls when possible.

## Manifest Conventions

- Format: YAML only (`.yaml`).
- Directory pattern: `plate/manifests/<filename-first-letter-or-#>/<name>.yaml`.
- Stable identity: top-level `id` (lowercase, globally unique) is the app code used by consumers; renaming the file does not change app identity.
- Contract source of truth: `schema/manifest.schema.json`.
- Required keys: `id`, `name`, `author`, `homepage`, `description`, `categories`, `platforms`.
  - `platforms.<p>`: `version` (required), `artifacts` (list of typed artifacts), optional `checkver`/`autoupdate` overrides.
- Optional top-level: `logo`, `checkver`, `autoupdate`.
- Web page links (docs/store/homepage) use `type: web`; downloadable files use file types or `other` for unknown binaries/redirects.
- `artifacts` item: `url`, `type` required; `name` optional when arch/type already distinguishes artifacts, omit for generic arch/type labels; `arch`/`scope`/`sha256`/`size` optional.
- `checkver` types: `github-release`, `gitee-release`, `http`, `tencent-software`, `script`.
- `autoupdate` strategies: `artifacts` (explicit templates or `assetPattern`) and `matrix` (aqua-style `${os}/${arch}/${ext}` expansion with `overrides`/`exclude`).
- Optional `checksum`: `github-asset-digest` or `file` (`url` + `sha256` text).
- Download URLs must be absolute `http://` or `https://` URLs.
- Output is canonical via `ManifestWriter`; tests assert dumped YAML matches files.

## Testing Guidance

- Framework: JUnit 5 via Spring Boot starter test.
- Tests are in `src/test/java/plus/junlong/appfork/AppForkTests.java`.
- Current tests cover schema validation of all manifests, canonical dump idempotency, update guards, matrix autoupdate, checksum filling, script source conversion, and end-to-end autoupdate generation.
- Tests must not require external network access.
- When adding tests, keep method-targetable names so `-Dtest=Class#method` remains practical.
- When generating/editing manifests, run `mvn test` and the validate-mode CLI command.

## CI/CD Behavior

- `validate.yml` enforces `mvn test` + schema validate on manifest/schema/script/source changes.
- `check-update.yml` runs on schedule (`0 3/6 * * *`) and manual dispatch.
- `validate.yml` runs `mvn test` and validate mode on PR/push for manifest/schema/script/source changes.
- `check-update.yml` builds with `mvn -B -DskipTests=true package --file pom.xml`, passes `GITHUB_TOKEN`, runs jar with `--spring.profiles.active=prod`.
- Any manifest failure exits non-zero.
- If file changes exist, workflow auto-commits and pushes to current branch.
- A repository dispatch event then triggers gitee sync workflow.

## External Agent Rule Files

Checked in this repository:

- `.cursor/rules/` - not found
- `.cursorrules` - not found
- `.github/copilot-instructions.md` - not found

If these files are added later, treat them as higher-priority agent instructions and merge their guidance into this document.
