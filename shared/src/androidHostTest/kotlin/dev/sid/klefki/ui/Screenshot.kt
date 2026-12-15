package dev.sid.klefki.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.v2.runComposeUiTest
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage

// Roborazzi sem o plugin Gradle não grava nada por padrão: força Record e escreve
// shared/build/outputs/roborazzi/<name>.png (o cwd dos testes é shared/).
@OptIn(ExperimentalTestApi::class, ExperimentalRoborazziApi::class)
fun captureScreen(name: String, content: @Composable () -> Unit) = runComposeUiTest {
    setContent(content)
    capture(name)
}

// Para testes que interagem antes de capturar (clicar, digitar, rolar).
@OptIn(ExperimentalTestApi::class, ExperimentalRoborazziApi::class)
fun ComposeUiTest.capture(name: String) {
    onRoot().captureRoboImage(
        "build/outputs/roborazzi/$name.png",
        roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record),
    )
}
