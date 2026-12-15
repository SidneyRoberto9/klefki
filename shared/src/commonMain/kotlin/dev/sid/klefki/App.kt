package dev.sid.klefki

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import dev.sid.klefki.platform.Platform

const val APP_NAME = "Klefki"

@Composable
fun App(platform: Platform) {
    Box(Modifier.fillMaxSize().background(Color(0xFF0F1011)))
}
