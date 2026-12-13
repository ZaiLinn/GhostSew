# NexAlloy 省电清单

本次按源码检查持续解码、屏幕常亮、周期回调、网络、绘制和启动开销。优先级依据任务频率、持续时间和可避免程度估算。实际耗电取决于宿主版本、设备和已启用的补丁。扩展库中存在的功能未必已接入当前宿主。没有修改用户设置或关闭已有功能。

## 优先调整的设置

| 使用场景 | 省电选择 | 代价 |
|---|---|---|
| YouTube Music 长时间听歌 | 使用纯音频，关闭 Spotify Canvas、Apple Music 动态封面、Yandex 视频封面和歌词常亮 | 无循环视频封面，屏幕按系统设置熄灭 |
| 歌词页 | 优先关闭动态背景动画，再按需关闭整个动态背景、逐词同步、实时歌词、自动翻译 | 减少视觉效果，关闭逐词同步后按行显示 |
| YouTube 长视频 | 关闭增强环境光和普通环境光。保留增强效果时，电池节省选择 Maximum | 环境光消失或更新变慢。Maximum 只在支持混合的渲染路径生效 |
| YouTube、Twitch、Quora 刷信息流 | 关闭信息流自动播放，Twitch 启用 Disable autoplay，Quora 启用禁止视频自动播放 | 视频需要手动播放 |
| YouTube 和 Music 界面 | 不强制高刷新率，关闭玻璃导航、小窗模糊、非必要视频特效和弹幕，或限制弹幕帧率 | 滚动和动画效果变化 |
| 后台播放 | 不需要时关闭交叉淡化、投屏、共同听歌、播放记录上报和外部歌词源 | 失去对应的连续播放、同步或歌词能力 |
| Reddit、Wikipedia、Quora | 关闭自动滚动和阅读常亮，按需关闭额外内容查询 | 需要手动滚动或点亮屏幕 |
| Instagram、Threads、Pinterest、X、Facebook | 不强制最高质量，原图和视频只在手动下载时取用 | 预览画质可能降低 |
| 所有宿主 | 在模块里仅启用实际使用的补丁，日常使用 Release 版并关闭调试日志 | 关闭的功能不可用，诊断信息减少 |

## 本次已改动

| 位置 | 触发条件与处理 | 验证重点 |
|---|---|---|
| [MinimalMiniplayerPatch.java](../morphe-patches/extensions/youtube/src/main/java/app/morphe/extension/youtube/patches/MinimalMiniplayerPatch.java) | YouTube 小窗停止、替换或脱离窗口时撤销旧回调。隐藏时等待再次绘制，避免重复的 500 ms 轮询 | 连续最小化、展开、熄屏、切换视频，标题和裁剪应恢复 |
| [AnimatedArtworkView.java](../morphe-patches/extensions/music/src/main/java/app/morphe/extension/music/patches/animatedartwork/AnimatedArtworkView.java) | 动态封面根据父视图和窗口的可见性暂停视频解码，音乐本身继续播放 | 返回播放器后恢复封面，切歌后显示新封面 |
| [DynamicBackgroundView.java](../morphe-patches/extensions/music/src/main/java/app/morphe/extension/music/patches/lyrics/ui/DynamicBackgroundView.java) | 不可见时推迟取图，暂停时释放音频可视化器，去除 250 ms 恢复轮询。已有过渡允许完成 | 暂停、恢复、切换背景和无录音权限场景 |
| [LyricsFullscreenController.java](../morphe-patches/extensions/music/src/main/java/app/morphe/extension/music/patches/lyrics/ui/LyricsFullscreenController.java) | 删除 200 ms 封面旋转查询。旋转随播放状态和可见性启停，缩放只在不可见时暂停，保留暂停时的可见效果 | 横屏、分屏、暂停恢复和返回普通歌词页 |
| [LyricsPanelView.java](../morphe-patches/extensions/music/src/main/java/app/morphe/extension/music/patches/lyrics/ui/LyricsPanelView.java) | 只在播放状态切换时通知背景和封面，保留歌词页原有刷新率、手动校准和面板检测 | 暂停拖动进度、调整歌词、切回评论面板 |
| [PlayerLiveLyricsView.java](../morphe-patches/extensions/music/src/main/java/app/morphe/extension/music/patches/lyrics/ui/PlayerLiveLyricsView.java) | 父视图隐藏时停止逐帧回调，显示时恢复 | 展开、收起播放器，歌词跟随当前播放位置 |
| [WordHighlightPreviewView.java](../morphe-patches/extensions/music/src/main/java/app/morphe/extension/music/patches/lyrics/ui/WordHighlightPreviewView.java) | 设置预览随窗口隐藏停止刷新 | 退出设置、锁屏后再返回 |
| [CrossfadePatch.java](../morphe-patches/extensions/music/src/main/java/app/morphe/extension/music/patches/CrossfadePatch.java) | 无播放器时停止监测，离淡化点较远时最长 5 秒检查一次，临近时恢复 100 ms。无法淡化的短曲和已结束曲目降低频率。暂停和拖动后清除旧进度，防止误切歌 | 1–4 倍速、拖至尾部、锁屏切歌、暂停及恢复，避免连跳两首 |
| [AmbientLightController.java](../morphe-patches/extensions/youtube/src/main/java/app/morphe/extension/youtube/ambientlight/AmbientLightController.java) | 合并环境光重试，停止效果时同时取消旧的画面采集回调。保留采样画质和正常采样间隔 | 快速全屏、退出和重新打开 |
| [HideAdsPatch.java](../morphe-patches/extensions/music/src/main/java/app/morphe/extension/music/patches/HideAdsPatch.java) | 同一浮层仅安装一次布局监听，弱引用避免额外持有视图 | 多次打开与关闭浮层 |
| [GhostPlayPatch.java](../morphe-patches/extensions/youtube/src/main/java/app/morphe/extension/youtube/patches/ghostplay/GhostPlayPatch.java) | 保留即时按钮刷新，合并重复安排的两次延迟刷新 | 连续切换视频与隐身模式 |

[CrossfadeMonitorTest.kt](../app/src/test/java/app/morphe/extension/music/patches/CrossfadeMonitorTest.kt) 模拟距离触发点 180 秒、1 倍速、无拖动的场景。按调度公式计算，旧版采样 189 次，新版 50 次。只统计该监测器，不代表整机功耗变化。播放事件、系统调度、缓冲和手动拖动会改变实际次数。

## 对照审核

本次核对了 2026 年 12 月 12 日提交的 `f8a48ef0` 与前一版 `c5c3e71e`，并检查了本轮省电改动。下列数字来自本机对照与模拟，不是 Android 真机测量。

- **音乐切歌**。旧逻辑会把暂停后向前拖动当作播放进度。以 180 秒歌曲、3 秒淡化为例，模拟拖到剩余 1–3.3 秒、延迟 0–20 个采样点才收到新位置的 504 组情况。新逻辑不会仅凭单次跳转触发切歌。若宿主漏发播放事件，需观察到连续两次前进才能确认播放。
- **Threads**。使用项目词典对比单独开启简体、繁体以及同时开启的判定。所有 Unicode 标量值和 50,000 组混合文本结果一致。另用模拟宿主数据比较 36,000 组首页和回复变化，包括双栏切换、追加、重排和删除，结果一致。真实宿主原地修改同一对象的情况仍需设备复核。
- **YouTube**。21.45.82 两套播放器底栏布局均有目标容器和全屏按钮占位符。模拟小窗反复切换 1,000 次，绘制监听跨窗口挂载 1,000 次，未观察到定时器或监听器累积。[滑块测试](../app/src/test/java/io/github/nexalloy/morphe/youtube/interaction/seekbar/SeekbarDrawScopeTest.kt) 检查嵌套绘制和默认圆形回退。
- **歌词封面**。模拟 4,000 组播放和可见性状态，确认不重复启动视频和动画。真实 TextureView、锁屏、旋转和画中画行为需真机验证。

## 仍可优化的代码位置

下表是后续排查清单。部分路径已有缓存、超时或生命周期保护，应先测量是否仍有重复工作。涉及音频、投屏和网络会话的改动需保留正常后台播放与恢复能力。

| 优先级 | 位置 | 进一步减少开销的方法 |
|---|---|---|
| 高 | [AmbientLightController.java](../morphe-patches/extensions/youtube/src/main/java/app/morphe/extension/youtube/ambientlight/AmbientLightController.java) | 统计 PixelCopy、场景切换捕获和混光次数，静态画面或遮挡时进一步降频。检查静态画面降频是否生效 |
| 高 | [AnimatedArtworkPatch.java](../morphe-patches/extensions/music/src/main/java/app/morphe/extension/music/patches/animatedartwork/AnimatedArtworkPatch.java)、[LyricsPrefetcher.java](../morphe-patches/extensions/music/src/main/java/app/morphe/extension/music/patches/lyrics/LyricsPrefetcher.java) | 切歌取消过期请求，相同封面与歌词共享进行中的请求，按网络和省电状态控制下一首预取 |
| 高 | [LyricsManager.java](../morphe-patches/extensions/music/src/main/java/app/morphe/extension/music/patches/lyrics/LyricsManager.java)、[LyricsTranslator.java](../morphe-patches/extensions/music/src/main/java/app/morphe/extension/music/patches/lyrics/derive/LyricsTranslator.java) | 合并同一首歌重复查找，限制失败源重试，翻译和罗马音按需启动。缓存键须区分歌词版本和语言 |
| 高 | [CrossfadePatch.java](../morphe-patches/extensions/music/src/main/java/app/morphe/extension/music/patches/CrossfadePatch.java) | 评估用队列或播放器事件替代投屏、缓冲、循环和静止时的兜底轮询。限制每次布局遍历随机播放按钮的范围 |
| 高 | [CastAdFreeService.java](../morphe-patches/extensions/youtube/src/main/java/app/morphe/extension/youtube/cast/CastAdFreeService.java)、[SonosCastManager.java](../morphe-patches/extensions/music/src/main/java/app/morphe/extension/music/patches/sonos/SonosCastManager.java) | 仅在实际接入且正在投屏时持有 CPU 或 Wi-Fi 锁，核对异常退出、断网与重连时的释放和轮询频率 |
| 高 | [WebsiteSession.java](../morphe-patches/extensions/shared-youtube/library/src/main/java/app/morphe/extension/shared/spoof/WebsiteSession.java) | 测量空闲 WebView 的保留成本，在没有待处理请求时取消无用检查，避免反复创建会话 |
| 高 | [CallRecordRecorder.kt](../app/src/main/java/io/github/nexalloy/revanced/instagram/CallRecordRecorder.kt)、[CallRecordUi.kt](../app/src/main/java/io/github/nexalloy/revanced/instagram/CallRecordUi.kt) | 只在通话录制时混音和查找音轨，界面隐藏停止更新计时。不可随意降低音频采样节奏 |
| 中 | [PlayerOverlayButton.java](../morphe-patches/extensions/youtube/src/main/java/app/morphe/extension/youtube/videoplayer/PlayerOverlayButton.java)、[NavigationBarPatch.java](../morphe-patches/extensions/youtube/src/main/java/app/morphe/extension/youtube/patches/NavigationBarPatch.java)、[AttachedPreDraw.java](../morphe-patches/extensions/youtube/src/main/java/app/morphe/extension/youtube/patches/AttachedPreDraw.java) | 对尺寸、设置、背景和可见性做变更检测，避免每帧重复查找、修改布局及重复注册 |
| 中 | [ShortsFilter.java](../morphe-patches/extensions/youtube/src/main/java/app/morphe/extension/youtube/patches/components/ShortsFilter.java)、[CommentsFilter.java](../morphe-patches/extensions/youtube/src/main/java/app/morphe/extension/youtube/patches/components/CommentsFilter.java)、[HideAdsPatch.java](../morphe-patches/extensions/music/src/main/java/app/morphe/extension/music/patches/HideAdsPatch.java) | 统计布局回调内的视图树遍历，优先限定到发生变化的节点，复用视图时清除旧监听 |
| 中 | [YouTubeGlassNavigationBar.java](../morphe-patches/extensions/youtube/src/main/java/app/morphe/extension/youtube/patches/YouTubeGlassNavigationBar.java)、[MusicGlassMiniplayer.java](../morphe-patches/extensions/music/src/main/java/app/morphe/extension/music/patches/MusicGlassMiniplayer.java)、[MusicGlassNavigationBar.java](../morphe-patches/extensions/music/src/main/java/app/morphe/extension/music/patches/MusicGlassNavigationBar.java) | 内容或位置未变时复用模糊结果，遮挡、隐藏或暂停后停止动画 |
| 中 | [LyricsScrollEngine.java](../morphe-patches/extensions/music/src/main/java/app/morphe/extension/music/patches/lyrics/ui/LyricsScrollEngine.java)、[LyricsLineView.java](../morphe-patches/extensions/music/src/main/java/app/morphe/extension/music/patches/lyrics/ui/LyricsLineView.java)、[GapLineView.java](../morphe-patches/extensions/music/src/main/java/app/morphe/extension/music/patches/lyrics/ui/GapLineView.java) | 仅更新可见歌词行。无逐词时间戳时按行边界安排刷新，保留滑动、手动校准与空拍动画 |
| 中 | [FeedAutoScrollPatch.java](../morphe-patches/extensions/reddit/src/main/java/app/morphe/extension/reddit/patches/FeedAutoScrollPatch.java)、[CollapseAllCommentsPatch.java](../morphe-patches/extensions/reddit/src/main/java/app/morphe/extension/reddit/patches/CollapseAllCommentsPatch.java) | Reddit 滚动到边界持续无位移时退避，加载完成后恢复。限制展开与折叠的逐帧重试 |
| 中 | [FeedEngagementCountsPatch.java](../morphe-patches/extensions/youtube/src/main/java/app/morphe/extension/youtube/patches/FeedEngagementCountsPatch.java)、[FeedVideoCardsPatch.java](../morphe-patches/extensions/youtube/src/main/java/app/morphe/extension/youtube/patches/utils/FeedVideoCardsPatch.java) | 卡片离屏时取消请求和重试，按视频合并同一批查询，复用计数和缩略图 |
| 中 | [NiconicoCommentsController.java](../morphe-patches/extensions/youtube/src/main/java/app/morphe/extension/youtube/niconicocomments/NiconicoCommentsController.java)、[ReturnYouTubeDislike.java](../morphe-patches/extensions/shared-youtube/library/src/main/java/app/morphe/extension/shared/returnyoutubedislike/ReturnYouTubeDislike.java)、[SkipSegments.java](../morphe-patches/extensions/music/src/main/java/app/morphe/extension/music/patches/lyrics/SkipSegments.java) | 去重同一视频的外部请求，离开视频后取消无效任务，按显示需求更新弹幕 |
| 中 | [PlayerVolumePatch.java](../morphe-patches/extensions/youtube/src/main/java/app/morphe/extension/youtube/patches/PlayerVolumePatch.java)、[GhostPlayPatch.java](../morphe-patches/extensions/youtube/src/main/java/app/morphe/extension/youtube/patches/ghostplay/GhostPlayPatch.java)、[TrackerRuntime.java](../morphe-patches/extensions/youtube/src/main/java/app/morphe/extension/youtube/series/TrackerRuntime.java) | 无音轨时减少音量强制检查，仅在历史或进度变化时合并写盘。保留暂停、退出时的最后一次保存 |
| 中 | [JamClock.java](../morphe-patches/extensions/music/src/main/java/app/morphe/extension/music/patches/jam/JamClock.java)、[ScrobbleManager.java](../morphe-patches/extensions/music/src/main/java/app/morphe/extension/music/patches/scrobbling/ScrobbleManager.java) | 会话结束取消同步与待发任务，暂停时避免重复上报，断网后限制重试 |
| 中 | [ModelFilter.java](../app/src/main/java/io/github/nexalloy/revanced/meta/filter/ModelFilter.java)、[ScriptFilter.java](../app/src/main/java/io/github/nexalloy/revanced/meta/filter/ScriptFilter.java)、[XTimelineFilter.kt](../app/src/main/java/io/github/nexalloy/revanced/twitter/timeline/XTimelineFilter.kt)、[FacebookAdFilter.kt](../app/src/main/java/io/github/nexalloy/revanced/facebook/ad/FacebookAdFilter.kt) | 测量长列表滚动时重复反射、文字扫描和集合复制，复用不变前缀，避免缓存持有过多宿主对象 |
| 中 | [SeenReelsStore.kt](../app/src/main/java/io/github/nexalloy/revanced/instagram/SeenReelsStore.kt)、[ThreadsSanitizeLinksPatch.kt](../app/src/main/java/io/github/nexalloy/revanced/threads/ThreadsSanitizeLinksPatch.kt)、[TumblrHook.kt](../app/src/main/java/io/github/nexalloy/revanced/tumblr/TumblrHook.kt) | 合并重复保存，限制全局回调作用范围，避免对无关视图和链接反复分类 |
| 中 | [VideoQualityBestVideoPatch.kt](../app/src/main/java/io/github/nexalloy/revanced/pinterest/VideoQualityBestVideoPatch.kt)、[ThreadsMaxImageQualityPatch.kt](../app/src/main/java/io/github/nexalloy/revanced/threads/ThreadsMaxImageQualityPatch.kt)、[StoryUploadQualityPatch.kt](../app/src/main/java/io/github/nexalloy/revanced/instagram/StoryUploadQualityPatch.kt) | 对预览、下载和上传分开控制质量，避免同一内容重复解码或转码 |
| 低 | [PatchExecutor.kt](../app/src/main/java/io/github/nexalloy/PatchExecutor.kt)、[AppPatchInfo.kt](../app/src/main/java/io/github/nexalloy/AppPatchInfo.kt) | 统计冷启动扫描和热启动命中率，无启用补丁时跳过初始化，保留版本变更后的缓存失效 |
| 低 | [Helper.kt](../app/src/main/java/io/github/nexalloy/Helper.kt)、[YouTubeViewIdHook.kt](../app/src/main/java/io/github/nexalloy/morphe/youtube/shared/YouTubeViewIdHook.kt)、[YouTubeLayoutHook.kt](../app/src/main/java/io/github/nexalloy/morphe/youtube/shared/YouTubeLayoutHook.kt) | 只注册正在使用的高频 Hook，在入口按 ID 快速返回。动态开关必须能恢复注册 |
| 低 | [SwitchableHookGroup.kt](../app/src/main/java/io/github/nexalloy/SwitchableHookGroup.kt)、[CustomSeekbarThumbPatch.kt](../app/src/main/java/io/github/nexalloy/morphe/youtube/interaction/seekbar/CustomSeekbarThumbPatch.kt) | 检查功能关闭时是否仍拦截绘图和构造方法，验证反复开关后没有重复监听 |

## 真机复核

1. 在同一设备、宿主版本、网络、亮度、刷新率与音量下，对照原版和改动版。用同一播放列表、缓存状态与相同的操作顺序，避免一组在下载、另一组命中缓存。
2. 分别记录前台播放、暂停停留、熄屏听歌、动态封面切后台、滚动信息流和投屏。每组固定时长，交替测试至少三次，记录温度和耗电中位数。
3. 对比宿主进程的 CPU 时间、绘制帧数、音视频解码活动、网络传输、唤醒锁时长和设备放电量。模块运行于宿主进程，单看 NexAlloy 设置应用会漏掉主要开销。
4. 核对切回前台后的字幕、封面和歌词是否恢复，锁屏是否正常切歌，录音是否连续，投屏是否断流。若功耗变化小于重复测试的波动，保留原有体验。
