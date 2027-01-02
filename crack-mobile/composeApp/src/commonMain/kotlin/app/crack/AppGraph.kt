package app.crack

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.crack.data.CrackBackend
import app.crack.domain.*
import app.crack.presentation.*
import org.koin.dsl.koinApplication
import org.koin.dsl.module

/** One graph per host. Windows, previews and test instances never share credentials or ViewModels. */
internal class AppGraph(private val backend: CrackBackend) {
    constructor(origin: String, store: CredentialStore, environment: String? = null) : this(CrackBackend(origin, store::read, store::write, environment))

    private val container = koinApplication {
        modules(module {
            single<AccountRepository> { backend.account }
            single<FeedRepository> { backend.feed }
            single<ConversationRepository> { backend.conversations }
            single<ModerationRepository> { backend.moderation }
            factory { LoadFeed(get(), get(), get()) }
            factory { OpenConversation(get()) }
            factory { PublishCrack(get()) }
            factory { ModeratePost(get()) }
            factory { ConversationSync(get(), get()) }
            factory { AuthViewModel(get()) }
            factory { ProfileViewModel(get()) }
            factory { HomeViewModel(get()) }
            factory { ConversationViewModel(get(), get(), get()) }
            factory { ComposerViewModel(get(), get()) }
            factory { ModerationViewModel(get(), get()) }
        })
    }
    private val models = ViewModelStore()

    private inline fun <reified T : ViewModel> model(crossinline create: () -> T = { container.koin.get<T>() }): T {
        val factory = viewModelFactory { initializer { create() } }
        return ViewModelProvider.create(models, factory)[T::class]
    }

    val app = model { AppViewModel(model(), model(), model(), model(), model(), model()) }

    fun close() {
        models.clear()
        backend.close()
        container.close()
    }
}
