# 本机构建和验收

构建环境为 Windows x64、PowerShell 7.2+、Node.js 24、npm、JDK 21、.NET Framework 4.8 和 WebView2。请从项目根目录执行。首次构建需要网络，最终用户不需要安装开发工具。

```powershell
npm ci --ignore-scripts
node tools/models.cjs
./windows/build.ps1
# Android 0.2.0 可单独构建，本次桌面发布不需要这一步。
# ./android/build.ps1
```

- 模型来自固定提交，下载原始量化文件和词表后先验证 SHA-256。tools/models.cjs 沿输出节点回溯依赖，保留归一化和必要常量，生成 models/vision.onnx 和 models/text.onnx。两个编码器均输出 512 维向量。
- Windows 脚本下载并校验 WebView2 SDK 1.0.3405.78 和 WiX 3.14.1 构建工具，调用系统 C# 编译器。只打包白名单文件。扩展和 Windows 共用同一套界面和推理代码。
- Android 脚本校验 Android Platform 35、Build Tools 35.0.1 和 ONNX Runtime Android 1.22.0。构建前请确认适用的 [Android SDK 条款](https://developer.android.com/studio/terms)。可设置 JAVA_HOME 指向 JDK。首次构建生成本机专用签名，保存在 .signing 下并以当前 Windows 用户 DPAPI 保护口令。不要提交该目录。请妥善备份发布签名和可恢复的账户环境，换签无法直接覆盖已安装版本。
- Windows 和扩展输出到 dist/v0.3.0，Android 输出到 dist。安装包包含大模型，不提交到 Git 历史。.work 是构建临时目录，node_modules 和 models 可通过以上步骤重建。

## 桌面模型打包

windows/build.ps1 自动运行 tools/compact.mjs，先校验两个原始编码器和词表的 SHA-256。原始 models 目录供 Android 继续使用。桌面端只保留当前分词器能输出的词元、保留编号和 52 个位置。构建会检查嵌入表形状、对照原词表全部 21,128 个输入的分词结果，并把对应的原始嵌入行按新编号写入。修改分词、词元上限、上游模型或词表时，必须同时复核这些条件。

tools/encode.mjs 对大矩阵按列作可逆偏移，再用四路交错的字节 rANS 编码。算法参考 [Fabian Giesen 的 ryg_rans](https://github.com/rygorous/ryg_rans/blob/master/rans_byte.h)。构建后通过 web/codec.mjs 解包并对照编码前后的 SHA-256。安装包中保留 .onnx 文件名，内容是带 LL3 头的本地压缩数据，不能直接交给通用 ONNX 阅读器。Windows 从 web/weights 目录读取，扩展从包根目录读取。解压只在内存中进行。

## 旧版增量更新

0.3.0 改变了权重布局，重新安装使用完整包。历史补丁脚本只用于 0.1.0 到 0.2.0，复现请使用 [0.2.0 构建说明](https://github.com/HUG-thefuture/LocalLens/blob/v0.2.0/docs/BUILD.md)。

## 回归检查

```powershell
node --test tests/engine.test.mjs tests/codec.test.mjs
./tests/run.ps1
./tests/run.ps1 -Extension
./tests/run.ps1 -Benchmark -Picker
./tests/run.ps1 -Benchmark -Picker -Extension
./tests/run.ps1 -Corpus
./tests/run.ps1 -Corpus -Extension
Get-FileHash dist/v0.3.0/*.msi,dist/v0.3.0/*.zip -Algorithm SHA256
```

先构建完整包，再使用 -Extension 从 ZIP 加载。测试运行在独立的 WebView2 配置中，测试视图通过开发者协议模拟断网，不更改系统网络设置。-Benchmark 比较首图、后续图片、固定视频及文字编码，-Picker 额外模拟选文件和输入文字各花 1.5 秒。-Corpus 输出 64 条固定描述的向量总摘要。不同机器的浮点运算可能存在差异，请在同一设备上对比。

tests/run.ps1 用独立 WebView2 配置和单独测试页面，从公开地址获取两张校验过的图片。测试在内存中生成先出现灯笼后出现场上球员的 WebM。验证四条中文描述与图片排序、抽帧时间、重新载入数据库、选择文件、原图预览、移除单项与清空。测试页面、测试消息接口和样图不会进入安装包。

Android 构建脚本检查 APK v3 签名、16 KiB 对齐、无请求权限和包内文件哈希。发布前另用桌面 JVM 的位图及文件适配器从最终 APK 的分段权重还原模型并运行 Engine，验证灯笼和足球各两条中文描述及同图检索。tests/android/run.ps1 会按 deps.lock 校验测试依赖，在 Robolectric 的 Android 15 环境验证启动与选取文件、系统重建后继续导入、SQLite 排序与删除、界面渲染，结果图位于 .work/android-test/screen.png。以上都无法替代不同手机上的硬件视频解码测试。

正式推广前建议在目标机型断网安装，选择多种尺寸照片与长短视频，检查停止后重开、重新授予权限、删除索引后原文件完整性，以及系统安装与卸载行为。
