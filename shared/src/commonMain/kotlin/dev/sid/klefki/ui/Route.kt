package dev.sid.klefki.ui

sealed interface Route {
    data object Lock : Route
    data object Codes : Route
    data object AddChoice : Route
    data object ScanQr : Route
    data object EnterKey : Route
    data class AccountActions(val id: String) : Route
    data class EditAccount(val id: String) : Route
    data class ShowSecret(val id: String) : Route
    data object Reorder : Route
    data object Trash : Route
    data class CreateGroup(val editId: String?, val preselect: String? = null) : Route
    data class GroupActions(val id: String) : Route
    data object Settings : Route
    data object ClockSync : Route
    data object ExportBackup : Route
    data object Import : Route
    data object Cloud : Route
    data object CloudActivate : Route
    data object CloudCode : Route
    data object CloudRestore : Route
    data object CloudPrevious : Route

    // Usadas no plano 4 (pareamento com a extensão).
    data object PairedComputers : Route
    data object PairComputer : Route
    data object Request : Route
}
