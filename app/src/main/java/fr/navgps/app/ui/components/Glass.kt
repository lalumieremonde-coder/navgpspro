package fr.navgps.app.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.LocalContentColor
import androidx.compose.ui.unit.dp
import fr.navgps.app.R
import fr.navgps.app.ui.theme.NavColors

/** Panneau « verre dépoli » bleu nuit avec liseré cyan. */
@Composable
fun GlassPanel(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(24.dp),
    padding: Dp = 16.dp,
    elevation: Dp = 18.dp,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier
            .shadow(elevation, shape, ambientColor = NavColors.Electric, spotColor = Color.Black)
            .clip(shape)
            .background(NavColors.glassGradient)
            .border(1.dp, Brush.verticalGradient(listOf(Color(0x6655C8FF), Color(0x1155C8FF))), shape)
            .padding(padding),
    ) {
        // Texte clair par défaut sur le verre bleu nuit (sinon Compose l'affiche en noir)
        CompositionLocalProvider(LocalContentColor provides NavColors.Text) { content() }
    }
}

/** Fond de l'application : l'image NavGPS assombrie. */
@Composable
fun AppBackground(dim: Float = 0.55f, content: @Composable BoxScope.() -> Unit) {
    Box(Modifier.fillMaxSize().background(NavColors.Night)) {
        Image(
            painter = painterResource(R.drawable.navgps_background),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        Box(Modifier.fillMaxSize().background(
            Brush.verticalGradient(listOf(Color.Black.copy(alpha = dim * 0.6f), NavColors.Night.copy(alpha = dim), NavColors.Night.copy(alpha = 0.92f)))
        ))
        CompositionLocalProvider(LocalContentColor provides NavColors.Text) { content() }
    }
}
