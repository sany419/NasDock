package com.nas.remotefiles.data

import android.content.Context
import android.os.Build
import android.security.KeyPairGeneratorSpec
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.SecureRandom
import java.util.Calendar
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.security.auth.x500.X500Principal

/**
 * 敏感字符串的加密存储：AES 密钥放在 Android Keystore 里（不可导出），
 * 密文（IV + ciphertext，Base64）存 SharedPreferences。
 * API 23+ 用 Keystore 原生 AES/GCM；API 19~22 没有 Keystore AES，
 * 改为随机 AES 密钥用 Keystore RSA 公钥包裹后存盘，数据用 AES/CBC 加密。
 * 解密失败（密钥失效等）返回 null，调用方按「无数据」处理。
 */
object SecureStore {

    private const val KEY_ALIAS = "rfs_secure_key_v1"
    private const val RSA_ALIAS = "rfs_secure_rsa_v1"
    private const val WRAPPED_KEY = "__wrapped_aes_key__"

    fun get(context: Context, file: String, key: String): String? {
        val sp = context.applicationContext.getSharedPreferences(file, Context.MODE_PRIVATE)
        val encoded = sp.getString(key, null) ?: return null
        return runCatching {
            val raw = Base64.decode(encoded, Base64.NO_WRAP)
            val ivLen = if (Build.VERSION.SDK_INT >= 23) 12 else 16
            require(raw.size > ivLen)
            val iv = raw.copyOfRange(0, ivLen)
            val ct = raw.copyOfRange(ivLen, raw.size)
            val cipher = Cipher.getInstance(transformation())
            if (Build.VERSION.SDK_INT >= 23) {
                cipher.init(Cipher.DECRYPT_MODE, secretKey(context, file), GCMParameterSpec(128, iv))
            } else {
                cipher.init(Cipher.DECRYPT_MODE, secretKey(context, file), IvParameterSpec(iv))
            }
            String(cipher.doFinal(ct), Charsets.UTF_8)
        }.getOrNull()
    }

    fun put(context: Context, file: String, key: String, value: String) {
        val sp = context.applicationContext.getSharedPreferences(file, Context.MODE_PRIVATE)
        val cipher = Cipher.getInstance(transformation())
        cipher.init(Cipher.ENCRYPT_MODE, secretKey(context, file))
        val iv = cipher.iv
        val ct = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        val encoded = Base64.encodeToString(iv + ct, Base64.NO_WRAP)
        sp.edit().putString(key, encoded).apply()
    }

    private fun transformation(): String =
        if (Build.VERSION.SDK_INT >= 23) "AES/GCM/NoPadding" else "AES/CBC/PKCS5Padding"

    private fun secretKey(context: Context, file: String): SecretKey {
        return if (Build.VERSION.SDK_INT >= 23) keystoreAesKey() else legacyAesKey(context, file)
    }

    /** API 23+：Keystore 里生成/取回 AES 密钥，密钥材料永不离开 Keystore */
    private fun keystoreAesKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    /** API 19~22：随机 AES 密钥，RSA 包裹后存 SharedPreferences */
    private fun legacyAesKey(context: Context, file: String): SecretKey {
        val sp = context.applicationContext.getSharedPreferences(file, Context.MODE_PRIVATE)
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (!ks.containsAlias(RSA_ALIAS)) {
            val start = Calendar.getInstance()
            val end = Calendar.getInstance().apply { add(Calendar.YEAR, 30) }
            @Suppress("DEPRECATION")
            val spec = KeyPairGeneratorSpec.Builder(context.applicationContext)
                .setAlias(RSA_ALIAS)
                .setSubject(X500Principal("CN=rfs-secure"))
                .setSerialNumber(BigInteger.ONE)
                .setStartDate(start.time)
                .setEndDate(end.time)
                .build()
            KeyPairGenerator.getInstance("RSA", "AndroidKeyStore").apply {
                initialize(spec)
                generateKeyPair()
            }
        }
        val wrapped = sp.getString(WRAPPED_KEY, null)
        if (wrapped != null) {
            val priv = (ks.getEntry(RSA_ALIAS, null) as KeyStore.PrivateKeyEntry).privateKey
            val cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding")
            cipher.init(Cipher.DECRYPT_MODE, priv)
            val keyBytes = cipher.doFinal(Base64.decode(wrapped, Base64.NO_WRAP))
            return SecretKeySpec(keyBytes, "AES")
        }
        val keyBytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val pub = ks.getCertificate(RSA_ALIAS).publicKey
        val cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding")
        cipher.init(Cipher.ENCRYPT_MODE, pub)
        val enc = Base64.encodeToString(cipher.doFinal(keyBytes), Base64.NO_WRAP)
        sp.edit().putString(WRAPPED_KEY, enc).apply()
        return SecretKeySpec(keyBytes, "AES")
    }
}
