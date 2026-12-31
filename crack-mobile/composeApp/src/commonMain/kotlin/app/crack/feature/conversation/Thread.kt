package app.crack.feature.conversation

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import app.crack.*
import app.crack.domain.*
import app.crack.domain.Target
import app.crack.feature.composer.ThreadDock
import app.crack.presentation.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@Composable
internal fun Conversation(
    nav: NavigationState, thread: ConversationUiState, user: Member?, draft: Draft?,
    dispatch: Dispatch, scroll: LazyListState
) {
    val d = thread.discussion ?: return
    val rows = remember(d) { d.rows() }
    val scope = rememberCoroutineScope()
    var highlighted by remember { mutableStateOf<Long?>(null) }
    fun indexOf(id: Long) = rows.indexOfFirst { it is ThreadRow.Line && it.dish.id == id }
    fun jump(id: Long) {
        val index = indexOf(id)
        if (index < 0) return
        scope.launch {
            scroll.animateScrollToItem(index + 2)
            highlighted = id
        }
    }
    LaunchedEffect(highlighted) {
        if (highlighted != null) { delay(1600); highlighted = null }
    }
    LaunchedEffect(thread.focusDish, rows.size) {
        val target = thread.focusDish ?: return@LaunchedEffect
        val index = indexOf(target)
        if (index >= 0) {
            scroll.scrollToItem(index + 2)
            highlighted = target
            dispatch(ConversationAction.Focused(target))
        }
    }
    val arrival = thread.activityDish
    // Keep the reader anchored. A new post becomes seen once it is in view.
    LaunchedEffect(arrival, rows, draft != null) {
        if (arrival == null || draft != null) return@LaunchedEffect
        if (indexOf(arrival) >= 0) {
            snapshotFlow { scroll.layoutInfo.visibleItemsInfo.any { it.key == "dish$arrival" } }.first { it }
            highlighted = arrival
        }
        dispatch(ConversationAction.Seen(arrival))
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val short = maxHeight < 330.dp
        val composing = draft != null
        Column(Modifier.fillMaxSize()) {
            if (!short || !composing) {
                Header(nav, dispatch, user.takeUnless { composing }, title = "Crack")
                if (thread.offline && !d.root.closed) Label("Reconnecting…", 13, paint.focus,
                    modifier = Modifier.padding(horizontal = inset).semantics { liveRegion = LiveRegionMode.Polite })
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                LazyColumn(Modifier.fillMaxSize(), state = scroll,
                    contentPadding = PaddingValues(start = inset, end = inset, top = 5.dp, bottom = 20.dp)) {
                    item(key = "root") { Joke(nav, user, dispatch, d.root, thread = true, composing = composing) }
                    item(key = "heading") {
                        Row(Modifier.padding(top = 22.dp, bottom = 10.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Label("Dishes", 22, weight = 900, modifier = Modifier.semantics { heading() })
                            Gap(9)
                            Label(d.root.directCount.toString(), 13, paint.focus, 800,
                                Modifier.background(paint.tint, CircleShape).padding(horizontal = 9.dp, vertical = 3.dp))
                            Gap(12)
                            HorizontalDivider(color = paint.line)
                        }
                        if (rows.isEmpty()) Empty("No Dishes yet", when {
                            d.root.closed -> "The creator ended this conversation."
                            user?.id == d.root.author.id -> "When a Dish lands, you can reply to it."
                            else -> "Get the first word in."
                        })
                    }
                    items(rows, key = {
                        if (it is ThreadRow.Line) "dish${it.dish.id}" else "page${(it as ThreadRow.More).parent}"
                    }) { row ->
                        when (row) {
                            is ThreadRow.More -> Action(if (row.parent == null) "More Dishes" else "More replies",
                                Mark.Down, paint.focus) { dispatch(ConversationAction.LoadPage(row.parent, row.before)) }
                            is ThreadRow.Line -> Bubble(nav, user, draft, dispatch, d, row, highlighted == row.dish.id) {
                                row.dish.parentId?.let(::jump)
                            }
                        }
                    }
                }
                if (arrival != null && !composing && indexOf(arrival) >= 0) {
                    Box(Modifier.align(Alignment.TopCenter).padding(top = 8.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite }) {
                        Action(if (d.lines[arrival]?.parentId == null) "New Dish" else "New reply",
                            Mark.Chat, paint.onAccent, paint.accent) { jump(arrival) }
                    }
                }
            }
            ThreadDock(draft, user, nav.busy, dispatch, d, short)
        }
    }
}

@Composable
private fun Bubble(
    nav: NavigationState, user: Member?, draft: Draft?, dispatch: Dispatch,
    d: Discussion, row: ThreadRow.Line, highlight: Boolean, jump: () -> Unit
) {
    val line = row.dish
    val p = paint
    val small = compact.current
    val rail = if (small) 18.dp else 26.dp
    val indent = rail * row.depth.coerceAtMost(2)
    val author = line.author
    val parent = line.parentId?.let { d.lines[it] }
    val expanded = line.id in d.expanded
    val canReply = !d.root.closed && !line.hidden && author != null
    val selected = draft?.parent == line.id
    val surface by animateColorAsState(if (selected || highlight) p.tint else Color.Transparent, tween(160))
    val density = LocalDensity.current
    val wideText = density.fontScale > 1.15f
    val threshold = with(density) { 64.dp.toPx() }
    var distance by remember { mutableFloatStateOf(0f) }
    val haptics = LocalHapticFeedback.current
    val drag = rememberDraggableState { delta ->
        val next = (distance + delta).coerceIn(0f, threshold * 1.25f)
        if (distance < threshold && next >= threshold) {
            haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
        }
        distance = next
    }
    val slide by animateFloatAsState(distance, tween(if (distance == 0f) 130 else 0))
    val hasChildren = line.childCount > 0 || expanded
    Box(Modifier.fillMaxWidth().drawBehind {
        if (row.depth > 0) {
            val x = indent.toPx() - rail.toPx() * .55f
            val mid = 34.dp.toPx()
            drawPath(Path().apply {
                moveTo(x, 0f); lineTo(x, mid - 10.dp.toPx())
                quadraticTo(x, mid, indent.toPx(), mid)
            }, p.line, style = Stroke(2.dp.toPx()))
        }
    }.padding(start = indent).clipToBounds()) {
        if (slide > 1f) Box(Modifier.padding(top = 16.dp).size(40.dp)
            .background(if (distance >= threshold) p.accent else p.tint, CircleShape),
            contentAlignment = Alignment.Center) {
            Glyph(Mark.Reply, if (distance >= threshold) p.onAccent else p.focus)
        }
        Column(Modifier.fillMaxWidth().graphicsLayer { translationX = slide }
            .draggable(drag, Orientation.Horizontal, enabled = canReply && !nav.busy && draft == null,
                onDragStopped = {
                    val reply = distance >= threshold
                    distance = 0f
                    if (reply) dispatch(ComposerAction.Write(d.root.id, line.id))
                })
            .background(surface, RoundedCornerShape(16.dp)).padding(top = 6.dp)) {
            if (line.hidden || author == null) {
                Label("Dish hidden", 15, p.muted, 600, Modifier.padding(vertical = 12.dp))
            } else {
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Face(author.avatar, if (row.depth == 0) 35 else 30)
                    Gap(8)
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                        Label("@${author.username}", 15, weight = 800, modifier = Modifier.weight(1f, fill = false), lines = 1)
                        if (author.id == d.root.author.id) {
                            Gap(6)
                            Label("Creator", 11, p.focus, 780,
                                Modifier.background(p.tint, CircleShape).padding(horizontal = 7.dp, vertical = 3.dp))
                        }
                    }
                    if (user?.id != author.id && draft == null) Tap("Dish options", Mark.More) {
                        dispatch(ModerationAction.Options(Target(dish = line.id)))
                    }
                }
                if (parent != null) Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(8.dp)).clickable(onClickLabel = "Go to parent", onClick = jump)
                    .padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                    Glyph(Mark.Reply, p.muted, 14)
                    Gap(6)
                    val quote = if (parent.hidden || parent.author == null) "Hidden Dish"
                        else "@${parent.author?.username}  ·  ${parent.body.orEmpty()}"
                    Label(quote, 13, p.muted, 550, lines = 1)
                }
                Label(line.body.orEmpty(), 18, weight = 580, modifier = Modifier.padding(top = 3.dp, bottom = 6.dp))
            }
            @Composable fun Reply() {
                if (draft == null) Action("Dish back", Mark.Reply, p.focus, size = 14) {
                    dispatch(ComposerAction.Write(d.root.id, line.id))
                }
            }
            @Composable fun Children() {
                Action(if (expanded) "Hide replies" else count(line.childCount, "reply", "replies"),
                    if (expanded) Mark.Up else Mark.Down, p.muted, size = 13) { dispatch(ConversationAction.Expand(line.id)) }
            }
            if (canReply && hasChildren && (wideText || small && row.depth > 0)) {
                Reply(); Children()
            } else Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (canReply) Reply()
                Spacer(Modifier.weight(1f))
                if (hasChildren) Children()
            }
            Gap(6)
            if (!expanded) HorizontalDivider(color = p.line)
        }
    }
}
