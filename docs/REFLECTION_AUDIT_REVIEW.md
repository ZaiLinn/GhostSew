# 反射审计审核报告（缺陷修复轮）

> 数据来源：`app/build/reports/reflection/audit.txt`（每次运行审计都会重写，不入库）。
> 复现命令：`./gradlew --max-workers=2 :app:testDebugUnitTest --tests "*ReflectionNameAuditTest" -Pnexalloy.reflectionAuditApps=all`
> 覆盖：18 个宿主 / 21 个 APK（Google Photos 按要求跳过）。
> 本轮只改审计扫描器与测试，没有改任何生产 Hook，因此没有重新打包或真机验证。

## 1. 本轮结论

本轮修的是审计器自身的两处误判来源，并核对了 `partial-parameter` 与收集阶段的副作用；**当前 APK 上的扫描结果与修复前逐行一致，只有 Reddit 一处多解析出一个平台类**。也就是说，这一轮修的是潜在误判，不是新增 APK 覆盖。

| 口径 | 基线 `eb5f1929` | 修复前（本轮起点） | 当前 |
|---|---|---|---|
| 待审引用（条目 × 宿主版本） | 170 | 106 | **106** |
| 待审条目 | 126 | 79 | **79** |
| 源码位置 | 126 | 78 | **78** |
| 状态（引用级） | unknown-owner 107 / dynamic-name 63 | unknown-owner 36 / runtime-class 39 / unresolved-parameter 25 / partial-parameter 3 / dynamic-name 2 / partial 1 | 同左 |

- 170 次原始引用中 **105 次仍在待审列表**，**65 次已退出**：`member` 42、`class` 17、`inherited-sdk` 1（共 60 次经过宿主 DEX 或测试运行环境中的平台父类校验），`external` 3、`app-excluded` 2（共 5 次**没有校验成员存在性**）。
- 当前 106 次引用 = 105 次原始引用 + 1 次因 `partial` 纳入待审状态而新计入的引用（`TwitchAnalyticsPatch.kt:37`）。该行在旧审计里本来就存在，只是当时的待审状态集合不含 `partial`。
- 106 次引用**不等于“必须真机验证”**：
  - 6 次引用（分布在 5 个条目）有 APK 级专项测试断言，见 §3；这 5 个条目里另有 2 次引用不在专项测试的 APK 范围内；
  - 39 次（31 个条目）接收者是运行时 `javaClass`，离线无法确认，见 §4 R3；
  - 25 次（17 个条目）是通用助手或 String/可变参数来源，仍有自动化空间，见 §4 R4；
  - 4 次（3 个条目）候选不完整，需按候选逐个复核，见 §4 R5；
  - 38 次（28 个条目）是升级时真正需要人工复核的静态来源，见 §4 R1/R2。

## 2. 状态说明

上一版把 `external` / `app-excluded` / `optional` 与 `member` 混在一起统计成“完全解析”。本版按“是否校验了成员存在性”划分：

| 状态 | 是否校验成员 | 实际含义 |
|---|---|---|
| `member` | ✅ 是 | 在宿主 DEX 里按名称、参数类型与可见性匹配到成员（`AuditCall.accepts`），并且调用点的参数类型全部静态确定 |
| `class` | ✅ 仅类 | 只确认这个类在宿主 DEX 里存在（`loadClass` / `forName` / `findClass`），**不推断成员** |
| `inherited-sdk` | ✅ 是（有限） | `getMethod` 在本类里没有匹配时，通过**测试运行环境可访问的平台父类**匹配；不等于所有 Android 版本都成立 |
| `external` | ❌ 否 | 只按包名前缀分类（`android.` / `java.` / `javax.` / `dalvik.` / `app.morphe.*` / 模块自身）后直接返回，**不检查成员** |
| `app-excluded` / `version-excluded` / `skip-test` | ❌ 否 | 指纹被门控，该宿主或版本不适用，**不算验证** |
| `optional` | ❌ 否 | 调用点可容错（`runCatching` / `?.`），实际查询**未命中**：可能是类缺失、成员缺失或签名不匹配，三者不可区分 |
| `partial` | ⚠️ 部分 | 调用点参数类型未完全确定，匹配到**一个或多个候选**；不能说某个重载已完整验证，也不假设必然多候选 |
| `partial-parameter` | ⚠️ 部分 | 该形参的已知候选已逐个校验（以其自身记录的状态为准），但仍有调用点来源未解析，站点保留可见 |
| `runtime-class` | ❌ 否 | 接收者是运行时对象的 `javaClass`；这只说明**当前静态扫描器**无法确认，不代表其他离线方法无法验证 |
| `unresolved-parameter` | ❌ 否 | 扫描器尚未解析实参来源；**不代表源码一定没有固定实参** |
| `unknown-owner` | ❌ 否 | 无法确定接收类（成员名可能仍是固定字面量） |
| `dynamic-name` | ❌ 否 | 无法确定成员名称（接收类可能已解析） |
| `mismatch` / `missing-class` / `query-empty` / `ambiguous-constructor` / `query-error` | ❌ 错误 | 实际查询失败或候选不唯一；本轮审计中这些状态**没有出现在待审列表**，也没有被新逻辑隐藏 |

`imdbMethod` 的校验规则与其他调用不同：它只要求目标类里**按名称唯一**存在一个方法（`matches.singleOrNull()`），不校验参数与返回类型；本轮它没有出现在待审列表。

## 3. 已被专项测试覆盖的目标

下列条目在扫描器里仍是待审状态，但已有 APK 级专项测试断言。**专项覆盖不等于扫描器完整解析，也不等于所有动态来源都已验证**；这一节是附加属性，不参与 §4 的风险计数。

| 源码位置 | 反射调用 | 宿主版本 | 状态 | 专项覆盖 | 专项依据 |
|---|---|---|---|---|---|
| `InstagramVersions.kt:20` | `this.getDeclaredMethod(Bu7)` | instagram 457.0.0.55.73 | `unknown-owner` | ❌ 不在该测试的 APK 范围内 | InstagramCompatibilityTest.playerAndMediaBindingsOn459 断言 459 APK 上 `X.06ym` 与 `X.02gr` 存在 `Bu7(I)Ljava/lang/Object;` |
| `InstagramVersions.kt:20` | `this.getDeclaredMethod(Bu7)` | instagram 459.1.0.56.68 | `unknown-owner` | ✅ 已断言 | InstagramCompatibilityTest.playerAndMediaBindingsOn459 断言 459 APK 上 `X.06ym` 与 `X.02gr` 存在 `Bu7(I)Ljava/lang/Object;` |
| `InstagramVersions.kt:24` | `this.getDeclaredMethod(Bu7)` | instagram 457.0.0.55.73 | `unknown-owner` | ❌ 不在该测试的 APK 范围内 | InstagramCompatibilityTest.playerAndMediaBindingsOn459 断言 459 APK 上 `X.06ym` 与 `X.02gr` 存在 `Bu7(I)Ljava/lang/Object;` |
| `InstagramVersions.kt:24` | `this.getDeclaredMethod(Bu7)` | instagram 459.1.0.56.68 | `unknown-owner` | ✅ 已断言 | InstagramCompatibilityTest.playerAndMediaBindingsOn459 断言 459 APK 上 `X.06ym` 与 `X.02gr` 存在 `Bu7(I)Ljava/lang/Object;` |
| `TwitchHook.kt:50` | `generatedEvents.type.getDeclaredMethod(emitOnAdComplete)` | twitch 32.2.0 | `unknown-owner` | ✅ 已断言 | Twitch322FingerprintTest 断言 `generatedEvents` 字段类型，并断言该类上无参、非静态的 `emitOnAdComplete` 唯一存在 |
| `TwitchHook.kt:52` | `legacyEvents.type.getDeclaredMethod(emitAdComplete)` | twitch 32.2.0 | `unknown-owner` | ✅ 已断言 | Twitch322FingerprintTest 断言 `legacyEvents` 字段类型，并断言该类上无参、非静态的 `emitAdComplete` 唯一存在 |
| `FacebookAdFilter.kt:14` | `edgeType.getMethod(getCachedVirtualModel)` | facebook 588.0.0.42.55 | `partial-parameter` | ✅ 已断言 | Facebook588FingerprintTest（588 与 `facebook591AdHooks()` 共用同一 `verify(...)`，断言 `getCachedVirtualModel(I)Ljava/lang/Object;`） |
| `FacebookAdFilter.kt:14` | `edgeType.getMethod(getCachedVirtualModel)` | facebook 591.1.0.61.56 | `partial-parameter` | ✅ 已断言 | Facebook588FingerprintTest（588 与 `facebook591AdHooks()` 共用同一 `verify(...)`，断言 `getCachedVirtualModel(I)Ljava/lang/Object;`） |

- Facebook 588 与 591 **都**调用同一个 `verify(...)`（`Facebook588FingerprintTest.kt:16` 的 588 用例与 `facebook591AdHooks()`），两者都断言 `BaseModelWithTree` 上存在 `getCachedVirtualModel(I)Ljava/lang/Object;`。上一版写“591 未覆盖”是错的。
- `FacebookAdFilter.kt:14` 仍然保留 `partial-parameter`，因为 `edgeType` 还有一个调用点来源未解析；专项测试只覆盖了已解析的那个候选。
- `InstagramCompatibilityTest` 里带 `A3C` / `Bu7` 的 `private class Media` 是**测试替身**，不构成 APK 覆盖；真正的 APK 断言在 `playerAndMediaBindingsOn459`，只跑 459，所以 457 上的同两条引用仍然没有专项覆盖。

## 4. 宿主升级优先检查的风险

每个待审条目只有**一个**主风险分类；专项测试覆盖是附加属性（§3），不重复计数。完整逐条清单见 §6，编号与下表一致。

| 主风险 | 条目数 | 引用数 | 升级时必须做什么 |
|---|---|---|---|
| R1 成员名动态 | 2 | 2 | 名称由运行期算出，升级后无法靠静态比对发现，必须人工复核或真机确认 |
| R2 接收类未知 | 26 | 36 | 接收类来自未解析上游，升级后需重新确认目标类与成员 |
| R3 运行时类型 | 31 | 39 | 离线无法确认，只能靠专项测试或真机验证 |
| R4 参数来源未解析 | 17 | 25 | 多数是 String 形参或可变参数，仍有继续自动化的空间 |
| R5 候选不完整 | 3 | 4 | 按列出的候选逐个复核，不能当作已验证 |
| 合计 | 79 | 106 | |

## 5. 尚未自动验证的目标

- **R3 全部 31 个条目**：接收者是 `javaClass`，任何离线方法都无法确定具体类型，只能真机或专项测试确认。
- **R4 中 7 个助手实现内部的条目**（`ImdbMethodLookup.kt:21`、`StoryDownloadMediaSaver.kt:38/44/47`、`ThreadsSaveMediaSaver.kt:49/55`、`wikipedia/.../Reflection.kt:16`）：它们是通用反射助手的实现本身，调用点传的是字面量，扫描器目前不跟踪 String 形参。
- **R2 中的扩展接收者条目**（`HideRelatedVideosPatch.kt:69`、`InstagramVersions.kt:20/24`）：扫描器不绑定 `Class<*>` 扩展接收者。
- **R1 的 2 个条目**：字段名在运行期算出。

## 6. 完整逐条清单

共 **79 个条目 / 106 次引用**，与 `audit.txt` 的 `Review by source reference` 段逐条一致（78 个源码位置；`InstagramVersions.kt:24` 同一行有两个不同调用 `Bu7` 与 `A3C`，按调用分列两条）。

| # | 源码位置 | 反射调用 | 宿主版本 | 状态 | 主风险 | 尚未解析的原因 | 专项依据 | 升级需人工复核 | 需设备验证 |
|---|---|---|---|---|---|---|---|---|---|
| 1 | `io/github/nexalloy/morphe/youtube/layout/hide/ambientmode/Patch.kt:297` | `rendererClass.getDeclaredField(?)` | youtube 21.45.82 | `dynamic-name` | R1 成员名动态 | 字段名是运行期算出来的 `hasBitsName`，静态扫描拿不到具体名称。 | 无 | 是 | 建议 |
| 2 | `io/github/nexalloy/morphe/youtube/layout/hide/ambientmode/Patch.kt:299` | `rendererClass.getDeclaredField(?)` | youtube 21.45.82 | `dynamic-name` | R1 成员名动态 | 字段名是运行期算出来的 `styleName`，静态扫描拿不到具体名称。 | 无 | 是 | 建议 |
| 3 | `io/github/nexalloy/morphe/music/interaction/crossfade/CrossfadePatch.kt:215` | `findClass(?)` | music 9.46.51 | `unknown-owner` | R2 接收类未知 | 类名由描述符链 `removePrefix("L").removeSuffix(";").replace('/', '.')` 得到，扫描器不展开这类字符串运算。 | 无 | 是 | 建议 |
| 4 | `io/github/nexalloy/morphe/music/interaction/crossfade/CrossfadePatch.kt:292` | `runnableClass.getDeclaredMethod(run)` | music 9.46.51 | `unknown-owner` | R2 接收类未知 | `runnableClass` 就是上一行 `findClass(...)` 的结果，来源同上。 | 无 | 是 | 建议 |
| 5 | `io/github/nexalloy/morphe/music/layout/hide/settingsmenu/HideSettingsMenuFilterPatch.kt:133` | `clazz.getDeclaredMethod(getPreferenceScreen)` | music 9.46.51 | `unknown-owner` | R2 接收类未知 | `clazz` 在 `while (clazz != null)` 里逐级上溯到父类，静态扫描不知道命中的是哪一级。 | 无 | 是 | 建议 |
| 6 | `io/github/nexalloy/morphe/reddit/interaction/media/MediaViewerAppearancePatches.kt:54` | `getField(LEGACY_GRADIENT)` | reddit 2026.39.1 | `unknown-owner` | R2 接收类未知 | 接收类是 `chrome.parameterTypes[styleIndex]`，`styleIndex` 是运行期算出来的下标。 | 无 | 是 | 建议 |
| 7 | `io/github/nexalloy/morphe/reddit/layout/hide/HideSearchAndShelvesPatches.kt:60` | `section.getDeclaredMethod(?)` | reddit 2026.39.1 | `unknown-owner` | R2 接收类未知 | 方法名与参数都来自另一个未解析的方法 `abstractContent`。 | 无 | 是 | 建议 |
| 8 | `io/github/nexalloy/morphe/reddit/layout/upsell/HidePremiumUpsellsPatch.kt:68` | `loadClass(?)` | reddit 2026.39.1 | `unknown-owner` | R2 接收类未知 | 类名 `rowClassName` 是变量，静态扫描没有解析它的来源。 | 无 | 是 | 建议 |
| 9 | `io/github/nexalloy/morphe/youtube/layout/hide/ambientmode/Patch.kt:191` | `rippleField.type.getMethod(draw)` | youtube 21.45.82 | `unknown-owner` | R2 接收类未知 | 接收类来自未解析字段 `rippleField` 的类型。 | 无 | 是 | 建议 |
| 10 | `io/github/nexalloy/morphe/youtube/layout/hide/relatedvideos/HideRelatedVideosPatch.kt:69` | `getDeclaredField(a)` | youtube 21.45.82 | `unknown-owner` | R2 接收类未知 | 接收者是 `Class<*>` 扩展接收者（`private fun Class<*>.getDefaultProtoInstance()`），扫描器不绑定扩展接收者。 | 无 | 是 | 建议 |
| 11 | `io/github/nexalloy/revanced/facebook/download/FacebookPostPhotoMenu.kt:24` | `props.getField(A01)` | facebook 588.0.0.42.55、facebook 591.1.0.61.56 | `unknown-owner` | R2 接收类未知 | `props` 是 `builders.first().parameterTypes[2]`，来自未解析构造器的参数类型。 | 无 | 是 | 建议 |
| 12 | `io/github/nexalloy/revanced/instagram/InstagramVersions.kt:20` | `this.getDeclaredMethod(Bu7)` | instagram 457.0.0.55.73、instagram 459.1.0.56.68 | `unknown-owner` | R2 接收类未知 | 接收者是 `Class<*>` 扩展接收者（`igGetter`），扫描器不绑定扩展接收者。 | InstagramCompatibilityTest.playerAndMediaBindingsOn459 断言 459 APK 上 `X.06ym` 与 `X.02gr` 存在 `Bu7(I)Ljava/lang/Object;` | 是 | 建议（未被专项测试覆盖的版本） |
| 13 | `io/github/nexalloy/revanced/instagram/InstagramVersions.kt:24` | `this.getDeclaredMethod(A3C)` | instagram 457.0.0.55.73、instagram 459.1.0.56.68 | `unknown-owner` | R2 接收类未知 | 接收者是 `Class<*>` 扩展接收者（`imageInfoGetter`）；`InstagramCompatibilityTest` 里的 `A3C` 是测试替身，不是 APK 覆盖。 | 无 | 是 | 建议 |
| 14 | `io/github/nexalloy/revanced/instagram/InstagramVersions.kt:24` | `this.getDeclaredMethod(Bu7)` | instagram 457.0.0.55.73、instagram 459.1.0.56.68 | `unknown-owner` | R2 接收类未知 | 接收者是 `Class<*>` 扩展接收者（`imageInfoGetter`），扫描器不绑定扩展接收者。 | InstagramCompatibilityTest.playerAndMediaBindingsOn459 断言 459 APK 上 `X.06ym` 与 `X.02gr` 存在 `Bu7(I)Ljava/lang/Object;` | 是 | 建议（未被专项测试覆盖的版本） |
| 15 | `io/github/nexalloy/revanced/instagram/StoryUploadQualityPatch.kt:116` | `owner.getDeclaredField(A02)` | instagram 457.0.0.55.73、instagram 459.1.0.56.68 | `unknown-owner` | R2 接收类未知 | `owner` 是 `checkMethod.declaringClass`，来自未解析方法。 | 无 | 是 | 建议 |
| 16 | `io/github/nexalloy/revanced/instagram/StoryUploadQualityPatch.kt:118` | `paramsType.getDeclaredField(A02)` | instagram 457.0.0.55.73、instagram 459.1.0.56.68 | `unknown-owner` | R2 接收类未知 | `paramsType` 是 `bitrateSetter.parameterTypes.single()`。 | 无 | 是 | 建议 |
| 17 | `io/github/nexalloy/revanced/instagram/StoryUploadQualityPatch.kt:120` | `paramsClass.getDeclaredField(A01)` | instagram 457.0.0.55.73、instagram 459.1.0.56.68 | `unknown-owner` | R2 接收类未知 | `paramsClass` 是 `paramsField.type`，来自未解析字段。 | 无 | 是 | 建议 |
| 18 | `io/github/nexalloy/revanced/instagram/StoryUploadQualityPatch.kt:121` | `paramsClass.getDeclaredField(A04)` | instagram 457.0.0.55.73、instagram 459.1.0.56.68 | `unknown-owner` | R2 接收类未知 | `paramsClass` 是 `paramsField.type`，来自未解析字段。 | 无 | 是 | 建议 |
| 19 | `io/github/nexalloy/revanced/instagram/VoiceMessageReads.kt:74` | `audioModelStep.returnType.getDeclaredField(A08)` | instagram 457.0.0.55.73 | `unknown-owner` | R2 接收类未知 | 接收类来自未解析方法 `audioModelStep` 的返回类型（仅 457 列出）。 | 无 | 是 | 建议 |
| 20 | `io/github/nexalloy/revanced/meta/download/DownloadMediaPatch.kt:236` | `forName(?)` | instagram 457.0.0.55.73、instagram 459.1.0.56.68 | `unknown-owner` | R2 接收类未知 | 类名由运行期 `mediaIdMethod.declaringClass.name` 决定。 | 无 | 是 | 建议 |
| 21 | `io/github/nexalloy/revanced/meta/download/DownloadMediaPatch.kt:242` | `authClass.getDeclaredMethod(A04)` | instagram 457.0.0.55.73、instagram 459.1.0.56.68 | `unknown-owner` | R2 接收类未知 | `authClass` 就是上一行 `Class.forName(...)` 的结果。 | 无 | 是 | 建议 |
| 22 | `io/github/nexalloy/revanced/pixiv/PixivAiFlaggerPatch.kt:67` | `current.getDeclaredField(?)` | pixiv 6.205.0 | `unknown-owner` | R2 接收类未知 | 字段名来自 `arrayOf("illustAiType", "x")` 循环，接收者 `current` 未解析。 | 无 | 是 | 建议 |
| 23 | `io/github/nexalloy/revanced/pixiv/PixivDownloaderHelper.kt:1128` | `current.getDeclaredField(?)` | pixiv 6.205.0 | `unknown-owner` | R2 接收类未知 | 字段名来自 `names` 循环，接收者 `current` 未解析。 | 无 | 是 | 建议 |
| 24 | `io/github/nexalloy/revanced/threads/ThreadsAnalyticsPatch.kt:114` | `settings.declaringClass.getDeclaredField(A0S)` | threads 450.0.0.51.78 | `unknown-owner` | R2 接收类未知 | 接收类来自未解析字段 `settings` 的声明类。 | 无 | 是 | 建议 |
| 25 | `io/github/nexalloy/revanced/twitch/TwitchHook.kt:50` | `generatedEvents.type.getDeclaredMethod(emitOnAdComplete)` | twitch 32.2.0 | `unknown-owner` | R2 接收类未知 | `generatedEvents` 由运行期 `field(...)` 助手取回，扫描器拿不到它的类型。 | Twitch322FingerprintTest 断言 `generatedEvents` 字段类型，并断言该类上无参、非静态的 `emitOnAdComplete` 唯一存在 | 是 | 否 |
| 26 | `io/github/nexalloy/revanced/twitch/TwitchHook.kt:52` | `legacyEvents.type.getDeclaredMethod(emitAdComplete)` | twitch 32.2.0 | `unknown-owner` | R2 接收类未知 | `legacyEvents` 由运行期 `field(...)` 助手取回，扫描器拿不到它的类型。 | Twitch322FingerprintTest 断言 `legacyEvents` 字段类型，并断言该类上无参、非静态的 `emitAdComplete` 唯一存在 | 是 | 否 |
| 27 | `io/github/nexalloy/revanced/twitch/TwitchInterfacePatches.kt:89` | `status.getDeclaredField(DISABLED)` | twitch 32.2.0 | `unknown-owner` | R2 接收类未知 | `status` 是 `header.parameterTypes[1]`。 | 无 | 是 | 建议 |
| 28 | `io/github/nexalloy/revanced/twitch/TwitchInterfacePatches.kt:90` | `status.getDeclaredField(SUBSCRIBED)` | twitch 32.2.0 | `unknown-owner` | R2 接收类未知 | `status` 是 `header.parameterTypes[1]`。 | 无 | 是 | 建议 |
| 29 | `io/github/nexalloy/morphe/music/misc/spoof/SpoofVideoStreamsPatch.kt:124` | `javaClass.getMethod(toByteArray)` | music 9.46.51 | `runtime-class` | R3 运行时类型 | 接收者是运行时对象的 `javaClass`（27 个直接写 `javaClass`，另有 4 个是 `appContext.packageManager.javaClass` / `original.javaClass` 赋给的变量），具体类型只能运行时确定；这类调用普遍包在 `runCatching` 里，失败即跳过。 | 无 | 否 | 是 |
| 30 | `io/github/nexalloy/morphe/reddit/layout/viewedposts/HideViewedPostsPatch.kt:108` | `javaClass.getMethod(isIncognito)` | reddit 2026.39.1 | `runtime-class` | R3 运行时类型 | 接收者是运行时对象的 `javaClass`（27 个直接写 `javaClass`，另有 4 个是 `appContext.packageManager.javaClass` / `original.javaClass` 赋给的变量），具体类型只能运行时确定；这类调用普遍包在 `runCatching` 里，失败即跳过。 | 无 | 否 | 是 |
| 31 | `io/github/nexalloy/morphe/reddit/misc/downloadlocation/DownloadLocationPatch.kt:70` | `javaClass.getMethod(getSource)` | reddit 2026.39.1 | `runtime-class` | R3 运行时类型 | 接收者是运行时对象的 `javaClass`（27 个直接写 `javaClass`，另有 4 个是 `appContext.packageManager.javaClass` / `original.javaClass` 赋给的变量），具体类型只能运行时确定；这类调用普遍包在 `runCatching` 里，失败即跳过。 | 无 | 否 | 是 |
| 32 | `io/github/nexalloy/morphe/reddit/misc/downloadlocation/DownloadLocationPatch.kt:73` | `javaClass.getMethod(getUrl)` | reddit 2026.39.1 | `runtime-class` | R3 运行时类型 | 接收者是运行时对象的 `javaClass`（27 个直接写 `javaClass`，另有 4 个是 `appContext.packageManager.javaClass` / `original.javaClass` 赋给的变量），具体类型只能运行时确定；这类调用普遍包在 `runCatching` 里，失败即跳过。 | 无 | 否 | 是 |
| 33 | `io/github/nexalloy/morphe/reddit/misc/downloadlocation/DownloadLocationPatch.kt:90` | `javaClass.getMethod(getUrl)` | reddit 2026.39.1 | `runtime-class` | R3 运行时类型 | 接收者是运行时对象的 `javaClass`（27 个直接写 `javaClass`，另有 4 个是 `appContext.packageManager.javaClass` / `original.javaClass` 赋给的变量），具体类型只能运行时确定；这类调用普遍包在 `runCatching` 里，失败即跳过。 | 无 | 否 | 是 |
| 34 | `io/github/nexalloy/morphe/reddit/misc/downloads/DownloadAllFromGalleryPatch.kt:46` | `javaClass.getMethod(getUrl)` | reddit 2026.39.1 | `runtime-class` | R3 运行时类型 | 接收者是运行时对象的 `javaClass`（27 个直接写 `javaClass`，另有 4 个是 `appContext.packageManager.javaClass` / `original.javaClass` 赋给的变量），具体类型只能运行时确定；这类调用普遍包在 `runCatching` 里，失败即跳过。 | 无 | 否 | 是 |
| 35 | `io/github/nexalloy/morphe/reddit/misc/trackers/DisableTrackersPatch.kt:76` | `pmClass.getMethod(getApplicationInfo)` | reddit 2026.39.1 | `runtime-class` | R3 运行时类型 | 接收者是运行时对象的 `javaClass`（27 个直接写 `javaClass`，另有 4 个是 `appContext.packageManager.javaClass` / `original.javaClass` 赋给的变量），具体类型只能运行时确定；这类调用普遍包在 `runCatching` 里，失败即跳过。 | 无 | 否 | 是 |
| 36 | `io/github/nexalloy/morphe/reddit/misc/trackers/DisableTrackersPatch.kt:92` | `pmClass.getMethod(getApplicationInfo)` | reddit 2026.39.1 | `runtime-class` | R3 运行时类型 | 接收者是运行时对象的 `javaClass`（27 个直接写 `javaClass`，另有 4 个是 `appContext.packageManager.javaClass` / `original.javaClass` 赋给的变量），具体类型只能运行时确定；这类调用普遍包在 `runCatching` 里，失败即跳过。 | 无 | 否 | 是 |
| 37 | `io/github/nexalloy/morphe/youtube/layout/captions/language/CaptionBridge.kt:172` | `javaClass.getMethod(?)` | youtube 21.45.82 | `runtime-class` | R3 运行时类型 | 接收者是运行时对象的 `javaClass`（27 个直接写 `javaClass`，另有 4 个是 `appContext.packageManager.javaClass` / `original.javaClass` 赋给的变量），具体类型只能运行时确定；这类调用普遍包在 `runCatching` 里，失败即跳过。 | 无 | 否 | 是 |
| 38 | `io/github/nexalloy/morphe/youtube/layout/captions/language/CaptionCookiesPatch.kt:54` | `javaClass.getMethod(addHeader)` | youtube 21.45.82 | `runtime-class` | R3 运行时类型 | 接收者是运行时对象的 `javaClass`（27 个直接写 `javaClass`，另有 4 个是 `appContext.packageManager.javaClass` / `original.javaClass` 赋给的变量），具体类型只能运行时确定；这类调用普遍包在 `runCatching` 里，失败即跳过。 | 无 | 否 | 是 |
| 39 | `io/github/nexalloy/morphe/youtube/video/quality/RememberVideoQualityPatch.kt:123` | `javaClass.getMethod(getDefaultInstance)` | youtube 21.45.82 | `runtime-class` | R3 运行时类型 | 接收者是运行时对象的 `javaClass`（27 个直接写 `javaClass`，另有 4 个是 `appContext.packageManager.javaClass` / `original.javaClass` 赋给的变量），具体类型只能运行时确定；这类调用普遍包在 `runCatching` 里，失败即跳过。 | 无 | 否 | 是 |
| 40 | `io/github/nexalloy/revanced/facebook/ad/HideAdsPatch.kt:136` | `type.getMethod(hasKey)` | facebook 588.0.0.42.55、facebook 591.1.0.61.56 | `runtime-class` | R3 运行时类型 | 接收者是运行时对象的 `javaClass`（27 个直接写 `javaClass`，另有 4 个是 `appContext.packageManager.javaClass` / `original.javaClass` 赋给的变量），具体类型只能运行时确定；这类调用普遍包在 `runCatching` 里，失败即跳过。 | 无 | 否 | 是 |
| 41 | `io/github/nexalloy/revanced/facebook/ad/HideAdsPatch.kt:137` | `type.getMethod(getString)` | facebook 588.0.0.42.55、facebook 591.1.0.61.56 | `runtime-class` | R3 运行时类型 | 接收者是运行时对象的 `javaClass`（27 个直接写 `javaClass`，另有 4 个是 `appContext.packageManager.javaClass` / `original.javaClass` 赋给的变量），具体类型只能运行时确定；这类调用普遍包在 `runCatching` 里，失败即跳过。 | 无 | 否 | 是 |
| 42 | `io/github/nexalloy/revanced/facebook/download/FacebookMediaModels.kt:85` | `javaClass.getMethod(getMedia)` | facebook 588.0.0.42.55、facebook 591.1.0.61.56 | `runtime-class` | R3 运行时类型 | 接收者是运行时对象的 `javaClass`（27 个直接写 `javaClass`，另有 4 个是 `appContext.packageManager.javaClass` / `original.javaClass` 赋给的变量），具体类型只能运行时确定；这类调用普遍包在 `runCatching` 里，失败即跳过。 | 无 | 否 | 是 |
| 43 | `io/github/nexalloy/revanced/facebook/download/FacebookSheetRows.kt:41` | `javaClass.getMethod(add)` | facebook 588.0.0.42.55、facebook 591.1.0.61.56 | `runtime-class` | R3 运行时类型 | 接收者是运行时对象的 `javaClass`（27 个直接写 `javaClass`，另有 4 个是 `appContext.packageManager.javaClass` / `original.javaClass` 赋给的变量），具体类型只能运行时确定；这类调用普遍包在 `runCatching` 里，失败即跳过。 | 无 | 否 | 是 |
| 44 | `io/github/nexalloy/revanced/instagram/AdsInboxSuggestionsPatch.kt:104` | `javaClass.getMethod(getName)` | instagram 457.0.0.55.73、instagram 459.1.0.56.68 | `runtime-class` | R3 运行时类型 | 接收者是运行时对象的 `javaClass`（27 个直接写 `javaClass`，另有 4 个是 `appContext.packageManager.javaClass` / `original.javaClass` 赋给的变量），具体类型只能运行时确定；这类调用普遍包在 `runCatching` 里，失败即跳过。 | 无 | 否 | 是 |
| 45 | `io/github/nexalloy/revanced/instagram/AdsReelsSuggestionsPatch.kt:162` | `javaClass.getMethod(?)` | instagram 457.0.0.55.73、instagram 459.1.0.56.68 | `runtime-class` | R3 运行时类型 | 接收者是运行时对象的 `javaClass`（27 个直接写 `javaClass`，另有 4 个是 `appContext.packageManager.javaClass` / `original.javaClass` 赋给的变量），具体类型只能运行时确定；这类调用普遍包在 `runCatching` 里，失败即跳过。 | 无 | 否 | 是 |
| 46 | `io/github/nexalloy/revanced/instagram/AdsReelsSuggestionsPatch.kt:164` | `javaClass.getDeclaredField(A0e)` | instagram 457.0.0.55.73、instagram 459.1.0.56.68 | `runtime-class` | R3 运行时类型 | 接收者是运行时对象的 `javaClass`（27 个直接写 `javaClass`，另有 4 个是 `appContext.packageManager.javaClass` / `original.javaClass` 赋给的变量），具体类型只能运行时确定；这类调用普遍包在 `runCatching` 里，失败即跳过。 | 无 | 否 | 是 |
| 47 | `io/github/nexalloy/revanced/instagram/CallRecordRecorder.kt:353` | `javaClass.getField(?)` | instagram 457.0.0.55.73、instagram 459.1.0.56.68 | `runtime-class` | R3 运行时类型 | 接收者是运行时对象的 `javaClass`（27 个直接写 `javaClass`，另有 4 个是 `appContext.packageManager.javaClass` / `original.javaClass` 赋给的变量），具体类型只能运行时确定；这类调用普遍包在 `runCatching` 里，失败即跳过。 | 无 | 否 | 是 |
| 48 | `io/github/nexalloy/revanced/pixiv/PixivDownloaderHelper.kt:201` | `javaClass.getMethod(getMenu)` | pixiv 6.205.0 | `runtime-class` | R3 运行时类型 | 接收者是运行时对象的 `javaClass`（27 个直接写 `javaClass`，另有 4 个是 `appContext.packageManager.javaClass` / `original.javaClass` 赋给的变量），具体类型只能运行时确定；这类调用普遍包在 `runCatching` 里，失败即跳过。 | 无 | 否 | 是 |
| 49 | `io/github/nexalloy/revanced/pixiv/PixivDownloaderHelper.kt:993` | `javaClass.getMethod(getId)` | pixiv 6.205.0 | `runtime-class` | R3 运行时类型 | 接收者是运行时对象的 `javaClass`（27 个直接写 `javaClass`，另有 4 个是 `appContext.packageManager.javaClass` / `original.javaClass` 赋给的变量），具体类型只能运行时确定；这类调用普遍包在 `runCatching` 里，失败即跳过。 | 无 | 否 | 是 |
| 50 | `io/github/nexalloy/revanced/pixiv/PixivDownloaderHelper.kt:999` | `javaClass.getMethod(getTitle)` | pixiv 6.205.0 | `runtime-class` | R3 运行时类型 | 接收者是运行时对象的 `javaClass`（27 个直接写 `javaClass`，另有 4 个是 `appContext.packageManager.javaClass` / `original.javaClass` 赋给的变量），具体类型只能运行时确定；这类调用普遍包在 `runCatching` 里，失败即跳过。 | 无 | 否 | 是 |
| 51 | `io/github/nexalloy/revanced/pixiv/PixivDownloaderHelper.kt:1004` | `javaClass.getMethod(f0)` | pixiv 6.205.0 | `runtime-class` | R3 运行时类型 | 接收者是运行时对象的 `javaClass`（27 个直接写 `javaClass`，另有 4 个是 `appContext.packageManager.javaClass` / `original.javaClass` 赋给的变量），具体类型只能运行时确定；这类调用普遍包在 `runCatching` 里，失败即跳过。 | 无 | 否 | 是 |
| 52 | `io/github/nexalloy/revanced/pixiv/PixivHistoryPatch.kt:218` | `javaClass.getMethod(?)` | pixiv 6.205.0 | `runtime-class` | R3 运行时类型 | 接收者是运行时对象的 `javaClass`（27 个直接写 `javaClass`，另有 4 个是 `appContext.packageManager.javaClass` / `original.javaClass` 赋给的变量），具体类型只能运行时确定；这类调用普遍包在 `runCatching` 里，失败即跳过。 | 无 | 否 | 是 |
| 53 | `io/github/nexalloy/revanced/pixiv/PixivNovelCopyHelper.kt:384` | `javaClass.getMethod(getTitle)` | pixiv 6.205.0 | `runtime-class` | R3 运行时类型 | 接收者是运行时对象的 `javaClass`（27 个直接写 `javaClass`，另有 4 个是 `appContext.packageManager.javaClass` / `original.javaClass` 赋给的变量），具体类型只能运行时确定；这类调用普遍包在 `runCatching` 里，失败即跳过。 | 无 | 否 | 是 |
| 54 | `io/github/nexalloy/revanced/pixiv/PixivViewerHelper.kt:292` | `javaClass.getMethod(f)` | pixiv 6.205.0 | `runtime-class` | R3 运行时类型 | 接收者是运行时对象的 `javaClass`（27 个直接写 `javaClass`，另有 4 个是 `appContext.packageManager.javaClass` / `original.javaClass` 赋给的变量），具体类型只能运行时确定；这类调用普遍包在 `runCatching` 里，失败即跳过。 | 无 | 否 | 是 |
| 55 | `io/github/nexalloy/revanced/pixiv/PixivViewerHelper.kt:301` | `javaClass.getMethod(d)` | pixiv 6.205.0 | `runtime-class` | R3 运行时类型 | 接收者是运行时对象的 `javaClass`（27 个直接写 `javaClass`，另有 4 个是 `appContext.packageManager.javaClass` / `original.javaClass` 赋给的变量），具体类型只能运行时确定；这类调用普遍包在 `runCatching` 里，失败即跳过。 | 无 | 否 | 是 |
| 56 | `io/github/nexalloy/revanced/pixiv/PixivViewerHelper.kt:493` | `javaClass.getMethod(a)` | pixiv 6.205.0 | `runtime-class` | R3 运行时类型 | 接收者是运行时对象的 `javaClass`（27 个直接写 `javaClass`，另有 4 个是 `appContext.packageManager.javaClass` / `original.javaClass` 赋给的变量），具体类型只能运行时确定；这类调用普遍包在 `runCatching` 里，失败即跳过。 | 无 | 否 | 是 |
| 57 | `io/github/nexalloy/revanced/pixiv/PixivViewerHelper.kt:542` | `javaClass.getMethod(getDrawable)` | pixiv 6.205.0 | `runtime-class` | R3 运行时类型 | 接收者是运行时对象的 `javaClass`（27 个直接写 `javaClass`，另有 4 个是 `appContext.packageManager.javaClass` / `original.javaClass` 赋给的变量），具体类型只能运行时确定；这类调用普遍包在 `runCatching` 里，失败即跳过。 | 无 | 否 | 是 |
| 58 | `io/github/nexalloy/revanced/quora/QuoraTelemetryPatches.kt:105` | `javaClass.getMethod(cancelUniqueWork)` | quora 3.2.47 | `runtime-class` | R3 运行时类型 | 接收者是运行时对象的 `javaClass`（27 个直接写 `javaClass`，另有 4 个是 `appContext.packageManager.javaClass` / `original.javaClass` 赋给的变量），具体类型只能运行时确定；这类调用普遍包在 `runCatching` 里，失败即跳过。 | 无 | 否 | 是 |
| 59 | `io/github/nexalloy/revanced/sudoku/ads/instantrewards/SudokuInstantRewardsPatch.kt:57` | `javaClass.getMethod(?)` | sudoku 5.87.0 | `runtime-class` | R3 运行时类型 | 接收者是运行时对象的 `javaClass`（27 个直接写 `javaClass`，另有 4 个是 `appContext.packageManager.javaClass` / `original.javaClass` 赋给的变量），具体类型只能运行时确定；这类调用普遍包在 `runCatching` 里，失败即跳过。 | 无 | 否 | 是 |
| 60 | `io/github/nexalloy/morphe/music/misc/album/PlayAlbumSongsPatch.kt:104` | `PlayAlbumSongsPatch::class.java.getDeclaredMethod(?)` | music 9.46.51 | `unresolved-parameter` | R4 参数来源未解析 | `name: String` 形参 + `*parameterTypes` 展开。 | 无 | 视情况 | 否 |
| 61 | `io/github/nexalloy/revanced/facebook/download/FacebookVersions.kt:42` | `manager.getMethod(?)` | facebook 588.0.0.42.55、facebook 591.1.0.61.56 | `unresolved-parameter` | R4 参数来源未解析 | 方法名 `fallbackName` 是变量。 | 无 | 视情况 | 否 |
| 62 | `io/github/nexalloy/revanced/imdb/shared/ImdbMethodLookup.kt:21` | `loadClass(?)` | imdb 9.3.7.109370600 | `unresolved-parameter` | R4 参数来源未解析 | 这是 `imdbMethod` 助手实现内部，`className` 是 String 形参；调用点传的是字面量，但扫描器不跟踪 String 形参。 | 无 | 视情况 | 否 |
| 63 | `io/github/nexalloy/revanced/instagram/CallRecordPatch.kt:127` | `audioApiClass.getMethod(addSink)` | instagram 457.0.0.55.73、instagram 459.1.0.56.68 | `unresolved-parameter` | R4 参数来源未解析 | 实参是 `*sinkArguments` 展开，扫描器不展开可变参数。 | 无 | 视情况 | 否 |
| 64 | `io/github/nexalloy/revanced/instagram/CallRecordPatch.kt:128` | `audioApiClass.getMethod(removeSink)` | instagram 457.0.0.55.73、instagram 459.1.0.56.68 | `unresolved-parameter` | R4 参数来源未解析 | 实参是 `*sinkArguments` 展开，扫描器不展开可变参数。 | 无 | 视情况 | 否 |
| 65 | `io/github/nexalloy/revanced/instagram/CallRecordRecorder.kt:315` | `at.getDeclaredMethod(?)` | instagram 457.0.0.55.73、instagram 459.1.0.56.68 | `unresolved-parameter` | R4 参数来源未解析 | `name` 是 String 形参、实参是 `*parameters` 展开。 | 无 | 视情况 | 否 |
| 66 | `io/github/nexalloy/revanced/instagram/InstagramVersions.kt:21` | `this.getDeclaredMethod(?)` | instagram 457.0.0.55.73、instagram 459.1.0.56.68 | `unresolved-parameter` | R4 参数来源未解析 | 方法名是 `legacy: String` 形参，扫描器只传播 `Class<*>` 形参。 | 无 | 视情况 | 否 |
| 67 | `io/github/nexalloy/revanced/instagram/StoryDownloadMediaSaver.kt:38` | `forName(?)` | instagram 457.0.0.55.73、instagram 459.1.0.56.68 | `unresolved-parameter` | R4 参数来源未解析 | 助手实现内部，`name: String` 形参。 | 无 | 视情况 | 否 |
| 68 | `io/github/nexalloy/revanced/instagram/StoryDownloadMediaSaver.kt:44` | `cls.getDeclaredField(?)` | instagram 457.0.0.55.73、instagram 459.1.0.56.68 | `unresolved-parameter` | R4 参数来源未解析 | 助手实现内部，`name: String` 形参。 | 无 | 视情况 | 否 |
| 69 | `io/github/nexalloy/revanced/instagram/StoryDownloadMediaSaver.kt:47` | `cls.getDeclaredMethod(?)` | instagram 457.0.0.55.73、instagram 459.1.0.56.68 | `unresolved-parameter` | R4 参数来源未解析 | 助手实现内部，`name: String` 形参 + `*parameterTypes` 展开。 | 无 | 视情况 | 否 |
| 70 | `io/github/nexalloy/revanced/pixiv/PixivHistoryPatch.kt:225` | `clazz.getDeclaredField(?)` | pixiv 6.205.0 | `unresolved-parameter` | R4 参数来源未解析 | `name` 是 String 形参，`clazz` 在 `while (clazz != null)` 里逐级上溯。 | 无 | 视情况 | 否 |
| 71 | `io/github/nexalloy/revanced/pixiv/PixivViewerHelper.kt:592` | `clazz.getDeclaredField(?)` | pixiv 6.205.0 | `unresolved-parameter` | R4 参数来源未解析 | `fieldName` 是 String 形参。 | 无 | 视情况 | 否 |
| 72 | `io/github/nexalloy/revanced/threads/ThreadsSaveMediaSaver.kt:49` | `forName(?)` | threads 450.0.0.51.78 | `unresolved-parameter` | R4 参数来源未解析 | 助手实现内部，`name: String` 形参。 | 无 | 视情况 | 否 |
| 73 | `io/github/nexalloy/revanced/threads/ThreadsSaveMediaSaver.kt:55` | `cls.getDeclaredField(?)` | threads 450.0.0.51.78 | `unresolved-parameter` | R4 参数来源未解析 | 助手实现内部，`name: String` 形参。 | 无 | 视情况 | 否 |
| 74 | `io/github/nexalloy/revanced/twitch/TwitchHook.kt:45` | `owner.getDeclaredField(?)` | twitch 32.2.0 | `unresolved-parameter` | R4 参数来源未解析 | 字段名是 `name: String` 形参，扫描器只传播 `Class<*>` 形参。 | 无 | 视情况 | 否 |
| 75 | `io/github/nexalloy/revanced/twitch/TwitchInterfacePatches.kt:10` | `loadClass(?)` | twitch 32.2.0 | `unresolved-parameter` | R4 参数来源未解析 | 类名是 `owner: String` 形参，扫描器只传播 `Class<*>` 形参。 | 无 | 视情况 | 否 |
| 76 | `io/github/nexalloy/revanced/wikipedia/shared/Reflection.kt:16` | `current.getDeclaredField(?)` | wikipedia 50625-r-2026-12-14 | `unresolved-parameter` | R4 参数来源未解析 | `name` 是 String 形参，接收者 `current` 由调用方传入。 | 无 | 视情况 | 否 |
| 77 | `io/github/nexalloy/morphe/reddit/layout/volumekeys/VolumeKeyNavigationPatch.kt:137` | `clazz.getDeclaredMethod(subList)` | reddit 2026.39.1 | `partial-parameter` | R5 候选不完整 | `addSubList` 的四个调用点里，两个平台类（`java.util.ArrayList`、`java.util.AbstractList`）已解析但按 `external` 记录、未校验成员；`Collections.unmodifiableList(emptyList<Any>()).javaClass` 是运行时类型，`classLoader.loadClass("kotlin.collections.AbstractList")` 经 `?.let(::addSubList)` 传入，扫描器不把动态加载结果当作已知类型。 | 无 | 是 | 建议 |
| 78 | `io/github/nexalloy/revanced/facebook/ad/FacebookAdFilter.kt:14` | `edgeType.getMethod(getCachedVirtualModel)` | facebook 588.0.0.42.55、facebook 591.1.0.61.56 | `partial-parameter` | R5 候选不完整 | 已知候选 `com.facebook.graphql.modelutil.BaseModelWithTree` 的 `getCachedVirtualModel(I)Ljava/lang/Object;` 在 588 与 591 上都已按 `member` 校验；`edgeType` 仍有一个调用点来源未解析，所以站点保留。 | Facebook588FingerprintTest（588 与 `facebook591AdHooks()` 共用同一 `verify(...)`，断言 `getCachedVirtualModel(I)Ljava/lang/Object;`） | 是 | 否 |
| 79 | `io/github/nexalloy/revanced/twitch/TwitchAnalyticsPatch.kt:37` | `crashlytics.getDeclaredMethod(setCrashlyticsCollectionEnabled) -> Lcom/google/firebase/crashlytics/FirebaseCrashlytics;->setCrashlyticsCollectionEnabled(Ljava/lang/Boolean;)V, Lcom/google/firebase/crashlytics/FirebaseCrashlytics;->setCrashlyticsCollectionEnabled(Z)V` | twitch 32.2.0 | `partial` | R5 候选不完整 | 实参 `it` 来自 `listOf(Boolean::class.javaPrimitiveType, Boolean::class.javaObjectType).map { ... }` 的循环变量，调用点没有静态类型；两个重载 `(Ljava/lang/Boolean;)V` 与 `(Z)V` 都是候选，没有任何一个被完整验证。 | 无 | 是 | 建议 |

## 7. 原始 170 次引用的去向

逐条比较 `/private/tmp/audit-eb5f1929.txt` 与当前 `audit.txt`，按**源码位置 + 具体调用**匹配（同一行可能有多个调用、同一站点可能同时涉及 `loadClass` 与 `getMethod`、可能展开成多个候选类），不按“路径 + 行号”粗略匹配。

| 口径 | 引用数 | 说明 |
|---|---|---|
| 原始待审引用 | 170 | 126 个条目 |
| 仍在待审 | 105 | 见 §6 |
| 退出：`member` | 42 | 成员按名称、参数类型、可见性在宿主 DEX 校验 |
| 退出：`class` | 17 | 只确认类存在 |
| 退出：`inherited-sdk` | 1 | 通过测试运行环境可访问的平台父类匹配 |
| 退出：`external` | 3 | 仅分类，**未校验成员** |
| 退出：`app-excluded` | 2 | 门控排除，**未校验** |
| 新纳入 | 1 | `TwitchAnalyticsPatch.kt:37`，因 `partial` 计入待审状态 |
| 当前待审 | 106 | 79 个条目 |

- 展开后的实际查询：当前 `audit.txt` 中待审状态明细共 106 行（每个“条目 × 宿主版本”一行）；其中 `partial` 一行内部展开为 2 个候选描述符。**展开后的查询数量不能当作已解决的原始调用数量**。
- 同一站点在不同 APK 上状态可能不同，例如 `InstagramVersions.kt:14` 在 457 上是 `optional`（期望 `[int]`，无候选），在 459 上是 `member`。

## 8. 通用反射助手覆盖现状

上一版写“扫描器只认反射 API、尚未纳入助手调用点”不准确。当前实际情况：

| 类别 | 现状 |
|---|---|
| 助手实现内部 | **在扫描范围内**。`IgxReflect`（`StoryDownloadMediaSaver.kt`）与 `ThreadsReflect`（`ThreadsSaveMediaSaver.kt`）的 `clazz` / `field` / `method` 实现内部的 `Class.forName` / `getDeclaredField` / `getDeclaredMethod` 被当作普通反射调用扫描，因此出现在 §6 的 R4（`StoryDownloadMediaSaver.kt:38/44/47`、`ThreadsSaveMediaSaver.kt:49/55`）；`imdbMethod` 的实现 `ImdbMethodLookup.kt:21` 同理。调用点传入的字面量不会回传到实现内部（扫描器不跟踪 String 形参），所以这些条目保持 `unresolved-parameter` |
| 助手调用点（已识别，会产生条目） | `imdbMethod(`、`IgxReflect.clazz/field/method(`、`ThreadsReflect.clazz/field/method(`；例如 `ProfilePictureSavePatch.kt:130`、`ThreadsSaveMediaPatch.kt:206/213` 已经是 `member` |
| 已被专项测试覆盖的具体调用点 | 见 §3 |
| 助手调用点（未识别，不产生条目） | `IgxReflect.get/invoke/invokeOrNull/invokeInt/methodOrNull/fieldOfType/classOrNull(`、`ThreadsReflect.get/invokeOrNull/invokeString/invokeInt/noArgNamed(`；其中 `classOrNull` 的参数表达式由 `wrappedClass` 解析，但调用点本身仍不产生条目 |
| 调用点被识别但类/名称/签名仍无法解析 | 见 §6 的 R2 / R4 条目 |

注意：`reflectionCall`（决定整个文件是否进入最终扫描）目前不含 `ThreadsReflect.method(`，而 `events`（决定单个调用点）含它；生产代码今天没有这种写法，所以当前没有漏扫，但这是真实存在的口径差异。

## 9. 本轮扫描器修改与测试

| 提交 | 内容 |
|---|---|
| `20531d75` | 条件分支按精确区间定位：`branches()` 返回谓词与两侧分支的区间，不再用 `indexOf` 在遮蔽文本里重搜；循环头从最后一个 `for (` 匹配，支持跨行写法 |
| `e020f86b` | 参数绑定按词法作用域取最近者：块作用域与参数作用域按起始位置比较，未解析的形参仍遮蔽外层同名变量；块体用平衡大括号定界，表达式体在自身括号未闭合时保持作用域；只有非限定调用或由源码集中已声明类型限定的调用才传播参数 |
| `4e0a061a` | 收集阶段不再落正式记录；候选集与未解析来源在多跳调用、变量别名、类型投影中保留；常见 JVM 集合与工具类型按平台类解析（同文件同名声明优先） |

- 新增回归测试 22 个（`ReflectionCallsTest` 由 26 个增至 48 个），全部通过；先写失败测试复现两个缺陷，再改实现。
- 两个缺陷在真实 APK 上都没有改变扫描结果：当前 `audit.txt` 与修复前逐行一致，唯一差异是 Reddit 站点多出 `external … on java.util.ArrayList` 一行。
- Instagram `VideoHdrUploadsPatch.kt:53` 回归符合预期：457 解析出 `X.0KCB` + `X.0KEq`，459 解析出 `X.0KEb`，两版本没有互相混入。

## 10. 验证口径与结果

| 项目 | 结果 |
|---|---|
| 反射审计覆盖 | 18 个宿主 / 21 个 APK（Google Photos 跳过） |
| 指纹基线 | **15 个宿主 / 18 个宿主版本**，`added=0 missing=0 changed=0` |
| 过滤测试（扫描器 + 审计 + Twitch/Facebook/Instagram 专项） | 71 个通过 / 0 跳过 |
| 完整 JVM 单测 | 763 个通过 / 0 跳过 |
| `tools/check_test_skips.py` | `0 skipped test(s), allowed 0` |
| Python 工具单测 | 30 个通过 |
| `git diff --check` | 无输出 |

上一版把指纹基线写成“18 个宿主”，实际是 15 个宿主、18 个宿主版本；本版已更正，并区分了“反射审计宿主数 / APK 数”“指纹基线宿主数 / 版本数”“实际运行的单测数 / 跳过数”。

## 11. 一致性核对

| # | 核对项 | 结果 |
|---|---|---|
| 1 | 每 APK 状态统计与明细一致 | ✅ 明细 1304 行，其中待审状态 106 行，与 §6 的 106 次引用一致 |
| 2 | 宿主与 APK 数准确 | ✅ 21 个 APK 段、18 个宿主（Google Photos 跳过） |
| 3 | Review 段与逐条清单一致 | ✅ §6 由 `Review by source reference` 段逐行生成，79 条无增删 |
| 4 | 无遗漏、无重复主风险分类 | ✅ 每个条目只出现在一个主风险里，§4 合计 79 条 / 106 次引用 |
| 5 | 各分类条目数与引用数能解释总数 | ✅ R1 2/2、R2 26/36、R3 31/39、R4 17/25、R5 3/4，合计 79/106 |
| 6 | 宿主版本准确 | ✅ 版本号取自审计文件，未使用别名占位 |
| 7 | 同一行的多个不同调用未被错误合并 | ✅ `InstagramVersions.kt:24` 的 `Bu7` 与 `A3C` 分列两条 |
| 8 | 同一调用的不同版本状态未被错误合并 | ✅ 条目按“站点 + 调用”聚合，宿主版本逐个列出 |
| 9 | `external` / `optional` / `partial` 未计入完整验证 | ✅ §2 与 §7 单列，未计入 60 次已校验引用 |
| 10 | 新增解析没有让原本可验证的目标消失 | ✅ 与修复前审计逐行比对，唯一差异是 Reddit 多出一行 `external` |
| 11 | 修改前后的变化条目有合理解释 | ✅ 见 §1 与 §9 |
| 12 | `missing-class` / `mismatch` / `query-error` 未被新逻辑隐藏 | ✅ 当前审计中这些状态为 0 条，且不是由放宽判定得到 |
| 13 | 扫描结果无变化时是否说明本轮修的是潜在误判 | ✅ 见 §1 首段与 §9 |
| 14 | 未通过忽略调用、放宽断言、扩大 `optional` 或硬编码白名单降低未知数量 | ✅ 三个提交只改解析与收集逻辑，断言与门控未改 |

## 12. 已知局限

- 本轮没有改动生产 Hook，也没有重新打包或真机验证；所有结论都来自源码、DEX 与单测。
- 扫描器只传播 `Class<*>` 形参，不跟踪 String 形参与可变参数展开，因此 §6 的 R4 条目仍有继续自动化的空间。
- 扫描器不绑定 `Class<*>` 扩展接收者，也不展开描述符字符串运算，R2 中相应条目保持待审。
- `runtime-class` 条目无法用任何离线方法确认，只能真机或专项测试覆盖。
- 报告中的行号与状态以 `audit.txt` 为准；`audit.txt` 每次运行都会重写，不入库。
