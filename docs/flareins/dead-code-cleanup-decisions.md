# FlareIns 死代码清理决策记录

> 原则：只记录“代码还在、但没有正常入口”的功能。已在本轮删除的项单独列出。
> 状态：`已删除` / `确定删除` / `建议删除` / `待定` / `保留`

## 已删除（本轮）

| 单元 | 删除内容 |
|---|---|
| 附件全屏查看器 | `AttachmentViewerScreen`、`Routes.ATTACHMENT_VIEWER`、`Routes.attachmentViewer()`、路由注册、相关测试 |
| 快速添加带标题任务 | `AppViewModel.quickAddTask()` 及测试 |
| Settings 搜索 / reveal | `SettingSpecs`、`SettingsReveal`、`settingsPagePattern`、`highlight` 路由参数、相关测试 |
| `NotebookFileField` | 组件及 Robolectric 测试 |
| `resetNewBadges` | `AppViewModel` 和 `SettingsRepository` 中的方法 |

## 待讨论

| 编号 | 单元 | 当前状态 | 删除影响 | 初判 |
|---|---|---|---|---|
| 1 | 自动备份 | `AutoBackupManager` 完整存在，默认关闭，但没有任何 UI 能打开 | 保留自动备份子系统；在 Settings → Backup 增加入口：开关、目标文件夹、备份周期（天/周）。这是备份周期，不是编辑器自动保存，也不是秒级防抖 | **保留，补设置入口** |
| 2 | 自动归档 | `autoArchive*` 设置和完成/提醒里的归档逻辑存在，默认关闭，没有 UI | 只删死 setter；`autoArchive*` 字段、备份和 `AutoArchive` 运行时逻辑保留 | **确定删除死 setter** |
| 2b | 自动归档全量移除 | `AutoArchive.apply/applyToEach` 仍被完成路径调用，且有大量测试；手动 Refile 也复用 `AutoArchive` | 全量删除会改任务完成路径、备份字段和测试；保留手动 Refile 函数 | 待定：仅在产品确认永远不做自动归档时执行 |
| 3 | Widget 快速添加目标 | `quickAddTargetFile`、`quickAddHeadingPath`、`setQuickAddTarget` 都没有 UI；Widget 实际固定用 `tasks.org` | 删除目标设置，Widget 快速添加永远写 `tasks.org` | 建议删除 |
| 4 | Agenda Widget 外观设置 | `agendaWidget*` 字段和 setter 存在，但 Settings 里没有 Widget 页面 | 只删 6 个死 setter；`agendaWidget*` 字段、DataStore、备份和 `LedgerWidget` 运行时读取保留 | **确定删除死 setter** |
| 5 | Clocking 设置 | `clockNotification`、`clockOutWhenDone`、`discardZeroClocks`、`clockCardPlacement` 等无 UI | 只删 `AppViewModel` 和 `SettingsRepository` 中 6 个死 setter；`GroveSettings` 字段、DataStore、备份和 Clock 运行时逻辑保留 | **确定删除死 setter** |
| 6 | Attachments 设置 | `attachPhotoSize`、`attachImageWidth`、`attachFolder`、`attachAutoTag` 等无 UI | 删除后附件仍可用，但只能使用默认尺寸、目录和标签规则 | 待定：删配置或补 Advanced 页 |
| 7 | Notes / 编辑器设置 | 自动保存、标题大写、当前行高亮、行号、新笔记光标、读写字号等 setter 无 UI | 只删 `AppViewModel` 和 `SettingsRepository` 中 7 个死 setter；字段、DataStore、备份和编辑器运行时读取保留 | **确定删除死 setter** |
| 8 | Notebook 管理 | 固定笔记本/文件夹、颜色、排序、显示名模式、扁平化、文件夹树模型和测试存在，但没有 Notebooks 页面 | 删除固定/颜色/排序/树模型及备份字段；`NotebookItem`/`allFolderDirs` 仍被 AppViewModel 使用，保留；`SearchViewModel.pinNotebook()` 是搜索限定，不是本项 | **确定删除** |
| 9 | 全屏 Agenda | `AgendaScreen` 和 `Routes.AGENDA` 存在，但 App 内没有导航入口；只能从 Ledger Widget 标题和 Morning Brief 通知进入 | 若删除：Widget/通知改为打开任务首页；若保留：建议在顶栏或任务页补一个入口 | 待定：保留并补入口，或删除 |
| 10 | 新功能红点 / Help / Tips / Bug / What's New 遗留 | `NewFeatures` 大量 `destination` 指向不存在的 Settings/Outline/Tips 页面；`strings_settings_help.xml` 只剩注释 | 删除死锚点、死条目和空资源；保留仍在使用的新功能红点锚点 | **确定删除** |
| 11 | 旧任务同步设置 | `syncMode`、`periodicSyncMinutes` 运行时仍使用，默认 `ON_OPEN_CLOSE`，但没有 UI 可改 | 只删 2 个死 setter；`syncMode`/`periodicSyncMinutes` 字段、DataStore、备份和同步运行时保留 | **确定删除死 setter** |

## 保留（有正常入口或属于系统入口）

- Ledger / Clock / Quick Add Widget：桌面小组件入口，保留
- ShareReceiverActivity：系统分享面板入口，保留
- RescheduleActivity：提醒通知入口，保留
- ReminderResolveScreen：提醒通知深链，保留
- CompactCaptureActivity：Notes Sync 扫码入口，保留
- Settings / Backup / Notes Sync / Appearance / Reminders：都有 App 内入口，保留
- Onboarding：首次启动且有 `onboardingDone == false` 时进入，承担 vault 选择，属于正常一次性入口，保留
- ReminderResolveScreen：提醒通知正文点击的深链入口，负责把 headingPath/level 解析成当前行号后打开 NOTE；标题可能移动，不能直接用固定行号，保留
- ShareReceiverActivity：系统分享面板入口；分享文本/链接直接新建 Notes Markdown 笔记，不写 tasks，保留
- Ledger / Clock Widget：系统桌面小组件入口；`WidgetQuickAddActivity` 由 Ledger “+” 打开，`WidgetViewPickerActivity` 由 Ledger 标题打开，均保留
- 组件相关死 setter 另行处理：Agenda Widget 外观 setter 已确认删除（第 4 项）；Widget 快速添加目标 setter 仍待讨论（第 3 项）
- 自动备份：保留，并在 Settings → Backup 补入口（开关、目标文件夹、备份周期，以天/周为单位）；当前实现是“变更后防抖 2 秒写入”，需要改为按到期时间检查的周期备份，而不是自动保存

## 已确认待删除

| 编号 | 单元 | 备注 |
|---|---|---|
| 5 | Clocking setter | 删 `AppViewModel` 和 `SettingsRepository` 的 `setClockNotification`、`setClockOutWhenDone`、`setDiscardZeroClocks`、`setClockCardPlacement`、`setClockInState`、`setClockOutState`；保留字段、DataStore、备份序列化和运行时逻辑 |
| 2 | 自动归档 setter | 删 `setAutoArchiveDoneItems`、`setAutoArchiveLocation` 等死 setter；保留 `autoArchive*` 字段、备份和 `AutoArchive` 运行时逻辑 |
| 7 | Notes / 编辑器 setter | 删 `AppViewModel` 和 `SettingsRepository` 的 `setAutoSaveNotes`、`setCapitalizeHeadings`、`setHighlightCurrentLine`、`setShowLineNumbers`、`setNewNoteCursor`、`setReadModeFontSize`、`setEditModeFontSize`；保留字段、DataStore、备份和运行时逻辑 |
| 4 | Agenda Widget setter | 删 `AppViewModel` 和 `SettingsRepository` 的 6 个 `setAgendaWidget*`；保留 `agendaWidget*` 字段、DataStore、备份和 LedgerWidget 运行时 |
| 11 | 任务同步 setter | 删 `AppViewModel` 和 `SettingsRepository` 的 `setSyncMode`、`setPeriodicSyncMinutes`；保留 `syncMode`/`periodicSyncMinutes` 字段和同步运行时 |
| 8 | Notebook 管理 | 删管理模型、固定/颜色/排序/显示设置和备份字段；保留 `NotebookItem`、`allFolderDirs` 和搜索里的 `pinNotebook()` |
| 8a | Notebook 树组件 | `NotebookFileField` 已删除；`NotebookTree.kt`、`NotebookModels.kt` 待删，但保留 `NotebookItem` 和 `allFolderDirs`（AppViewModel 仍用），其余 `FolderNode`/`NotebookTreeRow`/`NotebooksUiState`/`NotebookEditEvent` 一并删除 |
| 10 | 新功能红点 / Help / Tips / Bug / What's New 遗留 | 删 7 个空的 `strings_settings_help.xml`、指向不存在页面的 `NewFeatures` 条目和死锚点；保留仍被真实页面使用的红点锚点：Appearance 三项、Reminders 未定时、Search scopes、Editor attach 两项、Planning dates 两项、Topbar menu |

## 下一步

按编号逐项确认。回复格式可以是：

- `删 1 2 3 8 10`
- `4 保留`
- `9 补入口`
- `7 待定`
