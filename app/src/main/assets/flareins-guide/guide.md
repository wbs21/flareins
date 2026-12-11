---
title: FlareIns × Obsidian 同步指南
created: 2026-12-10
tags: [flareins, obsidian, sync, guide]
---

# FlareIns × Obsidian 同步指南

FlareIns 现在把「笔记」作为首页。手机与 Obsidian 可以通过局域网双向同步整个 Vault（笔记、任务、打卡、记账与附件），不经过任何云服务。

FlareIns Companion 由独立仓库 [wbs21/FlareIns-Companion](https://github.com/wbs21/FlareIns-Companion) 维护；能搜到社区条目时可直接安装，搜不到时可按下面的步骤从 Release 手动安装。

![](attachments/flareins-guide/01-overview.png)

## 同步范围

同步以整个 Vault 为根，手机与 Obsidian 看到的是同一份文件：

- `FlareIns/notes/` 里的 Markdown 笔记；
- `FlareIns/tasks/`、`FlareIns/checkins/`、`FlareIns/account/` 里的任务、打卡与记账记录；
- Vault 中的其他笔记与文件，以及按附件设置保存的图片和附件（图片附件需要开启“同步附件”）。

任务、打卡与记账记录按记录级合并，避免同一文件反复产生冲突副本；其余文件按文件级同步，冲突会保留双份供你选择。个人设置不会同步。

## 1. 在 Obsidian 安装 FlareIns Companion

要求：Obsidian 桌面版 1.7.2 或更高版本。

如果你在社区插件里能搜到 **FlareIns Companion**：

1. 打开 Obsidian，进入 **设置 → 第三方插件**。
2. 关闭安全模式（如果 Obsidian 提示）。
3. 点击 **浏览**，搜索 **FlareIns Companion**。
4. 安装后点击 **启用**。

如果暂时搜不到，从 [FlareIns-Companion Releases](https://github.com/wbs21/FlareIns-Companion/releases) 下载最新版本的 `main.js`、`manifest.json` 与 `styles.css`，手动安装：

1. 退出 Obsidian。
2. 在 `<你的 Vault>/.obsidian/plugins/` 下新建 `flareins-companion/` 目录（如果你改过配置文件夹名，请用实际名称）。
3. 将上述三个文件复制到该目录。Release 不提供 zip；离线压缩包只能从插件源码运行 `npm run package` 自行生成。
4. 重新打开 Obsidian，进入 **设置 → 第三方插件**，启用 **FlareIns Companion**。

![](attachments/flareins-guide/02-install-plugin.png)

若暂时搜不到社区条目，请先确认 Obsidian 已更新到 1.7.2 或更高版本并刷新列表；仍搜不到时按上面的手动步骤安装。

## 2. 让手机和电脑在同一 Wi-Fi

手机和电脑需要连接同一个局域网。以下情况会导致配对或同步失败：

- 手机使用移动网络，电脑使用 Wi-Fi
- 路由器开启了 AP 隔离 / 客户端隔离
- 电脑或手机开启了会拦截局域网访问的 VPN
- 公司或酒店 Wi-Fi 禁止设备互访

同步只在你自己的局域网内进行，不经过 FlareIns 或 Obsidian 的服务器。

## 3. 显示配对二维码

在 Obsidian 中：

1. 打开 **设置 → FlareIns Companion**。
2. 点击 **Show pairing QR / 显示配对二维码**。
3. 桌面会显示一个 5 分钟有效的二维码。

![](attachments/flareins-guide/03-pairing.png)

二维码只用于首次配对。配对成功后，手机会保存长期设备密钥，以后在同一局域网会自动重连。

## 4. 手机扫描二维码

在 FlareIns 中：

1. 回到 **笔记** 首页。
2. 点击左上角的 FlareIns 图标进入设置。
3. 打开 **笔记同步 / Notes sync**。
4. 在 **添加设备** 下点击 **扫描二维码**。
5. 扫描电脑上的二维码。

电脑会弹出确认窗口，选择允许。连接成功后，FlareIns 会开始第一次同步。

## 5. 开始双向同步

同步是增量的：只传输有变化的文件，并在传输前比较哈希。

![](attachments/flareins-guide/04-sync.png)

同步完成后，你可以在手机的“笔记同步”页面看到：

- 已上传 / 已下载 / 冲突数量
- 上次同步时间
- 已配对设备
- 冲突记录

### 建议开启的选项

- **自动重连**：同一局域网内自动寻找已配对电脑。
- **后台同步**：WorkManager 每小时尝试同步；默认关闭。
- **同步附件**：同步图片与二进制附件（位置由附件设置决定）；关闭时只传输文本文件。
- **同步恢复历史**：同步有限数量的历史快照，便于恢复旧版本。

## 6. 冲突与删除

FlareIns 不会静默覆盖冲突内容。

- 两边同时修改同一个文件时，会生成独立的冲突副本。
- 可以在手机上的“冲突”区域选择保留本地、保留远程，或逐个查看后处理。
- 删除文件时，桌面端会在 `.flareins/sync-trash/` 保留删除备份。

## 7. 安全说明

- 配对二维码 5 分钟后过期，只用于首次建立信任。
- 传输使用局域网连接和加密会话，不依赖云账号。
- 已配对设备会保存长期密钥；可以在 Obsidian 或 FlareIns 中移除。
- 不要在不可信的公共 Wi-Fi 上随意批准陌生设备。

## 常见问题

### 搜不到 FlareIns Companion

请先确认 Obsidian 版本不低于 1.7.2，并在 **第三方插件 → 浏览** 中刷新列表；仍搜不到时重启 Obsidian，或按第 1 节的手动步骤安装。

### 二维码过期

重新在 Obsidian 点击 **Show pairing QR**，生成新的二维码后再扫描。

### 手机能看到电脑，但连接失败

确认两台设备在同一 Wi-Fi、没有 AP 隔离，并检查电脑防火墙是否允许 Obsidian 访问局域网。

### 笔记同步了，但图片没有

在手机的 **笔记同步 → 选项** 中打开 **同步附件**，然后点一次“立即同步”。

### 提示签名或版本冲突

手机和电脑上的 FlareIns / Companion 版本可能不一致。先升级到最新版本，再重新连接。

---

*这篇指南随 FlareIns 内置。你可以自由编辑或删除它；升级应用不会覆盖你已经修改过的版本。*
