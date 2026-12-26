package lite
import android.app.*
import android.content.*
import android.graphics.drawable.Icon
import android.os.Bundle
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.text.SpannableString
import android.text.style.RelativeSizeSpan
import android.util.TypedValue
import android.widget.*

fun Context.prefs(): SharedPreferences = getSharedPreferences("s", Context.MODE_PRIVATE)

class Main : Activity() {
    private lateinit var list: LinearLayout
    private val p by lazy { prefs() }
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), dp(32)) }

    override fun onResume() { super.onResume(); build() }

    private fun build() {
        list = column()
        val paused = p.getBoolean("paused", false)
        row(if (!Blur.on) "○  Blurit is off" else if (paused) "❚❚  Paused" else "●  Blurit is running",
            if (!Blur.on) "Tap, then enable Blurit in Accessibility" else if (paused) "Tap to resume" else "Tap to pause") {
            if (!Blur.on) startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            else { p.edit().putBoolean("paused", !paused).apply(); build() }
        }
        header("Look")
        choice("Style", "style", "Grey", "Black", "White", "Pixelate")
        choice("Box size", "size", "Normal", "Tight", "Large")
        header("Detection")
        choice("Model", "model", "Standard", "Faster (smaller input)", "Lightest (YOLOX-Nano)")
        row("Last detection took ${Blur.ms} ms", "Use an app, come back and compare. Tap to refresh") { build() }
        choice("Sensitivity", "sens", "Normal", "High", "Low")
        choice("Check speed", "speed", "Fast", "Balanced", "Battery saver")
        choice("Cover new area while scrolling", "strip", "Off", "On")
        header("Apps")
        row("Per-app settings", "Choose what happens in each app") { apps() }
        choice("Apps set to Default", "other", "Detect people", "Off")
        choice("Protected screens in those apps", "secure2", "Leave alone", "Cover pictures", "Cover whole screen if no pictures found")
        header("Tools")
        row("Add Quick Settings tile", "Pause from the notification shade") {
            getSystemService(StatusBarManager::class.java).requestAddTileService(ComponentName(this, PauseTile::class.java),
                "Blurit", Icon.createWithResource(this, R.drawable.tile), mainExecutor) {}
        }
        row("Copy screen info", "For reporting a wrongly covered or missed spot") {
            getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("screen", Blur.note + "\n" + Blur.dump))
        }
        setContentView(ScrollView(this).apply { fitsSystemWindows = true; addView(list) })
    }

    private fun two(title: String, sub: String) =
        SpannableString("$title\n$sub").apply { setSpan(RelativeSizeSpan(0.8f), title.length, length, 0) }

    private fun row(title: String, sub: String, into: LinearLayout = list, act: () -> Unit): TextView {
        val v = TextView(this)
        v.text = two(title, sub); v.textSize = 17f; v.setPadding(0, dp(12), 0, dp(12))
        val bg = TypedValue(); theme.resolveAttribute(android.R.attr.selectableItemBackground, bg, true)
        v.setBackgroundResource(bg.resourceId)
        v.setOnClickListener { act() }
        into.addView(v)
        return v
    }

    private fun header(t: String) {
        list.addView(TextView(this).apply { text = t.uppercase(); textSize = 13f; alpha = 0.6f; setPadding(0, dp(20), 0, 0) })
    }

    private fun choice(label: String, key: String, vararg options: String, into: LinearLayout = list): TextView {
        lateinit var v: TextView
        v = row(label, options[p.getInt(key, 0)], into) {
            AlertDialog.Builder(this).setTitle(label)
                .setSingleChoiceItems(arrayOf<CharSequence>(*options), p.getInt(key, 0)) { d, i ->
                    p.edit().putInt(key, i).apply(); v.text = two(label, options[i]); d.dismiss()
                }.show()
        }
        return v
    }

    private fun apps() {
        val pm = packageManager
        val box = column()
        pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .distinctBy { it.activityInfo.packageName }.filter { it.activityInfo.packageName != packageName }
            .map { it to it.loadLabel(pm).toString() }
            .sortedWith(compareBy({ p.getInt("app:${it.first.activityInfo.packageName}", 0) == 0 }, { it.second.lowercase() }))
            .forEach { (info, name) ->
                val v = choice(name, "app:${info.activityInfo.packageName}", "Default", "Off", "Detect people", "Cover all pictures", into = box)
                v.setCompoundDrawablesRelative(info.loadIcon(pm).apply { setBounds(0, 0, dp(36), dp(36)) }, null, null, null)
                v.compoundDrawablePadding = dp(14)
            }
        AlertDialog.Builder(this).setTitle("Per-app settings").setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Done", null).show()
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
        val paused = prefs().getBoolean("paused", false)
        t.state = if (Blur.on && !paused) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        t.subtitle = if (!Blur.on) "Service off" else if (paused) "Paused" else "On"
        t.updateTile()
    }
}
