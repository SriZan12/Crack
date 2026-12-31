package app.crack.feature.profile

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.unit.*
import app.crack.*
import app.crack.domain.*
import app.crack.presentation.*

@Composable
internal fun Account(nav: NavigationState, user: Member?, dispatch: Dispatch) {
    val me = user ?: return
    var name by remember { mutableStateOf(me.username) }
    var face by remember { mutableStateOf(me.avatar) }
    Header(nav, dispatch, title = "Your account")
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(inset)) {
        Input("Username",name,"Username") { name=it }
        Gap(17); FacePicker(face) { face=it }; Gap(22)
        Primary("Save changes",!nav.busy && name.isNotBlank() && (name.trim()!=me.username || face!=me.avatar)) {
            dispatch(ProfileAction.Save(name,face))
        }
        Gap(28); HorizontalDivider(color=paint.line); Gap(8)
        Action("Hidden posts",Mark.Right) { dispatch(ModerationAction.ShowHidden()) }
        Action("Sign out",fg=paint.warn,onClick={ dispatch(AuthAction.Logout) })
    }
}
