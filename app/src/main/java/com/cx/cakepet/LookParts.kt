package com.cx.cakepet

import org.json.JSONObject

/** Match CatTemplates.FeatureDefault. Inherited values stay implicit until a tile is chosen. */
internal object LookParts {
    val ears=listOf("lightEars","darkEars","jadeEars")
    val tails=listOf("cloudTail","jadeTail","glowTail","whiteTip","lilacTail","seafoamTail","jadeStreak","indigoTail")
    fun checked(form:JSONObject,k:String):Boolean {
        val face=form.optString("faceStyle")
        return form.optBoolean(k,when(k){
            "lightEars","stars"->face=="nuomi"
            "glowTail"->face=="firefly"
            "cheekGems"->face=="robin"
            "noseLines"->face=="caramel"
            "jadeCurl"->face=="xiao"
            "blush","mole","bell"->face=="yuan"
            "wolfLock"->face=="wolf"
            else->false
        })
    }
    fun value(form:JSONObject,key:String):String{
        val face=form.optString("faceStyle")
        val choices=when(key){"earTipChoice"->ears;"tailPatternChoice"->tails;else->emptyList()}
        if(choices.isNotEmpty())return choices.firstOrNull{checked(form,it)}?:"none"
        if(form.has(key))return form.optString(key)
        return when(key){
            "faceContour"->if(face=="coffee")"round" else "normal"
            "cheekFur"->when(face){"wolf","trailblazer","robin","ranger","mint"->face;else->"smooth"}
            "whiskers"->when(face){"wolf","coffee","caramel","xiao","wanderer"->face;else->"none"}
            "chinStyle"->when(face){"wolf"->"oval";"mint","firefly"->"arc";"caramel","march"->"wide";"ranger"->"point";"robin"->"wave";else->"none"}
            "earShape"->"cat"
            "innerEar"->when(face){"wolf","coffee","firefly","mint","robin","ranger","trailblazer","xiao","wanderer"->face;"caramel","march"->"pink";else->"plain"}
            "forehead"->when(face){"xiao"->"gem";"wanderer"->"zigzag";"ranger"->"brows";else->"none"}
            "chestStyle"->when(face){"firefly","mint","ranger","robin","caramel","march"->"oval";else->"none"}
            "pawStyle"->if(form.optString("pattern")=="tabby" && value(form,"stripeStyle")=="fine")"striped"
                else when(face){"firefly","mint","ranger","caramel","march","xiao","wanderer"->"tint";"wolf"->"sock";else->"none"}
            "pattern"->"plain"
            "stripeStyle"->if(face=="wolf")"fine" else "wide"
            "detailStyle"->if(face=="snow")"gray" else "auto"
            "tipStyle"->when(face){"xiao","wanderer"->"short";"march"->"angular";else->"pale"}
            "brushTail"->"false"
            "mouthStyle"->when(face){"mint"->"smile";"","yuan","wolf","snow","firefly"->"auto";else->"hidden"}
            "outingMouth"->when(face){"nuomi","yue","teng"->"angle";"wolf"->"triangle";"","snow","firefly","mint"->"smile";else->"auto"}
            else->""
        }
    }
    fun fields(key:String)=when(key){"earTipChoice"->ears;"tailPatternChoice"->tails;else->listOf(key)}
    fun apply(patch:JSONObject,key:String,value:String){
        when(key){
            "earTipChoice","tailPatternChoice"->fields(key).forEach{patch.put(it,it==value)}
            "brushTail"->patch.put(key,value=="true")
            else->patch.put(key,value)
        }
    }
}
