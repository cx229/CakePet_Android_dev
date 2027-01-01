package com.cx.cakepet

import android.content.Context
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import org.json.JSONObject

/** Only immutable assets from the APK enter this cache. A real directory entry
 * survives cache eviction and exports as an ordinary file on both platforms. */
internal object PresetAssets {
    private const val RIG = "skeletal/baisu.cp3d.json"

    fun create(ctx: Context, dir: File, name: String) {
        dir.mkdirs()
        val manifest = File(dir, "modes.jsonc")
        val raw = ctx.assets.open("baishu-rig/modes.jsonc").bufferedReader().use { it.readText() }
        val doc = parseJsonc(raw)
        RigPresets.apply(ctx, doc, name)
        install(ctx, dir, RIG)
        ensurePortrait(ctx, dir, doc)
        manifest.writeText(CompactJsoncWriter.write(doc, raw))
    }

    fun ensurePortrait(ctx: Context, dir: File, doc: JSONObject) {
        val frames = doc.optJSONObject("modes")?.optJSONObject("外出")?.optJSONArray("frames") ?: return
        if (frames.length() != 1) return
        val path = frames.optJSONObject(0)?.optString("res") ?: return
        if (!path.startsWith("外出/") || File(dir, path).exists()) return
        val palettes = RigPresets.palettes(ctx)
        if(ctx.assets.list("baishu-rig/外出")?.contains(path.removePrefix("外出/"))!=true)return
        if (palettes.keys().asSequence().any { path == "外出/" + palettes.getJSONObject(it).optString("still", it) + ".png" })
            install(ctx, dir, path)
    }

    // Replacements unlink the local directory entry. Custom art is never linked.
    @Synchronized private fun install(ctx: Context, dir: File, relative: String) {
        val target = File(dir, relative)
        if (target.exists()) return
        val bytes = ctx.assets.open("baishu-rig/$relative").use { it.readBytes() }
        target.parentFile!!.mkdirs()
        try {
            val pool = File(ctx.cacheDir, "preset-assets").apply { mkdirs() }
            val key = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
            val blob = File(pool, key)
            if (!blob.isFile || !blob.readBytes().contentEquals(bytes)) {
                val temp = File.createTempFile("asset", ".tmp", pool)
                try {
                    temp.writeBytes(bytes)
                    check(temp.setReadOnly() && temp.renameTo(blob))
                } finally { temp.delete() }
            }
            Files.createLink(target.toPath(), blob.toPath())
        } catch (_: Exception) {
            if (!target.exists()) target.writeBytes(bytes)
        }
    }
}
