package dev.sid.klefki.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.sid.klefki.ui.theme.LocalContentColor

enum class IconName(val id: String) {
    Copy("copy"), Check("check"), Plus("plus"), Search("search"), X("x"), Scan("scan"),
    Qr("qr"), Keyboard("keyboard"), FileUp("file-up"), Lock("lock"), Fingerprint("fingerprint"),
    MoreVertical("more-vertical"), GripVertical("grip-vertical"), Trash("trash"), Pencil("pencil"),
    Eye("eye"), EyeOff("eye-off"), Settings("settings"), ChevronLeft("chevron-left"),
    ChevronRight("chevron-right"), AlertTriangle("alert-triangle"), Clock("clock"),
    Download("download"), Upload("upload"), ShieldCheck("shield-check"), Refresh("refresh"),
    CameraOff("camera-off"), Key("key"), ArrowLeft("arrow-left"), Paste("paste"), Info("info"),
    CircleCheck("circle-check"), Flashlight("flashlight"), Code("code"), ArrowUp("arrow-up"),
    Delete("delete"), Share2("share-2"), ExternalLink("external-link"), ChevronUp("chevron-up"),
    ChevronDown("chevron-down"), Folder("folder"), FolderPlus("folder-plus"),
    FolderInput("folder-input"), Ungroup("ungroup"), Camera("camera"), Laptop("laptop"),
    Globe("globe"), Send("send"), Unlink("unlink"), Puzzle("puzzle"), ScanFace("scan-face"),
    Smartphone("smartphone"), Link("link"), Cloud("cloud"), CloudOff("cloud-off"), History("history"),
    Pin("pin"), PinOff("pin-off"),
}

private const val STROKE_WIDTH = 1.75f

private fun lucideVector(name: IconName): ImageVector =
    ImageVector.Builder(
        name = name.id,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        lucidePaths.getValue(name.id).forEach { d ->
            addPath(
                pathData = addPathNodes(d),
                stroke = SolidColor(Color.Black),
                strokeLineWidth = STROKE_WIDTH,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
        }
    }.build()

@Composable
fun KIcon(name: IconName, size: Dp = 24.dp, tint: Color = LocalContentColor.current) {
    val vector = remember(name) { lucideVector(name) }
    Image(
        imageVector = vector,
        contentDescription = null,
        modifier = Modifier.size(size),
        colorFilter = ColorFilter.tint(tint),
    )
}
