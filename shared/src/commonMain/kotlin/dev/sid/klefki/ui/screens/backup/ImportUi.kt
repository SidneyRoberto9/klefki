package dev.sid.klefki.ui.screens.backup

import dev.sid.klefki.backup.Skipped
import dev.sid.klefki.otpauth.ParsedAccount
import dev.sid.klefki.platform.PickedFile

enum class ImportKind(val label: String) {
    Klefki("Backup do Klefki"),
    Google("Google Authenticator"),
    Aegis("Aegis / 2FAS"),
    OtpAuth("Lista otpauth://"),
}

/** Uma conta da prévia. Repetida (já salva) fica de fora e não dá para marcar. */
data class PreviewRow(val account: ParsedAccount, val duplicate: Boolean, val selected: Boolean)

sealed interface ImportUi {
    /** A escolha da origem (frame 6.3). */
    data object Sources : ImportUi

    /** Colar a lista otpauth://; [error] é o motivo da última tentativa. */
    data class Paste(val error: String?) : ImportUi

    /** O diálogo "Senha do backup"; [wrong] = a última senha não abriu o arquivo. */
    data class Password(val file: PickedFile, val wrong: Boolean) : ImportUi

    /** Só com o cofre ilegível: o backup abriu e restaurá-lo substitui o arquivo que não dá para ler. [mayBeIntact]: a leitura só falhou agora (Unavailable), o arquivo pode estar bom. */
    data class ConfirmReplace(val fileName: String, val restoring: Boolean, val mayBeIntact: Boolean = false) : ImportUi

    data class Preview(val kind: ImportKind, val fileName: String?, val rows: List<PreviewRow>, val error: String? = null, val skipped: List<Skipped> = emptyList()) : ImportUi {
        val selectedCount: Int get() = rows.count { it.selected }
        val duplicates: Int get() = rows.count { it.duplicate }
    }

    data class Importing(val done: Int, val total: Int, val current: String) : ImportUi

    data class Done(val kind: ImportKind, val fileName: String?, val imported: Int, val ignored: Int, val skipped: List<Skipped> = emptyList()) : ImportUi

    /** Não foi possível ler [file] (frame 6.5, última coluna); null quando nem o arquivo foi lido (grande demais ou sem acesso). */
    data class Invalid(val message: String, val file: PickedFile?) : ImportUi
}
