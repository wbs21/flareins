---
title: FlareIns × Obsidian 同步指南
created: 2026-12-10
tags: [flareins, obsidian, sync, guide]
---

# FlareIns × Obsidian 同步指南

FlareIns 现在把「笔记」作为首页。手机里的 Markdown 笔记可以通过局域网与 Obsidian 双向同步，不经过任何云服务。

FlareIns Companion 已提交 Obsidian 社区插件审核。审核通过后可以直接在 Obsidian 的社区插件里搜索安装；审核期间也可以用文末的手动安装方式。

![[attachments/flareins-guide/01-overview.png]]

## 同步范围

只有以下内容会进入 Obsidian：

- `notes/` 里的 Markdown 笔记
- `attachments/` 里的图片与附件（需要在手机上开启“同步附件”）

任务、打卡、记账和个人设置不会同步到 Obsidian。

## 1. 在 Obsidian 安装 FlareIns Companion

要求：Obsidian 桌面版 1.5 或更高版本。

1. 打开 Obsidian，进入 **设置 → 第三方插件**。
2. 关闭安全模式（如果 Obsidian 提示）。
3. 点击 **浏览**，搜索 **FlareIns Companion**。
4. 安装后点击 **启用**。

![[attachments/flareins-guide/02-install-plugin.png]]

如果暂时还搜不到插件，可以手动安装：

1. 关闭 Obsidian。
2. 在你的 vault 根目录创建：
   ```text
   <vault>/.obsidian/plugins/flareins-companion/
   ```
3. 把 `main.js`、`manifest.json`、`versions.json` 复制进去。
4. 重新打开 Obsidian，进入 **设置 → 第三方插件**，启用 **FlareIns Companion**。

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

![[attachments/flareins-guide/03-pairing.png]]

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

![[attachments/flareins-guide/04-sync.png]]

同步完成后，你可以在手机的“笔记同步”页面看到：

- 已上传 / 已下载 / 冲突数量
- 上次同步时间
- 已配对设备
- 冲突记录

### 建议开启的选项

- **自动连接**：同一局域网内自动寻找已配对电脑。
- **后台同步**：切到后台后继续同步。
- **同步附件**：同步 `attachments/` 中的图片和附件；不同步图片时，只有 Markdown 文本会传输。
- **同步恢复历史**：同步有限数量的历史快照，便于恢复旧版本。

## 6. 冲突与删除

FlareIns 不会静默覆盖冲突内容。

- 两边同时修改同一个文件时，会生成独立的冲突副本。
- 可以在手机上的“冲突”区域选择保留本地、保留远程，或逐个查看后处理。
- 删除文件时，桌面端会在 `.flareins/sync-trash/` 保留删除备份。
- 单个文件传输上限为 64 MB。

## 7. 安全说明

- 配对二维码 5 分钟后过期，只用于首次建立信任。
- 传输使用局域网连接和加密会话，不依赖云账号。
- 已配对设备会保存长期密钥；可以在 Obsidian 或 FlareIns 中移除。
- 不要在不可信的公共 Wi-Fi 上随意批准陌生设备。

## 常见问题

### 搜不到 FlareIns Companion

插件仍在社区审核中，或者你的 Obsidian 还没有刷新社区插件列表。可以先用上面的“手动安装”方式。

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
