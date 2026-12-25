package app.sideout

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import app.sideout.data.MatchStore
import app.sideout.ui.SideoutApp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val store = MatchStore(filesDir)
        val buzzer = Buzzer(this)
        val prefs = getSharedPreferences("sideout", Context.MODE_PRIVATE)
        setContent { SideoutApp(store, buzzer, prefs) }
    }
}
