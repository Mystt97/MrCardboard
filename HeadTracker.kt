package com.example.mrvr.sensors

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.view.Surface
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Трекинг головы на TYPE_ROTATION_VECTOR (fused: гироскоп + акселерометр + магнитометр).
 * Магнитометр удерживает курс (yaw), поэтому дрейфа нет.
 *
 * Мировая система выхода — OpenGL: X вправо(восток), Y вверх, -Z вперёд(север).
 * Матрица [headToWorld] column-major 4x4: голова -> мир. Для вида берётся транспонированная.
 * Recenter: запоминаем текущий курс и разворачиваем мир так, чтобы взгляд смотрел в -Z.
 */
class HeadTracker(context: Context) : SensorEventListener {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val sensor: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        ?: sensorManager.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)

    val isAvailable: Boolean get() = sensor != null

    /** Текущий поворот дисплея (Surface.ROTATION_90 / ROTATION_270 в landscape). */
    @Volatile var displayRotation: Int = Surface.ROTATION_90

    /** true — на ближайшем событии сенсора запомнить курс как «вперёд». Первый запуск тоже центрируется. */
    @Volatile private var recenterRequested = true

    private var thread: HandlerThread? = null
    private val lock = Any()
    private val headToWorld = FloatArray(16).also { it[0] = 1f; it[5] = 1f; it[10] = 1f; it[15] = 1f }

    private val quat = FloatArray(4)
    private val rotRaw = FloatArray(16)
    private val rotScreen = FloatArray(16)
    private val g = FloatArray(9)   // row-major 3x3, экран -> GL-мир
    private val gp = FloatArray(9)  // после recenter
    private val out = FloatArray(16)
    private var yawOffset = 0f

    fun start(): Boolean {
        val s = sensor ?: return false
        val t = HandlerThread("head-tracker", Process.THREAD_PRIORITY_URGENT_DISPLAY)
        t.start()
        thread = t
        recenterRequested = true
        // 5000 мкс = 200 Гц (нужен HIGH_SAMPLING_RATE_SENSORS на Android 12+)
        return sensorManager.registerListener(this, s, 5_000, Handler(t.looper))
    }

    fun stop() {
        sensorManager.unregisterListener(this)
        thread?.quitSafely()
        thread = null
    }

    fun recenter() {
        recenterRequested = true
    }

    /** Копирует текущую матрицу голова->мир (column-major 4x4) в [dst]. Безопасно из GL-потока. */
    fun getHeadToWorld(dst: FloatArray) {
        synchronized(lock) { System.arraycopy(headToWorld, 0, dst, 0, 16) }
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.values.size >= 4) {
            // Копия ровно 4 значений — обход бага Samsung с 5-элементным вектором
            System.arraycopy(event.values, 0, quat, 0, 4)
            SensorManager.getRotationMatrixFromVector(rotRaw, quat)
        } else {
            SensorManager.getRotationMatrixFromVector(rotRaw, event.values)
        }

        val (ax, ay) = when (displayRotation) {
            Surface.ROTATION_90 -> Pair(SensorManager.AXIS_Y, SensorManager.AXIS_MINUS_X)
            Surface.ROTATION_270 -> Pair(SensorManager.AXIS_MINUS_Y, SensorManager.AXIS_X)
            Surface.ROTATION_180 -> Pair(SensorManager.AXIS_MINUS_X, SensorManager.AXIS_MINUS_Y)
            else -> Pair(SensorManager.AXIS_X, SensorManager.AXIS_Y)
        }
        SensorManager.remapCoordinateSystem(rotRaw, ax, ay, rotScreen)

        // ENU (X восток, Y север, Z вверх) -> GL (X восток, Y вверх, Z юг): строки 0, 2, -1
        val r = rotScreen
        g[0] = r[0];  g[1] = r[1];  g[2] = r[2]
        g[3] = r[8];  g[4] = r[9];  g[5] = r[10]
        g[6] = -r[4]; g[7] = -r[5]; g[8] = -r[6]

        if (recenterRequested) {
            recenterRequested = false
            yawOffset = computeYaw()
        }

        // G' = Ry(-yaw) * G
        val c = cos(yawOffset)
        val s = -sin(yawOffset)
        for (k in 0 until 3) {
            gp[k] = c * g[k] + s * g[6 + k]
            gp[3 + k] = g[3 + k]
            gp[6 + k] = -s * g[k] + c * g[6 + k]
        }

        java.util.Arrays.fill(out, 0f)
        for (row in 0 until 3) {
            for (col in 0 until 3) {
                out[col * 4 + row] = gp[row * 3 + col]
            }
        }
        out[15] = 1f
        synchronized(lock) { System.arraycopy(out, 0, headToWorld, 0, 16) }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    /** Курс взгляда вокруг вертикали; 0 = смотрим в -Z. */
    private fun computeYaw(): Float {
        val fx = -g[2]
        val fy = -g[5]
        val fz = -g[8]
        var hx = fx
        var hz = fz
        if (hypot(fx, fz) < 0.25f) {
            // Смотрим почти вертикально: курс берём по вектору «верх экрана»
            val sign = if (fy > 0f) -1f else 1f
            hx = g[1] * sign
            hz = g[7] * sign
        }
        return atan2(-hx, -hz)
    }
}
