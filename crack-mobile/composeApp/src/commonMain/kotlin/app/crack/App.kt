package app.crack

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.*
import app.crack.art.*
import org.jetbrains.compose.resources.painterResource

@Composable
fun ClientRoot(origin: String, store: CredentialStore, foreground: Boolean = true,
               onBack: @Composable (CrackState) -> Unit = {}) {
    val scope = rememberCoroutineScope()
    val state = remember(origin, store) { CrackState(CrackApi(origin, store), scope) }
    DisposableEffect(state) { onDispose { state.api.close() } }
    LaunchedEffect(state) { state.start() }
    onBack(state)
    val active = state.discussion?.root?.takeIf { foreground && state.screen == Screen.Thread && (!it.closed || state.applied < it.revision) }
    LaunchedEffect(state, active?.id) { if (active != null) state.monitor(active.id) }
    CrackApp(state)
}

@Composable
fun CrackApp(s: CrackState, dark: Boolean = isSystemInDarkTheme()) {
    CrackTheme(dark) {
        val draft = s.draft
        val modal = s.options != null || s.confirmEnd || s.confirmDiscard
        // Survive a round-trip through a conversation, account or composer.
        val feedScroll = key(s.user?.id, s.feedVersion) { rememberLazyListState() }
        val threadScroll = key(s.discussion?.root?.id) { rememberLazyListState() }
        Column(Modifier.fillMaxSize()) {
            if (s.busy) LinearProgressIndicator(Modifier.fillMaxWidth().height(3.dp))
            if (!modal && s.message != null) Notice(s)
            if (draft != null && (draft.root == null || draft.closed)) Writer(s,draft)
            else key(s.screen) {
                when(s.screen) {
                    Screen.Starting -> Box(Modifier.fillMaxSize(),contentAlignment = Alignment.Center) {
                        if (s.message == null) CircularProgressIndicator() else Action("Sign out", onClick = s::logout)
                    }
                    Screen.Welcome -> Welcome(s)
                    Screen.Code -> RecoveryCode(s)
                    Screen.Home, Screen.Mine -> Feed(s,feedScroll)
                    Screen.Thread -> Conversation(s,threadScroll)
                    Screen.Account -> Account(s)
                    Screen.Hidden -> Hidden(s)
                }
            }
        }
        if (modal) Sheet(s)
    }
}

@Composable
private fun Notice(s: CrackState) {
    Row(Modifier.fillMaxWidth().background(paint.tint).padding(horizontal = 14.dp, vertical = 5.dp)
        .semantics { liveRegion = LiveRegionMode.Polite }, verticalAlignment = Alignment.CenterVertically) {
        Label(s.message.orEmpty(),14,paint.ink,600,Modifier.weight(1f))
        s.retry?.let { Action("Retry",fg = paint.focus,onClick = it) }
        Tap("Dismiss",Mark.Close,s::dismiss)
    }
}

@Composable
private fun Welcome(s: CrackState) {
    var mode by remember { mutableStateOf("register") }
    var name by remember(mode) { mutableStateOf("") }
    var password by remember(mode) { mutableStateOf("") }
    var avatar by remember { mutableStateOf("lime") }
    val join = mode == "register"
    val recover = mode == "recover"
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
        Image(painterResource(if (paint.dark) Res.drawable.night_onboarding else Res.drawable.onboarding),"Crack",Modifier.fillMaxWidth().aspectRatio(414f / 240))
        HorizontalDivider(color = paint.stroke,thickness = 2.dp)
        Column(Modifier.padding(horizontal = inset + 5.dp, vertical = 20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Label(if (join) "Grab the mic" else if (recover) "Reset password" else "Welcome back",
                    if (compact.current) 27 else 32,weight=900)
                if (join) { Gap(4); Glyph(Mark.Bolt,paint.accent,26) }
            }
            Gap(4)
            Label(if (recover) "Use your saved code to choose a new password."
                else "Start a joke or dish back on someone else’s.",16,paint.muted,500)
            Gap(20)
            Input(if (recover) "Recovery code" else "Username",name,
                if (recover) "Your one-time code" else "@ yourname",recover) { name = it }
            Gap(14)
            key(mode) {
                Input(if (recover) "New password" else "Password",password,
                    if (join || recover) "At least 10 characters" else "Your password",true) { password = it }
            }
            if ((join || recover) && password.isNotEmpty() && password.length < 10) {
                Gap(5)
                Label("Use at least 10 characters", 14, paint.muted, 500)
            }
            if (join) { Gap(17); FacePicker(avatar) { avatar = it } }
            Gap(22)
            Primary(if (join) "Explore cracks" else if (recover) "Reset password" else "Sign in",
                !s.busy && name.isNotBlank() && password.isNotEmpty() &&
                    (mode == "login" || password.length >= 10)) { s.sign(mode, name,password,avatar) }
            Gap(12)
            if (mode == "login") {
                Row(Modifier.fillMaxWidth(),horizontalArrangement = Arrangement.SpaceBetween) {
                    Action("Create account",fg=paint.focus) { if (!s.busy) { s.dismiss(); mode = "register" } }
                    Action("Forgot password?",fg=paint.focus) { if (!s.busy) { s.dismiss(); mode = "recover" } }
                }
            } else Action(if (recover) "Back to sign in" else "Already joined? Sign in",fg=paint.focus) {
                if (!s.busy) { s.dismiss(); mode = "login" }
            }
        }
    }
}

@Suppress("DEPRECATION")
@Composable
private fun RecoveryCode(s: CrackState) {
    val code = s.recovery.orEmpty()
    var copied by remember { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(inset)) {
        Gap(24)
        Face(s.user!!.avatar,74)
        Gap(18)
        Label("Save your recovery code",30,weight=900)
        Gap(10)
        Label("You’ll only see this once. Keep it in a password manager. Anyone with this code can reset your account.",16,paint.muted,500)
        Gap(24)
        SelectionContainer {
            Label(code,18,paint.ink,700,Modifier.fillMaxWidth().background(paint.tint,RoundedCornerShape(16.dp)).padding(17.dp))
        }
        Gap(6)
        Action(if (copied) "Copied" else "Copy code",fg=paint.focus) {
            clipboard.setText(AnnotatedString(code)); copied = true
        }
        Gap(24)
        Primary("I’ve saved it",mark=Mark.Done,onClick=s::savedCode)
    }
}

@Composable
fun Header(s: CrackState, title: String? = null, account: Boolean = true) {
    val home = s.screen == Screen.Home
    Row(Modifier.fillMaxWidth().heightIn(min = if (home) 54.dp else 68.dp)
        .padding(start = if (title == null) inset else 10.dp, end = if (home || title != null) 10.dp else inset),
        verticalAlignment=Alignment.CenterVertically) {
        if (title == null) {
            Image(painterResource(if (paint.dark) Res.drawable.night_crack else Res.drawable.crack),"Crack",
                Modifier.width(if (compact.current || home) 108.dp else 128.dp).aspectRatio(330f/94))
            if (home) Box(Modifier.offset(y = (-10).dp)) { Glyph(Mark.Bolt, paint.accent, 14) }
            Spacer(Modifier.weight(1f))
            if (home) FeedRefresh(s, s.homeFilter)
        } else {
            Tap("Back", Mark.Back, s::back)
            Label(title,20,weight = 900,modifier=Modifier.weight(1f))
        }
        val user = s.user
        if (account && user != null) {
            Row(Modifier.widthIn(max = if (home) 48.dp else if (compact.current) 148.dp else 185.dp)
                .sizeIn(minWidth = 48.dp, minHeight = 48.dp).clip(CircleShape)
                .semantics { if (home || title != null) contentDescription = "Your account" }
                .clickable(enabled=!s.busy,onClickLabel="Your account",onClick=s::account)
                .padding(horizontal=4.dp),verticalAlignment=Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center) {
                Face(user.avatar,34)
                if (!home && (title == null || !compact.current)) {
                    Gap(6)
                    Label("@${user.username}",14,modifier=Modifier.weight(1f,fill=false),lines=1)
                    Gap(3); Glyph(Mark.Down,size=15)
                }
            }
        }
    }
}

@Composable
internal fun Bottom(s: CrackState, onReselect: () -> Unit) {
    HorizontalDivider(color=paint.line)
    BoxWithConstraints(Modifier.fillMaxWidth().background(paint.surface).padding(horizontal=10.dp, vertical=8.dp)) {
        val stacked = maxWidth < with(androidx.compose.ui.platform.LocalDensity.current) { 275.sp.toDp() }
        @Composable fun Tab(to: Screen, icon: Mark, title: String) {
            val active = s.screen == to
            val c = if (active) paint.focus else paint.muted
            Column(Modifier.sizeIn(minWidth=56.dp,minHeight=48.dp).clip(RoundedCornerShape(14.dp)).semantics { selected = active }
                .clickable(enabled = !s.busy, role = Role.Tab) {
                    if (active) onReselect() else s.showFeed(to,if (to == Screen.Mine) s.mineFilter else s.homeFilter)
                }.padding(horizontal=5.dp,vertical=3.dp),horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.width(50.dp).height(28.dp).background(
                    if (active) paint.tint else Color.Transparent, CircleShape),contentAlignment=Alignment.Center) {
                    Glyph(icon,c,21)
                }
                Gap(2); Label(title,12,c,if (active) 850 else 650)
            }
        }
        Column {
            if (stacked) {
                Primary("New crack",!s.busy,Mark.Plus) { s.write() }
                Gap(8)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceAround,
                verticalAlignment = Alignment.CenterVertically) {
                Tab(Screen.Home,Mark.Home,"Home")
                if (!stacked) Primary("New crack",!s.busy,Mark.Plus,
                    Modifier.widthIn(min = if (compact.current) 120.dp else 139.dp)) { s.write() }
                Tab(Screen.Mine,Mark.Mine,"My cracks")
            }
        }
    }
}

@Composable
fun Empty(title: String, body: String) {
    Column(Modifier.fillMaxWidth().padding(vertical=28.dp),horizontalAlignment=Alignment.CenterHorizontally) {
        Image(painterResource(if (paint.dark) Res.drawable.night_mic else Res.drawable.mic),null,Modifier.size(59.dp))
        Gap(15); Label(title,21,weight=850); Gap(5); Label(body,14,paint.muted,500)
    }
}

@Composable
private fun Account(s: CrackState) {
    val me = s.user ?: return
    var name by remember { mutableStateOf(me.username) }
    var face by remember { mutableStateOf(me.avatar) }
    Header(s,"Your account",false)
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(inset)) {
        Input("Username",name,"Username") { name=it }
        Gap(17); FacePicker(face) { face=it }; Gap(22)
        Primary("Save changes",!s.busy && name.isNotBlank() && (name.trim()!=me.username || face!=me.avatar)) {
            s.saveProfile(name,face)
        }
        Gap(28); HorizontalDivider(color=paint.line); Gap(8)
        Action("Hidden posts",Mark.Right) { s.showHidden() }
        Action("Sign out",fg=paint.warn,onClick=s::logout)
    }
}

@Composable
private fun Hidden(s: CrackState) {
    Header(s,"Hidden posts",false)
    LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(horizontal=inset)) {
        if (s.hidden.isEmpty()) item { Empty("Nothing hidden","Posts you hide will appear here.") }
        items(s.hidden,key={it.id}) { item ->
            Row(Modifier.fillMaxWidth().padding(vertical=8.dp),verticalAlignment=Alignment.CenterVertically) {
                Label(if (item.crackId != null) "Crack #${item.crackId}" else "Dish #${item.dishId}",
                    modifier=Modifier.weight(1f))
                Action("Restore",fg=paint.focus,bg=paint.tint) { s.restore(item) }
            }
        }
        if (s.hiddenBefore != null) item { Action("Show more") { s.showHidden(true) } }
    }
}

@Composable
private fun Sheet(s: CrackState) {
    val target = s.options
    var report by remember(target) { mutableStateOf(false) }
    var reason by remember(target) { mutableStateOf("") }
    Box(Modifier.fillMaxSize().background(Color.Black.copy(.38f))
        .clickable(indication=null,interactionSource=remember { androidx.compose.foundation.interaction.MutableInteractionSource() }) {
            s.back()
        },contentAlignment=Alignment.BottomCenter) {
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(topStart=25.dp,topEnd=25.dp))
            .background(paint.surface).clickable(indication=null,
                interactionSource=remember { androidx.compose.foundation.interaction.MutableInteractionSource() }) {}
            .verticalScroll(rememberScrollState()).padding(inset)) {
            if (s.message != null) Notice(s)
            if (s.confirmDiscard) {
                Label("Discard your draft?",24,weight=900)
                Gap(8)
                Label("Your text will be lost if you leave.",16,paint.muted,500)
                Gap(18)
                Primary("Keep writing",onClick=s::back)
                Gap(9)
                Box(Modifier.fillMaxWidth(),contentAlignment=Alignment.Center) {
                    Action("Discard draft",fg=paint.warn,onClick=s::discard)
                }
                return@Column
            }
            if (target == null) {
                Label("End this crack?",25,weight=900)
                Gap(9)
                Label("Everyone can still read the conversation. No one can add a Dish or reply, and you can’t reopen it.",16,paint.muted,500)
                Gap(19)
                Primary("End crack",!s.busy,Mark.Lock,danger=true,onClick=s::end)
            } else if (report) {
                Input("Why are you reporting this?",reason,"Describe the issue") { if (it.characterCount() <= 300) reason=it }
                Gap(15)
                Primary("Report and hide",reason.isNotBlank() && !s.busy,danger=true) { s.moderate(target,reason) }
            } else {
                Label("Post options",23,weight=850); Gap(10)
                Action("Hide for me") { s.moderate(target,null) }
                Action("Report and hide",fg=paint.warn) { report=true }
            }
            Gap(9)
            Box(Modifier.fillMaxWidth(),contentAlignment=Alignment.Center) { Action("Cancel",onClick=s::back) }
        }
    }
}
