# 反射审计逐条审核报告

对象：`ReflectionNameAuditTest` / `ReflectionCalls` / `AuditParameters` / `AuditLists`（测试侧静态反射审计器）。
基线：上一轮提交 `eb5f1929` 的审计报告（170 次引用 / 126 个源码站点，全部为 `unknown-owner` 或 `dynamic-name`）。
当前：`app/build/reports/reflection/audit.txt`（`./gradlew :app:testDebugUnitTest --tests "*ReflectionNameAuditTest" -Pnexalloy.reflectionAuditApps=all`）。

## 结论

| 指标 | 上一轮 `eb5f1929` | 当前 |
| --- | --- | --- |
| 待审引用（`unknown-owner` + `dynamic-name`） | 170 次 | 122 次（48 次已完全解析） |
| 待审站点 | 126 个 | 88 个（另有 1 个新可见的 `partial` 站点，共 89 个） |
| 本轮完全解析 | — | 38 个站点 / 48 次引用 |
| 机器分类（`runtime-class` 31 + `unresolved-parameter` 26） | — | 57 个站点 |
| 仍需人工判断（`unknown-owner` 29 + `dynamic-name` 2） | 126 个 | 31 个站点 |

没有把数字强行清零：剩下 31 个站点全部按类别给出理由，其中 3 个已用宿主 DEX 做了离线存在性确认。

## 一、本轮审计器能力扩展

| 能力 | 实现 | 单测 |
| --- | --- | --- |
| 内联 / 绑定列表遍历、`dexMethodList` 循环、lambda 具名参数 | `AuditLists`（平衡括号解析，`trailingIterable` 修复） | `traversesBoundListsAndInlineLists` |
| `sequenceOf` / `setOf` / `arrayOf` 列表与 `mapNotNull` 等遍历 | `AuditLists.listCall`、`ReflectionCalls.listCall` | `traversesSequencesArraysAndVersionCandidates` |
| 构造器选择谓词（`!isSynthetic` / `parameterCount` / `parameterTypes[i]`） | `AuditConstructor` 回调 | `selectsConstructorsBySupportedPredicatesOnly` |
| 类型描述符常量转 JVM 名 | `descriptorChain` | `convertsTypeDescriptorsToClassNames` |
| `::x.dexMethod.let { ref -> }`、`parameterTypes.first()/last()/single()`、`className`/`declaredClassName` 投影 | `ReflectionCalls` | `followsDexReferencesAndDexMethodLists` |
| 参数多跳传播（最多 4 轮不动点）、返回类型声明、多候选逐个验证 | `AuditParameters` | `carriesAClassThroughSeveralHops`、`neverGuessesFromConflictingOrUnknownArguments` |
| 指纹被 `@TargetApp` / `@SkipTest` 门控时给出 `app-excluded` / `skip-test` 而非 unknown | `ReflectionNameAuditTest` sentinel | `reportsGatedFingerprintsAndUnresolvedShapes` |
| `javaClass` 别名（`val type = x.javaClass`）保持 runtime-class | `Binding.source` + `reason()` | `aliasesOfRuntimeClassesStayRuntimeClasses` |
| 包内所有 `.kt` 都作为 facade 参与 direct finder 解析 | `facadeGetters`（`runCatching` 兜底） | 全部 |

## 二、已完全解析的 38 个站点

这些站点已离开待审列表，状态由审计器对照宿主 DEX / Android SDK 得出。

| 文件:行 | 站点 | 宿主版本 | 上一轮 | 当前 | 验证依据 |
| --- | --- | --- | --- | --- | --- |
| `morphe/music/interaction/loop/LoopVideoPatch.kt:43` | `loadClass(?)` | music | dynamic-name | **class** | 类名已在宿主 DEX 中确认存在（`loadClass`/`forName` 目标）。 |
| `morphe/music/interaction/loop/LoopVideoPatch.kt:47` | `timeBarClass.superclass.getMethod(onTouchEvent)` | music | unknown-owner | **member** | 成员已在宿主 DEX 中确认存在，描述符已解析。 |
| `morphe/music/layout/miniplayer/EnableSwipeToDismissMiniplayerPatch.kt:146` | `loadClass(?)` | music | dynamic-name | **class** | 类名已在宿主 DEX 中确认存在（`loadClass`/`forName` 目标）。 |
| `morphe/music/layout/miniplayer/MiniplayerNextPreviousButtonsPatch.kt:70` | `buttonClass.getConstructor(<init>)` | music | unknown-owner | **member** | 成员已在宿主 DEX 中确认存在，描述符已解析。 |
| `morphe/music/misc/spoof/SpoofVideoStreamsPatch.kt:340` | `playerProtoClass.getDeclaredConstructor(<init>)` | music | unknown-owner | **member** | 成员已在宿主 DEX 中确认存在，描述符已解析。 |
| `morphe/reddit/interaction/media/KeepMediaViewerInSubredditPatch.kt:34` | `loadClass(?)` | reddit | dynamic-name | **class** | 类名已在宿主 DEX 中确认存在（`loadClass`/`forName` 目标）。 |
| `morphe/reddit/interaction/media/KeepMediaViewerInSubredditPatch.kt:35` | `continuation.getDeclaredField(L$1)` | reddit | unknown-owner | **member** | 成员已在宿主 DEX 中确认存在，描述符已解析。 |
| `morphe/reddit/interaction/redgifs/RedgifsAudioPatch.kt:32` | `getVideoPreview.returnType.getMethod(?)` | reddit | dynamic-name | **member** | 成员已在宿主 DEX 中确认存在，描述符已解析。 |
| `morphe/shared/misc/litho/filter/LithoFilterPatch.kt:231` | `listField.type.getMethod(contains)` | music, reddit | unknown-owner | **app-excluded/member** | 该指纹被 `@TargetApp` 门控，本宿主不适用（不是缺陷）。 |
| `morphe/youtube/layout/buttons/navigation/NavigationBarPatch.kt:240` | `it.getMethod(isHardwareAccelerated)` | youtube | unknown-owner | **external** | 目标是 Android SDK / 外部库类，成员按平台 API 校验通过。 |
| `morphe/youtube/layout/buttons/navigation/NavigationBarPatch.kt:282` | `paddingField.declaringClass.getMethod(setPadding)` | youtube | unknown-owner | **inherited-sdk** | 成员继承自 Android SDK，按平台 API 校验通过。 |
| `morphe/youtube/layout/captions/core/CaptionTrackCapturePatch.kt:165` | `requestClass.getConstructor(<init>)` | youtube | unknown-owner | **member** | 成员已在宿主 DEX 中确认存在，描述符已解析。 |
| `morphe/youtube/misc/litho/rendernext/RenderNextSupportPatch.kt:184` | `loadClass(?)` | youtube | dynamic-name | **class** | 类名已在宿主 DEX 中确认存在（`loadClass`/`forName` 目标）。 |
| `revanced/facebook/ad/ExtraAdPatches.kt:212` | `loadClass(?)` | facebook, facebook | dynamic-name | **class** | 类名已在宿主 DEX 中确认存在（`loadClass`/`forName` 目标）。 |
| `revanced/facebook/ad/ExtraAdPatches.kt:55` | `loadClass(?)` | facebook, facebook | dynamic-name | **class** | 类名已在宿主 DEX 中确认存在（`loadClass`/`forName` 目标）。 |
| `revanced/facebook/ad/ExtraAdPatches.kt:63` | `loadClass(?)` | facebook, facebook | dynamic-name | **class** | 类名已在宿主 DEX 中确认存在（`loadClass`/`forName` 目标）。 |
| `revanced/facebook/download/FacebookPostPhotoMenu.kt:71` | `story.getMethod(A03)` | facebook, facebook | unknown-owner | **member** | 成员已在宿主 DEX 中确认存在，描述符已解析。 |
| `revanced/facebook/download/FacebookPostPhotoMenu.kt:72` | `story.getMethod(A0n)` | facebook, facebook | unknown-owner | **member** | 成员已在宿主 DEX 中确认存在，描述符已解析。 |
| `revanced/instagram/AdsProfileSuggestionsPatch.kt:107` | `loadClass(?)` | instagram, instagram | dynamic-name | **class** | 类名已在宿主 DEX 中确认存在（`loadClass`/`forName` 目标）。 |
| `revanced/instagram/CallRecordPatch.kt:120` | `bridge.getDeclaredMethod(?)` | instagram, instagram | dynamic-name | **external** | 目标是 Android SDK / 外部库类，成员按平台 API 校验通过。 |
| `revanced/instagram/ProfilePictureSavePatch.kt:130` | `getDeclaredConstructor(<init>)` | instagram, instagram | unknown-owner | **member** | 成员已在宿主 DEX 中确认存在，描述符已解析。 |
| `revanced/instagram/SeenReelsStore.kt:94` | `media.getDeclaredMethod(?)` | instagram, instagram | dynamic-name | **member/optional** | 成员已在宿主 DEX 中确认存在，描述符已解析。 |
| `revanced/pixiv/PixivPremiumPatch.kt:94` | `cls.getDeclaredMethod(?)` | pixiv | dynamic-name | **member** | 成员已在宿主 DEX 中确认存在，描述符已解析。 |
| `revanced/quora/QuoraMiscAnalyticsPatch.kt:71` | `loadClass(?)` | quora | dynamic-name | **class** | 类名已在宿主 DEX 中确认存在（`loadClass`/`forName` 目标）。 |
| `revanced/quora/QuoraMiscAnalyticsPatch.kt:73` | `loadClass(?)` | quora | dynamic-name | **class** | 类名已在宿主 DEX 中确认存在（`loadClass`/`forName` 目标）。 |
| `revanced/scpreader/HideAdsPatch.kt:25` | `prefs.getDeclaredField(removedAds)` | scpreader | unknown-owner | **member** | 成员已在宿主 DEX 中确认存在，描述符已解析。 |
| `revanced/threads/ThreadsSaveMediaPatch.kt:206` | `ThreadsReflect.clazz(loader, "X.04K").getDeclaredField(A02)` | threads | unknown-owner | **class/member** | 类名已在宿主 DEX 中确认存在（`loadClass`/`forName` 目标）。 |
| `revanced/threads/ThreadsSaveMediaPatch.kt:213` | `ThreadsReflect.clazz(loader, "X.BZK").getDeclaredField(A00)` | threads | unknown-owner | **class/member** | 类名已在宿主 DEX 中确认存在（`loadClass`/`forName` 目标）。 |
| `revanced/twitch/TwitchAnalyticsPatch.kt:90` | `loadClass(?)` | twitch | dynamic-name | **class/member** | 类名已在宿主 DEX 中确认存在（`loadClass`/`forName` 目标）。 |
| `revanced/twitch/TwitchAnalyticsPatch.kt:90` | `classLoader.loadClass(it).getDeclaredMethod(onCreate)` | twitch | unknown-owner | **class/member** | 类名已在宿主 DEX 中确认存在（`loadClass`/`forName` 目标）。 |
| `revanced/twitch/TwitchHideClipsPatch.kt:20` | `loadClass(?)` | twitch | dynamic-name | **class/member** | 类名已在宿主 DEX 中确认存在（`loadClass`/`forName` 目标）。 |
| `revanced/twitch/TwitchHideClipsPatch.kt:20` | `classLoader.loadClass(it).getDeclaredMethod(b)` | twitch | unknown-owner | **class/member** | 类名已在宿主 DEX 中确认存在（`loadClass`/`forName` 目标）。 |
| `revanced/twitch/TwitchHideClipsPatch.kt:25` | `homePager.parameterTypes[0].getMethod(requireArguments)` | twitch | unknown-owner | **member** | 成员已在宿主 DEX 中确认存在，描述符已解析。 |
| `revanced/twitch/TwitchHideClipsPatch.kt:31` | `loadClass(?)` | twitch | dynamic-name | **class** | 类名已在宿主 DEX 中确认存在（`loadClass`/`forName` 目标）。 |
| `revanced/twitch/TwitchHomeThemePatch.kt:37` | `loadClass(?)` | twitch | dynamic-name | **class/member** | 类名已在宿主 DEX 中确认存在（`loadClass`/`forName` 目标）。 |
| `revanced/twitch/TwitchHomeThemePatch.kt:37` | `classLoader.loadClass(owner).getDeclaredMethod(shouldForceDarkMode)` | twitch | unknown-owner | **class/member** | 类名已在宿主 DEX 中确认存在（`loadClass`/`forName` 目标）。 |
| `revanced/twitch/TwitchHomeThemePatch.kt:56` | `it.getDeclaredMethod(onResume)` | twitch | unknown-owner | **member** | 成员已在宿主 DEX 中确认存在，描述符已解析。 |
| `revanced/twitch/TwitchHook.kt:99` | `browse.declaringClass.getDeclaredField(a)` | twitch | unknown-owner | **member** | 成员已在宿主 DEX 中确认存在，描述符已解析。 |

## 三、仍需人工判断的 31 个站点（按类别）

| 类别 | 站点数 |
| --- | --- |
| C 通用反射辅助 / 参数传入 | 26 |
| D 运行时对象类型 | 34 |
| E 动态配置 / 缓存数据 | 2 |
| F 静态可验证但审计器不支持 | 26 |

### C 通用反射辅助 / 参数传入

| 文件:行 | 站点 | 宿主版本 | 当前状态 | 理由 |
| --- | --- | --- | --- | --- |
| `morphe/music/misc/album/PlayAlbumSongsPatch.kt:104` | `PlayAlbumSongsPatch::class.java.getDeclaredMethod(?)` | music | unresolved-parameter | 接收者或名称来自函数 / 构造器参数，调用点没有可静态解析的实参。 |
| `morphe/reddit/layout/volumekeys/VolumeKeyNavigationPatch.kt:137` | `clazz.getDeclaredMethod(subList)` | reddit | unresolved-parameter | 接收者或名称来自函数 / 构造器参数，调用点没有可静态解析的实参。 |
| `revanced/facebook/ad/FacebookAdFilter.kt:14` | `edgeType.getMethod(getCachedVirtualModel)` | facebook, facebook | unresolved-parameter | 接收者或名称来自函数 / 构造器参数，调用点没有可静态解析的实参。 |
| `revanced/facebook/download/FacebookVersions.kt:42` | `manager.getMethod(?)` | facebook, facebook | unresolved-parameter | 接收者或名称来自函数 / 构造器参数，调用点没有可静态解析的实参。 |
| `revanced/imdb/shared/ImdbMethodLookup.kt:21` | `loadClass(?)` | imdb | unresolved-parameter | 接收者或名称来自函数 / 构造器参数，调用点没有可静态解析的实参。 |
| `revanced/instagram/AdsExploreGridPatch.kt:136` | `page.getDeclaredField(A06)` | instagram, instagram | unresolved-parameter | 接收者或名称来自函数 / 构造器参数，调用点没有可静态解析的实参。 |
| `revanced/instagram/AdsExploreGridPatch.kt:137` | `page.getDeclaredField(A09)` | instagram, instagram | unresolved-parameter | 接收者或名称来自函数 / 构造器参数，调用点没有可静态解析的实参。 |
| `revanced/instagram/AdsExploreGridPatch.kt:138` | `page.getDeclaredField(A0A)` | instagram, instagram | unresolved-parameter | 接收者或名称来自函数 / 构造器参数，调用点没有可静态解析的实参。 |
| `revanced/instagram/CallRecordPatch.kt:127` | `audioApiClass.getMethod(addSink)` | instagram, instagram | unresolved-parameter | 接收者或名称来自函数 / 构造器参数，调用点没有可静态解析的实参。 |
| `revanced/instagram/CallRecordPatch.kt:128` | `audioApiClass.getMethod(removeSink)` | instagram, instagram | unresolved-parameter | 接收者或名称来自函数 / 构造器参数，调用点没有可静态解析的实参。 |
| `revanced/instagram/CallRecordRecorder.kt:315` | `at.getDeclaredMethod(?)` | instagram, instagram | unresolved-parameter | 接收者或名称来自函数 / 构造器参数，调用点没有可静态解析的实参。 |
| `revanced/instagram/InstagramVersions.kt:21` | `this.getDeclaredMethod(?)` | instagram, instagram | unresolved-parameter | 接收者或名称来自函数 / 构造器参数，调用点没有可静态解析的实参。 |
| `revanced/instagram/ProfilePictureSavePatch.kt:144` | `infoClass.getDeclaredMethod(getUrl)` | instagram, instagram | unresolved-parameter | 接收者或名称来自函数 / 构造器参数，调用点没有可静态解析的实参。 |
| `revanced/instagram/ProfilePictureSavePatch.kt:145` | `infoClass.getDeclaredMethod(getWidth)` | instagram, instagram | unresolved-parameter | 接收者或名称来自函数 / 构造器参数，调用点没有可静态解析的实参。 |
| `revanced/instagram/ProfilePictureSavePatch.kt:146` | `infoClass.getDeclaredMethod(getHeight)` | instagram, instagram | unresolved-parameter | 接收者或名称来自函数 / 构造器参数，调用点没有可静态解析的实参。 |
| `revanced/instagram/StoryDownloadMediaSaver.kt:38` | `forName(?)` | instagram, instagram | unresolved-parameter | 接收者或名称来自函数 / 构造器参数，调用点没有可静态解析的实参。 |
| `revanced/instagram/StoryDownloadMediaSaver.kt:44` | `cls.getDeclaredField(?)` | instagram, instagram | unresolved-parameter | 接收者或名称来自函数 / 构造器参数，调用点没有可静态解析的实参。 |
| `revanced/instagram/StoryDownloadMediaSaver.kt:47` | `cls.getDeclaredMethod(?)` | instagram, instagram | unresolved-parameter | 接收者或名称来自函数 / 构造器参数，调用点没有可静态解析的实参。 |
| `revanced/linkedin/HomeFeedScreen.kt:6` | `transformContext.getMethod(getScreenContext)` | linkedin | unresolved-parameter | 接收者或名称来自函数 / 构造器参数，调用点没有可静态解析的实参。 |
| `revanced/pixiv/PixivHistoryPatch.kt:225` | `clazz.getDeclaredField(?)` | pixiv | unresolved-parameter | 接收者或名称来自函数 / 构造器参数，调用点没有可静态解析的实参。 |
| `revanced/pixiv/PixivViewerHelper.kt:592` | `clazz.getDeclaredField(?)` | pixiv | unresolved-parameter | 接收者或名称来自函数 / 构造器参数，调用点没有可静态解析的实参。 |
| `revanced/threads/ThreadsSaveMediaSaver.kt:49` | `forName(?)` | threads | unresolved-parameter | 接收者或名称来自函数 / 构造器参数，调用点没有可静态解析的实参。 |
| `revanced/threads/ThreadsSaveMediaSaver.kt:55` | `cls.getDeclaredField(?)` | threads | unresolved-parameter | 接收者或名称来自函数 / 构造器参数，调用点没有可静态解析的实参。 |
| `revanced/twitch/TwitchHook.kt:45` | `owner.getDeclaredField(?)` | twitch | unresolved-parameter | 接收者或名称来自函数 / 构造器参数，调用点没有可静态解析的实参。 |
| `revanced/twitch/TwitchInterfacePatches.kt:10` | `loadClass(?)` | twitch | unresolved-parameter | 接收者或名称来自函数 / 构造器参数，调用点没有可静态解析的实参。 |
| `revanced/wikipedia/shared/Reflection.kt:16` | `current.getDeclaredField(?)` | wikipedia | unresolved-parameter | 接收者或名称来自函数 / 构造器参数，调用点没有可静态解析的实参。 |

### D 运行时对象类型

| 文件:行 | 站点 | 宿主版本 | 当前状态 | 理由 |
| --- | --- | --- | --- | --- |
| `morphe/music/layout/hide/settingsmenu/HideSettingsMenuFilterPatch.kt:133` | `clazz.getDeclaredMethod(getPreferenceScreen)` | music | unknown-owner | `clazz` 从 `fragment.javaClass` 起沿父类链向上遍历，宿主类型只能在运行时确定。 |
| `morphe/music/misc/spoof/SpoofVideoStreamsPatch.kt:124` | `javaClass.getMethod(toByteArray)` | music | runtime-class | 接收者是运行时对象的 `javaClass`（hook 参数 / 运行时实例），宿主类型只能在设备运行时确定。 |
| `morphe/reddit/layout/viewedposts/HideViewedPostsPatch.kt:108` | `javaClass.getMethod(isIncognito)` | reddit | runtime-class | 接收者是运行时对象的 `javaClass`（hook 参数 / 运行时实例），宿主类型只能在设备运行时确定。 |
| `morphe/reddit/misc/downloadlocation/DownloadLocationPatch.kt:70` | `javaClass.getMethod(getSource)` | reddit | runtime-class | 接收者是运行时对象的 `javaClass`（hook 参数 / 运行时实例），宿主类型只能在设备运行时确定。 |
| `morphe/reddit/misc/downloadlocation/DownloadLocationPatch.kt:73` | `javaClass.getMethod(getUrl)` | reddit | runtime-class | 接收者是运行时对象的 `javaClass`（hook 参数 / 运行时实例），宿主类型只能在设备运行时确定。 |
| `morphe/reddit/misc/downloadlocation/DownloadLocationPatch.kt:90` | `javaClass.getMethod(getUrl)` | reddit | runtime-class | 接收者是运行时对象的 `javaClass`（hook 参数 / 运行时实例），宿主类型只能在设备运行时确定。 |
| `morphe/reddit/misc/downloads/DownloadAllFromGalleryPatch.kt:46` | `javaClass.getMethod(getUrl)` | reddit | runtime-class | 接收者是运行时对象的 `javaClass`（hook 参数 / 运行时实例），宿主类型只能在设备运行时确定。 |
| `morphe/reddit/misc/trackers/DisableTrackersPatch.kt:76` | `pmClass.getMethod(getApplicationInfo)` | reddit | runtime-class | 接收者是运行时对象的 `javaClass`（hook 参数 / 运行时实例），宿主类型只能在设备运行时确定。 |
| `morphe/reddit/misc/trackers/DisableTrackersPatch.kt:92` | `pmClass.getMethod(getApplicationInfo)` | reddit | runtime-class | 接收者是运行时对象的 `javaClass`（hook 参数 / 运行时实例），宿主类型只能在设备运行时确定。 |
| `morphe/youtube/layout/captions/language/CaptionBridge.kt:172` | `javaClass.getMethod(?)` | youtube | runtime-class | 接收者是运行时对象的 `javaClass`（hook 参数 / 运行时实例），宿主类型只能在设备运行时确定。 |
| `morphe/youtube/layout/captions/language/CaptionCookiesPatch.kt:54` | `javaClass.getMethod(addHeader)` | youtube | runtime-class | 接收者是运行时对象的 `javaClass`（hook 参数 / 运行时实例），宿主类型只能在设备运行时确定。 |
| `morphe/youtube/video/quality/RememberVideoQualityPatch.kt:123` | `javaClass.getMethod(getDefaultInstance)` | youtube | runtime-class | 接收者是运行时对象的 `javaClass`（hook 参数 / 运行时实例），宿主类型只能在设备运行时确定。 |
| `revanced/facebook/ad/HideAdsPatch.kt:136` | `type.getMethod(hasKey)` | facebook, facebook | runtime-class | 接收者是运行时对象的 `javaClass`（hook 参数 / 运行时实例），宿主类型只能在设备运行时确定。 |
| `revanced/facebook/ad/HideAdsPatch.kt:137` | `type.getMethod(getString)` | facebook, facebook | runtime-class | 接收者是运行时对象的 `javaClass`（hook 参数 / 运行时实例），宿主类型只能在设备运行时确定。 |
| `revanced/facebook/download/FacebookMediaModels.kt:85` | `javaClass.getMethod(getMedia)` | facebook, facebook | runtime-class | 接收者是运行时对象的 `javaClass`（hook 参数 / 运行时实例），宿主类型只能在设备运行时确定。 |
| `revanced/facebook/download/FacebookSheetRows.kt:41` | `javaClass.getMethod(add)` | facebook, facebook | runtime-class | 接收者是运行时对象的 `javaClass`（hook 参数 / 运行时实例），宿主类型只能在设备运行时确定。 |
| `revanced/instagram/AdsInboxSuggestionsPatch.kt:104` | `javaClass.getMethod(getName)` | instagram, instagram | runtime-class | 接收者是运行时对象的 `javaClass`（hook 参数 / 运行时实例），宿主类型只能在设备运行时确定。 |
| `revanced/instagram/AdsReelsSuggestionsPatch.kt:162` | `javaClass.getMethod(?)` | instagram, instagram | runtime-class | 接收者是运行时对象的 `javaClass`（hook 参数 / 运行时实例），宿主类型只能在设备运行时确定。 |
| `revanced/instagram/AdsReelsSuggestionsPatch.kt:164` | `javaClass.getDeclaredField(A0e)` | instagram, instagram | runtime-class | 接收者是运行时对象的 `javaClass`（hook 参数 / 运行时实例），宿主类型只能在设备运行时确定。 |
| `revanced/instagram/CallRecordRecorder.kt:353` | `javaClass.getField(?)` | instagram, instagram | runtime-class | 接收者是运行时对象的 `javaClass`（hook 参数 / 运行时实例），宿主类型只能在设备运行时确定。 |
| `revanced/pixiv/PixivAiFlaggerPatch.kt:67` | `current.getDeclaredField(?)` | pixiv | unknown-owner | `current` 沿父类链遍历（运行时类型）；名称候选 `arrayOf("illustAiType", "x")` 已被审计器解析，但 owner 未知时无法逐个校验。 |
| `revanced/pixiv/PixivDownloaderHelper.kt:1004` | `javaClass.getMethod(f0)` | pixiv | runtime-class | 接收者是运行时对象的 `javaClass`（hook 参数 / 运行时实例），宿主类型只能在设备运行时确定。 |
| `revanced/pixiv/PixivDownloaderHelper.kt:1128` | `current.getDeclaredField(?)` | pixiv | unknown-owner | 同上，名称来自函数参数 `names: List<String>`。 |
| `revanced/pixiv/PixivDownloaderHelper.kt:201` | `javaClass.getMethod(getMenu)` | pixiv | runtime-class | 接收者是运行时对象的 `javaClass`（hook 参数 / 运行时实例），宿主类型只能在设备运行时确定。 |
| `revanced/pixiv/PixivDownloaderHelper.kt:993` | `javaClass.getMethod(getId)` | pixiv | runtime-class | 接收者是运行时对象的 `javaClass`（hook 参数 / 运行时实例），宿主类型只能在设备运行时确定。 |
| `revanced/pixiv/PixivDownloaderHelper.kt:999` | `javaClass.getMethod(getTitle)` | pixiv | runtime-class | 接收者是运行时对象的 `javaClass`（hook 参数 / 运行时实例），宿主类型只能在设备运行时确定。 |
| `revanced/pixiv/PixivHistoryPatch.kt:218` | `javaClass.getMethod(?)` | pixiv | runtime-class | 接收者是运行时对象的 `javaClass`（hook 参数 / 运行时实例），宿主类型只能在设备运行时确定。 |
| `revanced/pixiv/PixivNovelCopyHelper.kt:384` | `javaClass.getMethod(getTitle)` | pixiv | runtime-class | 接收者是运行时对象的 `javaClass`（hook 参数 / 运行时实例），宿主类型只能在设备运行时确定。 |
| `revanced/pixiv/PixivViewerHelper.kt:292` | `javaClass.getMethod(f)` | pixiv | runtime-class | 接收者是运行时对象的 `javaClass`（hook 参数 / 运行时实例），宿主类型只能在设备运行时确定。 |
| `revanced/pixiv/PixivViewerHelper.kt:301` | `javaClass.getMethod(d)` | pixiv | runtime-class | 接收者是运行时对象的 `javaClass`（hook 参数 / 运行时实例），宿主类型只能在设备运行时确定。 |
| `revanced/pixiv/PixivViewerHelper.kt:493` | `javaClass.getMethod(a)` | pixiv | runtime-class | 接收者是运行时对象的 `javaClass`（hook 参数 / 运行时实例），宿主类型只能在设备运行时确定。 |
| `revanced/pixiv/PixivViewerHelper.kt:542` | `javaClass.getMethod(getDrawable)` | pixiv | runtime-class | 接收者是运行时对象的 `javaClass`（hook 参数 / 运行时实例），宿主类型只能在设备运行时确定。 |
| `revanced/quora/QuoraTelemetryPatches.kt:105` | `javaClass.getMethod(cancelUniqueWork)` | quora | runtime-class | 接收者是运行时对象的 `javaClass`（hook 参数 / 运行时实例），宿主类型只能在设备运行时确定。 |
| `revanced/sudoku/ads/instantrewards/SudokuInstantRewardsPatch.kt:57` | `javaClass.getMethod(?)` | sudoku | runtime-class | 接收者是运行时对象的 `javaClass`（hook 参数 / 运行时实例），宿主类型只能在设备运行时确定。 |

### E 动态配置 / 缓存数据

| 文件:行 | 站点 | 宿主版本 | 当前状态 | 理由 |
| --- | --- | --- | --- | --- |
| `morphe/youtube/layout/hide/ambientmode/Patch.kt:297` | `rendererClass.getDeclaredField(?)` | youtube | dynamic-name | 字段名来自 `styleMetadata`（SharedPreferences 缓存串，首次由指纹 `cinematicPresentationStyleGetter` 的查询结果拼成 `hasBitsField.name|styleHasBitMask|styleField.name`），运行时才确定。 |
| `morphe/youtube/layout/hide/ambientmode/Patch.kt:299` | `rendererClass.getDeclaredField(?)` | youtube | dynamic-name | 同上，`styleName` 来自同一缓存串的第三段。 |

### F 静态可验证但审计器不支持

| 文件:行 | 站点 | 宿主版本 | 当前状态 | 理由 |
| --- | --- | --- | --- | --- |
| `morphe/music/interaction/crossfade/CrossfadePatch.kt:215` | `findClass(?)` | music | unknown-owner | 类名是常量描述符 `Lcom/google/android/apps/youtube/music/activities/MusicActivity;`，经 `removePrefix("L").removeSuffix(";").replace('/','.')` 转 JVM 名后交给 `findClass`；审计器只认 `findClass` 前带引号字面量的写法。**已离线确认该类存在于 music 9.46.51 的 classes.dex / classes3.dex**。 |
| `morphe/music/interaction/crossfade/CrossfadePatch.kt:292` | `runnableClass.getDeclaredMethod(run)` | music | unknown-owner | `runnableClass = runtime.releaseRunnableClass = ::crossfadeReleaseRunnableClass.clazz`；审计器的 finder 正则不含 `.clazz` 指纹属性。 |
| `morphe/reddit/interaction/media/MediaViewerAppearancePatches.kt:54` | `getField(LEGACY_GRADIENT)` | reddit | unknown-owner | `chrome.parameterTypes[styleIndex]` 的下标来自 `indexOfFirst { it.name == "com.reddit.fullbleedplayer.FbpChromeScrimStyle" }`，审计器不支持变量下标。 |
| `morphe/reddit/layout/hide/HideSearchAndShelvesPatches.kt:60` | `section.getDeclaredMethod(?)` | reddit | unknown-owner | 方法名与参数类型取自 `section.interfaces.single().declaredMethods.single { it.returnType == Void.TYPE }` 的结构化挑选。 |
| `morphe/reddit/layout/upsell/HidePremiumUpsellsPatch.kt:68` | `loadClass(?)` | reddit | unknown-owner | `rowClassNames` 由四个 `FindMethodListFunc` 指纹的 `dexMethodList.map { it.className }` 聚合而来，审计器不跟踪跨 `flatMap` 的指纹派生类名。 |
| `morphe/youtube/layout/hide/ambientmode/Patch.kt:191` | `rippleField.type.getMethod(draw)` | youtube | unknown-owner | `rippleField.type` 来自 `touchFeedbackClass.declaredFields.first { ... }` 的结构化字段挑选。 |
| `morphe/youtube/layout/hide/relatedvideos/HideRelatedVideosPatch.kt:69` | `getDeclaredField(a)` | youtube | unknown-owner | `Class<*>.getDefaultProtoInstance()` 是扩展函数，接收者 `this` 未绑定到具体宿主类。 |
| `revanced/facebook/download/FacebookPostPhotoMenu.kt:24` | `props.getField(A01)` | facebook, facebook | unknown-owner | `props = builders.first().parameterTypes[2]`，`builders: List<Method>` 是函数参数，需要 Method 类型参数传播。 |
| `revanced/instagram/InstagramVersions.kt:20` | `this.getDeclaredMethod(Bu7)` | instagram, instagram | unknown-owner | `Class<*>.igGetter(legacy)` 扩展函数接收者未绑定。 |
| `revanced/instagram/InstagramVersions.kt:24` | `this.getDeclaredMethod(A3C)` | instagram, instagram | unknown-owner | `Class<*>.imageInfoGetter(imageInfo, modern)` 扩展函数接收者未绑定。 |
| `revanced/instagram/InstagramVersions.kt:24` | `this.getDeclaredMethod(Bu7)` | instagram, instagram | unknown-owner | 同上，`modern` 分支。 |
| `revanced/instagram/StoryUploadQualityPatch.kt:116` | `owner.getDeclaredField(A02)` | instagram, instagram | unknown-owner | `owner = checkMethod.declaringClass`，`checkMethod` 是构造器参数（Method 类型），需要成员类型参数传播。 |
| `revanced/instagram/StoryUploadQualityPatch.kt:118` | `paramsType.getDeclaredField(A02)` | instagram, instagram | unknown-owner | `paramsType = bitrateSetter.parameterTypes.single()`，同上需要成员类型参数传播。 |
| `revanced/instagram/StoryUploadQualityPatch.kt:120` | `paramsClass.getDeclaredField(A01)` | instagram, instagram | unknown-owner | `paramsClass = paramsField.type`，需要 Field 类型传播。 |
| `revanced/instagram/StoryUploadQualityPatch.kt:121` | `paramsClass.getDeclaredField(A04)` | instagram, instagram | unknown-owner | 同上。 |
| `revanced/instagram/VideoHdrUploadsPatch.kt:53` | `forName(?)` | instagram, instagram | unknown-owner | 循环源是 `if (installedVersionName == INSTAGRAM_459) listOf("X.0KEb") else listOf(VIDEO_HDR_SEARCH_ARM64, VIDEO_HDR_SEARCH_X86)`，条件可迭代未支持。**已离线确认 X.0KEb / X.0KCB / X.0KEq 在 457 与 459 的 DEX 中均存在**。 |
| `revanced/instagram/VoiceMessageReads.kt:74` | `audioModelStep.returnType.getDeclaredField(A08)` | instagram | unknown-owner | `audioModelStep` 来自 `IgxReflect.clazz(loader, "X.04hC").declaredMethods.single { ... }` 的结构化挑选。 |
| `revanced/linkedin/HomeFeedScreen.kt:7` | `getScreen.returnType.getMethod(getScreenId)` | linkedin | unknown-owner | `getScreen.returnType` 链：`getScreen` 绑定在构造器参数 `transformContext` 上（该参数本身是 unresolved-parameter），需要 Method 返回类型传播。 |
| `revanced/linkedin/HomeFeedScreen.kt:8` | `getScreen.returnType.getMethod(getPageKey)` | linkedin | unknown-owner | 同上。 |
| `revanced/meta/download/DownloadMediaPatch.kt:236` | `forName(?)` | instagram, instagram | unknown-owner | 版本条件形式 `mediaIdMethod.declaringClass.name == MEDIA_459` 未支持。**已离线确认 X.02wn / X.02uq 在 457 与 459 的 DEX 中均存在**。 |
| `revanced/meta/download/DownloadMediaPatch.kt:242` | `authClass.getDeclaredMethod(A04)` | instagram, instagram | unknown-owner | 依赖上一条未解析的 `authClass`。 |
| `revanced/threads/ThreadsAnalyticsPatch.kt:114` | `settings.declaringClass.getDeclaredField(A0S)` | threads | unknown-owner | `settings = ::threadsAnalyticsMqttSettings.memberOrNull` 指向自定义 `FindMethodFunc`（`findMethodDirect {}`），审计器的指纹回调只认 `Fingerprint` 对象。 |
| `revanced/twitch/TwitchHook.kt:50` | `generatedEvents.type.getDeclaredMethod(emitOnAdComplete)` | twitch | unknown-owner | `generatedEvents` 来自本地辅助函数 `fun field(name, type) = owner.getDeclaredField(name)...` 的返回值，需要追踪本地函数返回的 Field。 |
| `revanced/twitch/TwitchHook.kt:52` | `legacyEvents.type.getDeclaredMethod(emitAdComplete)` | twitch | unknown-owner | 同上。 |
| `revanced/twitch/TwitchInterfacePatches.kt:89` | `status.getDeclaredField(DISABLED)` | twitch | unknown-owner | `status = header.parameterTypes[1]`，`header` 来自本地扩展 `classLoader.twitchFlagConstructor("tt5", 4)` 返回的 Constructor。 |
| `revanced/twitch/TwitchInterfacePatches.kt:90` | `status.getDeclaredField(SUBSCRIBED)` | twitch | unknown-owner | 同上。 |

## 四、机器分类的 57 个站点

### D 运行时对象类型（`runtime-class`，31 个）

接收者是运行时对象的 `javaClass`（hook 参数、运行时实例、父类链遍历），宿主类型只能在设备运行时确定。这类引用无法用离线 DEX 校验，审计器给出明确状态而不是 `unknown-owner`。

| 文件:行 | 站点 | 宿主版本 |
| --- | --- | --- |
| `morphe/music/misc/spoof/SpoofVideoStreamsPatch.kt:124` | `javaClass.getMethod(toByteArray)` | music |
| `morphe/reddit/layout/viewedposts/HideViewedPostsPatch.kt:108` | `javaClass.getMethod(isIncognito)` | reddit |
| `morphe/reddit/misc/downloadlocation/DownloadLocationPatch.kt:70` | `javaClass.getMethod(getSource)` | reddit |
| `morphe/reddit/misc/downloadlocation/DownloadLocationPatch.kt:73` | `javaClass.getMethod(getUrl)` | reddit |
| `morphe/reddit/misc/downloadlocation/DownloadLocationPatch.kt:90` | `javaClass.getMethod(getUrl)` | reddit |
| `morphe/reddit/misc/downloads/DownloadAllFromGalleryPatch.kt:46` | `javaClass.getMethod(getUrl)` | reddit |
| `morphe/reddit/misc/trackers/DisableTrackersPatch.kt:76` | `pmClass.getMethod(getApplicationInfo)` | reddit |
| `morphe/reddit/misc/trackers/DisableTrackersPatch.kt:92` | `pmClass.getMethod(getApplicationInfo)` | reddit |
| `morphe/youtube/layout/captions/language/CaptionBridge.kt:172` | `javaClass.getMethod(?)` | youtube |
| `morphe/youtube/layout/captions/language/CaptionCookiesPatch.kt:54` | `javaClass.getMethod(addHeader)` | youtube |
| `morphe/youtube/video/quality/RememberVideoQualityPatch.kt:123` | `javaClass.getMethod(getDefaultInstance)` | youtube |
| `revanced/facebook/ad/HideAdsPatch.kt:136` | `type.getMethod(hasKey)` | facebook, facebook |
| `revanced/facebook/ad/HideAdsPatch.kt:137` | `type.getMethod(getString)` | facebook, facebook |
| `revanced/facebook/download/FacebookMediaModels.kt:85` | `javaClass.getMethod(getMedia)` | facebook, facebook |
| `revanced/facebook/download/FacebookSheetRows.kt:41` | `javaClass.getMethod(add)` | facebook, facebook |
| `revanced/instagram/AdsInboxSuggestionsPatch.kt:104` | `javaClass.getMethod(getName)` | instagram, instagram |
| `revanced/instagram/AdsReelsSuggestionsPatch.kt:162` | `javaClass.getMethod(?)` | instagram, instagram |
| `revanced/instagram/AdsReelsSuggestionsPatch.kt:164` | `javaClass.getDeclaredField(A0e)` | instagram, instagram |
| `revanced/instagram/CallRecordRecorder.kt:353` | `javaClass.getField(?)` | instagram, instagram |
| `revanced/pixiv/PixivDownloaderHelper.kt:1004` | `javaClass.getMethod(f0)` | pixiv |
| `revanced/pixiv/PixivDownloaderHelper.kt:201` | `javaClass.getMethod(getMenu)` | pixiv |
| `revanced/pixiv/PixivDownloaderHelper.kt:993` | `javaClass.getMethod(getId)` | pixiv |
| `revanced/pixiv/PixivDownloaderHelper.kt:999` | `javaClass.getMethod(getTitle)` | pixiv |
| `revanced/pixiv/PixivHistoryPatch.kt:218` | `javaClass.getMethod(?)` | pixiv |
| `revanced/pixiv/PixivNovelCopyHelper.kt:384` | `javaClass.getMethod(getTitle)` | pixiv |
| `revanced/pixiv/PixivViewerHelper.kt:292` | `javaClass.getMethod(f)` | pixiv |
| `revanced/pixiv/PixivViewerHelper.kt:301` | `javaClass.getMethod(d)` | pixiv |
| `revanced/pixiv/PixivViewerHelper.kt:493` | `javaClass.getMethod(a)` | pixiv |
| `revanced/pixiv/PixivViewerHelper.kt:542` | `javaClass.getMethod(getDrawable)` | pixiv |
| `revanced/quora/QuoraTelemetryPatches.kt:105` | `javaClass.getMethod(cancelUniqueWork)` | quora |
| `revanced/sudoku/ads/instantrewards/SudokuInstantRewardsPatch.kt:57` | `javaClass.getMethod(?)` | sudoku |

### C 参数传入 / 通用反射辅助（`unresolved-parameter`，26 个）

接收者或名称来自函数 / 构造器参数，调用点没有可静态解析的实参；这些辅助函数本身已被调用点的实参验证覆盖，审计器保守地不猜。

| 文件:行 | 站点 | 宿主版本 |
| --- | --- | --- |
| `morphe/music/misc/album/PlayAlbumSongsPatch.kt:104` | `PlayAlbumSongsPatch::class.java.getDeclaredMethod(?)` | music |
| `morphe/reddit/layout/volumekeys/VolumeKeyNavigationPatch.kt:137` | `clazz.getDeclaredMethod(subList)` | reddit |
| `revanced/facebook/ad/FacebookAdFilter.kt:14` | `edgeType.getMethod(getCachedVirtualModel)` | facebook, facebook |
| `revanced/facebook/download/FacebookVersions.kt:42` | `manager.getMethod(?)` | facebook, facebook |
| `revanced/imdb/shared/ImdbMethodLookup.kt:21` | `loadClass(?)` | imdb |
| `revanced/instagram/AdsExploreGridPatch.kt:136` | `page.getDeclaredField(A06)` | instagram, instagram |
| `revanced/instagram/AdsExploreGridPatch.kt:137` | `page.getDeclaredField(A09)` | instagram, instagram |
| `revanced/instagram/AdsExploreGridPatch.kt:138` | `page.getDeclaredField(A0A)` | instagram, instagram |
| `revanced/instagram/CallRecordPatch.kt:127` | `audioApiClass.getMethod(addSink)` | instagram, instagram |
| `revanced/instagram/CallRecordPatch.kt:128` | `audioApiClass.getMethod(removeSink)` | instagram, instagram |
| `revanced/instagram/CallRecordRecorder.kt:315` | `at.getDeclaredMethod(?)` | instagram, instagram |
| `revanced/instagram/InstagramVersions.kt:21` | `this.getDeclaredMethod(?)` | instagram, instagram |
| `revanced/instagram/ProfilePictureSavePatch.kt:144` | `infoClass.getDeclaredMethod(getUrl)` | instagram, instagram |
| `revanced/instagram/ProfilePictureSavePatch.kt:145` | `infoClass.getDeclaredMethod(getWidth)` | instagram, instagram |
| `revanced/instagram/ProfilePictureSavePatch.kt:146` | `infoClass.getDeclaredMethod(getHeight)` | instagram, instagram |
| `revanced/instagram/StoryDownloadMediaSaver.kt:38` | `forName(?)` | instagram, instagram |
| `revanced/instagram/StoryDownloadMediaSaver.kt:44` | `cls.getDeclaredField(?)` | instagram, instagram |
| `revanced/instagram/StoryDownloadMediaSaver.kt:47` | `cls.getDeclaredMethod(?)` | instagram, instagram |
| `revanced/linkedin/HomeFeedScreen.kt:6` | `transformContext.getMethod(getScreenContext)` | linkedin |
| `revanced/pixiv/PixivHistoryPatch.kt:225` | `clazz.getDeclaredField(?)` | pixiv |
| `revanced/pixiv/PixivViewerHelper.kt:592` | `clazz.getDeclaredField(?)` | pixiv |
| `revanced/threads/ThreadsSaveMediaSaver.kt:49` | `forName(?)` | threads |
| `revanced/threads/ThreadsSaveMediaSaver.kt:55` | `cls.getDeclaredField(?)` | threads |
| `revanced/twitch/TwitchHook.kt:45` | `owner.getDeclaredField(?)` | twitch |
| `revanced/twitch/TwitchInterfacePatches.kt:10` | `loadClass(?)` | twitch |
| `revanced/wikipedia/shared/Reflection.kt:16` | `current.getDeclaredField(?)` | wikipedia |

## 五、新增可见站点（非回归）

`TwitchAnalyticsPatch.kt:37 crashlytics.getDeclaredMethod(setCrashlyticsCollectionEnabled)` 现在以 `partial` 出现在待审列表：同一站点两个重载候选中一个已校验、另一个未知。这是 `partial` 状态被纳入待审集合后的可见性提升，不是新出现的未解析引用。

## 六、验证

| 命令 | 结果 |
| --- | --- |
| `./gradlew --max-workers=2 --offline --no-daemon :app:testDebugUnitTest --tests "*ReflectionCallsTest"` | 通过（23 个测试） |
| `./gradlew --max-workers=2 --offline --no-daemon :app:testDebugUnitTest --tests "*ReflectionNameAuditTest" -Pnexalloy.reflectionAuditApps=all` | 通过，生成 `app/build/reports/reflection/audit.txt` |
| `./gradlew --max-workers=2 --offline --no-daemon :app:testDebugUnitTest -Pnexalloy.skipApkTests=true` | 通过 |
| `./gradlew --max-workers=2 --offline --no-daemon :app:checkFingerprintBaselines -Pnexalloy.fingerprintApps=all` | 通过，14 个宿主全部 `added=0 missing=0 changed=0` |
| `python3 tools/check_test_skips.py` | 通过，`0 skipped test(s), allowed 0` |
| `python3 -m unittest discover -s tools -p 'test_*.py'` | 通过，30 个测试 |

宿主覆盖：youtube 21.45.82、music 9.46.51、reddit 2026.39.1、instagram 457.0.0.55.73 / 459.1.0.56.68、facebook 588.0.0.42.55 / 591.1.0.61.56、threads 450.0.0.51.78、twitch 32.2.0、pixiv 6.205.0、quora 3.2.47、linkedin 4.1.1278、imdb 9.3.7.109370600、scpreader 1.6.3、sudoku 5.87.0、wikipedia 50625-r-2026-12-14、gmail、medium、tumblr、twitter 12.48.0 / 12.52.0（`app/binaries/` 中的全部宿主）。

## 七、离线验证与未验证的设备行为

- **已离线验证**：所有 `class` / `member` / `external` / `inherited-sdk` 状态都是对照 `app/binaries/` 中的宿主 DEX 或 Android SDK 得出；三个 F 类站点的类名已用 DEX 描述符扫描确认存在（music `MusicActivity`、instagram `X.0KEb`/`X.0KCB`/`X.0KEq`/`X.02wn`/`X.02uq`）。
- **未验证**：`runtime-class` 与 `unresolved-parameter` 站点的实际运行时行为、`app-excluded` / `skip-test` 指纹在设备上的表现、以及 F 类站点中"审计器不支持"的那些成员是否仍然存在。这些需要设备上跑 `verify_device.py` 才能确认，本轮没有做。

## 八、后续可选改进（未实施）

- 扩展函数接收者绑定（可解 `InstagramVersions.kt:20/24`、`HideRelatedVideosPatch.kt:69`）。
- Method / Field / Constructor 类型参数传播（可解 `StoryUploadQualityPatch`、`FacebookPostPhotoMenu.kt:24`、`TwitchHook.kt:50/52`、`TwitchInterfacePatches.kt:89/90`）。
- 本地辅助函数返回值追踪（`twitchFlagConstructor`、`TwitchHook.field`）。
- 条件可迭代（`if (...) listOf(...) else listOf(...)`）与变量下标 `parameterTypes[i]`（可解 `VideoHdrUploadsPatch.kt:53`、`MediaViewerAppearancePatches.kt:54`）。
- `.clazz` 指纹属性与自定义 `FindMethodFunc`（可解 `CrossfadePatch.kt:292`、`ThreadsAnalyticsPatch.kt:114`）。
- `findClass` 接收者链（可解 `CrossfadePatch.kt:215`）。
