package app.ivan.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.ivan.module.ui.InterDisplay

/** What lies on the map for a moment or while it matters (compass needle, zoom level, replay bar): the look of the panel. */
@Composable
fun Modifier.mapCard(radius: Dp = 20.dp): Modifier {
    val shape = RoundedCornerShape(radius)
    return background(MaterialTheme.colorScheme.surface, shape).border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
}

/** Large numbers on the map: Inter display, digits of equal width (no jumping while they change). */
val MapNumber = TextStyle(fontFamily = InterDisplay, fontWeight = FontWeight.ExtraBold, fontFeatureSettings = "tnum")
