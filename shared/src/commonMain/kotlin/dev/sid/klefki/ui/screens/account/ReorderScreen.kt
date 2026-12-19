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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import dev.sid.klefki.ui.components.IconButton
import dev.sid.klefki.ui.components.IconButtonState
import dev.sid.klefki.ui.components.IconName
import dev.sid.klefki.ui.components.KIcon
import dev.sid.klefki.ui.components.SectionLabel
import dev.sid.klefki.ui.components.ServiceIcon
import dev.sid.klefki.ui.components.Snackbar
import dev.sid.klefki.ui.components.TopBar
import dev.sid.klefki.ui.components.accountRowTexts
import dev.sid.klefki.ui.components.dashedBorder
import dev.sid.klefki.ui.theme.KlefkiColors
import dev.sid.klefki.ui.theme.KlefkiShapes
import dev.sid.klefki.ui.theme.KlefkiSpacing
import dev.sid.klefki.ui.theme.KlefkiType
import dev.sid.klefki.ui.theme.LocalReduceMotion
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val ROW_HEIGHT = 88.dp
private const val LIFT_MILLIS = 120
private const val NEIGHBOUR_MILLIS = 160
private const val DROP_MILLIS = 120
private const val AUTOSCROLL_PX = 18f
private const val FAILURE_MILLIS = 4_000L
private const val LOOSE = ""

// Chave do bloco das fixadas; um id de grupo (UUID) nunca tem espaço.
private const val PINNED = " pinned"
private const val MOVE_FAILED = "Não foi possível mover a conta."

// Reordenar (frames 4.4 e 4.6): linhas de 88dp sem código, alça à direita. Levantar a linha pela alça leva 120 ms
// (borda accent, escala 1,01, sombra), as vizinhas trocam de lugar em 160 ms quando a arrastada passa do meio delas
// e soltar assenta a linha em 120 ms e grava a nova ordem. Cada gesto fica salvo; Concluir só sai.
// Os blocos são os da lista de códigos (grupos primeiro, depois as soltas) e a conta só anda dentro do seu bloco:
// o arrasto e as ações do TalkBack páram na primeira e na última linha dele, e "posição N de M" conta no bloco.
// Sem arrastar: cada linha tem as ações Mover para cima / Mover para baixo para o TalkBack.
@Composable
fun ReorderScreen(app: AppState) {
    val vault by app.repo.vault.collectAsState()
    val blocks = vault.reorderBlocks()
    val ids = blocks.flatMap { it.ids }
    val blockOf = blocks.flatMap { b -> b.ids.map { it to if (b.pinned) PINNED else b.group?.id ?: LOOSE } }.toMap()
    val byId = vault.accounts.associateBy { it.id }
    var order by remember { mutableStateOf(ids) }
    var dragging by remember { mutableStateOf<String?>(null) }
    var held by remember { mutableStateOf(false) }
    var offset by remember { mutableFloatStateOf(0f) }
    var announcement by remember { mutableStateOf("") }
    var failure by remember { mutableStateOf<String?>(null) }
    // Enquanto uma linha está levantada a ordem local manda; o cofre só volta a mandar depois que ela assenta.
    LaunchedEffect(ids) { if (dragging == null) order = ids }
    LaunchedEffect(failure) {
        if (failure != null) {
            delay(FAILURE_MILLIS)
            failure = null
        }
    }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val reduceMotion = LocalReduceMotion.current
    val rowPx = with(LocalDensity.current) { ROW_HEIGHT.toPx() }

    // As linhas do bloco ficam juntas em `order`; [first, last] é onde a arrastada pode estar.
    fun blockRange(id: String): IntRange {
        val block = blockOf[id]
        return order.indexOfFirst { blockOf[it] == block }..order.indexOfLast { blockOf[it] == block }
    }

    fun blockIds(id: String) = order.filter { blockOf[it] == blockOf[id] }

    // Passou do meio da vizinha: troca de lugar com ela, e o deslocamento passa a contar a partir da nova posição.
    fun swapWhileFar() {
        val id = dragging ?: return
        while (true) {
            val at = order.indexOf(id)
            val range = blockRange(id)
            offset = offset.coerceIn((range.first - at) * rowPx, (range.last - at) * rowPx)
            val to = when {
                offset > rowPx / 2 && at < range.last -> at + 1
                offset < -rowPx / 2 && at > range.first -> at - 1
                else -> return
            }
            order = order.toMutableList().apply { add(to, removeAt(at)) }
            offset += if (to > at) -rowPx else rowPx
        }
    }

    suspend fun save(id: String, blockOrder: List<String>): Boolean {
        val saved = app.repo.vault.value.reorderBlocks().firstOrNull { id in it.ids }?.ids
        if (saved == blockOrder) return true
        val done = app.account.reorder(id, blockOrder)
        if (!done) failure = MOVE_FAILED
        return done
    }

    fun drop(id: String) {
        held = false
        scope.launch {
            animate(offset, 0f, animationSpec = if (reduceMotion) snap() else tween(DROP_MILLIS, easing = EaseOut)) { v, _ -> offset = v }
            save(id, blockIds(id))
            order = app.repo.vault.value.reorderBlocks().flatMap { it.ids }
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

    // Cabeçalho antes do bloco (grupo ou fixadas); quando há outro bloco as soltas também ganham o seu, para não parecerem do anterior.
    val entries = buildList {
        var previous: String? = null
        order.forEach { id ->
            val block = blockOf[id] ?: return@forEach
            if (block != previous) {
                val title = when (block) {
                    LOOSE -> "sem grupo"
                    PINNED -> "fixadas"
                    else -> vault.groups.first { it.id == block }.name
                }
                if (block != LOOSE || blocks.size > 1) add(ReorderEntry.Header(block, title))
                previous = block
            }
            val inBlock = order.filter { blockOf[it] == block }
            add(ReorderEntry.Row(id, inBlock.indexOf(id), inBlock.size))
        }
    }

    Column(Modifier.fillMaxSize().background(KlefkiColors.ground)) {
        TopBar(title = "Reordenar", onBack = { app.pop() }, scrolled = listState.canScrollBackward)
        BasicText(
            "Arraste pela alça ou use as setas. Códigos ficam ocultos.",
            Modifier.padding(start = KlefkiSpacing.s4, end = KlefkiSpacing.s4, bottom = KlefkiSpacing.s2),
            style = KlefkiType.sm.copy(color = KlefkiColors.inkDim),
        )
        Box(Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(Modifier.fillMaxSize(), state = listState) {
                items(entries, key = { it.key }) { entry ->
                    when (entry) {
                        is ReorderEntry.Header -> SectionLabel(entry.title)
                        is ReorderEntry.Row -> {
                            val id = entry.id
                            val account = byId[id] ?: return@items
                            ReorderRow(
                                account = account,
                                index = entry.index,
                                count = entry.count,
                                lifted = id == dragging,
                                offset = offset,
                                modifier = if (id == dragging || reduceMotion) Modifier else Modifier.animateItem(
                                    fadeInSpec = null,
                                    fadeOutSpec = null,
                                    placementSpec = tween(NEIGHBOUR_MILLIS, easing = EaseOut),
                                ),
                                onMove = { by ->
                                    scope.launch {
                                        val inBlock = blockIds(id).toMutableList()
                                        inBlock.add(entry.index + by, inBlock.removeAt(entry.index))
                                        if (save(id, inBlock)) {
                                            announcement = "${account.displayName}, posição ${entry.index + by + 1} de ${entry.count}"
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
                }
            }
            // O leitor de tela anuncia a nova posição depois de "Mover para cima/baixo".
            if (announcement.isNotEmpty()) {
                Box(Modifier.size(1.dp).semantics { liveRegion = LiveRegionMode.Polite; contentDescription = announcement })
            }
            failure?.let {
                Snackbar(it, Modifier.align(Alignment.BottomCenter).padding(KlefkiSpacing.s4))
            }
        }
        BottomActionBar { Button("Concluir", { app.pop() }, width = ButtonWidth.Full) }
    }
}

private sealed interface ReorderEntry {
    val key: String

    data class Header(val block: String, val title: String) : ReorderEntry {
        override val key get() = "header:$block"
    }

    data class Row(val id: String, val index: Int, val count: Int) : ReorderEntry {
        override val key get() = id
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
                    .heightIn(min = 40.dp),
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
                // Alternativa visível ao arrasto (WCAG 2.5.7); o último espaço é da alça, que fica sobreposta no canto.
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        IconName.ChevronUp, "Mover para cima", { onMove(-1) },
                        state = if (index > 0) IconButtonState.Rest else IconButtonState.Disabled,
                    )
                    IconButton(
                        IconName.ChevronDown, "Mover para baixo", { onMove(1) },
                        state = if (index < count - 1) IconButtonState.Rest else IconButtonState.Disabled,
                    )
                    Box(Modifier.size(KlefkiSpacing.touch))
                }
            }
            Box(
                Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = KlefkiSpacing.s1)
                    .size(KlefkiSpacing.touch)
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
