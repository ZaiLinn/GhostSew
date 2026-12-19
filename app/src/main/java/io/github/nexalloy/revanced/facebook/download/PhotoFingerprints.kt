package io.github.nexalloy.revanced.facebook.download

import io.github.nexalloy.morphe.findMethodListDirect
import java.lang.reflect.Modifier

internal val photoSaveActions = findMethodListDirect {
    findMethod {
        matcher {
            name("newSavePhotoAction")
            paramCount(1)
            returnType("android.view.MenuItem\$OnMenuItemClickListener")
        }
    }.filter { !Modifier.isAbstract(it.modifiers) }
}

internal val photoViewerMenus = findMethodListDirect {
    val action = photoSaveActions().singleOrNull() ?: return@findMethodListDirect emptyList()
    findMethod {
        matcher {
            addInvoke(action.descriptor)
            paramCount(10)
            returnType("void")
        }
    }.filter {
        val args = it.paramTypeNames
        args[0] == "android.view.Menu" && args[1] == "com.facebook.auth.usersession.FbUserSession" &&
            args[3] == GRAPHQL_STORY && args[4] == action.paramTypeNames.single() &&
            args.takeLast(4) == listOf("java.lang.String", "java.lang.String", "java.lang.String", "java.util.List")
    }
}

// The post sheet dispatches through the same interface as the video menu, including
// implementations for photos and shared posts which never call the video helper.
internal val postPhotoMenus = findMethodListDirect {
    val anchor = feedVideoMenus().singleOrNull() ?: return@findMethodListDirect emptyList()
    findMethod {
        matcher {
            name(anchor.name)
            paramCount(7)
            returnType("void")
        }
    }.filter {
        !Modifier.isAbstract(it.modifiers) && !Modifier.isStatic(it.modifiers) &&
            it.paramTypeNames == anchor.paramTypeNames && it.paramTypeNames[1] == "android.view.View"
    }
}
