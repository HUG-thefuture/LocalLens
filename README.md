# 见图 · LocalLens

用一句中文找回本机图片或视频。比如“草地上踢球的运动员”“过年挂满红灯笼的街道”。无需账号、服务器或 API Key，首次使用也可以断网。Windows 和 Android 各自保存索引，不跨设备同步。

[下载 0.1.0 测试版](https://github.com/HUG-thefuture/LocalLens/releases/tag/v0.1.0) · [校验文件](https://github.com/HUG-thefuture/LocalLens/releases/download/v0.1.0/SHA256SUMS.txt) · [构建与测试](docs/BUILD.md)

| 平台 | 安装文件 | 使用方式 |
| --- | --- | --- |
| Windows 10/11 x64 | [MSI · 约 145 MiB](https://github.com/HUG-thefuture/LocalLens/releases/download/v0.1.0/LocalLens-Windows-x64.msi) | 双击安装，从桌面或开始菜单打开。使用系统的 [WebView2 运行时](https://developer.microsoft.com/microsoft-edge/webview2/)，精简系统可能需要补装。 |
| Android 10+ ARM64 | [APK · 约 200 MiB](https://github.com/HUG-thefuture/LocalLens/releases/download/v0.1.0/LocalLens-Android.apk) | 用系统安装器安装，在应用内选择文件。建库后也能从相册分享一张图片给见图，搜索相似画面。 |
| 桌面 Chrome / Edge 116+ | [扩展 ZIP · 约 143 MiB](https://github.com/HUG-thefuture/LocalLens/releases/download/v0.1.0/LocalLens-Extension.zip) | 可选。解压到固定位置，进入扩展管理，开启开发者模式，选择“加载已解压的扩展程序”，选中含 manifest.json 的目录。点击工具栏图标打开。 |

Windows 建议安装 MSI 即可。浏览器扩展有独立的图库。当前未上架应用商店，Windows 包未做发布者代码签名，系统可能提示未知发布者。Android 包使用项目独立签名。请从本仓库 Releases 获取文件，核对 SHA-256，无需关闭系统安全防护。

<p><img src="docs/windows.png" alt="Windows 本机图库首页" width="68%"> <img src="docs/android.png" alt="Android 首页，测试环境渲染" width="25%"></p>

## 从添加到查找

1. 选择本机图片和视频。电脑也可选择整个文件夹，包含子目录。首次建议先试十几张。建库期间保持应用打开，可以停止，已处理的项目会保留。
2. 输入你记得的主体、动作、环境和颜色。用简短的描述，模型最多接收 50 个正文词元。点击搜索，按画面相似度排序，可筛选图片或视频。
3. 点开结果查看原件。电脑点击“查看原件”后可定位播放。若文件移动、授权到期或原文件有改动，请重新选择。应用不会后台监控新增文件。
4. 点击“仅在本机处理”或“仅本机”可查看保存范围和清空索引。移出图库和清空索引都不会删除原文件。

### 隐私边界

- 模型和词表随包分发，搜索不调用在线接口。没有广告、统计和远程日志。应用不保存搜索历史。请选择已下载的本地文件，云盘、系统输入法、浏览器运行时和操作系统各有独立的网络与隐私设置。
- Android 未声明 INTERNET 或全盘存储权限，使用系统文件选择器。应用私有的 noBackupFilesDir/library.db 保存文件名、读取 URI、帧时间和向量。缩略图按需读取。移除索引时释放对应的持久授权。应用禁止系统截图，部分设备录屏或任务切换时会显示黑屏。
- Windows 使用本地 WebView2 虚拟主机，应用拦截外部请求。扩展无网站访问授权、无内容注入。两者的 IndexedDB 保存缩略图、文件名、大小、时间、可用的文件引用和向量。Windows 配置位于 %LOCALAPPDATA%\LocalLens\Profile，扩展保存在当前浏览器配置中。读取原件时系统可能再次要求授权。
- 本机索引包含私人信息，未额外加密。同一系统账户的其他使用者可能看到图库。共享电脑建议使用独立系统账户。清空属于数据库逻辑删除，无法保证磁盘级抹除。卸载 Windows 版前请先清空索引，卸载后可能保留用户配置。

### 能力边界

* 使用量化 Chinese-CLIP 对比视觉内容。相似度是排序依据，即使没有合适结果，也可能返回最接近的项目。暂不提供 OCR 全文搜索、语音检索或人脸身份识别。
* 视频按时长均匀抽取 3–12 帧，取最高分时间。Android 时长未知时尝试首帧。短暂镜头可能漏检，定位可能随解码器稍有偏差。动态图按静态画面处理。常见 JPEG、PNG、WebP、MP4 等的支持取决于设备解码器。
* 为了离线冷启动，包内含约 182 MiB 的模型原始数据。大型图库首次处理较慢，手机建议分批添加。Android 的系统持久授权数有上限，较早的文件可能需要再次授权。
* 这是首个测试版本。已验证 Windows WebView2 图文匹配和视频定位、MSI 解包、扩展文件一致性、Android APK 签名和权限、Java 模型推理及 Robolectric 测试。尚未验证 Android 实机、完整 Windows 安装卸载过程及商店分发。iOS、macOS 暂未适配。

## 来源

基于 [Chinese-CLIP](https://github.com/OFA-Sys/Chinese-CLIP)、[Xenova 量化模型](https://huggingface.co/Xenova/chinese-clip-vit-base-patch16/tree/f26904860903e70e050b8f48255e5f48401816e9) 和 [ONNX Runtime](https://github.com/microsoft/onnxruntime/tree/v1.22.0)。构建时将模型拆为图像与文本编码器，运行时按需切换。第三方声明见 [NOTICE.txt](NOTICE.txt) 和 [ThirdPartyNotices.txt](ThirdPartyNotices.txt)。Windows 包还包含 WebView2 SDK 的 LICENSE 与 NOTICE。
