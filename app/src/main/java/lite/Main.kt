package lite
import android.app.*
import android.content.*
import android.graphics.drawable.Icon
import android.os.Bundle
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.*

fun Context.prefs(): SharedPreferences = getSharedPreferences("s", Context.MODE_PRIVATE)

class Main : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val p = prefs()
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(32, 32, 32, 32) }
        fun button(t: String, act: (Button) -> Unit) {
            list.addView(Button(this).also { v -> v.text = t; v.isAllCaps = false; v.setOnClickListener { act(v) } })
        }
        fun choice(label: String, key: String, vararg options: String) {
            fun cap() = "$label: ${options[p.getInt(key, 0)]}"
            button(cap()) { p.edit().putInt(key, (p.getInt(key, 0) + 1) % options.size).apply(); it.text = cap() }
        }
        button("Turn on in Accessibility") { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        button("Add Quick Settings tile") {
            getSystemService(StatusBarManager::class.java).requestAddTileService(ComponentName(this, PauseTile::class.java),
                "Blurit", Icon.createWithResource(this, R.drawable.tile), mainExecutor) {}
        }
        button("Copy screen info") {
            getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("screen", Blur.dump))
        }
        choice("Other apps", "other", "Detect people", "Off")
        choice("Sensitivity", "sens", "Normal", "High", "Low")
        choice("Box size", "size", "Normal", "Tight", "Large")
        choice("Style", "style", "Grey", "Black", "White", "Pixelate")
        choice("Check speed", "speed", "Fast", "Balanced", "Battery saver")
        choice("Cover new area while scrolling", "strip", "Off", "On")
        choice("Protected screens (other apps)", "secure2", "Leave alone", "Cover pictures", "Cover whole screen if no pictures found")
        list.addView(TextView(this).apply { text = "Per app (tap to change)"; textSize = 18f })
        packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { it.activityInfo.packageName to it.loadLabel(packageManager).toString() }
            .distinctBy { it.first }.filter { it.first != packageName }.sortedBy { it.second.lowercase() }
            .forEach { (pkg, name) -> choice(name, "app:$pkg", "Default", "Off", "Detect people", "Cover all pictures") }
        setContentView(ScrollView(this).apply { fitsSystemWindows = true; addView(list) })
    }
}

class PauseTile : TileService() {
    override fun onStartListening() = draw()
    override fun onClick() {
        if (!Blur.on) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0,
                Intent(this, Main::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE))
            return
        }
        prefs().edit().putBoolean("paused", !prefs().getBoolean("paused", false)).apply()
        draw()
    }
    private fun draw() {
        val t = qsTile ?: return
        t.state = if (Blur.on && !prefs().getBoolean("paused", false)) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        t.updateTile()
    }
}
