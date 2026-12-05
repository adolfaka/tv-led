package io.tvled.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class MatterCodeTest {
    @Test fun elevenDigitsAreGrouped() = assertEquals("1234-567-8901", formatCode("12345678901"))
    @Test fun otherCodesStayAsTheyAre() {
        assertEquals("123", formatCode("123"))
        assertEquals("MT:Y.K90", formatCode("MT:Y.K90"))
    }
}
