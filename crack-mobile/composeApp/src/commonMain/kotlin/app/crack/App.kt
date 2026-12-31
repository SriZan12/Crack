package app.crack

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import app.crack.art.*
import app.crack.domain.*
import app.crack.feature.auth.RecoveryCode
import app.crack.feature.auth.Welcome
import app.crack.feature.composer.Writer
import app.crack.feature.conversation.Conversation
import app.crack.feature.home.Feed
import app.crack.feature.home.FeedRefresh
import app.crack.feature.moderation.Hidden
import app.crack.feature.profile.Account
import app.crack.presentation.*
import org.jetbrains.compose.resources.painterResource

@Composable
internal fun CrackApp(s: AppUiState, dispatch: Dispatch, dark: Boolean = isSystemInDarkTheme()) {
    CrackTheme(dark) {
        val draft = s.composer.draft
        val modal = s.moderation.options != null || s.thread.confirmEnd || s.composer.confirmDiscard
        // Survive a round-trip through a conversation, account or composer.
        val feedScroll = key(s.profile.user?.id, s.home.feedVersion) { rememberLazyListState() }
        val threadScroll = key(s.thread.discussion?.root?.id) { rememberLazyListState() }
        Column(Modifier.fillMaxSize()) {
            if (s.nav.busy) LinearProgressIndicator(Modifier.fillMaxWidth().height(3.dp))
            if (!modal && s.nav.message != null) Notice(s.nav, dispatch)
            if (draft != null && (draft.root == null || draft.closed)) Writer(s.profile.user, s.nav.busy, s.thread.discussion != null, dispatch, draft)
            else key(s.nav.screen) {
                when(s.nav.screen) {
                    Screen.Starting -> Box(Modifier.fillMaxSize(),contentAlignment = Alignment.Center) {
                        if (s.nav.message == null) CircularProgressIndicator() else Action("Sign out", onClick = { dispatch(AuthAction.Logout) })
                    }
                    Screen.Welcome -> Welcome(s.nav.busy, dispatch)
                    Screen.Code -> RecoveryCode(s.auth, s.profile.user, dispatch)
                    Screen.Home, Screen.Mine -> Feed(s.nav, s.home, s.profile.user, dispatch, feedScroll)
                    Screen.Thread -> Conversation(s.nav, s.thread, s.profile.user, draft, dispatch, threadScroll)
                    Screen.Account -> Account(s.nav, s.profile.user, dispatch)
                    Screen.Hidden -> Hidden(s.nav, s.moderation, dispatch)
                }
            }
        }
        if (modal) Sheet(s, dispatch)
    }
}

@Composable
private fun Notice(nav: NavigationState, dispatch: Dispatch) {
    Row(Modifier.fillMaxWidth().background(paint.tint).padding(horizontal = 14.dp, vertical = 5.dp)
        .semantics { liveRegion = LiveRegionMode.Polite }, verticalAlignment = Alignment.CenterVertically) {
        Label(nav.message.orEmpty(),14,paint.ink,600,Modifier.weight(1f))
        if (nav.canRetry) Action("Retry", fg = paint.focus) { dispatch(AppAction.Retry) }
        Tap("Dismiss",Mark.Close,{ dispatch(AppAction.Dismiss) })
    }
}

@Composable
internal fun Header(
    nav: NavigationState, dispatch: Dispatch, user: Member? = null,
    title: String? = null, filter: Filter = Filter.Open
) {
    val home = nav.screen == Screen.Home
    Row(Modifier.fillMaxWidth().heightIn(min = if (home) 54.dp else 68.dp)
        .padding(start = if (title == null) inset else 10.dp, end = if (home || title != null) 10.dp else inset),
        verticalAlignment=Alignment.CenterVertically) {
        if (title == null) {
            Image(painterResource(if (paint.dark) Res.drawable.night_crack else Res.drawable.crack),"Crack",
                Modifier.width(if (compact.current || home) 108.dp else 128.dp).aspectRatio(330f/94))
            if (home) Box(Modifier.offset(y = (-10).dp)) { Glyph(Mark.Bolt, paint.accent, 14) }
            Spacer(Modifier.weight(1f))
            if (home) FeedRefresh(nav, dispatch, filter)
        } else {
            Tap("Back", Mark.Back, { dispatch(AppAction.Back) })
            Label(title,20,weight = 900,modifier=Modifier.weight(1f))
        }
        if (user != null) {
            Row(Modifier.widthIn(max = if (home) 48.dp else if (compact.current) 148.dp else 185.dp)
                .sizeIn(minWidth = 48.dp, minHeight = 48.dp).clip(CircleShape)
                .semantics { if (home || title != null) contentDescription = "Your account" }
                .clickable(enabled=!nav.busy,onClickLabel="Your account",onClick={ dispatch(ProfileAction.Open) })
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
internal fun Bottom(nav: NavigationState, home: HomeUiState, dispatch: Dispatch, onReselect: () -> Unit) {
    HorizontalDivider(color=paint.line)
    BoxWithConstraints(Modifier.fillMaxWidth().background(paint.surface).padding(horizontal=10.dp, vertical=8.dp)) {
        val stacked = maxWidth < with(androidx.compose.ui.platform.LocalDensity.current) { 275.sp.toDp() }
        @Composable fun Tab(to: Screen, icon: Mark, title: String) {
            val active = nav.screen == to
            val c = if (active) paint.focus else paint.muted
            Column(Modifier.sizeIn(minWidth=56.dp,minHeight=48.dp).clip(RoundedCornerShape(14.dp)).semantics { selected = active }
                .clickable(enabled = !nav.busy, role = Role.Tab) {
                    if (active) onReselect() else dispatch(HomeAction.Load(to, home.filter(to)))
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
                Primary("New crack",!nav.busy,Mark.Plus) { dispatch(ComposerAction.Write()) }
                Gap(8)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceAround,
                verticalAlignment = Alignment.CenterVertically) {
                Tab(Screen.Home,Mark.Home,"Home")
                if (!stacked) Primary("New crack",!nav.busy,Mark.Plus,
                    Modifier.widthIn(min = if (compact.current) 120.dp else 139.dp)) { dispatch(ComposerAction.Write()) }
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
private fun Sheet(s: AppUiState, dispatch: Dispatch) {
    val target = s.moderation.options
    var report by remember(target) { mutableStateOf(false) }
    var reason by remember(target) { mutableStateOf("") }
    Box(Modifier.fillMaxSize().background(Color.Black.copy(.38f))
        .clickable(indication=null,interactionSource=remember { androidx.compose.foundation.interaction.MutableInteractionSource() }) {
            dispatch(AppAction.Back)
        },contentAlignment=Alignment.BottomCenter) {
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(topStart=25.dp,topEnd=25.dp))
            .background(paint.surface).clickable(indication=null,
                interactionSource=remember { androidx.compose.foundation.interaction.MutableInteractionSource() }) {}
            .verticalScroll(rememberScrollState()).padding(inset)) {
            if (s.nav.message != null) Notice(s.nav, dispatch)
            if (s.composer.confirmDiscard) {
                Label("Discard your draft?",24,weight=900)
                Gap(8)
                Label("Your text will be lost if you leave.",16,paint.muted,500)
                Gap(18)
                Primary("Keep writing",onClick={ dispatch(AppAction.Back) })
                Gap(9)
                Box(Modifier.fillMaxWidth(),contentAlignment=Alignment.Center) {
                    Action("Discard draft",fg=paint.warn,onClick={ dispatch(ComposerAction.Discard) })
                }
                return@Column
            }
            if (target == null) {
                Label("End this crack?",25,weight=900)
                Gap(9)
                Label("Everyone can still read the conversation. No one can add a Dish or reply, and you can’t reopen it.",16,paint.muted,500)
                Gap(19)
                Primary("End crack",!s.nav.busy,Mark.Lock,danger=true,onClick={ dispatch(ConversationAction.End) })
            } else if (report) {
                Input("Why are you reporting this?",reason,"Describe the issue") { if (it.characterCount() <= 300) reason=it }
                Gap(15)
                Primary("Report and hide",reason.isNotBlank() && !s.nav.busy,danger=true) { dispatch(ModerationAction.Moderate(target,reason)) }
            } else {
                Label("Post options",23,weight=850); Gap(10)
                Action("Hide for me") { dispatch(ModerationAction.Moderate(target,null)) }
                Action("Report and hide",fg=paint.warn) { report=true }
            }
            Gap(9)
            Box(Modifier.fillMaxWidth(),contentAlignment=Alignment.Center) { Action("Cancel",onClick={ dispatch(AppAction.Back) }) }
        }
    }
}
