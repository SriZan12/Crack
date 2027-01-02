package app.crack

import androidx.compose.runtime.*
import androidx.compose.ui.window.ComposeUIViewController
import platform.UIKit.UIViewController

class AppVisibility {
    var foreground by mutableStateOf(true)
}

fun mainViewController(origin: String, store: CredentialStore, visibility: AppVisibility, environment: String?): UIViewController =
    ComposeUIViewController { ClientRoot(origin, store, visibility.foreground, environment) }
