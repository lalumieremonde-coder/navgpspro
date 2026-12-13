package fr.navgps.app.ui.splash

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import fr.navgps.app.R
import fr.navgps.app.ui.theme.NavColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Écran de lancement animé : l'image NavGPS apparaît avec un léger zoom,
 * une ligne lumineuse cyan→orange se charge, puis on passe à la carte.
 */
@Composable
fun SplashScreen(onFinished: () -> Unit) {
    val alpha = remember { Animatable(0f) }
    val scale = remember { Animatable(1.08f) }
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        launch { alpha.animateTo(1f, tween(700)) }
        launch { scale.animateTo(1f, tween(2200, easing = FastOutSlowInEasing)) }
        progress.animateTo(1f, tween(1900, easing = LinearEasing))
        delay(150)
        alpha.animateTo(0f, tween(350))
        onFinished()
    }
    val shimmer = rememberInfiniteTransition(label = "shimmer")
    val glow by shimmer.animateFloat(0.4f, 1f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "glow")

    Box(Modifier.fillMaxSize().background(NavColors.Night)) {
        Image(
            painter = painterResource(R.drawable.navgps_background),
            contentDescription = "NavGPS Pro",
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize().scale(scale.value).alpha(alpha.value),
        )
        Canvas(
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 36.dp, start = 80.dp, end = 80.dp)
                .fillMaxWidth().height(6.dp).alpha(alpha.value)
        ) {
            val y = size.height / 2
            drawLine(Color.White.copy(alpha = 0.12f), Offset(0f, y), Offset(size.width, y), strokeWidth = 4.dp.toPx(), cap = StrokeCap.Round)
            val end = size.width * progress.value
            drawLine(
                Brush.horizontalGradient(listOf(NavColors.Electric, NavColors.Cyan, NavColors.Orange), endX = size.width),
                Offset(0f, y), Offset(end, y), strokeWidth = 4.dp.toPx(), cap = StrokeCap.Round,
            )
            drawCircle(NavColors.Cyan.copy(alpha = glow * 0.6f), radius = 7.dp.toPx(), center = Offset(end, y))
        }
    }
}
