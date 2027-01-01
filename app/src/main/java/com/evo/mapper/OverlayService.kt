package com.evo.mapper
import android.app.Service
import android.content.Intent
import android.graphics.PixelFormat
import android.os.IBinder
import android.view.*
import android.widget.*
class OverlayService:Service(){var wm:WindowManager?=null;var v:LinearLayout?=null
 override fun onCreate(){super.onCreate();wm=getSystemService(WINDOW_SERVICE) as WindowManager;val a=LinearLayout(this).apply{orientation=1;setPadding(12,8,12,8);setBackgroundColor(0xEE20242B.toInt());addView(TextView(this@OverlayService).apply{text="EVO • "+ProfileStore.activeName(this@OverlayService);setTextColor(-1)});addView(Button(this@OverlayService).apply{text="Close";setOnClickListener{stopSelf()}})};v=a;wm?.addView(a,WindowManager.LayoutParams(-2,-2,WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,PixelFormat.TRANSLUCENT).apply{gravity=Gravity.TOP or Gravity.END;x=20;y=100})}
 override fun onDestroy(){v?.let{runCatching{wm?.removeView(it)}};super.onDestroy()};override fun onBind(i:Intent?):IBinder?=null
}