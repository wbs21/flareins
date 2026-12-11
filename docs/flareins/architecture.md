# FlareIns 架构与模块边界

本文记录当前代码的真实分层，供后续改动判断「代码该放哪、依赖能否加」。
历史迁移计划见 [implementation-plan.md](implementation-plan.md) 与
[task-editor-module-plan.md](task-editor-module-plan.md)；其中与现状冲突的
部分以本文为准。

## 1. 分层总览

```text
:app（唯一 Composition Root：Activity / Service / 手动 DI / SAF / Room 适配 /
      Host 端口实现；负责把下面各层组合起来）

  ├─ feature 层（彼此不依赖，只经 :app 注入的 Host 端口通信）
  │    :feature-notes   → :notes-engine, :core-ui, :core-model
  │    :feature-agenda  → :core-agenda, :task-editor, :attach, :org-editor-ui
  │    :feature-checkin → :flare-record, :core-org, :core-ui
  │    :feature-account → :flare-record, :core-org, :core-ui
  │    :feature-widget  → :core-agenda, :attach-ui, :org-editor-ui
  │
  ├─ UI / 编辑器库
  │    :task-editor    → :core-org, :core-model, :core-ui, :attach,
  │                       :attach-ui, :org-editor-ui
  │    :org-editor-ui  → :core-org, :core-model, :core-ui, :attach, :attach-ui
  │    :attach-ui      → :attach, :core-ui, :core-model, :core-org
  │    :core-ui        → :attach, :core-model, :core-org
  │
  ├─ 领域 / 同步
  │    :notes-engine     （无项目依赖）
  │    :notes-sync       → :notes-engine
  │    :flare-record     → :core-org, :notes-engine, :notes-sync
  │    :core-agenda      → :core-model, :core-org, :core-ui
  │
  ├─ 基础层
  │    :attach           → :core-org, :core-model
  │    :core-model       → :core-org
  │    :core-org         （纯 Kotlin/JVM，无项目依赖）
  │
  └─ 适配侧支（仅 :app 使用，不进入 feature / 编辑器依赖链）
       :core-data（Room 实体/DAO/数据库、RoomNoteIndex）
       → :core-org, :core-model
```

箭头 `A → B` 表示「A 依赖 B」。`task-editor`、`attach`、`core-ui` 与各
feature 都不依赖 `:core-data`；Room 实体/DAO 位于 `:core-data`，Room 数据库
装配与 SAF 适配由 `:app` 负责。

规则（由 `app/src/test/.../ArchitectureBoundariesTest.kt` 与根项目的
`verifyModuleGraph` 任务共同强制）：

1. feature 模块之间**互不依赖**，只通过 `:app` 注入的 Host 端口组合。
2. 任何 library 模块不得 import `com.rrajath.grove.ui.*`、`GroveApplication`、
   `SettingsRepository`、`ClockService` 等 app-only 类型。
3. `core-org` 是无项目依赖的最底层，`core-model` 只依赖 `core-org`；
   `core-agenda` 不依赖 `core-data` 或任何 feature。
4. `feature-widget` 不依赖 `feature-agenda`、`task-editor`、`core-data`；
   Widget 的读写全部经 `WidgetHost`。
5. 编辑器、议程、`core-ui`、`attach` 系列不依赖 `core-data`；Room 实体/DAO
   位于 `:core-data`，Room 数据库装配与 SAF 适配由 `:app` 负责。

### 应用对象图与启动编排

- `:app` 的 `di/AppGraph` 聚合各领域子图（`VaultGraph` / `SyncGraph` /
  `ReminderGraph` / `AttachmentGraph` / `ClockGraph` / `BackupGraph`），全部
  是 `lazy`；`di/HostPortApplication`（抽象 `Application`）集中实现四个 Host
  端口（Attachment / PlanningDates / TaskEditor / Widget）并持有 graph 查询
  属性，`GroveApplication` 只保留 Android 入口职责（surface 配置、legacy
  清理、locale、启动 coordinator）。
- `startup/StartupCoordinator` 固定启动顺序：
  1. lifecycle collectors（locale、通知主题、vault 变化、前后台观察器）
  2. Widget 刷新请求收集器
  3. 笔记索引与同步（`NotesStartup`）
  4. 提醒 / 时钟（`ReminderStartup`）
  5. 自动备份
  6. process lifecycle observer
- `NotesStartup` 负责索引 reconcile、同步调度、legacy ignore 导入与关键词
  变化后的全量 resync；`ReminderStartup` 负责 clock-in 刷新、提醒重算与
  exact alarm 检查；`WidgetStartup` / `AppLifecycleStartup` 各自封装自己的
  collector。
- 关键词 readiness 由 `KeywordReadinessGate` 统一：索引没拿到真实关键词时
  **不得**回退到 `OrgKeywords.DEFAULT` 去 attach 同步；超时返回 `null`，
  `NotesStartup` 延迟 2 秒重试。该语义有 `KeywordReadinessGateTest` 覆盖。

## 2. 模块职责

| 模块 | 职责 | 备注 |
|---|---|---|
| `:core-model` | 跨层纯 Kotlin 类型：`NoteKey`、设置模型、`VaultChange` | 只依赖 `:core-org`，不含 Android UI |
| `:core-org` | Org 解析/变更、`OrgDocument`、`Vault`/`FileStore` 接口、`VaultGate`、`OutlineSnapshot`、Clock 模型 | 纯 Kotlin/JVM（无 Android 依赖），所有模块的共同底座 |
| `:core-data` | Room 实体/DAO/数据库、`RoomNoteIndex`、`PropertyKeys` | 只被 `:app` 使用；`NoteKey` 是 core-model 类型的 typealias |
| `:core-ui` | 主题、通用组件、图标、共享资源、`OutlineSnack` | 持有 FlareIns 视觉体系 |
| `:core-agenda` | 议程行/分组/`AgendaIndex` 端口等纯展示模型 | 由 `:app` 的 `RoomAgendaIndex` 提供数据 |
| `:attach` / `:attach-ui` | 附件规则、扫描、跟随重写与 UI | 不依赖 Room |
| `:org-editor-ui` | 大纲/日期选择/refile 等共享编辑器 UI | 消费 `OutlineSnapshot` 与 `OutlineNotebook`，不认识 `core-data` |
| `:task-editor` | `.org` 文档/编辑器 ViewModel 与读写屏幕 | 通过 `TaskEditorAppPort` 等端口访问 app 服务 |
| `:flare-record` | 打卡/记账记录级合并与存储 | 供 `feature-checkin`、`feature-account` 复用 |
| `:notes-engine` | Markdown/frontmatter/索引/双链/文件策略 | 不依赖 app |
| `:notes-sync` | LAN 协议、文件传输、记录合并、冲突/恢复 | 依赖 `:notes-engine`，不依赖 app |
| `:feature-*` | 笔记、议程、Widget、打卡、记账的界面与 ViewModel | 通过 Host 端口拿服务 |
| `:app` | 组合根：`GroveApplication`、Activity/Service/Receiver、Room/SAF/DataStore 适配 | 唯一允许把各层接起来的地方 |

## 3. 数据与同步模型

Vault 根是用户选择的 Obsidian 目录（默认 `filesDir/flareins/vault`）：

```text
Vault/
├── FlareIns/
│   ├── tasks/*.org
│   ├── checkins/*.org
│   ├── account/*.org
│   └── notes/*.md
└── （Vault 其他目录：用户的 Obsidian 笔记与附件）
```

- **同步范围是整个 Vault**，不是只同步 `FlareIns/notes/`。`LanFileOps.manifest()`
  通过 `VaultPathPolicy` 列出所有可同步文件；`VaultPathPolicy` 是 Android 与
  Obsidian 插件共享的规范（独立插件仓库中的 `src/vaultPolicy.ts` 必须同步修改）。
- `.md` / `.org` / `.json` 以文本传输，其余按二进制；附件是否参与由同步设置决定。
- **记录级合并**：`FlareIns/tasks`、`checkins`、`account` 下的 `.org` 先经
  `FlareRecordMerger` 合并记录，避免同一文件反复产生冲突副本；其余文件走
  文件级冲突（保留本地/远端/两者）。
- 索引（Room / notes SQLite）是**可重建缓存**，永远不是事实来源；同步与备份
  都不依赖索引一致性。

## 4. 写入串行化（VaultGate）

所有 Vault 写入共享同一把可重入写锁 `VaultGate`（`:core-org`）：

- `Vault.withWriteLock` / 各 feature repository 的写操作都取这把锁。
- `notes-engine` 通过 `VaultWriteLock`（阻塞 + 挂起两种入口）使用同一把锁。
- LAN 同步、备份恢复、Widget 动作、通知动作、编辑器保存因此不会互相覆盖。
- 写操作必须在锁内**重新读取**目标文件再修改（read-modify-write），不能拿
  锁外的旧文本直接 save。
- `FileStore.writeMutex` 让 feature 仓库复用同一把锁；
  `SharedWriteGateFileStore` 只暴露锁、不重复加锁，避免与已持锁的备份恢复死锁。

## 5. Widget 边界

- `:feature-widget` 只认识 `WidgetHost` 端口（设置、搜索、日程、记录完成）。
- 真正写 Vault 的 `markLedgerRowDone` 在 `:app` 的
  `ui/WidgetLedgerMutation.kt`，因为它需要 task-editor 的归档策略。
- 因此 Widget 模块不依赖 `task-editor` / `core-data` / agenda feature；新增
  Widget 能力时优先扩展 `WidgetHost`，不要把编辑器或 Room 拉进 feature-widget。

## 6. 构建约定

- 通用 Android 构建配置在 `build-logic` 的 convention plugin：
  - `flareins.android.library`
  - `flareins.android.compose.library`
  - `flareins.pinned-locale-tests`
  - `flareins.feature`
  - `flareins.app`（版本校验、签名解析、test-hook 变体、辅助任务，以及
    NDK 固定版本、core-library desugaring、`testOptions`/locale 固定、lint
    规则、`dependenciesInfo`、`generateLocaleConfig`、`testFixtures` 开关）
- `core-ui`、`attach`、`attach-ui`、`org-editor-ui`、`flare-record`、
  `notes-engine`、`notes-sync` 已套用 `flareins.android.library`；`core-org`
  是纯 Kotlin/JVM 模块（`org.jetbrains.kotlin.jvm` +
  `flareins.pinned-locale-tests`），不引入 Android 插件。各脚本只保留
  Compose、`testOptions`、`generateLanProtocol` 等模块特有配置。新模块优先
  套用 convention plugin，避免复制 SDK/Java/ProGuard 配置。
- `app/build.gradle.kts` 只保留 application 核心 DSL（`namespace`、
  `compileSdk`、`defaultConfig`、`signingConfigs`、`buildTypes`）与依赖清单；
  其余策略由 `flareins.app` 接管。
- 根 `build.gradle.kts` 的 `verifyModuleGraph` 任务检查真实 Gradle 依赖边：
  只允许白名单内的模块依赖、拒绝环，并让所有子项目的 `check` 依赖它。
  当前模块图约束 17 个产品模块；`:app` 为组合根，`:macrobenchmark` /
  `:baselineprofile` 为工具模块。改依赖前先跑 `./gradlew verifyModuleGraph`。
- LAN 协议由 `scripts/gen-lan-protocol.mjs` 生成，Android 与插件共享同一份
  协议常量；CI 会重新生成并校验。

## 7. 已知技术债

1. **`NoteKey` typealias 的 KSP 行为需持续守护**：`core-data` 的 `NoteKey`
   是 `com.rrajath.grove.coremodel.search.NoteKey` 的 typealias，Room/KSP 已
   编译通过并有 `NoteKeyAliasTest` 覆盖；升级 KSP/AGP 时应继续跑全量测试，
   确认 typealias 解析没有回归。
2. **同名子包跨模块分布是有意设计，不是重复类**：`com.rrajath.grove.ui.*`
   （`core-ui` / `attach-ui` / `org-editor-ui` / `task-editor`）以及
   `com.rrajath.grove.vault.*`、`com.rrajath.grove.coreorg.*`
   在不同模块中复用同名包，方便各层提供同名 UI 扩展。全仓 **没有重复的
   fully-qualified 类**，且每个源文件目录都与声明的 `package` 对齐（0 处
   不一致）。新增文件必须让目录与包名一致。
3. **大文件已完成第二轮拆分，仍可继续压缩**：`Engine` façade 678 行 +
   `EngineBlockOps` 516 行 + `EngineTaskOps` / `EngineAssetOps` /
   `EngineRecoveryOps`；`DocumentViewModel` 688 行 + `DocumentStructureOps` /
   `DocumentMetadataOps` / `DocumentBulkOps` / `DocumentRefileOps` 四个扩展
   文件；`EditorViewModel` 356 行 + `EditorBufferSessionOps` /
   `EditorSaveOps` / `EditorAttachmentArchiveOps`。进一步拆分应按状态所有权
   与锁边界单独设计，避免机械搬移。
4. **`AppGraph` 已按领域拆分，`GroveApplication` 已变薄**：`AppGraph` 约
   238 行，聚合 `VaultGraph` / `SyncGraph` / `ReminderGraph` /
   `AttachmentGraph` / `ClockGraph` / `BackupGraph`；Host 端口集中在
   `di/HostPortApplication`；`GroveApplication` 约 138 行。后续若继续缩小，
   应把跨领域 orchestration 再下沉到 `startup/*`。
5. **测试覆盖仍不均**：`attach` 的 15 个纯逻辑测试、`core-org` 的 clock
   golden、`task-editor` 的 `DocumentEditTrail` / `DocumentPendingEditState`
   测试都已下沉到各自模块的 `src/test`；`core-ui` 等模块的纯逻辑测试仍偏少，
   新增代码应补到对应模块的 `src/test`，不要继续全部堆在 `:app`。
