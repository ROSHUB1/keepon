package com.keepon.keepon

import android.content.Context
import android.graphics.Bitmap
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * Encrypted photo vault. JPEG bytes are encrypted with the Android Keystore key from [SecureStore]
 * and kept in the app's private storage on this phone. Nothing is uploaded.
 * Keeps at most [MAX_PHOTOS]; the oldest are removed first.
 */
object VaultStore {
    private const val DIR = "vault"
    private const val MAX_PHOTOS = 40

    private fun dir(ctx: Context): File {
        val d = File(ctx.applicationContext.filesDir, DIR)
        if (!d.exists()) d.mkdirs()
        return d
    }

    /** Returns true when the photo was stored. */
    fun save(ctx: Context, bitmap: Bitmap, tag: String): Boolean = try {
        val bos = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 90, bos)
        val enc = SecureStore.encrypt(Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP))
        File(dir(ctx), "$tag.enc").writeText(enc)
        trim(ctx)
        true
    } catch (_: Exception) {
        false
    }

    private fun trim(ctx: Context) {
        try {
            dir(ctx).listFiles()?.sortedByDescending { it.lastModified() }?.drop(MAX_PHOTOS)?.forEach { it.delete() }
        } catch (_: Exception) {
        }
    }

    /** Decrypted JPEG bytes, or null. */
    fun loadBytes(ctx: Context, tag: String): ByteArray? = try {
        val f = File(dir(ctx), "$tag.enc")
        if (!f.exists()) null
        else SecureStore.decrypt(f.readText())?.let { Base64.decode(it, Base64.NO_WRAP) }
    } catch (_: Exception) {
        null
    }

    /** Tags, newest first. */
    fun list(ctx: Context): List<String> =
        dir(ctx).listFiles()
            ?.filter { it.name.endsWith(".enc") }
            ?.sortedByDescending { it.lastModified() }
            ?.map { it.nameWithoutExtension }
            ?: emptyList()

    fun delete(ctx: Context, tag: String) {
        try { File(dir(ctx), "$tag.enc").delete() } catch (_: Exception) {}
    }

    fun purgeAll(ctx: Context) {
        try { dir(ctx).listFiles()?.forEach { it.delete() } } catch (_: Exception) {}
    }
}
