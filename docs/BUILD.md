# 本机构建和验收

构建环境为 Windows x64、PowerShell 7.2+、Node.js 24、npm、JDK 21、.NET Framework 4.8 和 WebView2。请从项目根目录执行。首次构建需要网络，最终用户不需要安装开发工具。

```powershell
npm ci --ignore-scripts
node tools/models.cjs
./windows/build.ps1
./android/build.ps1
```

- 模型来自固定提交，下载原始量化文件和词表后先验证 SHA-256。tools/models.cjs 沿输出节点回溯依赖，保留归一化和必要常量，生成 models/vision.onnx 和 models/text.onnx。两个编码器均输出 512 维向量。
- Windows 脚本下载并校验 WebView2 SDK 1.0.3405.78 和 WiX 3.14.1 构建工具，调用系统 C# 编译器。只打包白名单文件。扩展和 Windows 共用同一套界面和推理代码。
- Android 脚本校验 Android Platform 35、Build Tools 35.0.1 和 ONNX Runtime Android 1.22.0。构建前请确认适用的 [Android SDK 条款](https://developer.android.com/studio/terms)。可设置 JAVA_HOME 指向 JDK。首次构建生成本机专用签名，保存在 .signing 下并以当前 Windows 用户 DPAPI 保护口令。不要提交该目录。请妥善备份发布签名和可恢复的账户环境，换签无法直接覆盖已安装版本。
- 输出在 dist。安装包包含大模型，不提交到 Git 历史。.work 是构建临时目录，node_modules 和 models 可通过以上步骤重建。

## 生成 Windows 小型补丁

首先运行 Windows 完整构建。将仓库 v0.1.0 Release 的原始 MSI 放到 .work/old/LocalLens-Windows-x64.msi，执行以下命令。

~~~powershell
./windows/patch.ps1 -PreviousMsi .work/old/LocalLens-Windows-x64.msi
~~~

脚本校验旧安装包 SHA-256，在临时目录里用 Windows Installer 的管理映像模式和 WiX Torch、Pyro 生成 MSP，再对旧版副本应用补丁并与更新目标逐文件比对。为了兼容 0.1.0 的注册表组件键路径，WiX 会报告 PYRO1097。管理映像测试不能覆盖所有已安装系统的替换策略。新装用户直接使用完整 MSI。扩展的增量 ZIP 由完整构建同步生成，缺少模型与推理库，需覆盖旧版使用。

## 回归检查

```powershell
node --test tests/engine.test.mjs
./tests/run.ps1
./tests/run.ps1 -Benchmark
./tests/android/run.ps1
Get-FileHash dist/*.msi,dist/*.msp,dist/*.zip,dist/*.apk -Algorithm SHA256
```

tests/run.ps1 用独立 WebView2 配置和单独测试页面，从公开地址获取两张校验过的图片。测试在内存中生成先出现灯笼后出现场上球员的 WebM。验证四条中文描述与图片排序、抽帧时间、重新载入数据库、选择文件、原图预览、移除单项与清空。测试页面、测试消息接口和样图不会进入安装包。

Android 构建脚本检查 APK v3 签名、16 KiB 对齐、无请求权限和包内文件哈希。发布前另用桌面 JVM 的位图及文件适配器从最终 APK 的分段权重还原模型并运行 Engine，验证灯笼和足球各两条中文描述及同图检索。tests/android/run.ps1 会按 deps.lock 校验测试依赖，在 Robolectric 的 Android 15 环境验证启动与选取文件、系统重建后继续导入、SQLite 排序与删除、界面渲染，结果图位于 .work/android-test/screen.png。以上都无法替代不同手机上的硬件视频解码测试。

正式推广前建议在目标机型断网安装，选择多种尺寸照片与长短视频，检查停止后重开、重新授予权限、删除索引后原文件完整性，以及系统安装与卸载行为。
