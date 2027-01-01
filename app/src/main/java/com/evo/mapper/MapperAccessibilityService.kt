package com.evo.mapper
import android.accessibilityservice.*
import android.graphics.Path
import android.view.*
import android.view.accessibility.AccessibilityEvent
class MapperAccessibilityService:AccessibilityService(){
 override fun onAccessibilityEvent(e:AccessibilityEvent?){};override fun onInterrupt(){}
 override fun onKeyEvent(e:KeyEvent):Boolean{if(e.action!=KeyEvent.ACTION_DOWN||e.repeatCount>0||e.source and (InputDevice.SOURCE_GAMEPAD or InputDevice.SOURCE_JOYSTICK)==0)return false
 val k=when(e.keyCode){KeyEvent.KEYCODE_BUTTON_A->"A";KeyEvent.KEYCODE_BUTTON_B->"B";KeyEvent.KEYCODE_BUTTON_X->"X";KeyEvent.KEYCODE_BUTTON_Y->"Y";else->return false}
 val p=ProfileStore.active(this).points[k]?:return false;val dm=resources.displayMetrics;val path=Path().apply{moveTo(p.x*dm.widthPixels,p.y*dm.heightPixels)}
 return dispatchGesture(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path,0,60)).build(),null,null)
 }
}