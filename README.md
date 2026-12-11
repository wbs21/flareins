# FlareIns

FlareIns 是一个以 **Bloom: Org-mode Notes & Tasks** 为底座二次开发的本地优先 Android 应用：
任务用本地 `.org` 文件，笔记用 Obsidian 兼容的 `.md` 文件，并内置局域网（LAN）同步。

- **任务**：本地 `.org`，议程、提醒、完成、计划日期、归档。
- **笔记**：Obsidian 兼容 `.md` + frontmatter，阅读/编辑、Wiki 双链、标签、搜索。
- **同步**：局域网同步整个 Vault，手机与 Obsidian 共用 `Vault/FlareIns/{tasks,checkins,account,notes}` 布局。
- **备份**：自动增量备份 + 定期完整备份，支持选择时间点恢复。
- **设计**：沿用 Bloom 的原生组件与 IBM Plex 字体，不引入新的设计系统。

## 原始项目与许可

本应用衍生自 Bloom（原 Grove），并非 Bloom 官方版本，与原作者无关。

- 原项目：Bloom: Org-mode Notes & Tasks
- 作者：Rajath Ramakrishna
- 上游仓库：<https://github.com/rrajath/bloom>
- 许可：Apache License 2.0（完整文本见 [LICENSE](LICENSE)）

相对上游的主要改动：

1. 精简原有功能与入口；
2. 统一 Vault 布局：任务、打卡、记账和笔记分别位于 `FlareIns/` 下；
3. 新增全 Vault 局域网同步与 Obsidian Companion 插件；
4. 新增自动增量/完整备份和恢复点选择。

## 工程结构

| 路径 | 说明 |
|---|---|
| `app/` | Android 应用（UI、任务、设置、Widget 等） |
| `notes-engine/` | Markdown / frontmatter / 索引 / 双链引擎 |
| `notes-sync/` | LAN 同步协议、文件传输、记录合并、冲突与恢复 |
| `contract/` | Android / TypeScript 共享的合并与协议测试向量 |
| `macrobenchmark/` | 启动与性能基准 |
| `docs/flareins/` | FlareIns UI 原型与实现清单 |

Obsidian 插件已拆分到独立仓库：[`wbs21/FlareIns-Companion`](https://github.com/wbs21/FlareIns-Companion)。

## 同步与备份

同步以整个 Vault 为根：

```text
Vault/
└── FlareIns/
    ├── tasks/      任务 .org
    ├── checkins/   打卡 .org
    ├── account/    记账 .org
    └── notes/      笔记与附件
```

- 任务、打卡、记账走记录级合并，避免同一文件反复产生冲突副本。
- 笔记与附件走文件级同步；冲突会保留双份供用户选择。
- 同步状态、记录基线和因果元数据由 `SyncTransaction` 统一回滚。
- 自动备份默认每天增量、每 30 天完整；默认保留 60 份增量和 10 份完整。
- 旧版 `flareins-backup-*` 完整备份会作为恢复点永久保留。
- 恢复前会先校验备份点并创建安全备份，再按时间点合并。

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
