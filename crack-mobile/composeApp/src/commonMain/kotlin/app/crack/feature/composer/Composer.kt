package app.crack.feature.composer

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import app.crack.*
import app.crack.domain.*
import app.crack.presentation.*

@Composable
internal fun ThreadDock(pending: Draft?, user: Member?, busy: Boolean, dispatch: Dispatch, d: Discussion, short: Boolean) {
    val me = user ?: return
    val p = paint
    HorizontalDivider(color = p.line)
    Column(Modifier.fillMaxWidth().background(p.surface).padding(horizontal = inset,
        vertical = if (short) 4.dp else 12.dp)) {
        when {
            d.root.closed -> Row(verticalAlignment = Alignment.CenterVertically) {
                Glyph(Mark.Lock, p.muted, 19); Gap(10)
                Label("This crack has ended. You can still read every reply.", 14, p.muted, 600,
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }
            pending != null -> ReplyField(busy, dispatch, d, pending, short)
            d.root.author.id == me.id -> Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Label("Your crack", 16, weight = 800, modifier = Modifier.weight(1f))
                Action("End crack", Mark.Lock, p.ink, p.quiet) {
                    dispatch(ConversationAction.ConfirmEnd)
                }
            }
            else -> Row(Modifier.fillMaxWidth().pressFeedback(!busy, "Dish") { dispatch(ComposerAction.Write(d.root.id)) }
                .printed(CircleShape, p.stroke).background(p.paper).padding(start = 10.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Face(me.avatar, 35)
                Gap(10)
                Label("Dish on this crack…", 16, p.muted, 550, Modifier.weight(1f))
                Box(Modifier.size(40.dp).background(p.accent, CircleShape), contentAlignment = Alignment.Center) {
                    Glyph(Mark.Bolt, p.onAccent, 21)
                }
            }
        }
    }
}

@Composable
private fun ReplyField(busy: Boolean, dispatch: Dispatch, d: Discussion, pending: Draft, short: Boolean) {
    val target = pending.parent?.let(d.lines::get)
    val author = target?.author ?: d.root.author
    val reply = if (pending.parent == null) "Dish" else "Dish back"
    val p = paint
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Glyph(Mark.Reply, p.focus, 17)
        Gap(9)
        Column(Modifier.weight(1f)) {
            Label("To @${author.username}", 14, p.focus, 750, lines = 1)
            if (!short) Label(target?.body ?: d.root.body, 13, p.muted, 500, lines = 1)
        }
        Tap("Cancel", Mark.Close, { dispatch(AppAction.Back) })
    }
    if (!short) Gap(6)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f).background(p.quiet, RoundedCornerShape(17.dp))
            .padding(horizontal = 14.dp, vertical = 13.dp)) {
            DraftText(busy, dispatch, pending, reply, "Your comeback…", big = false, lines = if (short) 1 else 4)
        }
        Gap(10)
        val enabled = pending.valid && !busy
        Box(Modifier.size(48.dp).semantics { contentDescription = "Send $reply" }
            .pressFeedback(enabled, onClick = { dispatch(ComposerAction.Send) }).background(if (enabled) p.accent else p.quiet, CircleShape),
            contentAlignment = Alignment.Center) {
            Glyph(Mark.Send, if (enabled) p.onAccent else p.muted, 23)
        }
    }
    val length = pending.text.trim().characterCount()
    if (length >= 400) {
        Gap(6)
        Limit(length)
    }
}

@Composable
private fun DraftText(busy: Boolean, dispatch: Dispatch, draft: Draft, title: String, hint: String, big: Boolean, lines: Int) {
    val focus = remember { FocusRequester() }
    val p = paint
    val size = if (big) 25 else 17
    BasicTextField(draft.text, { dispatch(ComposerAction.Edit(it)) },
        Modifier.fillMaxWidth().heightIn(min = if (big) 112.dp else 24.dp)
            .focusRequester(focus).semantics { contentDescription = title },
        readOnly = busy, maxLines = lines,
        textStyle = TextStyle(color = p.ink, fontFamily = typeface.current, fontSize = size.sp,
            lineHeight = (size * 1.24).sp, fontWeight = if (big) FontWeight.ExtraBold else FontWeight.Medium),
        cursorBrush = SolidColor(p.focus), decorationBox = { field ->
            if (draft.text.isEmpty()) Label(hint, size, p.ink.copy(.56f), if (big) 800 else 500)
            field()
        })
    LaunchedEffect(Unit) { focus.requestFocus() }
}

@Composable
private fun Limit(length: Int) {
    val p = paint
    val progress by animateFloatAsState((length / 500f).coerceAtMost(1f))
    val over = length > 500
    val color = if (over) p.warn else p.focus
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.End) {
        Label(if (over) "${length - 500} over the limit" else "$length / 500", 13,
            if (over) p.warn else p.muted, 650, Modifier.semantics { if (over) liveRegion = LiveRegionMode.Polite })
        Gap(8)
        Canvas(Modifier.size(18.dp)) {
            val pen = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round)
            drawCircle(p.line, style = pen)
            drawArc(color, -90f, progress * 360f, false, style = pen)
        }
    }
}

@Suppress("DEPRECATION")
@Composable
internal fun Writer(user: Member?, busy: Boolean, available: Boolean, dispatch: Dispatch, draft: Draft) {
    val me = user ?: return
    val p = paint
    val clipboard = LocalClipboardManager.current
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Tap("Cancel", Mark.Close, { dispatch(AppAction.Back) })
            Gap(4)
            Label(if (draft.closed) "Unsent draft" else "New crack", 21, weight = 850)
        }
        Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = inset)) {
            if (draft.closed) {
                Label(if (!available) "This crack is unavailable. Your draft wasn’t sent."
                    else "The creator ended this crack. Your draft wasn’t sent.", 17, p.warn, 750,
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                Gap(16)
                SelectionContainer { Label(draft.text, 19, modifier = Modifier.fillMaxWidth()
                    .background(p.quiet, RoundedCornerShape(15.dp)).padding(16.dp)) }
            } else {
                Gap(6)
                Column(Modifier.fillMaxWidth().printed(cardShape, p.stroke, 1.7.dp)
                    .background(p.bubble(me.avatar, true)).halftone(p).padding(18.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Face(me.avatar, 36); Gap(9); Label("@${me.username}", lines = 1)
                    }
                    Gap(18)
                    DraftText(busy, dispatch, draft, "New crack", "Crack your joke…", big = true, lines = 7)
                    Gap(6)
                }
                Gap(18)
                Limit(draft.text.trim().characterCount())
                Gap(18)
                Row(Modifier.fillMaxWidth().background(p.tint, RoundedCornerShape(17.dp)).padding(15.dp)) {
                    Glyph(Mark.Bolt, p.focus, 20)
                    Gap(9)
                    Label("Anyone can Dish. You can reply and decide when to end the crack.", 15, p.ink, 500)
                }
            }
            Gap(16)
        }
        Box(Modifier.fillMaxWidth().padding(horizontal = inset, vertical = 14.dp)) {
            if (draft.closed) Primary("Copy draft and return") {
                clipboard.setText(AnnotatedString(draft.text)); dispatch(AppAction.Back)
            } else Primary(if (busy) "Posting…" else "Post crack", draft.valid && !busy, Mark.Bolt, onClick = { dispatch(ComposerAction.Send) })
        }
    }
}
