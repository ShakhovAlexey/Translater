package lab.printix.watranslate

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableIntStateOf

class MainActivity : ComponentActivity() {
    /** Bumped on every resume so screens re-read permissions and data. */
    private val tick = mutableIntStateOf(0)
    private val tab = mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        tab.intValue = intent.getIntExtra("tab", 0)
        Notifier.ensureChannels(this)
        DigestMaker.schedule(this)
        Updater.check(this, quiet = true)
        setContent { WaTheme { App(tick.intValue, tab) { tick.intValue++ } } }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        if (intent.hasExtra("tab")) tab.intValue = intent.getIntExtra("tab", 0)
    }

    override fun onResume() {
        super.onResume()
        tick.intValue++
    }
}
