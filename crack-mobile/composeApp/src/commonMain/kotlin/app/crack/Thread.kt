package app.crack

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.focus.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import kotlinx.coroutines.launch

private fun count(n: Int, singular: String, plural: String) = "$n " + if (n == 1) singular else plural

@Composable
fun Joke(s: CrackState, root: Crack, thread: Boolean) {
    val mine = root.author.id == s.user?.id
    val p = paint
    val small = compact.current
    val shape = RoundedCornerShape(23.dp,23.dp,23.dp,6.dp)
    val direct = count(root.directCount,"Dish","Dishes")
    val footer = "$direct · ${count(root.replies,"reply","replies")}"
    Column(Modifier.fillMaxWidth().padding(bottom=3.dp).printed(shape,p.stroke)
        .background(p.bubble(root.author.avatar,true))
        .drawBehind {
            val step = 7.dp.toPx()
            for (i in 0..17) for (j in 0..13) {
                val opacity = (.16f - (i*i + j*j) * .0006f).coerceAtLeast(0f)
                drawCircle(p.ink.copy(alpha=opacity),1.35.dp.toPx(),
                    Offset(size.width - (i + .5f)*step,(j + .5f)*step))
            }
        }
        .then(if (!thread) Modifier.clickable(onClickLabel="Read conversation") { s.open(root) } else Modifier)
        .padding(horizontal=if (small) 14.dp else 18.dp,vertical=13.dp)) {
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
            Face(root.author.avatar,33); Gap(7)
            Label("@${root.author.username}",15,modifier=Modifier.weight(1f),lines=1)
            if (thread || root.closed || mine) {
                Row(Modifier.background(p.surface.copy(.68f),RoundedCornerShape(10.dp))
                    .padding(horizontal=8.dp,vertical=4.dp),verticalAlignment=Alignment.CenterVertically) {
                    if (root.closed) Glyph(Mark.Lock,size=13) else Spacer(Modifier.size(7.dp).background(p.safe,CircleShape))
                    Gap(5); Label(if (root.closed) "Ended" else "Open",12)
                }
            }
            if (!mine) Tap("Crack options",Mark.More) { s.dismiss(); s.options=Target(crack=root.id) }
        }
        Gap(12)
        Label(root.body, if (small) 21 else 24,weight=850,lines=if (thread) Int.MAX_VALUE else 5)
        Gap(19)
        Row(Modifier.fillMaxWidth().heightIn(min=46.dp),verticalAlignment=Alignment.CenterVertically) {
            if (!thread && !small) {
                val authors = s.faces[root.id].orEmpty()
                Row(horizontalArrangement=Arrangement.spacedBy((-6).dp)) {
                    authors.forEach { Face(it,23) }
                }
                if (authors.isNotEmpty()) Gap(6)
            }
            if (thread) Label(footer,13,weight=680,modifier=Modifier.weight(1f))
            else Row(Modifier.weight(1f),verticalAlignment=Alignment.CenterVertically) {
                Label(direct,14,weight=800); Gap(4); Glyph(Mark.Right,size=14)
            }
            if (!root.closed && !mine) {
                Action("Dish",Mark.Bolt,p.paper,p.ink,16) {
                    if (thread) s.write(root.id) else s.open(root,true)
                }
            } else if (thread && !root.closed && mine) {
                Box(Modifier.border(1.dp,p.ink.copy(.35f),RoundedCornerShape(13.dp))) {
                    Action("End crack",Mark.Lock,bg=p.ink.copy(.02f),size=13) {
                        if (!s.busy) { s.dismiss(); s.confirmEnd = true }
                    }
                }
            }
        }
    }
}

@Composable
fun Conversation(s: CrackState) {
    val d = s.discussion ?: return
    val rows = remember(d) { d.rows() }
    val scroll = rememberLazyListState()
    val scope = rememberCoroutineScope()
    LaunchedEffect(s.focusDish,rows.size) {
        val target = s.focusDish ?: return@LaunchedEffect
        val index = rows.indexOfFirst { it is ThreadRow.Line && it.dish.id == target }
        if (index >= 0) { scroll.scrollToItem(index + 2); s.focusDish = null }
    }
    Column(Modifier.fillMaxSize()) {
        Header(s,"Crack")
        if (s.offline) Label("Reconnecting…",13,paint.focus,modifier=Modifier.padding(horizontal=inset))
        LazyColumn(Modifier.fillMaxSize(),state=scroll,
            contentPadding=PaddingValues(start=inset,end=inset,top=6.dp,bottom=35.dp)) {
            item(key="root") { Joke(s,d.root,true) }
            item(key="heading") {
                if (d.root.closed) {
                    Gap(15)
                    Label("This crack has ended. You can still read every reply.",14,paint.muted,550,
                        Modifier.semantics { liveRegion=LiveRegionMode.Polite })
                }
                Row(Modifier.padding(top=22.dp,bottom=14.dp),verticalAlignment=Alignment.CenterVertically) {
                    Label("Dishes",22,weight=900); Gap(8)
                    Label(d.root.directCount.toString(),13,paint.focus,800,
                        Modifier.background(paint.tint,RoundedCornerShape(8.dp)).padding(horizontal=9.dp,vertical=4.dp))
                    Gap(13); HorizontalDivider(color=paint.line)
                }
                if (rows.isEmpty()) Empty("No Dishes yet",when {
                    d.root.closed -> "The creator ended this conversation."
                    s.user?.id == d.root.author.id -> "You can dish back when the first one lands."
                    else -> "Be the first to Dish on this joke."
                })
            }
            items(rows,key={ if (it is ThreadRow.Line) "dish${it.dish.id}" else "page${(it as ThreadRow.More).parent}" }) { row ->
                when(row) {
                    is ThreadRow.More -> Action(if (row.parent == null) "More Dishes" else "More replies",
                        Mark.Down,paint.focus) { s.loadPage(row.parent,row.before) }
                    is ThreadRow.Line -> Bubble(s,d,row) {
                        val index = rows.indexOfFirst { it is ThreadRow.Line && it.dish.id == row.dish.parentId }
                        if (index >= 0) scope.launch { scroll.animateScrollToItem(index+2) }
                    }
                }
            }
        }
    }
}

@Composable
private fun Bubble(s: CrackState, d: Discussion, row: ThreadRow.Line, jump: () -> Unit) {
    val line = row.dish
    val parent = line.parentId?.let { d.lines[it] }
    val creator = line.author?.id == d.root.author.id
    val p = paint
    val rail = if (compact.current) 16.dp else 28.dp
    val indent = rail * row.depth.coerceAtMost(2)
    val isExpanded = line.id in d.expanded
    Column(Modifier.fillMaxWidth().drawBehind {
        if (row.depth > 0) {
            val x = indent.toPx() - rail.toPx() * .52f
            val mid = 25.dp.toPx()
            drawPath(Path().apply {
                moveTo(x,0f); lineTo(x,mid-7.dp.toPx())
                quadraticTo(x,mid,indent.toPx(),mid)
            },p.line,style=androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
        }
    }.padding(start=indent,bottom=10.dp)
        .background(p.bubble(line.author?.avatar.orEmpty(),false),RoundedCornerShape(18.dp,18.dp,18.dp,6.dp))
        .padding(horizontal=14.dp,vertical=9.dp)) {
        val author = line.author
        if (line.hidden || author == null) {
            Label("Dish hidden",15,p.muted,600,Modifier.padding(vertical=7.dp))
        } else {
            Row(Modifier.fillMaxWidth().heightIn(min=35.dp),verticalAlignment=Alignment.CenterVertically) {
                Face(author.avatar,27); Gap(6)
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    Label("@${author.username}",14,modifier=Modifier.weight(1f,fill=false),lines=1)
                    if (creator) {
                        Gap(6)
                        Label("Creator",11,modifier=Modifier.background(p.ink.copy(.08f),RoundedCornerShape(6.dp))
                            .padding(horizontal=5.dp,vertical=3.dp))
                    }
                }
                if (s.user?.id != author.id) Tap("Dish options",Mark.More) {
                    s.dismiss(); s.options=Target(dish=line.id)
                }
            }
            if (parent != null) Row(Modifier.fillMaxWidth().clickable(onClickLabel="Go to parent",onClick=jump)
                .padding(vertical=6.dp),verticalAlignment=Alignment.CenterVertically) {
                Glyph(Mark.Reply,p.muted,14); Gap(5)
                val who = parent.author?.let { "@${it.username}" } ?: "Hidden Dish"
                val context = if (row.depth > 2 && !parent.hidden) " · ${parent.body}" else ""
                Label(who+context,13,p.muted,600,lines=1)
            }
            Gap(5)
            Label(line.body.orEmpty(),18,weight=710)
            Gap(6)
        }
        val canReply = !d.root.closed && !line.hidden
        val children = line.childCount > 0 || line.id in d.expanded
        @Composable fun Reply() = Action("Dish back",Mark.Reply,size=13) { s.write(d.root.id,line.id) }
        @Composable fun Expand() = Action(if (isExpanded) "Hide replies" else count(line.childCount,"reply","replies"),
            if (isExpanded) Mark.Up else Mark.Down,p.muted,size=13) { s.expand(line.id) }
        val enlarged = androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.2f
        if (canReply && children && (compact.current && row.depth > 0 || enlarged)) {
            Reply(); Expand()
        } else Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
            if (canReply) Reply()
            Spacer(Modifier.weight(1f))
            if (children) Expand()
        }
    }
}

@Suppress("DEPRECATION")
@Composable
fun Writer(s: CrackState, draft: Draft) {
    val new = draft.root == null
    val title = if (new) "New crack" else if (draft.parent == null) "Dish" else "Dish back"
    val me = s.user ?: return
    val d = s.discussion
    val parent = draft.parent?.let { d?.lines?.get(it) }
    val p = paint
    val clipboard = LocalClipboardManager.current
    val focus = remember { FocusRequester() }
    val length = draft.text.trim().characterCount()
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().heightIn(min=68.dp).padding(horizontal=10.dp),
            verticalAlignment=Alignment.CenterVertically) {
            Tap("Cancel",Mark.Close,s::back); Gap(4); Label(title,20,weight=850)
        }
        Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(horizontal=inset)) {
            if (!new && d != null) {
                val author = parent?.author ?: d.root.author
                Column(Modifier.fillMaxWidth().background(p.bubble(author.avatar,false),RoundedCornerShape(17.dp))
                    .padding(15.dp)) {
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Glyph(Mark.Reply,p.muted,16); Gap(7); Face(author.avatar,26); Gap(6)
                        Label("@${author.username}",14,lines=1)
                    }
                    Gap(7); Label(parent?.body ?: d.root.body,16,weight=650,lines=4)
                }
                Gap(18)
            }
            if (draft.closed) {
                Label(if (d == null) "This crack is unavailable. Your draft wasn’t sent."
                    else "The creator ended this crack. Your draft wasn’t sent.",17,p.warn,750)
                Gap(12)
                SelectionContainer { Label(draft.text,19) }
            } else {
                Column(Modifier.fillMaxWidth().printed(RoundedCornerShape(22.dp,22.dp,22.dp,6.dp),p.stroke)
                    .background(p.bubble(me.avatar,new)).padding(18.dp)) {
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Face(me.avatar); Gap(8); Label("@${me.username}")
                    }
                    Gap(15)
                    BasicTextField(draft.text,{ s.draft = draft.edit(it) },
                        Modifier.fillMaxWidth().heightIn(min=153.dp).focusRequester(focus).semantics { contentDescription=title },
                        readOnly=s.busy, textStyle=TextStyle(color=p.ink,fontSize=22.sp,lineHeight=27.sp,
                            fontWeight=FontWeight.ExtraBold),cursorBrush=SolidColor(p.ink),
                        decorationBox={ field ->
                            if (draft.text.isEmpty()) Label(if (new) "Crack your joke…" else "Your comeback…",
                                22,p.ink.copy(.55f),800)
                            field()
                        })
                    Label("$length / 500",13,if (length > 500) p.warn else p.ink,modifier=Modifier.align(Alignment.End))
                }
                LaunchedEffect(Unit) { focus.requestFocus() }
            }
            Gap(14)
        }
        Box(Modifier.fillMaxWidth().padding(horizontal=inset,vertical=17.dp)) {
            if (draft.closed) Primary("Copy draft and return") {
                clipboard.setText(AnnotatedString(draft.text)); s.back()
            } else Primary(if (new) "Post crack" else title,draft.valid && !s.busy,Mark.Bolt,onClick=s::send)
        }
    }
}
