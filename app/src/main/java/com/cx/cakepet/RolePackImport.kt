package com.cx.cakepet

import android.content.Context
import android.net.Uri
import net.lingala.zip4j.ZipFile
import java.io.File
import java.nio.charset.Charset
import java.util.UUID

/** Shared by the material library and home picker. Call on an IO worker. */
internal object RolePackImport {
    val types get() = arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")

    fun read(ctx: Context, uri: Uri): String {
        val id = "u_" + UUID.randomUUID().toString().replace("-", "")
        val dest = File(ctx.filesDir, "roles/$id")
        val zip = File(ctx.cacheDir, "zip_import_$id.tmp")
        try {
            requireNotNull(ctx.contentResolver.openInputStream(uri)) { "无法打开所选文件" }.use { input ->
                zip.outputStream().use { input.copyTo(it) }
            }
            val fallback = uri.lastPathSegment?.substringAfterLast('/')?.substringBeforeLast('.')
                ?.takeIf { it.isNotBlank() } ?: "导入素材包"
            var last: Exception? = null
            for (encoding in listOf("UTF-8", "GB18030", "GBK")) {
                if (!Charset.isSupported(encoding)) continue
                try {
                    check(dest.mkdirs()) { "无法创建素材包目录" }
                    extract(zip, dest, Charset.forName(encoding))
                    File(dest, RolePackNormalizer.REPORT_FILE).delete()
                    RolePackNormalizer.original(dest).delete()
                    File(dest, RolePackNormalizer.PRE_120_FILE).delete()
                    RolePackEditing.prepareEditable(dest, id, fallback)
                    last = null
                    break
                } catch (e: Exception) {
                    dest.deleteRecursively()
                    last = e
                }
            }
            last?.let { throw it }
            val json = parseJsonc(File(dest, "modes.jsonc").readText())
            RoleStore.addUserRole(ctx, UserRoleTemplate(id, json.optString("name", fallback), id,
                json.optInt("packId", -1), json.optString("shortName"), "FILES", parseAuthors(json)))
            return id
        } catch (e: Exception) {
            dest.deleteRecursively()
            throw e
        } finally {
            zip.delete()
        }
    }

    private fun extract(file: File, dest: File, encoding: Charset) {
        ZipFile(file).use { zip ->
            zip.setCharset(encoding)
            val root = dest.canonicalFile
            for (entry in zip.fileHeaders) {
                val target = File(root, entry.fileName).canonicalFile
                require(target == root || target.startsWith(root)) { "非法的压缩包路径：${entry.fileName}" }
                if (entry.isDirectory) target.mkdirs()
                else {
                    target.parentFile?.mkdirs()
                    zip.getInputStream(entry).use { stream -> target.outputStream().use { stream.copyTo(it) } }
                }
            }
        }
        if (!File(dest, "modes.jsonc").isFile) {
            val wrapper = dest.listFiles()?.firstOrNull { it.isDirectory && File(it, "modes.jsonc").isFile }
            wrapper?.listFiles()?.forEach { check(it.renameTo(File(dest, it.name))) { "无法整理素材包目录" } }
            wrapper?.delete()
        }
    }
}
