package com.cx.cakepet

import android.graphics.Bitmap
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RigPlaybackTest {
    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext
    private fun visible(bitmap: Bitmap?): Boolean {
        if (bitmap == null) return false
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        return pixels.count { (it ushr 24) > 32 } > 32
    }

    @Test fun presetsRenderDistinctBodiesAndFood() {
        val bodies = mutableListOf<Bitmap>()
        val presets = RigPresets.palettes(ctx)
        assertEquals(7, presets.length())
        presets.keys().forEach { name ->
            val base = "baishu-rig"
            val root = ctx.assets.open("$base/modes.jsonc").bufferedReader().use { JSONObject(it.readText()) }
            RigPresets.apply(ctx, root, name)
            val pack = RigPack(ctx, base, RoleSource.ASSETS, root)
            for (mode in listOf("静坐", "食物", "摸摸头", "探头", "扒鱼", "翻滚", "投食", "风滚草")) {
                val data = root.getJSONObject("modes").getJSONObject(mode)
                val res = RigModes.frames(mode, data)!!.getJSONObject(0).getString("res")
                assertTrue("$name/$mode", pack.ready(res))
                val bitmap = pack.render(res, now = 1000L)
                assertTrue("$name/$mode", visible(bitmap))
                if (mode == "静坐") {
                    assertFalse("duplicate body $name", bodies.any { it.sameAs(bitmap) })
                    bodies.add(requireNotNull(bitmap))
                }
            }
        }
    }

    @Test fun animationManagerLoadsBothKindsOfSkeleton() {
        for (base in listOf("baishu-rig","black-cat")) {
            val meta = loadPackMeta(ctx, base, RoleSource.ASSETS)
            val manager = ImageModeManager(ctx, meta)
            val modes = requireNotNull(meta.functionConfig).getJSONObject("modes")
            modes.keys().forEach { key ->
                assertTrue(key, manager.isPlayableMode(key))
                val clip = requireNotNull(manager.createClip(key))
                assertNotNull(key, clip.currentBitmap())
                clip.advance(75)
                assertNotNull(key, clip.currentBitmap(overlay = true))
            }
            assertTrue(visible(manager.staticDisplayFrame()?.first))
        }
    }
}
