package dev.sid.klefki.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.keyframes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import dev.sid.klefki.ui.theme.KlefkiColors
import dev.sid.klefki.ui.theme.KlefkiShapes
import dev.sid.klefki.ui.theme.KlefkiSpacing
import dev.sid.klefki.ui.theme.KlefkiType
import dev.sid.klefki.ui.theme.LocalReduceMotion

enum class TextFieldState { Rest, Focus, Error, Disabled, Copied }

// Secret = segredo Base32 agrupado de 4 em 4; Password = senha do backup, uma linha só;
// Links = vários otpauth:// colados, várias linhas, sem máscara (o conteúdo é segredo, mas precisa ficar legível).
// Words = as 12 palavras do código de recuperação: um campo de várias linhas, sem máscara e sem aprendizado do IME.
enum class TextFieldVariant { Text, Secret, Password, Links, Words }

private const val SECRET_GROUP = 4

// Secret, Password, Links e Words: sem autocorreção nem maiúscula automática, e o IME não aprende o conteúdo.
// Compose não tem VisiblePassword; Password é o único tipo que o Android garante sem aprendizado do IME.
// A tecla de ação é [imeAction]: Done no último campo do formulário, Next nos que têm outro campo depois (o Compose
// já move o foco no Next). Links mantém a quebra de linha, e o Secret ainda descarta \n (teclado físico).
internal fun TextFieldVariant.defaultKeyboard(imeAction: ImeAction = ImeAction.Done): KeyboardOptions = when (this) {
    TextFieldVariant.Text -> KeyboardOptions(imeAction = imeAction)
    TextFieldVariant.Secret, TextFieldVariant.Password -> KeyboardOptions(
        capitalization = KeyboardCapitalization.None,
        autoCorrectEnabled = false,
        keyboardType = KeyboardType.Password,
        imeAction = imeAction,
    )
    TextFieldVariant.Links, TextFieldVariant.Words -> KeyboardOptions(
        capitalization = KeyboardCapitalization.None,
        autoCorrectEnabled = false,
        keyboardType = KeyboardType.Password,
        imeAction = ImeAction.Default,
    )
}

// O Doop separa os grupos com word-spacing de 4px; aqui o espaço ganha tracking extra (Compose não tem word-spacing).
private val GROUP_GAP = 0.3.em

internal class FieldEdit(val field: TextFieldValue, val emit: String?)

// Uma edição vinda do teclado: [emit] é o texto a avisar ao pai, ou null se o texto não mudou (só o cursor).
// Compara com o que o campo mostrava e nunca com o `value` do pai, que fica velho entre duas edições rápidas
// (digitar e apagar antes de recompor perderia o apagar). Secret descarta `\n`.
internal fun editField(current: TextFieldValue, incoming: TextFieldValue, secret: Boolean): FieldEdit {
    val text = if (secret) incoming.text.replace("\n", "") else incoming.text
    val field = if (text == incoming.text) incoming else TextFieldValue(text, TextRange(text.length))
    return FieldEdit(field, text.takeIf { it != current.text })
}

// Insere um espaço a cada 4 caracteres só na exibição: o valor guardado segue sem espaços.
private object SecretGrouping : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val grouped = text.text.chunked(SECRET_GROUP).joinToString(" ")
        val spaced = buildAnnotatedString {
            append(grouped)
            grouped.forEachIndexed { i, c -> if (c == ' ') addStyle(SpanStyle(letterSpacing = GROUP_GAP), i, i + 1) }
        }
        val mapping = object : OffsetMapping {
            override fun originalToTransformed(offset: Int) = if (offset == 0) 0 else offset + (offset - 1) / SECRET_GROUP
            override fun transformedToOriginal(offset: Int) = offset - offset / (SECRET_GROUP + 1)
        }
        return TransformedText(spaced, mapping)
    }
}

@Composable
fun TextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    state: TextFieldState = TextFieldState.Rest,
    variant: TextFieldVariant = TextFieldVariant.Text,
    placeholder: String = "",
    helper: String = "",
    masked: Boolean = variant == TextFieldVariant.Password,
    readOnly: Boolean = false,
    keyboardOptions: KeyboardOptions? = null,
    // Next nos campos que têm outro campo depois; Done (padrão) no último. O Done fecha o teclado e chama [onDone] (salvar, se der).
    imeAction: ImeAction = ImeAction.Done,
    onDone: (() -> Unit)? = null,
    // Padrão: uma linha, menos no Secret, no Links e no Words. Texto colado em várias linhas (lista otpauth://) passa false e [minLines].
    singleLine: Boolean = variant != TextFieldVariant.Secret && variant != TextFieldVariant.Links && variant != TextFieldVariant.Words,
    minLines: Int = 1,
    action: (@Composable () -> Unit)? = null,
) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val keyboard = LocalSoftwareKeyboardController.current
    // O cursor nasce no fim do texto que já veio preenchido (renomear): com String o Compose o põe no começo.
    var field by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    if (field.text != value) field = TextFieldValue(value, TextRange(value.length))
    val disabled = state == TextFieldState.Disabled
    val error = state == TextFieldState.Error
    val shape = RoundedCornerShape(KlefkiShapes.control)
    val shake = remember { Animatable(0f) }
    val reduceMotion = LocalReduceMotion.current
    LaunchedEffect(error) {
        if (error && !reduceMotion) {
            shake.snapTo(0f)
            shake.animateTo(0f, keyframes {
                durationMillis = 300
                -6f at 50
                6f at 100
                -6f at 150
                6f at 200
                -6f at 250
                0f at 300
            })
        }
    }
    val highlighted = state == TextFieldState.Focus || focused
    val borderColor = when {
        error -> KlefkiColors.danger
        highlighted || state == TextFieldState.Copied -> KlefkiColors.accent
        else -> KlefkiColors.controlBorder
    }
    val boxBackground = when {
        state == TextFieldState.Copied -> KlefkiColors.accentSoft
        disabled -> Color.Transparent
        else -> KlefkiColors.surface
    }
    val textColor = if (disabled) KlefkiColors.inkFaint else KlefkiColors.ink
    val baseStyle = KlefkiType.md.copy(color = textColor)
    val textStyle = when (variant) {
        TextFieldVariant.Secret -> baseStyle.copy(letterSpacing = 0.04.em)
        TextFieldVariant.Password -> baseStyle.copy(letterSpacing = 0.12.em)
        TextFieldVariant.Text, TextFieldVariant.Links, TextFieldVariant.Words -> baseStyle
    }
    val transformation = when {
        masked -> PasswordVisualTransformation('•')
        variant == TextFieldVariant.Secret -> SecretGrouping
        else -> VisualTransformation.None
    }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(KlefkiSpacing.s2)) {
        // O rótulo visível sai da árvore de acessibilidade: o campo o carrega na própria semântica (rótulo + valor + erro num nó só).
        BasicText(
            label,
            Modifier.clearAndSetSemantics {},
            style = KlefkiType.sm.copy(color = if (disabled) KlefkiColors.inkFaint else KlefkiColors.inkDim),
        )
        Row(
            Modifier
                .fillMaxWidth()
                .graphicsLayer { translationX = shake.value.dp.toPx() }
                .heightIn(min = 52.dp)
                .background(boxBackground, shape)
                .then(
                    if (disabled) Modifier.dashedBorder(borderColor, KlefkiShapes.control)
                    else Modifier.border(1.dp, borderColor, shape),
                )
                .padding(start = KlefkiSpacing.s4),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicTextField(
                value = field,
                onValueChange = {
                    // Compara com o que o campo mostrava (não com `value`, que pode estar velho entre duas
                    // edições rápidas): só avisa o pai quando o texto mudou de fato.
                    val edit = editField(field, it, variant == TextFieldVariant.Secret)
                    field = edit.field
                    edit.emit?.let(onValueChange)
                },
                modifier = Modifier
                    .weight(1f)
                    .semantics {
                        text = AnnotatedString(label)
                        if (error && helper.isNotEmpty()) error(helper)
                    },
                enabled = !disabled,
                readOnly = readOnly,
                textStyle = textStyle,
                singleLine = singleLine,
                minLines = minLines,
                visualTransformation = transformation,
                keyboardOptions = keyboardOptions ?: variant.defaultKeyboard(imeAction),
                keyboardActions = KeyboardActions(onDone = {
                    keyboard?.hide()
                    onDone?.invoke()
                }),
                interactionSource = source,
                cursorBrush = SolidColor(KlefkiColors.accent),
                decorationBox = { inner ->
                    Box(Modifier.padding(top = KlefkiSpacing.s3, bottom = KlefkiSpacing.s3, end = KlefkiSpacing.s4)) {
                        if (value.isEmpty()) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (state == TextFieldState.Focus && !focused) Caret()
                                BasicText(placeholder, style = textStyle.copy(color = KlefkiColors.inkFaint), maxLines = 1)
                            }
                        }
                        inner()
                    }
                },
            )
            if (action != null) Box(Modifier.padding(end = 2.dp)) { action() }
        }
        if (helper.isNotEmpty()) {
            Row(
                Modifier.testTag("text-field-helper"),
                horizontalArrangement = Arrangement.spacedBy(KlefkiSpacing.s1),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (error) KIcon(IconName.AlertTriangle, size = 16.dp, tint = KlefkiColors.danger)
                BasicText(helper, style = KlefkiType.xs.copy(color = if (error) KlefkiColors.danger else KlefkiColors.inkDim))
            }
        }
    }
}

// Cursor desenhado só quando o estado Focus é forçado (prévia/captura); em foco de verdade o campo desenha o dele.
@Composable
private fun Caret() = Box(Modifier.size(width = 2.dp, height = 18.dp).background(KlefkiColors.accent))
