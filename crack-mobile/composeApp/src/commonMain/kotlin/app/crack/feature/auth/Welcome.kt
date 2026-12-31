package app.crack.feature.auth

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.*
import app.crack.*
import app.crack.art.*
import app.crack.domain.*
import app.crack.presentation.*
import org.jetbrains.compose.resources.painterResource

@Composable
internal fun Welcome(busy: Boolean, dispatch: Dispatch) {
    var mode by remember { mutableStateOf(AuthMode.Register) }
    var name by remember(mode) { mutableStateOf("") }
    var password by remember(mode) { mutableStateOf("") }
    var avatar by remember { mutableStateOf("lime") }
    val join = mode == AuthMode.Register
    val recover = mode == AuthMode.Recover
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
                !busy && name.isNotBlank() && password.isNotEmpty() &&
                    (mode == AuthMode.Login || password.length >= 10)) { dispatch(AuthAction.Sign(mode, name,password,avatar)) }
            Gap(12)
            if (mode == AuthMode.Login) {
                Row(Modifier.fillMaxWidth(),horizontalArrangement = Arrangement.SpaceBetween) {
                    Action("Create account",fg=paint.focus) { if (!busy) { dispatch(AppAction.Dismiss); mode = AuthMode.Register } }
                    Action("Forgot password?",fg=paint.focus) { if (!busy) { dispatch(AppAction.Dismiss); mode = AuthMode.Recover } }
                }
            } else Action(if (recover) "Back to sign in" else "Already joined? Sign in",fg=paint.focus) {
                if (!busy) { dispatch(AppAction.Dismiss); mode = AuthMode.Login }
            }
        }
    }
}

@Suppress("DEPRECATION")
@Composable
internal fun RecoveryCode(auth: AuthUiState, user: Member?, dispatch: Dispatch) {
    val code = auth.recovery.orEmpty()
    var copied by remember { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(inset)) {
        Gap(24)
        Face(user?.avatar ?: return, 74)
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
        Primary("I’ve saved it",mark=Mark.Done,onClick={ dispatch(AuthAction.SavedCode) })
    }
}
