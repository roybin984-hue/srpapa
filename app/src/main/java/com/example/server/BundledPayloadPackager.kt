package com.example.server

import android.content.Context
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Packages the bundled Termux/Python runtime files from assets/sr_bundle
 * into an in-memory ZIP archive inside a single project folder (SR-BR-GLORY/)
 * for automatic vault seeding and isolated device extraction.
 */
object BundledPayloadPackager {

    const val BUNDLE_ASSET_DIR = "sr_bundle"
    const val BUNDLE_FOLDER_NAME = "SR-BR-GLORY"
    const val BUNDLE_ZIP_NAME = "sr_br_glory_pack.zip"
    const val BUNDLE_FILE_ID = "sr_bundled_br_glory_pack"

    fun listBundledAssetNames(context: Context): List<String> {
        return try {
            context.assets.list(BUNDLE_ASSET_DIR)
                ?.filter { it.isNotBlank() }
                ?.sorted()
                .orEmpty()
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun buildZipArchive(context: Context): ByteArray? {
        val names = listBundledAssetNames(context)
        if (names.isEmpty()) return null
        return try {
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            var packed = 0
            ZipOutputStream(out).use { zos ->
                zos.putNextEntry(ZipEntry("$BUNDLE_FOLDER_NAME/"))
                zos.closeEntry()
                for (name in names) {
                    val assetPath = "$BUNDLE_ASSET_DIR/$name"
                    context.assets.open(assetPath).use { input ->
                        zos.putNextEntry(ZipEntry("$BUNDLE_FOLDER_NAME/$name"))
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            zos.write(buffer, 0, read)
                        }
                        zos.closeEntry()
                        packed++
                    }
                }
            }
            if (packed > 0) out.toByteArray() else null
        } catch (_: Exception) {
            null
        }
    }

    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { "%02x".format(it) }
}
