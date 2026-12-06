package com.github.devapro.pttdroid.data

import com.github.devapro.pttdroid.data.settings.FamilyPin
import kotlin.test.*

class FamilyPinTest {
    @Test fun leading_zeroes_are_preserved_and_wrong_pins_are_rejected() {
        val verifier = FamilyPin.create("0042")
        assertTrue(FamilyPin.verify("0042", verifier))
        assertFalse(FamilyPin.verify("0043", verifier))
        assertFalse(FamilyPin.verify("42", verifier))
        assertFalse(FamilyPin.verify("0042", ""))
        assertFalse(verifier.contains(":0042:"))
    }

    @Test fun salts_are_independent() {
        assertNotEquals(FamilyPin.create("1234"), FamilyPin.create("1234"))
    }

    @Test fun only_four_ascii_digits_are_accepted() {
        for (invalid in listOf("", "123", "12345", "abcd", "１２３４")) {
            assertFailsWith<IllegalArgumentException> { FamilyPin.create(invalid) }
        }
    }
}
