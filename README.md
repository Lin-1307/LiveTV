# 云视界（LiveTV）

`com.livetv.app` —— 面向 **Android 电视盒子** 与 **手机** 的直播 / 影视点播应用。

- 直播：内置频道列表、多线路、清晰度选择、线路自动切换、自定义直播源。
- 影视：MacCMS 多源采集站聚合、搜索（支持拼音首字母与「猜你想搜」）、独立「历史」标签、继续观看、选集、备用线路自动切换。
- 设置：画面比例 / 解码方式 / 缓冲策略 / 自动切换备用线路，点击弹出选项对话框；支持应用内检查更新（GitHub Releases）。
- 适配：电视端 D-pad 遥控操作 + 返回键焦点流转；手机端触控、响应式布局与横竖屏全屏切换。

## 当前版本

- `versionName`：1.0.12（`versionCode`：13）
- 每次执行 `assemble*` / `build` 生成 APK 时，`app/build.gradle` 会自动把 `version.properties` 中的 `versionCode` 与 `versionName` 最后一节加 1。

## 构建

环境要求：

- JDK 17
- Android SDK（`compileSdk 36`，`minSdk 23`，`targetSdk 34`）
- Gradle 9.6 + Android Gradle Plugin 9.5.3（推荐直接用 Android Studio 打开项目同步）

命令行构建（将 `gradle` 替换为本地 Gradle 可执行文件）：

```bash
gradle assembleDebug
```

产物位于 `app/build/outputs/apk/debug/app-debug.apk`（debug 签名，可用于侧载与覆盖安装）。

> 版本自动递增逻辑在 `app/build.gradle`，版本记录在 `version.properties`。

## 应用内更新

1. 在 GitHub 上为本仓库发布 Release，例如 tag 为 `v1.0.13`，并上传一个 `.apk` 资产（如 `yunshijie-v1.0.13.apk`）。
2. 在 App 中进入 **设置 → 软件更新 → 更新仓库地址**，填写 `owner/repo`（本仓库为 `Lin-1307/LiveTV`）。
3. 点击 **检查更新**：App 会请求 `https://api.github.com/repos/{owner}/{repo}/releases/latest`，比较版本号并下载最新的 `.apk`，下载完成后自动拉起系统安装器（首次需允许「安装未知应用」）。

## 目录结构

```
app/src/main/java/com/livetv/app/   Java 源码
  MainActivity.java                 主界面与底部导航
  LiveTabView.java                  直播页签
  VodTabView.java                   影视页签（推荐 / 历史 / 分类 / 搜索）
  VodPlayerActivity.java            影视播放器
  PlayerActivity.java               直播播放器
  SettingsTabView.java              设置页
  AppUpdater.java                   GitHub Releases 更新检查 / 下载 / 安装
  AppDialog.java                    统一弹窗组件
app/src/main/assets/                频道、影视源与字体资源
app/src/main/res/                   图标、主题与 FileProvider 路径
version.properties                  版本号记录
```

## 说明

- 直播源与影视源均来自公开网络接口，应用仅做聚合与播放，供学习交流使用。
- `app/src/main/assets/fonts/Inter.ttf` 遵循 SIL Open Font License（见 `OFL.txt`）。
