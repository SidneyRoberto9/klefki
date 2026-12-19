package dev.sid.klefki.backup

/** Unicode canonical composition (NFC): "ç" as one code point, whatever the keyboard sent. */
internal expect fun nfc(s: String): String

/** Unicode canonical decomposition (NFD): "ç" as "c" + combining cedilla. */
internal expect fun nfd(s: String): String
