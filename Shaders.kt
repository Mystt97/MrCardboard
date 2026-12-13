package com.example.mrvr.render

/** Все GLSL ES 1.00 шейдеры (OpenGL ES 2.0). */
object Shaders {

    // ---------- Камера (external OES texture) ----------
    // Прямоугольник центрируется на оптическом центре линзы (uQuadCenterX) и масштабируется (uQuadHalf).
    val CAMERA_VS = """
        attribute vec2 aPos;
        uniform mat4 uUvMatrix;
        uniform float uQuadCenterX;
        uniform vec2 uQuadHalf;
        varying vec2 vUv;
        void main() {
            vec2 uv = aPos * 0.5 + 0.5;
            vUv = (uUvMatrix * vec4(uv, 0.0, 1.0)).xy;
            gl_Position = vec4(uQuadCenterX + aPos.x * uQuadHalf.x, aPos.y * uQuadHalf.y, 0.0, 1.0);
        }
    """.trimIndent()

    val CAMERA_FS = """
        #extension GL_OES_EGL_image_external : require
        precision mediump float;
        uniform samplerExternalOES uTex;
        varying vec2 vUv;
        void main() {
            gl_FragColor = texture2D(uTex, vUv);
        }
    """.trimIndent()

    // ---------- Небо (VR): градиент + туманность ----------
    val SKY_VS = """
        attribute vec3 aPosition;
        uniform mat4 uVP;
        varying vec3 vDir;
        void main() {
            vDir = aPosition;
            vec4 p = uVP * vec4(aPosition * 50.0, 1.0);
            gl_Position = p.xyww;
        }
    """.trimIndent()

    val SKY_FS = """
        precision mediump float;
        varying vec3 vDir;
        uniform float uTime;
        void main() {
            vec3 d = normalize(vDir);
            float h = d.y;
            vec3 horizonCol = vec3(0.60, 0.06, 0.65);
            vec3 midCol = vec3(0.05, 0.02, 0.20);
            vec3 topCol = vec3(0.0, 0.0, 0.03);
            vec3 col = mix(horizonCol, midCol, smoothstep(0.0, 0.30, h));
            col = mix(col, topCol, smoothstep(0.25, 0.95, h));
            float below = 1.0 - smoothstep(-0.6, 0.0, h);
            col = mix(col, vec3(0.02, 0.0, 0.08), below * 0.85);
            float n = sin(d.x * 5.0 + 0.1 * uTime) * sin(d.z * 4.0 - 0.07 * uTime) * sin(d.y * 6.0 + 1.0);
            col += vec3(0.12, 0.04, 0.22) * max(n, 0.0) * smoothstep(0.0, 0.4, h);
            gl_FragColor = vec4(col, 1.0);
        }
    """.trimIndent()

    // ---------- Звёзды ----------
    val STAR_VS = """
        attribute vec4 aStar;
        uniform mat4 uVP;
        uniform float uTime;
        uniform float uPixelScale;
        varying float vTwinkle;
        void main() {
            vTwinkle = 0.65 + 0.35 * sin(uTime * 2.0 + aStar.x * 0.37 + aStar.z * 0.11);
            vec4 p = uVP * vec4(aStar.xyz, 1.0);
            gl_Position = p.xyww;
            gl_PointSize = aStar.w * uPixelScale;
        }
    """.trimIndent()

    val STAR_FS = """
        precision mediump float;
        varying float vTwinkle;
        void main() {
            float d = length(gl_PointCoord - vec2(0.5));
            float a = smoothstep(0.5, 0.0, d);
            gl_FragColor = vec4(vec3(0.8, 0.9, 1.0) * vTwinkle, a);
        }
    """.trimIndent()

    // ---------- Неоновая сетка ----------
    val GRID_VS = """
        attribute vec3 aPosition;
        uniform mat4 uVP;
        uniform float uOffset;
        uniform float uY;
        varying float vDist;
        void main() {
            vec3 p = aPosition;
            p.z += uOffset;
            p.y = uY;
            vDist = length(p.xz);
            gl_Position = uVP * vec4(p, 1.0);
        }
    """.trimIndent()

    val GRID_FS = """
        precision mediump float;
        uniform vec3 uColor;
        uniform float uFade;
        varying float vDist;
        void main() {
            float a = clamp(1.0 - vDist / uFade, 0.0, 1.0);
            a = a * a;
            gl_FragColor = vec4(uColor * (0.35 + 0.65 * a), a);
        }
    """.trimIndent()

    // ---------- Плоский цвет (прицел, рёбра голограмм) ----------
    val FLAT_VS = """
        attribute vec3 aPosition;
        uniform mat4 uMVP;
        void main() {
            gl_Position = uMVP * vec4(aPosition, 1.0);
        }
    """.trimIndent()

    val FLAT_FS = """
        precision mediump float;
        uniform vec4 uColor;
        void main() {
            gl_FragColor = uColor;
        }
    """.trimIndent()

    // ---------- Освещённая сфера (планеты) ----------
    val LIT_VS = """
        attribute vec3 aPosition;
        attribute vec3 aNormal;
        uniform mat4 uMVP;
        varying vec3 vN;
        void main() {
            vN = aNormal;
            gl_Position = uMVP * vec4(aPosition, 1.0);
        }
    """.trimIndent()

    val LIT_FS = """
        precision mediump float;
        uniform vec3 uColor;
        varying vec3 vN;
        void main() {
            vec3 L = normalize(vec3(0.7, 0.5, 0.5));
            float l = max(dot(normalize(vN), L), 0.0);
            vec3 c = uColor * (0.07 + 0.93 * l);
            gl_FragColor = vec4(c, 1.0);
        }
    """.trimIndent()

    // ---------- Голограмма: френель + бегущие линии ----------
    val HOLO_VS = """
        attribute vec3 aPosition;
        attribute vec3 aNormal;
        uniform mat4 uMVP;
        uniform mat4 uModel;
        varying vec3 vPosW;
        varying vec3 vNormalW;
        void main() {
            vec4 w = uModel * vec4(aPosition, 1.0);
            vPosW = w.xyz;
            vNormalW = (uModel * vec4(aNormal, 0.0)).xyz;
            gl_Position = uMVP * vec4(aPosition, 1.0);
        }
    """.trimIndent()

    val HOLO_FS = """
        precision mediump float;
        uniform vec3 uColor;
        uniform vec3 uEyePos;
        uniform float uTime;
        uniform float uHover;
        varying vec3 vPosW;
        varying vec3 vNormalW;
        void main() {
            vec3 n = normalize(vNormalW);
            vec3 v = normalize(uEyePos - vPosW);
            float fres = pow(1.0 - abs(dot(n, v)), 2.0);
            float scan = 0.5 + 0.5 * sin(vPosW.y * 60.0 - uTime * 4.0);
            float a = 0.22 + 0.55 * fres + 0.12 * scan + 0.25 * uHover;
            vec3 col = uColor * (0.7 + 0.8 * fres + 0.4 * uHover);
            gl_FragColor = vec4(col, clamp(a, 0.0, 0.95));
        }
    """.trimIndent()

    // ---------- Текстурированный квад (кнопки/панель меню) ----------
    val LABEL_VS = """
        attribute vec3 aPosition;
        attribute vec2 aTexCoord;
        uniform mat4 uMVP;
        varying vec2 vUv;
        void main() {
            vUv = aTexCoord;
            gl_Position = uMVP * vec4(aPosition, 1.0);
        }
    """.trimIndent()

    // Текстура из Bitmap — premultiplied alpha
    val LABEL_FS = """
        precision mediump float;
        uniform sampler2D uTex;
        uniform vec4 uTint;
        varying vec2 vUv;
        void main() {
            vec4 c = texture2D(uTex, vUv);
            gl_FragColor = vec4(c.rgb * uTint.rgb, c.a) * uTint.a;
        }
    """.trimIndent()
}
