package app.crack

import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.crack.presentation.*
import kotlinx.coroutines.flow.StateFlow

@Composable
internal fun ClientRoot(
    origin: String, store: CredentialStore, foreground: Boolean, environment: String? = null
) {
    val graph = remember(origin, store, environment) { AppGraph(origin, store, environment) }
    DisposableEffect(graph) { onDispose { graph.close() } }
    ClientRoot(graph.app, foreground)
}

@Composable
internal fun ClientRoot(
    model: AppViewModel, foreground: Boolean,
    onBack: @Composable (AppUiState, Dispatch) -> Unit = { _, _ -> }
) {
    LaunchedEffect(model) {
        if (model.state.value.screen == Screen.Starting) model.dispatch(AppAction.Start)
    }
    val ui = model.collectUiState()
    onBack(ui, model::dispatch)
    val active = ui.thread.discussion?.root?.takeIf {
        foreground && ui.nav.screen == Screen.Thread && (!it.closed || ui.thread.applied < it.revision)
    }
    LaunchedEffect(model, active?.id) { if (active != null) model.monitor(active.id) }
    CrackApp(ui, model::dispatch)
}

// Offscreen Compose scenes have no lifecycle owner.
@Composable
internal fun AppViewModel.collectUiState(lifecycleAware: Boolean = true): AppUiState {
    @Composable fun <T> StateFlow<T>.read() =
        if (lifecycleAware) collectAsStateWithLifecycle().value else collectAsState().value
    return AppUiState(
        nav = state.read(), auth = auth.state.read(), profile = profile.state.read(),
        home = home.state.read(), thread = thread.state.read(), composer = composer.state.read(),
        moderation = moderation.state.read()
    )
}
