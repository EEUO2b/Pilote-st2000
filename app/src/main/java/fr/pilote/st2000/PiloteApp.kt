package fr.pilote.st2000

import android.app.Application
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner

/**
 * Application plutôt que simple Activity comme propriétaire du ViewModelStore : AutopilotViewModel
 * (connexion à la passerelle, pont Garmin) doit pouvoir survivre à la fermeture de l'écran quand le
 * mode permanent est actif (Réglages → Développeur), donc son ViewModelStore doit vivre aussi
 * longtemps que le processus, pas seulement que MainActivity.
 *
 * MainActivity et PilotForegroundService récupèrent tous deux la MÊME instance de
 * AutopilotViewModel via ce store (ViewModelProvider ne la recrée pas si elle existe déjà) : il n'y
 * a donc jamais deux connexions en parallèle à la passerelle, juste une connexion qui continue de
 * tourner que l'écran soit ouvert ou non.
 */
class PiloteApp : Application(), ViewModelStoreOwner {

    private val store = ViewModelStore()

    override val viewModelStore: ViewModelStore
        get() = store
}
