package com.github.devapro.pttdroid.data.settings

// The family onboarding and parental UI are currently Android/desktop only.
actual object FamilyPin {
    actual val supported = false
    actual fun create(pin: String): String = error("Family mode is not supported on iOS")
    actual fun verify(pin: String, verifier: String): Boolean = false
}
