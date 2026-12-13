package com.example.mrvr.scene

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Голографический 3D-объект в мировых координатах. shape: 0 куб, 1 пирамида, 2 октаэдр. */
class HoloObject(
    val shape: Int,
    val x: Float,
    val baseY: Float,
    val z: Float,
    val baseScale: Float,
    var colorIndex: Int,
    private val phase: Float
) : GazeTarget {

    companion object {
        val PALETTE: Array<FloatArray> = arrayOf(
            floatArrayOf(0.00f, 0.90f, 1.00f), // cyan
            floatArrayOf(1.00f, 0.20f, 0.80f), // magenta
            floatArrayOf(0.40f, 1.00f, 0.30f), // lime
            floatArrayOf(1.00f, 0.60f, 0.10f), // orange
            floatArrayOf(0.65f, 0.45f, 1.00f)  // violet
        )
    }

    var yaw = 0f
    var hover = 0f
    var pulse = 0f
    var spawn = 0f
    private var bob = 0f

    val y: Float get() = baseY + bob
    val color: FloatArray get() = PALETTE[((colorIndex % PALETTE.size) + PALETTE.size) % PALETTE.size]
    val scale: Float
        get() {
            val e = 1f - (1f - spawn).pow(3)
            return baseScale * e * (1f + 0.15f * hover + 0.25f * pulse)
        }
    val hitRadius: Float get() = baseScale * 0.65f
    val distance: Float get() = sqrt(x * x + baseY * baseY + z * z)

    fun update(dt: Float, time: Float, hovered: Boolean) {
        yaw += 35f * dt
        spawn = min(1f, spawn + dt * 2.5f)
        hover += ((if (hovered) 1f else 0f) - hover) * min(1f, dt * 10f)
        pulse = max(0f, pulse - dt * 2.5f)
        bob = sin(time * 1.3f + phase) * 0.04f
    }

    /** Реакция на клик взглядом: следующий цвет + пульсация. */
    fun onClicked() {
        colorIndex++
        pulse = 1f
    }
}
