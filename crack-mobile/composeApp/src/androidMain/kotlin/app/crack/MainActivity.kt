package app.crack

import android.app.Application
import android.content.Context
import android.os.Bundle
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.AndroidViewModel
import app.crack.presentation.*
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Retain the graph across configuration changes without keeping a reference to the Activity. */
internal class AndroidClient(application: Application) : AndroidViewModel(application) {
    private val graph = AppGraph(BuildConfig.ORIGIN, DeviceStore(application), when (BuildConfig.BUILD_TYPE) { "cloudDev" -> "cloud-dev"; "rehearsal" -> "rehearsal"; else -> null })
    val model get() = graph.app
    override fun onCleared() = graph.close()
}

class MainActivity : ComponentActivity() {
    private val client by viewModels<AndroidClient>()
    private val active = mutableStateOf(false)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            ClientRoot(client.model, active.value) { state, dispatch ->
                BackHandler(enabled = state.nav.screen !in setOf(Screen.Home, Screen.Welcome, Screen.Starting) ||
                    state.moderation.options != null || state.composer.draft != null) {
                    if (state.nav.screen == Screen.Code) moveTaskToBack(true) else dispatch(AppAction.Back)
                }
            }
        }
    }
    override fun onStart() { super.onStart(); active.value = true }
    override fun onStop() { active.value = false; super.onStop() }
}

private class DeviceStore(context: Context) : CredentialStore {
    private val prefs = context.getSharedPreferences("device", Context.MODE_PRIVATE)
    private val alias = "crack.device.v1"
    private fun key(): SecretKey {
        val keys = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keys.getKey(alias,null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build())
            generateKey()
        }
    }

    override fun read(): String? {
        val raw = prefs.getString(alias,null) ?: return null
        return runCatching {
            val bytes = Base64.decode(raw,Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,bytes,0,12))
            cipher.doFinal(bytes,12,bytes.size-12).decodeToString()
        }.getOrNull()
    }

    override fun write(value: String?): Boolean = runCatching {
        val editor = prefs.edit()
        if (value == null) editor.remove(alias)
        else {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE,key())
            val sealed = cipher.iv + cipher.doFinal(value.encodeToByteArray())
            editor.putString(alias,Base64.encodeToString(sealed,Base64.NO_WRAP))
        }
        // CredentialStore must know whether the change reached persistent storage.
        editor.commit()
    }.getOrDefault(false)
}
