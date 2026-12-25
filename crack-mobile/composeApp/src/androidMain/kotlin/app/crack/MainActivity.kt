package app.crack

import android.content.Context
import android.os.Bundle
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.mutableStateOf
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class MainActivity : ComponentActivity() {
    private val active = mutableStateOf(false)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val store = DeviceStore(applicationContext)
        setContent {
            ClientRoot(BuildConfig.ORIGIN,store,active.value) { state ->
                BackHandler(enabled = state.screen !in setOf(Screen.Home, Screen.Welcome, Screen.Starting) ||
                    state.options != null || state.draft != null) {
                    if (state.screen == Screen.Code) moveTaskToBack(true) else state.back()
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
