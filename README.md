# 中州鹅 · 私人定制版

本仓库是**当前实际用于打包 APK 的工作源码**，不是官方 fork 的镜像副本。基于 [SandyYuR/Zhongzhou-Goose](https://github.com/SandyYuR/Zhongzhou-Goose) / [fcitx5-android](https://github.com/fcitx5-android/fcitx5-android) 的前端，引擎直连 [Rime 中州韵](https://github.com/rime)，**不含 Fcitx 后端**，只保留 `fx` flavor。

## 这个版本是什么

- **直连架构**：Kotlin → 单一 native owner → JNI → librime。保留 Fcitx 类名、包名、IPC/AIDL 与布局字段只是为了兼容，不再恢复旧原生后端、`app/src/main/cpp` 或 `mainline`。
- **精剪过的设置**：移除数据与备份、JS 插件、语音、方案导入、同步用户词典、WebDAV、万象方案更新等入口及其专属代码；被其它功能共用的底层保留。
- **主题精简**：保留 WeChat Dark / Light、Monet Light / Dark、PixelLight / PixelDark；随机主题保留算法生成但拆成「随机主题Light」「随机主题dark」两个槽位；图标主题只保留默认、谷歌、水彩。
- **本机新增**：空格滑动光标灵敏度（`spaceCursorStepDp`，4–48dp，数值越小越灵敏），设置页与中英文案已同步。
- **打包形态**：默认 `assembleFxRelease` + R8 minify，仅 `arm64-v8a`，Android debug 证书签名（与历史同签名，可覆盖安装；与官方正式版签名不同）。

Rime 方案和词典不随包分发，需要导入自己的方案后部署。

## 构建

对外依赖由仓库锁定：Gradle 9.9.3（Wrapper 带 SHA-256 校验）、AGP 9.5.3、Kotlin 2.4.21、KSP 2.3.14、Java 17、Android SDK 36、NDK `28.0.13004108`。引擎 SDK 版本由 `native/rime-sdk.lock.json` 固定。

```sh
./prepare_personal_build.sh
./gradlew -PbuildABI=arm64-v8a :app:assembleFxRelease
python3 tools/verify-direct-rime-apk.py app/build/outputs/apk/fx/release/*.apk
```

注意：

- 发布包**禁止**使用 `-PlocalRimeSdkDir`；本地 SDK 只能用于 Debug。
- 不要在有云同步的目录里跑 Gradle，写缓存会失败。开发前先把源码放到纯英文、无云同步的路径，再把工作区未提交改动同步过去。
- 各台机器的 JDK/SDK 路径差异记录在 `.workbuddy/memory/`（不入库），以 `AGENTS.md` 和 `build-logic/convention/src/main/kotlin/Versions.kt` 为准。
- 跨机同步曾把 `gradle/wrapper` 下的文件变成 42 字节文本或 0 字节，拉取后先确认 `gradle-wrapper.jar` 仍是约 43 KB。

## 版本管理

**只用 Git 做版本管理**，跨电脑、跨 AI 都从同一个私人仓接续。完整规则见 [AGENTS.md](AGENTS.md) 的「版本管理」一节：开工前先看状态和远端、只暂存明确文件、提交并推送，禁止把 `.workbuddy/`、APK、构建产物和本地配置入库。

上游 `SandyYuR/fcitx5-android` 挂在 `upstream` 只读远端，私人仓是 `origin`。旧的 `fcitx_fxliang_slik` 工作线（官方 fork 副本）不在这个仓库里。

## 致谢与来源

- **落字特效、指尖生花**：来自**同文大海版**。
- **果冻特效**：来自**豆沙包**大佬魔改的**豆包输入法**。
- 本项目是 **OrganOsiris** 的个人自用版本，仅按自己的使用习惯维护，不承诺通用性与长期支持。

## 许可

沿用上游的 [Apache-2.0 许可证](LICENSE)。感谢 Fcitx5 for Android、fxliang、Rime、OpenCC 与所有贡献者。
