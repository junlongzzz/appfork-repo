# AppFork Repository

本仓库为 [AppFork](https://junlong.plus/ztool/appfork) 远程软件仓库，通过 GitHub Actions 定时校验并自动同步软件清单。

[![Validate manifests](https://github.com/junlongzzz/appfork-repo/actions/workflows/validate.yml/badge.svg?branch=main)](https://github.com/junlongzzz/appfork-repo/actions/workflows/validate.yml)
[![Automatic check repository update](https://github.com/junlongzzz/appfork-repo/actions/workflows/check-update.yml/badge.svg?branch=main)](https://github.com/junlongzzz/appfork-repo/actions/workflows/check-update.yml)

## 仓库目录

- `schema/manifest.schema.json`：清单契约（JSON Schema），字段校验的唯一来源
- `plate/manifests/`：软件清单（仅 YAML），一个文件对应一个软件
- `plate/manifests-test/`：本地调试用测试清单
- `plate/scripts/`：Groovy 脚本（仅 `checkver.type: script` 时使用）
- `plate/deprecated/`：废弃清单与脚本归档，不参与扫描
- `src/`：清单校验与自动更新程序（Java 21 + Maven）

运行环境要求：`Java 21`、`Maven 3.9+`

## 工作原理

清单由两段声明组成：

- `checkver`：检测最新版本号（`github-release` / `gitee-release` / `http` / `tencent-software` / `script`）
- `autoupdate`：根据版本号生成各平台类型化产物 `artifacts`（`artifacts` 或 `matrix` 策略，可附带 `checksum`）

更新流程：遍历清单 → schema 校验 → `checkver` 取版本 → `autoupdate` 展开产物 → 回填校验和 → 只写变化字段（固定字段顺序、幂等 YAML、原子写回）。任一清单失败则进程退出非 0。

## 清单格式

- 路径：`plate/manifests/<文件名首字母或 #>/<任意文件名>.yaml`
- 稳定标识：顶层必填 `id`（小写、全局唯一），客户端与入库索引都以 `id` 为准；**重命名文件不会改变应用身份**（例如 `docker_compose.yaml` 的 `id` 为 `docker-compose`）
- 必填：`id`、`name`、`author`、`homepage`、`description`、`categories`、`platforms`
- 可选：`logo`、`checkver`、`autoupdate`
- `platforms.<平台>`：`version`（必填）、`artifacts`（可选，产物列表），平台块内可覆盖 `checkver`/`autoupdate`
- 平台键：`windows`、`linux`、`mac`、`android`、`extensions`、`other`
- 分类键：`network`、`chat`、`music`、`video`、`graphics`、`games`、`office`、`reading`、`development`、`tools`、`beautify`、`others`、`image`

### 产物（artifacts）

每个产物是一个对象：

| 字段 | 必填 | 说明 |
|---|---|---|
| `name` | 否 | 展示名称；类型/架构已可区分的产物可省略，前端按 `arch · 类型` 兜底展示 |
| `url` | 是 | 绝对 `http://` 或 `https://` 下载地址 |
| `type` | 是 | `exe`/`msi`/`msix`/`zip`/`7z`/`tar.gz`/`tar.xz`/`tgz`/`dmg`/`pkg`/`deb`/`rpm`/`appimage`/`apk`/`aab`/`ipa`/`jar`/`iso`/`sh`/`ps1`/`other`/`web`（网页链接） |
| `arch` | 否 | `x64`/`arm64`/`x86`/`armv7`/`universal`/`other` |
| `scope` | 否 | `user`/`machine`/`portable` |
| `sha256` | 否 | 64 位十六进制 SHA-256 |
| `size` | 否 | 文件字节数 |

### 完整示例

```yaml
id: demoapp
name: DemoApp
author: Demo
homepage: https://example.com
description: This is a demo app.
logo: https://example.com/logo.png
categories:
  - development
platforms:
  windows:
    version: 1.0.0
    artifacts:
      - name: Windows x64 Installer
        url: https://github.com/owner/repo/releases/download/v1.0.0/demo_1.0.0_x64.exe
        arch: x64
        type: exe
        sha256: 0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef
  linux:
    version: 1.0.0
    artifacts:
      - name: Linux amd64 tar.gz
        url: https://github.com/owner/repo/releases/download/v1.0.0/demo_1.0.0_amd64.tar.gz
        arch: x64
        type: tar.gz
checkver:
  type: github-release
  repo: owner/repo
autoupdate:
  strategy: artifacts
  artifacts:
    windows:
      - name: Windows ${version} x64
        url: https://github.com/owner/repo/releases/download/v${version}/demo_${version}_x64.exe
        arch: x64
        type: exe
    linux:
      - name: Linux ${version} amd64 tar.gz
        url: https://github.com/owner/repo/releases/download/v${version}/demo_${version}_amd64.tar.gz
        arch: x64
        type: tar.gz
  checksum:
    type: github-asset-digest
```

### checkver 类型

- `github-release`：`repo`，可选 `prerelease`、`tagRegex`（命名组 `version` 或第 1 组）
- `gitee-release`：`repo`，可选 `tagRegex`
- `http`：`url` + `extract`（`regex`/`jsonpath`/`xpath` 三选一）
- `tencent-software`：`category` + `app`（仅更新版本号）
- `script`：`script` + 可选 `args`，用于声明式配置无法覆盖的场景

### autoupdate 策略

**1. `strategy: artifacts`（默认，适合不规则命名）**

- `artifacts` 为平台 → 模板列表（顶层使用）或模板列表（平台块内使用）
- 模板支持 `url` 或 `assetPattern`（匹配 GitHub Release 附件名/标签），可选 `name`（无真名称可省略）、`arch`、`type`、`scope`、`sha256`
- `checksum.type`：`github-asset-digest`（取 Release 附件 digest）或 `file`（`url` 指向 sha256sum 文本）
- 无 `autoupdate` 时只更新版本号，保留已有 `artifacts`

**2. `strategy: matrix`（aqua 风格，适合规则命名）**

```yaml
autoupdate:
  strategy: matrix
  platforms: { windows: win, linux: linux }
  archs: { x64: amd64, arm64: arm64 }
  url: https://example.com/tool-${version}-${os}-${arch}.${ext}
  type: zip
  overrides:
    - platform: linux
      arch: x64
      type: tar.gz
  exclude:
    - platform: windows
      arch: arm64
```

占位符：`${version}`、`${clean}`、`${major}`、`${minor}`、`${patch}`、`${prerelease}`、`${buildmetadata}`，矩阵额外支持 `${os}`、`${arch}`、`${ext}`、`${platform}`。

### 脚本约定（`checkver.type: script`）

- 文件位置：`plate/scripts/<script>.groovy`；类名固定 `UpdateScript`，实现 `ScriptUpdater`
- 方法：`Object checkUpdate(JSONObject manifest, JSONObject args)`
- `manifest` 提供 `id`、`code`、`platform`、`version`、`artifacts` 及元数据；`url` 为兼容字段
- 返回 `null` 无更新；`[version: 'x.y.z', artifacts: [[name?, url, type, arch?, ...], ...]]` 更新；`[error: '原因']` 失败
- 网页链接必须显式写 `type: 'web'`；同 URL 的旧元数据（名称/类型/架构/校验码）会在脚本未声明时保留
- 兼容旧返回 `url`（字符串 / 列表 / 映射），会按扩展名自动推断 `type`/`arch`

## 本地校验与测试

```bash
# 运行测试（全量 schema 校验、规范输出幂等、策略/校验和/脚本源测试）
mvn test

# 仅校验清单（不联网、不写文件）
mvn -B -DskipTests=true package
java -jar ./target/appfork-repo-updater.jar --spring.profiles.active=prod --config.mode=validate

# 本地执行更新（默认 test profile，扫描 plate/manifests-test）
java -jar ./target/appfork-repo-updater.jar

# 本地执行更新（prod profile；建议设置 GITHUB_TOKEN 避免 GitHub API 限流）
GITHUB_TOKEN=xxx java -jar ./target/appfork-repo-updater.jar --spring.profiles.active=prod
```

## 维护提示

- 新增/修改清单后至少跑一次 `mvn test` 和 validate 命令
- GitHub 源优先声明 `checksum.type: github-asset-digest`，更新时自动回填 `sha256`/`size`
- 重命名清单文件时保持 `id` 不变，客户端链接与历史记录不会失效
- 作为归档的 `plate/deprecated/` 不参与校验与同步

**Inspired by [Scoop](https://scoop.sh)** · 欢迎 PR 新软件或维护现有软件~
