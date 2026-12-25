# 云视界（LiveTV）

`com.livetv.app` —— 面向 **Android 电视盒子** 与 **手机** 的直播 / 影视点播应用。

- 直播：内置频道列表、多线路、清晰度选择、线路自动切换、自定义直播源；电视端直播播放器控制栏、选集面板与影视播放器保持一致，直播标签页 DOWN 键依次经过状态栏 → 筛选 → 首个节目。
- 影视：MacCMS 多源采集站聚合（内置 32 个经探测可用的公开采集源，并可从公开发布的影视配置订阅自动发现新源）、搜索（支持拼音首字母与「猜你想搜」）、独立「历史」标签、继续观看、选集、备用线路自动切换、**播放倍速（0.5x–3.0x）** 与 **暂停后继续预缓冲**（退出播放自动停止加载）。
- 应用主题：跟随系统 / 深色 / 浅色（设置 → 应用主题），首页、影视、直播、设置、搜索弹窗、所有对话框与播放器（控制栏、选集面板、手势 HUD）全局统一换肤。
- 设置：画面比例 / 解码方式 / 缓冲策略 / 自动切换备用线路 / 应用主题，点击弹出选项对话框；支持应用内检查更新（GitHub Releases，更新仓库固定为 `Lin-1307/LiveTV`）。
- 手机体验：
  - 响应式布局与横竖屏全屏切换；影视从竖屏切换到横屏全屏时不重建播放器，继续播放。
  - 横屏全屏手势：**左半屏上下滑 = 亮度**，**右半屏上下滑 = 音量**，**横向滑动 = 快进/快退预览**（仅影视，松手后跳转；直播不响应左右滑动）。亮度 / 音量 / 进度手势触发时显示应用风格 HUD，约 1 秒自动隐藏。
  - **按住不动 3x 加速**：影视全屏时按住屏幕约 0.4 秒进入 3x 倍速，松开立即恢复原播放倍速（不影响设置中的倍速选择）；仅倍速标签随之变化，不弹出任何提示、浮层或对话框。直播不支持长按加速。
  - 搜索弹窗适配软键盘：弹出输入法时搜索框与卡片自动上移收缩并保持可见，状态栏保持沉浸隐藏。
- 电视端：D-pad 遥控操作；返回键按「从哪来到哪去」逐级恢复上一处页面、标签或焦点；影视播放中按 MENU 短按选清晰度、长按选倍速；OK 播放/暂停；搜索播放返回后回到搜索结果。
- 关于与协议：设置 → 关于云视界内嵌可滚动阅读的《用户协议与免责声明》全文（电视遥控器上下键翻页，读到末尾后 DOWN 移到「知道了」）。
- 传输与加载优化：列表 / 分类 / 详情 / 搜索页内存 LRU+TTL 缓存、HTTP keep-alive 连接复用、jsDelivr / raw.githubusercontent 镜像自动回退、HLS 无分片预处理（chunkless preparation）、海报加载并发池与源健康度排序。
- 协议：使用前请阅读 [《用户协议与免责声明》](docs/用户协议与免责声明.md)（仅限个人非商业使用）。

## 当前版本

- `versionName`：1.0.17（`versionCode`：18）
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

1. 在 GitHub 上为发布仓库 `Lin-1307/LiveTV` 发布 Release，例如 tag 为 `v1.0.17`，并上传一个 `.apk` 资产（如 `yunshijie-v1.0.17.apk`）。
2. 在 App 中进入 **设置 → 软件更新 → 检查更新**（更新仓库固定为 `Lin-1307/LiveTV`，不提供自定义入口）。
3. App 会请求 `https://api.github.com/repos/Lin-1307/LiveTV/releases/latest`，比较版本号并下载最新的 `.apk`，下载完成后自动拉起系统安装器（首次需允许「安装未知应用」）。

## 影视源

- **内置采集源**：`app/src/main/assets/vod_sites.json` 保存经探测可用的公开 MacCMS JSON 采集源快照（当前 32 个）；`我的源` 中仍可粘贴地址手动导入或删除自添来源。
- **在线配置订阅**：`VodRepository.CONFIG_URLS` 汇总公开发布的 TVBox 配置地址（含 `tarynwyj/yingshicang-confi-self` 的 `multi-vod.json`、`leonxu-ai/tvbox-src` 的 `config.json` 等）。启动与刷新时自动抓取配置（jsDelivr 不通时回退 fastly / gcore / raw.githubusercontent 镜像），探测可用的 type-1 MacCMS 站点并加入采集源列表；站点名含成人 / 伦理 / 福利等明显不适宜内容的源会被自动跳过。

## 目录结构

```
app/src/main/java/com/livetv/app/   Java 源码
  MainActivity.java                 主界面与页面切换
  LiveTabView.java                  直播页签
  VodTabView.java                   影视页签（推荐 / 历史 / 分类 / 搜索）
  VodRepository.java                采集源目录、健康记录、观看历史、配置订阅导入
  VodApi.java / VodResolver.java    MacCMS 接口、分页缓存、播放地址解析
  PlayerController.java / PlayerPalette.java  直播播放控制器与播放器换肤配色
  AppTheme.java                     全局应用主题（按设置重写 UI 色板，深浅色全局生效）
  VodPlayerActivity.java            影视播放器（倍速 / 暂停预缓冲 / 手机横屏手势）
  PlayerActivity.java               直播播放器（信息显示 / 手机横屏亮度音量手势 / 换台按钮）
  PhoneGestureHelper.java           手机横屏亮度 / 音量 / 进度手势、影视长按 3x（静默）与 HUD
  SearchDialog.java                 搜索弹窗（软键盘与沉浸式适配）
  SettingsTabView.java              设置页
  PlaybackPrefs.java                播放偏好（倍速 / 缓冲 / 解码 / 画面比例 / 应用主题）
  PlayerFactory.java                ExoPlayer 创建与加载策略
  AppUpdater.java                   GitHub Releases 更新检查 / 下载 / 安装（仓库固定 Lin-1307/LiveTV）
  AppDialog.java                    统一弹窗组件（选项 / 输入 / 可滚动长文本）
  LegalDocs.java                    关于页内嵌的协议与免责声明全文（与 docs 同步生成）
app/src/main/assets/                频道、影视源与字体资源
app/src/main/res/                   图标、横幅、主题与 FileProvider 路径
docs/用户协议与免责声明.md          软件许可、个人非商业使用限制与免责声明
version.properties                  版本号记录
```

## 说明

- 直播源与影视源均来自公开网络接口，应用仅做聚合与播放，供个人学习交流使用，**不得用于任何商业或公开播放用途**；完整条款见 [docs/用户协议与免责声明.md](docs/用户协议与免责声明.md)。
- `app/src/main/assets/fonts/Inter.ttf` 遵循 SIL Open Font License（见 `OFL.txt`）。
