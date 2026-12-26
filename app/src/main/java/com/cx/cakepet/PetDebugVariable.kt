package com.cx.cakepet

import java.util.Locale

/** A display-only value captured from the actual condition registry. */
internal data class PetDebugVariable(val id: String, val name: String, val category: String, val value: String, val custom: Boolean) {
    companion object {
        private fun number(value: Number): String {
            val n=value.toDouble()
            if (!n.isFinite()) return "无"
            return if (n == n.toLong().toDouble()) n.toLong().toString()
                else String.format(Locale.ROOT,"%.3f",n).trimEnd('0').trimEnd('.')
        }
        fun format(id: String, value: Any?): String = when (value) {
            null, org.json.JSONObject.NULL -> "无"
            is Boolean -> EngineRegistry.Catalog.booleanValueLabel(id,value)
            is Number -> when(id) {
                "self.snapSide","self.climbSide","self.gravitySide" -> listOf("下边","左边","右边","上边").getOrElse(value.toInt()) { "无" }
                "self.timeMinute" -> "%02d:%02d".format(Locale.ROOT,value.toInt()/60,value.toInt()%60)
                "self.xRatio","self.yRatio","self.config.leapProbability","self.config.feedingFishAlpha" -> number(value.toDouble()*100)+"%"
                "self.scale" -> number(value)+" 倍"
                else -> number(value)+EngineRegistry.Catalog.variableUnit(id).let { if(it.isBlank()) "" else " $it" }
            }
            is String -> when {
                id=="self.facing" -> when(value) { "left" -> "朝左"; "right" -> "朝右"; else -> value }
                id=="self.orientation" -> when(value) { "portrait" -> "竖屏"; "landscape" -> "横屏"; else -> value }
                value.isEmpty() -> "空文本"
                else -> value
            }
            is Map<*,*> -> if (id=="self.timers") {
                if (value.isEmpty()) "无" else value.entries.joinToString("；") { (name, data) ->
                    val timer=data as? Map<*,*>
                    val state=when(timer?.get("state")) { "running"->"运行中"; "paused"->"已暂停"; "stopped"->"已停止"; "ended"->"已结束"; else->"未知" }
                    val remaining=(timer?.get("remaining") as? Number)?.let(::number) ?: "—"
                    "$name：$state / $remaining s"
                }
            } else (value["name"] as? String)?.takeIf { it.isNotBlank() }
                ?: when(value["source"]) { "role" -> "角色"; "food" -> "食物"; else -> "对象" }
            else -> "无"
        }
    }
}
