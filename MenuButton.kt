package com.example.mrvr.scene

import com.example.mrvr.render.TextLabel

enum class ButtonId { MODE, SPAWN, RECENTER, IPD_MINUS, IPD_LABEL, IPD_PLUS }

/**
 * Кнопка плавающего меню. Координаты (cx, cy) и размер (w, h) — в метрах
 * в системе панели (центр панели = 0,0).
 */
class MenuButton(
    val id: ButtonId,
    val cx: Float,
    val cy: Float,
    val w: Float,
    val h: Float,
    val interactive: Boolean = true,
    override val repeatable: Boolean = false
) : GazeTarget {
    val label = TextLabel(512, 208)
}
