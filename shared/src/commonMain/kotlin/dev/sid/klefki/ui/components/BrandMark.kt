package dev.sid.klefki.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.sid.klefki.ui.theme.KlefkiColors

enum class BrandMarkSize { Regular, Small }

// Símbolo "Campo". Os paths vêm de brand/logo/final/svg (klefki-symbol.svg e klefki-symbol-small.svg),
// com o viewBox de cada arquivo; nunca recolorir nem redesenhar.
private const val REGULAR_PATH =
    "M40 37H88A16 16 0 0 1 104 53V67A16 16 0 0 1 88 83H40A16 16 0 0 1 24 67V53A16 16 0 0 1 40 37ZM40 47H88A6 6 0 0 1 94 53V67A6 6 0 0 1 88 73H40A6 6 0 0 1 34 67V53A6 6 0 0 1 40 47ZM47 52H47A5 5 0 0 1 52 57V63A5 5 0 0 1 47 68H47A5 5 0 0 1 42 63V57A5 5 0 0 1 47 52Z"
private const val SMALL_PATH =
    "M36 34H92A20 20 0 0 1 112 54V66A20 20 0 0 1 92 86H36A20 20 0 0 1 16 66V54A20 20 0 0 1 36 34ZM36 48H92A6 6 0 0 1 98 54V66A6 6 0 0 1 92 72H36A6 6 0 0 1 30 66V54A6 6 0 0 1 36 48ZM48 54H48A6 6 0 0 1 54 60V60A6 6 0 0 1 48 66H48A6 6 0 0 1 42 60V60A6 6 0 0 1 48 54Z"

// Regular: 36dp de largura (AppMark de 64dp). Small: 24dp de largura, para 16-24dp (extensão, popup).
private fun symbol(path: String, x: Float, y: Float, w: Float, h: Float, width: Dp): ImageVector {
    val height = width * (h / w)
    return ImageVector.Builder(
        name = "klefki-symbol",
        defaultWidth = width,
        defaultHeight = height,
        viewportWidth = w,
        viewportHeight = h,
    ).addGroup(translationX = -x, translationY = -y).apply {
        addPath(
            pathData = addPathNodes(path),
            pathFillType = PathFillType.EvenOdd,
            fill = SolidColor(KlefkiColors.accent),
        )
    }.clearGroup().build()
}

@Composable
fun BrandMark(size: BrandMarkSize = BrandMarkSize.Regular, modifier: Modifier = Modifier) {
    val vector = remember(size) {
        when (size) {
            BrandMarkSize.Regular -> symbol(REGULAR_PATH, 24f, 37f, 80f, 46f, 36.dp)
            BrandMarkSize.Small -> symbol(SMALL_PATH, 16f, 34f, 96f, 52f, 24.dp)
        }
    }
    Image(vector, contentDescription = null, modifier = modifier.size(vector.defaultWidth, vector.defaultHeight))
}
