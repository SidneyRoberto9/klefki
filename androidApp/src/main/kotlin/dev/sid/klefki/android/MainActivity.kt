package dev.sid.klefki.android

import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.fragment.app.FragmentActivity
import dev.sid.klefki.App
import dev.sid.klefki.platform.AndroidPlatform
import dev.sid.klefki.platform.ElapsedRealtimeTimeSource
import dev.sid.klefki.platform.moveTaskToBackOnRootBack
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : FragmentActivity() {
    private val windowFocused = MutableStateFlow(true)
    private val visible = MutableStateFlow(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        // O app é só escuro e as telas já tratam os insets: barras transparentes com ícones claros em qualquer versão.
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        super.onCreate(savedInstanceState)
        val platform = AndroidPlatform(this)
        // Sem miniatura em Recentes mesmo quando a pessoa desliga o FLAG_SECURE nos ajustes.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) setRecentsScreenshotEnabled(false)
        // "Remover animações" do Android zera a escala de duração das animações.
        val reduceMotion = Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        // Antes do setContent: o Voltar na raiz manda o app para o fundo em vez de encerrar a Activity (Android 8-11 perderia a limpeza da área de transferência).
        moveTaskToBackOnRootBack()
        setContent { App(platform, windowFocused, visible, reduceMotion, ElapsedRealtimeTimeSource) }
    }

    // O relógio dos códigos só anda com a Activity pelo menos STARTED.
    override fun onStart() {
        super.onStart()
        visible.value = true
    }

    override fun onStop() {
        visible.value = false
        super.onStop()
    }

    // A limpeza da área de transferência só funciona com a janela em foco (Android 10+), então o app
    // avisa a lista de códigos quando o foco volta.
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        windowFocused.value = hasFocus
    }
}
