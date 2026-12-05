package io.tvled.keypage

import org.junit.Assert.assertEquals
import org.junit.Test

class FormFieldTest {
    @Test fun decodes() = assertEquals("y0_a b+c", KeyPage.formField("x=1&key=y0_a+b%2Bc", "key"))
    @Test fun missing() = assertEquals("", KeyPage.formField("x=1", "key"))
    @Test fun badEncodingIsEmptyNotACrash() = assertEquals("", KeyPage.formField("key=%zz%", "key"))
    @Test fun nameMustMatchExactly() = assertEquals("", KeyPage.formField("keys=1&akey=2", "key"))
}
