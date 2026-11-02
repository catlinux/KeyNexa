package io.github.catlinux.keynexa.ui.fields

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType

/**
 * A field for the day something expires, typed as `YYYY-MM-DD`. Leaving it empty means it does not expire.
 * [problem] is the text to show under the field when what was typed is not a day, or null when it is fine.
 */
@Suppress("LongParameterList")
@Composable
fun ExpiryField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    hint: String,
    problem: String?,
    modifier: Modifier = Modifier,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(text = label) },
        placeholder = { Text(text = hint) },
        singleLine = true,
        isError = problem != null,
        supportingText = problem?.let { { Text(text = it) } },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = modifier.fillMaxWidth(),
    )
}
