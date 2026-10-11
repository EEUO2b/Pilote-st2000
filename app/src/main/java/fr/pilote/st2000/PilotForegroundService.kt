package fr.pilote.st2000

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModelProvider

/**
 * Service de premier plan pour le « mode permanent » (Réglages → Développeur) : maintient la
 * connexion à la passerelle et le pont Garmin actifs même quand l'appli est fermée (écran éteint,
 * appli balayée hors des récents). La notification visible en permanence n'est pas un choix de
 * présentation mais une contrainte d'Android pour tout service de premier plan — elle sert aussi de
 * confirmation que la montre reste reliée en arrière-plan, comme demandé.
 *
 * Ce service ne contient aucune logique de connexion à lui : il récupère la MÊME instance de
 * AutopilotViewModel que MainActivity (via le ViewModelStore de PiloteApp, scopé à l'application,
 * pas à l'écran) et se contente de la garder vivante. Voir PiloteApp.kt.
 */
class PilotForegroundService : Service() {

    override fun onCreate() {
        super.onCreate()
        // Force la création de AutopilotViewModel si elle n'existe pas encore (cas où le service
        // démarre avant que MainActivity n'ait été ouverte une première fois dans ce process).
        ViewModelProvider(
            application as PiloteApp,
            ViewModelProvider.AndroidViewModelFactory.getInstance(application),
        )[AutopilotViewModel::class.java]
        startForegroundWithNotification()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundWithNotification()
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startForegroundWithNotification() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Pilote ST2000 — mode permanent", NotificationManager.IMPORTANCE_LOW),
            )
        }
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Pilote ST2000")
            .setContentText("En cours de fonctionnement")
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
        ServiceCompat.startForeground(this, NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
    }

    companion object {
        private const val CHANNEL_ID = "pilot_permanent"
        private const val NOTIF_ID = 1001

        fun start(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, PilotForegroundService::class.java))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, PilotForegroundService::class.java))
        }
    }
}
