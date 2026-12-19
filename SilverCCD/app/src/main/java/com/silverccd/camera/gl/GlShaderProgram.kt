package com.silverccd.camera.gl

import android.content.Context
import android.opengl.GLES30
import androidx.annotation.RawRes

class GlShaderProgram(
    context: Context,
    @RawRes vertexResId: Int,
    @RawRes fragmentResId: Int,
    fragmentDefines: List<String> = emptyList()
) {
    val programId: Int
    private val uniformCache = HashMap<String, Int>()

    init {
        val vertSrc = context.resources.openRawResource(vertexResId).bufferedReader().use { it.readText() }
        val rawFragSrc = context.resources.openRawResource(fragmentResId).bufferedReader().use { it.readText() }
        val fragSrc = injectDefines(rawFragSrc, fragmentDefines)

        val vs = compileShader(GLES30.GL_VERTEX_SHADER, vertSrc)
        val fs = compileShader(GLES30.GL_FRAGMENT_SHADER, fragSrc)
        val prog = GLES30.glCreateProgram()
        GLES30.glAttachShader(prog, vs)
        GLES30.glAttachShader(prog, fs)
        GLES30.glLinkProgram(prog)

        val linkStatus = IntArray(1)
        GLES30.glGetProgramiv(prog, GLES30.GL_LINK_STATUS, linkStatus, 0)
        if (linkStatus[0] == 0) {
            val log = GLES30.glGetProgramInfoLog(prog)
            GLES30.glDeleteProgram(prog)
            GLES30.glDeleteShader(vs)
            GLES30.glDeleteShader(fs)
            error("GL program link failed: $log")
        }
        GLES30.glDeleteShader(vs)
        GLES30.glDeleteShader(fs)
        programId = prog
    }

    fun use() {
        GLES30.glUseProgram(programId)
    }

    fun uniformLocation(name: String): Int {
        return uniformCache.getOrPut(name) {
            GLES30.glGetUniformLocation(programId, name)
        }
    }

    fun setInt(name: String, value: Int) {
        val loc = uniformLocation(name)
        if (loc >= 0) GLES30.glUniform1i(loc, value)
    }

    fun setFloat(name: String, value: Float) {
        val loc = uniformLocation(name)
        if (loc >= 0) GLES30.glUniform1f(loc, value)
    }

    fun setVec2(name: String, x: Float, y: Float) {
        val loc = uniformLocation(name)
        if (loc >= 0) GLES30.glUniform2f(loc, x, y)
    }

    fun setVec3(name: String, x: Float, y: Float, z: Float) {
        val loc = uniformLocation(name)
        if (loc >= 0) GLES30.glUniform3f(loc, x, y, z)
    }

    fun setVec4(name: String, x: Float, y: Float, z: Float, w: Float) {
        val loc = uniformLocation(name)
        if (loc >= 0) GLES30.glUniform4f(loc, x, y, z, w)
    }

    fun setMat3(name: String, values: FloatArray) {
        val loc = uniformLocation(name)
        if (loc >= 0) GLES30.glUniformMatrix3fv(loc, 1, false, values, 0)
    }

    fun setMat4(name: String, values: FloatArray) {
        val loc = uniformLocation(name)
        if (loc >= 0) GLES30.glUniformMatrix4fv(loc, 1, false, values, 0)
    }

    fun setIntArray(name: String, values: IntArray) {
        val loc = uniformLocation(name)
        if (loc >= 0) GLES30.glUniform1iv(loc, values.size, values, 0)
    }

    fun release() {
        GLES30.glDeleteProgram(programId)
        uniformCache.clear()
    }

    private fun injectDefines(source: String, defines: List<String>): String {
        if (defines.isEmpty()) return source
        val lines = source.lines()
        if (lines.isEmpty()) return source
        val header = lines.first()
        val defineBlock = defines.joinToString("\n") { "#define $it" }
        val rest = lines.drop(1).joinToString("\n")
        return "$header\n$defineBlock\n$rest"
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES30.glCreateShader(type)
        GLES30.glShaderSource(shader, source)
        GLES30.glCompileShader(shader)
        val compiled = IntArray(1)
        GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, compiled, 0)
        if (compiled[0] == 0) {
            val log = GLES30.glGetShaderInfoLog(shader)
            GLES30.glDeleteShader(shader)
            error("Shader compile failed ($type): $log")
        }
        return shader
    }
}
