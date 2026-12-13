package com.example.mrvr.scene

/** Всё, на что можно навести взгляд: кнопки меню и 3D-объекты. */
interface GazeTarget {
    /** true — после клика отсчёт 1.5 с стартует заново, не требуя отвести взгляд (для «+/−»). */
    val repeatable: Boolean get() = false
}
