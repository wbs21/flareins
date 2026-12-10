FlareIns Companion 安装说明
============================

重要：插件不是装到 Obsidian 应用目录，而是装到你的「仓库（vault）」里。

安装步骤：

1. 关闭 Obsidian。

2. 在 vault 根目录创建：
     <你的 vault>/.obsidian/plugins/flareins-companion/

3. 把压缩包里的以下文件复制到该目录：
     main.js
     manifest.json
     versions.json

4. 启动 Obsidian → 设置 → 第三方插件 → 启用 "FlareIns Companion"。

5. 在插件设置中点击 "Show pairing QR"，用手机 FlareIns 扫码配对。

6. 手机和电脑连接同一局域网，在 FlareIns 的手机端打开
   Notes → Notes sync → Scan QR，扫描电脑上的二维码即可。
   不需要输入连接码、IP 或端口。
   插件会记住上次使用的局域网端口；端口被占用时会自动改用空闲端口。

当前版本只包含局域网同步，不包含远程搜索或 rqmd 二进制。
