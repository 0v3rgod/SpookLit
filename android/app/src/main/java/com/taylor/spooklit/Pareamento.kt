package com.taylor.spooklit

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PublicKey
import java.security.spec.ECGenParameterSpec

/**
 * Guarda o token do Hub e a identidade do aparelho.
 *
 * O token fica em EncryptedSharedPreferences (AES-256-GCM). A chave do
 * aparelho fica no AndroidKeyStore e pode ser usada no pareamento futuro.
 */
object Pareamento {
    private const val TAG = "SpookLit"
    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val ALIAS_CHAVE = "spooklit_chave_dispositivo"
    private const val PREFS_SEGURO = "spooklit_secure_prefs"
    private const val KEY_TOKEN = "token_sessao"
    private const val KEY_TOKEN_IA = "token_ia_spook"

    @Volatile
    private var prefsSegurasCache: SharedPreferences? = null
    private val prefsLock = Any()

    private fun obterPrefsSeguras(context: Context): SharedPreferences {
        prefsSegurasCache?.let { return it }
        synchronized(prefsLock) {
            prefsSegurasCache?.let { return it }
            val appCtx = context.applicationContext
            val seguras = try {
                val masterKey = MasterKey.Builder(appCtx)
                    .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                    .build()
                EncryptedSharedPreferences.create(
                    appCtx,
                    PREFS_SEGURO,
                    masterKey,
                    EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                    EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
                )
            } catch (e: Exception) {
                Log.w(TAG, "EncryptedSharedPreferences indisponivel: ${e.message}")
                appCtx.getSharedPreferences(PREFS_SEGURO, Context.MODE_PRIVATE)
            }
            prefsSegurasCache = seguras
            return seguras
        }
    }

    fun salvarToken(context: Context, token: String) {
        obterPrefsSeguras(context).edit().putString(KEY_TOKEN, token.trim()).apply()
    }

    fun obterToken(context: Context): String? =
        obterPrefsSeguras(context).getString(KEY_TOKEN, null)?.takeIf { it.isNotBlank() }

    fun limparToken(context: Context) {
        obterPrefsSeguras(context).edit().remove(KEY_TOKEN).apply()
    }

    fun salvarTokenIa(context: Context, token: String) {
        obterPrefsSeguras(context).edit().putString(KEY_TOKEN_IA, token.trim()).apply()
    }

    fun obterTokenIa(context: Context): String? =
        obterPrefsSeguras(context).getString(KEY_TOKEN_IA, null)?.takeIf { it.isNotBlank() }

    /** Cria (uma vez) a chave EC do aparelho no AndroidKeyStore. */
    fun gerarOuCarregarChave() {
        val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER)
        keyStore.load(null)
        if (keyStore.containsAlias(ALIAS_CHAVE)) return

        val parametros = KeyGenParameterSpec.Builder(
            ALIAS_CHAVE,
            KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY
        )
            .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
            .setDigests(KeyProperties.DIGEST_SHA256)
            .build()

        KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, KEYSTORE_PROVIDER).apply {
            initialize(parametros)
            generateKeyPair()
        }
    }

    fun obterChavePublica(): PublicKey {
        val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER)
        keyStore.load(null)
        return keyStore.getCertificate(ALIAS_CHAVE).publicKey
    }

    fun obterChavePublicaPem(): String {
        val base64 = Base64.encodeToString(obterChavePublica().encoded, Base64.NO_WRAP)
        return "-----BEGIN PUBLIC KEY-----\n$base64\n-----END PUBLIC KEY-----"
    }
}
