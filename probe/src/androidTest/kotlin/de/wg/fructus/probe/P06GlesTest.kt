// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.probe

import android.opengl.GLES30
import androidx.test.ext.junit.runners.AndroidJUnit4
import de.wg.fructus.probe.ProbeLog.Outcome
import de.wg.fructus.probe.ProbeTestSupport.record
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/** P06: GL_MAX_TEXTURE_SIZE, rendering into RGBA16F and a 4096 x 4096 RGBA16F target. */
@RunWith(AndroidJUnit4::class)
class P06GlesTest {
    private val vertexShader = """
        #version 300 es
        void main() {
            vec2 p = vec2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2));
            gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);
        }
    """.trimIndent()

    private val fragmentShader = """
        #version 300 es
        precision highp float;
        out vec4 color;
        void main() {
            color = vec4(2.5, -0.25, 0.123, 1.0);
        }
    """.trimIndent()

    @Test
    fun measure() {
        try {
            EglOffscreen().use { measureInContext() }
        } catch (e: Throwable) {
            record("P06", Outcome.BLOCKED, mapOf("error" to e.javaClass.simpleName))
        }
    }

    private fun measureInContext() {
        val ints = IntArray(1)
        GLES30.glGetIntegerv(GLES30.GL_MAX_TEXTURE_SIZE, ints, 0)
        val maxTexture = ints[0]
        GLES30.glGetIntegerv(GLES30.GL_MAX_RENDERBUFFER_SIZE, ints, 0)
        val maxRenderbuffer = ints[0]
        val extensions = GLES30.glGetString(GLES30.GL_EXTENSIONS).orEmpty().split(' ')

        val fbo = halfFloatTarget(64)
        val fboComplete = fbo.complete
        var values = FloatArray(4)
        if (fboComplete) {
            val program = program()
            GLES30.glUseProgram(program)
            GLES30.glViewport(0, 0, 64, 64)
            GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
            val buffer = ByteBuffer.allocateDirect(16).order(ByteOrder.nativeOrder()).asFloatBuffer()
            GLES30.glReadPixels(32, 32, 1, 1, GLES30.GL_RGBA, GLES30.GL_FLOAT, buffer)
            buffer.get(values)
            GLES30.glDeleteProgram(program)
        }
        val glError = GLES30.glGetError()
        val valuesOk = fboComplete && glError == GLES30.GL_NO_ERROR &&
            abs(values[0] - 2.5f) <= 2.5f * 1e-3f &&
            abs(values[1] + 0.25f) <= 1e-3f &&
            abs(values[2] - 0.123f) <= 1e-3f
        fbo.delete()

        val big = halfFloatTarget(4096)
        val bigComplete = big.complete
        big.delete()

        val detail = mapOf(
            "gl_version" to GLES30.glGetString(GLES30.GL_VERSION),
            "renderer" to GLES30.glGetString(GLES30.GL_RENDERER),
            "max_texture_size" to maxTexture,
            "max_renderbuffer_size" to maxRenderbuffer,
            "ext_color_buffer_float" to ("GL_EXT_color_buffer_float" in extensions),
            "ext_color_buffer_half_float" to ("GL_EXT_color_buffer_half_float" in extensions),
            "fbo_complete" to fboComplete,
            "read_values" to values.take(3).map { it.toString() },
            "values_ok" to valuesOk,
            "big_fbo_complete" to bigComplete,
        )
        val ok = fboComplete && valuesOk && bigComplete
        record("P06", if (ok) Outcome.VERIFIED else Outcome.REFUTED, detail)
    }

    private class Target(val texture: Int, val framebuffer: Int, val complete: Boolean) {
        fun delete() {
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
            GLES30.glDeleteFramebuffers(1, intArrayOf(framebuffer), 0)
            GLES30.glDeleteTextures(1, intArrayOf(texture), 0)
        }
    }

    private fun halfFloatTarget(size: Int): Target {
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        val texture = ids[0]
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture)
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA16F, size, size, 0, GLES30.GL_RGBA, GLES30.GL_HALF_FLOAT, null)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_NEAREST)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_NEAREST)
        GLES30.glGenFramebuffers(1, ids, 0)
        val framebuffer = ids[0]
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, framebuffer)
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, texture, 0)
        val complete = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER) == GLES30.GL_FRAMEBUFFER_COMPLETE
        return Target(texture, framebuffer, complete)
    }

    private fun program(): Int {
        val program = GLES30.glCreateProgram()
        GLES30.glAttachShader(program, shader(GLES30.GL_VERTEX_SHADER, vertexShader))
        GLES30.glAttachShader(program, shader(GLES30.GL_FRAGMENT_SHADER, fragmentShader))
        GLES30.glLinkProgram(program)
        val status = IntArray(1)
        GLES30.glGetProgramiv(program, GLES30.GL_LINK_STATUS, status, 0)
        check(status[0] == GLES30.GL_TRUE) { "program link failed" }
        return program
    }

    private fun shader(type: Int, source: String): Int {
        val shader = GLES30.glCreateShader(type)
        GLES30.glShaderSource(shader, source)
        GLES30.glCompileShader(shader)
        val status = IntArray(1)
        GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, status, 0)
        check(status[0] == GLES30.GL_TRUE) { "shader compile failed" }
        return shader
    }
}
