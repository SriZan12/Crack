package app.crack

import androidx.compose.runtime.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.*

fun main() = application {
    val origin = System.getenv("CRACK_ORIGIN") ?: "http://127.0.0.1:8000"
    require(origin.startsWith("http://") || origin == "https://127.0.0.1:18443") {
        "The desktop QA client is restricted to local DEV and private QA."
    }
    val store = remember { MemoryStore() }
    val window = rememberWindowState(width=420.dp,height=875.dp)
    Window(onCloseRequest=::exitApplication, title="Crack",state=window) {
        ClientRoot(origin, store, !window.isMinimized)
    }
}
