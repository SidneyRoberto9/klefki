package dev.sid.klefki.ui.screens.groups

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.sid.klefki.otpauth.ParsedAccount
import dev.sid.klefki.testing.FakePlatform
import dev.sid.klefki.totp.Base32
import dev.sid.klefki.totp.TotpParams
import dev.sid.klefki.ui.AppState
import dev.sid.klefki.ui.screens.codes.BACKUP_REMINDER_KEY
import dev.sid.klefki.ui.Route
import dev.sid.klefki.ui.capture
import dev.sid.klefki.ui.screens.codes.CodesScreen
import dev.sid.klefki.ui.theme.KlefkiColors
import dev.sid.klefki.ui.theme.KlefkiTheme
import dev.sid.klefki.ui.theme.LocalReduceMotion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val SECRET = Base32.encode("12345678901234567890".encodeToByteArray())

private class Acc(val issuer: String, val label: String, val nickname: String? = null, val period: Int = 30)

private val GOOGLE = listOf(
    Acc("Google", "sidney.roberto.cavalcante@gmail.com", "Pessoal"),
    Acc("Google", "sidney.cavalcante@vortex.dev", "Vortex"),
    Acc("Google", "sidney.roberto.2021@ufpe.br", "Faculdade"),
    Acc("Google", "canal.sidroberto.dev@gmail.com", "Canal"),
    Acc("Google", "loja.sidroberto.dev@gmail.com", "Loja"),
)
private val WORK = listOf(Acc("DigitalOcean", "sidney@sidroberto.dev", period = 60), Acc("AWS", "root"), Acc("Cloudflare", "sidney@sidroberto.dev"))
private val LOOSE = listOf(Acc("Bitwarden", "sid@proton.me"), Acc("Proton", "sid@proton.me"), Acc("Discord", "sidroberto"))

private class Fixture(vararg lists: List<Acc>) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    // O lembrete de backup tem testes próprios: aqui já vem dispensado para não ocupar a tela.
    val platform = FakePlatform().also { it.localPrefs.putLong(BACKUP_REMINDER_KEY, 12L) }
    val app = AppState(platform, { 12L }, scope, start = Route.Codes)

    init {
        runBlocking {
            app.repo.load()
            lists.toList().flatten().forEach {
                app.repo.add(ParsedAccount(it.issuer, it.label, TotpParams(Base32.decode(SECRET), periodSeconds = it.period), it.nickname))
            }
        }
    }

    fun ids(issuer: String) = app.repo.vault.value.accounts.filter { it.issuer == issuer }.map { it.id }

    fun group(name: String, ids: List<String>, expanded: Boolean = true): String = runBlocking {
        app.groups.save(null, name, ids)
        val g = app.repo.vault.value.groups.first { it.name == name }
        if (g.expanded != expanded) app.groups.toggle(g.id)
        app.groups.notice.value = null
        g.id
    }
}

@Composable
private fun Phone(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalReduceMotion provides true) {
        KlefkiTheme {
            Column(Modifier.fillMaxSize().background(KlefkiColors.ground)) {
                Box(Modifier.height(24.dp))
                Box(Modifier.weight(1f).fillMaxWidth()) { content() }
                Box(Modifier.height(52.dp))
            }
        }
    }
}

// A lista com a folha de ações do grupo por cima (a rota GroupActions fica sobre Codes).
@Composable
private fun Routed(f: Fixture) {
    val route by f.app.route.collectAsState()
    Box(Modifier.fillMaxSize()) {
        CodesScreen(f.app.codes, f.app)
        (route as? Route.GroupActions)?.let { GroupActionsSheet(it.id, f.app) }
    }
}

@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w390dp-h844dp-xhdpi")
class GroupsScreenTest {
    @Test
    fun listWithGroupsMatchesFrame16AndTheHeaderTogglesAndRemembers() = runComposeUiTest {
        val f = Fixture(GOOGLE, WORK, LOOSE)
        f.group("Google", f.ids("Google"))
        val work = f.group("Trabalho", f.ids("DigitalOcean") + f.ids("AWS") + f.ids("Cloudflare"), expanded = false)
        setContent { Phone { CodesScreen(f.app.codes, f.app) } }
        assertEquals(2, onAllNodesWithTag("group-header").fetchSemanticsNodes().size)
        // A lista é preguiçosa: só as linhas que cabem na tela (5 do Google + as primeiras soltas) estão compostas.
        assertTrue(onAllNodesWithTag("account-row").fetchSemanticsNodes().size >= 6)
        onNodeWithText("Pessoal").assertExists()
        capture("groups-1-6-list")

        onNodeWithText("Trabalho").performClick()
        waitForIdle()
        assertTrue(f.app.repo.vault.value.groups.first { it.id == work }.expanded)
        onNodeWithText("DigitalOcean").assertExists()
        f.scope.cancel()
    }

    @Test
    fun createGroupScreenMatchesFrame17AndCreatesTheGroup() = runComposeUiTest {
        val f = Fixture(GOOGLE, WORK, LOOSE)
        f.group("Trabalho", f.ids("AWS") + f.ids("Cloudflare"))
        f.app.push(Route.CreateGroup(null))
        setContent { Phone { CreateGroupScreen(f.app, null) } }
        onNodeWithText("contas · as de outro grupo mudam para este").assertExists()
        onNodeWithText("Criar grupo").assertExists()
        onNode(hasSetTextAction()).performTextInput("Google")
                GOOGLE.forEach { onNodeWithText(it.label, substring = true).performClick() }
        waitForIdle()
        onNodeWithText("Criar grupo · 5 contas").assertExists()
        onNodeWithText("em Trabalho · root").assertExists()
        capture("groups-1-7-create")

        onNodeWithText("Criar grupo · 5 contas").performClick()
        waitForIdle()
        val group = f.app.repo.vault.value.groups.first { it.name == "Google" }
        assertEquals(5, f.app.repo.vault.value.accounts.count { it.groupId == group.id })
        assertEquals(Route.Codes, f.app.route.value)
        f.scope.cancel()
    }

    @Test
    fun createButtonStaysDisabledWithoutNameOrAccounts() = runComposeUiTest {
        val f = Fixture(GOOGLE)
        f.app.push(Route.CreateGroup(null))
        setContent { Phone { CreateGroupScreen(f.app, null) } }
        onNodeWithText("Criar grupo").performClick()
        onNodeWithText(GOOGLE[0].label, substring = true).performClick()
        onNodeWithText("Criar grupo · 1 conta").performClick()
        waitForIdle()
        assertTrue(f.app.repo.vault.value.groups.isEmpty())
        f.scope.cancel()
    }

    @Test
    fun editingStartsWithTheGroupMembers() = runComposeUiTest {
        val f = Fixture(GOOGLE, WORK)
        val id = f.group("Google", f.ids("Google").take(2))
        f.app.push(Route.CreateGroup(id))
        setContent { Phone { CreateGroupScreen(f.app, id) } }
        onNodeWithText("Escolher contas").assertExists()
        onNodeWithText("Editar grupo").assertDoesNotExist()
        onNodeWithText("Salvar · 2 contas").assertExists()
        onNodeWithText(GOOGLE[2].label, substring = true).performClick()
        onNodeWithText("Salvar · 3 contas").performClick()
        waitForIdle()
        assertEquals(3, f.app.repo.vault.value.accounts.count { it.groupId == id })
        f.scope.cancel()
    }

    @Test
    fun actionsSheetMatchesFrame18AndDeleteKeepsTheAccounts() = runComposeUiTest {
        val f = Fixture(GOOGLE, LOOSE)
        val id = f.group("Google", f.ids("Google"))
        f.app.push(Route.GroupActions(id))
        setContent { Phone { Routed(f) } }
        onNodeWithText("Grupo · 5 contas").assertExists()
        onNodeWithText("Renomear").assertExists()
        onNodeWithText("Escolher contas").assertExists()
        onNodeWithText("As 5 contas continuam na lista").assertExists()
        // O cabeçalho do grupo fica aceso por cima do véu: o véu tem um vão exatamente onde ele está.
        assertEquals(onNodeWithTag("group-header").fetchSemanticsNode().boundsInRoot, f.app.litBounds.value)
        capture("groups-1-8-actions")

        onNodeWithText("Excluir grupo").performClick()
        waitForIdle()
        onNodeWithText("Excluir o grupo Google?").assertExists()
        capture("groups-1-9-delete")
        onAllNodesWithText("Excluir grupo").let { it[it.fetchSemanticsNodes().size - 1].performClick() }
        waitForIdle()
        assertTrue(f.app.repo.vault.value.groups.isEmpty())
        assertEquals(8, f.app.repo.vault.value.accounts.size)
        assertEquals(Route.Codes, f.app.route.value)
        f.scope.cancel()
    }

    @Test
    fun renameFromTheSheetOpensTheDialogAndSaves() = runComposeUiTest {
        val f = Fixture(GOOGLE)
        val id = f.group("Google", f.ids("Google"))
        f.app.push(Route.GroupActions(id))
        setContent { Phone { Routed(f) } }
        onNodeWithText("Renomear").performClick()
        waitForIdle()
        onNodeWithText("Renomear grupo").assertExists()
        onNode(hasSetTextAction()).performTextInput(" pessoal")
        capture("groups-1-9-rename")
        onNodeWithText("Salvar").performClick()
        waitForIdle()
        assertEquals("Google pessoal", f.app.repo.vault.value.groups.single().name)
        f.scope.cancel()
    }

    @Test
    fun chooseAccountsOpensTheEditScreen() = runComposeUiTest {
        val f = Fixture(GOOGLE)
        val id = f.group("Google", f.ids("Google"))
        f.app.push(Route.GroupActions(id))
        setContent { Phone { Routed(f) } }
        onNodeWithText("Escolher contas").performClick()
        waitForIdle()
        assertEquals(Route.CreateGroup(id), f.app.route.value)
        f.scope.cancel()
    }

    @Test
    fun suggestionBannerGroupsOrDismisses() = runComposeUiTest {
        val f = Fixture(listOf(Acc("GitHub", "sidneyroberto9")), GOOGLE, listOf(Acc("Cloudflare", "sidney@sidroberto.dev")))
        setContent { Phone { CodesScreen(f.app.codes, f.app) } }
        onNodeWithText("5 contas do Google estão soltas na lista").assertExists()
        capture("groups-1-9-suggestion")
        onNodeWithText("Agrupar").performClick()
        waitForIdle()
        onNodeWithText("5 contas do Google estão soltas na lista").assertDoesNotExist()
        assertEquals("Google", f.app.repo.vault.value.groups.single().name)
        onNodeWithText("Grupo Google criado").assertExists()
        capture("groups-1-9-created")
        onNodeWithText("Desfazer").performClick()
        waitForIdle()
        assertTrue(f.app.repo.vault.value.groups.isEmpty())
        f.scope.cancel()
    }

    @Test
    fun dismissingTheSuggestionHidesItForGood() = runComposeUiTest {
        val f = Fixture(GOOGLE)
        setContent { Phone { CodesScreen(f.app.codes, f.app) } }
        onNodeWithContentDescription("Dispensar aviso").performClick()
        waitForIdle()
        onNodeWithText("Agrupar").assertDoesNotExist()
        assertTrue(f.app.repo.vault.value.settings.groupSuggestionDismissed)
        f.scope.cancel()
    }

    @Test
    fun statesCaptures() {
        runComposeUiTest {
            val f = Fixture(GOOGLE, WORK, LOOSE)
            f.group("Google", f.ids("Google"), expanded = false)
            f.group("Trabalho", f.ids("DigitalOcean") + f.ids("AWS") + f.ids("Cloudflare"), expanded = false)
            setContent { Phone { CodesScreen(f.app.codes, f.app) } }
            capture("groups-1-9-collapsed")
            f.scope.cancel()
        }
        runComposeUiTest {
            val f = Fixture(GOOGLE, WORK, LOOSE)
            f.group("Google", f.ids("Google"), expanded = false)
            setContent { Phone { CodesScreen(f.app.codes, f.app) } }
            onNodeWithContentDescription("Buscar").performClick()
            f.app.codes.query.value = "gmail"
            waitForIdle()
            onNodeWithText("3 de 5").assertExists()
            capture("groups-1-9-search")
            f.scope.cancel()
        }
        runComposeUiTest {
            val f = Fixture(GOOGLE, WORK, LOOSE)
            f.group("Google", f.ids("Google"))
            setContent { Phone { CodesScreen(f.app.codes, f.app) } }
            onNodeWithText("Vortex").performClick()
            capture("groups-1-9-copied")
            f.scope.cancel()
        }
        runComposeUiTest {
            val f = Fixture(GOOGLE, listOf(Acc("Cloudflare", "ti@padariaestrela.com.br"), Acc("Bitwarden", "sid@proton.me")))
            f.group("Google", f.ids("Google"), expanded = false)
            f.group("Clientes da consultoria de tecnologia", f.ids("Cloudflare"))
            setContent { Phone { CodesScreen(f.app.codes, f.app) } }
            onNodeWithText("1 conta").assertExists()
            capture("groups-1-9-long-name")
            f.scope.cancel()
        }
    }

    @Test
    fun groupsStayHiddenFromTheListWhenTheirIdIsMissing() = runComposeUiTest {
        val f = Fixture(GOOGLE)
        f.group("Google", f.ids("Google"))
        runBlocking { f.app.groups.delete(f.app.repo.vault.value.groups.single().id) }
        setContent { Phone { CodesScreen(f.app.codes, f.app) } }
        assertEquals(0, onAllNodesWithTag("group-header").fetchSemanticsNodes().size)
        assertNull(f.app.groups.notice.value)
        f.scope.cancel()
    }

    @Test
    fun tappingAHeaderWhileSearchingDoesNotChangeTheSavedState() = runComposeUiTest {
        val f = Fixture(GOOGLE, LOOSE)
        f.group("Google", f.ids("Google"), expanded = false)
        setContent { Phone { CodesScreen(f.app.codes, f.app) } }
        onNodeWithContentDescription("Buscar").performClick()
        f.app.codes.query.value = "gmail"
        waitForIdle()
        onNodeWithText("3 de 5").performClick()
        waitForIdle()
        assertEquals(false, f.app.repo.vault.value.groups.single().expanded)
        f.scope.cancel()
    }

    @Test
    fun aHeaderToggleAndASuggestionThatCannotBeSavedShowTheErrorInsteadOfCrashing() = runComposeUiTest {
        val f = Fixture(GOOGLE, WORK)
        val work = f.group("Trabalho", f.ids("DigitalOcean") + f.ids("AWS") + f.ids("Cloudflare"), expanded = false)
        setContent { Phone { CodesScreen(f.app.codes, f.app) } }
        f.platform.secureStore.failWrites = true

        onNodeWithText("Trabalho").performClick()
        waitForIdle()
        onNodeWithText("Não foi possível atualizar o grupo.").assertExists()
        assertEquals(false, f.app.repo.vault.value.groups.first { it.id == work }.expanded)

        onNodeWithText("Agrupar").performClick()
        waitForIdle()
        onNodeWithText("Não foi possível salvar o grupo.").assertExists()
        assertEquals(1, f.app.repo.vault.value.groups.size)
        f.scope.cancel()
    }

    @Test
    fun renamingAndDeletingAGroupThatCannotBeSavedShowTheErrorOnTheList() = runComposeUiTest {
        val f = Fixture(GOOGLE)
        val id = f.group("Google", f.ids("Google"))
        f.app.push(Route.GroupActions(id))
        setContent { Phone { Routed(f) } }
        f.platform.secureStore.failWrites = true
        onNodeWithText("Renomear").performClick()
        waitForIdle()
        onNode(hasSetTextAction()).performTextInput(" 2")
        onNodeWithText("Salvar").performClick()
        waitForIdle()
        onNodeWithText("Não foi possível salvar o grupo.").assertExists()
        assertEquals("Google", f.app.repo.vault.value.groups.single().name)
        assertEquals(Route.Codes, f.app.route.value)

        f.app.push(Route.GroupActions(id))
        waitForIdle()
        onNodeWithText("Excluir grupo").performClick()
        waitForIdle()
        onAllNodesWithText("Excluir grupo").onLast().performClick()
        waitForIdle()
        onNodeWithText("Não foi possível excluir o grupo.").assertExists()
        assertEquals(1, f.app.repo.vault.value.groups.size)
        f.scope.cancel()
    }
}
