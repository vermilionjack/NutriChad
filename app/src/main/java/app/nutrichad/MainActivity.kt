package app.nutrichad

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val store = (application as NutriApp).store
        (application as NutriApp).scheduleToday()
        val files = Files(contentResolver,store)
        fun asset(name: String) = assets.open("$name.json").bufferedReader().use { it.readText() }
        val themes = Themes(asset("AMOLED"),asset("Gruvbox"))
        setContent { App(store,files,themes,(application as NutriApp).providers) }
    }
}
