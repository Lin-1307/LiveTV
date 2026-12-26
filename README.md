# 云视界（LiveTV）

`com.livetv.app` —— 面向 **Android 电视盒子** 与 **手机** 的直播 / 影视点播应用。

- 直播：内置频道列表、多线路、清晰度选择、线路自动切换、自定义直播源；电视端直播播放器控制栏、选集面板与影视播放器保持一致，直播标签页 DOWN 键依次经过状态栏 → 筛选 → 首个节目。
- 影视：MacCMS 多源采集站聚合（内置 32 个经探测可用的公开采集源，并可从公开发布的影视配置订阅自动发现新源）、搜索（支持拼音首字母与「猜你想搜」，检索中显示旋转加载动画）、独立「历史」标签、继续观看、选集、备用线路自动切换、**播放倍速（0.5x–3.0x）** 与 **暂停后继续预缓冲**（退出播放自动停止加载）。从搜索结果进入详情后返回列表，会回到原搜索结果并保留关键词与已加载结果；手机竖屏详情页改为单列滚动，修复选集区裁切与大段留白。
- 应用主题：**2027新年（默认）** / 跟随系统 / 深色 / 浅色（设置 → 应用主题），首页、影视、直播、设置、搜索弹窗、所有对话框与播放器（控制栏、选集面板、手势 HUD）全局统一换肤。2027 新年主题采用酒红 + 鎏金配色，背景绘制海报风格的金色「2027」大字与毛笔书法「新年快乐」（不再使用方框徽章、生肖字或鞭炮），配飘雪 / 星点动画；**应用图标、Android TV 横幅与品牌 Logo 同步换为酒红 + 鎏金新年配色**。所有主题下播放器视频以外的留白区域固定为纯黑。
- 播放清晰度：直播与影视播放器底栏实时显示当前清晰度（如「清晰度 1080P」），点击可查看实际分辨率（如「1080P · 1920×1080」）并切换可选档位。
- 设置：画面比例 / 解码方式 / 缓冲策略 / 自动切换备用线路 / 应用主题，点击弹出选项对话框；全部设置项图标重新绘制且一一对应、互不重复。支持应用内检查更新（GitHub Releases，更新仓库固定为 `Lin-1307/LiveTV`）：检查到新版本时自动弹出更新内容对话框；下载使用前台服务 + 唤醒锁 / WLAN 锁，支持断点续传（临时 `.part` 文件），**支持息屏或退到后台继续下载**，前台完成自动拉起安装器，息屏 / 后台完成则通过通知栏提醒点按安装。
- 手机体验：
  - 响应式布局与横竖屏全屏切换；影视从竖屏切换到横屏全屏时不重建播放器，继续播放。
  - 横屏全屏手势：**左半屏上下滑 = 亮度**，**右半屏上下滑 = 音量**，**横向滑动 = 快进/快退预览**（仅影视，松手后跳转；直播不响应左右滑动）。亮度 / 音量 / 进度手势触发时显示应用风格 HUD，约 1 秒自动隐藏。
  - **按住不动 3x 加速**：影视全屏时按住屏幕约 0.4 秒进入 3x 倍速，松开立即恢复原播放倍速（不影响设置中的倍速选择）；仅倍速标签随之变化，不弹出任何提示、浮层或对话框。直播不支持长按加速。
  - 搜索弹窗适配软键盘：弹出输入法时搜索框与卡片自动上移收缩并保持可见，状态栏保持沉浸隐藏。
- 电视端：D-pad 遥控操作；图标、字体与按钮在原有布局基础上整体放大（非手机紧凑布局 ×1.2）；提示框与长文本对话框（协议、更新内容）字号不再叠加系统字体缩放、完整显示不溢出，可用遥控器上下键翻页；主界面与设置页按遥控器 **MENU 键**可快速唤起搜索；返回键按「从哪来到哪去」逐级恢复上一处页面、标签或焦点；影视播放中按 MENU 短按选清晰度、长按选倍速；OK 播放/暂停；搜索播放返回后回到搜索结果；影视列表按 DOWN 加载更多时焦点保持在卡片上，不再跳回顶栏；直播与影视播放器底栏（倍速 / 清晰度）按返回键或 ↑ 退出焦点回到画面，再次返回退出播放。
- 关于与协议：设置 → 关于云视界内嵌可滚动阅读的《用户协议与免责声明》全文（电视遥控器上下键翻页，读到末尾后 DOWN 移到「知道了」）。
- 传输与加载优化：列表 / 分类 / 详情 / 搜索页内存 LRU+TTL 缓存、HTTP keep-alive 连接复用、jsDelivr / raw.githubusercontent 镜像自动回退、HLS 无分片预处理（chunkless preparation）、海报加载并发池与源健康度排序。
- 协议：使用前请阅读 [《用户协议与免责声明》](docs/用户协议与免责声明.md)（仅限个人非商业使用）。

## 当前版本

- `versionName`：1.0.24（`versionCode`：25）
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

1. 在 GitHub 上为发布仓库 `Lin-1307/LiveTV` 发布 Release，例如 tag 为 `v1.0.24`，并上传一个 `.apk` 资产（如 `yunshijie-v1.0.24.apk`）。
2. 在 App 中进入 **设置 → 软件更新 → 检查更新**（更新仓库固定为 `Lin-1307/LiveTV`，不提供自定义入口）。
3. App 会请求 `https://api.github.com/repos/Lin-1307/LiveTV/releases/latest`，比较版本号；发现新版本时自动弹出「发现新版本」对话框并展示本次更新内容（自动去除 Markdown 符号，可滚动阅读）。
4. 点击「下载并安装」后开始下载（Android 13+ 会先申请通知权限）：下载过程由前台服务承载并持有唤醒锁与 WLAN 锁，**息屏或退到后台仍会继续**；亮屏且在前台时下载完成后自动拉起系统安装器（首次需允许「安装未知应用」），息屏或后台完成则保留完成通知，点按通知即可拉起安装器。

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
  SearchDialog.java                 搜索弹窗（检索旋转动画 / 软键盘与沉浸式适配 / 结果保留）
  SettingsTabView.java              设置页（更新内容对话框自动弹出、通知权限申请）
  PlaybackPrefs.java                播放偏好（倍速 / 缓冲 / 解码 / 画面比例 / 应用主题）
  PlayerFactory.java                ExoPlayer 创建与加载策略
  AppUpdater.java                   GitHub Releases 更新检查 / 下载 / 安装（仓库固定 Lin-1307/LiveTV）
  UpdateDownloadService.java        更新下载前台服务（进度通知、熄屏 / 后台续传、完成通知）
  SnowfallView.java                 2027 新年主题背景装饰（海报字 2027 / 毛笔「新年快乐」、飘雪与星点）
  AppDialog.java                    统一弹窗组件（选项 / 输入 / 可滚动长文本）
  LegalDocs.java                    关于页内嵌的协议与免责声明全文（与 docs 同步生成）
app/src/main/assets/                频道、影视源与字体资源
app/src/main/res/                   图标、横幅、主题与 FileProvider 路径
docs/用户协议与免责声明.md          软件许可、个人非商业使用限制与免责声明
version.properties                  版本号记录
```

## 说明

- 直播源与影视源均来自公开网络接口，应用仅做聚合与播放，供个人学习交流使用，**不得用于任何商业或公开播放用途**；完整条款见 [docs/用户协议与免责声明.md](docs/用户协议与免责声明.md)。
- `app/src/main/assets/fonts/Inter.ttf` 遵循 SIL Open Font License（见 `OFL.txt`）；`app/src/main/assets/fonts/NewYearBrush.ttf` 为马善政毛笔楷书（Ma Shan Zheng）子集，遵循 SIL Open Font License（见 `fonts/NewYearBrush-OFL.txt`）。
