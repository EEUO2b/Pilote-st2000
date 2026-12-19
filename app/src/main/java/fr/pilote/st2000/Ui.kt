package fr.pilote.st2000

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.util.Locale

@Composable
fun AutopilotScreen(vm: AutopilotViewModel) {
    val ui by vm.ui.collectAsState()
    val themeMode by vm.themeMode.collectAsState()
    val showLogs by vm.showLogs.collectAsState()
    val showCompass by vm.showCompass.collectAsState()
    val compassScale by vm.compassScale.collectAsState()
    val blockScale by vm.blockScale.collectAsState()
    val devWindSwipe by vm.devWindSwipe.collectAsState()
    val devTackButtons by vm.devTackButtons.collectAsState()
    val garminEnabled by vm.garminEnabled.collectAsState()
    val demo by vm.demo.collectAsState()
    val garminStatus by vm.garminStatus.collectAsState()
    val permanentMode by vm.permanentMode.collectAsState()
    val notificationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        // Sur Android < 13, la permission n'existe pas et granted n'est pas sollicité : le service
        // démarre quand même, la notification s'affichant nativement sans demande préalable.
        vm.setPermanentMode(granted)
    }
    val requestPermanentMode = {
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            vm.setPermanentMode(true)
        }
    }
    val gpsSource by vm.gpsSource.collectAsState()
    val nmea2000 by vm.nmea2000.collectAsState()
    val hullType by vm.hullType.collectAsState()
    val driveType by vm.driveType.collectAsState()
    val locationGranted by vm.locationGranted.collectAsState()
    val locationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        vm.refreshPhoneGps()
    }
    val requestLocation = {
        locationLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
    }
    var settingsPage by remember { mutableStateOf<SettingsPage?>(null) }
    var showJournal by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<PilotCommand?>(null) }
    var pendingTack by remember { mutableStateOf<Boolean?>(null) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1_000)
            now = System.currentTimeMillis()
        }
    }

    val haptic = LocalHapticFeedback.current
    val connected = ui.link == Link.CONNECTED
    val fresh = ui.frame != null && now - ui.lastFrameAt < 5_000
    // En UDP il n'y a pas de connexion : on n'envoie (hors Standby) que si des trames récentes arrivent.
    val linkOk = connected && (ui.protocol == Protocol.TCP || fresh)
    // Les corrections de cap et Track ne dépendent pas du mode lu sur le bus : c'est le pilote qui ignore
    // une touche sans effet (par exemple ±1° en Standby). Elles restent ainsi utilisables sans retour de données.
    val canAdjust = linkOk
    val canTrack = linkOk

    fun fire(cmd: PilotCommand) {
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        vm.send(cmd)
    }

    // Boutons de commande et messages : identiques en portrait et en paysage.
    val controls: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CommandButton("-10°", pal.port, canAdjust, Modifier.weight(1f)) { fire(PilotCommand.MINUS_10) }
                CommandButton("-1°", pal.port, canAdjust, Modifier.weight(1f)) { fire(PilotCommand.MINUS_1) }
                CommandButton("+1°", pal.starboard, canAdjust, Modifier.weight(1f)) { fire(PilotCommand.PLUS_1) }
                CommandButton("+10°", pal.starboard, canAdjust, Modifier.weight(1f)) { fire(PilotCommand.PLUS_10) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                // Standby : jamais de confirmation, c'est l'action de sécurité.
                CommandButton("Standby", pal.standby, connected, Modifier.weight(1f)) { fire(PilotCommand.STANDBY) }
                CommandButton("Auto", pal.auto, linkOk, Modifier.weight(1f)) { pending = PilotCommand.AUTO }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CommandButton("Track", pal.track, canTrack, Modifier.weight(1f)) { pending = PilotCommand.TRACK }
                CommandButton("Wind", pal.wind, linkOk, Modifier.weight(1f)) { pending = PilotCommand.VANE }
            }
            if (devTackButtons) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CommandButton("Vir. gauche", pal.port, linkOk, Modifier.weight(1f)) { pendingTack = true }
                    CommandButton("Vir. droite", pal.starboard, linkOk, Modifier.weight(1f)) { pendingTack = false }
                }
            }
            ui.error?.let { Text(it, color = pal.port, fontSize = 13.sp) }
            if (showLogs) {
                if (connected && ui.frame == null) {
                    Text(
                        "Le pilote ne partage pas son état (aucune trame STALK 84 reçue) : mode et cap visé inconnus. " +
                            "Détail dans Réglages > Développeur > Journal des trames.",
                        color = pal.inkDim,
                        fontSize = 13.sp,
                    )
                }
                if (ui.lastTx.isNotEmpty()) {
                    Text("Dernier envoi : " + ui.lastTx, color = pal.inkDim, fontSize = 13.sp)
                }
            }
        }
    }

    Surface(color = pal.bg, modifier = Modifier.fillMaxSize()) {
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .padding(16.dp),
        ) {
            if (maxWidth > maxHeight) {
                // Paysage : boussole et vitesse à gauche, commandes à droite.
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Header(ui, fresh, onSettings = { settingsPage = SettingsPage.MENU })
                    Row(
                        Modifier.fillMaxWidth().weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        MainInstrumentBlock(
                            ui, fresh, now,
                            landscape = true,
                            showCompass = showCompass,
                            compassScale = compassScale,
                            blockScale = blockScale,
                            devWindSwipe = devWindSwipe,
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                        )
                        Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                            Column(Modifier.verticalScroll(rememberScrollState())) { controls() }
                        }
                    }
                }
            } else {
                // Portrait : tout en colonne.
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Header(ui, fresh, onSettings = { settingsPage = SettingsPage.MENU })
                    MainInstrumentBlock(ui, fresh, now, landscape = false, showCompass = showCompass, compassScale = compassScale, blockScale = blockScale, devWindSwipe = devWindSwipe)
                    controls()
                }
            }
        }
    }

    pending?.let { cmd ->
        val h = ui.frame?.heading
        val message = when (cmd) {
            PilotCommand.AUTO ->
                if (h != null) "Le pilote va tenir le cap actuel, ${h}°. Vérifie que la barre est libre."
                else "Le cap n'est pas reçu : le pilote tiendra le cap qu'il mesure lui-même. Vérifie que la barre est libre."
            PilotCommand.TRACK ->
                "Le pilote va suivre la route vers le waypoint actif. Il faut que le GPS ou le traceur envoie des données de navigation sur le bus SeaTalk, sinon la commande sera ignorée."
            PilotCommand.VANE ->
                "Le pilote va tenir l'angle de vent apparent actuel. Il faut un anémomètre SeaTalk sur le bus. Stabilise d'abord le bateau sur l'angle voulu."
            else -> ""
        }
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text("Engager le mode ${cmd.label} ?") },
            text = { Text(message) },
            confirmButton = {
                TextButton(onClick = {
                    pending = null
                    fire(cmd)
                }) { Text("Engager") }
            },
            dismissButton = { TextButton(onClick = { pending = null }) { Text("Annuler") } },
        )
    }

    pendingTack?.let { toPort ->
        AlertDialog(
            onDismissRequest = { pendingTack = null },
            title = { Text(if (toPort) "Virer à gauche ?" else "Virer à droite ?") },
            text = {
                Text(
                    "Le pilote vire progressivement de 90° " +
                        (if (toPort) "à gauche (bâbord)" else "à droite (tribord)") +
                        ", la même séquence que celle déclenchée depuis la montre Garmin. " +
                        "N'importe quelle autre commande (Standby, ±1°, ±10°…) interrompt le virement.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingTack = null
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    vm.tack(toPort)
                }) { Text("Virer") }
            },
            dismissButton = { TextButton(onClick = { pendingTack = null }) { Text("Annuler") } },
        )
    }

    when (settingsPage) {
        SettingsPage.MENU -> SettingsMenuDialog(
            onOpen = { settingsPage = it },
            onDismiss = { settingsPage = null },
        )
        SettingsPage.APPEARANCE -> AppearanceDialog(
            themeMode = themeMode,
            onTheme = vm::setTheme,
            showCompass = showCompass,
            onShowCompass = vm::setShowCompass,
            compassScale = compassScale,
            onCompassScale = vm::setCompassScale,
            blockScale = blockScale,
            onBlockScale = vm::setBlockScale,
            onBack = { settingsPage = SettingsPage.MENU },
            onDismiss = { settingsPage = null },
        )
        SettingsPage.CONFIG -> ConfigDialog(
            ui = ui,
            gpsSource = gpsSource,
            nmea2000 = nmea2000,
            onNmea2000 = vm::setNmea2000,
            hullType = hullType,
            onHullType = vm::setHullType,
            driveType = driveType,
            onDriveType = vm::setDriveType,
            onGpsSource = { source ->
                vm.setGpsSource(source)
                if (source == GpsSource.PHONE && !locationGranted) requestLocation()
            },
            locationGranted = locationGranted,
            onRequestLocation = { requestLocation() },
            onSave = { host, port, protocol, listenPort ->
                settingsPage = null
                vm.saveSettings(host, port, protocol, listenPort)
            },
            onBack = { settingsPage = SettingsPage.MENU },
            onDismiss = { settingsPage = null },
        )
        SettingsPage.DEVELOPER -> DeveloperDialog(
            devWindSwipe = devWindSwipe,
            onDevWindSwipe = vm::setDevWindSwipe,
            devTackButtons = devTackButtons,
            onDevTackButtons = vm::setDevTackButtons,
            permanentMode = permanentMode,
            onPermanentMode = { enabled -> if (enabled) requestPermanentMode() else vm.setPermanentMode(false) },
            demo = demo,
            onDemo = vm::setDemo,
            showLogs = showLogs,
            onShowLogs = vm::setShowLogs,
            onJournal = {
                settingsPage = null
                showJournal = true
            },
            onBack = { settingsPage = SettingsPage.MENU },
            onDismiss = { settingsPage = null },
        )
        SettingsPage.GARMIN -> GarminDialog(
            enabled = garminEnabled,
            status = garminStatus,
            onEnabled = vm::setGarminEnabled,
            onBack = { settingsPage = SettingsPage.MENU },
            onDismiss = { settingsPage = null },
        )
        null -> Unit
    }

    if (showJournal) {
        JournalDialog(vm, onDismiss = {
            showJournal = false
            settingsPage = SettingsPage.DEVELOPER
        })
    }
}

@Composable
private fun Header(ui: UiState, fresh: Boolean, onSettings: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        val (text, color) = if (ui.demo) {
            "MODE DÉMO · trames simulées, aucune liaison réelle" to pal.standby
        } else when (ui.protocol) {
            Protocol.TCP -> when (ui.link) {
                Link.CONNECTED -> "TCP · connecté à ${ui.host}:${ui.port}" to pal.starboard
                Link.CONNECTING -> "TCP · connexion à ${ui.host}…" to pal.standby
                Link.DISCONNECTED -> "TCP · déconnecté" to pal.port
            }
            Protocol.UDP -> {
                val target = if (ui.host.isBlank()) "émetteur" else "${ui.host}:${ui.port}"
                val label = "UDP · écoute :${ui.listenPort} · envoi vers $target"
                when {
                    ui.link == Link.DISCONNECTED -> label to pal.port
                    fresh -> label to pal.starboard
                    else -> label to pal.standby
                }
            }
        }
        Box(Modifier.size(10.dp).background(color, CircleShape))
        Spacer(Modifier.width(8.dp))
        // « · N2K » : liaison entièrement en binaire NMEA 2000 / SeaTalkNG (ACU-200).
        val n2k = if (ui.nmea2000 && !ui.demo) " · N2K" else ""
        Text(text + n2k, color = pal.inkDim, fontSize = 14.sp, modifier = Modifier.weight(1f))
        TextButton(onClick = onSettings) { Text("Réglages", color = pal.ink) }
    }
}

private data class HeadingInfo(val degrees: Int?, val caption: String)

/** Cap affiché : compas du pilote ou NMEA en priorité, sinon route fond du GPS. */
private fun headingInfo(ui: UiState, now: Long): HeadingInfo {
    val compass = ui.compass
    val g = ui.gps
    val gpsCog = if (g != null && g.fix && now - g.at < 10_000) g.cog else null
    return when {
        compass != null && now - ui.compassAt < 5_000 -> HeadingInfo(compass, ui.compassKind.label)
        gpsCog != null -> HeadingInfo(
            gpsCog,
            if ((g?.sog ?: 0.0) < 1.0) "Route fond GPS (peu fiable à basse vitesse)" else "Route fond GPS",
        )
        else -> HeadingInfo(null, "Aucun cap reçu")
    }
}

/**
 * Bloc principal : la boussole, comme avant. Si l'option développeur « vent en balayage » (réglages
 * → Développeur) est active, ce bloc devient glissable entre la boussole et la rose des vents
 * + vitesse du bateau — le reste de l'écran (contrôle du pilote) ne change pas.
 */
@Composable
private fun MainInstrumentBlock(
    ui: UiState,
    fresh: Boolean,
    now: Long,
    landscape: Boolean,
    showCompass: Boolean,
    compassScale: Float,
    blockScale: Float,
    devWindSwipe: Boolean,
    modifier: Modifier = Modifier,
) {
    if (!devWindSwipe) {
        InstrumentPanel(ui, fresh, now, landscape, showCompass, compassScale, blockScale, modifier)
        return
    }
    val pagerState = rememberPagerState(pageCount = { 2 })
    // Hauteur approximative du bloc (boussole/rose + légende + vitesse) à l'échelle réglée dans Apparence.
    // En mode développeur, cette taille ne s'adapte plus dynamiquement à l'espace disponible en paysage.
    val panelHeight = ((170f * compassScale + 96f) * blockScale + 48f).dp
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxWidth().height(panelHeight),
        ) { page ->
            if (page == 0) {
                // La boussole reste toujours affichée ici, même si « Afficher la boussole » est désactivée
                // dans Apparence, pour que les deux pages gardent la même taille (glissement net).
                InstrumentPanel(ui, fresh, now, landscape, true, compassScale, blockScale, Modifier.fillMaxSize())
            } else {
                WindPanel(ui, now, landscape, compassScale, blockScale, Modifier.fillMaxSize())
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 6.dp)) {
            repeat(2) { i ->
                Box(
                    Modifier
                        .size(6.dp)
                        .background(if (pagerState.currentPage == i) pal.ink else pal.inkDim, CircleShape),
                )
            }
        }
    }
}

/** Boussole et vitesse fond. La couleur de l'anneau reflète le mode du pilote quand il est connu. */
@Composable
private fun InstrumentPanel(
    ui: UiState,
    fresh: Boolean,
    now: Long,
    landscape: Boolean,
    showCompass: Boolean,
    compassScale: Float,
    blockScale: Float,
    modifier: Modifier = Modifier,
) {
    val info = headingInfo(ui, now)
    val ring = when (if (fresh) ui.frame?.mode else null) {
        null -> pal.inkDim
        PilotMode.STANDBY -> pal.standby
        PilotMode.TRACK -> pal.track
        PilotMode.VANE -> pal.wind
        else -> pal.auto
    }
    val g = ui.gps
    val sog = if (g != null && g.fix && now - g.at < 10_000) g.sog else null
    val speedText = sog?.let { String.format(Locale.FRANCE, "%.1f", it) } ?: "–"

    if (landscape) {
        // Paysage : boussole (ou cap en chiffres) à gauche, vitesse et légende à droite.
        BoxWithConstraints(modifier) {
            val pad = 12.dp
            val avail = minOf(maxHeight - pad * 2, (maxWidth - pad * 2) * 0.62f)
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .background(pal.panel, RoundedCornerShape(16.dp))
                    .padding(pad),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (showCompass) {
                    val compassSize = (avail * 0.85f * blockScale * compassScale).coerceAtMost(avail).coerceAtLeast(96.dp)
                    Compass(info.degrees, ring, Modifier.size(compassSize))
                }
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    if (!showCompass) HeadingReadout(info.degrees, ring, Math.round(52f * blockScale))
                    SpeedReadout(speedText, sog != null, Math.round(40f * blockScale))
                    Text(info.caption, color = pal.inkDim, fontSize = (12f * blockScale).sp, textAlign = TextAlign.Center)
                }
            }
        }
    } else {
        Column(
            modifier = modifier
                .fillMaxWidth()
                .background(pal.panel, RoundedCornerShape(16.dp))
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (showCompass) {
                Compass(
                    info.degrees,
                    ring,
                    // widthIn AVANT fillMaxWidth : dans l'autre ordre, fillMaxWidth impose la largeur du parent et le plafond est ignoré.
                    Modifier.widthIn(max = (170f * blockScale * compassScale).dp).fillMaxWidth(),
                )
            } else {
                HeadingReadout(info.degrees, ring, Math.round(72f * blockScale))
            }
            Text(info.caption, color = pal.inkDim, fontSize = (14f * blockScale).sp, textAlign = TextAlign.Center)
            SpeedReadout(speedText, sog != null, Math.round(60f * blockScale))
        }
    }
}

/**
 * Rose des vents et vitesse du bateau, à la même échelle que le bloc boussole. Affichée à la place
 * de la boussole quand l'option développeur « vent en balayage » est active (voir MainInstrumentBlock).
 */
@Composable
private fun WindPanel(
    ui: UiState,
    now: Long,
    landscape: Boolean,
    compassScale: Float,
    blockScale: Float,
    modifier: Modifier = Modifier,
) {
    val wa = ui.windApparent?.takeIf { now - it.at < 8_000 }
    val wt = ui.windTrue?.takeIf { now - it.at < 8_000 }
    val caption = windCaption(wa, wt)
    val g = ui.gps
    val sog = if (g != null && g.fix && now - g.at < 10_000) g.sog else null
    val speedText = sog?.let { String.format(Locale.FRANCE, "%.1f", it) } ?: "–"

    if (landscape) {
        BoxWithConstraints(modifier) {
            val pad = 12.dp
            val avail = minOf(maxHeight - pad * 2, (maxWidth - pad * 2) * 0.62f)
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .background(pal.panel, RoundedCornerShape(16.dp))
                    .padding(pad),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val roseSize = (avail * 0.85f * blockScale * compassScale).coerceAtMost(avail).coerceAtLeast(96.dp)
                WindRose(
                    apparentAngle = wa?.angleDeg,
                    apparentSpeed = wa?.speedKnots,
                    trueAngle = wt?.angleDeg,
                    trueSpeed = wt?.speedKnots,
                    modifier = Modifier.size(roseSize),
                )
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    SpeedReadout(speedText, sog != null, Math.round(40f * blockScale))
                    Text(caption, color = pal.inkDim, fontSize = (12f * blockScale).sp, textAlign = TextAlign.Center)
                }
            }
        }
    } else {
        Column(
            modifier = modifier
                .fillMaxWidth()
                .background(pal.panel, RoundedCornerShape(16.dp))
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            WindRose(
                apparentAngle = wa?.angleDeg,
                apparentSpeed = wa?.speedKnots,
                trueAngle = wt?.angleDeg,
                trueSpeed = wt?.speedKnots,
                modifier = Modifier.widthIn(max = (170f * blockScale * compassScale).dp).fillMaxWidth(),
            )
            Text(caption, color = pal.inkDim, fontSize = (14f * blockScale).sp, textAlign = TextAlign.Center)
            SpeedReadout(speedText, sog != null, Math.round(60f * blockScale))
        }
    }
}

/** Légende courte du vent (angle et vitesse, apparent et réel) affichée sous la rose dans WindPanel. */
private fun windCaption(wa: WindData?, wt: WindData?): String {
    fun fmt(d: WindData?): String? {
        val a = d?.angleDeg
        val s = d?.speedKnots
        return if (a != null && s != null) "$a° " + String.format(Locale.FRANCE, "%.1f nd", s) else null
    }
    val a = fmt(wa)
    val t = fmt(wt)?.let { if (wt?.computed == true) "$it (calc.)" else it }
    return when {
        a == null && t == null -> "Aucun vent reçu"
        t == null -> "Apparent : $a"
        a == null -> "Réel : $t"
        else -> "Apparent $a · Réel $t"
    }
}

/** Cap en grands chiffres, affiché quand la boussole est masquée ; la couleur suit le mode du pilote. */
@Composable
private fun HeadingReadout(degrees: Int?, color: Color, sizeSp: Int) {
    Text(
        if (degrees != null) "$degrees°" else "---°",
        color = color,
        style = TextStyle(fontSize = sizeSp.sp, fontWeight = FontWeight.Light, fontFeatureSettings = "tnum"),
    )
}

@Composable
private fun SpeedReadout(text: String, live: Boolean, sizeSp: Int) {
    Row(verticalAlignment = Alignment.Bottom) {
        Text(
            text,
            color = if (live) pal.ink else pal.inkDim,
            style = TextStyle(fontSize = sizeSp.sp, fontWeight = FontWeight.Light, fontFeatureSettings = "tnum"),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            "nd",
            color = pal.inkDim,
            fontSize = (sizeSp * 0.37f).sp,
            modifier = Modifier.padding(bottom = (sizeSp / 6).dp),
        )
    }
}

/**
 * Boussole à carte tournante : le cap du bateau est toujours en haut, sous le repère fixe,
 * et la rose (N, E, S, O) tourne derrière. Toutes les dimensions sont proportionnelles à la
 * taille disponible (référence : 240 dp), pour que la boussole reste lisible à toute taille.
 */
@Composable
private fun Compass(heading: Int?, ringColor: Color, modifier: Modifier = Modifier) {
    val ink = pal.ink
    val dim = pal.inkDim
    val disc = pal.bg
    val measurer = rememberTextMeasurer()

    // Angle « déroulé » : la rose tourne par le plus court chemin (359° -> 0° ne refait pas un tour complet).
    var unwrapped by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(heading) {
        if (heading != null) {
            val current = ((unwrapped % 360f) + 360f) % 360f
            var delta = heading - current
            if (delta > 180f) delta -= 360f
            if (delta < -180f) delta += 360f
            unwrapped += delta
        }
    }
    val angle by animateFloatAsState(targetValue = unwrapped, animationSpec = tween(400), label = "compass")

    BoxWithConstraints(modifier.aspectRatio(1f), contentAlignment = Alignment.Center) {
        val scale = (minOf(maxWidth, maxHeight).value / 240f).coerceIn(0.5f, 1.2f)
        val cardinalStyle = TextStyle(color = ink, fontSize = (20f * scale).sp, fontWeight = FontWeight.Bold)
        val numberStyle = TextStyle(color = dim, fontSize = (12f * scale).coerceAtLeast(9f).sp)

        Canvas(Modifier.fillMaxSize()) {
            // Convertit une dimension de référence (dp à l'échelle 240 dp) en pixels.
            fun u(v: Float): Float = (v * scale).dp.toPx()

            val c = center
            val r = size.minDimension / 2f - u(14f)
            val cardR = r - u(4f)
            drawCircle(disc, r, c)
            drawCircle(ringColor, r, c, style = Stroke(width = u(4f)))

            // Graduations tous les 10°, plus longues tous les 30°.
            for (a in 0 until 360 step 10) {
                val major = a % 30 == 0
                val len = if (major) u(14f) else u(7f)
                rotate(a - angle, c) {
                    drawLine(
                        color = if (major) ink else dim,
                        start = Offset(c.x, c.y - cardR),
                        end = Offset(c.x, c.y - cardR + len),
                        strokeWidth = if (major) u(2.5f) else u(1.5f),
                    )
                }
            }

            // Lettres et repères numériques tous les 30° (le haut du texte pointe vers l'extérieur).
            for (a in 0 until 360 step 30) {
                val label = when (a) {
                    0 -> "N"
                    90 -> "E"
                    180 -> "S"
                    270 -> "O"
                    else -> a.toString()
                }
                val layout = measurer.measure(text = label, style = if (a % 90 == 0) cardinalStyle else numberStyle)
                rotate(a - angle, c) {
                    drawText(
                        layout,
                        topLeft = Offset(c.x - layout.size.width / 2f, c.y - cardR + u(18f)),
                    )
                }
            }

            // Repère de cap fixe, en haut.
            val marker = Path().apply {
                moveTo(c.x - u(9f), c.y - r - u(12f))
                lineTo(c.x + u(9f), c.y - r - u(12f))
                lineTo(c.x, c.y - r + u(6f))
                close()
            }
            drawPath(marker, ringColor)
        }
        Text(
            if (heading != null) "$heading°" else "---°",
            color = if (heading != null) ink else dim,
            style = TextStyle(fontSize = (46f * scale).sp, fontWeight = FontWeight.Light, fontFeatureSettings = "tnum"),
        )
    }
}

@Composable
private fun CommandButton(
    label: String,
    color: Color,
    enabled: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.height(64.dp),
        shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = color,
            contentColor = pal.onButton,
            disabledContainerColor = pal.panel,
            disabledContentColor = pal.inkDim,
        ),
    ) {
        Text(label, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
    }
}

private enum class SettingsPage { MENU, APPEARANCE, CONFIG, DEVELOPER, GARMIN }

@Composable
private fun SectionTitle(text: String) {
    Text(text, color = pal.ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
}

@Composable
private fun MenuRow(title: String, subtitle: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = pal.ink, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = pal.inkDim, fontSize = 13.sp)
        }
        Text("›", color = pal.inkDim, fontSize = 26.sp)
    }
}

/** Menu principal des réglages : Apparence, Configuration, Développeur. */
@Composable
private fun SettingsMenuDialog(onOpen: (SettingsPage) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Réglages") },
        text = {
            Column {
                MenuRow("Apparence", "Thème, taille du bloc, boussole") { onOpen(SettingsPage.APPEARANCE) }
                HorizontalDivider(color = pal.bar)
                MenuRow("Configuration", "TCP ou UDP, source du GPS") { onOpen(SettingsPage.CONFIG) }
                HorizontalDivider(color = pal.bar)
                MenuRow("Développeur", "Mode démo, trames, fonctions expérimentales") { onOpen(SettingsPage.DEVELOPER) }
                HorizontalDivider(color = pal.bar)
                MenuRow("Montre Garmin", "PiloteWatch sur ta quatix 8") { onOpen(SettingsPage.GARMIN) }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Fermer") } },
    )
}

/** Réglages développeur : mode démo, trames et fonctions expérimentales, désactivées par défaut. */
@Composable
private fun DeveloperDialog(
    devWindSwipe: Boolean,
    onDevWindSwipe: (Boolean) -> Unit,
    devTackButtons: Boolean,
    onDevTackButtons: (Boolean) -> Unit,
    permanentMode: Boolean,
    onPermanentMode: (Boolean) -> Unit,
    demo: Boolean,
    onDemo: (Boolean) -> Unit,
    showLogs: Boolean,
    onShowLogs: (Boolean) -> Unit,
    onJournal: () -> Unit,
    onBack: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Développeur") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SectionTitle("Mode démo")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Données simulées (pilote, GPS, vent)",
                        color = pal.ink,
                        modifier = Modifier.weight(1f),
                    )
                    Switch(checked = demo, onCheckedChange = onDemo)
                }
                Text(
                    "Simule une passerelle complète : le pilote répond aux commandes, le cap et la vitesse "
                        + "évoluent, le vent tourne doucement — de quoi tester l'appli et la montre Garmin sans "
                        + "être sur le bateau. Rien n'est envoyé sur le bus SeaTalk tant que le mode démo est actif.",
                    color = pal.inkDim,
                    fontSize = 13.sp,
                )

                HorizontalDivider(color = pal.bar)
                SectionTitle("Trames")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Messages de diagnostic sur l'écran principal",
                        color = pal.ink,
                        modifier = Modifier.weight(1f),
                    )
                    Switch(checked = showLogs, onCheckedChange = onShowLogs)
                }
                TextButton(onClick = onJournal) { Text("Journal des trames") }

                HorizontalDivider(color = pal.bar)
                SectionTitle("Fonctions expérimentales")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Vent en balayage sur l'écran d'accueil",
                        color = pal.ink,
                        modifier = Modifier.weight(1f),
                    )
                    Switch(checked = devWindSwipe, onCheckedChange = onDevWindSwipe)
                }
                Text(
                    "Rend le bloc boussole glissable : fais-le glisser pour basculer vers la rose des " +
                        "vents (apparent et réel) et la vitesse du bateau, sans quitter l'écran principal. " +
                        "Le contrôle du pilote ne bouge pas. Fonction expérimentale : la taille du bloc ne " +
                        "s'adapte plus automatiquement à l'espace disponible en paysage tant qu'elle est active.",
                    color = pal.inkDim,
                    fontSize = 13.sp,
                )
                HorizontalDivider(color = pal.bar)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Boutons de virement à l'écran principal",
                        color = pal.ink,
                        modifier = Modifier.weight(1f),
                    )
                    Switch(checked = devTackButtons, onCheckedChange = onDevTackButtons)
                }
                Text(
                    "Ajoute deux boutons « Vir. gauche » et « Vir. droite » aux commandes du pilote : " +
                        "virement de bord de 90° en neuf envois de ±10°, la même séquence que celle " +
                        "déclenchée depuis la montre Garmin. Une confirmation est demandée avant de " +
                        "virer, et toute autre commande (Standby, ±1°…) interrompt le virement.",
                    color = pal.inkDim,
                    fontSize = 13.sp,
                )
                HorizontalDivider(color = pal.bar)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Mode permanent",
                        color = pal.ink,
                        modifier = Modifier.weight(1f),
                    )
                    Switch(checked = permanentMode, onCheckedChange = onPermanentMode)
                }
                Text(
                    "Garde la connexion à la passerelle et la montre Garmin actives même une fois l'appli " +
                        "fermée (écran éteint, appli balayée hors des récents), via un service en arrière-plan. " +
                        "Une notification « En cours de fonctionnement » reste affichée tant que c'est actif — " +
                        "c'est une contrainte d'Android pour ce genre de service, pas désactivable. Fonction " +
                        "expérimentale : je n'ai pas pu la tester moi-même (voir le README).",
                    color = pal.inkDim,
                    fontSize = 13.sp,
                )
            }
        },
        confirmButton = { TextButton(onClick = onBack) { Text("Retour") } },
    )
}

/**
 * Synchronisation avec la montre Garmin (appli séparée PiloteWatch, voir son README). Le pont passe
 * par Garmin Connect Mobile en Bluetooth ; la montre ne se connecte jamais à la passerelle du bateau.
 */
@Composable
private fun GarminDialog(
    enabled: Boolean,
    status: GarminStatus,
    onEnabled: (Boolean) -> Unit,
    onBack: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Montre Garmin") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Envoyer les données à la montre", color = pal.ink, modifier = Modifier.weight(1f))
                    Switch(checked = enabled, onCheckedChange = onEnabled)
                }
                Text(
                    "État : " + status.label,
                    color = if (status == GarminStatus.READY) pal.auto else pal.inkDim,
                    fontSize = 13.sp,
                )
                Text(
                    "Nécessite l'appli PiloteWatch installée sur ta quatix 8, et Garmin Connect Mobile " +
                        "installé et connecté à la montre sur ce téléphone. Cap, vitesse et vent sont " +
                        "poussés vers la montre ; les commandes du menu de la montre (Standby, Auto, " +
                        "Track, Wind, ±1°, ±10°) sont envoyées au pilote comme si elles venaient de cet écran.",
                    color = pal.inkDim,
                    fontSize = 13.sp,
                )
            }
        },
        confirmButton = { TextButton(onClick = onBack) { Text("Retour") } },
    )
}

/** Apparence : thème, taille du bloc, affichage et taille de la boussole. Tout s'applique immédiatement. */
@Composable
private fun AppearanceDialog(
    themeMode: ThemeMode,
    onTheme: (ThemeMode) -> Unit,
    showCompass: Boolean,
    onShowCompass: (Boolean) -> Unit,
    compassScale: Float,
    onCompassScale: (Float) -> Unit,
    blockScale: Float,
    onBlockScale: (Float) -> Unit,
    onBack: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Apparence") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SectionTitle("Thème")
                ThemeMode.values().forEach { m ->
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable { onTheme(m) },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = themeMode == m, onClick = { onTheme(m) })
                        Text(
                            if (m == ThemeMode.SYSTEM) "Auto (suit le téléphone)" else m.label,
                            color = pal.ink,
                        )
                    }
                }
                HorizontalDivider(color = pal.bar)
                SectionTitle("Taille")
                Text(
                    "Taille du bloc (boussole, cap, vitesse) : ${Math.round(blockScale * 100f)} %",
                    color = pal.inkDim,
                    fontSize = 13.sp,
                )
                Slider(
                    value = blockScale,
                    onValueChange = onBlockScale,
                    valueRange = 0.7f..1.5f,
                    steps = 7,
                )
                HorizontalDivider(color = pal.bar)
                SectionTitle("Boussole")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Afficher la boussole", color = pal.ink, modifier = Modifier.weight(1f))
                    Switch(checked = showCompass, onCheckedChange = onShowCompass)
                }
                if (showCompass) {
                    Text(
                        "Taille de la boussole dans le bloc : ${Math.round(compassScale * 100f)} %",
                        color = pal.inkDim,
                        fontSize = 13.sp,
                    )
                    Slider(
                        value = compassScale,
                        onValueChange = onCompassScale,
                        valueRange = 0.5f..1.4f,
                        steps = 8,
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onBack) { Text("Retour") } },
    )
}

/**
 * Configuration : connexion à la passerelle (TCP ou UDP) et source du GPS.
 * Le choix du GPS s'applique tout de suite ; la connexion à la passerelle s'applique
 * avec « Enregistrer ».
 */
@Composable
private fun ConfigDialog(
    ui: UiState,
    gpsSource: GpsSource,
    nmea2000: Boolean,
    onNmea2000: (Boolean) -> Unit,
    hullType: Int,
    onHullType: (Int) -> Unit,
    driveType: Int,
    onDriveType: (Int) -> Unit,
    onGpsSource: (GpsSource) -> Unit,
    locationGranted: Boolean,
    onRequestLocation: () -> Unit,
    onSave: (String, Int, Protocol, Int) -> Unit,
    onBack: () -> Unit,
    onDismiss: () -> Unit,
) {
    var proto by remember { mutableStateOf(ui.protocol) }
    var h by remember { mutableStateOf(ui.host) }
    var p by remember { mutableStateOf(ui.port.toString()) }
    var lp by remember { mutableStateOf(ui.listenPort.toString()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Configuration") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SectionTitle("Connexion à la passerelle")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = proto == Protocol.TCP, onClick = { proto = Protocol.TCP })
                    Text("TCP", color = pal.ink)
                    Spacer(Modifier.width(16.dp))
                    RadioButton(selected = proto == Protocol.UDP, onClick = { proto = Protocol.UDP })
                    Text("UDP", color = pal.ink)
                }
                OutlinedTextField(
                    value = h,
                    onValueChange = { h = it },
                    label = {
                        Text(if (proto == Protocol.UDP) "IP de la passerelle (vide = celle qui émet)" else "Adresse IP")
                    },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = p,
                    onValueChange = { p = it.filter(Char::isDigit) },
                    label = { Text("Port de la passerelle") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
                if (proto == Protocol.UDP) {
                    OutlinedTextField(
                        value = lp,
                        onValueChange = { lp = it.filter(Char::isDigit) },
                        label = { Text("Port d'écoute du téléphone") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                }
                Text(
                    if (proto == Protocol.UDP)
                        "En UDP, règle la passerelle pour envoyer ses trames vers l'IP du téléphone (ou en broadcast) sur le port d'écoute."
                    else
                        "Connecte d'abord le téléphone au Wi-Fi de la passerelle.",
                    color = pal.inkDim,
                    fontSize = 13.sp,
                )

                HorizontalDivider(color = pal.bar)
                SectionTitle("NMEA 2000 / SeaTalkNG (Raymarine ACU-200)")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Activer le NMEA 2000 / SeaTalkNG",
                        color = pal.ink,
                        modifier = Modifier.weight(1f),
                    )
                    Switch(checked = nmea2000, onCheckedChange = onNmea2000)
                }
                Text(
                    "Passe toute la liaison en binaire NMEA 2000 (SeaTalkNG), le protocole d'un " +
                        "Raymarine Evolution (ACU-200), qui ne comprend pas le SeaTalk1 : les commandes " +
                        "partent en PGN 126208 et les trames reçues sont des trames CAN brutes de " +
                        "12 octets (fast-packet réassemblés ; cap PGN 127250, vent 130306, vitesse " +
                        "128259 décodés). La passerelle doit relayer les trames N2K brutes dans les deux " +
                        "sens (mode raw). S'applique immédiatement (reconnexion), indépendamment " +
                        "d'« Enregistrer ».",
                    color = pal.inkDim,
                    fontSize = 13.sp,
                )
                HorizontalDivider(color = pal.bar)
                SectionTitle("Bateau (envoyé à l'ACU-200)")
                Text(
                    "Type de coque et type de barre : mémorisés et envoyés à l'ACU-200 en commande de " +
                        "configuration quand le mode NMEA 2000 est actif (sinon appliqués à l'activation).",
                    color = pal.inkDim,
                    fontSize = 13.sp,
                )
                Text("Type de coque", color = pal.ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                HullType.values().forEach { t ->
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable { onHullType(t.code) },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = hullType == t.code, onClick = { onHullType(t.code) })
                        Text(t.label, color = pal.ink, fontSize = 14.sp)
                    }
                }
                Text("Type de barre", color = pal.ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                DriveType.values().forEach { t ->
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable { onDriveType(t.code) },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = driveType == t.code, onClick = { onDriveType(t.code) })
                        Text(t.label, color = pal.ink, fontSize = 14.sp)
                    }
                }

                HorizontalDivider(color = pal.bar)
                SectionTitle("Source du GPS (vitesse et route fond)")
                GpsSource.values().forEach { src ->
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable { onGpsSource(src) },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = gpsSource == src, onClick = { onGpsSource(src) })
                        Text(src.label, color = pal.ink)
                    }
                }
                if (gpsSource == GpsSource.PHONE) {
                    if (!locationGranted) {
                        Text(
                            "L'autorisation de localisation est nécessaire pour utiliser le GPS du téléphone.",
                            color = pal.port,
                            fontSize = 13.sp,
                        )
                        TextButton(onClick = onRequestLocation) { Text("Autoriser la localisation") }
                    } else {
                        Text(
                            "Le GPS du téléphone doit voir le ciel. La route fond n'est disponible qu'en mouvement.",
                            color = pal.inkDim,
                            fontSize = 13.sp,
                        )
                    }
                }

            }
        },
        confirmButton = {
            TextButton(onClick = {
                val port = p.toIntOrNull()?.takeIf { it in 1..65535 } ?: AutopilotViewModel.DEFAULT_PORT
                val listen = lp.toIntOrNull()?.takeIf { it in 1..65535 } ?: port
                onSave(h.trim(), port, proto, listen)
            }) { Text("Enregistrer") }
        },
        dismissButton = { TextButton(onClick = onBack) { Text("Retour") } },
    )
}

@Composable
private fun JournalDialog(vm: AutopilotViewModel, onDismiss: () -> Unit) {
    val rx by vm.rxTypes.collectAsState()
    val tx by vm.txLog.collectAsState()
    val nmea2000 by vm.nmea2000.collectAsState()
    var raw by remember { mutableStateOf(if (nmea2000) "01 86 11 01 FE" else "\$STALK,86,11,01,FE") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Journal des trames") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text("Envoyé", color = pal.inkDim, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                if (tx.isEmpty()) {
                    Text("Rien envoyé pour l'instant.", color = pal.ink, fontSize = 13.sp)
                } else {
                    tx.forEach { Text(it, color = pal.ink, fontSize = 12.sp, fontFamily = FontFamily.Monospace) }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "Reçu (dernière trame de chaque type)",
                    color = pal.inkDim,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                if (rx.isEmpty()) {
                    Text("Rien reçu de la passerelle.", color = pal.ink, fontSize = 13.sp)
                } else {
                    rx.values.forEach { Text(it, color = pal.ink, fontSize = 12.sp, fontFamily = FontFamily.Monospace) }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "Envoi d'une trame de test",
                    color = pal.inkDim,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                OutlinedTextField(
                    value = raw,
                    onValueChange = { raw = it },
                    singleLine = true,
                    textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp),
                    label = {
                        Text(
                            if (nmea2000) "Charge utile PGN 126208 en hex (ex. 01 86 11 07 F8)"
                            else "Trame (checksum ajouté si absent)"
                        )
                    },
                )
                TextButton(onClick = { vm.sendRaw(raw) }) { Text("Envoyer") }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Fermer") } },
    )
}
