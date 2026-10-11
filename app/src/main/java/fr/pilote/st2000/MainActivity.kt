package fr.pilote.st2000

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.ViewModelProvider

class MainActivity : ComponentActivity() {

    // Scopé à l'application (PiloteApp), pas à cet écran : voir PiloteApp.kt. C'est la même
    // instance que récupère PilotForegroundService pour le mode permanent — se fermer et rouvrir
    // l'appli ne recrée donc jamais une deuxième connexion à la passerelle.
    private val vm: AutopilotViewModel by lazy {
        ViewModelProvider(
            application as PiloteApp,
            ViewModelProvider.AndroidViewModelFactory.getInstance(application),
        )[AutopilotViewModel::class.java]
    }

    override fun onStart() {
        super.onStart()
        vm.setForeground(true)
    }

    override fun onStop() {
        super.onStop()
        vm.setForeground(false)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // L'écran reste allumé tant que l'appli est au premier plan (cockpit).
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent {
            val theme by vm.themeMode.collectAsState()
            AutopilotTheme(theme) {
                AutopilotScreen(vm)
            }
        }
    }
}
