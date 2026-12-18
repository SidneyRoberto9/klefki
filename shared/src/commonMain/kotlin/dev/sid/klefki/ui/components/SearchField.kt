package dev.sid.klefki.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.sid.klefki.ui.theme.KlefkiColors
import dev.sid.klefki.ui.theme.KlefkiShapes
import dev.sid.klefki.ui.theme.KlefkiSpacing
import dev.sid.klefki.ui.theme.KlefkiType

enum class SearchFieldState { Default, Focus }

// Focus força a aparência focada (prévia/captura); com foco de verdade ela aparece sozinha.
@Composable
fun SearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "Buscar conta",
    state: SearchFieldState = SearchFieldState.Default,
) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val keyboard = LocalSoftwareKeyboardController.current
    val shape = RoundedCornerShape(KlefkiShapes.control)
    val highlighted = focused || state == SearchFieldState.Focus
    Row(
        modifier
            .fillMaxWidth()
            .height(KlefkiSpacing.touch)
            .background(KlefkiColors.surface2, shape)
            .border(1.dp, if (highlighted) KlefkiColors.accent else KlefkiColors.controlBorder, shape)
            .padding(start = KlefkiSpacing.s3),
        horizontalArrangement = Arrangement.spacedBy(KlefkiSpacing.s3),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        KIcon(IconName.Search, size = 20.dp, tint = KlefkiColors.inkDim)
        BasicTextField(
            value = query,
            onValueChange = onQueryChange,
            modifier = Modifier.weight(1f).semantics { text = AnnotatedString(placeholder) },
            textStyle = KlefkiType.md.copy(color = KlefkiColors.ink),
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
            interactionSource = source,
            cursorBrush = SolidColor(KlefkiColors.accent),
            decorationBox = { inner ->
                val preview = state == SearchFieldState.Focus && !focused
                Row(Modifier.fillMaxHeight(), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f, fill = false), contentAlignment = Alignment.CenterStart) {
                        if (query.isEmpty()) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (preview) Caret()
                                BasicText(placeholder, Modifier.clearAndSetSemantics {}, style = KlefkiType.md.copy(color = KlefkiColors.inkFaint), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        if (preview && query.isNotEmpty()) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                BasicText(query, style = KlefkiType.md.copy(color = KlefkiColors.ink), maxLines = 1)
                                Caret()
                            }
                        } else {
                            inner()
                        }
                    }
                }
            },
        )
        if (query.isNotEmpty()) ClearButton { onQueryChange("") }
    }
}

@Composable
private fun Caret() = Box(Modifier.size(width = 2.dp, height = 20.dp).background(KlefkiColors.accent))

@Composable
private fun ClearButton(onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    Box(
        Modifier
            .width(KlefkiSpacing.touch)
            .fillMaxHeight()
            .background(if (pressed) KlefkiColors.line else Color.Transparent, RoundedCornerShape(KlefkiShapes.control))
            .semantics { contentDescription = "Limpar busca" }
            .clickable(source, indication = null, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        KIcon(IconName.X, size = 20.dp, tint = if (pressed) KlefkiColors.ink else KlefkiColors.inkDim)
    }
}
