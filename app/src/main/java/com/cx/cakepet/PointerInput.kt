package com.cx.cakepet

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Window

/** Observe events already delivered to CakePet. Never acquire pointer capture. */
internal object PointerInput : Application.ActivityLifecycleCallbacks {
    var allowed = true
        private set
    var x = Float.NaN
        private set
    var y = Float.NaN
        private set
    var paused = false
        private set
    var cue = ""
        private set
    var serial = 0L
        private set
    private var lastEvent = -1L
    private fun prefs(c:Context) = c.getSharedPreferences("pointer", Context.MODE_PRIVATE)
    fun enable(c:Context,on:Boolean) {
        allowed=on
        if(!on) x=Float.NaN
        prefs(c).edit().putBoolean("allowed",on).apply()
    }
    fun install(app:Application) {
        allowed=prefs(app).getBoolean("allowed",true)
        app.registerActivityLifecycleCallbacks(this)
    }
    fun observe(e:MotionEvent) {
        if(!allowed || !e.isFromSource(InputDevice.SOURCE_MOUSE))return
        when(e.actionMasked) {
            MotionEvent.ACTION_HOVER_MOVE, MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_MOVE,
            MotionEvent.ACTION_SCROLL, MotionEvent.ACTION_DOWN, MotionEvent.ACTION_BUTTON_PRESS -> Unit
            else -> return
        }
        x=e.rawX; y=e.rawY; paused=(e.metaState and KeyEvent.META_CTRL_ON)!=0
        if(paused)return
        val next=when(e.actionMasked) {
            MotionEvent.ACTION_SCROLL -> {
                val v=e.getAxisValue(MotionEvent.AXIS_VSCROLL)
                if(v==0f)return
                if(v>0)"mouse.wheelUp" else "mouse.wheelDown"
            }
            MotionEvent.ACTION_DOWN,MotionEvent.ACTION_BUTTON_PRESS -> when {
                e.buttonState and MotionEvent.BUTTON_SECONDARY != 0 -> "mouse.rightDown"
                e.buttonState and MotionEvent.BUTTON_PRIMARY != 0 -> "mouse.leftDown"
                else -> return
            }
            else -> return
        }
        if(e.eventTime==lastEvent || (next==cue && e.eventTime-lastEvent in 0L..85L))return
        lastEvent=e.eventTime;cue=next;serial++
    }
    override fun onActivityCreated(activity:Activity,state:Bundle?) {
        val previous=activity.window.callback ?: return
        activity.window.callback=object:Window.Callback by previous {
            override fun dispatchKeyEvent(event:KeyEvent):Boolean {
                if(event.keyCode==KeyEvent.KEYCODE_CTRL_LEFT || event.keyCode==KeyEvent.KEYCODE_CTRL_RIGHT)
                    paused=event.action==KeyEvent.ACTION_DOWN
                return previous.dispatchKeyEvent(event)
            }
            override fun dispatchGenericMotionEvent(event:MotionEvent):Boolean {
                observe(event)
                return previous.dispatchGenericMotionEvent(event)
            }
            override fun dispatchTouchEvent(event:MotionEvent):Boolean {
                observe(event)
                return previous.dispatchTouchEvent(event)
            }
        }
    }
    override fun onActivityStarted(a:Activity) {}
    override fun onActivityResumed(a:Activity) {}
    override fun onActivityPaused(a:Activity) {}
    override fun onActivityStopped(a:Activity) {}
    override fun onActivityDestroyed(a:Activity) {}
    override fun onActivitySaveInstanceState(a:Activity,out:Bundle) {}
}
