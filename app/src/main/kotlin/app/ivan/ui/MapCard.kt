package app.ivan.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.ivan.module.ui.InterDisplay
import app.ivan.module.ui.IvanColors

/** Cards on the map (speed, navigation, curve, elevation, status): dark "Ivan Night", a thin light edge. */
fun Modifier.mapCard(color: Color = IvanColors.MapCard, radius: Dp = 16.dp): Modifier {
    val shape = RoundedCornerShape(radius)
    return background(color, shape).border(1.dp, if (color == IvanColors.MapCard) IvanColors.MapCardLine else Color.Transparent, shape)
}

/** Large numbers on the map: Inter display, digits of equal width (no jumping while they change). */
val MapNumber = TextStyle(fontFamily = InterDisplay, fontWeight = FontWeight.ExtraBold, fontFeatureSettings = "tnum")
