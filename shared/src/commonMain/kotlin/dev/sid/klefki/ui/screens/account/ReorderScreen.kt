package dev.sid.klefki.ui.screens.account

import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import dev.sid.klefki.model.Account
import dev.sid.klefki.ui.AppState
import dev.sid.klefki.ui.components.BottomActionBar
import dev.sid.klefki.ui.components.Button
import dev.sid.klefki.ui.components.ButtonWidth
import dev.sid.klefki.ui.components.CodeDigits
import dev.sid.klefki.ui.components.IconName
import dev.sid.klefki.ui.components.KIcon
import dev.sid.klefki.ui.components.ServiceIcon
import dev.sid.klefki.ui.components.TopBar
import dev.sid.klefki.ui.components.accountRowTexts
import dev.sid.klefki.ui.components.dashedBorder
import dev.sid.klefki.ui.theme.KlefkiColors
import dev.sid.klefki.ui.theme.KlefkiShapes
import dev.sid.klefki.ui.theme.KlefkiSpacing
import dev.sid.klefki.ui.theme.KlefkiType
import dev.sid.klefki.ui.theme.LocalReduceMotion
import kotlinx.coroutines.launch

private val ROW_HEIGHT = 88.dp
private const val LIFT_MILLIS = 120
private const val NEIGHBOUR_MILLIS = 160
private const val DROP_MILLIS = 120
private const val AUTOSCROLL_PX = 18f

// Reordenar (frames 4.4 e 4.6): linhas de 88dp sem código, alça à direita. Levantar a linha pela alça leva 120 ms
// (borda accent, escala 1,01, sombra), as vizinhas trocam de lugar em 160 ms quando a arrastada passa do meio delas
// e soltar assenta a linha em 120 ms e grava a nova ordem com `move`. Cada gesto fica salvo; Concluir só sai.
// A ordem é a de contas do cofre, sem separar grupos (a lista de códigos mostra os grupos primeiro).
// Sem arrastar: cada linha tem as ações Mover para cima / Mover para baixo para o TalkBack.
@Composable
fun ReorderScreen(app: AppState) {
    val vault by app.repo.vault.collectAsState()
    val ids = vault.accounts.map { it.id }
    val byId = vault.accounts.associateBy { it.id }
    var order by remember { mutableStateOf(ids) }
    var dragging by remember { mutableStateOf<String?>(null) }
    var held by remember { mutableStateOf(false) }
    var offset by remember { mutableFloatStateOf(0f) }
    var announcement by remember { mutableStateOf("") }
    // Enquanto uma linha está levantada a ordem local manda; o cofre só volta a mandar depois que ela assenta.
    LaunchedEffect(ids) { if (dragging == null) order = ids }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val reduceMotion = LocalReduceMotion.current
    val rowPx = with(LocalDensity.current) { ROW_HEIGHT.toPx() }

    // Passou do meio da vizinha: troca de lugar com ela, e o deslocamento passa a contar a partir da nova posição.
    fun swapWhileFar() {
        val id = dragging ?: return
        while (true) {
            val at = order.indexOf(id)
            val to = when {
                offset > rowPx / 2 && at < order.lastIndex -> at + 1
                offset < -rowPx / 2 && at > 0 -> at - 1
                else -> return
            }
            order = order.toMutableList().apply { add(to, removeAt(at)) }
            offset += if (to > at) -rowPx else rowPx
        }
    }

    fun drop(id: String) {
        held = false
        scope.launch {
            animate(offset, 0f, animationSpec = if (reduceMotion) snap() else tween(DROP_MILLIS, easing = EaseOut)) { v, _ -> offset = v }
            app.account.move(id, order.indexOf(id))
            order = app.repo.vault.value.accounts.map { it.id }
            dragging = null
        }
    }

    // Perto da borda da lista (e com para onde rolar) o arrasto rola a lista, e a linha acompanha o dedo.
    val scrollDirection by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val item = info.visibleItemsInfo.firstOrNull { it.key == dragging }
            if (!held || item == null) return@derivedStateOf 0
            val center = item.offset + item.size / 2f + offset
            val edge = rowPx * 0.6f
            when {
                center < info.viewportStartOffset + edge && listState.canScrollBackward -> -1
                center > info.viewportEndOffset - edge && listState.canScrollForward -> 1
                else -> 0
            }
        }
    }
    LaunchedEffect(scrollDirection) {
        if (scrollDirection == 0) return@LaunchedEffect
        while (true) {
            withFrameNanos { }
            offset += listState.scrollBy(scrollDirection * AUTOSCROLL_PX)
            swapWhileFar()
        }
    }

    Column(Modifier.fillMaxSize().background(KlefkiColors.ground)) {
        TopBar(title = "Reordenar", onBack = { app.pop() }, scrolled = listState.canScrollBackward)
        BasicText(
            "Arraste pela alça. Códigos ficam ocultos.",
            Modifier.padding(start = KlefkiSpacing.s4, end = KlefkiSpacing.s4, bottom = KlefkiSpacing.s2),
            style = KlefkiType.sm.copy(color = KlefkiColors.inkDim),
        )
        Box(Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(Modifier.fillMaxSize(), state = listState) {
                itemsIndexed(order, key = { _, id -> id }) { index, id ->
                    val account = byId[id] ?: return@itemsIndexed
                    val lifted = id == dragging
                    ReorderRow(
                        account = account,
                        index = index,
                        count = order.size,
                        lifted = lifted,
                        offset = offset,
                        modifier = if (lifted || reduceMotion) Modifier else Modifier.animateItem(
                            fadeInSpec = null,
                            fadeOutSpec = null,
                            placementSpec = tween(NEIGHBOUR_MILLIS, easing = EaseOut),
                        ),
                        onMove = { by ->
                            scope.launch {
                                if (app.account.move(id, index + by)) {
                                    announcement = "${account.displayName}, posição ${index + by + 1} de ${order.size}"
                                }
                            }
                        },
                        handle = Modifier.pointerInput(id) {
                            detectDragGestures(
                                onDragStart = {
                                    if (dragging == null) {
                                        dragging = id
                                        held = true
                                        offset = 0f
                                    }
                                },
                                onDrag = { change, amount ->
                                    if (dragging == id && held) {
                                        change.consume()
                                        offset += amount.y
                                        swapWhileFar()
                                    }
                                },
                                onDragEnd = { if (dragging == id && held) drop(id) },
                                onDragCancel = { if (dragging == id && held) drop(id) },
                            )
                        },
                    )
                }
            }
            // O leitor de tela anuncia a nova posição depois de "Mover para cima/baixo".
            if (announcement.isNotEmpty()) {
                Box(Modifier.size(1.dp).semantics { liveRegion = LiveRegionMode.Polite; contentDescription = announcement })
            }
        }
        BottomActionBar { Button("Concluir", { app.pop() }, width = ButtonWidth.Full) }
    }
}

@Composable
private fun ReorderRow(
    account: Account,
    index: Int,
    count: Int,
    lifted: Boolean,
    offset: Float,
    modifier: Modifier,
    onMove: (Int) -> Unit,
    handle: Modifier,
) {
    val reduceMotion = LocalReduceMotion.current
    val lift by animateFloatAsState(if (lifted) 1f else 0f, if (reduceMotion) snap() else tween(LIFT_MILLIS, easing = EaseOut))
    val (title, subtitle) = accountRowTexts(account, inSingleServiceGroup = false)
    val shape = RoundedCornerShape(KlefkiShapes.card)
    Box(
        modifier
            .testTag("reorder-row")
            .fillMaxWidth()
            .height(ROW_HEIGHT)
            .zIndex(if (lifted) 1f else 0f)
            .semantics(mergeDescendants = true) {
                stateDescription = "posição ${index + 1} de $count"
                customActions = buildList {
                    if (index > 0) add(CustomAccessibilityAction("Mover para cima") { onMove(-1); true })
                    if (index < count - 1) add(CustomAccessibilityAction("Mover para baixo") { onMove(1); true })
                }
            },
    ) {
        // O espaço aberto onde a linha vai assentar.
        if (lifted) {
            Box(
                Modifier
                    .fillMaxSize()
                    .padding(horizontal = KlefkiSpacing.s4, vertical = KlefkiSpacing.s2)
                    .dashedBorder(KlefkiColors.lineHover, KlefkiShapes.card),
            )
        }
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    translationY = if (lifted) offset else 0f
                    val scale = if (reduceMotion) 1f else 1f + 0.01f * lift
                    scaleX = scale
                    scaleY = scale
                    shadowElevation = 12.dp.toPx() * lift
                    this.shape = shape
                    ambientShadowColor = KlefkiColors.scrim
                    spotShadowColor = KlefkiColors.scrim
                }
                .background(lerp(KlefkiColors.ground, KlefkiColors.surface, lift), shape)
                .border(1.dp, KlefkiColors.accent.copy(alpha = lift), shape),
        ) {
            Row(
                Modifier
                    .padding(horizontal = KlefkiSpacing.s4, vertical = KlefkiSpacing.s3)
                    .height(40.dp),
                horizontalArrangement = Arrangement.spacedBy(KlefkiSpacing.s3),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ServiceIcon(account.issuer)
                Column(Modifier.weight(1f)) {
                    BasicText(
                        title,
                        style = KlefkiType.md.copy(color = KlefkiColors.ink, fontWeight = FontWeight.SemiBold),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (subtitle != null) {
                        BasicText(
                            subtitle,
                            style = KlefkiType.sm.copy(color = KlefkiColors.inkDim),
                            maxLines = 1,
                            overflow = TextOverflow.MiddleEllipsis,
                        )
                    }
                }
                // O código fica oculto mas ocupa o lugar de sempre: título e e-mail cortam como na lista.
                Row(
                    Modifier.alpha(0f).clearAndSetSemantics {},
                    horizontalArrangement = Arrangement.spacedBy(KlefkiSpacing.s2),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CodeDigits("000000", long = account.digits > 6)
                    Box(Modifier.size(20.dp))
                }
            }
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = KlefkiSpacing.s3, end = KlefkiSpacing.s1)
                    .size(KlefkiSpacing.touch, 40.dp)
                    .testTag("reorder-handle")
                    .semantics { contentDescription = "Arrastar para reordenar" }
                    .then(handle),
                contentAlignment = Alignment.Center,
            ) {
                KIcon(IconName.GripVertical, tint = KlefkiColors.inkDim)
            }
        }
    }
}
