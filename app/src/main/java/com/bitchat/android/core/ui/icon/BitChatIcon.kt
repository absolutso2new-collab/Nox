package com.bitchat.android.core.ui.icon

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

val BitChatIcon: ImageVector
    get() {
        _BitChatIcon?.let { return it }

        return ImageVector.Builder(
            name = "NoxIcon",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(fill = SolidColor(Color.Black)) {
                moveTo(9.25f, 3.81f)
                arcTo(9f, 9f, 0f, isMoreThanHalf = true, isPositiveArc = false, 18.56f, 17.78f)
                arcTo(8.4f, 8.4f, 0f, isMoreThanHalf = false, isPositiveArc = true, 9.25f, 3.81f)
                close()
            }
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.7f,
                strokeLineCap = androidx.compose.ui.graphics.StrokeCap.Round
            ) {
                moveTo(12.04f, 7.49f)
                arcTo(6.2f, 6.2f, 0f, isMoreThanHalf = false, isPositiveArc = true, 20.96f, 7.49f)
            }
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.7f,
                strokeLineCap = androidx.compose.ui.graphics.StrokeCap.Round
            ) {
                moveTo(13.97f, 9.53f)
                arcTo(3.4f, 3.4f, 0f, isMoreThanHalf = false, isPositiveArc = true, 19.03f, 9.53f)
            }
            path(fill = SolidColor(Color.Black)) {
                moveTo(16.5f, 10.35f)
                arcTo(1.45f, 1.45f, 0f, isMoreThanHalf = true, isPositiveArc = false, 16.5f, 13.25f)
                arcTo(1.45f, 1.45f, 0f, isMoreThanHalf = true, isPositiveArc = false, 16.5f, 10.35f)
                close()
            }
        }.build().also { _BitChatIcon = it }
    }

private var _BitChatIcon: ImageVector? = null
