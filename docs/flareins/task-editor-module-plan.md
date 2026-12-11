# `:task-editor` 模块迁移清单

> **状态（2026-12）：已落地，且比原计划更进一步。** `:task-editor` 已独立成模块，
> Room 访问经 `:core-agenda`/`TaskIndex` 端口注入，`:task-editor` 与
> `:org-editor-ui` 均**不再依赖 `:core-data`**；Room 只留在 `:app` 适配器
> （`RoomTaskEditorIndex`、`RoomAgendaIndex`）。附件抽到 `:attach` / `:attach-ui`，
> 共享 UI 抽到 `:core-ui`。下文的一期/二期矩阵保留为迁移历史，实际依赖以
> [architecture.md](architecture.md) 为准。
>
> 目标：把「待办（`.org`）编辑器」从 `:app` 拆成独立 Android Library 模块。
> 范围：`ui/editor/*`、`ui/screens/ReadNoteScreen.kt`、`ui/vault/DocumentViewModel.kt`（读写模式共用）、编辑器资源。
> 不含：Markdown 笔记编辑器（`ui/notes/*`）与 Capture 编辑器。

## 0. 结论

可行，但**不要第一步就建 `:task-editor`**。当前编辑器约 9.4k 行，直接引用 20+ 个 app 包；先补三个共享层/端口，再迁编辑器：

```
                     ┌──────────────┐
             ┌──────▶│  :core-org   │  org 解析/变更/时间戳（无 UI）
             │       └──────────────┘
┌────────────┴──────┐  ┌──────────────┐
│  :task-editor     │─▶│  :core-ui    │  theme + components + 共享资源
└────────────┬──────┘  └──────────────┘
             │         ┌──────────────┐
             └────────▶│  :core-data  │  Room/DAO/FileStore 端口（可选，先做接口）
                       └──────────────┘
┌────────────┴──────┐
│       :app        │  实现 Host 端口、DI、导航、Capture/Widget/Activity
└───────────────────┘
```

推荐分两期：

- **一期（最小可用）**：`:core-org` + `:core-ui` + `:task-editor`；数据库/附件/时钟通过 **端口接口** 由 `:app` 注入。不移动 Room 和 attach 包。
- **二期（彻底解耦）**：把 `data/` 拆 `:core-data`，把 `attach/` + `ui/attach/` 拆 `:attach`，模块不再依赖任何 `:app` 类型。

---

## 1. 现状依赖矩阵

编辑器栈（`ui/editor/*` + `ReadNoteScreen.kt`）对 app 包的引用次数：

| 包 | 次数 | 处理方式 |
|---|---:|---|
| `attach/` + `ui/attach/` | 62 + 9 | 一期：`AttachmentActions` 端口；二期：`:attach` 模块 |
| `ui/components/` | 54 | 迁 `:core-ui` |
| `org/` | 50 | 迁 `:core-org` |
| `ui/theme/` | 37 | 迁 `:core-ui` |
| `ui/vault/` | 21 | `NoteRef`/`DocumentViewModel` 随编辑器迁；其余拆接口 |
| `R` | 11 个文件 | 迁资源到模块 / `:core-ui` |
| `ui/newbadge/` | 9 | 迁 `:core-ui`（或做成可选装饰） |
| `vault/` | 8 | `FileStore`/`Vault` 接口迁 `:core-org`；SAF 实现留 app |
| `data/` | 8 | 一期：`TaskIndex` 端口；二期：`:core-data` |
| `settings/` | 6 | `SettingsSource` 已在；`GroveSettings` 只读数据 |
| `clock/` | 5 | `TaskClock` 端口 |
| `ui/screens/` | 4 | `IconGlyph`/`NoteDialog` 已在 `SharedDialogs.kt`，迁 `:core-ui` |
| `capture/` | 3 | `TemplateProvider` 端口 |
| `sync/` | 1 | `SyncTrigger` 端口已在 |

`EditorViewModel` 构造依赖：

```kotlin
class EditorViewModel(
    vaultFlow: StateFlow<Vault?>,
    sync: SyncTrigger,
    database: GroveDatabase,          // ← 需替换为 TaskIndex
    settings: SettingsSource,         // ✅ 已是接口
    keywords: StateFlow<OrgKeywords>,
    dispatchers: AppDispatchers,      // ← 迁 :core-org 或端口
    templatesRepository: TemplatesRepository, // ← 需接口
    attachFollow: AttachmentFollow = None,
    attachDirMoves: AttachDirMoves = None,
    attachmentLifecycle: () -> AttachmentLifecycle? = { null },
    orgIds: suspend () -> String = { newOrgId() },
    clockService: ClockService? = null, // ← 需接口
    appLifecycle: Lifecycle? = null,
)
```

`DocumentViewModel` 还直接依赖 `app: GroveApplication`：

```kotlin
database.headingOutlines / indexDao().allTagStrings / indexDao().notebooks
app.startActivity(...)
app.getString(R.string...)
app.attachConfigSource / app.attachmentFollow / app.attachmentLifecycle() / app.appScope
```

`EditorViewModel.Factory` 直接取 `GroveApplication` 单例，必须移到 `:app`。

---

## 2. 端口接口骨架（一期）

放在 `:task-editor` 的 `com.rrajath.grove.taskeditor.port` 包；`:app` 提供实现。

```kotlin
package com.rrajath.grove.taskeditor.port

import androidx.lifecycle.Lifecycle
import com.rrajath.grove.core.org.*
import com.rrajath.grove.taskeditor.model.TaskIndex
import kotlinx.coroutines.flow.StateFlow

/** 编辑器需要、但由 app 持有的能力集合。 */
interface TaskEditorHost {
    val settings: SettingsSource
    val keywords: StateFlow<OrgKeywords>
    val sync: SyncTrigger
    val templates: TemplateProvider
    val clock: TaskClock?          // null = 时钟关闭
    val attachments: AttachmentActions
    val lifecycle: Lifecycle       // ProcessLifecycleOwner.get().lifecycle
    val strings: TaskEditorStrings // 见 §5，或直接使用模块 R

    suspend fun newOrgId(): String
    suspend fun newOrgIds(count: Int): List<String>

    fun reindex(fileName: String, text: String, reason: String)
    fun toast(message: String)
    fun openExternal(uri: android.net.Uri)
}

interface TemplateProvider {
    val templates: StateFlow<List<CaptureTemplateLite>>
}

/** 只暴露编辑器用到的 capture 字段，避免模块依赖 capture 包。 */
data class CaptureTemplateLite(
    val id: String,
    val name: String,
    val kind: String,            // "PLAIN"
    val targetFile: String,
    val location: String,
    val template: String,
)

interface TaskClock {
    val writes: kotlinx.coroutines.flow.Flow<ClockWrite>
    suspend fun clockInBuffer(...): ClockResult
    fun clockOutBuffer(doc: OrgDocument, line: Int): String
    fun cancelBuffer(doc: OrgDocument, line: Int): String
}
```

`AttachmentActions` 只需要编辑器实际用的几个入口：

```kotlin
interface AttachmentActions {
    suspend fun followRewrites(writes: List<FileWrite>, action: String)
    suspend fun detectMoves(orgFile: String, baseline: List<AttachOwnerLite>, after: OrgDocument): List<AttachDirChangeLite>
    suspend fun applyMoves(changes: List<AttachDirChangeLite>): AttachMoveOutcomeLite
    fun inventory(fileName: String, doc: OrgDocument, line: Int): AttachmentInventoryLite
}
```

> 一期可用「薄适配器 + 现有类型」：`:task-editor` 依赖 `:core-org`/`:core-data` 中的共享类型，`AttachmentActions` 的实现类留在 `:app`。二期再把这些类型整体搬到 `:attach`。

### `TaskIndex`（替代 `GroveDatabase`）

```kotlin
package com.rrajath.grove.taskeditor.model

interface TaskIndex {
    suspend fun allTagStrings(): List<String>
    suspend fun notebooks(): List<NotebookRow>
    fun propertyKeyCounts(): kotlinx.coroutines.flow.Flow<Map<String, Int>>
    fun headingOutlines(): HeadingOutlineSource
}

data class NotebookRow(val fileName: String, val noteCount: Int, val lastModified: Long)

interface HeadingOutlineSource {
    suspend fun snapshot(): List<HeadingOutlineRow>
    fun invalidate()
}

data class HeadingOutlineRow(
    val fileName: String,
    val lineIndex: Int,
    val title: String,
    val orgId: String?,
)
```

`EditorViewModel`/`DocumentViewModel` 里所有 `database.indexDao()...`、`database.headingOutlines...` 改为 `index.*`。当前实际用到的查询很少：

- `indexDao().allTagStrings()`
- `indexDao().notebooks()`
- `headingOutlines.propertyKeyCounts()`
- `headingOutlines.snapshot()`
- `headingOutlines.invalidate()`

### `EditorAppPort`（替代 `DocumentViewModel` 里的 `GroveApplication`）

```kotlin
interface EditorAppPort {
    val appScope: kotlinx.coroutines.CoroutineScope
    fun string(id: Int, vararg args: Any): String   // 资源 id 由 :core-ui 提供
    fun startActivity(intent: android.content.Intent)
    fun openAttachment(path: String, rawTarget: String?, currentFile: String?, doc: OrgDocument, preferLines: Boolean): String?
    suspend fun followRewrites(writes: List<FileWrite>, action: String)
    fun attachmentInventory(fileName: String, doc: OrgDocument, line: Int): AttachmentInventoryLite
}
```

---

## 3. 模块 build 骨架

`settings.gradle.kts`：

```kotlin
include(":app")
include(":macrobenchmark")
include(":notes-engine")
include(":notes-sync")
include(":core-org")
include(":core-ui")
include(":task-editor")
```

### `core-org/build.gradle.kts`

`org/` 目前是纯 Kotlin + `java.time`，没有 `android.*` 引用。为与现有 `notes-engine` 保持一致、避免新增 JVM 插件，先用 Android Library：

```kotlin
plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.rrajath.grove.core.org"
    compileSdk { version = release(36) }
    defaultConfig { minSdk = 23 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    testOptions { unitTests.isIncludeAndroidResources = true }
}

dependencies {
    implementation(libs.kotlinx.coroutines.android) // 传递依赖 coroutines-core
    implementation(libs.kotlinx.collections.immutable)
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
}
```

> 如果更看重 JVM 测试速度，可在 `gradle/libs.versions.toml` 增加
> `kotlin-jvm = { id = "org.jetbrains.kotlin.jvm", version.ref = "kotlin" }`，
> 再把 `core-org` 改成 `alias(libs.plugins.kotlin.jvm)` + `kotlin { jvmToolchain(17) }`。

### `core-ui/build.gradle.kts`

```kotlin
plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.rrajath.grove.coreui"
    compileSdk { version = release(36) }
    defaultConfig { minSdk = 23 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures { compose = true }
    testOptions { unitTests.isIncludeAndroidResources = true }
}

dependencies {
    implementation(project(":core-org"))
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.collections.immutable)
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
}
```

### `task-editor/build.gradle.kts`

```kotlin
plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.rrajath.grove.taskeditor"
    compileSdk { version = release(36) }
    defaultConfig {
        minSdk = 23
        consumerProguardFiles("consumer-rules.pro")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures { compose = true }
    testOptions { unitTests.isIncludeAndroidResources = true }
}

dependencies {
    implementation(project(":core-org"))
    implementation(project(":core-ui"))

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.collections.immutable)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.coil.compose)                 // ReadNote 内联图片
    implementation(libs.telephoto.zoomable.image.coil3)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.compose.ui.test.junit4)
}
```

### `:app` 依赖

```kotlin
dependencies {
    implementation(project(":core-org"))
    implementation(project(":core-ui"))
    implementation(project(":task-editor"))
    // 其余保持
}
```

---

## 4. 文件迁移清单

### 4.1 迁 `:core-org`

| 来源 | 目标 |
|---|---|
| `app/src/main/java/com/rrajath/grove/org/*.kt` | `core-org/src/main/kotlin/com/rrajath/grove/core/org/` |
| `vault/FileStore.kt`、`Vault.kt`（接口/纯逻辑） | `core-org` 或 `core-data`（见下） |

注意：`org/` 若改包名，所有 `import com.rrajath.grove.org.*` 需全局替换为 `com.rrajath.grove.coreorg.org.*`。可先保留原包名（模块允许不同 namespace 与包名），迁移成本最低：

> **低风险做法**：模块 `namespace` 新起，但 Kotlin 包名继续用 `com.rrajath.grove.coreorg.org`，这样编辑器/app 的 import 不用改。

### 4.2 迁 `:core-ui`

| 来源 | 目标 |
|---|---|
| `ui/theme/*.kt` | `core-ui/.../ui/theme/` |
| `ui/components/*.kt` + `ui/components/clock/*` | `core-ui/.../ui/components/` |
| `ui/util/*.kt`（编辑器用到的） | `core-ui/.../ui/util/` |
| `ui/newbadge/*.kt` | `core-ui/.../ui/newbadge/` |
| `ui/screens/SharedDialogs.kt`（`IconGlyph`/`NoteDialog`） | `core-ui/.../ui/components/` |
| 共享资源：`values*/strings_common.xml`、主题 colors/fonts | `core-ui/src/main/res/` |

### 4.3 迁 `:task-editor`

| 来源 | 目标 |
|---|---|
| `ui/editor/*.kt`（全部 24 个文件） | `task-editor/.../ui/editor/` |
| `ui/screens/ReadNoteScreen.kt` | `task-editor/.../ui/screens/ReadNoteScreen.kt` |
| `ui/vault/DocumentViewModel.kt` | `task-editor/.../ui/vault/`（或 `:core-data`） |
| `ui/vault/NoteRef.kt`、`DocumentModels.kt`、`BreadcrumbLabel.kt` | `task-editor` 或 `:core-data` |
| `ui/editor/` 的 Robolectric 测试 | `task-editor/src/test/` |

### 4.4 资源

| 资源文件 | 归属 |
|---|---|
| `values*/strings_editor.xml`（`editor_*`、`metadata_*`） | `:task-editor` |
| `values*/strings_attach.xml`（`attach_*`） | 一期随 `:task-editor`；二期随 `:attach` |
| `values*/strings_outline.xml` 中的 `read_*`、`outline_delete_one_*`、`count_headings` | `:task-editor` |
| `values*/strings_common.xml` 的 `action_*`、`app_name` 等共享键 | `:core-ui` |
| `drawable/ic_attach_*`、`ic_format_*`、`ic_code`、`ic_check_box` | `:task-editor`（或 `:core-ui`） |

迁移后模块内 `import com.rrajath.grove.taskeditor.R`；共享资源用 `import com.rrajath.grove.coreui.R as CoreR`。

> **替代方案（零资源迁移）**：由 `TaskEditorHost` 提供 `TaskEditorStrings` 接口，把每个 `R.string` 变成 `host.strings.editorLinkTitle()` 之类的函数。可避免移动 7 个语言目录，但会引入 ~100 个字符串函数，不推荐长期使用。

---

## 5. `EditorViewModel.Factory` 迁移

模块内不再 `import GroveApplication`：

```kotlin
// task-editor
class EditorViewModel(...) : ViewModel() {
    companion object {
        fun factory(host: TaskEditorHost): ViewModelProvider.Factory = viewModelFactory {
            EditorViewModel(
                vaultFlow = host.vaultFlow,
                sync = host.sync,
                index = host.index,
                settings = host.settings,
                keywords = host.keywords,
                dispatchers = host.dispatchers,
                templates = host.templates,
                attachFollow = host.attachments,
                ...
                clockService = host.clock,
                appLifecycle = host.lifecycle,
            )
        }
    }
}
```

`:app` 里：

```kotlin
val editorViewModel: EditorViewModel = viewModel(
    factory = EditorViewModel.factory(app.taskEditorHost)
)
```

---

## 6. 分步执行清单

### 阶段 0：锁定边界（0.5 天）

- [ ] 扩展 `ArchitectureBoundariesTest`：
  - `ui/editor` + `ReadNoteScreen` 不得 import `ui.agenda`、`ui/capture`、`ui/home`、`ui/checkin`、`ui/account`、`GroveApplication`。
  - 允许的包：`org`、`vault`、`data`、`settings`、`attach`、`clock`、`ui.components`、`ui.theme`、`ui.util`、`ui.newbadge`。
- [ ] 跑 `:app:testDebugUnitTest --tests "*ArchitectureBoundariesTest"`。

### 阶段 1：`:core-org`（1–2 天）

- [ ] 新建 `core-org` 模块并加入 `settings.gradle.kts`。
- [ ] 迁移 `org/*.kt`（保留包名 `com.rrajath.grove.coreorg.org`）。
- [ ] 把 `org` 测试迁到 `core-org/src/test`。
- [ ] `:app` 添加 `implementation(project(":core-org"))`，删除原 `org/` 目录。
- [ ] `:app:testDebugUnitTest` 通过。

### 阶段 2：`:core-ui`（2–3 天）

- [ ] 新建 `core-ui`（Compose + res）。
- [ ] 迁移 `ui/theme`、`ui/components`、`ui/util`（编辑器所需）、`ui/newbadge`、`SharedDialogs.kt`。
- [ ] 迁移共享字符串/颜色/字体资源。
- [ ] `:app` 与 `:task-editor` 引用 `coreui.R`。
- [ ] Robolectric 主题/组件测试迁到 `core-ui`。
- [ ] 全量测试通过。

### 阶段 3：`:task-editor` 骨架 + 端口（2–3 天）

- [ ] 新建 `task-editor` 模块。
- [ ] 添加 `port/` 接口：`TaskEditorHost`、`TaskIndex`、`TaskClock`、`AttachmentActions`、`EditorAppPort`。
- [ ] 迁移 `ui/editor/*`、`ReadNoteScreen`、`DocumentViewModel`。
- [ ] 用 `TaskIndex` 替换 `GroveDatabase`；用 `TaskClock` 替换 `ClockService`；用 `EditorAppPort` 替换 `GroveApplication`。
- [ ] 迁移编辑器资源。
- [ ] `:app` 实现 `TaskEditorHost`（在 `GroveApplication` 或 DI 容器）。
- [ ] `EditorViewModel.Factory` 改为 `factory(host)`。

### 阶段 4：清理与验证（1–2 天）

- [ ] 删除 `:app` 中重复的编辑器文件。
- [ ] 修 `WritePathRegistry`/`WritePaths`（编辑器写路径现在在模块内）。
- [ ] 更新 i18n/翻译测试（模块资源）。
- [ ] 更新 Maestro/Roborazzi 路径。
- [ ] `:app:testDebugUnitTest`、`:app:assembleDebug`、`:app:lintDebug` 全绿。

### 阶段 5（可选，二期）：`:core-data` / `:attach`

- [ ] 抽 `:core-data`：Room entities/DAO/database + vault 实现。
- [ ] 抽 `:attach`：`attach/*` + `ui/attach/*`。
- [ ] `:task-editor` 去掉端口适配器，直接依赖模块。

---

## 7. 风险与规避

| 风险 | 规避 |
|---|---|
| 资源 `R` 迁移导致 app 侧编译大量报错 | 一期先迁移 `strings_editor.xml` 等专用文件；共享键留 `:core-ui`，用 `as CoreR` 引用 |
| `GroveDatabase` 被大量 app 代码使用 | 不移动 Room，先做 `TaskIndex` 端口 |
| 附件 62 处引用 | 先做 `AttachmentActions` 薄端口；二期再搬 `:attach` |
| `DocumentViewModel` 依赖 `GroveApplication` | 用 `EditorAppPort` 替换（`string`/`startActivity`/附件/作用域） |
| Robolectric 测试跨模块资源 | `core-ui`/`task-editor` 各自 `unitTests.isIncludeAndroidResources = true` |
| 包名/命名空间冲突 | 模块 `namespace` 新起（如 `com.rrajath.grove.taskeditor`），Kotlin 包名可保持原样以降低 import 改动 |

## 8. 验收标准

- [ ] `:task-editor` 的 `src/main` 不再 import `com.rrajath.grove.GroveApplication`、`ui.agenda`、`ui.capture`、`ui.home`、`ui.checkin`、`ui.account`。
- [ ] `:task-editor` 只依赖 `:core-org`、`:core-ui` 与 Compose/AndroidX。
- [ ] `:app` 通过 `TaskEditorHost` 提供数据库、时钟、附件、模板、ID、reindex。
- [ ] `:app:testDebugUnitTest`、`:app:assembleDebug`、`:app:lintDebug` 通过。
- [ ] `ArchitectureBoundariesTest` 覆盖新边界。
