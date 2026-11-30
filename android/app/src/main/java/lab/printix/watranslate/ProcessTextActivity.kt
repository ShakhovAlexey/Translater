package lab.printix.watranslate

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/** "Перевести иврит ↔ русский" in the text selection menu. */
class ProcessTextActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val text = intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()?.trim()
        if (text.isNullOrEmpty()) { finish(); return }

        val pad = (16 * resources.displayMetrics.density).toInt()
        val out = TextView(this).apply { textSize = 17f; this.text = "Перевожу…"; setTextIsSelectable(true) }
        val copy = Button(this).apply { this.text = "Копировать"; isAllCaps = false; isEnabled = false }
        val close = Button(this).apply { this.text = "Закрыть"; isAllCaps = false; setOnClickListener { finish() } }
        val row = LinearLayout(this).apply { addView(copy); addView(close) }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            addView(TextView(this@ProcessTextActivity).apply { this.text = text; textSize = 14f; alpha = 0.6f })
            addView(out)
            addView(row)
        })

        Store.io.execute {
            val r = try { Claude.auto(this, text) } catch (e: TranslateException) { "Ошибка: ${e.message}" }
            Handler(Looper.getMainLooper()).post {
                out.text = r
                copy.isEnabled = true
                copy.setOnClickListener {
                    getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("перевод", r))
                    Toast.makeText(this, "Скопировано", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
}
