package app.crack.feature.home

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import app.crack.*
import app.crack.domain.*
import app.crack.presentation.*

private val stripShape = RoundedCornerShape(17.dp, 17.dp, 17.dp, 5.dp)

@Composable
internal fun ComicStrip(home: HomeUiState, user: Member?, busy: Boolean, dispatch: Dispatch, root: Crack) {
    val p = paint
    val color = p.bubble(root.author.avatar, true)
    val dish = home.previews[root.id]?.takeIf { it.canPreview(root.id) }
    val small = compact.current
    val frame = Modifier.fillMaxWidth().printed(stripShape, p.stroke, 1.4.dp, 2.dp).background(p.surface)
    val setup = Modifier.pressFeedback(!busy, "Read conversation") { dispatch(ConversationAction.Open(root)) }

    // Give larger type the entire line instead of squeezing two columns together.
    if (LocalDensity.current.fontScale > 1.2f) {
        Column(frame) {
            Panel(root.author, root.body, Modifier.fillMaxWidth().background(color).then(setup),
                ended = root.closed)
            HorizontalDivider(color = p.stroke)
            Comeback(home, user, busy, dispatch, root, dish, Modifier.fillMaxWidth().heightIn(min = 62.dp))
        }
    } else {
        Box(frame.drawBehind {
            val slant = 5.dp.toPx()
            val top = Offset(center.x + slant, 0f)
            val bottom = Offset(center.x - slant, size.height)
            val start = if (layoutDirection == LayoutDirection.Ltr) 0f else size.width
            drawPath(Path().apply {
                moveTo(start, 0f)
                lineTo(top.x, top.y)
                lineTo(bottom.x, bottom.y)
                lineTo(start, size.height)
                close()
            }, color)
            drawLine(p.stroke, top, bottom, 1.3.dp.toPx())
        }) {
            Row(Modifier.fillMaxWidth().heightIn(min = if (small) 96.dp else 106.dp)
                .height(IntrinsicSize.Min)) {
                val half = Modifier.weight(1f).fillMaxHeight()
                Panel(root.author, root.body, half.then(setup), ended = root.closed)
                Comeback(home, user, busy, dispatch, root, dish, half)
            }
            Flash(Modifier.align(Alignment.Center))
        }
    }
}

@Composable
private fun Panel(author: Member, body: String, modifier: Modifier, dishes: Int? = null,
                  ended: Boolean = false) {
    val small = compact.current
    val setup = dishes == null
    val side = if (small) 10.dp else 12.dp
    val pad = if (small) 7.dp else 9.dp
    Column(modifier.padding(start = if (setup) side else 15.dp, end = if (setup) 15.dp else side,
        top = pad, bottom = pad)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Face(author.avatar, if (small) 23 else 25)
            Gap(5)
            Label("@${author.username}", 13, modifier = Modifier.weight(1f), lines = 1)
            if (ended) {
                Gap(4)
                Box(Modifier.semantics { contentDescription = "Ended" }) { Glyph(Mark.Lock, size = 15) }
            }
            if (dishes != null) {
                Gap(4)
                Row(Modifier.clearAndSetSemantics { contentDescription = count(dishes, "Dish", "Dishes") },
                    verticalAlignment = Alignment.CenterVertically) {
                    Glyph(Mark.Chat, size = 14)
                    Gap(2)
                    Label(if (dishes > 999) "999+" else dishes.toString(), 12, lines = 1)
                }
            }
        }
        Gap(if (small) 4 else 5)
        val size = (if (setup) 17 else 16) - (if (small) 1 else 0)
        Text(body, color = paint.ink, fontFamily = typeface.current,
            fontWeight = if (setup) FontWeight.ExtraBold else FontWeight.Medium,
            fontSize = size.sp, lineHeight = (size * 1.13).sp,
            letterSpacing = (if (setup) -0.45 else -0.25).sp,
            maxLines = 4, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun Comeback(home: HomeUiState, user: Member?, busy: Boolean, dispatch: Dispatch, root: Crack, dish: Dish?, modifier: Modifier) {
    val p = paint
    val masked = dish != null && home.masked(dish)
    val first = root.directCount == 0 && !root.closed && root.author.id != user?.id
    val action = when {
        masked -> "Reveal Dish on @${root.author.username}’s Crack"
        root.closed -> "Read conversation"
        dish != null -> "Dish back to @${dish.author?.username}"
        first -> "Dish first"
        root.directCount == 0 -> "Waiting for Dishes"
        else -> "View Dishes"
    }
    val target = modifier.pressFeedback(!busy, action) {
        when {
            masked -> dispatch(HomeAction.Reveal(checkNotNull(dish)))
            root.closed -> dispatch(ConversationAction.Open(root))
            dish != null -> dispatch(ConversationAction.Open(root, replyTo = dish.id))
            else -> dispatch(ConversationAction.Open(root, write = first))
        }
    }
    // Remove the line from both the display and the accessibility tree while covered.
    val author = dish?.author
    val body = dish?.body
    val progress = remember(dish?.id) { Animatable(if (masked) 0f else 1f) }
    LaunchedEffect(masked) {
        if (masked) progress.snapTo(0f) else if (progress.value < 1f) progress.animateTo(1f, tween(200))
    }
    when {
        masked -> Box(target, contentAlignment = Alignment.Center) {
            Row(Modifier.rotate(-4f).background(p.tint, RoundedCornerShape(10.dp))
                .padding(horizontal = 10.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Glyph(Mark.Show, p.focus, 19)
                Gap(5)
                Label("Reveal", 14, p.focus)
            }
        }
        author != null && body != null -> {
            Panel(author, body, target.graphicsLayer {
                alpha = progress.value
                translationY = (1 - progress.value) * 6.dp.toPx()
            }, dishes = root.directCount)
        }
        else -> Column(target.padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Glyph(when { root.closed -> Mark.Lock; first -> Mark.Bolt; else -> Mark.Chat }, p.focus, 21)
            Gap(5)
            Label(if (root.closed) "Ended" else action, 14, p.focus)
        }
    }
}

@Composable
private fun Flash(modifier: Modifier) {
    val bolt = remember { PathParser().parsePathString(Mark.Bolt.path).toPath() }
    Canvas(modifier.size(25.dp).rotate(7f)) {
        scale(size.width / 24, pivot = Offset.Zero) {
            drawPath(bolt, Color(0xffffdc56))
            drawPath(bolt, Color(0xff211932), style = Stroke(1.7f, join = StrokeJoin.Round))
        }
    }
}
