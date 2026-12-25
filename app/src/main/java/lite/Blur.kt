package lite
import ai.onnxruntime.*
import android.accessibilityservice.AccessibilityService
import android.graphics.*
import android.os.*
import android.view.*
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlin.math.ceil
import java.nio.FloatBuffer
import java.util.concurrent.Executors

private var W = 256
private var H = 576

class Blur : AccessibilityService() {
    private val work = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val env = OrtEnvironment.getEnvironment()
    private lateinit var net: OrtSession
    private lateinit var view: Boxes
    @Volatile private var last = IntArray(0)
    @Volatile private var running = true
    @Volatile private var detecting = false
    private val loop = Runnable { tick() }

    companion object { @Volatile var on = false; @Volatile var dump = "" }
    private fun locked() = getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked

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
        on = true
        tick()
    }

    private fun next(ms: Long) { if (running) { main.removeCallbacks(loop); main.postDelayed(loop, ms) } }

    private fun clear() { last = IntArray(0); view.show(emptyList()) }

    private fun tick() {
        val p = prefs()
        val root = rootInActiveWindow
        val pkg = root?.packageName?.toString()
        var mode = p.getInt("app:$pkg", 0) // 0 default, 1 off, 2 detect, 3 pictures
        if (mode == 0) mode = if (p.getInt("other", 0) == 0) 2 else 1
        detecting = false
        if (root == null || pkg == packageName || mode == 1 || locked() || p.getBoolean("paused", false) ||
            !getSystemService(PowerManager::class.java).isInteractive) { clear(); return next(600) }
        val area = Rect().also { root.getBoundsInScreen(it) }
        if (mode == 3) return cover(root, area, false)
        detecting = true
        val wait = longArrayOf(340, 600, 1200)[p.getInt("speed", 0)]
        val start = SystemClock.uptimeMillis()
        takeScreenshotOfWindow(root.windowId, work, object : TakeScreenshotCallback {
            override fun onSuccess(s: ScreenshotResult) {
                try { analyse(s, area) } finally { next(maxOf(30, wait - (SystemClock.uptimeMillis() - start))) }
            }
            override fun onFailure(e: Int) {
                val secure = p.getInt("secure2", 0)
                if (e == ERROR_TAKE_SCREENSHOT_SECURE_WINDOW && secure != 0) cover(root, area, secure == 2)
                else {
                    if (e != ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT) main.post { clear() }
                    next(400)
                }
            }
        })
    }

    // Covers picture views by position only; used where the screen is not (or cannot be) captured.
    private fun cover(root: AccessibilityNodeInfo, area: Rect, wholeIfNone: Boolean) = work.execute {
        val found = ArrayList<RectF>()
        val smallest = 28 * resources.displayMetrics.density
        var budget = 800
        var secret = root.packageName == "com.android.systemui" // fingerprint and PIN prompts
        val digits = HashSet<Char>()
        val info = StringBuilder("${root.packageName}\n")
        fun walk(n: AccessibilityNodeInfo) {
            if (budget-- <= 0 || !n.isVisibleToUser) return
            if (n.isPassword) secret = true
            val id = n.viewIdResourceName?.substringAfter('/')?.lowercase() ?: ""
            val name = "${n.className} $id".lowercase()
            if (listOf("fingerprint", "biometric", "passcode", "password", "keypad", "numpad", "pinpad", "pin_pad",
                    "pin_entry", "pinentry", "lockpattern", "lock_pattern", "unlock", "credential").any { it in name }) secret = true
            val label = (n.text ?: n.contentDescription)?.toString()
            if (label != null && label.length == 1 && label[0] in '1'..'9') digits.add(label[0])
            val r = Rect().also { n.getBoundsInScreen(it) }
            info.append("${n.className?.toString()?.substringAfterLast('.')} $id ${r.toShortString()} ${n.childCount}\n")
            val picture = n.childCount == 0 && !name.contains("button") &&
                listOf("image", "photo", "avatar", "picture", "thumb").any { it in name }
            // Small square profile pictures are often reported as buttons or wrappers.
            val avatar = r.width() <= smallest * 3 && kotlin.math.abs(r.width() - r.height()) <= r.width() / 5 &&
                listOf("photo", "avatar", "picture", "pfp", "profile", "contact_selector").any { it in id }
            if ((picture || avatar) && r.width() >= smallest && r.height() >= smallest) found.add(RectF(r))
            for (i in 0 until n.childCount) n.getChild(i)?.let { walk(it) }
        }
        walk(root)
        if (found.isEmpty() && wholeIfNone) found.add(RectF(area))
        if (secret || digits.size == 9) found.clear() // never cover a verification screen
        dump = info.toString()
        last = IntArray(0)
        main.post { view.show(found) }
        next(250)
    }

    private fun analyse(s: ScreenshotResult, area: Rect) {
        val buffer = s.hardwareBuffer
        val wide = area.width() > area.height()
        W = if (wide) 576 else 256; H = if (wide) 256 else 576
        val soft = Bitmap.wrapHardwareBuffer(buffer, s.colorSpace)!!.copy(Bitmap.Config.ARGB_8888, false)
        buffer.close()
        val small = Bitmap.createScaledBitmap(soft, W, H, true)
        val px = IntArray(W * H).also { small.getPixels(it, 0, W, 0, 0, W, H) }
        if (px.contentEquals(last)) return
        last = px
        val found = detect(px).map { RectF(
            area.left + it.left * area.width() / W, area.top + it.top * area.height() / H,
            area.left + it.right * area.width() / W, area.top + it.bottom * area.height() / H) }
        val tiny = Bitmap.createScaledBitmap(small, W / 10, H / 10, true)
        main.post { view.show(found, tiny, area) }
    }

    private fun detect(px: IntArray): List<RectF> {
        val n = W * H
        val sens = floatArrayOf(0.25f, 0.15f, 0.4f)[prefs().getInt("sens", 0)]
        val grow = floatArrayOf(0.54f, 0.5f, 0.65f)[prefs().getInt("size", 0)]
        val f = FloatArray(n * 3)
        for (i in 0 until n) {
            val p = px[i]
            f[i] = (p shr 16 and 255) / 255f; f[n + i] = (p shr 8 and 255) / 255f; f[2 * n + i] = (p and 255) / 255f
        }
        // Boxes are opaque and one colour, so overlaps need no de-duplication.
        val found = ArrayList<RectF>()
        OnnxTensor.createTensor(env, FloatBuffer.wrap(f), longArrayOf(1, 3, H.toLong(), W.toLong())).use { t ->
            net.run(mapOf("images" to t)).use { res ->
                @Suppress("UNCHECKED_CAST")
                val o = (res[0].value as Array<Array<FloatArray>>)[0]
                for (i in o[0].indices) {
                    if (o[4][i] < sens) continue
                    val x = o[0][i]; val y = o[1][i]; val w = o[2][i] * grow; val h = o[3][i] * grow
                    found.add(RectF(x - w, y - h, x + w, y + h))
                }
            }
        }
        return found
    }

    override fun onAccessibilityEvent(e: AccessibilityEvent) {
        if (!::view.isInitialized) return
        if (e.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED) {
            val dx = e.scrollDeltaX; val dy = e.scrollDeltaY
            if (dx == -1 && dy == -1) return
            view.shift(dx, dy); last = IntArray(0)
            if (detecting && dy != 0 && prefs().getInt("strip", 0) == 1) e.source?.let { n ->
                val q = Rect(); n.getBoundsInScreen(q)
                val r = RectF(q)
                if (dy > 0) r.top = maxOf(r.top, r.bottom - dy) else r.bottom = minOf(r.bottom, r.top - dy)
                view.add(r)
            }
        } else if (locked()) view.show(emptyList())
        else if (e.packageName != packageName) last = IntArray(0)
    }
    override fun onInterrupt() {}
    override fun onDestroy() { on = false; running = false; main.removeCallbacksAndMessages(null); super.onDestroy() }

    private class Boxes(c: android.content.Context) : View(c) {
        private var boxes = emptyList<RectF>()
        private var tiny: Bitmap? = null
        private val area = RectF()
        private val paint = Paint().apply { isFilterBitmap = false }
        // Stand-in mosaic for protected screens, where there are no pixels to pixelate.
        private val noise = Bitmap.createBitmap(IntArray(36) { val v = 50 + it * 37 % 90; Color.rgb(v, v, v) }, 6, 6, Bitmap.Config.ARGB_8888)
        fun show(b: List<RectF>, t: Bitmap? = null, a: Rect? = null) { boxes = b; tiny = t; a?.let { area.set(it) }; invalidate() }
        fun add(r: RectF) { boxes = boxes + r; invalidate() }
        fun shift(dx: Int, dy: Int) { boxes.forEach { it.offset(-dx.toFloat(), -dy.toFloat()) }; invalidate() }
        override fun onDraw(c: Canvas) {
            val at = IntArray(2).also { getLocationOnScreen(it) }
            c.translate(-at[0].toFloat(), -at[1].toFloat())
            val style = context.prefs().getInt("style", 0)
            paint.color = intArrayOf(Color.rgb(60, 60, 60), Color.BLACK, Color.WHITE, Color.rgb(60, 60, 60))[style]
            val t = tiny
            for (b in boxes) {
                c.drawRect(b, paint)
                if (style == 3 && t == null) c.drawBitmap(noise, null, b, paint)
                if (style == 3 && t != null) {
                    val sx = t.width / area.width(); val sy = t.height / area.height()
                    c.drawBitmap(t, Rect(((b.left - area.left) * sx).toInt(), ((b.top - area.top) * sy).toInt(),
                        ceil((b.right - area.left) * sx).toInt(), ceil((b.bottom - area.top) * sy).toInt()), b, paint)
                }
            }
        }
    }
}
