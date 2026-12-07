package lab.printix.ivrit

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Speech.init(this)
        Updater.check(this, quiet = true)
        setContent { IvritTheme { App() } }
    }
}

/** Окно «В словарь иврита»: выделенный текст из любого приложения или «Поделиться». */
class AddWordActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Speech.init(this)
        val text = (intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)
            ?: intent.getCharSequenceExtra(Intent.EXTRA_TEXT) ?: "").toString().trim().take(200)
        setContent {
            IvritTheme {
                Column(Modifier.fillMaxWidth().padding(8.dp).clip(RoundedCornerShape(22.dp)).background(Pal.Card).padding(16.dp)) {
                    AddWordPanel(text, "из другого приложения", autoLookup = true, onSaved = { })
                    TextButton(onClick = { finish() }, modifier = Modifier.align(androidx.compose.ui.Alignment.End)) { Text("Закрыть") }
                }
            }
        }
    }
}
