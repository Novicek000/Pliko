package app.pliko.vault

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import app.pliko.core.fs.FileSource
import app.pliko.core.vault.Vault
import app.pliko.core.vault.VaultItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** App side of "Sejf prywatny": unlock state, auto-lock and the optional fingerprint unlock. */
class VaultManager(private val context: Context) {
    val vault = Vault(File(context.filesDir, "vault"))
    private val _unlocked = MutableStateFlow(false)
    val unlocked: StateFlow<Boolean> = _unlocked
    private val _items = MutableStateFlow<List<VaultItem>>(emptyList())
    val items: StateFlow<List<VaultItem>> = _items
    private val prefs = context.getSharedPreferences("vault", Context.MODE_PRIVATE)

    val isSetUp: Boolean get() = vault.isSetUp

    fun refresh() {
        _unlocked.value = vault.isUnlocked
        _items.value = if (vault.isUnlocked) vault.items() else emptyList()
    }

    fun setUp(pin: String, hint: String) {
        vault.setUp(pin.toCharArray(), hint)
        refresh()
    }

    fun unlock(pin: String): Boolean = vault.unlock(pin.toCharArray()).also { refresh() }

    fun lock() {
        vault.lock()
        refresh()
    }

    fun sourceIfUnlocked(): FileSource? = if (vault.isUnlocked) vault.asFileSource() else null

    // ----- Biometric unlock: the master key is stored encrypted by a Keystore key that needs a fingerprint.

    private val alias = "pliko_vault_bio"

    fun biometricKeyStored(): Boolean = prefs.contains("bio_key")

    private fun bioKey(create: Boolean): SecretKey? {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(alias, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        if (!create) return null
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setUserAuthenticationRequired(true)
                .setInvalidatedByBiometricEnrollment(true)
                .build(),
        )
        return gen.generateKey()
    }

    /** Cipher to be authorised by BiometricPrompt before [enableBiometric]. */
    fun encryptCipher(): Cipher? = runCatching {
        Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, bioKey(create = true)) }
    }.getOrNull()

    fun decryptCipher(): Cipher? = runCatching {
        val data = Base64.decode(prefs.getString("bio_key", null) ?: return null, Base64.NO_WRAP)
        Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, bioKey(create = false), GCMParameterSpec(128, data, 0, 12)) }
    }.getOrElse {
        // Key invalidated (new fingerprint enrolled): fall back to the PIN.
        disableBiometric()
        null
    }

    fun enableBiometric(cipher: Cipher) {
        val sealed = cipher.iv + cipher.doFinal(vault.exportKey())
        prefs.edit().putString("bio_key", Base64.encodeToString(sealed, Base64.NO_WRAP)).apply()
    }

    fun unlockWithBiometric(cipher: Cipher): Boolean = runCatching {
        val data = Base64.decode(prefs.getString("bio_key", null)!!, Base64.NO_WRAP)
        vault.unlockWithKey(cipher.doFinal(data, 12, data.size - 12))
    }.getOrDefault(false).also { refresh() }

    fun disableBiometric() {
        prefs.edit().remove("bio_key").apply()
        runCatching { KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(alias) }
    }

    fun destroy() {
        disableBiometric()
        vault.destroy()
        refresh()
    }
}
