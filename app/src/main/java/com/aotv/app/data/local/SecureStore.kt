// ─── data/local/SecureStore.kt (Lote 19 — tokens cifrados) ─────────────────
// Cifra os segredos em repouso (tokens, sessões, chaves de API) com AES-256-GCM
// e a chave guardada no AndroidKeyStore — em vez de texto puro no
// SharedPreferences. Sem dependência nova: a androidx.security:security-crypto
// (EncryptedSharedPreferences) foi descontinuada; este é o mesmo mecanismo
// (Keystore + AES-GCM) implementado direto.
//
// Formato no arquivo: "enc1:<iv base64>:<ciphertext base64>". Valores legados
// em texto puro são reconhecidos e migram p/ cifrado na próxima leitura/escrita.
// O backup continua levando o valor EM CLARO (só com o toggle de segredos),
// então restaurar noutro aparelho segue funcionando — o writeRawPref da
// PlatformPrefs cifra de novo no destino.

package com.aotv.app.data.local

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

object SecureStore {
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val ALIAS = "aotv_secure_v1"
    private const val PREFIX = "enc1:"
    private val lock = Any()

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        gen.init(
            KeyGenParameterSpec.Builder(
                ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    fun encrypt(plain: String): String = synchronized(lock) {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        val iv = c.iv
        val ct = c.doFinal(plain.toByteArray(Charsets.UTF_8))
        PREFIX + Base64.encodeToString(iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(ct, Base64.NO_WRAP)
    }

    /**
     * Decifra "enc1:…". Valor legado em texto puro volta como está (migra na
     * próxima escrita). Corrompido/chave perdida → null (o valor se perde, o
     * app segue — o usuário reconecta a conta).
     */
    fun decrypt(value: String): String? {
        if (!value.startsWith(PREFIX)) return value
        if (value.isBlank()) return value
        return runCatching {
            synchronized(lock) {
                val parts = value.removePrefix(PREFIX).split(':', limit = 2)
                if (parts.size != 2) return@runCatching null
                val c = Cipher.getInstance("AES/GCM/NoPadding")
                c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP)))
                String(c.doFinal(Base64.decode(parts[1], Base64.NO_WRAP)), Charsets.UTF_8)
            }
        }.getOrNull()
    }

    /** Cifra se ainda estiver em texto puro; já cifrado volta igual. */
    fun encryptIfPlain(value: String): String =
        if (value.startsWith(PREFIX)) value else runCatching { encrypt(value) }.getOrDefault(value)
}
