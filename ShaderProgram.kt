package com.example.mrvr.render

import android.opengl.GLES20

/** Компиляция/линковка GLSL-программы + кэш локаций uniform/attribute. */
class ShaderProgram(vertexSrc: String, fragmentSrc: String) {

    val id: Int
    private val uniformCache = HashMap<String, Int>()
    private val attribCache = HashMap<String, Int>()

    init {
        val vs = compile(GLES20.GL_VERTEX_SHADER, vertexSrc)
        val fs = compile(GLES20.GL_FRAGMENT_SHADER, fragmentSrc)
        val program = GLES20.glCreateProgram()
        GLES20.glAttachShader(program, vs)
        GLES20.glAttachShader(program, fs)
        GLES20.glLinkProgram(program)
        val status = IntArray(1)
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, status, 0)
        if (status[0] == 0) {
            val log = GLES20.glGetProgramInfoLog(program)
            GLES20.glDeleteProgram(program)
            throw RuntimeException("Program link failed: $log")
        }
        GLES20.glDeleteShader(vs)
        GLES20.glDeleteShader(fs)
        id = program
    }

    fun use() = GLES20.glUseProgram(id)

    fun u(name: String): Int = uniformCache.getOrPut(name) { GLES20.glGetUniformLocation(id, name) }

    fun a(name: String): Int = attribCache.getOrPut(name) { GLES20.glGetAttribLocation(id, name) }

    private fun compile(type: Int, src: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, src)
        GLES20.glCompileShader(shader)
        val status = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            val log = GLES20.glGetShaderInfoLog(shader)
            GLES20.glDeleteShader(shader)
            throw RuntimeException("Shader compile failed: $log\n$src")
        }
        return shader
    }
}
