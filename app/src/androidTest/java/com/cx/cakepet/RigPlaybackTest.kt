package com.cx.cakepet

import android.graphics.Bitmap
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.test.core.app.ActivityScenario
import androidx.lifecycle.Lifecycle
import androidx.recyclerview.widget.RecyclerView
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

    @Test fun stableIdleResumesAfterOneAccentAndUsesAvailableRestArt() {
        val definition=rigDoc().getJSONObject("variables").getJSONObject("mood")
        definition.getJSONObject("idleRhythm").put("accentChance",1.0)
        val rhythm=IdleRhythm(kotlin.random.Random(23))
        val modes=listOf("静坐","趴着","摇头","宕机")
        fun choose()=rhythm.choose(modes,definition,0.0,false){ it in modes }
        val first=choose()
        assertEquals("静坐",first.mode)
        assertTrue(first.holdMs in 16000L..32000L)
        assertEquals("摇头",choose().mode)
        assertTrue(choose().mode in listOf("静坐","趴着"))
        rhythm.advance(91000)
        assertEquals("趴着",choose().mode)
        assertEquals("探头",rhythm.choose(listOf("探头","宕机-探头"),definition,-8.0,false){true}.mode)
        val controller=PetAnimationController(manager())
        assertTrue(controller.playIdle(modes,definition,0.0,false))
        val serial=controller.configuredPlaybackSerial
        assertTrue(controller.playIdle(modes,definition,0.0,false))
        assertEquals(serial,controller.configuredPlaybackSerial)
        assertTrue(controller.playConfiguredMode(listOf("摸摸头"),true))
        assertEquals("摸摸头",controller.getMode())
    }

    @Test fun idleUpgradePreservesEditedFollowUpAndRunsOnce() {
        val doc=rigDoc()
        doc.remove("idleEdition")
        val mood=doc.getJSONObject("variables").getJSONObject("mood")
        mood.remove("idleRhythm")
        val shake=doc.getJSONObject("modes").getJSONObject("摇头")
        shake.put("nextMode","高兴")
        assertTrue(PresetUpgrade.upgradeIdle(doc,rigDoc()))
        assertTrue(mood.has("idleRhythm"))
        assertEquals("高兴",doc.getJSONObject("modes").getJSONObject("摇头").getString("nextMode"))
        assertFalse(PresetUpgrade.upgradeIdle(doc,rigDoc()))
    }

    @Test fun sparsePresetsOnlyInstallSelectedArt() {
        for (name in RigPresets.palettes(ctx).keys()) {
            val dir = java.io.File(ctx.cacheDir, "preset-test-" + RolePackEditing.newId())
            try {
                PresetAssets.create(ctx, dir, name)
                assertFalse(dir.walkTopDown().any { it.extension == "png" })
                assertTrue(java.io.File(dir, "skeletal/baisu.cp3d.json").length() > 0)
                val doc = parseJsonc(java.io.File(dir, "modes.jsonc").readText())
                assertEquals(name, doc.getJSONObject("appearance").getString("preset"))
                val other = if (name == "元咪") "白酥" else "元咪"
                RigPresets.apply(ctx, doc, other)
                PresetAssets.ensurePortrait(ctx, dir, doc)
                assertTrue(doc.getJSONObject("modes").getJSONObject("外出").has("keyframes"))
            } finally { dir.deleteRecursively() }
        }
    }

    @Test fun forkRebindsOnlyTheChosenInstanceAndRejectsStaleEdits() {
        RoleStore.ensureInitialRole(ctx)
        val original = RoleStore.getHomeRoles(ctx)
        val first = original.first()
        val second = first.copy(instanceId = "inst_" + RolePackEditing.newId().removePrefix("custom_"))
        val source = requireNotNull(RoleRegistry.byId(first.templateId))
        val sourceFile = java.io.File(RolePackEditing.dir(ctx, source.rootPath), "modes.jsonc")
        val before = sourceFile.readText()
        val appearance = parseJsonc(before)
        RigPresets.apply(ctx, appearance, "元咪")
        val next = RolePackEditing.newId()
        try {
            RoleStore.setHomeRoles(ctx, original + second)
            RolePackEditing.duplicate(ctx, source, "另存测试", next, edited = appearance)
            RoleStore.rebindPack(ctx, second.instanceId, source.id, next)
            assertEquals(original + second.copy(templateId = next), RoleStore.getHomeRoles(ctx))
            assertTrue(runCatching { RoleStore.rebindPack(ctx, second.instanceId, source.id, next) }.isFailure)
            assertEquals(before, sourceFile.readText())
            assertEquals("元咪", parseJsonc(java.io.File(RolePackEditing.dir(ctx, next), "modes.jsonc").readText()).getJSONObject("appearance").getString("preset"))
        } finally {
            RoleStore.setHomeRoles(ctx, original)
            RoleStore.removeUserRole(ctx, next)
            RolePackEditing.dir(ctx, next).deleteRecursively()
        }
    }

    // Exercise Android hit testing. performClick() on the parent misses a child
    // consuming ACTION_DOWN (notably a non-clickable icon with a tooltip).
    @Test fun appearanceTabsAcceptTouchesOnIconsAndLabels() {
        RoleStore.ensureInitialRole(ctx)
        val role=RoleStore.getHomeRoles(ctx).first()
        val intent=android.content.Intent(ctx,RolePackEditorActivity::class.java)
            .putExtra("role_id",role.templateId)
            .putExtra("source_instance_id",role.instanceId)
            .putExtra("initial_appearance",true)
        val inst=InstrumentationRegistry.getInstrumentation()
        val panels=linkedMapOf("五官" to "基础眼型","表情" to "双眼同步","装扮" to "耳部",
            "比例" to "身体与四肢","道具" to "道具展示","外观" to "毛色")
        ActivityScenario.launch<RolePackEditorActivity>(intent).use { scenario ->
            for(part in 0..1) for((name,marker) in panels) {
                val rect=android.graphics.Rect()
                awaitUi(scenario) { host ->
                    val tab=byName(host,name) as? LinearLayout
                    host.hasWindowFocus() && tab?.isLaidOut==true &&
                        tab.getChildAt(part).getGlobalVisibleRect(rect) && !rect.isEmpty
                }
                val start=SystemClock.uptimeMillis()
                fun send(action:Int){
                    val event=MotionEvent.obtain(start,SystemClock.uptimeMillis(),action,
                        rect.exactCenterX(),rect.exactCenterY(),0)
                    event.source=InputDevice.SOURCE_TOUCHSCREEN
                    try { inst.sendPointerSync(event) } finally { event.recycle() }
                }
                send(MotionEvent.ACTION_DOWN)
                SystemClock.sleep(45)
                send(MotionEvent.ACTION_UP)
                inst.waitForIdleSync()
                scenario.onActivity { host ->
                    val target=name+if(part==0)"图标" else "文字"
                    assertTrue(target,byName(host,name)?.isSelected==true)
                    val results=ArrayList<View>()
                    host.window.decorView.findViewsWithText(results,marker,View.FIND_VIEWS_WITH_TEXT)
                    assertTrue(target+" 未打开 "+marker,results.any { it.isShown })
                }
            }
        }
    }

    @Test fun directAppearanceOpensWithPreviewAndSaveControls() {
        RoleStore.ensureInitialRole(ctx)
        val role = RoleStore.getHomeRoles(ctx).first()
        val intent = android.content.Intent(ctx, RolePackEditorActivity::class.java)
            .putExtra("role_id", role.templateId)
            .putExtra("source_instance_id", role.instanceId)
            .putExtra("initial_appearance", true)
        ActivityScenario.launch<RolePackEditorActivity>(intent).use { scenario ->
            awaitUi(scenario) { activity ->
                val image=byName(activity,"形象预览") as? ImageView
                image?.drawable!=null && byName(activity,"保存形象")!=null
            }
            for((name,file) in listOf("外观" to "coat","五官" to "face","表情" to "eyes","装扮" to "wear","比例" to "size","道具" to "food")){
                scenario.onActivity { assertTrue(name,requireNotNull(byName(it,name)).performClick()) }
                android.os.SystemClock.sleep(520)
                capture(file)
                if(file=="coat")scenario.onActivity{host->
                    assertFalse(byName(host,"撤销")!!.isEnabled)
                    assertFalse(byName(host,"重做")!!.isEnabled)
                    val height=byName(host,"形象预览")!!.height
                    assertTrue(height<host.resources.displayMetrics.heightPixels*.36f)
                }
                if(file=="food")scenario.onActivity{host->
                    val name=FoodArt.label(host,rigDoc(),"milk")
                    fun checked()=(requireNotNull(byName(host,"启用"+name)) as android.widget.CheckBox).isChecked
                    val initial=checked()
                    val undo=byName(host,"撤销")!!.isEnabled
                    requireNotNull(byName(host,"预览"+name)).performClick()
                    assertEquals(initial,checked())
                    assertEquals(undo,byName(host,"撤销")!!.isEnabled)
                    assertTrue(byName(host,"预览"+name)!!.isSelected)
                    requireNotNull(byName(host,"启用"+name)).performClick()
                    assertNotEquals(initial,checked())
                    byName(host,"撤销")!!.performClick()
                    assertEquals(initial,checked())
                }
                if(file=="eyes"){
                    scenario.onActivity {host->
                        fun click(label:String){assertTrue(label,requireNotNull(byName(host,label)).performClick())}
                        click("微笑")
                        assertTrue(byName(host,"微笑")!!.isSelected)
                        click("撤销")
                        assertFalse(byName(host,"微笑")!!.isSelected)
                        click("重做")
                        assertTrue(byName(host,"微笑")!!.isSelected)
                    }
                    android.os.SystemClock.sleep(600)
                    capture("smile")
                    scenario.onActivity {host->requireNotNull(byName(host,"撤销")).performClick()}
                }
            }
            scenario.onActivity {requireNotNull(byName(it,"选择动作")).performClick()}
            android.os.SystemClock.sleep(650)
            capture("motion")
        }
    }
    private fun byName(host:android.app.Activity,name:String):android.view.View? {
        fun visit(v:android.view.View):android.view.View?{
            if(v.contentDescription?.toString()==name)return v
            if(v is android.view.ViewGroup)for(i in 0 until v.childCount)visit(v.getChildAt(i))?.let{return it}
            return null
        }
        return visit(host.window.decorView)
    }
    private fun capture(name:String) {
        if(InstrumentationRegistry.getArguments().getString("studioPictures")!="true")return
        val image=InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()?:return
        val values=android.content.ContentValues().apply {
            put("relative_path","Pictures/CakePetChecks")
            put("_display_name","$name.png")
            put("mime_type","image/png")
        }
        val uri=ctx.contentResolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI,values)?:return
        ctx.contentResolver.openOutputStream(uri)?.use {image.compress(Bitmap.CompressFormat.PNG,100,it)}
        image.recycle()
    }

    @Test fun previewLeavesFrameSelectionIntact(){
        RoleStore.ensureInitialRole(ctx)
        val role=RoleStore.getHomeRoles(ctx).first()
        val intent=android.content.Intent(ctx,RolePackEditorActivity::class.java)
            .putExtra("role_id",role.templateId).putExtra("initial_appearance",true)
        ActivityScenario.launch<RolePackEditorActivity>(intent).use{scenario->
            awaitUi(scenario){byName(it,"表情")!=null}
            scenario.onActivity{host->
                byName(host,"表情")!!.performClick()
                byName(host,"编辑范围")!!.performClick()
            }
            val ui=InstrumentationRegistry.getInstrumentation().uiAutomation
            val end=android.os.SystemClock.uptimeMillis()+5000
            while(android.os.SystemClock.uptimeMillis()<end){
                val item=ui.rootInActiveWindow?.findAccessibilityNodeInfosByText("指定帧")?.firstOrNull()
                if(item!=null && item.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK))break
                android.os.SystemClock.sleep(80)
            }
            awaitUi(scenario){byName(it,"第 2 帧")!=null}
            scenario.onActivity{host->
                fun click(name:String){requireNotNull(byName(host,name)){name}.performClick()}
                click("第 2 帧");click("播放")
            }
            android.os.SystemClock.sleep(420)
            scenario.onActivity{host->
                byName(host,"暂停")!!.performClick()
                byName(host,"下一帧")!!.performClick()
                assertTrue(byName(host,"第 2 帧")!!.isSelected)
                assertTrue((byName(host,"编辑范围") as android.widget.TextView).text.contains("第 2 帧"))
                byName(host,"微笑")!!.performClick()
                assertTrue(byName(host,"第 2 帧")!!.isSelected)
            }
            android.os.SystemClock.sleep(500)
            capture("film")
        }
    }

    @Test fun sharedFrameEditsPreserveEyeCuesAndWardrobe(){
        val original=rigDoc().frames("静坐")
        val frame=original.getJSONObject(1)
        val local=JSONObject().put("wear",JSONObject().put("bow",JSONObject().put("hidden",true)))
        val cues=org.json.JSONArray().put(JSONObject().put("at",45).put("eyes",JSONObject().put("left","smile")))
        frame.put("eyeCues",cues).put("look",local).put("anchorX",42)
        val before=original.toString()
        val moved=remapFrames(original,listOf(1,2,0))
        val delay=org.json.JSONArray().put(100).put(400)
        for(i in listOf(0,2))applyFrameProperties(moved.getJSONObject(i),delay,mapOf("dx" to 4),null)
        val edited=moved.getJSONObject(0)
        assertEquals(local.toString(),edited.getJSONObject("look").toString())
        assertEquals(cues.toString(),edited.getJSONArray("eyeCues").toString())
        assertEquals(42,edited.getInt("anchorX"))
        assertEquals(4,edited.getInt("dx"))
        assertEquals("top",edited.getString("verticalAlign"))
        assertEquals(original.getJSONObject(2).toString(),moved.getJSONObject(1).toString())
        assertEquals(before,original.toString())
        val bitmapFrame=JSONObject().put("res","a.png").put("transform","flipX")
        applyFrameProperties(bitmapFrame,150,mapOf("dy" to -12),null)
        assertEquals("flipX",bitmapFrame.getString("transform"))
        assertEquals(-12,bitmapFrame.getInt("dy"))
    }

    @Test fun reorderMovesTheConditionWithItsAction() {
        val doc=rigDoc()
        val actions=doc.getJSONObject("functions").getJSONObject("f023").getJSONArray("actions")
        val before=actions.toString()
        val guarded=actions.getJSONObject(1)
        assertTrue(guarded.has("conditions"))
        StudioOrder.move(actions,1,3)
        assertSame(guarded,actions.getJSONObject(3))
        StudioOrder.move(actions,3,1)
        assertEquals(before,actions.toString())
        val sel=LookSelection().apply {scope=3;extra.add(2)}
        sel.setEye(doc,"type","heart")
        val frames=doc.frames("静坐")
        for(i in listOf(0,2))assertEquals("heart",frames.getJSONObject(i).getJSONObject("eyes").getString("right"))
        assertFalse(frames.getJSONObject(1).has("eyes"))
    }

    @Test fun visualPoseTrialsArePrivateAndFrameCardsSeek() {
        RoleStore.ensureInitialRole(ctx)
        val role=RoleStore.getHomeRoles(ctx).first()
        val folder=RolePackEditing.dir(ctx,role.templateId)
        val file=java.io.File(folder,"skeletal/baisu.cp3d.json")
        val source=file.readText()
        val intent=android.content.Intent(ctx,RolePackEditorActivity::class.java)
            .putExtra("role_id",role.templateId).putExtra("initial_mode_id","静坐")
        ActivityScenario.launch<RolePackEditorActivity>(intent).use {scenario->
            awaitUi(scenario){byName(it,"第 2 帧")!=null}
            lateinit var art:StudioArt
            scenario.onActivity {host->
                art=StudioArt(host,role.templateId,folder)
                requireNotNull(byName(host,"第 2 帧")).performClick()
            }
            android.os.SystemClock.sleep(600)
            capture("frames")
            scenario.onActivity {host->
                val progress=byName(host,"定位动画帧") as android.widget.SeekBar
                assertEquals(1,progress.progress)
                for(name in listOf("显示骨架","显示定位辅助线","镜像")){
                    assertFalse(name,requireNotNull(byName(host,name)).isSelected)
                    repeat(2){requireNotNull(byName(host,name)).performClick()}
                    assertFalse(name,requireNotNull(byName(host,name)).isSelected)
                    assertEquals(1,progress.progress)
                    assertTrue(progress.isAttachedToWindow)
                }
            }
            scenario.onActivity {host->
                val list=host.findViewById<RecyclerView>(android.R.id.list)
                val manager=list.layoutManager as androidx.recyclerview.widget.LinearLayoutManager
                assertEquals(RecyclerView.VERTICAL,manager.orientation)
                assertEquals(6,list.adapter!!.itemCount)
                val box=byName(host,"选择第 1 帧") as android.widget.CheckBox
                box.performClick()
                assertTrue(box.isChecked)
                checkNotNull(byName(host,"第 2 帧")).performClick()
                assertTrue((byName(host,"选择第 2 帧") as android.widget.CheckBox).isChecked)
                assertEquals(1,(byName(host,"定位动画帧") as android.widget.SeekBar).progress)
            }
            android.os.SystemClock.sleep(250)
            capture("batch")
            val model=JSONObject(source)
            val doc=rigDoc()
            val points=mutableMapOf<Int,FloatArray>()
            val preview=art.engine(doc,"静坐",384,model)
            val image=preview.inspect("@cakepet-rig/0/静坐",points)
            assertTrue(visible(image))
            assertTrue(points.containsKey(-2)&&points.containsKey(-1)&&points.containsKey(5))
            val crop=requireNotNull(art.picture(doc,"静坐",eyes=true))
            assertTrue(crop.width>crop.height)
            assertTrue(crop.width<256)
            fun expression(name:String):Bitmap {
                val branch=doc.deep()
                val m=branch.getJSONObject("modes").getJSONObject("静坐")
                m.put("eyes",JSONObject().put("left",name).put("right",name))
                m.getJSONArray("keyframes").getJSONObject(0).remove("eyes")
                return requireNotNull(art.picture(branch,"静坐",eyes=true))
            }
            assertFalse("A paused smile must differ from an open eye at time zero",expression("normal").sameAs(expression("smile")))
            val vector=StudioArt.local(floatArrayOf(0f,2f,-2f,0f,0f,0f),-8f,6f)
            assertEquals(3f to 4f,vector)
            scenario.onActivity { host->
                val board=StudioPose(art,doc,"静坐",0,model,"idle")
                board.select(5);board.turn(22)
                assertEquals(22,board.values.getJSONArray("头").getInt(2))
                assertNotEquals(22,model.getJSONObject("poses").getJSONObject("idle").getJSONObject("joints").getJSONArray("头").getInt(2))
                board.reset()
                val fields=listOf("dx","dy","anchorX","anchorY").associateWith { android.widget.EditText(host) }
                val position=StudioPosition(art,doc,"静坐",0,fields)
                android.widget.FrameLayout(host).addView(position)
                position.layout(0,0,400,400)
                fun touch(action:Int,x:Float,y:Float){
                    val event=android.view.MotionEvent.obtain(0L,0L,action,x,y,0)
                    position.onTouchEvent(event);event.recycle()
                }
                touch(0,200f,200f);touch(1,240f,160f)
                assertEquals("16",fields.getValue("dx").text.toString())
                assertEquals("-16",fields.getValue("dy").text.toString())
                position.anchor=true
                touch(0,240f,160f);touch(1,240f,160f)
                assertEquals("500",fields.getValue("anchorX").text.toString())
                assertEquals("500",fields.getValue("anchorY").text.toString())
            }
        }
        assertEquals(source,file.readText())
    }

    @Test fun functionSearchShowsEatingActions() {
        RoleStore.ensureInitialRole(ctx)
        val role=RoleStore.getHomeRoles(ctx).first()
        val intent=android.content.Intent(ctx,RolePackEditorActivity::class.java)
            .putExtra("role_id",role.templateId).putExtra("initial_functions_page",true)
        ActivityScenario.launch<RolePackEditorActivity>(intent).use {scenario->
            awaitUi(scenario){byName(it,"搜索功能")!=null}
            scenario.onActivity {host->(byName(host,"搜索功能") as android.widget.EditText).setText("吃到食物")}
            awaitUi(scenario){byName(it,"预览投食")?.isShown==true}
            android.os.SystemClock.sleep(500)
            capture("functions")
            scenario.onActivity {host->(byName(host,"预览投食")!!.parent as android.view.View).performClick()}
            android.os.SystemClock.sleep(1100)
            capture("action")
        }
    }


    @Test fun stockNamesAndPropsAreIndependentOfAssetKeys() {
        val keys = listOf("白酥","芝麻酥","雪花酥","糯米团","元咪","狼咪","咖啡喵")
        assertEquals("白酥 芝麻酥 雪花酥 糯米团 元咪 游戏糕手 墨镜猫咪", keys.joinToString(" ") { CatProfiles.display(ctx,it) })
        assertEquals("酥酥酥糯咪咪咪", keys.joinToString("") { CatProfiles.shortName(ctx,it) })
        assertEquals("小鱼干 支鱼 治鱼 云鱼 快乐茶 猫爪掌机 游鱼", CatProfiles.propLabels(ctx,keys.map { if(it=="元咪") "milk" else it }).joinToString(" "))
    }

    @Test fun independentGoldEyesFollowTheSelectedExpression() {
        val doc=rigDoc()
        RigPresets.apply(ctx,doc,"黑酥")
        val form=doc.getJSONObject("appearance")
        assertEquals("黑酥",form.getString("still"))
        assertEquals("F6BD43",form.getString("irisColor"))
        assertEquals("F6BD43",form.getString("eyeLineColor"))
        for(type in listOf("normal","smile","squeeze","cross","spiral")){
            val mode=doc.getJSONObject("modes").getJSONObject("静坐")
            val key=mode.getJSONArray("keyframes").getJSONObject(0)
            key.put("eyes",JSONObject().put("left",type).put("right",type))
            val res=RigModes.frames("静坐",mode)!!.getJSONObject(0).getString("res")
            fun render(color:String):Bitmap {
                form.put("eyeLineColor",color)
                return requireNotNull(RigPack(ctx,"baishu-rig",RoleSource.ASSETS,doc).render(res,now=1000L))
            }
            val gold=render("F6BD43")
            val pixels=IntArray(gold.width*gold.height)
            gold.getPixels(pixels,0,gold.width,0,0,gold.width,gold.height)
            assertTrue(type,pixels.count { c->
                (c ushr 24)>230 && ((c ushr 16) and 255)>210 &&
                    ((c ushr 8) and 255) in 146..216 && (c and 255)<110
            }>=8)
            assertFalse(type,gold.sameAs(render("00FF00")))
        }
        RigPresets.apply(ctx,doc,"白酥")
        assertEquals("040507",form.getString("eyeLineColor"))
    }

    @Test fun presetsRenderDistinctBodiesAndFood() {
        val bodies = mutableListOf<Bitmap>()
        val presets = RigPresets.palettes(ctx)
        assertEquals(setOf("白酥", "黑酥", "芝麻酥", "元咪", "糯米团", "雪花酥", "狼咪", "咖啡喵", "萤绒绒", "月咪", "腾咪", "薄荷猫", "谐乐小喵", "不死途", "焦糖糕", "冰糕"),
            presets.keys().asSequence().toSet())
        presets.keys().forEach { name ->
            val base = "baishu-rig"
            val root = ctx.assets.open("$base/modes.jsonc").bufferedReader().use { JSONObject(it.readText()) }
            RigPresets.apply(ctx, root, name)
            val pack = RigPack(ctx, base, RoleSource.ASSETS, root)
            for (mode in listOf("静坐", "食物", "摸摸头", "探头", "扒鱼", "翻滚", "投食", "风滚草", "外出", "生气")) {
                val data = root.getJSONObject("modes").getJSONObject(mode)
                val res = RigModes.frames(mode, data)!!.getJSONObject(0).getString("res")
                assertTrue("$name/$mode", pack.ready(res))
                val bitmap = pack.render(res, now = 1000L)
                assertTrue("$name/$mode", visible(bitmap))
                if (mode == "静坐") {
                    assertFalse("duplicate body $name", bodies.any { it.sameAs(bitmap) })
                    bodies.add(requireNotNull(bitmap))
                    // Rebuild the same look on the white starter, keeping its identity and portrait.
                    val starter=rigDoc()
                    RigPresets.apply(ctx,starter,"白酥")
                    val look=starter.getJSONObject("appearance")
                    val palette=presets.getJSONObject(name)
                    palette.keys().forEach { k->if(k!="still")look.put(k,palette.get(k)) }
                    val rebuilt=RigPack(ctx,base,RoleSource.ASSETS,starter).render(res,now=1000L)
                    assertTrue("starter mismatch: $name",requireNotNull(bitmap).sameAs(requireNotNull(rebuilt)))
                }
            }
        }
    }

    private fun rigDoc()=ctx.assets.open("baishu-rig/modes.jsonc").bufferedReader().use { JSONObject(it.readText()) }

    @Test fun resettingOneEyePreservesSharedParametersOnTheOther() {
        val doc=rigDoc()
        val eyes=JSONObject().put("left","smile").put("width",112)
        doc.getJSONObject("appearance").put("eyes",eyes)
        val sel=LookSelection().apply {right=false}
        sel.clearEye(doc,"width")
        sel.clearEye(doc,"type")
        assertFalse(eyes.has("left"))
        assertEquals("smile",eyes.getString("right"))
        assertEquals(112,eyes.getJSONObject("rightValues").getInt("width"))
        assertFalse(eyes.has("width"))
    }

    @Test fun previousStockDetectionPreservesCustomActions() {
        val stock=rigDoc()
        val previous=ctx.assets.open("PreviousRig.json").bufferedReader().use {JSONObject(it.readText())}
        val doc=rigDoc()
        doc.remove("interactionEdition")
        val legacyFunctions=doc.getJSONObject("functions")
        legacyFunctions.getJSONObject("f_role_encounter").remove("pairGreeting")
        doc.getJSONObject("modes").remove("生气")
        for(f in listOf("modes","functions")) {
            val delta=previous.getJSONObject(f)
            delta.keys().forEach {doc.getJSONObject(f).put(it,JSONObject(delta.getJSONObject(it).toString()))}
        }
        RolePackNormalizer.normalizePlaybackFields(doc)
        normalizeThinkingPack(doc)
        assertTrue(PresetUpgrade.match(doc,stock,previous,"外出/白酥.png"))
        doc.getJSONObject("functions").getJSONObject("f023").put("enabled",false)
        assertFalse(PresetUpgrade.match(doc,stock,previous,"外出/白酥.png"))
    }

    @Test fun onlyRigTemplateShipsAndOldPackIdResolvesToRig() {
        assertFalse(ctx.assets.list("").orEmpty().contains("白酥"))
        assertEquals("baishu-rig",RoleRegistry.DEFAULT.rootPath)
        assertEquals("baishu-rig",buildSpritePack(ctx,3).base)
        val doc=rigDoc()
        assertFalse(doc.getJSONObject("functions").keys().asSequence().any { it.startsWith("f_mouse_") })
        assertFalse(doc.getJSONArray("functionOrder").toString().contains("f_mouse_"))
        assertFalse(EngineRegistry.Catalog.eventDefinitions.keys.any { it.startsWith("mouse.") })
    }

    @Test fun sharedWindAndHitTestWorkWithoutClassicAssets() {
        val clip=requireNotNull(manager().createClip("风滚草"))
        assertEquals(6,clip.debugFrameCount)
        repeat(clip.debugFrameCount) {
            assertTrue(visible(clip.currentBitmap()))
            clip.advance(clip.debugFrameDurationMs,false)
        }
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            AccessibilityHitTestView(ctx).initialize(640,480)
        }
    }

    @Test fun retireAndroidTrialWithoutTouchingCustomBindings() {
        val doc=rigDoc().put("interactionEdition",1)
        val functions=doc.getJSONObject("functions")
        val order=doc.getJSONArray("functionOrder")
        val stock=JSONObject("""{"name":"滚轮下滑","groups":["玩家交互"],
            "conditions":{"all":[{"event":"mouse.wheelDown"},{"compound":"c_ready"}]},
            "actions":[{"type":"animation.set","modes":["摸头低落"],"interrupt":true}]}""")
        functions.put("f_mouse_wheelDown",stock)
        val custom=JSONObject(stock.toString()).put("name","我的动作")
        functions.put("f_mouse_wheelUp",custom)
        order.put("f_mouse_wheelDown").put("f_mouse_wheelUp")
        functions.getJSONObject("f_role_encounter").remove("pairGreeting")
        assertTrue(PresetUpgrade.upgrade(ctx,ctx.cacheDir,doc))
        assertTrue(functions.getJSONObject("f_role_encounter").getBoolean("pairGreeting"))
        assertFalse(functions.has("f_mouse_wheelDown"))
        assertFalse(order.toString().contains("f_mouse_wheelDown"))
        assertSame(custom,functions.getJSONObject("f_mouse_wheelUp"))
        assertFalse(PresetUpgrade.upgrade(ctx,ctx.cacheDir,doc))
        assertFalse(functions.has("f_mouse_leftDown"))
    }

    @Test fun lookLayersStayOnSelectedOccurrences() {
        val doc=rigDoc()
        val modes=doc.getJSONObject("modes")
        val sel=LookSelection()
        sel.scope=2
        sel.selected.addAll(listOf("静坐","走路"))
        sel.patches(doc).forEach { it.put("eyeSpacing",1.15) }
        assertFalse(doc.getJSONObject("appearance").has("eyeSpacing"))
        assertFalse(modes.getJSONObject("提起").has("look"))
        val idle=modes.getJSONObject("静坐")
        assertEquals(1.15,idle.getJSONObject("look").getDouble("eyeSpacing"),.001)
        sel.scope=3
        sel.right=false
        sel.setEye(doc,"type","heart")
        sel.setEye(doc,"width",108)
        sel.cue=55
        sel.setEye(doc,"type","star")
        val frames=idle.getJSONArray("keyframes")
        val first=frames.getJSONObject(0)
        val eyes=first.getJSONObject("eyes")
        assertTrue(eyes.getBoolean("independent"))
        assertFalse(eyes.has("right"))
        assertEquals(108,eyes.getJSONObject("leftValues").getInt("width"))
        assertEquals(55,first.getJSONArray("eyeCues").getJSONObject(0).getInt("at"))
        assertFalse(frames.getJSONObject(1).has("eyes"))
        val pack=RigPack(ctx,"baishu-rig",RoleSource.ASSETS,doc)
        val res="@cakepet-rig/0/静坐"
        val before=requireNotNull(pack.render(res,age=200,delay=1000))
        val after=requireNotNull(pack.render(res,age=900,delay=1000))
        assertFalse(before.sameAs(after))
    }

    @Test fun foodArtUsesIndependentSessionsAndFunctionChain() {
        val doc=rigDoc()
        doc.getJSONObject("appearance").put("foodChoices",org.json.JSONArray(listOf("白酥","milk","milk")))
        val options=FoodArt.options(doc,FoodLifecycle.spawnCandidates(doc)).map { it.first }
        assertTrue(options.containsAll(listOf("f022@白酥","f022@milk")))
        assertEquals(1,options.count {it=="f022@milk"})
        val weights=PetConfigData(feedingFoodWeights=mapOf("demo/f022" to 0,"demo/f022@milk" to 7))
        assertEquals(0,FoodLifecycle.weight(weights,"demo","f022@白酥"))
        assertEquals(7,FoodLifecycle.weight(weights,"demo","f022@milk"))
        val pack=RigPack(ctx,"baishu-rig",RoleSource.ASSETS,doc)
        val other=RigPack(ctx,"baishu-rig",RoleSource.ASSETS,rigDoc())
        val meal=MealLook("milk",other)
        val res="@cakepet-rig/0/食物"
        val first=requireNotNull(pack.render(res))
        val drink=requireNotNull(pack.withMeal(meal).render(res))
        assertFalse(first.sameAs(drink))
        assertTrue(first.sameAs(pack.render(res)))
        assertSame(pack.withMeal(meal),pack.withMeal(meal))
        val modes=doc.getJSONObject("modes")
        for(key in listOf("投食","投食-探头"))assertTrue(modes.getJSONObject(key).isNull("nextMode"))
        val actions=doc.getJSONObject("functions").getJSONObject("f023").getJSONArray("actions")
        assertEquals(listOf("投食","高兴","投食-探头","高兴-探头"),
            EngineRegistry.objects(actions).mapNotNull {it.optJSONArray("modes")?.optString(0)})
    }

    @Test fun foodCardsLoadDistinctThumbnailsWhenExpanded() {
        val doc=rigDoc()
        doc.getJSONObject("appearance").put("foodChoices",org.json.JSONArray(listOf("白酥","milk")))
        val pack=RoleDescriptor("baishu-rig","白酥","baishu-rig",0)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var list:LinearLayout
            val images=mutableListOf<ImageView>()
            val original=mutableListOf<android.graphics.drawable.Drawable>()
            scenario.onActivity { host->
                list=LinearLayout(host).apply { orientation=LinearLayout.VERTICAL; visibility=android.view.View.GONE }
                host.addContentView(list,android.view.ViewGroup.LayoutParams(-1,-2))
                FoodFunctionCards.render(host,list,doc,pack,PetConfigData(),{},{_,_->},{},{_,_->})
                val rows=list.getChildAt(1) as LinearLayout
                repeat(2) { n->
                    val item=(rows.getChildAt(n) as LinearLayout).getChildAt(0) as ImageView
                    images.add(item)
                    original.add(item.drawable)
                }
            }
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            scenario.onActivity {
                images.forEachIndexed { n,image->assertSame(original[n],image.drawable) }
                list.visibility=android.view.View.VISIBLE
            }
            awaitUi(scenario){ images.indices.all { images[it].drawable!==original[it] } }
            scenario.onActivity {
                val art=images.map { (it.drawable as android.graphics.drawable.BitmapDrawable).bitmap }
                assertTrue(art.all { visible(it) })
                assertFalse(art[0].sameAs(art[1]))
            }
        }
    }

    @Test fun disabledRigStopsPreviewAndRetainsAuthoredKeys() {
        val doc=rigDoc()
        doc.getJSONObject("appearance").put("skeletonEnabled",false)
        val pack=RigPack(ctx,"baishu-rig",RoleSource.ASSETS,doc)
        assertFalse(pack.ready("@cakepet-rig/0/静坐"))
        assertTrue(doc.getJSONObject("modes").has("静坐"))
    }

    @Test fun animationManagerLoadsBundledSkeleton() {
        for (base in listOf("baishu-rig")) {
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

    private fun manager(base: String = "baishu-rig"): ImageModeManager {
        val source = if(base=="白酥") InstrumentationRegistry.getInstrumentation().context else ctx
        return ImageModeManager(source,loadPackMeta(source,base,RoleSource.ASSETS))
    }

    @Test fun idleHoldsOneBitmapAndKeepsTheBlink() {
        val m = manager()
        val clip = requireNotNull(m.createClip("静坐"))
        RigFrames.clear()
        val before = m.rigRenderCount
        val first = requireNotNull(clip.currentBitmap())
        repeat(60) {
            assertFalse(clip.advance(33).visualChanged)
            assertSame(first, clip.currentBitmap())
        }
        assertEquals(1L, m.rigRenderCount - before)
        assertTrue(clip.previewWait() > 33L)
        fun nextPose(): Bitmap {
            assertTrue(clip.advance(clip.debugFrameDurationMs - clip.debugFrameElapsedMs, false).visualChanged)
            assertTrue(clip.debugFrameDurationMs in 120L..160L)
            clip.advance(clip.debugFrameDurationMs - 1L, false)
            return requireNotNull(clip.currentBitmap())
        }
        val half = nextPose()
        val shut = nextPose()
        assertFalse(first.sameAs(half))
        assertFalse(half.sameAs(shut))
        assertTrue(half.sameAs(nextPose()))
        assertTrue(first.sameAs(nextPose()))
    }

    @Test fun replaySharesWalkAndRollWithoutSharingTheCursor() {
        val m = manager()
        val other = manager()
        RigFrames.clear()
        for (name in listOf("走路", "翻滚")) {
            fun cycle(owner: ImageModeManager): List<Bitmap> {
                val clip = requireNotNull(owner.createClip(name))
                val images = mutableListOf<Bitmap>()
                repeat(clip.debugFrameCount) { i ->
                    assertEquals(i, clip.currentFrameIndex)
                    images.add(requireNotNull(clip.currentBitmap()))
                    clip.advance(clip.debugFrameDurationMs/2 + 1, false)
                    if (name == "走路") images.add(requireNotNull(clip.currentBitmap()))
                    clip.advance(clip.debugFrameDurationMs - clip.debugFrameElapsedMs, false)
                }
                return images
            }
            val first = cycle(m)
            val warm = m.rigRenderCount
            assertEquals(6, first.size)
            first.zip(cycle(other)).forEach { (a,b) -> assertSame(a,b) }
            assertEquals(warm, m.rigRenderCount)
            assertNotSame(first.first(), other.createClip(name)!!.currentBitmap(overlay = true))
        }
        assertTrue(RigFrames.bytes() in 1..(16 shl 20))
        RigFrames.clear()
        assertEquals(0, RigFrames.bytes())
    }

    @Test fun foodHoldsCarryStaysLiveAndPngStaysIndependent() {
        val m = manager()
        val food = requireNotNull(m.createClip("食物"))
        val still = requireNotNull(food.currentBitmap())
        repeat(5) {
            assertFalse(food.advance(1000).visualChanged)
            assertSame(still, food.currentBitmap())
        }
        val carry = requireNotNull(m.createClip("轻晃提起"))
        val a = requireNotNull(carry.currentBitmap())
        assertTrue(carry.advance(55).visualChanged)
        assertNotSame(a, requireNotNull(carry.currentBitmap(x = 65.0)))
        val png = manager("白酥")
        val clip = requireNotNull(png.createClip("静坐"))
        assertFalse(clip.skeletal)
        val first = requireNotNull(clip.currentBitmap())
        assertFalse(clip.advance(33).visualChanged)
        assertSame(first, clip.currentBitmap())
        assertEquals(0L, png.rigRenderCount)
    }

    @Test fun cancelledRenderCannotOverwriteNewPlayback() {
        val done = java.util.concurrent.CountDownLatch(1)
        val stale = java.util.concurrent.atomic.AtomicBoolean()
        val correct = java.util.concurrent.atomic.AtomicBoolean()
        val clip = requireNotNull(manager().createClip("静坐"))
        val main = android.os.Looper.getMainLooper()
        RigFrames.clear()
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val queue = RigPlayback()
            clip.requestBitmap(queue) { stale.set(true) }
            queue.cancel()
            clip.requestBitmap(queue) {
                correct.set(android.os.Looper.myLooper() === main && visible(it))
                done.countDown()
            }
        }
        assertTrue(done.await(15, java.util.concurrent.TimeUnit.SECONDS))
        assertFalse(stale.get())
        assertTrue(correct.get())
    }

    @Test fun bothIdlePlayersHoldAndEditsInvalidateCachedPoses() {
        for (base in listOf("白酥", "baishu-rig")) {
            val assets = manager(base)
            val player = PetAnimationController(assets)
            player.setMode("静坐")
            val initial = requireNotNull(player.currentBitmap())
            repeat(40) {
                for (dt in listOf(16L, 17L, 19L)) assertFalse(player.nextFrame(dt).changed)
            }
            assertSame(initial, player.currentBitmap())
            assertTrue(player.previewWait() > 100L)
            if (player.skeletal) {
                player.setPack(assets.currentPack, refresh = true)
                assertNotSame(initial, requireNotNull(player.currentBitmap()))
            } else assertEquals(0L, assets.rigRenderCount)
        }
    }

    @Test fun sameModeRestartUsesLatestCallback() {
        val player = PetAnimationController(manager())
        val done = java.util.concurrent.CountDownLatch(1)
        val results = mutableListOf<String>()
        RigFrames.clear()
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            player.setMode("静坐")
            player.requestBitmap { results.add("old") }
            player.setMode("静坐")
            player.requestBitmap {
                if (it != null) results.add("new")
                done.countDown()
            }
        }
        assertTrue(done.await(15, java.util.concurrent.TimeUnit.SECONDS))
        assertEquals(listOf("new"), results)
    }

    private fun <T : android.app.Activity> awaitUi(scenario: ActivityScenario<T>, check: (T) -> Boolean) {
        val deadline = android.os.SystemClock.uptimeMillis() + 15000L
        do {
            var ready = false
            scenario.onActivity { ready = check(it) }
            if (ready) return
            android.os.SystemClock.sleep(50)
        } while (android.os.SystemClock.uptimeMillis() < deadline)
        fail("Page did not become ready")
    }

    @Test fun homeReusesPlayerOnReturnAndSkipsBlankPreview() {
        val old = PersonalizationPrefs.previewSource(ctx)
        PersonalizationPrefs.setPreviewSource(ctx, PersonalizationPrefs.STATIC_POOL)
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                fun card(activity: MainActivity) =
                    activity.findViewById<RecyclerView>(R.id.role_list)
                        .findViewHolderForAdapterPosition(0) as? MainActivity.HomeAdapter.VH
                awaitUi(scenario) { card(it)?.thumb?.drawable != null }
                var first: PreviewPlayer? = null
                scenario.onActivity { first = requireNotNull(card(it)?.preview?.player) }
                scenario.moveToState(Lifecycle.State.CREATED)
                scenario.moveToState(Lifecycle.State.RESUMED)
                awaitUi(scenario) { card(it)?.thumb?.drawable != null }
                scenario.onActivity { assertSame(first, card(it)?.preview?.player) }
                scenario.moveToState(Lifecycle.State.CREATED)
                PersonalizationPrefs.setPreviewSource(ctx, PersonalizationPrefs.BLANK)
                scenario.moveToState(Lifecycle.State.RESUMED)
                awaitUi(scenario) { card(it)?.thumb?.contentDescription == "角色预览 · 空白" }
                scenario.onActivity {
                    assertNull(card(it)?.preview?.player)
                    assertNull(card(it)?.thumb?.drawable)
                }
            }
        } finally { PersonalizationPrefs.setPreviewSource(ctx, old) }
    }

    @Test fun editorReopensWithReadyMenusAndPreview() {
        RoleStore.ensureInitialRole(ctx)
        val role = RoleStore.getHomeRoles(ctx).first()
        val intent = android.content.Intent(ctx, RolePackEditorActivity::class.java)
            .putExtra("role_id", role.templateId)
        repeat(2) {
            ActivityScenario.launch<RolePackEditorActivity>(intent).use { scenario ->
                awaitUi(scenario) { activity ->
                    val panel = activity.findViewById<LinearLayout>(R.id.editor_content)
                    val top = panel.getChildAt(0) as? LinearLayout
                    val image = top?.getChildAt(0) as? ImageView
                    panel.childCount >= 6 && image?.drawable != null
                }
            }
        }
    }

    @Test fun previewManagersAndDiagnosticsAreRevisionScoped() {
        kotlinx.coroutines.runBlocking {
            val id = "test-page-cache"
            val key = PageVersion(id, "baishu-rig", RoleSource.ASSETS)
            val manager = PageMaterials.manager(ctx, key, null)
            assertSame(manager, PageMaterials.manager(ctx, key, null))
            assertTrue(manager.isPlayableMode("静坐"))
            val first = PreviewSession(manager, ctx)
            val second = PreviewSession(manager, ctx)
            assertNotSame(first.mgr, second.mgr)
            assertNotSame(first.functionEngine, second.functionEngine)
            val broken = PageManifest(JSONObject("""{"modes":{"demo":{"frames":[{"res":"missing.png","delay":120}]}}}"""))
            val diagnosticKey = PageVersion(id, "test-dir", RoleSource.FILES)
            val issues = PageMaterials.issues(ctx, diagnosticKey, broken)
            assertTrue(issues.isNotEmpty())
            assertSame(issues, PageMaterials.issues(ctx, diagnosticKey, broken))
            RolePackEditing.invalidateImported(listOf(id))
            assertFalse(key.current())
            assertNotSame(manager, PageMaterials.manager(ctx, PageVersion(id, key.base, key.source), null))
            val fixed = PageManifest(JSONObject("""{"modes":{}}"""))
            assertTrue(PageMaterials.issues(ctx, PageVersion(id, "test-dir", RoleSource.FILES), fixed).isEmpty())
        }
    }
}
