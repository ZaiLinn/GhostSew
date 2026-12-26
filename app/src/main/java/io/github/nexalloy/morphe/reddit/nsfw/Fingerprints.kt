/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4869
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package io.github.nexalloy.morphe.reddit.nsfw

import io.github.nexalloy.AllowAbstract
import io.github.nexalloy.SkipTest
import io.github.nexalloy.morphe.Fingerprint
import io.github.nexalloy.morphe.ParameterizedFingerprintKey
import io.github.nexalloy.morphe.InstructionLocation.MatchAfterImmediately
import io.github.nexalloy.morphe.InstructionLocation.MatchAfterWithin
import io.github.nexalloy.morphe.InstructionLocation.MatchBeforeWithin
import io.github.nexalloy.morphe.Opcode
import io.github.nexalloy.morphe.ResourceType
import io.github.nexalloy.morphe.StrictQuery
import io.github.nexalloy.morphe.checkCast
import io.github.nexalloy.morphe.fieldAccess
import io.github.nexalloy.morphe.findFieldDirect
import io.github.nexalloy.morphe.findFieldListDirect
import io.github.nexalloy.morphe.findMethodDirect
import io.github.nexalloy.morphe.findMethodListDirect
import io.github.nexalloy.morphe.literal
import io.github.nexalloy.morphe.methodCall
import io.github.nexalloy.morphe.newInstance
import io.github.nexalloy.morphe.opcode
import io.github.nexalloy.morphe.resourceLiteral
import io.github.nexalloy.morphe.string

internal const val ACCOUNT_PREFERENCES_CLASS = "Lcom/reddit/domain/model/AccountPreferences;"
internal const val NSFW_BOTTOM_SHEET_CLASS = "Lcom/reddit/agegating/impl/nsfw/composables/NsfwBottomSheet;"
internal const val POST_DETAIL_VIEW_MODEL_CLASS = "Lcom/reddit/postdetail/refactor/RedditPostDetailViewModel;"
internal const val PROFILE_DETAILS_VIEW_MODEL_CLASS = "Lcom/reddit/profile/viewmodel/ProfileDetailsViewModel;"

internal class NsfwSettingFingerprint(override val cacheArgument: String) : Fingerprint(
    returnType = "V",
    filters = listOf(resourceLiteral(ResourceType.STRING, cacheArgument)),
), ParameterizedFingerprintKey

internal fun constructorFieldFingerprint(definingClass: String, fieldType: String) = Fingerprint(
    definingClass = definingClass,
    name = "<init>",
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = fieldType,
        ),
    ),
)

// region Shared.

/**
 * Preference repository getter of the native NSFW viewing setting.
 * Also reads the saved setting of anonymous browsing, unlike the account model.
 */
@StrictQuery
internal object NsfwViewingPreferenceFingerprint : Fingerprint(
    returnType = "Z",
    parameters = listOf(),
    filters = listOf(
        string("nsfw_over18_enabled"),
        methodCall(
            definingClass = ACCOUNT_PREFERENCES_CLASS,
            name = "getOver18",
        ),
    ),
)

/**
 * Opens the home screen when declining the NSFW warning.
 */
@StrictQuery
internal object NsfwHomeNavigationFingerprint : Fingerprint(
    returnType = "V",
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            type = "Lkotlin/jvm/functions/Function0;",
        ),
        methodCall(smali = "Lkotlin/jvm/functions/Function0;->invoke()Ljava/lang/Object;"),
        newInstance("Landroid/content/Intent;"),
        string("com.reddit.frontpage.main_toast_message"),
    ),
)

internal val nsfwHomeContextProviderField = findFieldDirect {
    NsfwHomeNavigationFingerprint.instructionMatches.first().instruction.fieldRef!!
}

/**
 * Static method that replaces the current screen with another screen.
 */
@StrictQuery
internal object ReplaceScreenFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("Landroid/content/Context;", "Lcom/reddit/screen/BaseScreen;"),
    filters = listOf(
        methodCall(
            returnType = "V",
            parameters = listOf("Lcom/reddit/screen/BaseScreen;", "Lcom/reddit/screen/BaseScreen;"),
        ),
    ),
)

// endregion

// region Fix NSFW warning: Prevent NSFW content flashing.

internal object PostLoadedNsfwIncognitoVerifyEventHandlerConstructorFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/postdetail/refactor/events/handlers/PostLoadedNsfwIncognitoVerifyEventHandler;",
    name = "<init>",
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            name = "preferenceRepository",
        ),
    ),
)

internal object PostDetailPostStateToStringFingerprint : Fingerprint(
    name = "toString",
    parameters = listOf(),
    returnType = "Ljava/lang/String;",
    filters = listOf(
        string("PostDetailPostState(link="),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "Lcom/reddit/domain/model/Link;",
            location = MatchAfterWithin(5),
        ),
    ),
)

internal val postDetailPostStateLinkField = findFieldDirect {
    PostDetailPostStateToStringFingerprint.instructionMatches[1].instruction.fieldRef!!
}

@StrictQuery
internal object PostDetailStateProducerFingerprint : Fingerprint(
    filters = listOf(
        string("PostDetailStateProducer::updatePostViewState"),
        methodCall(returnType = "Lcom/reddit/presentation/listing/model/LinkPresentationModel;"),
        // Field of the link presentation model mapper.
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            location = MatchBeforeWithin(6),
        ),
    ),
)

internal val postDetailMapperField = findFieldDirect {
    PostDetailStateProducerFingerprint.instructionMatches.last().instruction.fieldRef!!
}

/**
 * Creates the post view state. If the post has no link yet, the empty post view state is returned early.
 */
@StrictQuery
internal object PostUnitViewStateFingerprint : Fingerprint(
    definingClass = POST_DETAIL_VIEW_MODEL_CLASS,
    filters = listOf(
        // The link is also read earlier, so match the read after this effect.
        newInstance($$"Lcom/reddit/postdetail/refactor/RedditPostDetailViewModel$viewState$2$1;"),
        fieldAccess(
            reference = { PostDetailPostStateToStringFingerprint.instructionMatches[1].instruction.fieldRef!! },
            opcode = Opcode.IGET_OBJECT,
        ),
        methodCall(
            definingClass = $$"Lcom/reddit/postdetail/refactor/RedditPostDetailViewModel$viewState$postUnitViewState$1$1;",
            name = "<init>",
        ),
    ),
)

internal object ProfileToStringFingerprint : Fingerprint(
    name = "toString",
    parameters = listOf(),
    returnType = "Ljava/lang/String;",
    filters = listOf(
        string(", isProfileNsfw="),
        fieldAccess(
            opcode = Opcode.IGET_BOOLEAN,
            definingClass = "this",
            location = MatchAfterWithin(6),
        ),
    ),
)

internal val profileNsfwField = findFieldDirect {
    ProfileToStringFingerprint.instructionMatches.last().instruction.fieldRef!!
}

/**
 * Publishes the loaded profile to the profile header and feed.
 */
@StrictQuery
internal object PublishProfileDetailsFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/profile/viewmodel/",
    filters = listOf(
        newInstance($$"Lcom/reddit/profile/viewmodel/ProfileDetailsViewModel$loadProfileDetails$1$"),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = PROFILE_DETAILS_VIEW_MODEL_CLASS,
        ),
        methodCall(
            returnType = "V",
            parameters = listOf("Ljava/lang/Object;"),
            location = MatchAfterImmediately(),
        ),
        fieldAccess(
            opcode = Opcode.SGET_OBJECT,
            definingClass = "Lkotlin/Unit;",
        ),
    ),
)

internal val publishProfileEmitMethod = findMethodDirect {
    PublishProfileDetailsFingerprint.instructionMatches[2].instruction.methodRef!!
}

// endregion

// region Fix NSFW warning: Navigation.

@StrictQuery
internal object ShowNsfwBottomSheetFingerprint : Fingerprint(
    returnType = "V",
    filters = listOf(
        newInstance(NSFW_BOTTOM_SHEET_CLASS),
        methodCall(
            returnType = "V",
            parameters = listOf("Landroid/content/Context;", "Lcom/reddit/screen/BaseScreen;", "L"),
        ),
    ),
)

internal val showNsfwBottomSheetAddMethod = findMethodDirect {
    ShowNsfwBottomSheetFingerprint.instructionMatches.last().instruction.methodRef!!
}

internal object NsfwBottomSheetViewModelConstructorFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/agegating/impl/nsfw/NsfwBottomSheetViewModel;",
    name = "<init>",
    filters = listOf(
        // Navigate back callback.
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            type = "Lkotlin/jvm/functions/Function0;",
        ),
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            type = "Ljava/lang/String;",
        ),
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            type = "Lcom/reddit/session/mode/common/SessionMode;",
        ),
    ),
)

internal val nsfwBottomSheetNavigateBackField = findFieldDirect {
    NsfwBottomSheetViewModelConstructorFingerprint.instructionMatches.first().instruction.fieldRef!!
}

@StrictQuery
internal object NsfwBottomSheetHandleEventFingerprint : Fingerprint(
    definingClass = $$"Lcom/reddit/agegating/impl/nsfw/NsfwBottomSheetViewModel$1;",
    name = $$"access$invokeSuspend$handleEvent",
    returnType = "Ljava/lang/Object;",
    filters = listOf(
        methodCall(
            returnType = "Z",
            parameters = listOf("Lcom/reddit/session/mode/common/SessionMode;"),
        ),
        methodCall(reference = { NsfwHomeNavigationFingerprint() }),
        fieldAccess(
            opcode = Opcode.SGET_OBJECT,
            definingClass = "Lkotlin/Unit;",
        ),
    ),
)

@StrictQuery
internal object NsfwBottomSheetBackHandlerFingerprint : Fingerprint(
    definingClass = NSFW_BOTTOM_SHEET_CLASS,
    filters = listOf(
        methodCall(
            returnType = "V",
            parameters = listOf("I", "I", "L", "Lkotlin/jvm/functions/Function0;", "Z"),
        ),
    ),
)

internal val nsfwBottomSheetBackHandlerMethod = findMethodDirect {
    NsfwBottomSheetBackHandlerFingerprint.instructionMatches.first().instruction.methodRef!!
}

// endregion

// region Permanently disable NSFW content.

@StrictQuery
internal object SearchNsfwHeaderFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/search/combined/ui/composables/",
    returnType = "V",
    filters = listOf(
        resourceLiteral(ResourceType.STRING, "click_label_search_show_nsfw"),
        resourceLiteral(ResourceType.STRING, "click_label_search_hide_nsfw"),
    ),
)

internal object FilterValuesConstructorFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/search/domain/model/FilterValues;",
    name = "<init>",
    returnType = "V",
    parameters = listOf(
        "Lcom/reddit/domain/model/search/Query;",
        "Lcom/reddit/search/domain/model/SearchSortType;",
        "Lcom/reddit/search/domain/model/SearchSortTimeFrame;",
        "Z", // Safe search.
        "Ljava/util/List;",
        "Ljava/util/List;",
        "Ljava/lang/String;",
        "Ljava/util/Map;",
        "Ljava/util/List;",
    ),
)

internal object LeaveIncognitoModeScreenCreateViewFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/incognito/screens/leave/LeaveIncognitoModeScreen;",
    returnType = "Landroid/view/View;",
    parameters = listOf("Landroid/view/LayoutInflater;", "Landroid/view/ViewGroup;"),
)

/** The active user component is recreated when Reddit switches sessions. */
@StrictQuery
internal object ActiveUserComponentFingerprint : Fingerprint(
    definingClass = $$"Lcom/reddit/frontpage/di/RedditComponentHolder$asyncInit$1$2;",
    name = "get",
    filters = listOf(
        methodCall(definingClass = "Lcom/reddit/frontpage/di/", parameters = emptyList(), returnType = "L"),
    ),
)

@get:AllowAbstract
internal val activeUserComponentGetMethod = findMethodDirect {
    ActiveUserComponentFingerprint.instructionMatches.first().instruction.methodRef!!
}

internal val activeUserComponentPreferencesMethod = findMethodDirect {
    val componentType = ActiveUserComponentFingerprint.instructionMatches.first().instruction.methodRef!!.returnType!!.descriptor
    val prefRepoType = PostLoadedNsfwIncognitoVerifyEventHandlerConstructorFingerprint
        .instructionMatches.first().instruction.fieldRef!!.typeSign
    userComponentPreferencesFingerprint(componentType, prefRepoType)()
}

internal val onClickImageMethod = findMethodDirect {
    feedImageClickFingerprint("OnClickImageEventHandler")()
}

internal val onClickImageLinkField = findFieldDirect {
    feedImageClickFingerprint("OnClickImageEventHandler").instructionMatches.first().instruction.fieldRef!!
}

internal val onClickGalleryImageMethod = findMethodDirect {
    feedImageClickFingerprint("OnClickGalleryImageEventHandler")()
}

internal val onClickGalleryImageLinkField = findFieldDirect {
    feedImageClickFingerprint("OnClickGalleryImageEventHandler").instructionMatches.first().instruction.fieldRef!!
}

internal val postDetailMapperPreferencesField = findFieldDirect {
    val mapperType = PostDetailStateProducerFingerprint.instructionMatches.last().instruction.fieldRef!!.typeSign
    val prefRepoType = PostLoadedNsfwIncognitoVerifyEventHandlerConstructorFingerprint
        .instructionMatches.first().instruction.fieldRef!!.typeSign
    constructorFieldFingerprint(mapperType, prefRepoType).instructionMatches.first().instruction.fieldRef!!
}

internal val postDetailProducerField = findFieldDirect {
    val producerType = PostDetailStateProducerFingerprint.instructionMatches.last().instruction.fieldRef!!.declaredClass.descriptor
    constructorFieldFingerprint(POST_DETAIL_VIEW_MODEL_CLASS, producerType).instructionMatches.first().instruction.fieldRef!!
}

internal val profileDetailsContextField = findFieldDirect {
    val contextHolderType = NsfwHomeNavigationFingerprint.instructionMatches.first().instruction.fieldRef!!.declaredClass.descriptor
    constructorFieldFingerprint(PROFILE_DETAILS_VIEW_MODEL_CLASS, contextHolderType).instructionMatches.first().instruction.fieldRef!!
}

internal val profileDetailsPreferencesField = findFieldDirect {
    val prefRepoType = PostLoadedNsfwIncognitoVerifyEventHandlerConstructorFingerprint
        .instructionMatches.first().instruction.fieldRef!!.typeSign
    constructorFieldFingerprint(PROFILE_DETAILS_VIEW_MODEL_CLASS, prefRepoType).instructionMatches.first().instruction.fieldRef!!
}

internal fun userComponentPreferencesFingerprint(
    componentType: String,
    preferenceRepositoryType: String,
) = Fingerprint(
    interfaces = listOf(componentType),
    parameters = emptyList(),
    returnType = preferenceRepositoryType,
)

internal fun feedImageClickFingerprint(eventHandler: String) = Fingerprint(
    definingClass = "Lcom/reddit/feeds/impl/ui/actions/$eventHandler\$handleEvent\$",
    name = "invokeSuspend",
    returnType = "Ljava/lang/Object;",
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            name = "\$link",
            type = "Lcom/reddit/domain/model/Link;",
        ),
        fieldAccess(opcode = Opcode.SGET_OBJECT, type = "Lkotlin/Unit;"),
    ),
)

internal class AccountPreferenceGetterFingerprint(override val cacheArgument: String) : Fingerprint(
    definingClass = ACCOUNT_PREFERENCES_CLASS,
    name = cacheArgument,
    returnType = "Z",
    parameters = listOf(),
), ParameterizedFingerprintKey

@AllowAbstract
internal object SafeSearchGetValueFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/domain/SafeSearch;",
    name = "getValue",
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
)

internal object AccountPreferencesSetOver18Fingerprint : Fingerprint(
    definingClass = ACCOUNT_PREFERENCES_CLASS,
    name = "setOver18",
    returnType = "V",
    parameters = listOf("Z"),
)

@StrictQuery
internal object NsfwBottomSheetContentHeightFingerprint : Fingerprint(
    filters = listOf(
        string("nsfw_bottom_sheet_content"),
        literal(256f),
        methodCall(
            returnType = "L",
            parameters = listOf("L", "F"),
            location = MatchAfterImmediately(),
        ),
    ),
)

internal val nsfwBottomSheetHeightCall = findMethodDirect {
    NsfwBottomSheetContentHeightFingerprint.instructionMatches.last().instruction.methodRef!!
}

/**
 * Buttons of the NSFW bottom sheet. The first button turns on NSFW content.
 */
@StrictQuery
internal object NsfwBottomSheetButtonsFingerprint : Fingerprint(
    returnType = "Ljava/lang/Object;",
    filters = listOf(
        resourceLiteral(ResourceType.STRING, "nsfw_description"),
        methodCall(
            definingClass = "Lcom/reddit/ui/compose/ds/",
            returnType = "V",
        ),
        string("nsfw_button_sheet_cancel"),
    ),
)

internal val nsfwBottomSheetOptInButtonCall = findMethodDirect {
    NsfwBottomSheetButtonsFingerprint.instructionMatches[1].instruction.methodRef!!
}

/**
 * NSFW dialog, where the positive button turns on NSFW content.
 */
@SkipTest
@StrictQuery
internal object NsfwDialogFingerprint : Fingerprint(
    filters = listOf(
        resourceLiteral(ResourceType.STRING, "nsfw_dialog_title"),
        methodCall(
            name = "setPositiveButton",
            parameters = listOf("I", "Landroid/content/DialogInterface\$OnClickListener;"),
        ),
    ),
)

internal val nsfwDialogMethods = findMethodListDirect {
    NsfwDialogFingerprint.matchAll(1..2).map { it.method }
}

internal val nsfwDialogPositiveButtonMethods = findMethodListDirect {
    NsfwDialogFingerprint.matchAll(1..2).map { it.instructionMatches[1].instruction.methodRef!! }
}

/**
 * Shows the NSFW bottom sheet or the NSFW dialog, based on a feature flag.
 */
@StrictQuery
internal object ShowNsfwAlertFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("Lkotlin/jvm/functions/Function0;"),
    filters = listOf(
        methodCall(smali = "Ljava/lang/Boolean;->booleanValue()Z"),
        opcode(
            opcode = Opcode.MOVE_RESULT,
            location = MatchAfterImmediately(),
        ),
        newInstance("Lcom/reddit/safety/roadblocks/nsfw/NsfwCommunityBottomSheet;"),
    ),
)

/**
 * Field traversal inside [ShowNsfwAlertFingerprint] from `this` to the lazy flag slot holding the
 * NSFW bottom-sheet feature flag (`this.i.b.c` in 2026.39.1).
 */
internal val showNsfwAlertFlagFieldChain = findFieldListDirect {
    val match = ShowNsfwAlertFingerprint.match()
    val boolIndex = match.instructionMatches[0].index
    val getterIndex = match.method.instructions.take(boolIndex)
        .indexOfLast { ins ->
            val methodRef = ins.methodRef
            methodRef != null && methodRef.declaredClass?.descriptor != "Ljava/lang/Boolean;"
        }
    check(getterIndex > 0) { "NSFW alert flag getter not found" }
    match.method.instructions.take(getterIndex)
        .filter { it.opcode == Opcode.IGET_OBJECT.opCode }
        .map { it.fieldRef!! }
        .also { check(it.isNotEmpty()) { "NSFW alert flag field chain is empty" } }
}

/**
 * The `Lazy.getValue()` interface method read by [ShowNsfwAlertFingerprint]. Used only to obtain
 * the host `Lazy` interface type and getter name for a scoped proxy — never hooked globally.
 */
@get:AllowAbstract
internal val showNsfwAlertFlagLazyGetter = findMethodDirect {
    val match = ShowNsfwAlertFingerprint.match()
    val boolIndex = match.instructionMatches[0].index
    match.method.instructions.take(boolIndex)
        .last { ins ->
            val methodRef = ins.methodRef
            methodRef != null && methodRef.declaredClass?.descriptor != "Ljava/lang/Boolean;"
        }.methodRef!!
}

internal object SearchBannerViewStateToStringFingerprint : Fingerprint(
    name = "toString",
    parameters = listOf(),
    returnType = "Ljava/lang/String;",
    filters = listOf(
        string("SearchBannerViewState(id="),
        string(", bannerBehaviors="),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            location = MatchAfterWithin(5),
        ),
        string(", isDismissed="),
        fieldAccess(
            opcode = Opcode.IGET_BOOLEAN,
            definingClass = "this",
            location = MatchAfterWithin(5),
        ),
    ),
)

internal val searchBannerBehaviorsField = findFieldDirect {
    SearchBannerViewStateToStringFingerprint.instructionMatches[2].instruction.fieldRef!!
}

internal val searchBannerDismissedField = findFieldDirect {
    SearchBannerViewStateToStringFingerprint.instructionMatches[4].instruction.fieldRef!!
}

internal object SearchBannerViewStateConstructorFingerprint : Fingerprint(
    classFingerprint = SearchBannerViewStateToStringFingerprint,
    name = "<init>",
    returnType = "V",
    filters = listOf(
        opcode(Opcode.RETURN_VOID),
    ),
)

internal object SearchBannerBehaviorsToStringFingerprint : Fingerprint(
    name = "toString",
    parameters = listOf(),
    returnType = "Ljava/lang/String;",
    filters = listOf(
        string("SearchBannerBehaviors(cta="),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            location = MatchAfterWithin(5),
        ),
    ),
)

internal val searchBannerActionField = findFieldDirect {
    SearchBannerBehaviorsToStringFingerprint.instructionMatches.last().instruction.fieldRef!!
}

internal object SearchAdjustNsfwSettingsBehaviorToStringFingerprint : Fingerprint(
    name = "toString",
    parameters = listOf(),
    returnType = "Ljava/lang/String;",
    filters = listOf(
        string("SearchAdjustNsfwSettingsBehavior(id="),
    ),
)

internal object SearchAgeVerificationFlowBehaviorToStringFingerprint : Fingerprint(
    name = "toString",
    parameters = listOf(),
    returnType = "Ljava/lang/String;",
    filters = listOf(
        string("SearchAgeVerificationFlowBehavior(id="),
    ),
)

internal object SearchDropdownToStringFingerprint : Fingerprint(
    name = "toString",
    parameters = listOf(),
    returnType = "Ljava/lang/String;",
    filters = listOf(
        string("SearchDropdown(id="),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "Ljava/util/List;",
        ),
    ),
)

internal val searchDropdownOptionsField = findFieldDirect {
    SearchDropdownToStringFingerprint.instructionMatches.last().instruction.fieldRef!!
}

/**
 * Maps a search filter to its UI model. Parses the options of a safe search dropdown.
 */
@StrictQuery
internal object SearchFilterUiModelFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/search/combined/ui/CombinedSearchResultsViewModel;",
    filters = listOf(
        methodCall(returnType = "Lcom/reddit/domain/SafeSearch;"),
    ),
)

internal val safeSearchParserMethod = findMethodDirect {
    SearchFilterUiModelFingerprint.instructionMatches.first().instruction.methodRef!!
}

/**
 * Saves a community as recently visited.
 */
@StrictQuery
internal object SetUpSubredditFingerprint : Fingerprint(
    definingClass = $$"Lcom/reddit/screens/pager/v2/SubredditPagerViewModel$setUpSubreddit$3;",
    name = "invokeSuspend",
    returnType = "Ljava/lang/Object;",
    filters = listOf(
        methodCall(
            returnType = "Ljava/lang/Object;",
            parameters = listOf(
                "Lcom/reddit/domain/model/Subreddit;",
                "Lkotlin/coroutines/jvm/internal/ContinuationImpl;",
            ),
        ),
    ),
)

internal val saveRecentSubredditMethod = findMethodDirect {
    SetUpSubredditFingerprint.instructionMatches.first().instruction.methodRef!!
}

/**
 * Maps recently visited communities to the rows of the community drawer and the recently visited screen.
 */
@StrictQuery
internal object RecentlyVisitedMapperFingerprint : Fingerprint(
    returnType = "Ljava/util/ArrayList;",
    parameters = listOf("Ljava/util/List;", "Z"),
    filters = listOf(
        checkCast("Lcom/reddit/domain/model/Subreddit;"),
        methodCall(smali = "Lcom/reddit/domain/model/Subreddit;->getSubredditType()Ljava/lang/String;"),
    ),
)

// endregion
