package com.galeriara.ui.gallery.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

object GalleryIcons {
    val Photo = ImageVector.Builder("Photo", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = null, stroke = SolidColor(Color.Black), strokeLineWidth = 1.7f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
            moveTo(6f, 3f); lineTo(18f, 3f); quadTo(21f, 3f, 21f, 6f)
            lineTo(21f, 18f); quadTo(21f, 21f, 18f, 21f)
            lineTo(6f, 21f); quadTo(3f, 21f, 3f, 18f)
            lineTo(3f, 6f); quadTo(3f, 3f, 6f, 3f); close()
            moveTo(3f, 16f); lineTo(8f, 11f); lineTo(12f, 15f); lineTo(16f, 11f); lineTo(21f, 16f)
            moveTo(15f, 7f); lineTo(15.01f, 7f)
        }
    }.build()
    val Send = ImageVector.Builder("Send", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = null, stroke = SolidColor(Color.Black), strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
            moveTo(12f, 19f); lineTo(12f, 5f); moveTo(6f, 11f); lineTo(12f, 5f); lineTo(18f, 11f)
        }
    }.build()
    val Options = ImageVector.Builder("Options", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = null, stroke = SolidColor(Color.Black), strokeLineWidth = 1.7f, strokeLineCap = StrokeCap.Round) {
            moveTo(4f, 7f); lineTo(9f, 7f); moveTo(15f, 7f); lineTo(20f, 7f)
            moveTo(12f, 4f); lineTo(12f, 10f)
            moveTo(4f, 17f); lineTo(14f, 17f); moveTo(20f, 17f); lineTo(20.01f, 17f)
            moveTo(17f, 14f); lineTo(17f, 20f)
        }
    }.build()
    val Back = ImageVector.Builder("Back", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = null, stroke = SolidColor(Color.Black), strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
            moveTo(19f, 12f); lineTo(5f, 12f); moveTo(11f, 6f); lineTo(5f, 12f); lineTo(11f, 18f)
        }
    }.build()
}
