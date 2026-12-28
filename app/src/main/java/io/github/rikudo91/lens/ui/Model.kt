package io.github.rikudo91.lens.ui

import android.annotation.SuppressLint
import android.content.Context
import android.opengl.GLES20.*
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import io.github.rikudo91.lens.core.Mesh
import io.github.rikudo91.lens.tr
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.sqrt

@Composable fun Model(m: Mesh) {
    var view by remember { mutableStateOf<ModelView?>(null) }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { view?.onPause() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { view?.onResume() }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant)) {
        AndroidView({ ModelView(it, m).also { v -> view = v } }, Modifier.weight(1f).fillMaxWidth())
        val b = m.box; fun d(i: Int) = "%.1f".format(b[i + 3] - b[i])
        Text(tr("Size: {0} × {1} × {2}", d(0), d(1), d(2)) + "   " + tr("Triangles: {0}", m.triangles) + "\n" + tr("Drag to turn, pinch to zoom."), Modifier.padding(14.dp, 8.dp).align(Alignment.CenterHorizontally), style = MaterialTheme.typography.bodySmall)
    }
}

@SuppressLint("ViewConstructor")
private class ModelView(c: Context, m: Mesh) : GLSurfaceView(c) {
    private val scene = Scene(m); private var x = 0f; private var y = 0f
    private val pinch = ScaleGestureDetector(c, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean { scene.zoom = (scene.zoom * d.scaleFactor).coerceIn(.3f, 12f); requestRender(); return true }
    })
    init { setEGLContextClientVersion(2); setEGLConfigChooser(8, 8, 8, 8, 16, 0); setRenderer(scene); renderMode = RENDERMODE_WHEN_DIRTY }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        pinch.onTouchEvent(e)
        if (e.actionMasked == MotionEvent.ACTION_MOVE && e.pointerCount == 1 && !pinch.isInProgress) {
            scene.turn = scene.turn + (e.x - x) * .4f; scene.tilt = (scene.tilt + (e.y - y) * .4f).coerceIn(-180f, 180f); requestRender()
        }
        // After a pinch the remaining finger may sit elsewhere; start from there without a jump.
        val k = if (e.actionMasked == MotionEvent.ACTION_POINTER_UP && e.actionIndex == 0) 1 else 0
        x = e.getX(k); y = e.getY(k)
        return true
    }
}

private class Scene(private val m: Mesh) : GLSurfaceView.Renderer {
    @Volatile var turn = 35f; @Volatile var tilt = -60f; @Volatile var zoom = 1f
    private var prog = 0; private var buf = 0; private var ratio = 1f
    private val centre = FloatArray(3) { (m.box[it] + m.box[it + 3]) / 2 }
    private val radius = (0..2).map { (m.box[it + 3] - m.box[it]) / 2 }.let { sqrt(it[0] * it[0] + it[1] * it[1] + it[2] * it[2]) }.coerceAtLeast(1e-6f)

    override fun onSurfaceCreated(g: GL10?, c: EGLConfig?) {
        fun shader(t: Int, s: String) = glCreateShader(t).also { glShaderSource(it, s); glCompileShader(it) }
        prog = glCreateProgram()
        glAttachShader(prog, shader(GL_VERTEX_SHADER, "uniform mat4 mvp;uniform mat4 mv;attribute vec3 p;attribute vec3 n;varying vec3 v;void main(){gl_Position=mvp*vec4(p,1.);v=(mv*vec4(n,0.)).xyz;}"))
        // Both sides are lit, because many downloaded models have faces turned inside out.
        glAttachShader(prog, shader(GL_FRAGMENT_SHADER, "precision mediump float;varying vec3 v;void main(){vec3 n=normalize(v);float a=abs(dot(n,normalize(vec3(.35,.55,.8))));float b=abs(n.z);gl_FragColor=vec4(vec3(.36,.68,.64)*(.25+.55*a+.25*b),1.);}"))
        glLinkProgram(prog)
        val b = IntArray(1); glGenBuffers(1, b, 0); buf = b[0]; glBindBuffer(GL_ARRAY_BUFFER, buf)
        glBufferData(GL_ARRAY_BUFFER, m.triangles * 72, null, GL_STATIC_DRAW)
        // Positions with one flat normal per triangle, uploaded in pieces to spare memory.
        val step = 20000; val part = ByteBuffer.allocateDirect(step * 72).order(ByteOrder.nativeOrder()); val a = m.xyz
        for (from in 0 until m.triangles step step) {
            part.clear(); val f = part.asFloatBuffer(); val to = minOf(from + step, m.triangles)
            for (t in from until to) {
                val i = t * 9
                val ux = a[i + 3] - a[i]; val uy = a[i + 4] - a[i + 1]; val uz = a[i + 5] - a[i + 2]; val wx = a[i + 6] - a[i]; val wy = a[i + 7] - a[i + 1]; val wz = a[i + 8] - a[i + 2]
                var nx = uy * wz - uz * wy; var ny = uz * wx - ux * wz; var nz = ux * wy - uy * wx
                val l = sqrt(nx * nx + ny * ny + nz * nz); if (l > 0) { nx /= l; ny /= l; nz /= l } else nz = 1f
                for (k in 0..2) { for (x in 0..2) f.put((a[i + k * 3 + x] - centre[x]) / radius); f.put(nx); f.put(ny); f.put(nz) }
            }
            glBufferSubData(GL_ARRAY_BUFFER, from * 72, (to - from) * 72, part)
        }
        glEnable(GL_DEPTH_TEST); glClearColor(.93f, .95f, .945f, 1f)
    }
    override fun onSurfaceChanged(g: GL10?, w: Int, h: Int) { glViewport(0, 0, w, h); ratio = w.toFloat() / h }
    override fun onDrawFrame(g: GL10?) {
        glClear(GL_COLOR_BUFFER_BIT or GL_DEPTH_BUFFER_BIT)
        val p = FloatArray(16); val mv = FloatArray(16); val all = FloatArray(16); val s = 1.1f / zoom
        val w = if (ratio > 1) s * ratio else s; val h = if (ratio > 1) s else s / ratio
        Matrix.orthoM(p, 0, -w, w, -h, h, -10f, 10f)
        Matrix.setIdentityM(mv, 0); Matrix.rotateM(mv, 0, tilt, 1f, 0f, 0f); Matrix.rotateM(mv, 0, turn, 0f, 0f, 1f)
        Matrix.multiplyMM(all, 0, p, 0, mv, 0)
        glUseProgram(prog)
        glUniformMatrix4fv(glGetUniformLocation(prog, "mvp"), 1, false, all, 0); glUniformMatrix4fv(glGetUniformLocation(prog, "mv"), 1, false, mv, 0)
        glBindBuffer(GL_ARRAY_BUFFER, buf)
        for ((n, o) in listOf("p" to 0, "n" to 12)) { val l = glGetAttribLocation(prog, n); glEnableVertexAttribArray(l); glVertexAttribPointer(l, 3, GL_FLOAT, false, 24, o) }
        glDrawArrays(GL_TRIANGLES, 0, m.triangles * 3)
    }
}
