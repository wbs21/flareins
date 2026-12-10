# FlareIns

FlareIns 是一个以 **Bloom: Org-mode Notes & Tasks** 为底座二次开发的本地优先 Android 应用：
任务用本地 `.org` 文件，笔记用 Obsidian 兼容的 `.md` 文件，并内置局域网（LAN）同步。

- **任务**：本地 `.org`，议程、提醒、完成、计划日期、归档。
- **笔记**：Obsidian 兼容 `.md` + frontmatter，阅读/编辑、Wiki 双链、标签、搜索。
- **同步**：仅同步 `notes/`，支持设备配对、向量时钟、冲突副本与恢复。
- **设计**：沿用 Bloom 的原生组件与 IBM Plex 字体，不引入新的设计系统。
- **下载**：GitHub Release 提供签名 APK / AAB。

## 原始项目与许可

本应用衍生自 Bloom（原 Grove），并非 Bloom 官方版本，与原作者无关。

- 原项目：Bloom: Org-mode Notes & Tasks
- 作者：Rajath Ramakrishna
- 上游仓库：<https://github.com/rrajath/bloom>
- 许可：Apache License 2.0（完整文本见 [LICENSE](LICENSE)）

相对上游的主要改动：

1. 精简原有功能与入口；
2. 任务与笔记数据根分离（`tasks/` 与 `notes/`）；
3. 新增仅覆盖 `notes/` 的局域网同步。

## 工程结构

| 路径 | 说明 |
|---|---|
| `app/` | Android 应用（UI、任务、设置、Widget 等） |
| `notes-engine/` | Markdown / frontmatter / 索引 / 双链引擎 |
| `notes-sync/` | 仅笔记的 LAN 同步协议、冲突与恢复 |
| [`FlareIns-Companion`](https://github.com/wbs21/FlareIns-Companion) | Obsidian Companion 插件（独立仓库） |
| `contract/` | LAN 协议测试向量 |
| `macrobenchmark/` | 启动与性能基准 |
| `docs/flareins/` | FlareIns UI 原型与实现清单 |

## 构建

需要 JDK 17+ 与 Android SDK（compileSdk 36）。

```sh
./gradlew :app:assembleDebug          # 调试 APK
./gradlew testDebugUnitTest           # 所有模块单元测试
./gradlew :notes-engine:test          # 笔记引擎测试
./gradlew :notes-sync:test            # 同步测试
```

`versionName` / `versionCode` 以 `gradle.properties` 为准；日常以
`./gradlew :app:compileDebugKotlin` 做快速编译校验。
