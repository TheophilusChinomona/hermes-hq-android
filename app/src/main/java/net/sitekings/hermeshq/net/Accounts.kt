package net.sitekings.hermeshq.net

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

@Serializable
data class SavedCookie(
    val name: String,
    val value: String,
    val domain: String,
    val path: String,
    val expiresAt: Long? = null,
    val secure: Boolean = false,
    val httpOnly: Boolean = false,
    val hostOnly: Boolean = true,
)

@Serializable
data class NousTokens(
    val accessToken: String,
    val refreshToken: String,
    /** Epoch seconds; 0 = unknown. */
    val expiresAt: Long,
    val userId: String,
    val obtainedAt: Long? = null,
    /** null = "nous"; otherwise the gateway's own-login provider. */
    val provider: String? = null,
)

/** A saved gateway sign-in (spec 01 §2.1). The password is never stored. */
@Serializable
data class GatewayAccount(
    val url: String,
    val username: String,
    val label: String? = null,
    val provider: String? = null,
    val cookies: List<SavedCookie> = emptyList(),
    val nous: NousTokens? = null,
    /** The session ended; keep url + username for a prefilled form. */
    val rejected: Boolean = false,
) {
    val key: String get() = accountKey(url, username)
    val isNous: Boolean get() = nous != null || username.startsWith("nous:")
    val displayHost: String get() = label?.takeIf { it.isNotBlank() } ?: url.substringAfter("://").substringBefore('/')
    val displayUser: String get() = if (username.startsWith("nous:")) "Nous account" else username
    val signedIn: Boolean get() = !rejected && (nous != null || cookies.isNotEmpty())
    /** The built-in demo gateway (answered in-process, never over the network). */
    val isDemo: Boolean get() = url == net.sitekings.hermeshq.demo.DemoGateway.URL

    companion object {
        fun accountKey(url: String, username: String): String = url.lowercase().trimEnd('/') + "\n" + username
    }
}

@Serializable
data class SavedAccounts(val current: String? = null, val accounts: List<GatewayAccount> = emptyList()) {
    val currentAccount: GatewayAccount? get() = accounts.firstOrNull { it.key == current }
}

/**
 * Accounts encrypted with an Android Keystore AES-GCM key, in no-backup storage so a restored backup can never
 * replay a spent Nous refresh token (spec 01 §1). Every read-modify-write is serialised.
 */
class AccountVault(context: Context) {
    private val file = File(context.noBackupFilesDir, "accounts.bin")
    private val lock = Any()

    fun load(): SavedAccounts = synchronized(lock) {
        if (!file.exists()) return SavedAccounts()
        runCatching {
            val raw = file.readBytes()
            val iv = raw.copyOfRange(0, 12)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
            HermesJson.decodeFromString<SavedAccounts>(String(c.doFinal(raw.copyOfRange(12, raw.size)), Charsets.UTF_8))
        }.getOrElse { SavedAccounts() }
    }

    fun update(transform: (SavedAccounts) -> SavedAccounts): SavedAccounts = synchronized(lock) {
        val next = transform(load())
        if (next.accounts.isEmpty()) {
            file.delete()
        } else {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.ENCRYPT_MODE, key())
            val body = c.doFinal(HermesJson.encodeToString(next).toByteArray(Charsets.UTF_8))
            val tmp = File(file.parentFile, "accounts.tmp")
            tmp.writeBytes(c.iv + body)
            if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
        }
        next
    }

    /** Saves [account] as current, most recent first. */
    fun saveCurrent(account: GatewayAccount) = update { s ->
        SavedAccounts(account.key, listOf(account) + s.accounts.filter { it.key != account.key })
    }

    /** Replaces an account in place (cookie renewals, token rotations) without changing which one is current. */
    fun replace(account: GatewayAccount) = update { s ->
        s.copy(accounts = s.accounts.map { if (it.key == account.key) account else it })
    }

    fun remove(key: String) = update { s ->
        val rest = s.accounts.filter { it.key != key }
        SavedAccounts(if (s.current == key) rest.firstOrNull()?.key else s.current, rest)
    }

    fun setCurrent(key: String) = update { it.copy(current = key) }

    private fun key(): SecretKey {
        keyForTests?.let { return it }
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    companion object {
        private const val ALIAS = "hermeshq.accounts.v1"
        /** JVM screenshot tests only: Robolectric has no AndroidKeyStore. Never set in the app. */
        @androidx.annotation.VisibleForTesting internal var keyForTests: SecretKey? = null
    }
}
