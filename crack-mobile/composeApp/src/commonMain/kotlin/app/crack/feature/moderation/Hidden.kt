package app.crack.feature.moderation

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.unit.*
import app.crack.*
import app.crack.presentation.*

@Composable
internal fun Hidden(nav: NavigationState, moderation: ModerationUiState, dispatch: Dispatch) {
    Header(nav, dispatch, title = "Hidden posts")
    LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(horizontal=inset)) {
        if (moderation.hidden.isEmpty()) item { Empty("Nothing hidden","Posts you hide will appear here.") }
        items(moderation.hidden,key={it.id}) { item ->
            Row(Modifier.fillMaxWidth().padding(vertical=8.dp),verticalAlignment=Alignment.CenterVertically) {
                Label(if (item.crackId != null) "Crack #${item.crackId}" else "Dish #${item.dishId}",
                    modifier=Modifier.weight(1f))
                Action("Restore",fg=paint.focus,bg=paint.tint) { dispatch(ModerationAction.Restore(item)) }
            }
        }
        if (moderation.hiddenBefore != null) item { Action("Show more") { dispatch(ModerationAction.ShowHidden(true)) } }
    }
}
