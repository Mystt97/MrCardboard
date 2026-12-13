package com.example.mrvr.render

import android.opengl.GLES20
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.ShortBuffer
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

fun floatBufferOf(a: FloatArray): FloatBuffer =
    ByteBuffer.allocateDirect(a.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
        put(a)
        position(0)
    }

fun shortBufferOf(a: ShortArray): ShortBuffer =
    ByteBuffer.allocateDirect(a.size * 2).order(ByteOrder.nativeOrder()).asShortBuffer().apply {
        put(a)
        position(0)
    }

/**
 * Меш: интерлив [x y z nx ny nz], индексы треугольников и индексы рёбер (для wireframe).
 * Данные лежат в direct-буферах и подаются как client-side arrays (ES 2.0).
 */
class Mesh private constructor(verts: FloatArray, tris: ShortArray, lines: ShortArray) {

    private val vertexBuf = floatBufferOf(verts)
    private val triBuf = shortBufferOf(tris)
    private val lineBuf = shortBufferOf(lines)
    private val triCount = tris.size
    private val lineCount = lines.size

    fun bind(p: ShaderProgram, withNormal: Boolean) {
        val pos = p.a("aPosition")
        vertexBuf.position(0)
        GLES20.glVertexAttribPointer(pos, 3, GLES20.GL_FLOAT, false, STRIDE, vertexBuf)
        GLES20.glEnableVertexAttribArray(pos)
        if (withNormal) {
            val nrm = p.a("aNormal")
            vertexBuf.position(3)
            GLES20.glVertexAttribPointer(nrm, 3, GLES20.GL_FLOAT, false, STRIDE, vertexBuf)
            GLES20.glEnableVertexAttribArray(nrm)
        }
    }

    fun unbind(p: ShaderProgram, withNormal: Boolean) {
        GLES20.glDisableVertexAttribArray(p.a("aPosition"))
        if (withNormal) GLES20.glDisableVertexAttribArray(p.a("aNormal"))
    }

    fun drawTriangles() {
        triBuf.position(0)
        GLES20.glDrawElements(GLES20.GL_TRIANGLES, triCount, GLES20.GL_UNSIGNED_SHORT, triBuf)
    }

    fun drawLines() {
        if (lineCount == 0) return
        lineBuf.position(0)
        GLES20.glDrawElements(GLES20.GL_LINES, lineCount, GLES20.GL_UNSIGNED_SHORT, lineBuf)
    }

    companion object {
        private const val STRIDE = 24

        /** Меш из полигонов (плоское затенение). Нормали ориентируются наружу от начала координат. */
        fun fromPolygons(polys: List<List<FloatArray>>): Mesh {
            val total = polys.sumOf { it.size }
            val verts = FloatArray(total * 6)
            val tris = ArrayList<Short>()
            val lines = ArrayList<Short>()
            var base = 0
            for (poly in polys) {
                val a = poly[0]
                val b = poly[1]
                val c = poly[2]
                var nx = (b[1] - a[1]) * (c[2] - a[2]) - (b[2] - a[2]) * (c[1] - a[1])
                var ny = (b[2] - a[2]) * (c[0] - a[0]) - (b[0] - a[0]) * (c[2] - a[2])
                var nz = (b[0] - a[0]) * (c[1] - a[1]) - (b[1] - a[1]) * (c[0] - a[0])
                val len = sqrt(nx * nx + ny * ny + nz * nz)
                nx /= len; ny /= len; nz /= len
                // Начало координат внутри тела -> нормаль грани должна смотреть от него
                if (nx * a[0] + ny * a[1] + nz * a[2] < 0f) {
                    nx = -nx; ny = -ny; nz = -nz
                }
                for (i in poly.indices) {
                    val o = (base + i) * 6
                    verts[o] = poly[i][0]
                    verts[o + 1] = poly[i][1]
                    verts[o + 2] = poly[i][2]
                    verts[o + 3] = nx
                    verts[o + 4] = ny
                    verts[o + 5] = nz
                }
                for (i in 1 until poly.size - 1) {
                    tris.add(base.toShort())
                    tris.add((base + i).toShort())
                    tris.add((base + i + 1).toShort())
                }
                for (i in poly.indices) {
                    lines.add((base + i).toShort())
                    lines.add((base + (i + 1) % poly.size).toShort())
                }
                base += poly.size
            }
            return Mesh(verts, tris.toShortArray(), lines.toShortArray())
        }

        private fun v(x: Float, y: Float, z: Float) = floatArrayOf(x, y, z)

        fun cube(): Mesh {
            fun p(x: Int, y: Int, z: Int) = v(x - 0.5f, y - 0.5f, z - 0.5f)
            return fromPolygons(
                listOf(
                    listOf(p(1, 0, 0), p(1, 1, 0), p(1, 1, 1), p(1, 0, 1)), // +X
                    listOf(p(0, 0, 0), p(0, 0, 1), p(0, 1, 1), p(0, 1, 0)), // -X
                    listOf(p(0, 1, 0), p(0, 1, 1), p(1, 1, 1), p(1, 1, 0)), // +Y
                    listOf(p(0, 0, 0), p(1, 0, 0), p(1, 0, 1), p(0, 0, 1)), // -Y
                    listOf(p(0, 0, 1), p(1, 0, 1), p(1, 1, 1), p(0, 1, 1)), // +Z
                    listOf(p(0, 0, 0), p(0, 1, 0), p(1, 1, 0), p(1, 0, 0))  // -Z
                )
            )
        }

        fun pyramid(): Mesh {
            val apex = v(0f, 0.65f, 0f)
            val b0 = v(-0.5f, -0.35f, -0.5f)
            val b1 = v(0.5f, -0.35f, -0.5f)
            val b2 = v(0.5f, -0.35f, 0.5f)
            val b3 = v(-0.5f, -0.35f, 0.5f)
            return fromPolygons(
                listOf(
                    listOf(b0, b1, b2, b3),
                    listOf(b0, b1, apex),
                    listOf(b1, b2, apex),
                    listOf(b2, b3, apex),
                    listOf(b3, b0, apex)
                )
            )
        }

        fun octahedron(): Mesh {
            val r = 0.7f
            val px = v(r, 0f, 0f); val nx = v(-r, 0f, 0f)
            val py = v(0f, r, 0f); val ny = v(0f, -r, 0f)
            val pz = v(0f, 0f, r); val nz = v(0f, 0f, -r)
            return fromPolygons(
                listOf(
                    listOf(px, py, pz), listOf(py, nx, pz), listOf(nx, ny, pz), listOf(ny, px, pz),
                    listOf(py, px, nz), listOf(nx, py, nz), listOf(ny, nx, nz), listOf(px, ny, nz)
                )
            )
        }

        /** Единичная UV-сфера с гладкими нормалями (небо, планеты). */
        fun uvSphere(stacks: Int, slices: Int): Mesh {
            val verts = FloatArray((stacks + 1) * (slices + 1) * 6)
            var o = 0
            for (i in 0..stacks) {
                val phi = Math.PI * i / stacks
                for (j in 0..slices) {
                    val theta = 2.0 * Math.PI * j / slices
                    val x = (sin(phi) * cos(theta)).toFloat()
                    val y = cos(phi).toFloat()
                    val z = (sin(phi) * sin(theta)).toFloat()
                    verts[o++] = x; verts[o++] = y; verts[o++] = z
                    verts[o++] = x; verts[o++] = y; verts[o++] = z
                }
            }
            val tris = ArrayList<Short>()
            for (i in 0 until stacks) {
                for (j in 0 until slices) {
                    val a = i * (slices + 1) + j
                    val b = a + slices + 1
                    tris.add(a.toShort()); tris.add(b.toShort()); tris.add((a + 1).toShort())
                    tris.add((a + 1).toShort()); tris.add(b.toShort()); tris.add((b + 1).toShort())
                }
            }
            return Mesh(verts, tris.toShortArray(), ShortArray(0))
        }
    }
}
