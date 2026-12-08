package io.tvled.ui

import androidx.compose.ui.text.AnnotatedString
import org.junit.Assert.assertEquals
import org.junit.Test

class MatterCodeTest {
    @Test fun elevenDigitsAreGrouped() = assertEquals("1234-567-8901", formatCode("12345678901"))
    @Test fun otherCodesStayAsTheyAre() {
        assertEquals("123", formatCode("123"))
        assertEquals("MT:Y.K90", formatCode("MT:Y.K90"))
    }

    @Test fun dashesComeAsDigitsAreTyped() {
        assertEquals("1234", dashCode("1234"))
        assertEquals("1234-5", dashCode("12345"))
        assertEquals("1234-567-8", dashCode("12345678"))
        assertEquals("1234-567-8901-23456-78901", dashCode("123456789012345678901"))
    }

    @Test fun theCursorSkipsTheDashes() {
        val t = CodeDashes.filter(AnnotatedString("12345678"))
        assertEquals("1234-567-8", t.text.text)
        val map = t.offsetMapping
        assertEquals(listOf(0, 4, 6, 10), listOf(0, 4, 5, 8).map(map::originalToTransformed))
        // Every place in the shown text maps back into the digits, a dash to the digit before it.
        assertEquals(listOf(0, 4, 4, 5, 7, 7, 8), listOf(0, 4, 5, 6, 8, 9, 10).map(map::transformedToOriginal))
    }
}
