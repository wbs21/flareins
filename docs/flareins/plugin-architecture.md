# FlareIns Obsidian 插件架构

> 注：插件源码已迁移到独立仓库 [`wbs21/FlareIns-Companion`](https://github.com/wbs21/FlareIns-Companion)。本文作为架构记录保留。

本文记录插件的实际分层、依赖方向与兼容边界。Android 应用架构见
[architecture.md](architecture.md)；本文只描述 Obsidian 插件，不把两端共享的
LAN 协议误当成单侧实现细节。

## 1. 目标与约束

插件架构围绕四个目标组织：

1. **`main.ts` 只做装配**：注册 Obsidian 的 view、command、ribbon、event 与
   setting tab，把运行时职责交给专用 controller/service。
2. **稳定公共入口**：`flareData.ts`、`flareViews.ts`、`settings.ts` 等旧入口
   继续作为 barrel 或窄接口，避免拆分破坏调用方和测试。
3. **协议行为不变**：LAN 帧、握手、配对、文件/记录合并、Notice 文案和设置
   格式保持兼容；重构只调整代码归属，不单方面改变 Android 合同。
4. **副作用有明确所有者**：设置写入、LAN 生命周期、配对审批、预览生成分别
   由一个对象串行管理，避免跨模块直接抢写或隐式重启。

## 2. 总体分层

```text
Obsidian host
    │
    ▼
main.ts（Composition Root）
    ├── SettingsStore ── settingsSchema / settings.ts（UI）
    ├── LanController ── LanServer ── LanHandshake
    │                         │              └── protocol / protocolFrames
    │                         ├── LanConnections
    │                         ├── LanMessageRouter ── lanList/File/History routes
    │                         ├── VaultSync ── VaultHashIndex / VaultConflicts / VaultTrash
    │                         ├── RecoveryStore ── RecoveryMetadataStore / RecoveryStorage / RecoveryEntries
    │                         ├── VcStore
    │                         └── MdnsAdvertiser / DiscoveryResponder
    ├── PairingController ── PairingManager / QR modal
    ├── PreviewController ── ExcalidrawPreviewGenerator
    └── Flare views ── flareViewBase / tasksView / checkinsView / accountView
                            │
                            └── flareData barrel ── model / IO / data services
```

依赖方向是单向的：

- `main.ts` 可以依赖 controller 和 Obsidian 表面；
- controller 依赖窄 host 接口，不反向 import `main.ts`；
- LAN 路由依赖 `VaultSync`、`VcStore`、`RecoveryStore`，不依赖 TCP socket；
- 数据模型与解析器不依赖 view；
- `protocol.ts` 是传输合同，不能为了 UI 方便引入 Obsidian 类型；
- 领域模块之间没有循环依赖。

## 3. Composition Root：`main.ts`

`main.ts` 现在只保留以下职责：

- Obsidian 生命周期（`onload` / `onunload`）；
- view、ribbon、command、setting tab 注册；
- vault 事件注册：rename/delete 通知 LAN，Excalidraw create/modify/rename/delete
  通知预览队列；
- 组装并连接 controller；
- 状态广播、用户可见错误和诊断文本；
- 实现 `FlareInsSettingsHost`，向设置 UI 暴露窄接口。

原先分散在 `main.ts` 的设置持久化、LAN 启动/停止、配对 QR、预览队列和诊断
逻辑已下沉。`main.ts` 不应重新引入文件解析、协议分支或磁盘写入细节。

### Controller 职责

| 对象 | 所有权 |
|---|---|
| `SettingsStore` | 设置加载、归一化、500 ms debounce、串行快照写入、flush/dispose、保存后 LAN 重启 |
| `LanController` | LAN server 的启动/停止串行化、首选端口与自动端口回退、mDNS 回调、rename/delete fan-out |
| `PairingController` | 配对码生成与过期、QR 生命周期、审批 modal 串行队列、设备白名单写入 |
| `PreviewController` | Excalidraw 预览的 debounce、单并发队列、删除清理、功能开关 |
| `PluginLog` | 有界诊断日志；不记录配对码或永久密钥 |

`LanController` 与 `PairingController` 通过回调互相协作，而不是互相持有：
controller 只依赖 host 接口，composition root 决定它们如何连接。

## 4. 设置数据流

```text
Settings UI
    │ 直接修改当前 settings 对象
    ▼
FlareInsSettingsHost
    ├── scheduleSettingsSave(restartLan?)   （输入框：debounce）
    └── saveSettings(restartLan?)           （开关/删除：立即 flush）
             │
             ▼
       SettingsStore
             ├── snapshot()                 （复制数组/设备对象）
             ├── persistQueue.then(saveData)（严格串行）
             └── restartLan()               （仅写盘成功后）
```

关键语义：

- `normalizeSettings()` 是外部数据的唯一入口；缺失或非法字段回落默认值，
  不把未知字段带进运行时设置。
- 每次写入都保存当时的深拷贝快照；连续保存不会因异步完成顺序不同而回退。
- `scheduleSave()` 在 500 ms 内合并重复修改；`save()` 会先 `flush()`，再按需
  重启 LAN。
- `flush()` 即使队列前一次失败，也会继续尝试下一次写入。
- 设置 UI 通过 `FlareInsSettingsHost` 访问插件，不直接依赖 `SettingsStore`
  或 `FlareInsPlugin` 的具体实现。

## 5. LAN 架构

### 5.1 传输与生命周期

`LanServer` 只负责 TCP server、连接上限、socket 超时、mDNS/UDP discovery、
mutation lock 与连接装配。每种连接有独立的 frame decoder 和发送器；入站 frame
按 socket 串行处理，避免大文件或 chunk 突发导致乱序。

握手与字节层已按职责拆出：

| 模块 | 职责 |
|---|---|
| `lanConnections.ts` | 单连接装配：连接上限、限流、socket 关闭/错误/超时、入站队列、sender 注册与广播 |
| `lanHandshake.ts` | 连接级握手、协议版本与能力协商、永久密钥选择、会话状态与认证 deadline |
| `protocol.ts` | 消息类型、能力常量与兼容重导出；保持既有导入路径不变 |
| `protocolFrames.ts` | HKDF、key id、frame seal/open、`KeyEntry`、`FrameDecoder` 等字节级帧层 |

`protocol.ts` 继续重新导出 `protocolFrames.ts` 的全部原有符号，所以调用方
`from "./protocol.js"` 无需改动。拆分只调整代码归属，不改变 frame 布局、
AAD、replay 或 key-id 语义。

`LanController` 位于 `LanServer` 之上，负责：

- 根据设置决定是否允许启动（二维码过期、无配对密钥、无 vault）；
- 优先使用上次端口，失败后回退到系统分配端口；
- 把真实端口写回设置；
- 在设置变更后安全重启；
- 把状态和错误转换为插件状态/Notice。

### 5.2 消息路由

`LanMessageRouter` 是协议分发器，不持有 socket：

1. 拒绝已经下线的 `query` 搜索协议；
2. 清理并验证可选的向量时钟；
3. 依次尝试文件列表/读取、文件写入/重命名/chunk、历史记录路由；
4. 未知消息返回统一的 `unsupported message` 错误。

对应模块：

| 模块 | 职责 |
|---|---|
| `lanListRoutes.ts` | 文件列表、分页列表、单文件读取 |
| `lanFileRoutes.ts` | rename、chunk start/data/end、upload、delete、冲突与因果判断 |
| `lanHistoryRoutes.ts` | recovery history 的 path/list/fetch/push |
| `lanMessageGuards.ts` | 配对字段校验、待处理消息大小估算 |
| `lanCausality.ts` | 本地磁盘状态与向量时钟的协调 |
| `lanTransfers.ts` | 单连接 chunk 内存、大小/哈希校验与淘汰 |
| `lanListSnapshots.ts` | 60 秒 TTL、最多 4 份、有界分页快照 |

路由模块只接收 `send` 回调，不直接访问 socket。`LanServer` 在进入 router 之前
完成握手和会话校验，router 不再复制鉴权逻辑；这样协议处理可以与 TCP 生命周期
分开测试。

### 5.3 存储协作

LAN 侧的大模块只保留业务编排，协作模块各自拥有一种存储职责：

| 模块 | 职责 |
|---|---|
| `VaultHashIndex` | SHA-256、stat 键缓存与清理 |
| `VaultConflicts` | `.flareins/conflicts` 冲突副本、旧格式迁移与保留上限 |
| `VaultTrash` | `.flareins/sync-trash` 删除/覆盖备份与目录保留上限 |
| `RecoveryMetadataStore` | `path.txt`、快照元数据原子读写与指纹校验 |
| `RecoveryStorage` | 快照 id 发现、分页裁剪、过期清理与配额统计 |
| `RecoveryEntries` | 单条快照的 stat/元数据校验与 `HistoryEntry` 构造 |

`VaultSync`、`RecoveryStore` 继续作为稳定门面，负责路径规范、业务判断和调用顺序；
协作模块不得反向依赖门面，避免形成环。

### 5.4 因果关系与冲突

文件写入遵循 read-modify-write，并在 `LanServer` 的 mutation lock 内执行。因果
比较使用 `VcStore` 的 `compare()`；`lanCausality.ts` 只做“本地状态是否变化”的
适配，不实现第二套向量时钟算法。记录级合并由 `recordMerge.ts` / Android 合同
共同约束，插件不自行改变记录格式。

## 6. Flare 数据领域

`flareData.ts` 是稳定 barrel，调用方继续使用原有导入路径；实现按职责拆为：

| 模块 | 内容 |
|---|---|
| `flareModel.ts` | 目录常量、`TaskItem` / `TaskDraft` / `CheckinProject` / `AccountRecord`、日期工具 |
| `flareIO.ts` | Obsidian vault 文本读取/写入、Org 文件枚举、文件名清洗 |
| `tasksData.ts` | 任务解析、渲染、状态切换、标题更新、删除和已计划日期扫描 |
| `checkinsData.ts` | 打卡项目解析/渲染、连续天数、日期偏移 |
| `accountData.ts` | 账本解析/渲染、金额格式、分类归一化、记录 id |
| `flareServices.ts` | 三个 view 的文件级 service（`TaskService` / `CheckinService` / `AccountService`） |


`recordMerge.ts` 保留独立的记录合并解析器。它需要遵守 Android 兼容合同，
不能为了减少几行代码而与 view 的宽松展示解析器强行合并；金额格式和分类归一化
等语义完全一致的 helper 从 `accountData.ts` 复用。

## 7. View 边界

`flareViews.ts` 仍是稳定 barrel，导出原有 view 类型、注册常量和打开函数；
实现拆为：

- `flareViewBase.ts`：`FlareView` 基类、公共 DOM/卡片/空状态/搜索/导航/刷新；
- `flareViewModals.ts`：Task、Check-in、Account 三个输入 modal；
- `tasksView.ts`：任务列表、过滤、排序和任务操作；
- `checkinsView.ts`：打卡项目、连续天数和打卡操作；
- `accountView.ts`：账本、分类图、趋势图和记录列表。

view 只通过 `flareServices.ts` 和 `flareData.ts` 访问领域逻辑；它们不直接依赖
controller、LAN 或设置存储。新增共享 UI 应放到 `flareViewBase.ts`，新增领域
解析应放到对应 data 模块，避免重新把逻辑堆回 barrel。

## 8. 兼容合同

以下内容属于对外行为，重构不得随意改变：

- `manifest.json` 中的插件 id（`flareins-companion`）、版本、`isDesktopOnly`；
- LAN `PROTOCOL_VERSION`、能力字符串、frame framing 和 AAD/replay 语义；
- QR URL 格式、配对码 TTL、设备白名单字段；
- GitHub Release 资产固定为 `main.js`、`manifest.json`、`styles.css`；本地
  `npm run package` 生成的 `flareins-companion-<version>.zip` 额外包含
  `versions.json`、安装说明与许可文件；
- `flareData.ts`、`flareViews.ts`、`settings.ts` 的既有公共导出；
- Notice 文案与设置字段的持久化形状；
- Android 与插件共享的 record merge 合同。

协议常量由 `scripts/gen-lan-protocol.mjs` 生成，插件侧只消费生成结果。若确需
协议变更，应先更新共享生成器和 Android，再更新插件；不能在插件里单独“修”
协议行为。

## 9. 测试策略

`npm test` 是插件回归门禁，覆盖：

- `test:settings-store`：归一化、debounce、串行写入、flush、重启顺序，以及
  单次写盘失败后队列可继续、重启只在成功后执行；
- `test:vc-store`：向量时钟状态持久化、写盘失败后的 dirty 保留与重试、
  临时文件清理和恶意/损坏节点过滤；
- `test:history` / `test:sync`：LAN 历史与二进制/paged 同步；
- `test:preview`：预览生成/删除，以及删除与在途读取的 revision 竞态；
- `test:mdns` / `test:discovery` / `test:key-id`；
- `test:merge` / `test:contract`：记录合并及 Android 跨语言一致性；`test:sync`
  还会读取 `contract/lan-protocol-vectors.json` 校验协议版本、能力与握手向量；
- LAN 协议镜像由 Android 仓库的 `node scripts/gen-lan-protocol.mjs --check`
  逐字节校验 Kotlin 生成文件与 Android 测试 fixture；插件不能单方面修改协议
  常量或让双端测试使用不同向量；
- `test:views` / `test:services`：Flare 数据解析、渲染和文件 service；
- `test:pairing`：配对码与 QR URL。

测试通过 `LanServer` 的兼容 `route(...)` wrapper 或协议级 harness 驱动，不依赖
私有实现细节。新增拆分模块应优先补纯函数/边界测试，而不是把所有覆盖继续堆在
`main.ts` 的集成测试里。

## 10. 仍然存在的债务

1. **`lanServer.ts` 仍负责监听编排**：握手已拆到 `LanHandshake`，单连接装配与
   广播已拆到 `LanConnections`，路由也已独立；剩余约 250 行是监听生命周期、
   discovery、mutation lock 与依赖装配。继续缩短的收益已低于维护成本。
2. **`vaultSync.ts` / `recoveryStore.ts` 已回到门面规模**：前者约 360 行，冲突
   副本和 trash 备份已拆到 `VaultConflicts` / `VaultTrash`；后者约 310 行，存储
   维护和条目构造已拆到 `RecoveryStorage` / `RecoveryEntries`。剩余是扫描、导入、
   配额与安全策略的业务顺序，继续拆分前应先有独立行为护栏。
3. **`i18n.ts` 是大字典而非逻辑模块**：可以按语言拆文件，但会增加构建与查找
   复杂度，当前收益低于 LAN 与设置边界整治。
4. **记录解析器有意保留双实现**：view 解析与 merge 合同解析目标不同；若要统一，
   必须先证明 Android/插件跨语言 golden 不变。
5. **协议不能由插件单方面演进**：Android 与插件共享 `contract/lan-protocol-vectors.json`。
   任何字段或能力变更都必须先改合同并重新生成双端镜像，再跑 `npm run test:sync`、
   `npm run test:contract` 与 Android 仓库的 `node scripts/gen-lan-protocol.mjs --check`；
   镜像漂移时 `--check` 会直接失败。

后续优化应优先保持当前入口和协议稳定，再做有独立测试护栏的垂直拆分。
`flareData.ts`、`flareViews.ts`、`protocol.ts`、`settings.ts` 等公共入口在拆分
后继续保留原导出，这是一条有意的兼容决策，而非尚未完成的迁移。
