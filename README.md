# MR Cardboard — MR/VR для Cardboard / VR Box (Kotlin)

Нативное Android-приложение: passthrough задней камеры + голограммы (MR) или неоновый космос (VR),
стерео side-by-side, управление взглядом (dwell 1.5 с).

## Сборка APK
1. Android Studio (Koala+), JDK 17. File → Open → папка проекта, дождаться Gradle Sync
   (Android SDK Platform 34 поставится по запросу).
2. Debug APK: Build → Build APK(s)  →  `app/build/outputs/apk/debug/app-debug.apk`
   или из консоли: `gradle wrapper --gradle-version 8.7` (один раз), затем `./gradlew assembleDebug`.
3. Release-APK (`assembleRelease`) подписывается debug-ключом — ставится на телефон сразу.
4. Установка: `adb install -r app/build/outputs/apk/debug/app-debug.apk`

## Структура
```
settings.gradle.kts, build.gradle.kts, gradle.properties, gradle/wrapper/gradle-wrapper.properties
app/build.gradle.kts, app/proguard-rules.pro
app/src/main/AndroidManifest.xml
app/src/main/res/{values, values-ru, drawable, mipmap-anydpi-v26}
app/src/main/java/com/example/mrvr/
  MainActivity.kt                 — fullscreen/immersive, разрешение CAMERA, жизненный цикл
  camera/CameraPassthrough.kt     — CameraX Preview -> SurfaceTexture (OES), 720p, FPS 30..60
  sensors/HeadTracker.kt          — TYPE_ROTATION_VECTOR, remap под landscape, recenter
  render/StereoRenderer.kt        — side-by-side, IPD, MR/VR, голограммы, меню, прицел
  render/Shaders.kt, ShaderProgram.kt, Mesh.kt, TextLabel.kt
  scene/GazeController.kt, GazeTarget.kt, HoloObject.kt, MenuButton.kt
```

## Управление
* Наведите прицел на кнопку/объект и удерживайте 1.5 с — кольцо заполнится и сработает клик.
* Тап по экрану (кнопка VR Box) — мгновенный клик по цели под прицелом.
* Меню: MR/VR, SPAWN, RECENTER, IPD −/+ (шаг 0.5 мм, сохраняется).
* Меню висит в мировых координатах перед стартовым направлением взгляда, чуть ниже горизонта.
  Если ушло вбок — RECENTER (взгляните куда нужно и наведитесь на кнопку).

## Настройка
`StereoRenderer.companion`: `FOV_Y_DEG` (поле зрения), `CAMERA_COVERAGE` (<1 — картинка камеры
меньше с чёрной рамкой, ближе к реальному масштабу), `DWELL_SECONDS`.
