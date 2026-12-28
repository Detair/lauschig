package io.wolftown.lauschig.ui.setup

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation

/**
 * Shows [example] in an empty field, in [color], before the field has the focus.
 *
 * A Material text field with a label hides its placeholder until it is focused, so an empty address field
 * said only what it was called and not what belongs into it. The example is drawn only: the field's value
 * stays empty, and the cursor stays in front of it.
 */
internal class ExampleWhenEmpty(private val example: String, private val color: Color) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText =
        if (text.isEmpty() && example.isNotEmpty()) {
            TransformedText(AnnotatedString(example, SpanStyle(color = color)), NothingTyped)
        } else {
            TransformedText(text, OffsetMapping.Identity)
        }

    override fun equals(other: Any?): Boolean = other is ExampleWhenEmpty && other.example == example && other.color == color

    override fun hashCode(): Int = 31 * example.hashCode() + color.hashCode()

    /** Nothing is typed, so every place in the example is the start of the value. */
    private object NothingTyped : OffsetMapping {
        override fun originalToTransformed(offset: Int): Int = 0
        override fun transformedToOriginal(offset: Int): Int = 0
    }
}
