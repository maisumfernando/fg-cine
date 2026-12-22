package com.fgcine.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/**
 * Um campo de texto de uma linha.
 * @param onDone chamado no "concluir" do teclado e quando o campo perde o foco: é a hora de guardar.
 */
@Composable
fun FgTextField(
    value: String,
    onChange: (String) -> Unit,
    placeholder: String,
    helpId: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    clearable: Boolean = false,
    imeAction: ImeAction = ImeAction.Done,
    onDone: () -> Unit = {},
) {
    val focus = LocalFocusManager.current
    var focused by remember { mutableStateOf(false) }
    Row(
        modifier
            .fillMaxWidth()
            .clip(FgShapes.Medium)
            .background(FgColors.CardHigh)
            .border(1.dp, if (focused) FgColors.Amber.copy(alpha = 0.7f) else Color.Transparent, FgShapes.Medium)
            .heightIn(min = FgSpace.Touch)
            .padding(start = 14.dp, end = if (clearable && value.isNotEmpty()) 0.dp else 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (icon != null) Icon(icon, null, tint = FgColors.TextSecondary, modifier = Modifier.size(20.dp))
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (value.isEmpty()) Text(placeholder, style = FgType.Body.copy(color = FgColors.TextTertiary), maxLines = 1, overflow = TextOverflow.Ellipsis)
            BasicTextField(
                value, onChange,
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics { contentDescription = placeholder }
                    .onFocusChanged { state ->
                        if (focused && !state.isFocused) onDone()
                        focused = state.isFocused
                    },
                singleLine = true,
                textStyle = FgType.Body,
                cursorBrush = SolidColor(FgColors.Amber),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = imeAction),
                keyboardActions = KeyboardActions(onAny = { focus.clearFocus() }),
            )
        }
        if (clearable && value.isNotEmpty()) FgIconButton(FgIcons.Close, helpId, "Limpar", { onChange("") }, tint = FgColors.TextSecondary)
    }
}
