package io.github.nexalloy.revanced.meta.ads

import io.github.nexalloy.morphe.findMethodDirect
import io.github.nexalloy.morphe.strings

val adInjectorFingerprint = findMethodDirect {
    findMethod {
        matcher {
            strings("Is ad pod")
            paramCount(3)
            returnType("boolean")
        }
    }.single()
}