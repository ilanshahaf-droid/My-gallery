package com.ilan.gallery

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Stage 2: AES-256-GCM encryption with keys that live in the Android
 * KeyStore and never leave it. Two separate keys: one for cloud refresh
 * tokens, one for the locked folder. The keys are deliberately NOT bound
 * to biometrics — a changed fingerprint must never lock the user out of
 * their own files; the biometric prompt stays a UI gate (plus FLAG_SECURE).
 *
 * Stream format (chunked AEAD, so large videos never load into memory and
 * every 64KB chunk is authenticated on its own):
 *   "GLY2" | version(1) | base IV(12) | chunks of [len(4, BE)][ciphertext+tag]
 *   terminated by len 0. Chunk i uses base IV with its last 4 bytes XOR i.
 */
object AppCrypto {
    const val TOKENS = "gallery_tokens_v1"
    const val VAULT = "gallery_vault_v1"

    private val MAGIC = byteArrayOf('G'.code.toByte(), 'L'.code.toByte(), 'Y'.code.toByte(), '2'.code.toByte())
    private const val VERSION = 1
    private const val IV_LEN = 12
    private const val TAG_BITS = 128
    private const val CHUNK = 64 * 1024
    private val random = SecureRandom()

    @Synchronized
    fun key(alias: String): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(alias, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                // We supply a fresh random IV per value/file ourselves
                // (chunked format above), so the KeyStore must allow it.
                .setRandomizedEncryptionRequired(false)
                .build()
        )
        return gen.generateKey()
    }

    private fun cipher(mode: Int, key: SecretKey, baseIv: ByteArray, chunk: Int, aad: String): Cipher {
        val iv = baseIv.copyOf()
        for (i in 0..3) iv[IV_LEN - 1 - i] = (iv[IV_LEN - 1 - i].toInt() xor (chunk ushr (8 * i))).toByte()
        return Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, key, GCMParameterSpec(TAG_BITS, iv))
            updateAAD(aad.toByteArray(Charsets.UTF_8))
        }
    }

    /** True when the file starts with our header (i.e. already encrypted). */
    fun isEncrypted(f: File): Boolean = try {
        f.inputStream().use { s ->
            val head = ByteArray(MAGIC.size + 1)
            s.read(head) == head.size && head.copyOf(MAGIC.size).contentEquals(MAGIC) && head[MAGIC.size].toInt() == VERSION
        }
    } catch (_: Exception) { false }

    fun encryptStream(key: SecretKey, aad: String, input: InputStream, output: OutputStream) {
        val baseIv = ByteArray(IV_LEN).also { random.nextBytes(it) }
        output.write(MAGIC); output.write(VERSION); output.write(baseIv)
        val buf = ByteArray(CHUNK)
        var chunk = 0
        while (true) {
            var n = 0
            while (n < CHUNK) {
                val r = input.read(buf, n, CHUNK - n)
                if (r < 0) break
                n += r
            }
            if (n == 0) break
            val ct = cipher(Cipher.ENCRYPT_MODE, key, baseIv, chunk++, aad).doFinal(buf, 0, n)
            output.write(ct.size ushr 24); output.write(ct.size ushr 16); output.write(ct.size ushr 8); output.write(ct.size)
            output.write(ct)
            if (n < CHUNK) break
        }
        output.write(0); output.write(0); output.write(0); output.write(0)
        output.flush()
    }

    /**
     * Decrypts our format. A stream without the header is copied as-is, so
     * pre-stage-2 (plaintext) vault files keep working until migration
     * reaches them. Throws on any authentication failure — callers must
     * treat that as "cannot open", never fall back to partial output.
     */
    fun decryptStream(key: SecretKey, aad: String, input: InputStream, output: OutputStream) {
        val head = ByteArray(MAGIC.size + 1 + IV_LEN)
        var got = 0
        while (got < head.size) {
            val r = input.read(head, got, head.size - got)
            if (r < 0) break
            got += r
        }
        if (got < MAGIC.size + 1 || !head.copyOf(MAGIC.size).contentEquals(MAGIC) || head[MAGIC.size].toInt() != VERSION) {
            if (got > 0) output.write(head, 0, got)
            input.copyTo(output)
            output.flush()
            return
        }
        check(got == head.size) { "truncated header" }
        val baseIv = head.copyOfRange(MAGIC.size + 1, head.size)
        var chunk = 0
        while (true) {
            val lenBytes = ByteArray(4)
            var g = 0
            while (g < 4) {
                val r = input.read(lenBytes, g, 4 - g)
                check(r >= 0) { "truncated chunk" }
                g += r
            }
            val len = (lenBytes[0].toInt() and 0xFF shl 24) or (lenBytes[1].toInt() and 0xFF shl 16) or
                (lenBytes[2].toInt() and 0xFF shl 8) or (lenBytes[3].toInt() and 0xFF)
            if (len == 0) break
            check(len in 17..CHUNK + 16) { "bad chunk length" }
            val ct = ByteArray(len)
            g = 0
            while (g < len) {
                val r = input.read(ct, g, len - g)
                check(r >= 0) { "truncated chunk" }
                g += r
            }
            output.write(cipher(Cipher.DECRYPT_MODE, key, baseIv, chunk++, aad).doFinal(ct))
        }
        output.flush()
    }

    fun encryptString(alias: String, plain: String): String {
        val out = java.io.ByteArrayOutputStream()
        encryptStream(key(alias), alias, plain.toByteArray(Charsets.UTF_8).inputStream(), out)
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    /** Null on any failure (key gone, value corrupted) — caller signs out cleanly. */
    fun decryptString(alias: String, encoded: String): String? = try {
        val raw = Base64.decode(encoded, Base64.NO_WRAP)
        check(raw.size > MAGIC.size && raw.copyOf(MAGIC.size).contentEquals(MAGIC)) { "not encrypted" }
        val out = java.io.ByteArrayOutputStream()
        decryptStream(key(alias), alias, raw.inputStream(), out)
        out.toString(Charsets.UTF_8.name())
    } catch (_: Exception) { null }
}
