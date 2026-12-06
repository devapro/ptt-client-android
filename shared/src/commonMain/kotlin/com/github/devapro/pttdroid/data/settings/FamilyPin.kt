package com.github.devapro.pttdroid.data.settings

/** Local parental UI gate. Not a substitute for OS-level device security. */
expect object FamilyPin {
    val supported: Boolean
    fun create(pin: String): String
    fun verify(pin: String, verifier: String): Boolean
}
