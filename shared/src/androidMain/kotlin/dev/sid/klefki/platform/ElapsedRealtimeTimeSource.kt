package dev.sid.klefki.platform

import android.os.SystemClock
import kotlin.time.AbstractLongTimeSource
import kotlin.time.DurationUnit

/**
 * Relógio do bloqueio no Android: `elapsedRealtime` conta o aparelho em suspensão (tela apagada) e ignora mudança
 * da hora do sistema. O `TimeSource.Monotonic` padrão usa `System.nanoTime`, que não conta a suspensão e deixaria o
 * cofre aberto depois de minutos com a tela apagada.
 */
object ElapsedRealtimeTimeSource : AbstractLongTimeSource(DurationUnit.NANOSECONDS) {
    override fun read(): Long = SystemClock.elapsedRealtimeNanos()
}
