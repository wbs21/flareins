# FlareIns 死代码清理决策记录

> 原则：只记录“代码还在、但没有正常入口”的功能。状态：`已删除` / `已实现` / `待定` / `保留`

## 已删除

### Capture 功能链

| 单元 | 删除内容 |
|---|---|
| 整个 Capture 模块 | `feature-capture`、Capture 模板、Capture 编辑器/选择器、模板校验、分享入库、占位符 |
| Capture 入口 | `bloom://capture`、`capture/{templateId}`、Capture Templates 设置页 |
| Capture 系统入口 | 速记通知、速记桌面组件、动态快捷方式、Capture 模板编辑器 |
| Capture 备份字段 | `captureTemplates`、Capture 通知、分享目标等字段 |
| 分享到 Inbox | 旧 `ShareIntake` 和 `inbox.org` 目标 |

分享现在由 `ShareReceiverActivity` 在 `FlareIns/notes/` 下直接新建 Markdown 笔记。

### 无入口死代码

| 单元 | 删除内容 |
|---|---|
| 附件全屏查看器 | `AttachmentViewerScreen`、`Routes.ATTACHMENT_VIEWER`、`Routes.attachmentViewer()`、路由注册、测试 |
| 快速添加带标题任务 | `AppViewModel.quickAddTask()` 及测试 |
| Settings 搜索 / reveal | `SettingSpecs`、`SettingsReveal`、`settingsPagePattern`、`highlight` 路由参数、测试 |
| `NotebookFileField` | 组件及测试 |
| `resetNewBadges` | `AppViewModel` 和 `SettingsRepository` 中的方法 |
| Clocking setter | `setClockNotification`、`setClockOutWhenDone`、`setDiscardZeroClocks`、`setClockCardPlacement`、`setClockInState`、`setClockOutState` |
| Notes / 编辑器 setter | `setAutoSaveNotes`、`setCapitalizeHeadings`、`setHighlightCurrentLine`、`setShowLineNumbers`、`setNewNoteCursor`、`setReadModeFontSize`、`setEditModeFontSize` |
| 自动归档 setter | `setAutoArchiveDoneItems`、`setAutoArchiveLocation` |
| Agenda Widget setter | 6 个 `setAgendaWidget*` |
| 任务同步 setter | `setSyncMode`、`setPeriodicSyncMinutes` |
| Notebook 管理 | 固定/取消固定、颜色、排序、显示名模式、扁平化、文件夹展开、备份字段、`NotebookSortKey`、`NotebookDisplayNameMode` |
| Notebook 树组件 | `NotebookTree.kt`、`NotebookModels.kt`、`FolderDrillThreshold`、相关测试；保留 `NotebookItem`/`allFolderDirs` |
| Help / Tips / Bug / What's New 遗留 | 7 个空的 `strings_settings_help.xml`、无页面 `NewFeatures` 条目和死锚点 |

保留下来的 setter 字段、DataStore、备份序列化和运行时逻辑不受影响；删掉的只是没有 UI 调用方的死 setter。

## 已实现

| 单元 | 内容 |
|---|---|
| 自动备份入口 | `Settings → Backup` 新增自动备份区：开关、备份文件夹、备份周期 |
| 备份周期 | 以天/周为单位：1 天、3 天、1 周、2 周、4 周 |
| 调度 | 启动时检查一次，App 回到前台/退到后台时再次检查，运行中每小时检查；到期才写 |
| 去重 | 内容 hash 未变化时不重复写，但会更新“上次备份”时间 |
| 手动备份 | 原有手动导出/导入保持不变 |

## 保留

- Ledger / Clock / Quick Add / View Picker 组件：系统桌面组件入口，保留
- `ShareReceiverActivity`：系统分享面板入口，保留
- `RescheduleActivity`：提醒通知入口，保留
- `ReminderResolveScreen`：提醒通知深链，保留
- `CompactCaptureActivity`：Notes Sync 扫码入口，保留
- Onboarding：首次启动入口，承担 vault 选择，保留
- 自动备份：保留并补齐 Settings 入口

## 待定

| 编号 | 单元 | 说明 |
|---|---|---|
| 3 | Widget 快速添加目标 | 目前 `tasks.org` 固定；是否删除目标设置字段，还是补 Widget 设置页 |
| 6 | Attachments 设置 | 尺寸、目录、自动标签目前只有默认值；补 Advanced 页或删配置 |
| 9 | 全屏 Agenda | 目前只有 Ledger 组件和 Morning Brief 通知入口；补 App 内入口或删除 |
| 2b | 自动归档全量移除 | 运行时逻辑和大量测试仍在；只有确认永远不做自动归档时才全量删 |
