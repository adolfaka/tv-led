package io.tvled.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VersionsTest {
    @Test fun numbersNotText() = assertTrue(Versions.compare("1.10.0", "1.9.0") > 0)
    @Test fun missingPartsAreZero() = assertEquals(0, Versions.compare("1.2", "1.2.0"))
    @Test fun older() = assertTrue(Versions.compare("1.0.0", "1.0.1") < 0)
    @Test fun suffixIgnored() = assertEquals(0, Versions.compare("2.0.0-beta", "2.0.0"))
}
