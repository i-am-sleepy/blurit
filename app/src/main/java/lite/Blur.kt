package lite
import ai.onnxruntime.*
import android.accessibilityservice.AccessibilityService
import android.graphics.*
import android.os.*
import android.view.*
import android.view.accessibility.AccessibilityEvent
import java.nio.FloatBuffer
import java.util.concurrent.Executors

private const val W = 256
private const val H = 576

class Blur : AccessibilityService() {
    private val work = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val env = OrtEnvironment.getEnvironment()
    private lateinit var net: OrtSession
    private lateinit var view: Boxes
    private var last = IntArray(0)
    @Volatile private var running = true

    override fun onServiceConnected() {
        val o = OrtSession.SessionOptions().apply { setIntraOpNumThreads(3) }
        net = env.createSession(assets.open("det.onnx").readBytes(), o)
        view = Boxes(this)
        getSystemService(WindowManager::class.java).addView(view, WindowManager.LayoutParams(-1, -1,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT).apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                fitInsetsTypes = 0
            })
        tick()
    }

    private fun next(ms: Long) { if (running) main.postDelayed(::tick, ms) }

    private fun tick() {
        val root = rootInActiveWindow
        if (root == null || !getSystemService(PowerManager::class.java).isInteractive) {
            view.show(emptyList()); last = IntArray(0); return next(700)
        }
        val area = Rect().also { root.getBoundsInScreen(it) }
        val start = SystemClock.uptimeMillis()
        takeScreenshotOfWindow(root.windowId, work, object : TakeScreenshotCallback {
            override fun onSuccess(s: ScreenshotResult) {
                try {
                    val hw = Bitmap.wrapHardwareBuffer(s.hardwareBuffer, s.colorSpace)!!
                    val soft = hw.copy(Bitmap.Config.ARGB_8888, false)
                    val small = Bitmap.createScaledBitmap(soft, W, H, true)
                    val px = IntArray(W * H).also { small.getPixels(it, 0, W, 0, 0, W, H) }
                    s.hardwareBuffer.close()
                    if (!px.contentEquals(last)) {
                        last = px
                        val found = detect(px).map { RectF(
                            area.left + it.left * area.width() / W, area.top + it.top * area.height() / H,
                            area.left + it.right * area.width() / W, area.top + it.bottom * area.height() / H) }
                        main.post { view.show(found) }
                    }
                } finally { next(maxOf(30, 340 - (SystemClock.uptimeMillis() - start))) }
            }
            override fun onFailure(e: Int) = next(400)
        })
    }

    private class Det(val r: RectF, val score: Float, val male: Boolean)

    private fun detect(px: IntArray): List<RectF> {
        val n = W * H
        val f = FloatArray(n * 3)
        for (i in 0 until n) {
            val p = px[i]
            f[i] = (p shr 16 and 255) / 255f; f[n + i] = (p shr 8 and 255) / 255f; f[2 * n + i] = (p and 255) / 255f
        }
        val all = ArrayList<Det>()
        OnnxTensor.createTensor(env, FloatBuffer.wrap(f), longArrayOf(1, 3, H.toLong(), W.toLong())).use { t ->
            net.run(mapOf("images" to t)).use { res ->
                @Suppress("UNCHECKED_CAST")
                val o = (res[0].value as Array<Array<FloatArray>>)[0]
                for (i in o[0].indices) {
                    val fem = maxOf(o[5][i], o[6][i])
                    val man = maxOf(o[7][i], o[8][i])
                    val s = maxOf(o[4][i], fem, man)
                    if (s < 0.18f) continue
                    val x = o[0][i]; val y = o[1][i]; val w = o[2][i] / 2; val h = o[3][i] / 2
                    all.add(Det(RectF(x - w, y - h, x + w, y + h), s, man > 0.3f && man > fem * 2))
                }
            }
        }
        all.sortByDescending { it.score }
        val kept = ArrayList<Det>()
        for (d in all) if (kept.none { iou(it.r, d.r) > 0.5f }) kept.add(d)
        return kept.filter { !it.male }.map { it.r }
    }

    private fun iou(a: RectF, b: RectF): Float {
        val i = maxOf(0f, minOf(a.right, b.right) - maxOf(a.left, b.left)) *
            maxOf(0f, minOf(a.bottom, b.bottom) - maxOf(a.top, b.top))
        return i / (a.width() * a.height() + b.width() * b.height() - i)
    }

    override fun onAccessibilityEvent(e: AccessibilityEvent) {
        if (!::view.isInitialized) return
        if (e.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED) view.shift(e.scrollDeltaX, e.scrollDeltaY)
        else if (e.packageName != packageName) last = IntArray(0)
    }
    override fun onInterrupt() {}
    override fun onDestroy() { running = false; main.removeCallbacksAndMessages(null); super.onDestroy() }

    private class Boxes(c: android.content.Context) : View(c) {
        private var boxes = emptyList<RectF>()
        private val paint = Paint().apply { color = Color.rgb(60, 60, 60) }
        fun show(b: List<RectF>) { boxes = b; invalidate() }
        fun shift(dx: Int, dy: Int) {
            if (dx == -1 && dy == -1) return
            boxes.forEach { it.offset(-dx.toFloat(), -dy.toFloat()) }; invalidate()
        }
        override fun onDraw(c: Canvas) {
            val at = IntArray(2).also { getLocationOnScreen(it) }
            boxes.forEach { c.drawRect(it.left - at[0], it.top - at[1], it.right - at[0], it.bottom - at[1], paint) }
        }
    }
}
