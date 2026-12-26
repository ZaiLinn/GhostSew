/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4869
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package io.github.nexalloy.morphe.reddit.nsfw

import android.content.res.Resources
import android.view.View
import app.morphe.extension.reddit.patches.PermanentNsfwPatch
import app.morphe.extension.shared.Logger
import app.morphe.extension.shared.ResourceUtils
import io.github.nexalloy.hookMethod
import io.github.nexalloy.morphe.ResourceType
import io.github.nexalloy.morphe.getResourceId
import io.github.nexalloy.morphe.hasResourceId
import io.github.nexalloy.morphe.reddit.misc.settings.SettingsHook
import io.github.nexalloy.morphe.setExtensionIsPatchIncluded
import io.github.nexalloy.patch
import io.github.nexalloy.scopedHook
import java.lang.reflect.Modifier

private const val NSFW_OPT_IN_SKIPPED_EXTRA = "nexalloyNsfwOptInButtonSkipped"
private const val NSFW_ALERT_LAZY_HOLDER_EXTRA = "ghostsewNsfwAlertLazyHolder"
private const val NSFW_ALERT_LAZY_ORIGINAL_EXTRA = "ghostsewNsfwAlertLazyOriginal"

internal val PermanentNsfw = patch(
    name = "Permanently disable NSFW content",
    description = "Adds an option to permanently disable NSFW content and NSFW search results.",
) {
    dependsOn(SettingsHook)

    // region Force the native NSFW setting off.

    runCatching {
        NsfwViewingPreferenceFingerprint.method.hookMethod {
            before {
                if (PermanentNsfwPatch.isEnabled()) {
                    it.result = false
                }
            }
        }
    }.onFailure { ex ->
        Logger.printException({ "PermanentNsfw: NsfwViewingPreference hook failure" }, ex)
    }

    listOf("getOver18", "getSearchIncludeOver18").forEach { name ->
        runCatching {
            AccountPreferenceGetterFingerprint(name).method.hookMethod {
                before {
                    if (PermanentNsfwPatch.isEnabled()) {
                        it.result = false
                    }
                }
            }
        }.onFailure { ex ->
            Logger.printException({ "PermanentNsfw: AccountPreferences.$name hook failure" }, ex)
        }
    }

    runCatching {
        SafeSearchGetValueFingerprint.method.hookMethod {
            before {
                if (PermanentNsfwPatch.isEnabled()) {
                    it.result = "on"
                }
            }
        }
    }.onFailure { ex ->
        Logger.printException({ "PermanentNsfw: SafeSearch.getValue hook failure" }, ex)
    }

    runCatching {
        FilterValuesConstructorFingerprint.constructor.hookMethod {
            before {
                it.args[3] = PermanentNsfwPatch.enforceSafeSearch(it.args[3] as Boolean)
            }
        }
    }.onFailure { ex ->
        Logger.printException({ "PermanentNsfw: FilterValues constructor hook failure" }, ex)
    }

    runCatching {
        AccountPreferencesSetOver18Fingerprint.method.hookMethod {
            before {
                it.args[0] = PermanentNsfwPatch.allowNsfw(it.args[0] as Boolean)
            }
        }
    }.onFailure { ex ->
        Logger.printException({ "PermanentNsfw: AccountPreferences.setOver18 hook failure" }, ex)
    }

    // endregion

    // region Remove the NSFW settings.

    listOf("label_over18", "label_blur_nsfw_images").forEach { name ->
        runCatching {
            if (hasResourceId(ResourceType.STRING, name)) {
                NsfwSettingFingerprint(name).method.hookMethod {
                    before {
                        if (PermanentNsfwPatch.isEnabled()) {
                            it.result = Unit
                        }
                    }
                }
            }
        }.onFailure { ex ->
            Logger.printException({ "PermanentNsfw: $name setting hook failure" }, ex)
        }
    }

    runCatching {
        LeaveIncognitoModeScreenCreateViewFingerprint.method.hookMethod {
            after {
                if (!it.hasThrowable()) {
                    (it.result as? View)?.let(PermanentNsfwPatch::hideAnonymousControls)
                }
            }
        }
    }.onFailure { ex ->
        Logger.printException({ "PermanentNsfw: LeaveIncognitoModeScreen hook failure" }, ex)
    }

    runCatching {
        SearchNsfwHeaderFingerprint.method.hookMethod {
            before {
                if (PermanentNsfwPatch.isEnabled()) {
                    it.result = Unit
                }
            }
        }
    }.onFailure { ex ->
        Logger.printException({ "PermanentNsfw: SearchNsfwHeader hook failure" }, ex)
    }

    // endregion

    // region Change the NSFW warnings to say NSFW content is permanently disabled.

    runCatching {
        fun resId(name: String): Int =
            if (hasResourceId(ResourceType.STRING, name)) getResourceId(ResourceType.STRING, name) else 0

        val titleIds = setOf(resId("nsfw_title"), resId("nsfw_dialog_title")).filter { it != 0 }.toSet()
        val messageIds = setOf(resId("nsfw_description"), resId("nsfw_dialog_message")).filter { it != 0 }.toSet()
        val subMessageIds = setOf(
            resId("nsfw_dialog_over18_submessage"),
            resId("nsfw_dialog_under18_submessage"),
        ).filter { it != 0 }.toSet()
        val noThanksId = resId("nsfw_no_thanks")
        val goBackId = resId("action_go_back")

        val replaceWarningString: (io.github.nexalloy.MethodHookParam) -> Unit = { param ->
            if (PermanentNsfwPatch.isEnabled()) {
                val id = param.args[0] as Int
                when {
                    id in titleIds -> param.result = ResourceUtils.getString("morphe_nsfw_blocked_title")
                    id in messageIds -> param.result = ResourceUtils.getString("morphe_nsfw_blocked_message")
                    id in subMessageIds -> param.result = ""
                    noThanksId != 0 && goBackId != 0 && id == noThanksId -> param.args[0] = goBackId
                }
            }
        }
        Resources::class.java.getDeclaredMethod("getString", Int::class.javaPrimitiveType).hookMethod {
            before(replaceWarningString)
        }
        Resources::class.java.getDeclaredMethod("getText", Int::class.javaPrimitiveType).hookMethod {
            before(replaceWarningString)
        }
    }.onFailure { ex ->
        Logger.printException({ "PermanentNsfw: warning strings hook failure" }, ex)
    }

    // Use the NSFW dialog instead of the bottom sheet when permanently disabled.
    runCatching {
        val fieldChain = ::showNsfwAlertFlagFieldChain.fieldList
        val lazyGetter = ::showNsfwAlertFlagLazyGetter.dexMethod
        val lazyInterface = classLoader.loadClass(lazyGetter.className)
        val getterName = lazyGetter.name
        val leafField = fieldChain.last()
        val falseLazyProxy = java.lang.reflect.Proxy.newProxyInstance(
            classLoader,
            arrayOf(lazyInterface),
        ) { proxy, method, args ->
            when (method.name) {
                "equals" -> proxy === args?.firstOrNull()
                "hashCode" -> System.identityHashCode(proxy)
                "toString" -> "GhostSewNsfwFalseLazy"
                getterName -> java.lang.Boolean.FALSE
                "isInitialized" -> java.lang.Boolean.TRUE
                else -> throw UnsupportedOperationException(method.toString())
            }
        }
        ShowNsfwAlertFingerprint.method.hookMethod {
            before {
                if (!PermanentNsfwPatch.isEnabled() || PermanentNsfwPatch.allowNsfwBottomSheet(true)) {
                    return@before
                }
                var holder: Any? = it.thisObject
                for (i in 0 until fieldChain.lastIndex) {
                    holder = holder?.let { current -> fieldChain[i].get(current) } ?: return@before
                }
                val targetHolder = holder ?: return@before
                val original = leafField.get(targetHolder) ?: return@before
                if (original === falseLazyProxy) return@before
                it.setObjectExtra(NSFW_ALERT_LAZY_HOLDER_EXTRA, targetHolder)
                it.setObjectExtra(NSFW_ALERT_LAZY_ORIGINAL_EXTRA, original)
                leafField.set(targetHolder, falseLazyProxy)
            }
            after {
                val targetHolder = it.getObjectExtra(NSFW_ALERT_LAZY_HOLDER_EXTRA) ?: return@after
                val original = it.getObjectExtra(NSFW_ALERT_LAZY_ORIGINAL_EXTRA)
                it.setObjectExtra(NSFW_ALERT_LAZY_HOLDER_EXTRA, null)
                it.setObjectExtra(NSFW_ALERT_LAZY_ORIGINAL_EXTRA, null)
                leafField.set(targetHolder, original)
            }
        }
    }.onFailure { ex ->
        Logger.printException({ "PermanentNsfw: ShowNsfwAlert hook failure" }, ex)
    }

    // Fit the bottom sheet to its content when the opt-in button is removed.
    runCatching {
        val heightCall = ::nsfwBottomSheetHeightCall.method
        NsfwBottomSheetContentHeightFingerprint.method.hookMethod(scopedHook(heightCall) {
            before {
                if (innerDepth == 0 && PermanentNsfwPatch.isEnabled() && it.args.getOrNull(1) == 256f) {
                    it.result = it.args[0]
                }
            }
        })
    }.onFailure { ex ->
        Logger.printException({ "PermanentNsfw: NsfwBottomSheetContentHeight hook failure" }, ex)
    }

    // Remove the opt-in button from the NSFW bottom sheet (first button call only).
    runCatching {
        val optInCall = ::nsfwBottomSheetOptInButtonCall.method
        NsfwBottomSheetButtonsFingerprint.method.hookMethod(scopedHook(optInCall) {
            before {
                if (innerDepth != 0 || !PermanentNsfwPatch.isEnabled()) return@before
                if (outerParam.getObjectExtra(NSFW_OPT_IN_SKIPPED_EXTRA) != true) {
                    outerParam.setObjectExtra(NSFW_OPT_IN_SKIPPED_EXTRA, true)
                    it.result = null
                }
            }
        })
    }.onFailure { ex ->
        Logger.printException({ "PermanentNsfw: NsfwBottomSheetButtons hook failure" }, ex)
    }

    // Remove the positive (opt-in) button from the NSFW dialog.
    runCatching {
        val dialogMethods = ::nsfwDialogMethods.dexMethodList.map { it.toMethod() }
        val positiveButtonMethods = ::nsfwDialogPositiveButtonMethods.dexMethodList.map { it.toMethod() }
        for ((showMethod, setPositiveButton) in dialogMethods.zip(positiveButtonMethods)) {
            showMethod.hookMethod(scopedHook(setPositiveButton) {
                before {
                    if (innerDepth == 0 && PermanentNsfwPatch.isEnabled()) {
                        it.result = it.thisObject
                    }
                }
            })
        }
    }.onFailure { ex ->
        Logger.printException({ "PermanentNsfw: NsfwDialog hook failure" }, ex)
    }

    // endregion

    // region Dismiss search banners that ask to change the NSFW setting or to verify the age.

    runCatching {
        val behaviorsField = ::searchBannerBehaviorsField.field.apply { isAccessible = true }
        val dismissedField = ::searchBannerDismissedField.field.apply { isAccessible = true }
        val actionField = ::searchBannerActionField.field.apply { isAccessible = true }
        val adjustNsfwClass = SearchAdjustNsfwSettingsBehaviorToStringFingerprint.declaredClass
        val verifyAgeClass = SearchAgeVerificationFlowBehaviorToStringFingerprint.declaredClass

        SearchBannerViewStateConstructorFingerprint.constructor.hookMethod {
            after {
                if (it.hasThrowable() || !PermanentNsfwPatch.isEnabled()) return@after
                val behaviors = behaviorsField.get(it.thisObject) ?: return@after
                val action = actionField.get(behaviors) ?: return@after
                if (adjustNsfwClass.isInstance(action) || verifyAgeClass.isInstance(action)) {
                    dismissedField.setBoolean(it.thisObject, true)
                }
            }
        }
    }.onFailure { ex ->
        Logger.printException({ "PermanentNsfw: SearchBannerViewState hook failure" }, ex)
    }

    // endregion

    // region Remove search dropdowns that only have safe search options.

    runCatching {
        val dropdownClass = SearchDropdownToStringFingerprint.declaredClass
        val optionsField = ::searchDropdownOptionsField.field.apply { isAccessible = true }
        val safeSearchParser = ::safeSearchParserMethod.method.apply { isAccessible = true }
        val isStaticParser = Modifier.isStatic(safeSearchParser.modifiers)

        SearchFilterUiModelFingerprint.method.hookMethod {
            before {
                if (!PermanentNsfwPatch.isEnabled()) return@before
                val filter = it.args.firstOrNull { arg -> arg != null && dropdownClass.isInstance(arg) }
                    ?: return@before
                val options = optionsField.get(filter) as? List<*> ?: return@before
                if (options.isEmpty()) return@before
                val receiver = if (isStaticParser) null else it.thisObject
                val allSafeSearch = options.all { option ->
                    option != null && safeSearchParser.invoke(receiver, option) != null
                }
                if (allSafeSearch) {
                    it.result = null
                }
            }
        }
    }.onFailure { ex ->
        Logger.printException({ "PermanentNsfw: SearchFilterUiModel hook failure" }, ex)
    }

    // endregion

    // region Hide NSFW communities from recently visited communities.

    runCatching {
        val subredditClass = classLoader.loadClass("com.reddit.domain.model.Subreddit")
        val getOver18 = subredditClass.getMethod("getOver18")

        ::saveRecentSubredditMethod.method.hookMethod {
            before {
                if (!PermanentNsfwPatch.isEnabled()) return@before
                val subreddit = it.args.firstOrNull() ?: return@before
                if (subredditClass.isInstance(subreddit) && getOver18.invoke(subreddit) == true) {
                    it.result = null
                }
            }
        }

        RecentlyVisitedMapperFingerprint.method.hookMethod {
            before {
                if (!PermanentNsfwPatch.isEnabled()) return@before
                val subreddits = it.args[0] as? List<*> ?: return@before
                val filtered = subreddits.filter { item ->
                    item == null || !subredditClass.isInstance(item) || getOver18.invoke(item) != true
                }
                if (filtered.size != subreddits.size) {
                    it.args[0] = filtered
                }
            }
        }
    }.onFailure { ex ->
        Logger.printException({ "PermanentNsfw: recent subreddits hook failure" }, ex)
    }

    // endregion

    setExtensionIsPatchIncluded(PermanentNsfwPatch::class.java)
}
