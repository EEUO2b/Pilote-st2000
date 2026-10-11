package fr.pilote.st2000

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Angle animé (déroulé pour tourner par le plus court chemin), utilisé pour les aiguilles de vent. */
@Composable
private fun animatedNeedle(target: Int?): Float {
    var unwrapped by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(target) {
        if (target != null) {
            val current = ((unwrapped % 360f) + 360f) % 360f
            var delta = target - current
            if (delta > 180f) delta -= 360f
            if (delta < -180f) delta += 360f
            unwrapped += delta
        }
    }
    val angle by animateFloatAsState(targetValue = unwrapped, animationSpec = tween(400), label = "wind-needle")
    return angle
}

/**
 * Rose du vent : carte FIXE (l'étrave est toujours en haut, contrairement à la boussole de cap qui
 * tourne avec le bateau). Aiguille fine et bleue = vent apparent ; aiguille pleine et ambre = vent
 * réel (calculé à partir du vent apparent et de la vitesse fond si la passerelle ne le fournit pas
 * directement). Utilisée par l'option développeur « Vent en balayage » — voir Ui.kt (WindPanel).
 */
@Composable
fun WindRose(
    apparentAngle: Int?,
    apparentSpeed: Double?,
    trueAngle: Int?,
    trueSpeed: Double?,
    modifier: Modifier = Modifier,
) {
    val ink = pal.ink
    val dim = pal.inkDim
    val disc = pal.bg
    val apparentColor = pal.wind
    val trueColor = pal.standby

    val apparentA = animatedNeedle(apparentAngle)
    val trueA = animatedNeedle(trueAngle)

    BoxWithConstraints(modifier.aspectRatio(1f), contentAlignment = Alignment.Center) {
        val scale = (minOf(maxWidth, maxHeight).value / 200f).coerceIn(0.45f, 1.1f)
        val cardinalStyle = TextStyle(color = ink, fontSize = (14f * scale).coerceAtLeast(9f).sp, fontWeight = FontWeight.Bold)

        Canvas(Modifier.fillMaxSize()) {
            fun u(v: Float): Float = (v * scale).dp.toPx()
            val c = center
            val r = size.minDimension / 2f - u(12f)
            val cardR = r - u(2f)
            drawCircle(disc, r, c)
            drawCircle(dim, r, c, style = Stroke(width = u(2f)))

            // Graduations tous les 15°, plus longues tous les 45° (0° = étrave, 90° = tribord, 180° = arrière, 270° = bâbord).
            for (a in 0 until 360 step 15) {
                val major = a % 45 == 0
                val len = if (major) u(10f) else u(5f)
                rotate(a.toFloat(), c) {
                    drawLine(
                        color = if (major) ink else dim,
                        start = Offset(c.x, c.y - cardR),
                        end = Offset(c.x, c.y - cardR + len),
                        strokeWidth = if (major) u(2f) else u(1f),
                    )
                }
            }
            // Repère fixe de l'étrave, en haut.
            val bow = Path().apply {
                moveTo(c.x - u(7f), c.y - r - u(9f))
                lineTo(c.x + u(7f), c.y - r - u(9f))
                lineTo(c.x, c.y - r + u(4f))
                close()
            }
            drawPath(bow, ink)

            // Aiguille de vent apparent (fine) ; la longueur suit la force du vent (repère visuel rapide).
            if (apparentAngle != null) {
                drawNeedle(c, cardR * lengthFactor(apparentSpeed), apparentA, apparentColor, u(3.5f), u(10f))
            }
            // Aiguille de vent réel (pleine, légèrement raccourcie pour rester lisible si superposée).
            if (trueAngle != null) {
                drawNeedle(c, cardR * 0.86f * lengthFactor(trueSpeed), trueA, trueColor, u(5.5f), u(13f))
            }
        }

        // Étiquettes 0/90/180/270 par-dessus le canvas (texte non tourné, la carte est fixe).
        Box(Modifier.fillMaxSize()) {
            WindTick("Face", Alignment.TopCenter, cardinalStyle)
            WindTick("Trib.", Alignment.CenterEnd, cardinalStyle)
            WindTick("Ar.", Alignment.BottomCenter, cardinalStyle)
            WindTick("Bâb.", Alignment.CenterStart, cardinalStyle)
        }
    }
}

/** Longueur relative de l'aiguille selon la vitesse du vent : 35 % à l'arrêt, 100 % à partir de 25 nœuds. */
private fun lengthFactor(speedKnots: Double?): Float =
    ((speedKnots ?: 0.0) / 25.0).toFloat().coerceIn(0.35f, 1f)

@Composable
private fun WindTick(label: String, alignment: Alignment, style: TextStyle) {
    Box(Modifier.fillMaxSize(), contentAlignment = alignment) {
        Text(label, style = style, modifier = Modifier.padding(2.dp))
    }
}

/** Dessine une aiguille (triangle pointu vers l'extérieur) depuis le centre vers [angleDeg]. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawNeedle(
    center: Offset,
    length: Float,
    angleDeg: Float,
    color: androidx.compose.ui.graphics.Color,
    width: Float,
    tipLen: Float,
) {
    rotate(angleDeg, center) {
        val path = Path().apply {
            moveTo(center.x - width / 2f, center.y)
            lineTo(center.x + width / 2f, center.y)
            lineTo(center.x, center.y - length)
            close()
        }
        drawPath(path, color)
        drawLine(color, Offset(center.x, center.y), Offset(center.x, center.y - length + tipLen), strokeWidth = width * 0.5f)
    }
}
