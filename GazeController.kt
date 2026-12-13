package com.example.mrvr.scene

/**
 * Dwell-клик: взгляд удерживается на цели [dwellSeconds] -> клик.
 * [progress] (0..1) рисуется круговым индикатором вокруг прицела.
 */
class GazeController(private val dwellSeconds: Float = 1.5f) {

    var current: GazeTarget? = null
        private set
    var progress: Float = 0f
        private set

    /** Цель, по которой только что кликнули: пока взгляд не уйдёт с неё, повторного клика нет. */
    private var blocked: GazeTarget? = null

    /** Вызывать каждый кадр. Возвращает цель, по которой сработал клик (иначе null). */
    fun update(target: GazeTarget?, dt: Float): GazeTarget? {
        if (target == null || target !== blocked) blocked = null
        if (target !== current) {
            current = target
            progress = 0f
        }
        if (target == null || target === blocked) {
            progress = 0f
            return null
        }
        progress += dt / dwellSeconds
        if (progress >= 1f) {
            progress = 0f
            if (!target.repeatable) blocked = target
            return target
        }
        return null
    }

    /** Мгновенный клик (тап по экрану / кнопка шлема) по текущей цели. */
    fun forceClick(): GazeTarget? {
        val t = current ?: return null
        progress = 0f
        if (!t.repeatable) blocked = t
        return t
    }
}
