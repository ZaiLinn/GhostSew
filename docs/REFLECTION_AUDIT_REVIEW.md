# 反射审计审核报告（修订版）

> 数据来源：`app/build/reports/reflection/audit.txt`（每次运行审计都会重写，不入库）。
> 复现命令：`./gradlew --max-workers=2 :app:testDebugUnitTest --tests "*ReflectionNameAuditTest" -Pnexalloy.reflectionAuditApps=all`
> 覆盖：18 个宿主 / 21 个 APK（Google Photos 按要求跳过）。

## 1. 结论

| 口径 | 基线 `eb5f1929` | 当前 |
|---|---|---|
| 待审引用（站点 × 宿主版本） | 170 | **106** |
| 待审条目 | 126 | **79**（78 个源码位置，`InstagramVersions.kt:24` 有两个调用） |

- 65 次引用离开了待审列表。其中 **60 次经过宿主 DEX 或 Android SDK 校验**（`member` / `class` / `inherited-sdk`），
  **5 次没有校验成员存在性**：3 次 `external`、2 次 `app-excluded`（含义见 §2）。
- 剩下的 106 次引用**不等于"必须真机验证"**：
  - 4 次（3 个站点）已被专项测试断言，其中 Facebook 591 只有一半覆盖（§3）；
  - 39 次（31 个站点）接收者是运行时 `javaClass`，只能靠真机或专项测试确认（§4 C 级）；
  - 25 次（17 个站点）是通用反射助手，站点本身没有静态来源（§4 D 级）；
  - 2 次（2 个站点）参数只解析了一部分（§4 F 级）；
  - 36 次（25 个站点）是升级时真正需要复核的静态来源（§4 A/B 级）。

## 2. 状态语义（本版修正）

上一版把 `external` / `app-excluded` / `optional` 与 `member` 混在一起统计成"完全解析"，本版按"是否校验了成员存在性"重新划分：

| 状态 | 是否校验成员 | 含义 |
|---|---|---|
| `member` / `class` / `inherited-sdk` | ✅ 是 | 在宿主 DEX（或 Android SDK）里确认了成员/类存在，签名匹配 |
| `external` | ❌ 否 | 仅按包名前缀分类（Android SDK / `app.morphe.*` / 模块自身）。`ReflectionNameAuditTest.kt:431-433` 分类后直接返回，**不检查成员** |
| `app-excluded` / `skip-test` | ❌ 否 | 指纹被门控，该宿主不适用，**没有校验** |
| `optional` | ❌ 否 | 类缺失但调用点容错（`runCatching` / `?.`），**没有校验** |
| `version-excluded` | ❌ 否 | 版本门控，该 APK 上不执行 |
| `partial` | ⚠️ 部分 | 参数类型未完全解析，**多个重载都是候选**（`ReflectionNameAuditTest.kt:464-465`）。不是"某个重载已验证" |
| `partial-parameter` | ⚠️ 部分 | 该参数的部分调用点已解析并验证，其余调用点未知；站点保留可见 |
| `runtime-class` | ❌ 否 | 接收者是运行时 `javaClass`，宿主类只能运行时确定 |
| `unresolved-parameter` | ❌ 否 | 接收者或实参来自**未解析的函数参数**。注意：很多站点的成员名是固定字面量，缺的只是宿主类（见 §5 逐条说明） |
| `unknown-owner` | ❌ 否 | 宿主类无法静态确定（指纹结果、字段/方法类型、扩展接收者、循环变量等） |
| `dynamic-name` | ❌ 否 | 成员名本身来自运行时数据 |

## 3. 已被专项测试覆盖的目标（不必真机验证）

| 待审站点 | 覆盖它的测试 | 覆盖范围 |
|---|---|---|
| `TwitchHook.kt:50` | `Twitch322FingerprintTest.kt:53-56` | 断言 `generatedEvents` 字段类型，以及 emitter 类上无参、非静态的 `emitOnAdComplete` |
| `TwitchHook.kt:52` | `Twitch322FingerprintTest.kt:53-56` | 断言 `legacyEvents` 字段类型与 `emitAdComplete` |
| `InstagramVersions.kt:20` / `:24`（`Bu7`） | `InstagramCompatibilityTest.kt:78` | 仅 **459**：断言 `MEDIA_459` 与 `X.02gr` 上存在 `Bu7(I)Ljava/lang/Object;`。457 未覆盖 |
| `FacebookAdFilter.kt:14` | `Facebook588FingerprintTest.kt:42-44` | 仅 **588**：断言 `getCachedVirtualModel(I)Ljava/lang/Object;`。591 未覆盖 |

`TwitchHook.kt:45`（局部助手 `field(name, type)`）本身仍是 `unresolved-parameter`，但它唯一的 4 个调用点传入的字段名
（`adSessionId` / `generatedAdContracts` / `generatedEvents` / `legacyEvents`）都在 `Twitch322FingerprintTest` 里被断言。

**不构成覆盖的命中**（名字相同但断言对象不同，勿计入）：`FacebookAdFilterTest.kt:15`、`InstagramCompatibilityTest.kt:19-20`（测试替身）、
`FacebookCompatibilityTest.kt:67`（断言的是 `feedVideoMenus` 的参数类型，与 `FacebookPostPhotoMenu.kt:24` 用的 `::postPhotoMenus` 不是同一个查询）。

## 4. 升级风险清单

### A 级 — 静态来源明确，宿主升级后必须复核（19 个站点 / 30 次引用）

成员名或类名在源码里是固定的，升级后可能悄悄失效，审计器又无法验证。

| 站点 | 宿主版本 | 升级时要看什么 |
|---|---|---|
| `crossfade/CrossfadePatch.kt:215` | music 9.46.51 | 类名来自常量描述符，经 `removePrefix("L")…replace('/',".")` 变换，审计器不跟踪字符串变换 |
| `crossfade/CrossfadePatch.kt:292` | music 9.46.51 | 方法名 `run` 是字面量；宿主类 `runnableClass` 来自上一段的结构化筛选 |
| `media/MediaViewerAppearancePatches.kt:54` | reddit 2026.39.1 | 字段名 `LEGACY_GRADIENT` 是字面量；宿主类是 `chrome.parameterTypes[styleIndex]`，下标由运行时计算 |
| `hide/HideSearchAndShelvesPatches.kt:60` | reddit 2026.39.1 | 方法名与参数类型取自 `section.interfaces.single()` 的唯一 void 方法（运行时取名），宿主类是该接口的实现类 |
| `ambientmode/Patch.kt:191` | youtube 21.45.82 | 方法名 `draw` 与参数类型都是字面量；宿主类是 `rippleField.type`（扫描出的字段类型） |
| `relatedvideos/HideRelatedVideosPatch.kt:69` | youtube 21.45.82 | 字段名 `a` 是字面量；宿主类是扩展函数接收者 `Class<*>`（protobuf 生成类的静态字段） |
| `download/FacebookPostPhotoMenu.kt:24` | facebook 588.0.0.42.55, facebook 591.1.0.61.56 | 字段名 `A01` 是字面量；宿主类是 `builders.first().parameterTypes[2]`（`builders` 来自 `::postPhotoMenus`）。专项测试断言的是 `feedVideoMenus` 的同类参数，**不是同一个查询** |
| `instagram/InstagramVersions.kt:20` | instagram 457.0.0.55.73, instagram 459.1.0.56.68 | `Bu7` 是字面量，宿主类是扩展函数接收者 `Class<*>`。459 已被专项测试断言（见 §3），457 未覆盖 |
| `instagram/InstagramVersions.kt:24` | instagram 457.0.0.55.73, instagram 459.1.0.56.68 | `A3C` 是字面量（legacy 分支），宿主类是扩展接收者；**没有任何专项测试覆盖** |
| `instagram/InstagramVersions.kt:24` | instagram 457.0.0.55.73, instagram 459.1.0.56.68 | `Bu7` 是字面量（modern 分支），宿主类是扩展接收者；459 已被专项测试断言 |
| `instagram/StoryUploadQualityPatch.kt:116` | instagram 457.0.0.55.73, instagram 459.1.0.56.68 | 字段名是常量 `STORY_UPLOAD_SHARE_TYPE_FIELD`；宿主类来自 `checkMethod.declaringClass`（指纹成员），审计器无法把指纹结果接到这里 |
| `instagram/StoryUploadQualityPatch.kt:118` | instagram 457.0.0.55.73, instagram 459.1.0.56.68 | 字段名是常量；宿主类来自 `bitrateSetter.parameterTypes.single()` |
| `instagram/StoryUploadQualityPatch.kt:120` | instagram 457.0.0.55.73, instagram 459.1.0.56.68 | 字段名是常量 `STORY_UPLOAD_BITRATE_FIELD_A`；宿主类是上一行字段的类型 |
| `instagram/StoryUploadQualityPatch.kt:121` | instagram 457.0.0.55.73, instagram 459.1.0.56.68 | 字段名是常量 `STORY_UPLOAD_BITRATE_FIELD_B`；宿主类同上 |
| `instagram/VoiceMessageReads.kt:74` | instagram 457.0.0.55.73 | 字段名 `A08` 是字面量；宿主类是 `audioModelStep.returnType`（扫描出的方法返回类型）。仅 457 出现 |
| `download/DownloadMediaPatch.kt:236` | instagram 457.0.0.55.73, instagram 459.1.0.56.68 | 类名由 `mediaIdMethod.declaringClass.name` 与版本常量二选一（`X.02wn` / `X.02uq`）；`mediaIdMethod` 是类属性，审计器取不到绑定 |
| `download/DownloadMediaPatch.kt:242` | instagram 457.0.0.55.73, instagram 459.1.0.56.68 | 方法名 `A04` 是字面量；宿主类是上一行的 `authClass` |
| `threads/ThreadsAnalyticsPatch.kt:114` | threads 450.0.0.51.78 | 字段名是常量 `THREADS_ANALYTICS_MQTT_ENDPOINT_FIELD`；宿主类是 `settings.declaringClass` |
| `twitch/TwitchInterfacePatches.kt:89` | twitch 32.2.0 | 字段名 `DISABLED` 是字面量；宿主类是 `header.parameterTypes[1]`，`header` 来自构造器谓词选择 |
| `twitch/TwitchInterfacePatches.kt:90` | twitch 32.2.0 | 字段名 `SUBSCRIBED` 是字面量；宿主类同上 |

### B 级 — 名称来自运行时数据（6 个站点 / 6 次引用）

| 站点 | 宿主版本 | 说明 |
|---|---|---|
| `ambientmode/Patch.kt:297` | youtube 21.45.82 | 字段名来自 SharedPreferences 缓存串 `styleMetadata.split('|')`，升级不会改变来源，但值本身不在源码里 |
| `ambientmode/Patch.kt:299` | youtube 21.45.82 | 同上（`styleName`） |
| `settingsmenu/HideSettingsMenuFilterPatch.kt:133` | music 9.46.51 | 方法名 `getPreferenceScreen` 是字面量；宿主类沿 `fragment.javaClass` 的父类链循环 |
| `upsell/HidePremiumUpsellsPatch.kt:68` | reddit 2026.39.1 | 类名来自 `rowClassNames` 列表（源码常量列表），审计器未把该列表展开到这一行 |
| `pixiv/PixivAiFlaggerPatch.kt:67` | pixiv 6.205.0 | 字段名来自 `arrayOf("illustAiType", "x")`，宿主类沿父类链循环；两个候选名都在源码里，但接收者类型只有运行时才知道 |
| `pixiv/PixivDownloaderHelper.kt:1128` | pixiv 6.205.0 | 字段名来自调用方传入的 `names` 列表，宿主类沿父类链循环 |

### C 级 — 接收者是运行时类型（31 个站点 / 39 次引用）

方法名与参数类型在源码里固定，宿主类只有运行时才知道。真机验证或补一条针对具体类的专项测试即可关闭。

| 站点 | 宿主版本 | 调用 |
|---|---|---|
| `twitch/TwitchAnalyticsPatch.kt:37` | twitch 32.2.0 | `crashlytics.getDeclaredMethod(setCrashlyticsCollectionEnabled) -> Lcom/google/firebase/crashlytics/FirebaseCrashlytics;->setCrashlyticsCollectionEnabled(Ljava/lang/Boolean;)V, Lcom/google/firebase/crashlytics/FirebaseCrashlytics;->setCrashlyticsCollectionEnabled(Z)V` |
| `volumekeys/VolumeKeyNavigationPatch.kt:137` | reddit 2026.39.1 | `clazz.getDeclaredMethod(subList)` |
| `spoof/SpoofVideoStreamsPatch.kt:124` | music 9.46.51 | `javaClass.getMethod(toByteArray)` |
| `viewedposts/HideViewedPostsPatch.kt:108` | reddit 2026.39.1 | `javaClass.getMethod(isIncognito)` |
| `downloadlocation/DownloadLocationPatch.kt:70` | reddit 2026.39.1 | `javaClass.getMethod(getSource)` |
| `downloadlocation/DownloadLocationPatch.kt:73` | reddit 2026.39.1 | `javaClass.getMethod(getUrl)` |
| `downloadlocation/DownloadLocationPatch.kt:90` | reddit 2026.39.1 | `javaClass.getMethod(getUrl)` |
| `downloads/DownloadAllFromGalleryPatch.kt:46` | reddit 2026.39.1 | `javaClass.getMethod(getUrl)` |
| `trackers/DisableTrackersPatch.kt:76` | reddit 2026.39.1 | `pmClass.getMethod(getApplicationInfo)` |
| `trackers/DisableTrackersPatch.kt:92` | reddit 2026.39.1 | `pmClass.getMethod(getApplicationInfo)` |
| `language/CaptionBridge.kt:172` | youtube 21.45.82 | `javaClass.getMethod(?)` |
| `language/CaptionCookiesPatch.kt:54` | youtube 21.45.82 | `javaClass.getMethod(addHeader)` |
| `quality/RememberVideoQualityPatch.kt:123` | youtube 21.45.82 | `javaClass.getMethod(getDefaultInstance)` |
| `ad/HideAdsPatch.kt:136` | facebook 588.0.0.42.55, facebook 591.1.0.61.56 | `type.getMethod(hasKey)` |
| `ad/HideAdsPatch.kt:137` | facebook 588.0.0.42.55, facebook 591.1.0.61.56 | `type.getMethod(getString)` |
| `download/FacebookMediaModels.kt:85` | facebook 588.0.0.42.55, facebook 591.1.0.61.56 | `javaClass.getMethod(getMedia)` |
| `download/FacebookSheetRows.kt:41` | facebook 588.0.0.42.55, facebook 591.1.0.61.56 | `javaClass.getMethod(add)` |
| `instagram/AdsInboxSuggestionsPatch.kt:104` | instagram 457.0.0.55.73, instagram 459.1.0.56.68 | `javaClass.getMethod(getName)` |
| `instagram/AdsReelsSuggestionsPatch.kt:162` | instagram 457.0.0.55.73, instagram 459.1.0.56.68 | `javaClass.getMethod(?)` |
| `instagram/AdsReelsSuggestionsPatch.kt:164` | instagram 457.0.0.55.73, instagram 459.1.0.56.68 | `javaClass.getDeclaredField(A0e)` |
| `instagram/CallRecordRecorder.kt:353` | instagram 457.0.0.55.73, instagram 459.1.0.56.68 | `javaClass.getField(?)` |
| `pixiv/PixivDownloaderHelper.kt:1004` | pixiv 6.205.0 | `javaClass.getMethod(f0)` |
| `pixiv/PixivDownloaderHelper.kt:201` | pixiv 6.205.0 | `javaClass.getMethod(getMenu)` |
| `pixiv/PixivDownloaderHelper.kt:993` | pixiv 6.205.0 | `javaClass.getMethod(getId)` |
| `pixiv/PixivDownloaderHelper.kt:999` | pixiv 6.205.0 | `javaClass.getMethod(getTitle)` |
| `pixiv/PixivHistoryPatch.kt:218` | pixiv 6.205.0 | `javaClass.getMethod(?)` |
| `pixiv/PixivNovelCopyHelper.kt:384` | pixiv 6.205.0 | `javaClass.getMethod(getTitle)` |
| `pixiv/PixivViewerHelper.kt:292` | pixiv 6.205.0 | `javaClass.getMethod(f)` |
| `pixiv/PixivViewerHelper.kt:301` | pixiv 6.205.0 | `javaClass.getMethod(d)` |
| `pixiv/PixivViewerHelper.kt:493` | pixiv 6.205.0 | `javaClass.getMethod(a)` |
| `pixiv/PixivViewerHelper.kt:542` | pixiv 6.205.0 | `javaClass.getMethod(getDrawable)` |
| `quora/QuoraTelemetryPatches.kt:105` | quora 3.2.47 | `javaClass.getMethod(cancelUniqueWork)` |
| `instantrewards/SudokuInstantRewardsPatch.kt:57` | sudoku 5.87.0 | `javaClass.getMethod(?)` |

### F 级 — 参数部分解析（2 个站点 / 2 次引用）

参数类型只解析了一部分：已解析的调用点会逐个候选验证，未解析的调用点让站点保持可见。

| 站点 | 宿主版本 | 说明 |
|---|---|---|
| `twitch/TwitchAnalyticsPatch.kt:37` | twitch 32.2.0 | 两个重载（`(Z)V` 与 `(Ljava/lang/Boolean;)V`）都是候选且都存在于 DEX；参数类型来自 `listOf(...).map{}`，审计器无法判定运行时取哪一个 |
| `volumekeys/VolumeKeyNavigationPatch.kt:137` | reddit 2026.39.1 | 部分调用点已解析并验证（`ArrayList` / `LinkedList` 等），其余调用点来自运行时列表，因此保留 `partial-parameter` |

### D 级 — 通用反射助手，站点本身没有静态来源（17 个站点 / 25 次引用）

这些站点是 `IgxReflect` / `ThreadsReflect` / `findField` 一类的助手，名称与参数类型都来自调用方。
**审计这些行没有意义**，真正需要审计的是它们的调用点；调用点里凡是成员名是字面量的，已经在别处被审计或解析。

| 站点 | 宿主版本 | 说明 |
|---|---|---|
| `album/PlayAlbumSongsPatch.kt:104` | music 9.46.51 | 助手 `extensionMethod(name, vararg)`：名称与参数类型都来自调用方，站点本身不可静态解析；其调用点是补丁运行时填充的 smali 桩 |
| `download/FacebookVersions.kt:42` | facebook 588.0.0.42.55, facebook 591.1.0.61.56 | 参数 `fallbackName` 来自调用方；仅在结构化筛选失败时走到这一行 |
| `shared/ImdbMethodLookup.kt:21` | imdb 9.3.7.109370600 | 助手 `imdbMethod(className, methodName)`：类名与方法名都是参数 |
| `instagram/CallRecordPatch.kt:127` | instagram 457.0.0.55.73, instagram 459.1.0.56.68 | 接收者 `audioApiClass` 是 `resolve(...)` 的参数，调用方传入 `Class.forName(AUDIO_API_PROXY…)`；该成员函数与其它文件的同名声明冲突，审计器按"不猜"原则放弃传播。方法名 `addSink` 与参数类型是固定的 |
| `instagram/CallRecordPatch.kt:128` | instagram 457.0.0.55.73, instagram 459.1.0.56.68 | 同上（`removeSink`） |
| `instagram/CallRecordRecorder.kt:315` | instagram 457.0.0.55.73, instagram 459.1.0.56.68 | 助手 `topmost(type, name, vararg parameters)`：名称与参数类型都是参数 |
| `instagram/InstagramVersions.kt:21` | instagram 457.0.0.55.73, instagram 459.1.0.56.68 | 参数 `legacy` 来自调用方（`"A1D"` / `"A1k"` 等字面量），接收者是扩展接收者 |
| `instagram/StoryDownloadMediaSaver.kt:38` | instagram 457.0.0.55.73, instagram 459.1.0.56.68 | 助手 `IgxReflect.classOrNull(loader, name)`：类名是参数 |
| `instagram/StoryDownloadMediaSaver.kt:44` | instagram 457.0.0.55.73, instagram 459.1.0.56.68 | 助手 `IgxReflect.field(cls, name)`：名称是参数 |
| `instagram/StoryDownloadMediaSaver.kt:47` | instagram 457.0.0.55.73, instagram 459.1.0.56.68 | 助手 `IgxReflect.method(cls, name, vararg)`：名称与参数类型都是参数 |
| `pixiv/PixivHistoryPatch.kt:225` | pixiv 6.205.0 | 助手 `readField(target, name)`：名称是参数，接收者沿父类链循环 |
| `pixiv/PixivViewerHelper.kt:592` | pixiv 6.205.0 | 助手 `getFieldValue(target, fieldName)`：名称是参数，接收者沿父类链循环 |
| `threads/ThreadsSaveMediaSaver.kt:49` | threads 450.0.0.51.78 | 助手 `ThreadsReflect.classOrNull(loader, name)`：类名是参数 |
| `threads/ThreadsSaveMediaSaver.kt:55` | threads 450.0.0.51.78 | 助手 `ThreadsReflect.field(cls, name)`：名称是参数 |
| `twitch/TwitchHook.kt:45` | twitch 32.2.0 | 局部助手 `field(name, type)`：名称是参数。调用点传入的 4 个字段名已被专项测试断言（见 §3） |
| `twitch/TwitchInterfacePatches.kt:10` | twitch 32.2.0 | 助手 `twitchFlagConstructor(owner, vararg flags)`：类名是参数 |
| `shared/Reflection.kt:16` | wikipedia 50625-r-2026-12-14 | 助手 `findField(type, name)`：名称是参数，沿父类链循环 |

## 5. 剩余待审逐条清单

共 79 条（78 个源码位置），106 次引用。

| 状态 | 站点 | 调用 | 宿主版本 | 说明 |
|---|---|---|---|---|
| `dynamic-name` | `io/github/nexalloy/morphe/youtube/layout/hide/ambientmode/Patch.kt:297` | `rendererClass.getDeclaredField(?)` | youtube 21.45.82 | 字段名来自 SharedPreferences 缓存串 `styleMetadata.split('|')`，升级不会改变来源，但值本身不在源码里 |
| `dynamic-name` | `io/github/nexalloy/morphe/youtube/layout/hide/ambientmode/Patch.kt:299` | `rendererClass.getDeclaredField(?)` | youtube 21.45.82 | 同上（`styleName`） |
| `partial` | `io/github/nexalloy/revanced/twitch/TwitchAnalyticsPatch.kt:37` | `crashlytics.getDeclaredMethod(setCrashlyticsCollectionEnabled) -> Lcom/google/firebase/crashlytics/FirebaseCrashlytics;->setCrashlyticsCollectionEnabled(Ljava/lang/Boolean;)V, Lcom/google/firebase/crashlytics/FirebaseCrashlytics;->setCrashlyticsCollectionEnabled(Z)V` | twitch 32.2.0 | 两个重载（`(Z)V` 与 `(Ljava/lang/Boolean;)V`）都是候选且都存在于 DEX；参数类型来自 `listOf(...).map{}`，审计器无法判定运行时取哪一个 |
| `partial-parameter` | `io/github/nexalloy/morphe/reddit/layout/volumekeys/VolumeKeyNavigationPatch.kt:137` | `clazz.getDeclaredMethod(subList)` | reddit 2026.39.1 | 部分调用点已解析并验证（`ArrayList` / `LinkedList` 等），其余调用点来自运行时列表，因此保留 `partial-parameter` |
| `partial-parameter` | `io/github/nexalloy/revanced/facebook/ad/FacebookAdFilter.kt:14` | `edgeType.getMethod(getCachedVirtualModel)` | facebook 588.0.0.42.55, facebook 591.1.0.61.56 | `Facebook588FingerprintTest.kt:42-44` 断言 588 上存在 `getCachedVirtualModel(I)`；**591 没有对应测试** |
| `runtime-class` | `io/github/nexalloy/morphe/music/misc/spoof/SpoofVideoStreamsPatch.kt:124` | `javaClass.getMethod(toByteArray)` | music 9.46.51 | 接收者是运行时 `javaClass`（或由它派生的局部变量），静态无法确定宿主类；方法名与参数类型在源码里是固定的 |
| `runtime-class` | `io/github/nexalloy/morphe/reddit/layout/viewedposts/HideViewedPostsPatch.kt:108` | `javaClass.getMethod(isIncognito)` | reddit 2026.39.1 | 接收者是运行时 `javaClass`（或由它派生的局部变量），静态无法确定宿主类；方法名与参数类型在源码里是固定的 |
| `runtime-class` | `io/github/nexalloy/morphe/reddit/misc/downloadlocation/DownloadLocationPatch.kt:70` | `javaClass.getMethod(getSource)` | reddit 2026.39.1 | 接收者是运行时 `javaClass`（或由它派生的局部变量），静态无法确定宿主类；方法名与参数类型在源码里是固定的 |
| `runtime-class` | `io/github/nexalloy/morphe/reddit/misc/downloadlocation/DownloadLocationPatch.kt:73` | `javaClass.getMethod(getUrl)` | reddit 2026.39.1 | 接收者是运行时 `javaClass`（或由它派生的局部变量），静态无法确定宿主类；方法名与参数类型在源码里是固定的 |
| `runtime-class` | `io/github/nexalloy/morphe/reddit/misc/downloadlocation/DownloadLocationPatch.kt:90` | `javaClass.getMethod(getUrl)` | reddit 2026.39.1 | 接收者是运行时 `javaClass`（或由它派生的局部变量），静态无法确定宿主类；方法名与参数类型在源码里是固定的 |
| `runtime-class` | `io/github/nexalloy/morphe/reddit/misc/downloads/DownloadAllFromGalleryPatch.kt:46` | `javaClass.getMethod(getUrl)` | reddit 2026.39.1 | 接收者是运行时 `javaClass`（或由它派生的局部变量），静态无法确定宿主类；方法名与参数类型在源码里是固定的 |
| `runtime-class` | `io/github/nexalloy/morphe/reddit/misc/trackers/DisableTrackersPatch.kt:76` | `pmClass.getMethod(getApplicationInfo)` | reddit 2026.39.1 | 接收者是运行时 `javaClass`（或由它派生的局部变量），静态无法确定宿主类；方法名与参数类型在源码里是固定的 |
| `runtime-class` | `io/github/nexalloy/morphe/reddit/misc/trackers/DisableTrackersPatch.kt:92` | `pmClass.getMethod(getApplicationInfo)` | reddit 2026.39.1 | 接收者是运行时 `javaClass`（或由它派生的局部变量），静态无法确定宿主类；方法名与参数类型在源码里是固定的 |
| `runtime-class` | `io/github/nexalloy/morphe/youtube/layout/captions/language/CaptionBridge.kt:172` | `javaClass.getMethod(?)` | youtube 21.45.82 | 接收者是运行时 `javaClass`（或由它派生的局部变量），静态无法确定宿主类；方法名与参数类型在源码里是固定的 |
| `runtime-class` | `io/github/nexalloy/morphe/youtube/layout/captions/language/CaptionCookiesPatch.kt:54` | `javaClass.getMethod(addHeader)` | youtube 21.45.82 | 接收者是运行时 `javaClass`（或由它派生的局部变量），静态无法确定宿主类；方法名与参数类型在源码里是固定的 |
| `runtime-class` | `io/github/nexalloy/morphe/youtube/video/quality/RememberVideoQualityPatch.kt:123` | `javaClass.getMethod(getDefaultInstance)` | youtube 21.45.82 | 接收者是运行时 `javaClass`（或由它派生的局部变量），静态无法确定宿主类；方法名与参数类型在源码里是固定的 |
| `runtime-class` | `io/github/nexalloy/revanced/facebook/ad/HideAdsPatch.kt:136` | `type.getMethod(hasKey)` | facebook 588.0.0.42.55, facebook 591.1.0.61.56 | 接收者是运行时 `javaClass`（或由它派生的局部变量），静态无法确定宿主类；方法名与参数类型在源码里是固定的 |
| `runtime-class` | `io/github/nexalloy/revanced/facebook/ad/HideAdsPatch.kt:137` | `type.getMethod(getString)` | facebook 588.0.0.42.55, facebook 591.1.0.61.56 | 接收者是运行时 `javaClass`（或由它派生的局部变量），静态无法确定宿主类；方法名与参数类型在源码里是固定的 |
| `runtime-class` | `io/github/nexalloy/revanced/facebook/download/FacebookMediaModels.kt:85` | `javaClass.getMethod(getMedia)` | facebook 588.0.0.42.55, facebook 591.1.0.61.56 | 接收者是运行时 `javaClass`（或由它派生的局部变量），静态无法确定宿主类；方法名与参数类型在源码里是固定的 |
| `runtime-class` | `io/github/nexalloy/revanced/facebook/download/FacebookSheetRows.kt:41` | `javaClass.getMethod(add)` | facebook 588.0.0.42.55, facebook 591.1.0.61.56 | 接收者是运行时 `javaClass`（或由它派生的局部变量），静态无法确定宿主类；方法名与参数类型在源码里是固定的 |
| `runtime-class` | `io/github/nexalloy/revanced/instagram/AdsInboxSuggestionsPatch.kt:104` | `javaClass.getMethod(getName)` | instagram 457.0.0.55.73, instagram 459.1.0.56.68 | 接收者是运行时 `javaClass`（或由它派生的局部变量），静态无法确定宿主类；方法名与参数类型在源码里是固定的 |
| `runtime-class` | `io/github/nexalloy/revanced/instagram/AdsReelsSuggestionsPatch.kt:162` | `javaClass.getMethod(?)` | instagram 457.0.0.55.73, instagram 459.1.0.56.68 | 接收者是运行时 `javaClass`（或由它派生的局部变量），静态无法确定宿主类；方法名与参数类型在源码里是固定的 |
| `runtime-class` | `io/github/nexalloy/revanced/instagram/AdsReelsSuggestionsPatch.kt:164` | `javaClass.getDeclaredField(A0e)` | instagram 457.0.0.55.73, instagram 459.1.0.56.68 | 接收者是运行时 `javaClass`（或由它派生的局部变量），静态无法确定宿主类；方法名与参数类型在源码里是固定的 |
| `runtime-class` | `io/github/nexalloy/revanced/instagram/CallRecordRecorder.kt:353` | `javaClass.getField(?)` | instagram 457.0.0.55.73, instagram 459.1.0.56.68 | 字段名是参数 `name`，接收者是运行时 `javaClass` |
| `runtime-class` | `io/github/nexalloy/revanced/pixiv/PixivDownloaderHelper.kt:1004` | `javaClass.getMethod(f0)` | pixiv 6.205.0 | 接收者是运行时 `javaClass`（或由它派生的局部变量），静态无法确定宿主类；方法名与参数类型在源码里是固定的 |
| `runtime-class` | `io/github/nexalloy/revanced/pixiv/PixivDownloaderHelper.kt:201` | `javaClass.getMethod(getMenu)` | pixiv 6.205.0 | 接收者是运行时 `javaClass`（或由它派生的局部变量），静态无法确定宿主类；方法名与参数类型在源码里是固定的 |
| `runtime-class` | `io/github/nexalloy/revanced/pixiv/PixivDownloaderHelper.kt:993` | `javaClass.getMethod(getId)` | pixiv 6.205.0 | 接收者是运行时 `javaClass`（或由它派生的局部变量），静态无法确定宿主类；方法名与参数类型在源码里是固定的 |
| `runtime-class` | `io/github/nexalloy/revanced/pixiv/PixivDownloaderHelper.kt:999` | `javaClass.getMethod(getTitle)` | pixiv 6.205.0 | 接收者是运行时 `javaClass`（或由它派生的局部变量），静态无法确定宿主类；方法名与参数类型在源码里是固定的 |
| `runtime-class` | `io/github/nexalloy/revanced/pixiv/PixivHistoryPatch.kt:218` | `javaClass.getMethod(?)` | pixiv 6.205.0 | 接收者是运行时 `javaClass`（或由它派生的局部变量），静态无法确定宿主类；方法名与参数类型在源码里是固定的 |
| `runtime-class` | `io/github/nexalloy/revanced/pixiv/PixivNovelCopyHelper.kt:384` | `javaClass.getMethod(getTitle)` | pixiv 6.205.0 | 接收者是运行时 `javaClass`（或由它派生的局部变量），静态无法确定宿主类；方法名与参数类型在源码里是固定的 |
| `runtime-class` | `io/github/nexalloy/revanced/pixiv/PixivViewerHelper.kt:292` | `javaClass.getMethod(f)` | pixiv 6.205.0 | 接收者是运行时 `javaClass`（或由它派生的局部变量），静态无法确定宿主类；方法名与参数类型在源码里是固定的 |
| `runtime-class` | `io/github/nexalloy/revanced/pixiv/PixivViewerHelper.kt:301` | `javaClass.getMethod(d)` | pixiv 6.205.0 | 接收者是运行时 `javaClass`（或由它派生的局部变量），静态无法确定宿主类；方法名与参数类型在源码里是固定的 |
| `runtime-class` | `io/github/nexalloy/revanced/pixiv/PixivViewerHelper.kt:493` | `javaClass.getMethod(a)` | pixiv 6.205.0 | 接收者是运行时 `javaClass`（或由它派生的局部变量），静态无法确定宿主类；方法名与参数类型在源码里是固定的 |
| `runtime-class` | `io/github/nexalloy/revanced/pixiv/PixivViewerHelper.kt:542` | `javaClass.getMethod(getDrawable)` | pixiv 6.205.0 | 接收者是运行时 `javaClass`（或由它派生的局部变量），静态无法确定宿主类；方法名与参数类型在源码里是固定的 |
| `runtime-class` | `io/github/nexalloy/revanced/quora/QuoraTelemetryPatches.kt:105` | `javaClass.getMethod(cancelUniqueWork)` | quora 3.2.47 | 接收者是运行时 `javaClass`（或由它派生的局部变量），静态无法确定宿主类；方法名与参数类型在源码里是固定的 |
| `runtime-class` | `io/github/nexalloy/revanced/sudoku/ads/instantrewards/SudokuInstantRewardsPatch.kt:57` | `javaClass.getMethod(?)` | sudoku 5.87.0 | 接收者是运行时 `javaClass`（或由它派生的局部变量），静态无法确定宿主类；方法名与参数类型在源码里是固定的 |
| `unknown-owner` | `io/github/nexalloy/morphe/music/interaction/crossfade/CrossfadePatch.kt:215` | `findClass(?)` | music 9.46.51 | 类名来自常量描述符，经 `removePrefix("L")…replace('/',".")` 变换，审计器不跟踪字符串变换 |
| `unknown-owner` | `io/github/nexalloy/morphe/music/interaction/crossfade/CrossfadePatch.kt:292` | `runnableClass.getDeclaredMethod(run)` | music 9.46.51 | 方法名 `run` 是字面量；宿主类 `runnableClass` 来自上一段的结构化筛选 |
| `unknown-owner` | `io/github/nexalloy/morphe/music/layout/hide/settingsmenu/HideSettingsMenuFilterPatch.kt:133` | `clazz.getDeclaredMethod(getPreferenceScreen)` | music 9.46.51 | 方法名 `getPreferenceScreen` 是字面量；宿主类沿 `fragment.javaClass` 的父类链循环 |
| `unknown-owner` | `io/github/nexalloy/morphe/reddit/interaction/media/MediaViewerAppearancePatches.kt:54` | `getField(LEGACY_GRADIENT)` | reddit 2026.39.1 | 字段名 `LEGACY_GRADIENT` 是字面量；宿主类是 `chrome.parameterTypes[styleIndex]`，下标由运行时计算 |
| `unknown-owner` | `io/github/nexalloy/morphe/reddit/layout/hide/HideSearchAndShelvesPatches.kt:60` | `section.getDeclaredMethod(?)` | reddit 2026.39.1 | 方法名与参数类型取自 `section.interfaces.single()` 的唯一 void 方法（运行时取名），宿主类是该接口的实现类 |
| `unknown-owner` | `io/github/nexalloy/morphe/reddit/layout/upsell/HidePremiumUpsellsPatch.kt:68` | `loadClass(?)` | reddit 2026.39.1 | 类名来自 `rowClassNames` 列表（源码常量列表），审计器未把该列表展开到这一行 |
| `unknown-owner` | `io/github/nexalloy/morphe/youtube/layout/hide/ambientmode/Patch.kt:191` | `rippleField.type.getMethod(draw)` | youtube 21.45.82 | 方法名 `draw` 与参数类型都是字面量；宿主类是 `rippleField.type`（扫描出的字段类型） |
| `unknown-owner` | `io/github/nexalloy/morphe/youtube/layout/hide/relatedvideos/HideRelatedVideosPatch.kt:69` | `getDeclaredField(a)` | youtube 21.45.82 | 字段名 `a` 是字面量；宿主类是扩展函数接收者 `Class<*>`（protobuf 生成类的静态字段） |
| `unknown-owner` | `io/github/nexalloy/revanced/facebook/download/FacebookPostPhotoMenu.kt:24` | `props.getField(A01)` | facebook 588.0.0.42.55, facebook 591.1.0.61.56 | 字段名 `A01` 是字面量；宿主类是 `builders.first().parameterTypes[2]`（`builders` 来自 `::postPhotoMenus`）。专项测试断言的是 `feedVideoMenus` 的同类参数，**不是同一个查询** |
| `unknown-owner` | `io/github/nexalloy/revanced/instagram/InstagramVersions.kt:20` | `this.getDeclaredMethod(Bu7)` | instagram 457.0.0.55.73, instagram 459.1.0.56.68 | `Bu7` 是字面量，宿主类是扩展函数接收者 `Class<*>`。459 已被专项测试断言（见 §3），457 未覆盖 |
| `unknown-owner` | `io/github/nexalloy/revanced/instagram/InstagramVersions.kt:24` | `this.getDeclaredMethod(A3C)` | instagram 457.0.0.55.73, instagram 459.1.0.56.68 | `A3C` 是字面量（legacy 分支），宿主类是扩展接收者；**没有任何专项测试覆盖** |
| `unknown-owner` | `io/github/nexalloy/revanced/instagram/InstagramVersions.kt:24` | `this.getDeclaredMethod(Bu7)` | instagram 457.0.0.55.73, instagram 459.1.0.56.68 | `Bu7` 是字面量（modern 分支），宿主类是扩展接收者；459 已被专项测试断言 |
| `unknown-owner` | `io/github/nexalloy/revanced/instagram/StoryUploadQualityPatch.kt:116` | `owner.getDeclaredField(A02)` | instagram 457.0.0.55.73, instagram 459.1.0.56.68 | 字段名是常量 `STORY_UPLOAD_SHARE_TYPE_FIELD`；宿主类来自 `checkMethod.declaringClass`（指纹成员），审计器无法把指纹结果接到这里 |
| `unknown-owner` | `io/github/nexalloy/revanced/instagram/StoryUploadQualityPatch.kt:118` | `paramsType.getDeclaredField(A02)` | instagram 457.0.0.55.73, instagram 459.1.0.56.68 | 字段名是常量；宿主类来自 `bitrateSetter.parameterTypes.single()` |
| `unknown-owner` | `io/github/nexalloy/revanced/instagram/StoryUploadQualityPatch.kt:120` | `paramsClass.getDeclaredField(A01)` | instagram 457.0.0.55.73, instagram 459.1.0.56.68 | 字段名是常量 `STORY_UPLOAD_BITRATE_FIELD_A`；宿主类是上一行字段的类型 |
| `unknown-owner` | `io/github/nexalloy/revanced/instagram/StoryUploadQualityPatch.kt:121` | `paramsClass.getDeclaredField(A04)` | instagram 457.0.0.55.73, instagram 459.1.0.56.68 | 字段名是常量 `STORY_UPLOAD_BITRATE_FIELD_B`；宿主类同上 |
| `unknown-owner` | `io/github/nexalloy/revanced/instagram/VoiceMessageReads.kt:74` | `audioModelStep.returnType.getDeclaredField(A08)` | instagram 457.0.0.55.73 | 字段名 `A08` 是字面量；宿主类是 `audioModelStep.returnType`（扫描出的方法返回类型）。仅 457 出现 |
| `unknown-owner` | `io/github/nexalloy/revanced/meta/download/DownloadMediaPatch.kt:236` | `forName(?)` | instagram 457.0.0.55.73, instagram 459.1.0.56.68 | 类名由 `mediaIdMethod.declaringClass.name` 与版本常量二选一（`X.02wn` / `X.02uq`）；`mediaIdMethod` 是类属性，审计器取不到绑定 |
| `unknown-owner` | `io/github/nexalloy/revanced/meta/download/DownloadMediaPatch.kt:242` | `authClass.getDeclaredMethod(A04)` | instagram 457.0.0.55.73, instagram 459.1.0.56.68 | 方法名 `A04` 是字面量；宿主类是上一行的 `authClass` |
| `unknown-owner` | `io/github/nexalloy/revanced/pixiv/PixivAiFlaggerPatch.kt:67` | `current.getDeclaredField(?)` | pixiv 6.205.0 | 字段名来自 `arrayOf("illustAiType", "x")`，宿主类沿父类链循环；两个候选名都在源码里，但接收者类型只有运行时才知道 |
| `unknown-owner` | `io/github/nexalloy/revanced/pixiv/PixivDownloaderHelper.kt:1128` | `current.getDeclaredField(?)` | pixiv 6.205.0 | 字段名来自调用方传入的 `names` 列表，宿主类沿父类链循环 |
| `unknown-owner` | `io/github/nexalloy/revanced/threads/ThreadsAnalyticsPatch.kt:114` | `settings.declaringClass.getDeclaredField(A0S)` | threads 450.0.0.51.78 | 字段名是常量 `THREADS_ANALYTICS_MQTT_ENDPOINT_FIELD`；宿主类是 `settings.declaringClass` |
| `unknown-owner` | `io/github/nexalloy/revanced/twitch/TwitchHook.kt:50` | `generatedEvents.type.getDeclaredMethod(emitOnAdComplete)` | twitch 32.2.0 | `Twitch322FingerprintTest.kt:53-56` 断言了 `generatedEvents` 的字段类型，以及其 emitter 类上无参、非静态的 `emitOnAdComplete` |
| `unknown-owner` | `io/github/nexalloy/revanced/twitch/TwitchHook.kt:52` | `legacyEvents.type.getDeclaredMethod(emitAdComplete)` | twitch 32.2.0 | `Twitch322FingerprintTest.kt:53-56` 断言了 `legacyEvents` 的字段类型与 `emitAdComplete`（无参、非静态） |
| `unknown-owner` | `io/github/nexalloy/revanced/twitch/TwitchInterfacePatches.kt:89` | `status.getDeclaredField(DISABLED)` | twitch 32.2.0 | 字段名 `DISABLED` 是字面量；宿主类是 `header.parameterTypes[1]`，`header` 来自构造器谓词选择 |
| `unknown-owner` | `io/github/nexalloy/revanced/twitch/TwitchInterfacePatches.kt:90` | `status.getDeclaredField(SUBSCRIBED)` | twitch 32.2.0 | 字段名 `SUBSCRIBED` 是字面量；宿主类同上 |
| `unresolved-parameter` | `io/github/nexalloy/morphe/music/misc/album/PlayAlbumSongsPatch.kt:104` | `PlayAlbumSongsPatch::class.java.getDeclaredMethod(?)` | music 9.46.51 | 助手 `extensionMethod(name, vararg)`：名称与参数类型都来自调用方，站点本身不可静态解析；其调用点是补丁运行时填充的 smali 桩 |
| `unresolved-parameter` | `io/github/nexalloy/revanced/facebook/download/FacebookVersions.kt:42` | `manager.getMethod(?)` | facebook 588.0.0.42.55, facebook 591.1.0.61.56 | 参数 `fallbackName` 来自调用方；仅在结构化筛选失败时走到这一行 |
| `unresolved-parameter` | `io/github/nexalloy/revanced/imdb/shared/ImdbMethodLookup.kt:21` | `loadClass(?)` | imdb 9.3.7.109370600 | 助手 `imdbMethod(className, methodName)`：类名与方法名都是参数 |
| `unresolved-parameter` | `io/github/nexalloy/revanced/instagram/CallRecordPatch.kt:127` | `audioApiClass.getMethod(addSink)` | instagram 457.0.0.55.73, instagram 459.1.0.56.68 | 接收者 `audioApiClass` 是 `resolve(...)` 的参数，调用方传入 `Class.forName(AUDIO_API_PROXY…)`；该成员函数与其它文件的同名声明冲突，审计器按"不猜"原则放弃传播。方法名 `addSink` 与参数类型是固定的 |
| `unresolved-parameter` | `io/github/nexalloy/revanced/instagram/CallRecordPatch.kt:128` | `audioApiClass.getMethod(removeSink)` | instagram 457.0.0.55.73, instagram 459.1.0.56.68 | 同上（`removeSink`） |
| `unresolved-parameter` | `io/github/nexalloy/revanced/instagram/CallRecordRecorder.kt:315` | `at.getDeclaredMethod(?)` | instagram 457.0.0.55.73, instagram 459.1.0.56.68 | 助手 `topmost(type, name, vararg parameters)`：名称与参数类型都是参数 |
| `unresolved-parameter` | `io/github/nexalloy/revanced/instagram/InstagramVersions.kt:21` | `this.getDeclaredMethod(?)` | instagram 457.0.0.55.73, instagram 459.1.0.56.68 | 参数 `legacy` 来自调用方（`"A1D"` / `"A1k"` 等字面量），接收者是扩展接收者 |
| `unresolved-parameter` | `io/github/nexalloy/revanced/instagram/StoryDownloadMediaSaver.kt:38` | `forName(?)` | instagram 457.0.0.55.73, instagram 459.1.0.56.68 | 助手 `IgxReflect.classOrNull(loader, name)`：类名是参数 |
| `unresolved-parameter` | `io/github/nexalloy/revanced/instagram/StoryDownloadMediaSaver.kt:44` | `cls.getDeclaredField(?)` | instagram 457.0.0.55.73, instagram 459.1.0.56.68 | 助手 `IgxReflect.field(cls, name)`：名称是参数 |
| `unresolved-parameter` | `io/github/nexalloy/revanced/instagram/StoryDownloadMediaSaver.kt:47` | `cls.getDeclaredMethod(?)` | instagram 457.0.0.55.73, instagram 459.1.0.56.68 | 助手 `IgxReflect.method(cls, name, vararg)`：名称与参数类型都是参数 |
| `unresolved-parameter` | `io/github/nexalloy/revanced/pixiv/PixivHistoryPatch.kt:225` | `clazz.getDeclaredField(?)` | pixiv 6.205.0 | 助手 `readField(target, name)`：名称是参数，接收者沿父类链循环 |
| `unresolved-parameter` | `io/github/nexalloy/revanced/pixiv/PixivViewerHelper.kt:592` | `clazz.getDeclaredField(?)` | pixiv 6.205.0 | 助手 `getFieldValue(target, fieldName)`：名称是参数，接收者沿父类链循环 |
| `unresolved-parameter` | `io/github/nexalloy/revanced/threads/ThreadsSaveMediaSaver.kt:49` | `forName(?)` | threads 450.0.0.51.78 | 助手 `ThreadsReflect.classOrNull(loader, name)`：类名是参数 |
| `unresolved-parameter` | `io/github/nexalloy/revanced/threads/ThreadsSaveMediaSaver.kt:55` | `cls.getDeclaredField(?)` | threads 450.0.0.51.78 | 助手 `ThreadsReflect.field(cls, name)`：名称是参数 |
| `unresolved-parameter` | `io/github/nexalloy/revanced/twitch/TwitchHook.kt:45` | `owner.getDeclaredField(?)` | twitch 32.2.0 | 局部助手 `field(name, type)`：名称是参数。调用点传入的 4 个字段名已被专项测试断言（见 §3） |
| `unresolved-parameter` | `io/github/nexalloy/revanced/twitch/TwitchInterfacePatches.kt:10` | `loadClass(?)` | twitch 32.2.0 | 助手 `twitchFlagConstructor(owner, vararg flags)`：类名是参数 |
| `unresolved-parameter` | `io/github/nexalloy/revanced/wikipedia/shared/Reflection.kt:16` | `current.getDeclaredField(?)` | wikipedia 50625-r-2026-12-14 | 助手 `findField(type, name)`：名称是参数，沿父类链循环 |

## 6. 本轮扫描器改动

- `AuditParameters`：声明正则接受**表达式体**（`= …`）与**缩进的局部/成员声明**；参数作用域改为按源码区间解析（`ParameterScope`），
  不再依赖"声明体必须以 `{` 开头"。嵌套声明只有在整个源码集合里**名字唯一**时才参与传播，避免把 `receiver.name(...)` 误认成它。
- `AuditParameters.references`：新增 `receiver?.let(::target)` 形式，把接收者作为第一个实参收集。
- `ReflectionCalls.type()`：`IgxReflect` / `ThreadsReflect` 的 `classOrNull(loader, …)` 与 `clazz(loader, …)` 一样按字面量解析类名。
- `ReflectionCalls.binding()`：作用域里找不到时，回退到"包住当前偏移量的声明参数"。
- 结果：Instagram 6 个站点（12 次引用）从 `unresolved-parameter` 变成 `member`（对照宿主 DEX 校验通过）：
  `AdsExploreGridPatch.kt:136/137/138`（`X.086M` / `X.09D1` 上的 `A06`/`A09`/`A0A`）、
  `ProfilePictureSavePatch.kt:144/145/146`（`ProfilePicUrlInfo` 与 `ImageUrl` 上的 `getUrl`/`getWidth`/`getHeight`）。
- 新增状态 `partial-parameter`：`VolumeKeyNavigationPatch.kt:137` 与 `FacebookAdFilter.kt:14` 现在会同时显示"已验证的候选"和"仍未解析的调用点"。
- 新增回归测试 2 个（`propagatesThroughExpressionBodiesAndMethodReferences`、`ignoresNestedDeclarationsThatShareAName`），`ReflectionCallsTest` 共 26 个全绿。
- 与上一版对比：**没有新增待审站点，没有回归**。

## 7. 验证记录

| 命令 | 结果 |
|---|---|
| `:app:testDebugUnitTest --tests "*ReflectionCallsTest"` | 26 通过 / 0 跳过 |
| `:app:testDebugUnitTest --tests "*ReflectionNameAuditTest" -Pnexalloy.reflectionAuditApps=all` | BUILD SUCCESSFUL（21 APK） |
| `:app:testDebugUnitTest -Pnexalloy.skipApkTests=true` | BUILD SUCCESSFUL |
| `:app:checkFingerprintBaselines -Pnexalloy.fingerprintApps=all` | 18 个宿主 `added=0 missing=0 changed=0` |
| `python3 tools/check_test_skips.py` | `0 skipped test(s), allowed 0` |
| `python3 -m unittest discover -s tools -p 'test_*.py'` | 30 通过 |

以上全部是**离线验证**（源码扫描 + 宿主 DEX + 单元测试）。本次没有在设备上运行任何补丁。

## 8. 仍然无法静态解析、且本轮没有继续做的

- `DownloadMediaPatch.kt:236/242`：依赖类属性 `mediaIdMethod` 的 `declaringClass`，属性在另一个函数里赋值。
- `TwitchInterfacePatches.kt:89/90`：`header` 来自构造器谓词选择（`declaredConstructors.single { … }`），审计器不跟踪构造器返回值。
- `StoryUploadQualityPatch.kt:116-121`：宿主类来自指纹成员的 `declaringClass` / `parameterTypes.single()`，跨语句的类型传播尚未支持。
- `CallRecordPatch.kt:127/128`：`CallRecordSinkBindings.resolve` 与其它文件的同名声明冲突，按"不猜"原则放弃传播。
- `ambientmode/Patch.kt:297/299`：字段名来自 SharedPreferences 缓存串。
- 通用助手（`IgxReflect.*` / `ThreadsReflect.*` / `findField` / `topmost` / `imdbMethod` / `extensionMethod`）：
  站点本身不可解析；要覆盖它们，需要把"助手调用点"也纳入审计（当前审计器只认反射 API 调用）。

