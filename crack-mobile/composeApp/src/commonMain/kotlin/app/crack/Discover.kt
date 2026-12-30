package app.crack

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import kotlinx.coroutines.launch
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*

internal fun count(n: Int, singular: String, plural: String) = "$n " + if (n == 1) singular else plural

@Composable
internal fun Feed(s: CrackState, scroll: LazyListState) {
    val mine = s.screen == Screen.Mine
    val filter = if (mine) s.mineFilter else s.homeFilter
    val margin = if (mine) inset else if (compact.current) 10.dp else 14.dp
    Column(Modifier.fillMaxSize()) {
        Header(s)
        if (!mine) Box(Modifier.padding(horizontal = margin)) { FeedControls(s, mine, filter) }
        LazyColumn(
            Modifier.fillMaxWidth().weight(1f), state = scroll,
            contentPadding = PaddingValues(start = margin, end = margin, top = 4.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(if (mine) 16.dp else 10.dp)
        ) {
            if (mine) item(key = "filters") {
                Label("My cracks", 29, weight = 900)
                Gap(6)
                FeedControls(s, mine, filter)
            }
            items(s.feed, key = { it.id }) { root ->
                if (mine) Joke(s, root, thread = false) else ComicStrip(s, root)
            }
            if (!s.busy && s.feed.isEmpty() && s.message == null) item {
                Empty(if (mine) "No ${filter.label.lowercase()} cracks yet" else "Nothing here yet",
                    if (filter == Filter.Ended) "Finished conversations will show up here."
                    else "Start a conversation with your own joke.")
            }
            if (s.hasMore) item {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Action("Show more cracks", Mark.Down, paint.muted) { s.showFeed(s.screen, filter, true) }
                }
            }
        }
        val scope = rememberCoroutineScope()
        Bottom(s) { scope.launch { scroll.animateScrollToItem(0) } }
    }
}

@Composable
private fun FeedControls(s: CrackState, mine: Boolean, filter: Filter) {
    val filters = if (mine) listOf(Filter.Open, Filter.Ended) else Filter.entries
    val p = paint
    val iconOnly = LocalDensity.current.fontScale > 1.2f
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(if (compact.current) 4.dp else 8.dp)) {
            for (item in filters) {
                val active = filter == item
                Box(Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp)
                    .clip(RoundedCornerShape(10.dp)).semantics { selected = active }
                    .clickable(enabled = !s.busy, role = Role.Tab) {
                        if (!active) s.showFeed(s.screen, item)
                    }.drawBehind {
                        if (active) {
                            val y = size.height - 5.dp.toPx()
                            drawPath(Path().apply {
                                moveTo(3f, y)
                                quadraticTo(size.width * .47f, y - 5.dp.toPx(), size.width - 4f, y)
                            }, p.accent, style = Stroke(3.4.dp.toPx(), cap = StrokeCap.Round))
                        }
                    }.padding(horizontal = 4.dp), contentAlignment = Alignment.Center) {
                    Label(item.label, 15, if (active) p.ink else p.muted, if (active) 900 else 600)
                }
            }
        }
        Gap(6)
        if (mine) FeedRefresh(s, filter)
        else {
            val title = if (s.dishesMasked) "Show Dishes" else "Hide Dishes"
            Row(Modifier.sizeIn(minHeight = 48.dp, minWidth = 48.dp)
                .semantics { if (iconOnly) contentDescription = title }
                .pressFeedback(!s.busy, onClick = s::toggleDishes),
                horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                Glyph(if (s.dishesMasked) Mark.Show else Mark.Hide, p.focus, 17)
                if (!iconOnly) { Gap(5); Label(title, 13, p.focus) }
            }
        }
    }
}

@Composable
internal fun FeedRefresh(s: CrackState, filter: Filter) {
    val shuffle = s.screen == Screen.Home && filter == Filter.Open
    val name = if (shuffle) "Shuffle" else "Refresh"
    val iconOnly = LocalDensity.current.fontScale > 1.25f
    val turn = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    Row(Modifier.sizeIn(minHeight = 48.dp, minWidth = 48.dp)
        .semantics { if (iconOnly) contentDescription = name }
        .pressFeedback(!s.busy) {
            scope.launch { turn.animateTo(turn.value + 360f, tween(360)) }
            s.showFeed(s.screen, filter)
        }.padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
        Box(Modifier.graphicsLayer { rotationZ = turn.value }) {
            if (shuffle) Dice() else Glyph(Mark.Refresh, paint.focus, 19)
        }
        if (!iconOnly) { Gap(7); Label(name, 14, paint.focus) }
    }
}

@Composable
private fun Dice() {
    val p = paint
    Canvas(Modifier.size(18.dp).rotate(-13f)) {
        drawRoundRect(p.focus, cornerRadius = CornerRadius(4.dp.toPx()))
        for ((x, y) in listOf(.28f to .28f, .72f to .72f, .5f to .5f, .28f to .72f, .72f to .28f)) {
            drawCircle(p.surface, size.width * .078f, Offset(size.width * x, size.height * y))
        }
    }
}

internal val cardShape = RoundedCornerShape(23.dp, 23.dp, 23.dp, 7.dp)

internal fun Modifier.halftone(p: Palette) = drawBehind {
    val step = 7.dp.toPx()
    for (i in 0..21) for (j in 0..15) {
        val weight = 1f - (i * i + j * j) / 430f
        if (weight > 0f) drawCircle(p.ink.copy(alpha = .16f * weight), (1.7f * weight).dp.toPx(),
            Offset(size.width - (i + .5f) * step, (j + .5f) * step))
    }
}

@Composable
internal fun Joke(s: CrackState, root: Crack, thread: Boolean) {
    val p = paint
    val small = compact.current
    val mine = root.author.id == s.user?.id
    val preview = if (thread) null else s.previews[root.id]?.takeIf { !it.hidden }
    val pad = if (small) 14.dp else 17.dp
    Column(Modifier.fillMaxWidth().padding(bottom = 4.dp)
        .then(if (thread) Modifier else Modifier.pressFeedback(!s.busy, "Read conversation") { s.open(root) })
        .printed(cardShape, p.stroke, 1.7.dp).background(p.bubble(root.author.avatar, true)).halftone(p)
        .padding(horizontal = pad, vertical = 11.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 45.dp), verticalAlignment = Alignment.CenterVertically) {
            Face(root.author.avatar, 34)
            Gap(8)
            Label("@${root.author.username}", 15, weight = 800, modifier = Modifier.weight(1f), lines = 1)
            if (thread || mine || root.closed || s.homeFilter == Filter.All) {
                Row(Modifier.background(p.surface.copy(.83f), CircleShape)
                    .padding(horizontal = 9.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (root.closed) Glyph(Mark.Lock, size = 13)
                    else Spacer(Modifier.size(7.dp).background(p.safe, CircleShape))
                    Gap(5)
                    Label(if (root.closed) "Ended" else "Open", 12, weight = 800)
                }
            }
            if (!mine && s.draft == null) Box(Modifier.offset(x = 9.dp)) {
                Tap("Crack options", Mark.More) {
                    if (!s.busy) { s.dismiss(); s.options = Target(crack = root.id) }
                }
            }
        }
        Gap(7)
        Label(root.body, when {
            small || root.body.length > 100 -> 21
            thread -> 27
            else -> 24
        }, weight = 900, lines = if (thread) Int.MAX_VALUE else 5)
        Gap(12)
        if (preview?.author != null && !preview.body.isNullOrBlank()) {
            val author = preview.author
            val action = if (root.closed) Modifier else Modifier.pressFeedback(!s.busy,
                "Dish back to @${author.username}") { s.open(root, replyTo = preview.id) }
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp, 16.dp, 16.dp, 16.dp))
                .then(action).background(p.surface.copy(.83f)).padding(horizontal = 11.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Face(author.avatar, 29)
                Gap(9)
                Column(Modifier.weight(1f)) {
                    Label("@${author.username}", 13, weight = 800, lines = 1)
                    Label(preview.body, 15, weight = 550, lines = 2)
                }
                Gap(8)
                Glyph(if (root.closed) Mark.Right else Mark.Reply, p.ink, 18)
            }
            Gap(7)
        }
        if (thread) {
            Label(count(root.directCount,"Dish","Dishes") + "  ·  " + count(root.replies,"reply","replies"),
                14, p.ink, 650, Modifier.padding(bottom = 6.dp))
        } else {
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Glyph(Mark.Chat, size = 19)
                Gap(6)
                val countLabel = if (root.totalCount == 0 && !root.closed && !mine) "Be first"
                    else count(root.directCount, "Dish", "Dishes")
                Label(countLabel, 14, weight = 800, modifier = Modifier.weight(1f))
                if (!root.closed && !mine) {
                    Action("Dish", Mark.Bolt, p.paper, p.ink, 16) { s.open(root, true) }
                } else {
                    Action("Read", Mark.Right, p.ink, p.surface.copy(.7f)) { s.open(root) }
                }
            }
        }
    }
}
