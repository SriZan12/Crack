package app.crack

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.unit.*
import app.crack.domain.*
import app.crack.domain.Target
import app.crack.presentation.*

internal fun count(n: Int, singular: String, plural: String) = "$n " + if (n == 1) singular else plural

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
internal fun Joke(
    nav: NavigationState, user: Member?, dispatch: Dispatch, root: Crack, thread: Boolean,
    preview: Dish? = null, all: Boolean = false, composing: Boolean = false
) {
    val p = paint
    val small = compact.current
    val mine = root.author.id == user?.id
    val pad = if (small) 14.dp else 17.dp
    Column(Modifier.fillMaxWidth().padding(bottom = 4.dp)
        .then(if (thread) Modifier else Modifier.pressFeedback(!nav.busy, "Read conversation") { dispatch(ConversationAction.Open(root)) })
        .printed(cardShape, p.stroke, 1.7.dp).background(p.bubble(root.author.avatar, true)).halftone(p)
        .padding(horizontal = pad, vertical = 11.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 45.dp), verticalAlignment = Alignment.CenterVertically) {
            Face(root.author.avatar, 34)
            Gap(8)
            Label("@${root.author.username}", 15, weight = 800, modifier = Modifier.weight(1f), lines = 1)
            if (thread || mine || root.closed || all) {
                Row(Modifier.background(p.surface.copy(.83f), CircleShape)
                    .padding(horizontal = 9.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (root.closed) Glyph(Mark.Lock, size = 13)
                    else Spacer(Modifier.size(7.dp).background(p.safe, CircleShape))
                    Gap(5)
                    Label(if (root.closed) "Ended" else "Open", 12, weight = 800)
                }
            }
            if (!mine && !composing) Box(Modifier.offset(x = 9.dp)) {
                Tap("Crack options", Mark.More) {
                    dispatch(ModerationAction.Options(Target(crack = root.id)))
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
        val author = preview?.author
        val body = preview?.body
        if (author != null && !body.isNullOrBlank()) {
            val action = if (root.closed) Modifier else Modifier.pressFeedback(!nav.busy,
                "Dish back to @${author.username}") { dispatch(ConversationAction.Open(root, replyTo = preview.id)) }
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp, 16.dp, 16.dp, 16.dp))
                .then(action).background(p.surface.copy(.83f)).padding(horizontal = 11.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Face(author.avatar, 29)
                Gap(9)
                Column(Modifier.weight(1f)) {
                    Label("@${author.username}", 13, weight = 800, lines = 1)
                    Label(body, 15, weight = 550, lines = 2)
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
                    Action("Dish", Mark.Bolt, p.paper, p.ink, 16) { dispatch(ConversationAction.Open(root, true)) }
                } else {
                    Action("Read", Mark.Right, p.ink, p.surface.copy(.7f)) { dispatch(ConversationAction.Open(root)) }
                }
            }
        }
    }
}
