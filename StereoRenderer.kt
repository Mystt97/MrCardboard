package com.example.mrvr.render

import android.content.Context
import android.graphics.Color
import android.graphics.SurfaceTexture
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import com.example.mrvr.R
import com.example.mrvr.camera.CameraPassthrough
import com.example.mrvr.scene.ButtonId
import com.example.mrvr.scene.GazeController
import com.example.mrvr.scene.GazeTarget
import com.example.mrvr.scene.HoloObject
import com.example.mrvr.scene.MenuButton
import com.example.mrvr.sensors.HeadTracker
import java.nio.FloatBuffer
import java.util.Random
import java.util.concurrent.atomic.AtomicBoolean
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Side-by-Side стерео-рендерер: экран делится на два вьюпорта (левый/правый глаз).
 * Фон: MR — поток камеры, VR — небо, звёзды, планеты, неоновая сетка.
 * Поверх: голографические объекты, плавающее меню в мировых координатах, прицел.
 */
class StereoRenderer(
    private val context: Context,
    private val head: HeadTracker,
    private val camera: CameraPassthrough,
    private val listener: Listener,
    initialIpdMm: Float
) : GLSurfaceView.Renderer {

    interface Listener {
        /** GL-поток. vr == true — включён VR, false — MR (камера). */
        fun onModeChanged(vr: Boolean)

        /** GL-поток. Новое значение IPD в мм (для сохранения в настройках). */
        fun onIpdChanged(ipdMm: Float)
    }

    companion object {
        const val FOV_Y_DEG = 85f
        const val Z_NEAR = 0.05f
        const val Z_FAR = 100f

        /** Доля высоты вьюпорта, занимаемая картинкой камеры (1.0 = на всю высоту, <1 = с чёрной рамкой). */
        const val CAMERA_COVERAGE = 1.0f

        const val IPD_MIN = 50f
        const val IPD_MAX = 77f
        const val IPD_STEP = 0.5f

        const val DWELL_SECONDS = 1.5f

        // Плавающее меню в мировых координатах (метры): перед пользователем, чуть ниже уровня глаз
        const val MENU_Z = -2.0f
        const val MENU_Y = -0.75f
        const val MENU_W = 2.2f
        const val MENU_H = 1.0f

        const val GRID_Y = -1.6f
        const val MAX_OBJECTS = 12
        const val STAR_COUNT = 1800
        const val RING_SEGMENTS = 64
    }

    // ------------------------------------------------------------------ состояние
    private var vrMode = false
    private var ipdMm = initialIpdMm.coerceIn(IPD_MIN, IPD_MAX)
    private var width = 1
    private var height = 1
    private val density = context.resources.displayMetrics.density
    private val xdpi: Float = context.resources.displayMetrics.xdpi.let { if (it < 100f) 400f else it }

    @Volatile private var pendingMode = -1
    @Volatile private var tapRequested = false

    private val gaze = GazeController(DWELL_SECONDS)
    private val objects = ArrayList<HoloObject>()
    private val sortedObjects = ArrayList<HoloObject>()
    private val buttons = ArrayList<MenuButton>()
    private val panelLabel = TextLabel(1024, 466)
    private var spawnCounter = 0

    // ------------------------------------------------------------------ GL-ресурсы
    private lateinit var camProg: ShaderProgram
    private lateinit var skyProg: ShaderProgram
    private lateinit var starProg: ShaderProgram
    private lateinit var gridProg: ShaderProgram
    private lateinit var flatProg: ShaderProgram
    private lateinit var litProg: ShaderProgram
    private lateinit var holoProg: ShaderProgram
    private lateinit var labelProg: ShaderProgram

    private lateinit var cube: Mesh
    private lateinit var pyramid: Mesh
    private lateinit var octahedron: Mesh
    private lateinit var sphere: Mesh

    private lateinit var camQuad: FloatBuffer
    private lateinit var labelQuad: FloatBuffer
    private lateinit var gridBuf: FloatBuffer
    private var gridVertexCount = 0
    private lateinit var starBuf: FloatBuffer
    private lateinit var ringBuf: FloatBuffer
    private lateinit var dotBuf: FloatBuffer

    // Камера
    private var oesTex = 0
    private var surfaceTexture: SurfaceTexture? = null
    private val frameAvailable = AtomicBoolean(false)
    private var hasFrame = false
    private val texMatrix = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
    private val rotMat = FloatArray(16)
    private val uvMatrix = FloatArray(16)

    // Матрицы
    private val headToWorld = FloatArray(16)
    private val headView = FloatArray(16)
    private val proj = FloatArray(16)
    private val eyeShift = FloatArray(16)
    private val eyeView = FloatArray(16)
    private val vp = FloatArray(16)
    private val skyVp = FloatArray(16)
    private val model = FloatArray(16)
    private val mvp = FloatArray(16)
    private val ortho = FloatArray(16)
    private val tmp = FloatArray(16)

    private var lastNs = 0L
    private val startNs = System.nanoTime()
    private var timeSec = 0f

    init {
        buildMenu()
        // Стартовые голограммы (позиции — в мировых координатах, над меню)
        objects.add(HoloObject(0, -1.0f, 0.45f, -2.6f, 0.45f, 0, 0.0f).also { it.spawn = 1f })
        objects.add(HoloObject(2, 1.0f, 0.45f, -2.6f, 0.45f, 1, 2.1f).also { it.spawn = 1f })
        objects.add(HoloObject(1, 0.0f, 1.00f, -3.2f, 0.50f, 2, 4.2f).also { it.spawn = 1f })
    }

    // ------------------------------------------------------------------ публичное API (UI-поток)
    /** Переключить режим из UI-потока (применится в начале следующего кадра). */
    fun requestMode(vr: Boolean) {
        pendingMode = if (vr) 1 else 0
    }

    /** Тап по экрану = мгновенный клик по тому, на что направлен взгляд. */
    fun requestTap() {
        tapRequested = true
    }

    // ------------------------------------------------------------------ GLSurfaceView.Renderer
    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glDisable(GLES20.GL_CULL_FACE)

        camProg = ShaderProgram(Shaders.CAMERA_VS, Shaders.CAMERA_FS)
        skyProg = ShaderProgram(Shaders.SKY_VS, Shaders.SKY_FS)
        starProg = ShaderProgram(Shaders.STAR_VS, Shaders.STAR_FS)
        gridProg = ShaderProgram(Shaders.GRID_VS, Shaders.GRID_FS)
        flatProg = ShaderProgram(Shaders.FLAT_VS, Shaders.FLAT_FS)
        litProg = ShaderProgram(Shaders.LIT_VS, Shaders.LIT_FS)
        holoProg = ShaderProgram(Shaders.HOLO_VS, Shaders.HOLO_FS)
        labelProg = ShaderProgram(Shaders.LABEL_VS, Shaders.LABEL_FS)

        cube = Mesh.cube()
        pyramid = Mesh.pyramid()
        octahedron = Mesh.octahedron()
        sphere = Mesh.uvSphere(16, 24)

        camQuad = floatBufferOf(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
        labelQuad = floatBufferOf(
            floatArrayOf(
                -0.5f, -0.5f, 0f, 0f, 1f,
                0.5f, -0.5f, 0f, 1f, 1f,
                -0.5f, 0.5f, 0f, 0f, 0f,
                0.5f, 0.5f, 0f, 1f, 0f
            )
        )
        createGrid()
        createStars()
        createReticleGeometry()

        panelLabel.create()
        for (b in buttons) b.label.create()
        refreshAllLabels()

        createCameraTexture()
        lastNs = System.nanoTime()
    }

    override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) {
        width = w
        height = h
    }

    override fun onDrawFrame(gl: GL10?) {
        val now = System.nanoTime()
        val dt = ((now - lastNs) / 1e9f).coerceIn(0f, 0.1f)
        lastNs = now
        timeSec = (now - startNs) / 1e9f

        val pm = pendingMode
        if (pm >= 0) {
            pendingMode = -1
            setMode(pm == 1)
        }

        // Ориентация головы
        head.getHeadToWorld(headToWorld)
        Matrix.transposeM(headView, 0, headToWorld, 0)
        val fx = -headToWorld[8]
        val fy = -headToWorld[9]
        val fz = -headToWorld[10]

        updateCameraFrame()

        // Взгляд: поиск цели, dwell-таймер, клик
        val target = findGazeTarget(fx, fy, fz)
        var clicked: GazeTarget? = gaze.update(target, dt)
        if (tapRequested) {
            tapRequested = false
            val forced = gaze.forceClick()
            if (forced != null) clicked = forced
        }
        if (clicked != null) handleClick(clicked)

        for (o in objects) o.update(dt, timeSec, gaze.current === o)
        sortedObjects.clear()
        sortedObjects.addAll(objects)
        sortedObjects.sortByDescending { it.distance }

        GLES20.glEnable(GLES20.GL_SCISSOR_TEST)
        drawEye(0)
        drawEye(1)
        GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
    }

    // ------------------------------------------------------------------ логика
    private fun setMode(vr: Boolean) {
        vrMode = vr
        refreshButtonLabel(ButtonId.MODE)
        listener.onModeChanged(vr)
    }

    private fun changeIpd(delta: Float) {
        ipdMm = (ipdMm + delta).coerceIn(IPD_MIN, IPD_MAX)
        refreshButtonLabel(ButtonId.IPD_LABEL)
        listener.onIpdChanged(ipdMm)
    }

    private fun handleClick(t: GazeTarget) {
        when (t) {
            is MenuButton -> when (t.id) {
                ButtonId.MODE -> setMode(!vrMode)
                ButtonId.SPAWN -> spawnObject()
                ButtonId.RECENTER -> head.recenter()
                ButtonId.IPD_MINUS -> changeIpd(-IPD_STEP)
                ButtonId.IPD_PLUS -> changeIpd(IPD_STEP)
                ButtonId.IPD_LABEL -> Unit
            }
            is HoloObject -> t.onClicked()
        }
    }

    /** Новый объект появляется перед пользователем (в горизонтальном направлении взгляда). */
    private fun spawnObject() {
        val fx = -headToWorld[8]
        val fz = -headToWorld[10]
        var yaw = if (hypot(fx, fz) > 0.2f) atan2(-fx, -fz) else 0f
        val k = spawnCounter++
        yaw += Math.toRadians(((k % 5) - 2) * 14.0).toFloat()
        val dist = 1.5f + 0.25f * (k % 3)
        val x = -sin(yaw) * dist
        val z = -cos(yaw) * dist
        val y = 0.10f + 0.15f * (k % 3)
        objects.add(HoloObject(k % 3, x, y, z, 0.38f, k % HoloObject.PALETTE.size, k * 1.7f))
        if (objects.size > MAX_OBJECTS) objects.removeAt(0)
    }

    /** Луч взгляда из головы (0,0,0) в направлении (fx,fy,fz) против кнопок меню и объектов. */
    private fun findGazeTarget(fx: Float, fy: Float, fz: Float): GazeTarget? {
        var best: GazeTarget? = null
        var bestT = Float.MAX_VALUE

        if (fz < -0.01f) {
            val t = MENU_Z / fz
            val hx = fx * t
            val hy = fy * t - MENU_Y
            for (b in buttons) {
                if (!b.interactive) continue
                if (abs(hx - b.cx) <= b.w * 0.54f && abs(hy - b.cy) <= b.h * 0.54f && t < bestT) {
                    best = b
                    bestT = t
                }
            }
        }
        for (o in objects) {
            val along = o.x * fx + o.baseY * fy + o.z * fz
            if (along <= 0f) continue
            val d2 = o.x * o.x + o.baseY * o.baseY + o.z * o.z - along * along
            val r = o.hitRadius
            if (d2 <= r * r && along < bestT) {
                best = o
                bestT = along
            }
        }
        return best
    }

    // ------------------------------------------------------------------ меню / подписи
    private fun buildMenu() {
        val bw = 0.64f
        val bh = 0.26f
        val dx = 0.70f
        val rowA = 0.10f
        val rowB = -0.28f
        buttons.add(MenuButton(ButtonId.MODE, -dx, rowA, bw, bh))
        buttons.add(MenuButton(ButtonId.SPAWN, 0f, rowA, bw, bh))
        buttons.add(MenuButton(ButtonId.RECENTER, dx, rowA, bw, bh))
        buttons.add(MenuButton(ButtonId.IPD_MINUS, -dx, rowB, bw, bh, repeatable = true))
        buttons.add(MenuButton(ButtonId.IPD_LABEL, 0f, rowB, bw, bh, interactive = false))
        buttons.add(MenuButton(ButtonId.IPD_PLUS, dx, rowB, bw, bh, repeatable = true))
    }

    private fun buttonText(id: ButtonId): String = when (id) {
        ButtonId.MODE -> context.getString(if (vrMode) R.string.hud_mode_vr else R.string.hud_mode_mr)
        ButtonId.SPAWN -> context.getString(R.string.hud_spawn)
        ButtonId.RECENTER -> context.getString(R.string.hud_recenter)
        ButtonId.IPD_MINUS -> context.getString(R.string.hud_minus)
        ButtonId.IPD_PLUS -> context.getString(R.string.hud_plus)
        ButtonId.IPD_LABEL -> context.getString(R.string.hud_ipd, ipdMm)
    }

    private fun buttonAccent(id: ButtonId): Int = when (id) {
        ButtonId.MODE -> if (vrMode) Color.rgb(255, 60, 200) else Color.rgb(0, 229, 255)
        ButtonId.SPAWN -> Color.rgb(110, 255, 90)
        ButtonId.RECENTER -> Color.rgb(255, 170, 40)
        ButtonId.IPD_LABEL -> Color.rgb(140, 150, 190)
        else -> Color.rgb(170, 120, 255)
    }

    private fun refreshButtonLabel(id: ButtonId) {
        for (b in buttons) {
            if (b.id == id) b.label.drawButton(buttonText(id), buttonAccent(id))
        }
    }

    private fun refreshAllLabels() {
        panelLabel.drawPanel(context.getString(R.string.app_name), Color.rgb(0, 229, 255))
        for (b in buttons) b.label.drawButton(buttonText(b.id), buttonAccent(b.id))
    }

    // ------------------------------------------------------------------ геометрия
    private fun createGrid() {
        val n = 40
        val arr = FloatArray((2 * n + 1) * 4 * 3)
        var o = 0
        for (i in -n..n) {
            arr[o++] = -n.toFloat(); arr[o++] = 0f; arr[o++] = i.toFloat()
            arr[o++] = n.toFloat(); arr[o++] = 0f; arr[o++] = i.toFloat()
            arr[o++] = i.toFloat(); arr[o++] = 0f; arr[o++] = -n.toFloat()
            arr[o++] = i.toFloat(); arr[o++] = 0f; arr[o++] = n.toFloat()
        }
        gridVertexCount = arr.size / 3
        gridBuf = floatBufferOf(arr)
    }

    private fun createStars() {
        val rnd = Random(7)
        val arr = FloatArray(STAR_COUNT * 4)
        for (i in 0 until STAR_COUNT) {
            val z = rnd.nextFloat() * 2f - 1f
            val phi = rnd.nextFloat() * (2.0 * PI).toFloat()
            val r = sqrt(1f - z * z)
            arr[i * 4] = r * cos(phi) * 80f
            arr[i * 4 + 1] = z * 80f
            arr[i * 4 + 2] = r * sin(phi) * 80f
            arr[i * 4 + 3] = 1.2f + rnd.nextFloat() * rnd.nextFloat() * 3.5f
        }
        starBuf = floatBufferOf(arr)
    }

    private fun createReticleGeometry() {
        val rOut = 0.050f
        val rIn = 0.038f
        val ring = FloatArray((RING_SEGMENTS + 1) * 2 * 3)
        for (i in 0..RING_SEGMENTS) {
            // старт сверху, по часовой стрелке
            val a = (PI / 2.0 - i * 2.0 * PI / RING_SEGMENTS).toFloat()
            val c = cos(a)
            val s = sin(a)
            val o = i * 6
            ring[o] = c * rOut; ring[o + 1] = s * rOut; ring[o + 2] = 0f
            ring[o + 3] = c * rIn; ring[o + 4] = s * rIn; ring[o + 5] = 0f
        }
        ringBuf = floatBufferOf(ring)

        val dotR = 0.011f
        val dot = FloatArray((RING_SEGMENTS + 2) * 3)
        // центр веера = (0,0,0)
        for (i in 0..RING_SEGMENTS) {
            val a = (i * 2.0 * PI / RING_SEGMENTS).toFloat()
            val o = (i + 1) * 3
            dot[o] = cos(a) * dotR
            dot[o + 1] = sin(a) * dotR
            dot[o + 2] = 0f
        }
        dotBuf = floatBufferOf(dot)
    }

    // ------------------------------------------------------------------ камера
    private fun createCameraTexture() {
        val t = IntArray(1)
        GLES20.glGenTextures(1, t, 0)
        oesTex = t[0]
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTex)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

        surfaceTexture?.release()
        hasFrame = false
        frameAvailable.set(false)
        val st = SurfaceTexture(oesTex)
        st.setOnFrameAvailableListener { frameAvailable.set(true) }
        surfaceTexture = st
        camera.onTextureReady(st)
    }

    private fun updateCameraFrame() {
        val st = surfaceTexture ?: return
        if (frameAvailable.getAndSet(false)) {
            try {
                st.updateTexImage()
                st.getTransformMatrix(texMatrix)
                hasFrame = true
            } catch (e: RuntimeException) {
                // SurfaceTexture уже освобождена — ждём новую
            }
        }
        // UV = texMatrix * (поворот вокруг центра на -rotationDegrees)
        Matrix.setIdentityM(rotMat, 0)
        Matrix.translateM(rotMat, 0, 0.5f, 0.5f, 0f)
        Matrix.rotateM(rotMat, 0, -camera.rotationDegrees.toFloat(), 0f, 0f, 1f)
        Matrix.translateM(rotMat, 0, -0.5f, -0.5f, 0f)
        Matrix.multiplyMM(uvMatrix, 0, texMatrix, 0, rotMat, 0)
    }

    // ------------------------------------------------------------------ отрисовка одного глаза
    private fun drawEye(eye: Int) {
        val halfW = width / 2
        val vpX = if (eye == 0) 0 else halfW
        val vpW = if (eye == 0) halfW else width - halfW

        GLES20.glViewport(vpX, 0, vpW, height)
        GLES20.glScissor(vpX, 0, vpW, height)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)

        // Оптический центр линзы (px от левого края вьюпорта) из IPD:
        // левый — левее середины экрана на IPD/2, правый — правее на IPD/2
        val ipdPx = ipdMm / 25.4f * xdpi
        var cx = if (eye == 0) halfW - ipdPx / 2f else ipdPx / 2f
        cx = cx.coerceIn(vpW * 0.2f, vpW * 0.8f)

        // Асимметричный фрустум: ось проекции проходит через оптический центр линзы
        val top = Z_NEAR * tan(Math.toRadians(FOV_Y_DEG / 2.0)).toFloat()
        val ppu = (height / 2f) / top
        Matrix.frustumM(proj, 0, -cx / ppu, (vpW - cx) / ppu, -top, top, Z_NEAR, Z_FAR)

        // Виртуальная стереобаза: глаза разнесены на IPD (метры) вдоль оси X головы
        Matrix.setIdentityM(eyeShift, 0)
        Matrix.translateM(eyeShift, 0, if (eye == 0) ipdMm / 2000f else -ipdMm / 2000f, 0f, 0f)
        Matrix.multiplyMM(eyeView, 0, eyeShift, 0, headView, 0)
        Matrix.multiplyMM(vp, 0, proj, 0, eyeView, 0)
        Matrix.multiplyMM(skyVp, 0, proj, 0, headView, 0)

        val centerNdcX = 2f * cx / vpW - 1f

        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glDepthMask(true)
        if (vrMode) {
            drawVrEnvironment()
        } else {
            GLES20.glDisable(GLES20.GL_DEPTH_TEST)
            drawCamera(centerNdcX, vpW)
        }

        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthFunc(GLES20.GL_LEQUAL)
        drawHologramsAndMenu()

        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        drawReticle(centerNdcX, vpW)
    }

    private fun drawCamera(centerNdcX: Float, vpW: Int) {
        if (!hasFrame) return
        camProg.use()
        GLES20.glUniformMatrix4fv(camProg.u("uUvMatrix"), 1, false, uvMatrix, 0)
        GLES20.glUniform1f(camProg.u("uQuadCenterX"), centerNdcX)
        val halfX = CAMERA_COVERAGE * camera.imageAspect * height / vpW
        GLES20.glUniform2f(camProg.u("uQuadHalf"), halfX, CAMERA_COVERAGE)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTex)
        GLES20.glUniform1i(camProg.u("uTex"), 0)
        val pos = camProg.a("aPos")
        camQuad.position(0)
        GLES20.glVertexAttribPointer(pos, 2, GLES20.GL_FLOAT, false, 8, camQuad)
        GLES20.glEnableVertexAttribArray(pos)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(pos)
    }

    // ---- VR: космос + неоновая сетка
    private fun drawVrEnvironment() {
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthFunc(GLES20.GL_LEQUAL)

        // Небо
        GLES20.glDepthMask(false)
        skyProg.use()
        GLES20.glUniformMatrix4fv(skyProg.u("uVP"), 1, false, skyVp, 0)
        GLES20.glUniform1f(skyProg.u("uTime"), timeSec)
        sphere.bind(skyProg, false)
        sphere.drawTriangles()
        sphere.unbind(skyProg, false)

        // Звёзды (аддитивно)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE)
        starProg.use()
        GLES20.glUniformMatrix4fv(starProg.u("uVP"), 1, false, skyVp, 0)
        GLES20.glUniform1f(starProg.u("uTime"), timeSec)
        GLES20.glUniform1f(starProg.u("uPixelScale"), density)
        val aStar = starProg.a("aStar")
        starBuf.position(0)
        GLES20.glVertexAttribPointer(aStar, 4, GLES20.GL_FLOAT, false, 16, starBuf)
        GLES20.glEnableVertexAttribArray(aStar)
        GLES20.glDrawArrays(GLES20.GL_POINTS, 0, STAR_COUNT)
        GLES20.glDisableVertexAttribArray(aStar)

        // Планеты (непрозрачные)
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glDepthMask(true)
        drawPlanet(-22f, 9f, -45f, 7f, 0.95f, 0.45f, 0.25f)
        drawPlanet(30f, 14f, -60f, 4f, 0.30f, 0.60f, 1.00f)

        // Неоновая сетка пола и потолка (аддитивно, прокрутка навстречу)
        GLES20.glDepthMask(false)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE)
        GLES20.glLineWidth(2.5f)
        gridProg.use()
        GLES20.glUniformMatrix4fv(gridProg.u("uVP"), 1, false, vp, 0)
        GLES20.glUniform1f(gridProg.u("uOffset"), (timeSec * 0.8f) % 1f)
        GLES20.glUniform1f(gridProg.u("uFade"), 38f)
        val aPos = gridProg.a("aPosition")
        gridBuf.position(0)
        GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, 12, gridBuf)
        GLES20.glEnableVertexAttribArray(aPos)

        GLES20.glUniform1f(gridProg.u("uY"), GRID_Y)
        GLES20.glUniform3f(gridProg.u("uColor"), 0.0f, 0.95f, 1.0f)
        GLES20.glDrawArrays(GLES20.GL_LINES, 0, gridVertexCount)

        GLES20.glUniform1f(gridProg.u("uY"), 5f)
        GLES20.glUniform3f(gridProg.u("uColor"), 0.75f, 0.10f, 0.60f)
        GLES20.glDrawArrays(GLES20.GL_LINES, 0, gridVertexCount)

        GLES20.glDisableVertexAttribArray(aPos)
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glDepthMask(true)
    }

    private fun drawPlanet(x: Float, y: Float, z: Float, r: Float, cr: Float, cg: Float, cb: Float) {
        litProg.use()
        Matrix.setIdentityM(model, 0)
        Matrix.translateM(model, 0, x, y, z)
        Matrix.scaleM(model, 0, r, r, r)
        Matrix.multiplyMM(mvp, 0, vp, 0, model, 0)
        GLES20.glUniformMatrix4fv(litProg.u("uMVP"), 1, false, mvp, 0)
        GLES20.glUniform3f(litProg.u("uColor"), cr, cg, cb)
        sphere.bind(litProg, true)
        sphere.drawTriangles()
        sphere.unbind(litProg, true)
    }

    // ---- Голограммы и меню (сортировка по глубине, без записи в depth)
    private fun drawHologramsAndMenu() {
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glDepthMask(false)
        var menuDrawn = false
        for (o in sortedObjects) {
            if (!menuDrawn && o.distance < -MENU_Z) {
                drawMenu()
                menuDrawn = true
            }
            drawObject(o)
        }
        if (!menuDrawn) drawMenu()
        GLES20.glDepthMask(true)
        GLES20.glDisable(GLES20.GL_BLEND)
    }

    private fun drawObject(o: HoloObject) {
        val mesh = when (o.shape) {
            0 -> cube
            1 -> pyramid
            else -> octahedron
        }
        val c = o.color
        val s = o.scale

        Matrix.setIdentityM(model, 0)
        Matrix.translateM(model, 0, o.x, o.y, o.z)
        Matrix.rotateM(model, 0, o.yaw, 0f, 1f, 0f)
        Matrix.rotateM(model, 0, 20f, 1f, 0f, 0f)
        Matrix.scaleM(model, 0, s, s, s)
        Matrix.multiplyMM(mvp, 0, vp, 0, model, 0)

        // Полупрозрачные грани
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        holoProg.use()
        GLES20.glUniformMatrix4fv(holoProg.u("uMVP"), 1, false, mvp, 0)
        GLES20.glUniformMatrix4fv(holoProg.u("uModel"), 1, false, model, 0)
        GLES20.glUniform3f(holoProg.u("uColor"), c[0], c[1], c[2])
        GLES20.glUniform3f(holoProg.u("uEyePos"), 0f, 0f, 0f)
        GLES20.glUniform1f(holoProg.u("uTime"), timeSec)
        GLES20.glUniform1f(holoProg.u("uHover"), o.hover)
        mesh.bind(holoProg, true)
        mesh.drawTriangles()
        mesh.unbind(holoProg, true)

        // Яркие рёбра
        flatProg.use()
        GLES20.glUniformMatrix4fv(flatProg.u("uMVP"), 1, false, mvp, 0)
        GLES20.glUniform4f(flatProg.u("uColor"), c[0] * 1.3f, c[1] * 1.3f, c[2] * 1.3f, 0.95f)
        GLES20.glLineWidth(2.5f)
        mesh.bind(flatProg, false)
        mesh.drawLines()
        mesh.unbind(flatProg, false)
    }

    private fun drawMenu() {
        GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA) // premultiplied alpha
        labelProg.use()
        drawLabelQuad(panelLabel, 0f, MENU_Y, MENU_Z, MENU_W, MENU_H, 1f)
        for (b in buttons) {
            val hovered = b.interactive && gaze.current === b
            val k = if (hovered) 1.07f else 1f
            val tint = if (hovered) 1.5f else 1f
            drawLabelQuad(b.label, b.cx, MENU_Y + b.cy, MENU_Z + 0.01f, b.w * k, b.h * k, tint)
        }
    }

    private fun drawLabelQuad(label: TextLabel, x: Float, y: Float, z: Float, w: Float, h: Float, tint: Float) {
        Matrix.setIdentityM(model, 0)
        Matrix.translateM(model, 0, x, y, z)
        Matrix.scaleM(model, 0, w, h, 1f)
        Matrix.multiplyMM(mvp, 0, vp, 0, model, 0)
        GLES20.glUniformMatrix4fv(labelProg.u("uMVP"), 1, false, mvp, 0)
        GLES20.glUniform4f(labelProg.u("uTint"), tint, tint, tint, 1f)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, label.textureId)
        GLES20.glUniform1i(labelProg.u("uTex"), 0)
        val pos = labelProg.a("aPosition")
        val uv = labelProg.a("aTexCoord")
        labelQuad.position(0)
        GLES20.glVertexAttribPointer(pos, 3, GLES20.GL_FLOAT, false, 20, labelQuad)
        GLES20.glEnableVertexAttribArray(pos)
        labelQuad.position(3)
        GLES20.glVertexAttribPointer(uv, 2, GLES20.GL_FLOAT, false, 20, labelQuad)
        GLES20.glEnableVertexAttribArray(uv)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(pos)
        GLES20.glDisableVertexAttribArray(uv)
    }

    // ---- Прицел + круговой индикатор dwell (в центре КАЖДОГО глаза)
    private fun drawReticle(centerNdcX: Float, vpW: Int) {
        val aspect = vpW.toFloat() / height
        Matrix.orthoM(ortho, 0, -aspect, aspect, -1f, 1f, -1f, 1f)
        Matrix.setIdentityM(tmp, 0)
        Matrix.translateM(tmp, 0, centerNdcX * aspect, 0f, 0f)
        Matrix.multiplyMM(mvp, 0, ortho, 0, tmp, 0)

        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        flatProg.use()
        GLES20.glUniformMatrix4fv(flatProg.u("uMVP"), 1, false, mvp, 0)
        val aPos = flatProg.a("aPosition")
        GLES20.glEnableVertexAttribArray(aPos)

        val onTarget = gaze.current != null

        // Центральная точка
        if (onTarget) {
            GLES20.glUniform4f(flatProg.u("uColor"), 0.3f, 1f, 0.7f, 1f)
        } else {
            GLES20.glUniform4f(flatProg.u("uColor"), 1f, 1f, 1f, 0.9f)
        }
        dotBuf.position(0)
        GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, 12, dotBuf)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_FAN, 0, RING_SEGMENTS + 2)

        // Фоновое кольцо
        ringBuf.position(0)
        GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, 12, ringBuf)
        GLES20.glUniform4f(flatProg.u("uColor"), 1f, 1f, 1f, if (onTarget) 0.45f else 0.25f)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, (RING_SEGMENTS + 1) * 2)

        // Заполняющееся кольцо
        val p = gaze.progress
        if (p > 0f) {
            val k = ceil(p * RING_SEGMENTS).toInt().coerceIn(1, RING_SEGMENTS)
            GLES20.glUniform4f(flatProg.u("uColor"), 0.2f, 1f, 0.9f, 0.95f)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, (k + 1) * 2)
        }

        GLES20.glDisableVertexAttribArray(aPos)
        GLES20.glDisable(GLES20.GL_BLEND)
    }
}
