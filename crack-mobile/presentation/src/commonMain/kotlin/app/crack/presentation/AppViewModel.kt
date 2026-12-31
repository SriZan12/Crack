package app.crack.presentation

import androidx.lifecycle.viewModelScope
import app.crack.domain.*
import kotlinx.coroutines.*

/** Routes interactions and coordinates changes spanning multiple features on the UI dispatcher. */
class AppViewModel(
    val auth: AuthViewModel,
    val profile: ProfileViewModel,
    val home: HomeViewModel,
    val thread: ConversationViewModel,
    val composer: ComposerViewModel,
    val moderation: ModerationViewModel,
    initial: NavigationState = NavigationState(),
    scope: CoroutineScope? = null
) : FeatureViewModel<NavigationState>(initial) {
    private val jobs = scope ?: viewModelScope
    private var retry: AppAction? = null
    private val member get() = profile.state.value.user?.id
    private val discussion get() = thread.state.value.discussion
    private val draft get() = composer.state.value.draft

    private fun navigate(to: Screen) = update { it.copy(screen = to) }
    private fun notice(message: String? = null, again: AppAction? = null) {
        retry = again
        update { it.copy(message = message, canRetry = again != null) }
    }

    private fun reset() {
        retry = null
        auth.clear()
        profile.identify(null)
        home.reset()
        thread.reset()
        composer.reset()
        moderation.reset()
        replace(NavigationState(Screen.Welcome))
    }

    private fun work(again: AppAction? = null, block: suspend () -> Unit) {
        notice()
        update { it.copy(busy = true) }
        jobs.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!auth.signedIn) reset()
                notice(e.userMessage(), again.takeUnless { current.screen == Screen.Welcome })
            } finally {
                update { it.copy(busy = false) }
            }
        }
    }

    fun dispatch(action: AppAction) {
        // A scroll animation can finish while a network operation is running.
        if (current.busy && action !is ConversationAction.Focused && action !is ConversationAction.Seen) return
        when (action) {
            AppAction.Start -> if (!auth.signedIn) reset() else work(action) {
                profile.identify(auth.restore())
                loadHome()
            }
            AppAction.Dismiss -> notice()
            AppAction.Retry -> retry?.let(::dispatch)
            AppAction.Back -> back()
            is AuthAction -> account(action)
            is ProfileAction -> profile(action)
            is HomeAction -> feed(action)
            is ConversationAction -> conversation(action)
            is ComposerAction -> compose(action)
            is ModerationAction -> moderate(action)
        }
    }

    private fun account(action: AuthAction) {
        when (action) {
            is AuthAction.Sign -> work {
                profile.identify(auth.sign(action))
                if (auth.state.value.recovery != null) navigate(Screen.Code) else loadHome()
            }
            AuthAction.SavedCode -> {
                auth.clear()
                dispatch(HomeAction.Load(Screen.Home, Filter.Open))
            }
            AuthAction.Logout -> work {
                try { auth.logout() } finally { reset() }
            }
        }
    }

    private fun profile(action: ProfileAction) {
        when (action) {
            ProfileAction.Open -> {
                notice()
                update { it.copy(profileFrom = it.screen, screen = Screen.Account) }
            }
            is ProfileAction.Save -> work {
                val user = profile.save(action)
                home.rename(user)
                thread.rename(user)
                navigate(current.profileFrom)
            }
        }
    }

    private fun back() {
        notice()
        when {
            moderation.state.value.options != null -> moderation.options(null)
            thread.state.value.confirmEnd -> thread.confirm(false)
            draft != null -> composer.back()
            current.screen == Screen.Hidden -> navigate(Screen.Account)
            current.screen == Screen.Account -> navigate(current.profileFrom)
            current.screen == Screen.Thread -> {
                val from = current.threadFrom
                val d = discussion
                thread.reset()
                if (d != null && home.reconcile(from, d)) navigate(from)
                else dispatch(HomeAction.Load(from, home.state.value.filter(from)))
            }
            current.screen == Screen.Mine -> dispatch(HomeAction.Load(Screen.Home, home.state.value.homeFilter))
        }
    }

    private suspend fun loadHome(action: HomeAction.Load = HomeAction.Load(Screen.Home, Filter.Open)) {
        val entering = current.screen != Screen.Home && current.screen != Screen.Mine
        if (entering) navigate(action.to)
        home.load(action, entering)
        navigate(action.to)
    }

    private fun feed(action: HomeAction) {
        when (action) {
            is HomeAction.Load -> work(action) { loadHome(action) }
            is HomeAction.Reveal -> home.reveal(action.dish)
            HomeAction.ToggleDishes -> home.toggle()
        }
    }

    private fun enterThread() = update {
        it.copy(screen = Screen.Thread, threadFrom = if (it.screen == Screen.Mine) Screen.Mine else Screen.Home)
    }

    private fun conversation(action: ConversationAction) {
        when (action) {
            is ConversationAction.Open -> work(action) {
                val d = thread.open(action)
                enterThread()
                if (d.root.closed) return@work
                if (action.replyTo != null && thread.state.value.focusDish == null) {
                    home.removePreview(d.root.id)
                    notice("That Dish is no longer in view. Choose a reply in the thread.")
                } else if (action.write || action.replyTo != null) {
                    composer.write(ComposerAction.Write(d.root.id, action.replyTo), d, member)
                }
            }
            is ConversationAction.Expand -> if (!thread.toggle(action.parent)) {
                dispatch(ConversationAction.LoadPage(action.parent, null))
            }
            is ConversationAction.LoadPage -> work(action) { thread.loadPage(action) }
            ConversationAction.ConfirmEnd -> if (discussion?.root?.canEnd(member) == true) {
                notice()
                thread.confirm(true)
            }
            ConversationAction.End -> {
                val root = discussion?.root ?: return
                if (thread.state.value.confirmEnd && root.canEnd(member)) work {
                    thread.end(root.id)
                    closed(root.id)
                }
            }
            is ConversationAction.Focused -> thread.focused(action.id)
            is ConversationAction.Seen -> thread.seen(action.id)
        }
    }

    private fun closed(id: Long) {
        composer.lock(id)
        if (current.threadFrom == Screen.Mine) home.mine(Filter.Ended)
    }

    private fun compose(action: ComposerAction) {
        when (action) {
            is ComposerAction.Write -> {
                notice()
                composer.write(action, discussion, member)
            }
            is ComposerAction.Edit -> composer.edit(action.text)
            ComposerAction.Discard -> {
                composer.discard()
                notice()
            }
            ComposerAction.Send -> {
                val pending = draft?.takeIf { it.valid } ?: return
                work {
                    val id = pending.root
                    if (id == null) {
                        val d = composer.sendCrack(pending)
                        thread.enter(d)
                        if (current.screen == Screen.Mine) home.mine(if (d.root.closed) Filter.Ended else Filter.Open)
                        enterThread()
                    } else try {
                        thread.posted(composer.sendDish(pending))
                    } catch (e: RepositoryException) {
                        if (e.failure != Failure.Closed) throw e
                        closed(id)
                        thread.refreshClosed(id)
                    }
                }
            }
        }
    }

    private fun moderate(action: ModerationAction) {
        when (action) {
            is ModerationAction.Options -> {
                notice()
                moderation.options(action.target)
            }
            is ModerationAction.Moderate -> work {
                moderation.hide(action)
                action.target.crack?.let { id ->
                    home.remove(id)
                    if (current.screen == Screen.Thread) {
                        thread.reset()
                        navigate(current.threadFrom)
                    }
                }
                action.target.dish?.let { id ->
                    thread.hide(id)
                    discussion?.root?.id?.let(home::removePreview)
                }
                notice(if (action.reason == null) "Hidden. Restore it from your account." else "Reported and hidden.")
            }
            is ModerationAction.ShowHidden -> work(action) {
                moderation.load(action.more)
                navigate(Screen.Hidden)
            }
            is ModerationAction.Restore -> work {
                moderation.restore(action.receipt)
                action.receipt.dishId?.let { thread.restore(it) }
            }
        }
    }

    /** Bound to a single visible conversation by the host's foreground effect. */
    suspend fun monitor(id: Long) {
        try {
            thread.monitor(id, member) { closed(id) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!auth.signedIn) return reset()
            if (e !is RepositoryException || e.failure != Failure.Unavailable) throw e
            if (discussion?.root?.id != id) return
            thread.reset()
            home.remove(id)
            moderation.options(null)
            composer.lock(id)
            navigate(current.threadFrom)
            notice("This Crack is no longer available.")
        }
    }
}

private fun Exception.userMessage(): String {
    if (this !is RepositoryException) return "Couldn’t connect. Check your connection and try again."
    return when (failure) {
        Failure.RateLimited -> "Slow down a little. Try again in ${waitSeconds.coerceAtLeast(1)}s."
        Failure.Storage -> "Couldn’t update secure storage. Please sign in again."
        Failure.Expired -> message ?: "Your session ended. Sign in again."
        else -> message ?: "The server is unavailable. Try again."
    }
}
