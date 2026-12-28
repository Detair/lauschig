package io.wolftown.lauschig.ui.setup

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import org.junit.Assert.assertEquals
import org.junit.Test

class ExampleWhenEmptyTest {
    private val example = ExampleWhenEmpty("192.168.1.10:13378", Color.Gray)

    @Test
    fun anEmptyField_showsTheExample_andKeepsTheCursorAtTheStart() {
        val shown = example.filter(AnnotatedString(""))

        assertEquals("192.168.1.10:13378", shown.text.text)
        assertEquals(0, shown.offsetMapping.originalToTransformed(0))
        assertEquals(0, shown.offsetMapping.transformedToOriginal(7))
        assertEquals(0, shown.offsetMapping.transformedToOriginal(18))
    }

    @Test
    fun aTypedAddress_isShownAsTyped() {
        val shown = example.filter(AnnotatedString("nas.local"))

        assertEquals("nas.local", shown.text.text)
        assertEquals(4, shown.offsetMapping.originalToTransformed(4))
        assertEquals(4, shown.offsetMapping.transformedToOriginal(4))
    }
}
