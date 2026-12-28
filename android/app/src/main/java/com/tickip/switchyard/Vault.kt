package com.tickip.switchyard

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Encrypts what must not be readable in the app's files, with a key that never leaves the
 * phone's keystore. [owner] is part of the encryption: text sealed for one opens for no other.
 */
object Vault {
    private const val KEYSTORE = "AndroidKeyStore"
    private const val ALIAS = "switchyard_logins"
    private const val TRANSFORM = "AES/GCM/NoPadding"
    private const val IV_BYTES = 12

    /** Null when the phone's keystore doesn't cooperate. */
    fun seal(owner: String, text: String): String? = try {
        val cipher = Cipher.getInstance(TRANSFORM).apply { init(Cipher.ENCRYPT_MODE, key()) }
        cipher.updateAAD(owner.toByteArray())
        Base64.getEncoder().encodeToString(cipher.iv + cipher.doFinal(text.toByteArray()))
    } catch (_: Exception) {
        null
    }

    /** Null when it can't be read: sealed for another owner, or the phone's keys were reset. */
    fun open(owner: String, sealed: String): String? = try {
        val bytes = Base64.getDecoder().decode(sealed)
        val cipher = Cipher.getInstance(TRANSFORM)
            .apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, IV_BYTES)) }
        cipher.updateAAD(owner.toByteArray())
        String(cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES))
    } catch (_: Exception) {
        null
    }

    @Synchronized
    private fun key(): SecretKey {
        val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).run {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build(),
            )
            generateKey()
        }
    }
}

/** The keys for sites' own alerts, each tied to its site and that site's origin. Never shown, exported or logged. */
class FeedKeys(context: Context) {
    private val sp = context.applicationContext.getSharedPreferences("feed_keys", Context.MODE_PRIVATE)

    private fun owner(site: Site) = "alerts|${site.id}|${Address.origin(site.url)}"

    fun find(site: Site): String? = if (site.addressInactive) null else sp.getString(owner(site), null)?.let { Vault.open(owner(site), it) }

    fun has(site: Site): Boolean = find(site) != null

    fun save(site: Site, key: String): Boolean {
        if (site.addressInactive) return false
        val sealed = Vault.seal(owner(site), key) ?: return false
        sp.edit().putString(owner(site), sealed).apply()
        return true
    }

    val isEmpty: Boolean get() = sp.all.isEmpty()

    /** Drops the keys of sites that are gone or moved to another origin. */
    fun keepOnly(sites: List<Site>) {
        val left = sp.all.keys - sites.map { owner(it) }.toSet()
        if (left.isNotEmpty()) sp.edit().apply { left.forEach { remove(it) } }.apply()
    }

    /** All previous keys of this ID, including orphan keys at the proposed destination. */
    internal fun prepareAddressCorrection(id: String): CorrectionErase? {
        if (id.isEmpty() || '|' in id) return null
        return PrefsCorrectionErase.prepare(sp, { CorrectionCredentials.feedMatches(it, id) })
    }

    fun forgetAll() = sp.edit().clear().apply()
}
