package app.crack.feature.home

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import app.crack.*
import app.crack.domain.*
import app.crack.presentation.*
import kotlinx.coroutines.launch

@Composable
internal fun Feed(nav: NavigationState, home: HomeUiState, user: Member?, dispatch: Dispatch, scroll: LazyListState) {
    val mine = nav.screen == Screen.Mine
    val filter = home.filter(nav.screen)
    val margin = if (mine) inset else if (compact.current) 10.dp else 14.dp
    Column(Modifier.fillMaxSize()) {
        Header(nav, dispatch, user, filter = home.homeFilter)
        if (!mine) Box(Modifier.padding(horizontal = margin)) { FeedControls(nav, home, dispatch, mine, filter) }
        LazyColumn(
            Modifier.fillMaxWidth().weight(1f), state = scroll,
            contentPadding = PaddingValues(start = margin, end = margin, top = 4.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(if (mine) 16.dp else 10.dp)
        ) {
            if (mine) item(key = "filters") {
                Label("My cracks", 29, weight = 900)
                Gap(6)
                FeedControls(nav, home, dispatch, mine, filter)
            }
            items(home.feed, key = { it.id }) { root ->
                if (mine) Joke(nav, user, dispatch, root, thread = false,
                    preview = home.previews[root.id]?.takeUnless { it.hidden }, all = home.homeFilter == Filter.All)
                else ComicStrip(home, user, nav.busy, dispatch, root)
            }
            if (!nav.busy && home.feed.isEmpty() && nav.message == null) item {
                Empty(if (mine) "No ${filter.name.lowercase()} cracks yet" else "Nothing here yet",
                    if (filter == Filter.Ended) "Finished conversations will show up here."
                    else "Start a conversation with your own joke.")
            }
            if (home.hasMore) item {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Action("Show more cracks", Mark.Down, paint.muted) { dispatch(HomeAction.Load(nav.screen, filter, true)) }
                }
            }
        }
        val scope = rememberCoroutineScope()
        Bottom(nav, home, dispatch) { scope.launch { scroll.animateScrollToItem(0) } }
    }
}

@Composable
private fun FeedControls(nav: NavigationState, home: HomeUiState, dispatch: Dispatch, mine: Boolean, filter: Filter) {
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
                    .clickable(enabled = !nav.busy, role = Role.Tab) {
                        if (!active) dispatch(HomeAction.Load(nav.screen, item))
                    }.drawBehind {
                        if (active) {
                            val y = size.height - 5.dp.toPx()
                            drawPath(Path().apply {
                                moveTo(3f, y)
                                quadraticTo(size.width * .47f, y - 5.dp.toPx(), size.width - 4f, y)
                            }, p.accent, style = Stroke(3.4.dp.toPx(), cap = StrokeCap.Round))
                        }
                    }.padding(horizontal = 4.dp), contentAlignment = Alignment.Center) {
                    Label(item.name, 15, if (active) p.ink else p.muted, if (active) 900 else 600)
                }
            }
        }
        Gap(6)
        if (mine) FeedRefresh(nav, dispatch, filter)
        else {
            val title = if (home.dishesMasked) "Show Dishes" else "Hide Dishes"
            Row(Modifier.sizeIn(minHeight = 48.dp, minWidth = 48.dp)
                .semantics { if (iconOnly) contentDescription = title }
                .pressFeedback(!nav.busy, onClick = { dispatch(HomeAction.ToggleDishes) }),
                horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                Glyph(if (home.dishesMasked) Mark.Show else Mark.Hide, p.focus, 17)
                if (!iconOnly) { Gap(5); Label(title, 13, p.focus) }
            }
        }
    }
}

@Composable
internal fun FeedRefresh(nav: NavigationState, dispatch: Dispatch, filter: Filter) {
    val shuffle = nav.screen == Screen.Home && filter == Filter.Open
    val name = if (shuffle) "Shuffle" else "Refresh"
    val iconOnly = LocalDensity.current.fontScale > 1.25f
    val turn = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    Row(Modifier.sizeIn(minHeight = 48.dp, minWidth = 48.dp)
        .semantics { if (iconOnly) contentDescription = name }
        .pressFeedback(!nav.busy) {
            scope.launch { turn.animateTo(turn.value + 360f, tween(360)) }
            dispatch(HomeAction.Load(nav.screen, filter))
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
