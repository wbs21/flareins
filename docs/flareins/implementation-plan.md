# FlareIns 实现清单

> **历史迁移记录，不是当前待办。** 本文保留 FlareIns 从早期底座迁移阶段的
> 路标与状态快照，其中部分勾选项、文件路径和“待确认”条目已与当前代码不一致。
> 当前模块依赖与架构以 [architecture.md](architecture.md) 为准。

基于已确认的 FlareIns 原生 UI 交互稿。目标：**不改视觉体系，只简化操作逻辑**；任务与笔记在 UI 上分离，但同步范围后来扩展为**整个 Vault**（见下文 P4 与 [architecture.md](architecture.md)）。

## P1 状态（已落地）

- [x] 新增 `:notes-engine` 模块（FlareIns-and Markdown/frontmatter/索引引擎）。
- [x] 任务库根切到 `FlareIns/tasks/`；笔记库独立为 `FlareIns/notes/`。
- [x] 启动页改为 `HomeScreen`：顶部 Tasks / Notes 切换，默认进入笔记 tab；任务 tab 直接嵌入 FlareIns 议程。
- [x] 笔记 tab 从整个 Vault 读取 Markdown 扁平列表，新建笔记默认写入 `FlareIns/notes/`。
- [x] 应用名 / applicationId 改为 FlareIns。
- [x] 隔离测试 `StorageSplitTest`。
- [x] 全量 `:app:testDebugUnitTest` 通过；模拟器验证 `FlareIns/tasks/` 与 `FlareIns/notes/` 的真实读写边界。

## P2 状态（历史快照）

- [x] 任务页底部常驻输入框，回车/发送即保存。
- [x] 自动追加到 `tasks.org`（不存在则创建）。
- [x] 日历按钮一键把新任务标记为今天（写入 `SCHEDULED`）。
- [x] 无日期任务进入议程底部 `NO DATE` 分组，不再“写进去但看不到”。
- [x] 模拟器真实验证：输入 → 写入文件 → 议程刷新。
- [x] 任务点击改为 FlareIns 原生底部详情弹层：Complete / Dates / Open note。
- [x] 弹层 Complete 写入 `DONE` + `CLOSED` + `LOGBOOK`，并保留 FlareIns Undo。
- [ ] Dates 仍打开 FlareIns 现有的全屏 Planning Dates 页（后续可收成底部弹层）。

## P3 状态（历史快照）

- [x] 笔记列表点击进入 FlareIns 风格阅读页。
- [x] Markdown 渲染：标题、段落、粗体/斜体、行内代码、列表、任务框、代码块、Callout、`[[双链]]`、`#标签`。
- [x] frontmatter 以属性 chip 展示，文件字节不被改写。
- [x] 阅读/编辑双态切换，源码编辑器自动保存（600ms 防抖）。
- [x] 笔记页 `＋` 一键创建 `FlareIns/notes/yyyy-MM-dd-HHmm.md` 并进入编辑器。
- [x] 出链/反链计数。
- [x] `[[双链]]` 点击跳转：按路径、文件名、H1/frontmatter title、aliases 解析；找不到时提示。
- [x] 标题重命名：更新文件名、frontmatter `title`、首个 H1，并重写全库 wiki 引用。
- [ ] frontmatter 属性面板（单独编辑 title/tags）。
- [ ] 可展开的反链列表（目前只显示计数）。

## P4 状态（已落地，范围已扩展）

- [x] 新增 `:notes-sync` 模块，原样复用 FlareIns-and 的 LAN 协议、向量时钟、墓碑、冲突与恢复。
- [x] 同步引擎接收 `notesEngine`，但引擎根是整个 Vault：`.md`、`.org`、`.json` 与附件统一同步；`FlareIns/tasks`、`checkins`、`account` 先经 `FlareRecordMerger` 做记录级合并。
- [x] 仅同步 `notes/` 的旧方案已废弃；当前 manifest 由 `VaultPathPolicy` 决定，Android 与 Obsidian 插件共用同一规则。
- [x] FlareIns 风格「Notes sync」页：扫描二维码配对、已配对设备、连接、立即同步、断开、自动重连、后台、附件、历史、冲突解决。
- [x] 冲突保留本地 / 保留远端 / 都保留，并广播解决后的支配版本。
- [x] 后台同步 WorkManager（默认关闭）。
- [x] 移植 FlareIns-and 的 34 个协议/双向同步/冲突/附件测试，全部通过。
- [x] 边界测试：同步 manifest 遵守 `VaultPathPolicy`（排除 `.obsidian`、临时文件等），记录级合并覆盖 `FlareIns/tasks`、`checkins`、`account` 下的 `.org` 文件。
- [ ] 尚未在真实 Wi-Fi 上用 FlareIns Companion 做设备配对实测（协议与同步引擎已单测覆盖）。

---

## 1. 已确认范围

| 项 | 决定 |
|---|---|
| UI | FlareIns 原生：`GroveTopBar`、`SegmentedControl`、`AgendaScreen`、列表行、底部弹层、24 个 `ThemePreference`（默认 FlareIns Light / FlareIns Dark）、IBM Plex |
| 任务 | 本地 `.org`，任务 Vault 根指向 `FlareIns/tasks/`；议程、提醒、完成、日期、归档 |
| 笔记 | Obsidian 兼容 `.md` + frontmatter；引擎可浏览整个 Vault，新建笔记默认落在 `FlareIns/notes/` |
| 同步 | 采用 FlareIns-and 的 LAN 方案，同步整个 Vault；`FlareIns/tasks`、`FlareIns/checkins`、`FlareIns/account` 下的 `.org` 走记录级合并，其余文件走文件级冲突 |
| 导航 | 顶部「任务 / 笔记」，启动落在笔记列表 |
| 一键触达 | 添加任务、新建笔记、打开笔记、切模块、搜索、设置均 1 次点击 |
| 旧 UI | 先隐藏入口，稳定后删除代码 |

---

## 2. 技术基线

- 以 FlareIns `:app` 为底座。
- 引入 FlareIns-and 的 `:notes-engine`（Markdown / frontmatter / 双链 / 索引）。
- 引入 FlareIns-and 的 LAN 同步实现，同步根为整个 Vault。
- 任务继续用 FlareIns `org/` 引擎。
- 当前数据根：

```
filesDir/flareins/vault/        ← Obsidian Vault（也是 notes Engine 根）
└── FlareIns/
    ├── tasks/                  ← FlareIns Vault + JvmFileStore
    ├── checkins/               ← 打卡记录
    ├── account/                ← 记账记录
    └── notes/                  ← FlareIns notes Engine 新建笔记默认目录
```

任务 vault 根指向 `FlareIns/tasks/`，因此 FlareIns 现有 `Vault`、`OrgDocument`、`AgendaBuckets`、`Reminders` 只看到任务文件；LAN 同步则面对整个 Vault。

---

## 3. 模块与依赖

```
:app
├── 任务：FlareIns org / vault / data / reminders / agenda（现有）
├── 笔记 UI：notes list / reader / editor（新增，使用 FlareIns 组件）
├── 同步 UI：notes sync / conflicts（新增，FlareIns 样式）
├── :notes-engine   ← 从 FlareIns-and 复制
└── :notes-sync     ← 从 FlareIns-and 复制（全 Vault）
```

（下方为迁移当时的历史示意；当前实际模块依赖见 [architecture.md](architecture.md)。）

依赖约束：

- `:notes-engine` 不依赖 `:app`。
- `:notes-sync` 依赖 `:notes-engine`，不依赖任务包。
- 任务包不 import notes 包；notes 包不 import `com.rrajath.grove.coreorg.org` / `ui/agenda`。
- 加一个架构单测扫描 import，防止跨界。

---

## 4. 第一批（P1）：骨架 + 分库 + 顶部导航

### 4.1 文件级改动

| 文件 | 改动 |
|---|---|
| `settings.gradle.kts` | 增加 `include(":notes-engine")` |
| `app/build.gradle.kts` | 增加 `implementation(project(":notes-engine"))` |
| `notes-engine/` | 从 FlareIns-and `engine/` 复制，改包名/构建脚本 |
| `GroveApplication.kt` | 任务 `fileStore` 改为 `JvmFileStore(File(filesDir, "flareins/vault/FlareIns/tasks"))`；新增 notes engine 容器 |
| `ui/nav/Routes.kt` | 新增 `HOME` / `NOTES` 路由；保留旧路由但不再作为入口 |
| `ui/GroveApp.kt` | `startDestination` 改为 `HOME`；`HOME` 内切换任务/笔记 |
| `ui/home/HomeScreen.kt`（现路径 `app/src/main/java/com/rrajath/grove/ui/home/HomeScreen.kt`） | 新增：`GroveTopBar` + `SegmentedControl` + 两个 tab |
| `ui/agenda/AgendaScreen.kt` | 增加 `embedded`/`topBar = false` 参数，嵌入 HOME 任务 tab |
| `ui/flareins/notes/NotesListScreen.kt` | 新增：扁平列表占位，先接 notes engine |
| `settings/SettingsRepository.kt` | 增加 notes 根/同步设置；暂不改旧字段 |
| `sync/SyncManager.kt` | 任务侧禁用周期同步，仅保留本地 reindex |

### 4.2 验收

- 启动进入笔记列表。
- 顶部切换任务/笔记，1 次点击。
- 任务只读写 `tasks/`，不遍历 `notes/`。
- 旧 Notebooks/Outline 入口不可达。
- `./gradlew :app:compileDebugKotlin` 通过。
- 新增隔离测试：任务 store 访问路径不包含 `notes/`；notes engine 不访问 `tasks/`。

---

## 5. 第二批（P2）：任务一步化

| 能力 | 实现 |
|---|---|
| 底部输入 | `TaskComposer`，固定在任务 tab 底部 |
| 回车保存 | `* TODO <text>` 追加到 `tasks.org`（不存在则创建） |
| 日期可选 | 点日历按钮，给新任务加 `SCHEDULED`；不弹全屏 |
| 完成任务 | 复用 `OrgMutations.markDone`；重复任务推进 |
| 详情弹层 | 复用 FlareIns 底部弹层与 chip 样式；标题、日期、优先级、标签、备注 |
| 提醒 | 复用 `Reminders`；保存后重新调度 |
| 归档 | 手动 + 可选自动；目标 `tasks/archive.org` |

验收：

- 添加任务 1 次点击 + 回车。
- 完成任务 1 次点击。
- 任务文件仍是合法 Org，Emacs 可读。

---

## 6. 第三批（P3）：笔记核心

| 界面 | 实现 |
|---|---|
| 笔记列表 | `LazyColumn` + FlareIns 列表行；今天/昨天/本周/更早分组；顶部筛选 |
| 阅读 | FlareIns `GroveTopBar` + `ReadEditToggle`；内容用 Markdown 渲染 |
| 编辑 | FlareIns 编辑器外壳：顶栏、工具栏、自动保存、行号、当前行高亮 |
| 新建 | `＋` 直接进编辑器；默认 `FlareIns/notes/`；frontmatter 写 `title` + `created` |
| 属性 | frontmatter 折叠面板；未知字段原样保留 |
| 双链 | 解析 `[[...]]`、`![[...]]`；阅读页可点击 |
| 标签 | frontmatter + inline `#tag`；列表筛选 |

实现要点：

- 复用 FlareIns-and `Engine` 的 Markdown/frontmatter/索引/关系 API。
- 不把 `DocumentViewModel` 改造成通用模型；新建 `NotesViewModel`。
- UI 只用 FlareIns 组件，不引入 FlareIns-and 的 Material3 默认页面。

验收：

- 新建/编辑/阅读 1 次点击可达。
- Obsidian 打开文件内容不变；frontmatter 字节级保留。
- 外部改动后列表与打开的笔记能重载。

---

## 7. 第四批（P4）：LAN 同步（当前为全 Vault）

| 项 | 实现 |
|---|---|
| 协议 | 复制 FlareIns-and `lan/`：mDNS/UDP、HKDF、AES-GCM、pair-key、capability |
| 冲突 | 向量时钟 + 墓碑 + `.json` 冲突副本 + 恢复/历史 |
| 范围 | 同步根 = 整个 Vault；manifest 由 `VaultPathPolicy` 过滤 |
| 设置 | 「笔记同步」页：扫描二维码配对、设备、自动重连/后台、附件、历史、冲突 |
| 状态 | 笔记 tab 顶部同步图标；任务 tab 无同步 UI |
| 后台 | WorkManager 周期任务，默认关闭 |

验收：

- 两个 FlareIns 设备或 FlareIns Companion 可双向同步整个 Vault。
- `FlareIns/tasks`、`checkins`、`account` 走记录级合并，其余文件走文件级冲突。
- 删除/批量删除保护、冲突保留、恢复可用。

---

## 8. 第五批（P5）：清理

- 移除旧入口：Notebooks、Outline、Capture Picker、Capture 模板、分享入 Inbox、Dailies、Clocking、Roam、附件管理、同步日志、What's New。
- 精简设置页。
- 删除不再使用的路由、ViewModel、Drawer、字符串。
- 保留 FlareIns 主题、字体、组件、提醒、Widget（仅今日任务）。
- 全量单测 + 手工回归 + Roborazzi 快照对比。

---

## 9. 测试清单

| 类型 | 内容 |
|---|---|
| 隔离 | 任务 store 不访问 notes；notes engine 不访问 tasks；源码 import 架构测试 |
| 任务 | 快速添加写入 tasks.org；议程只含 tasks；提醒调度；完成/重复/归档 |
| 笔记 | frontmatter 往返；标题解析；双链/反链；标签；外部改动重载 |
| 同步 | manifest 遵守 `VaultPathPolicy`；冲突/墓碑；`FlareIns/tasks`、`checkins`、`account` 记录级合并 |
| UI | 一键路径：启动→笔记；添加任务；新建笔记；打开笔记；切模块；搜索；设置 |
| 回归 | `:app:compileDebugKotlin`、`:app:testDebugUnitTest`、notes engine 测试 |

---

## 10. 决策记录（已确认）

| # | 决策 | 推荐 |
|---|---|---|
| 1 | 存储位置 | 应用私有目录（`filesDir/flareins/vault`），同步零适配；任务通过导出备份 |
| 2 | applicationId | `com.flareins.app`；Kotlin 包名暂保留 `com.rrajath.grove`，后置机械重命名 |
| 3 | 旧 UI 处理 | P1 先隐藏入口，P5 再删除代码 |
| 4 | 笔记引擎来源 | 直接复制 FlareIns-and `:engine`，不重写 |
| 5 | 同步引擎来源 | 复制 FlareIns-and `lan/`，同步整个 Vault；任务/打卡/记账记录走记录级合并 |

以上决策均已落地，作为历史记录保留；现行架构与依赖请以 [architecture.md](architecture.md) 为准。
