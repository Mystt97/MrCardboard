package com.example.mrvr

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.hardware.display.DisplayManager
import android.opengl.GLSurfaceView
import android.os.Build
import android.os.Bundle
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.example.mrvr.camera.CameraPassthrough
import com.example.mrvr.render.StereoRenderer
import com.example.mrvr.sensors.HeadTracker

/**
 * Единственный экран: fullscreen immersive, landscape, GLSurfaceView со стерео side-by-side.
 * Старт — в режиме MR (passthrough). Разрешение CAMERA запрашивается при запуске.
 */
class MainActivity : AppCompatActivity(), StereoRenderer.Listener {

    private lateinit var glView: GLSurfaceView
    private lateinit var headTracker: HeadTracker
    private lateinit var camera: CameraPassthrough
    private lateinit var renderer: StereoRenderer
    private lateinit var prefs: SharedPreferences
    private lateinit var displayManager: DisplayManager

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                camera.bind()
            } else {
                Toast.makeText(this, R.string.camera_permission_denied, Toast.LENGTH_LONG).show()
                renderer.requestMode(true) // без камеры — сразу VR
            }
        }

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {}
        override fun onDisplayRemoved(displayId: Int) {}
        override fun onDisplayChanged(displayId: Int) {
            syncRotation()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val lp = window.attributes
            lp.layoutInDisplayCutoutMode =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                } else {
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            window.attributes = lp
        }
        WindowCompat.setDecorFitsSystemWindows(window, false)

        prefs = getSharedPreferences("mr_cardboard", Context.MODE_PRIVATE)
        displayManager = getSystemService(Context.DISPLAY_SERVICE) as DisplayManager

        headTracker = HeadTracker(this)
        camera = CameraPassthrough(this)
        renderer = StereoRenderer(
            applicationContext, headTracker, camera, this,
            prefs.getFloat(KEY_IPD, DEFAULT_IPD_MM)
        )

        glView = GLSurfaceView(this).apply {
            setEGLContextClientVersion(2)
            setEGLConfigChooser(8, 8, 8, 8, 16, 0)
            setRenderer(renderer)
            renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
            // Тап по экрану (кнопка шлема VR Box) = мгновенный клик по цели взгляда
            setOnTouchListener { _, e ->
                if (e.actionMasked == MotionEvent.ACTION_DOWN) renderer.requestTap()
                true
            }
        }
        setContentView(glView)

        if (!headTracker.isAvailable) {
            Toast.makeText(this, "No rotation-vector sensor: head tracking unavailable", Toast.LENGTH_LONG).show()
        }
        if (!camera.hasPermission()) {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    override fun onResume() {
        super.onResume()
        hideSystemBars()
        displayManager.registerDisplayListener(displayListener, null)
        syncRotation()
        glView.onResume()          // после этого придёт onSurfaceCreated -> камера привяжется сама
        headTracker.start()
    }

    override fun onPause() {
        headTracker.stop()
        camera.release()           // камеру отпускаем ДО потери GL-контекста
        glView.onPause()
        displayManager.unregisterDisplayListener(displayListener)
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    private fun hideSystemBars() {
        val c = WindowInsetsControllerCompat(window, window.decorView)
        c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        c.hide(WindowInsetsCompat.Type.systemBars())
    }

    @Suppress("DEPRECATION")
    private fun syncRotation() {
        val rotation = (getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.rotation
        headTracker.displayRotation = rotation
        camera.setTargetRotation(rotation)
    }

    // ---- StereoRenderer.Listener (вызываются из GL-потока)
    override fun onModeChanged(vr: Boolean) {
        runOnUiThread {
            // Переключились обратно в MR, а разрешения на камеру нет — просим
            if (!vr && !camera.hasPermission()) {
                permissionLauncher.launch(Manifest.permission.CAMERA)
            }
        }
    }

    override fun onIpdChanged(ipdMm: Float) {
        prefs.edit().putFloat(KEY_IPD, ipdMm).apply()
    }

    private companion object {
        const val KEY_IPD = "ipd_mm"
        const val DEFAULT_IPD_MM = 63f
    }
}
