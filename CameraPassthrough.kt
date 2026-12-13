package com.example.mrvr.camera

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureRequest
import android.util.Range
import android.util.Size
import android.view.Surface
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceRequest
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat

/**
 * Passthrough задней камеры через CameraX Preview.
 * Кадры идут напрямую в SurfaceTexture (GL_TEXTURE_EXTERNAL_OES), созданную в GL-потоке:
 * без копирований и без промежуточных View — минимальная задержка.
 */
class CameraPassthrough(private val activity: AppCompatActivity) {

    @Volatile private var surfaceTexture: SurfaceTexture? = null

    /** Поворот буфера (0/90/180/270) относительно текущей ориентации экрана. */
    @Volatile var rotationDegrees: Int = 0
        private set

    /** Соотношение сторон изображения ПОСЛЕ поворота (ширина / высота). */
    @Volatile var imageAspect: Float = 16f / 9f
        private set

    @Volatile private var bufferW = 1280
    @Volatile private var bufferH = 720

    private var cameraProvider: ProcessCameraProvider? = null
    private var preview: Preview? = null
    private var targetRotation = Surface.ROTATION_90
    private val mainExecutor = ContextCompat.getMainExecutor(activity)

    fun hasPermission(): Boolean =
        ContextCompat.checkSelfPermission(activity, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED

    /** Вызывается из GL-потока, когда создана новая SurfaceTexture. */
    fun onTextureReady(st: SurfaceTexture) {
        surfaceTexture = st
        activity.runOnUiThread { bind() }
    }

    fun setTargetRotation(rotation: Int) {
        targetRotation = rotation
        preview?.targetRotation = rotation
    }

    /** Запускает камеру (UI-поток). Безопасно вызывать повторно. */
    fun bind() {
        if (!hasPermission() || surfaceTexture == null) return
        val future = ProcessCameraProvider.getInstance(activity)
        future.addListener({
            try {
                val provider = future.get()
                cameraProvider = provider
                val selector = CameraSelector.DEFAULT_BACK_CAMERA

                val resolution = ResolutionSelector.Builder()
                    .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
                    .setResolutionStrategy(
                        ResolutionStrategy(
                            Size(1280, 720),
                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                        )
                    )
                    .build()

                val builder = Preview.Builder()
                    .setResolutionSelector(resolution)
                    .setTargetRotation(targetRotation)

                // Фиксируем высокий FPS: в плохом свете AE иначе падает до 15 fps и картинка «тормозит»
                pickFpsRange(provider, selector)?.let { range ->
                    Camera2Interop.Extender(builder)
                        .setCaptureRequestOption(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, range)
                }

                val p = builder.build()
                p.setSurfaceProvider(mainExecutor) { request -> provideSurface(request) }
                preview = p

                provider.unbindAll()
                provider.bindToLifecycle(activity, selector, p)
            } catch (e: Exception) {
                Toast.makeText(activity, "Camera error: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }, mainExecutor)
    }

    /** Остановить камеру и забыть текстуру (UI-поток, перед GLSurfaceView.onPause). */
    fun release() {
        surfaceTexture = null
        try {
            cameraProvider?.unbindAll()
        } catch (e: Exception) {
            // ignore
        }
    }

    private fun provideSurface(request: SurfaceRequest) {
        val st = surfaceTexture
        if (st == null) {
            request.willNotProvideSurface()
            return
        }
        try {
            val res = request.resolution
            bufferW = res.width
            bufferH = res.height
            updateAspect()
            st.setDefaultBufferSize(res.width, res.height)
            val surface = Surface(st)
            request.setTransformationInfoListener(mainExecutor) { info ->
                rotationDegrees = info.rotationDegrees
                updateAspect()
            }
            request.provideSurface(surface, mainExecutor) { surface.release() }
        } catch (e: Exception) {
            request.willNotProvideSurface()
        }
    }

    private fun updateAspect() {
        val w = bufferW.toFloat()
        val h = bufferH.toFloat()
        imageAspect = if (rotationDegrees % 180 == 0) w / h else h / w
    }

    private fun pickFpsRange(provider: ProcessCameraProvider, selector: CameraSelector): Range<Int>? {
        try {
            val info = selector.filter(provider.availableCameraInfos).firstOrNull() ?: return null
            val ranges = Camera2CameraInfo.from(info)
                .getCameraCharacteristic(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
                ?: return null
            // Диапазон с максимальной верхней границей (30..60), у которого нижняя ≤ 30 (чтобы не темнить кадр)
            return ranges
                .filter { it.upper in 30..60 && it.lower <= 30 }
                .sortedWith(compareByDescending<Range<Int>> { it.upper }.thenByDescending { it.lower })
                .firstOrNull()
        } catch (e: Exception) {
            return null
        }
    }
}
