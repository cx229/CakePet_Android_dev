package com.cx.cakepet

import android.widget.*
import org.json.JSONObject

internal fun StudioStyle.comicPanel(mode:JSONObject,save:(JSONObject,String)->Unit) {
    val effect=JSONObject(mode.obj("comic").toString())
    var travel=mode.optString("movement")
    sheet("动作表现与位移"){dialog,area,list->
        fun options(title:String,key:String,ids:String,titles:String){
            val codes=ids.split(" ")
            val labels=titles.split(" ")
            list.addView(label(title,14,true),-1,dp(40))
            val spinner=Spinner(ctx)
            spinner.adapter=ArrayAdapter(ctx,android.R.layout.simple_spinner_dropdown_item,labels)
            val current=when(key){
                "movement"->travel
                "position","side"->effect.optString(key)
                else->effect.optString(key)
            }
            spinner.setSelection(codes.indexOf(current).coerceAtLeast(0))
            list.addView(spinner,-1,dp(44))
            spinner.onItemSelectedListener=object:AdapterView.OnItemSelectedListener {
                override fun onNothingSelected(parent:AdapterView<*>?){}
                override fun onItemSelected(parent:AdapterView<*>?,v:android.view.View?,position:Int,id:Long){
                    val value=codes[position]
                    if(key=="movement")travel=value
                    else if(value=="")effect.remove(key)
                    else effect.put(key,value.toIntOrNull() ?: value)
                }
            }
        }
        options("位移方式","movement"," instant smooth","跟随动作 瞬时位移 平滑移动")
        if(RigModes.skeletal(mode)){
            options("姿势与情绪","gesture"," sulk angry tremble scream blank rage stomp cool doze startle yawn loaf prone coil boxNap deepCoil sideNap cover sprawl flop stretch wake sleepCycle",
                "沿用骨骼 赌气 生气 气得发抖 尖叫 无语 暴怒 跺脚 气消了 打瞌睡 点头惊醒 打哈欠 香箱睡 趴着睡 盘成一团 纸箱睡 深睡 侧睡 捂脸 摊平睡 瘫了 伸懒腰 醒来 睡眠循环")
            options("尾巴","tail"," curl tap lash shake","沿用骨骼 侧尾 拍尾 甩尾 抖动")
            options("尾巴方向","side","-1 1","左 右")
            options("气泡","bubble"," dots scribble text question alert heart empty","无 省略号 乱线 文字 疑问 惊叹 爱心 空白")
            options("边框","frame"," cloud burst none","圆形 云朵 爆炸 无")
            options("位置","position","0 -1 1","自动 左 右")
            val text=EditText(ctx).apply{hint="气泡文字（最多 12 个字）";setText(effect.optString("text"))}
            list.addView(text,-1,-2)
            for((key,name) in listOf("waves" to "波纹","anger" to "生气","sweat" to "汗滴","smoke" to "冒烟","zzz" to "睡眠符号","puff" to "呼吸","sigh" to "叹气")){
                list.addView(CheckBox(ctx).apply{
                    this.text=name;isChecked=effect.optBoolean(key)
                    setOnCheckedChangeListener{_,checked->effect.put(key,checked)}
                })
            }
            fun amount(k:String,name:String,from:Int,to:Int,initial:Int){
                val caption=label(name+" · "+effect.optInt(k,initial))
                list.addView(caption)
                list.addView(SeekBar(ctx).apply{
                    max=to-from;progress=effect.optInt(k,initial)-from
                    setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener{
                        override fun onStartTrackingTouch(v:SeekBar){}
                        override fun onStopTrackingTouch(v:SeekBar){}
                        override fun onProgressChanged(v:SeekBar,n:Int,user:Boolean){
                            caption.text=name+" · "+(n+from);effect.put(k,n+from)
                        }
                    })
                },-1,dp(44))
            }
            amount("dots","圆点数量",1,6,3)
            amount("delay","出现延迟（毫秒）",0,5000,0)
            area.addView(chip("恢复动作预设"){save(mode.obj("defaultComic"),"");dialog.dismiss()},-1,dp(40))
            area.addView(chip("应用并预览",true){
                if(text.text.isNotBlank())effect.put("text",text.text.toString().take(24))else effect.remove("text")
                save(effect,travel);dialog.dismiss()
            },-1,dp(44))
        }else area.addView(chip("应用位移方式",true){save(effect,travel);dialog.dismiss()},-1,dp(42))
    }
}
