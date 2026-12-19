package dev.sid.klefki.backup

import java.text.Normalizer

internal actual fun nfc(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFC)

internal actual fun nfd(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFD)
