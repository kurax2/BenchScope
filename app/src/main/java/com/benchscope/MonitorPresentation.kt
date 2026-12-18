package com.benchscope

import android.app.Presentation
import android.content.Context
import android.graphics.Bitmap
import android.os.Bundle
import android.view.Display
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.camera.view.PreviewView

/**
 * Full-screen, control-free camera feed shown on a second display
 * (USB-C → HDMI monitor in screen-mirroring mode).
 */
class MonitorPresentation(outer: Context, display: Display) : Presentation(outer, display) {

    lateinit var stage: FrameLayout
    lateinit var previewView: PreviewView
    lateinit var freezeView: ImageView
    lateinit var overlay: OverlayView
    lateinit var hud: TextView

    /** Called after layout so the owner can re-apply rotation/fit. */
    var onLayout: (() -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.presentation_monitor)
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        stage = findViewById(R.id.stage)
        previewView = findViewById(R.id.previewView)
        freezeView = findViewById(R.id.freezeView)
        overlay = findViewById(R.id.overlay)
        hud = findViewById(R.id.hud)
        // TextureView mode so rotate/mirror transforms and freeze-frame grabs work.
        previewView.implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        previewView.scaleType = PreviewView.ScaleType.FIT_CENTER
        stage.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> onLayout?.invoke() }
    }

    fun freeze() {
        val bmp: Bitmap? = previewView.bitmap
        freezeView.setImageBitmap(bmp)
        freezeView.visibility = View.VISIBLE
    }

    fun unfreeze() {
        freezeView.visibility = View.GONE
        freezeView.setImageDrawable(null)
    }
}
