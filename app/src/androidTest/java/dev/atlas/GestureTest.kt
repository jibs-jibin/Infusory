package dev.atlas

import android.app.*
import android.content.Intent
import android.os.*
import android.view.*
import android.widget.LinearLayout

/** Run with adb shell am instrument -w dev.atlas.viewer.test/dev.atlas.GestureTest */
class GestureTest : Instrumentation() {
    override fun onCreate(args: Bundle?) { super.onCreate(args); start() }

    override fun onStart() {
        try {
            val activity = startActivitySync(Intent(targetContext, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
            waitForIdleSync()
            val board = activity.board
            fun step(delay: Long = 800, action: () -> Unit) {
                runOnMainSync { action() }
                Thread.sleep(delay)
            }
            for (file in listOf("Bulb","Fiagena","Lungs","Microscope","solarsystem")) {
                step(1250) { activity.add("$file.glb",file) }
            }
            val card = board.getChildAt(4) as Card
            val buttons = card.getChildAt(1) as LinearLayout
            val original = card.width
            val sibling = board.getChildAt(1) as Card
            val base = sibling.width
            fun gesture(pinch: Boolean, scale: Float) {
                val start = SystemClock.uptimeMillis()
                val cx = card.x+card.width*.5f
                val cy = card.y+card.width*.5f
                val props = Array(2) { MotionEvent.PointerProperties().apply { id=it; toolType=1 } }
                val coords = Array(2) { MotionEvent.PointerCoords().apply { pressure=1f; size=1f } }
                fun send(action: Int,n: Int,t: Float) {
                    val gap = original*.18f*(1+(scale-1)*t)
                    coords[0].x = cx + if (pinch) -gap else -original*t*scale
                    coords[1].x = cx+gap
                    coords[0].y = cy + if (pinch) 0f else original*t*.18f
                    coords[1].y = cy
                    val event = MotionEvent.obtain(start,SystemClock.uptimeMillis(),action,n,props,coords,
                        0,0,1f,1f,0,0,InputDevice.SOURCE_TOUCHSCREEN,0)
                    runOnMainSync { board.dispatchTouchEvent(event) }
                    event.recycle()
                }
                send(0,1,0f)
                if (pinch) send(261,2,0f)
                for (i in 1..60) {
                    send(2,if (pinch) 2 else 1,i/60f)
                    Thread.sleep(22)
                }
                if (pinch) send(262,2,1f)
                send(1,1,1f)
                Thread.sleep(700)
            }
            step(1600) { buttons.getChildAt(1).performClick() }
            val x = card.x
            gesture(false,.55f)
            check(card.x<x && card.pose==Pose())
            gesture(true,1.95f)
            val enlarged = card.width
            check(enlarged>original && card.pose==Pose())
            step { buttons.getChildAt(0).performClick() }
            val fixed = card.x to card.y
            gesture(false,.5f)
            check(card.pose.yaw!=0f && card.pose.zoom==1f)
            gesture(true,1.4f)
            check(card.pose.zoom>1f && card.width==enlarged && fixed==(card.x to card.y))
            gesture(true,.72f)
            check(sibling.width==base && sibling.pose==Pose())
            step { buttons.getChildAt(1).performClick() }
            step { buttons.getChildAt(0).performClick() }
            val held = card.pose
            gesture(true,.55f)
            check(card.width<enlarged && card.pose==held)
            step { buttons.getChildAt(2).performClick() }
            check(board.childCount==5 && card.parent==null)
            finish(Activity.RESULT_OK,Bundle().apply { putString("result","PASS: resize, move, rotate, zoom, isolation and close") })
        } catch (e: Throwable) {
            finish(Activity.RESULT_CANCELED,Bundle().apply { putString("error",e.stackTraceToString()) })
        }
    }
}
