package com.cx.cakepet

import android.content.Context
import org.json.JSONObject

/**
 * Shared function availability vocabulary. Missing keys and [] are equivalent.
 * Every path is checked independently; there is no inheritance or fallback.
 */
internal object MaterialFunctionSupport {
    val STATIC = listOf("standby", "static_pool")
    /** Optional home-card preview pool while this role is summoned onto the screen. */
    val SUMMONED = listOf("menu", "summoned")
    /** Optional Function pool for ordinary home-card animated preview. */
    val PREVIEW = listOf("menu", "preview")
    val NORMAL = listOf("standby", "pool")
    val THROW = listOf("touch", "roll")
    val SNAP = listOf("snap", "pool")
    val FEED = listOf("feed", "food")
    val LEAP = listOf("climb", "leap", "leap")
    val FORAGE = listOf("climb", "forage", "move")

    fun available(root: JSONObject, path: List<String>, imageAvailable: (String) -> Boolean = { true }): Boolean {
        val modes = root.optJSONObject("modes") ?: return false
        if (FunctionAvailability.isConfigured(root) && path == NORMAL) return FunctionAvailability.displayFrames(root).any { imageAvailable(it.optString("res")) }
        val candidates = parseFunctions(root)[path].orEmpty()
        return candidates.any { start ->
            val visited = mutableSetOf<String>()
            var current: String? = start
            var valid = true
            while (!current.isNullOrBlank()) {
                if (!visited.add(current)) break
                val mode = modes.optJSONObject(current)
                val frames = mode?.let { RigModes.frames(current.orEmpty(), it) }
                if (frames == null || frames.length() == 0) {
                    valid = false
                    break
                }
                for (index in 0 until frames.length()) {
                    val frame = frames.optJSONObject(index)
                    if (frame == null) { valid = false; break }
                    val res = frame.optString("res")
                    val delay = frame.opt("delay")
                    val delayValid = when (delay) {
                        is Number -> delay.toLong() > 0
                        is org.json.JSONArray -> delay.length() == 2 &&
                            delay.opt(0) is Number && delay.opt(1) is Number &&
                            delay.optLong(0) > 0 && delay.optLong(1) >= delay.optLong(0)
                        else -> false
                    }
                    if (res.isBlank() || !imageAvailable(res) || !delayValid) {
                        valid = false
                        break
                    }
                }
                if (!valid) break
                if (mode != null && RolePackageContract.playbackMode(mode) == "infinite") break
                current = mode?.optString("nextMode")?.takeIf { it.isNotBlank() && it != "null" }
            }
            valid
        }
    }

    fun read(ctx: Context, instanceId: String): JSONObject? {
        val descriptor = RoleStore.descriptorForInstance(ctx, instanceId) ?: return null
        return runCatching {
            val source = if (descriptor.source == RoleSource.ASSETS) {
                ctx.assets.open("${descriptor.rootPath}/modes.jsonc").bufferedReader().use { it.readText() }
            } else {
                java.io.File(ctx.filesDir, "roles/${descriptor.rootPath}/modes.jsonc").readText()
            }
            parseJsonc(source).also { RolePackMigration.migrate(it) }
        }.getOrNull()
    }

    /** Only declare mandatory mappings established by actual runtime callers. */
    fun requirement(label: String): List<String>? = when (label) {
        "抛掷" -> THROW
        "吸附" -> SNAP
        "投食" -> FEED
        "飞跃" -> LEAP
        "自动觅食" -> FORAGE
        else -> null // Bare climbing has physical state but no mandatory climb-only animation.
    }

    fun hasDisplay(ctx: Context, instanceId: String): Boolean = hasPlayable(ctx, instanceId, NORMAL)

    fun hasPlayable(ctx: Context, instanceId: String, path: List<String>): Boolean {
        val root = read(ctx, instanceId) ?: return false
        val descriptor = RoleStore.descriptorForInstance(ctx, instanceId) ?: return false
        val rig = RigPack(ctx, descriptor.rootPath, descriptor.source, root)
        val imageCache = mutableMapOf<String, Boolean>()
        val playable = available(root, path) { res ->
            imageCache.getOrPut(res) {
                if (RigModes.token(res)) return@getOrPut rig.ready(res)
                runCatching {
                    val options = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    if (descriptor.source == RoleSource.ASSETS) {
                        ctx.assets.open("${descriptor.rootPath}/$res").use {
                            android.graphics.BitmapFactory.decodeStream(it, null, options)
                        }
                    } else {
                        val base = java.io.File(ctx.filesDir, "roles/${descriptor.rootPath}").canonicalFile
                        val image = java.io.File(base, res).canonicalFile
                        if (image.toPath().startsWith(base.toPath()) && image.isFile)
                            android.graphics.BitmapFactory.decodeFile(image.absolutePath, options)
                    }
                    options.outWidth > 0 && options.outHeight > 0
                }.getOrDefault(false)
            }
        }
        return playable
    }

    fun missing(ctx: Context, instanceId: String, label: String): String? {
        if (read(ctx, instanceId)?.let(FunctionAvailability::isConfigured) == true) return null
        if (label == "移动") return if (hasPlayable(ctx, instanceId, STATIC)) null
            else "素材包必要动画缺失，移动强制开启"
        val path = requirement(label) ?: return null
        return if (hasPlayable(ctx, instanceId, path)) null
            else "素材包必要动画缺失，该功能强制关闭"
    }
}
