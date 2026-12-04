package com.example.server

import android.content.Context
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Packages Admin-selected files into an in-memory ZIP archive inside a single
 * project folder (SR-BR-GLORY/) for encrypted Firebase sharedPayloads upload.
 * Zero bot runtime files are bundled inside the APK itself.
 */
object BundledPayloadPackager {

    const val BUNDLE_FOLDER_NAME = "SR-BR-GLORY"
    const val BUNDLE_ZIP_NAME = "sr_br_glory_pack.zip"
    const val BUNDLE_FILE_ID = "sr_bundled_br_glory_pack"
    private val HASH_SUFFIX_REGEX = Regex("""_[0-9a-fA-F]{8}(?=\.[^.]+$)""")

    fun listBundledAssetNames(@Suppress("UNUSED_PARAMETER") context: Context): List<String> = emptyList()

    fun buildZipArchive(@Suppress("UNUSED_PARAMETER") context: Context): ByteArray? = null

    fun sanitizePickedFileName(rawName: String): String {
        val base = rawName.replace('\\', '/').substringAfterLast('/').trim()
        val stripped = HASH_SUFFIX_REGEX.replace(base, "")
        return stripped.ifBlank { "payload.py" }
    }

    fun packageFilesIntoZip(
        files: List<Pair<String, ByteArray>>,
        folderName: String = BUNDLE_FOLDER_NAME
    ): ByteArray {
        val out = ByteArrayOutputStream()
        val seenNames = mutableSetOf<String>()
        ZipOutputStream(out).use { zos ->
            val cleanFolder = folderName.trim('/').ifBlank { BUNDLE_FOLDER_NAME }
            zos.putNextEntry(ZipEntry("$cleanFolder/"))
            zos.closeEntry()
            for ((rawName, bytes) in files) {
                val cleanName = sanitizePickedFileName(rawName)
                if (!seenNames.add(cleanName.lowercase())) continue
                zos.putNextEntry(ZipEntry("$cleanFolder/$cleanName"))
                zos.write(bytes)
                zos.closeEntry()
            }
        }
        return out.toByteArray()
    }

    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { "%02x".format(it) }
}
