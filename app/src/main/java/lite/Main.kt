package lite
import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
class Main : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        setContentView(Button(this).apply {
            text = "Turn Blurit Lite on/off in Accessibility"
            setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        })
    }
}
