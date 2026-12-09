package br.jss.filezire.client

import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.runDesktopComposeUiTest
import br.jss.filezire.client.api.ApiClient
import br.jss.filezire.client.api.InMemoryTokenStore
import br.jss.filezire.client.ui.AdminScreen
import br.jss.filezire.client.ui.ChangePasswordScreen
import br.jss.filezire.client.ui.FileZireTheme
import br.jss.filezire.client.ui.LoginScreen
import br.jss.filezire.client.ui.MainShell
import br.jss.filezire.client.ui.SetupScreen
import br.jss.filezire.shared.dto.SaveProductRequest
import io.ktor.client.engine.cio.CIO
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assumptions.assumeTrue
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import javax.imageio.ImageIO
import kotlin.random.Random
import kotlin.test.Test

/**
 * Percorre as telas do cliente contra um servidor real, renderizando fora da tela,
 * e salva uma imagem de cada passo em client/build/ui-tour. Só roda com FILEZIRE_IT_URL.
 */
@OptIn(ExperimentalTestApi::class)
class UiTourIT {
    private val url: String? = System.getenv("FILEZIRE_IT_URL")
    private val adminPassword = System.getenv("FILEZIRE_IT_ADMIN_PASSWORD") ?: "admin-dev-123-it"
    private val out: Path = Paths.get("build/ui-tour").also { Files.createDirectories(it) }
    private var shot = 0

    @Test
    fun tour() {
        assumeTrue(url != null, "FILEZIRE_IT_URL não definido")
        val productName = "Terminal POS X9"
        // produto de demonstração (criado uma vez)
        runBlocking {
            adminApi().use { api ->
                val so = api.categories().first { it.slug == "sistema-operacional" }
                if (api.products(so.id).none { it.name == productName }) {
                    api.createProduct(SaveProductRequest(so.id, productName, "Terminal de pagamento com Android 13"))
                }
            }
        }
        val dir = Files.createTempDirectory("fz-ui")
        val upload = dir.resolve("pos-x9-os-3.1.0.img").also { Files.write(it, Random.nextBytes(20 * 1024 * 1024)) }
        val app = AppController(CoroutineScope(SupervisorJob() + Dispatchers.Default), dir)
        app.filePicker = { _, _ -> listOf(upload.toString()) }
        // nome longo: tem que aparecer inteiro na lista de versões
        val number = "3.1." + (System.currentTimeMillis() / 1000 % 100000) + " build de homologação noturna"

        runDesktopComposeUiTest(1280, 860) {
            setContent {
                FileZireTheme {
                    when (app.screen) {
                        AppScreen.Setup -> SetupScreen(app)
                        AppScreen.Login -> LoginScreen(app)
                        AppScreen.ChangePassword -> ChangePasswordScreen(app)
                        AppScreen.Main -> MainShell(app)
                    }
                }
            }
            save("setup")
            field("Endereço do servidor").performTextReplacement(url!!)
            click("Conectar")
            waitText("Entrar")
            save("login")
            field("Login").performTextInput("admin")
            field("Senha").performTextInput("senha-errada")
            click("Entrar")
            waitText("Login ou senha inválidos", substring = true)
            save("login-erro")
            field("Senha").performTextInput(adminPassword)
            click("Entrar")
            waitText("CATÁLOGO")
            waitText("Novidades recentes")
            save("home")

            // catálogo → produto
            click("Sistema Operacional")
            waitText(productName)
            click(productName)
            waitText("Nova versão")
            save("produto")

            // assistente de nova versão
            click("Nova versão")
            waitText("Nome da versão")
            field("Nome da versão").performTextInput(number)
            click("Teste — homologação, não usar em campo")
            click("Adicionar arquivo principal")
            waitHashed()
            save("wizard-1-arquivos")
            click("Verificar duplicidade")
            waitText("Nenhuma duplicidade", substring = true)
            save("wizard-2-duplicidade")
            click("Continuar")
            waitText("Novidades *")
            click("Revisar") // deve estar desabilitado: release notes obrigatório
            save("wizard-3-notes-vazio")
            field("Novidades *").performTextInput("- Suporte a pagamento por aproximação (NFC)\n- Novo gerenciador de impressão")
            field("Correções *").performTextInput("- Corrige travamento na impresão do comprovante")
            // corretor do Windows: "impresão" sublinhada (só quando o pt-BR do Windows está disponível)
            if (runBlocking { br.jss.filezire.client.platform.SpellChecker.activeLanguage() }?.startsWith("pt") == true) {
                waitUntil(timeoutMillis = 10_000) {
                    onAllNodes(androidx.compose.ui.test.hasContentDescription("Erros de ortografia: impresão")).fetchSemanticsNodes().isNotEmpty()
                }
            }
            save("wizard-3-notes")
            click("Revisar")
            waitText("Criar e enviar")
            save("wizard-4-revisao")
            click("Criar e enviar")
            waitText("Envio dos arquivos")
            save("wizard-5-enviando")
            waitUntil(timeoutMillis = 60_000) { onAllNodesWithText("Aguardando o envio", substring = true).fetchSemanticsNodes().isEmpty() }
            save("wizard-5-pronto")
            click("Publicar versão")
            waitText("Release notes", substring = true)
            waitText("Publicada")
            waitText("TESTE")
            save("versao-publicada")
            // Admin promove o build de teste para produção, com motivo
            click("Marcar como Produção")
            waitText("Motivo (ex.: homologado no lote piloto)")
            field("Motivo (ex.: homologado no lote piloto)").performTextInput("Homologado no lote piloto de 50 terminais")
            save("versao-reclassificar")
            onAllNodesWithText("Marcar como Produção").onLast().performClick()
            waitText("PRODUÇÃO")
            waitText("Marcar como Teste")
            save("versao-producao")

            // duplicidade: mesmo número e mesmo arquivo de novo
            click("← Sistema Operacional / $productName")
            waitText("Nova versão")
            save("produto-com-versao")
            click("Nova versão")
            waitText("Nome da versão")
            field("Nome da versão").performTextInput(number)
            click("Produção — liberada para uso em campo")
            click("Adicionar arquivo principal")
            waitHashed()
            click("Verificar duplicidade")
            waitText("Duplicidade encontrada")
            save("dup-bloqueada")
            click("Duplicidade com ressalva")
            waitText("Observação (por que publicar mesmo assim)")
            field("Observação (por que publicar mesmo assim)").performTextInput("Mesmo build")
            save("dup-ressalva-curta")
            field("Observação (por que publicar mesmo assim)").performTextInput(" reempacotado para o lote B de clientes")
            save("dup-ressalva-ok")

            // telas do topo e menu
            app.navigate(Route.Transfers); waitText("Envios (", substring = true); save("transferencias")
            app.navigate(Route.Notifications); waitText("Avisos das categorias", substring = true); waitIdleLoad(); save("novidades")
            app.navigate(Route.Search("aproximacao")); waitText("resultado(s)", substring = true); save("busca-sem-acento")
            app.navigate(Route.Preferences); waitText("Notificações"); waitIdleLoad(); save("preferencias")
            app.navigate(Route.Admin); waitText("Novo usuário"); waitIdleLoad(); save("admin-usuarios")
            click("Categorias"); waitText("Nova categoria"); waitIdleLoad(); save("admin-categorias")
            click("Produtos"); waitText("Novo produto"); waitIdleLoad(); save("admin-produtos")
            click("Assinaturas padrão"); waitText("Assinaturas padrão para novos usuários"); waitIdleLoad(); save("admin-assinaturas")
            click("Auditoria"); waitIdleLoad(); save("admin-auditoria")
            app.navigate(Route.Admin)

            // versão publicada: ações do admin
            val versionId = runBlocking { app.api!!.search(number).first().versionId }
            app.navigate(Route.Version(versionId)); waitText("Descontinuar"); save("versao-admin")
            click("Corrigir texto"); waitText("Corrigir release notes"); save("dialogo-corrigir-notes")
            click("Cancelar")
            click("Descontinuar"); waitText("A versão continuará visível", substring = true); save("dialogo-descontinuar")
            click("Cancelar")

            // avisos rápidos somem sozinhos (4 s cada)
            repeat(10) { mainClock.advanceTimeBy(5_000); waitForIdle() }
            check(app.messages.isEmpty()) { "Avisos não sumiram: ${app.messages.toList()}" }

            // rótulo da caixa de seleção é clicável
            app.navigate(Route.Notifications); waitText("Só não lidas")
            click("Só não lidas")
            onNode(androidx.compose.ui.test.isToggleable()).assertIsOn()
            save("novidades-so-nao-lidas")
        }
    }

    @Test
    fun readerTour() {
        assumeTrue(url != null, "FILEZIRE_IT_URL não definido")
        val login = "leitor" + System.currentTimeMillis().toString(36)
        runBlocking {
            adminApi().use { api ->
                api.createUser(br.jss.filezire.shared.dto.CreateUserRequest(login, "Maria Leitora", br.jss.filezire.shared.Role.READER, "temporaria-123"))
            }
        }
        val dir = Files.createTempDirectory("fz-ui-reader")
        val app = AppController(CoroutineScope(SupervisorJob() + Dispatchers.Default), dir)
        app.updateSettings { it.copy(downloadDir = dir.resolve("downloads").toString()) } // nunca na pasta real do usuário
        runDesktopComposeUiTest(1280, 860) {
            setContent {
                FileZireTheme {
                    when (app.screen) {
                        AppScreen.Setup -> SetupScreen(app)
                        AppScreen.Login -> LoginScreen(app)
                        AppScreen.ChangePassword -> ChangePasswordScreen(app)
                        AppScreen.Main -> MainShell(app)
                    }
                }
            }
            field("Endereço do servidor").performTextReplacement(url!!)
            click("Conectar")
            field("Login").performTextInput(login)
            field("Senha").performTextInput("temporaria-123")
            click("Entrar")
            waitText("Troca de senha obrigatória")
            field("Senha atual (temporária)").performTextInput("temporaria-123")
            field("Nova senha (mín. 10 caracteres)").performTextInput("curta")
            field("Confirmar nova senha").performTextInput("curta")
            click("Salvar e continuar")
            waitText("pelo menos 10 caracteres", substring = true)
            save("leitor-troca-senha-erro")
            field("Nova senha (mín. 10 caracteres)").performTextReplacement("senha-da-maria-1")
            field("Confirmar nova senha").performTextReplacement("senha-da-maria-1")
            click("Salvar e continuar")
            waitText("CATÁLOGO")
            waitIdleLoad()
            save("leitor-home")
            click("Sistema Operacional"); click("Terminal POS X9")
            waitText("Versões (", substring = true)
            waitIdleLoad()
            save("leitor-produto")
            check(onAllNodesWithText("Nova versão").fetchSemanticsNodes().isEmpty()) { "Leitor não deveria ver Nova versão" }
            check(onAllNodes(androidx.compose.ui.test.hasContentDescription("Adicionar arquivo", substring = true)).fetchSemanticsNodes().isEmpty()) { "Leitor não deveria ver Adicionar arquivo" }
            onAllNodesWithText("Publicada")[0].performClick()
            waitText("Arquivos (", substring = true)
            waitIdleLoad()
            save("leitor-versao")
            check(onAllNodesWithText("Descontinuar").fetchSemanticsNodes().isEmpty()) { "Leitor não deveria ver Descontinuar" }
            check(onAllNodesWithText("Corrigir texto").fetchSemanticsNodes().isEmpty()) { "Leitor não deveria ver Corrigir texto" }
            click("Baixar")
            waitText("adicionado às transferências", substring = true)
            app.navigate(Route.Transfers)
            waitText("integridade verificada", substring = true, timeout = 60_000)
            save("leitor-download-concluido")
            click("Maria Leitora")
            waitText("Preferências")
            save("leitor-menu")
            check(onAllNodesWithText("Administração").fetchSemanticsNodes().isEmpty()) { "Leitor não deveria ver Administração" }
        }
    }

    @Test
    fun addFileFromCategory() {
        assumeTrue(url != null, "FILEZIRE_IT_URL não definido")
        // Publicador (não Admin): cadastra o produto e envia o arquivo pela categoria.
        val pubLogin = "pub" + System.currentTimeMillis().toString(36)
        adminApi().use { api ->
            runBlocking { api.createUser(br.jss.filezire.shared.dto.CreateUserRequest(pubLogin, "Paulo Publicador", br.jss.filezire.shared.Role.PUBLISHER, "temporaria-123")) }
        }
        runBlocking {
            ApiClient(url!!, InMemoryTokenStore(), CIO.create()).use { it.login(pubLogin, "temporaria-123"); it.changePassword("temporaria-123", "publicador-123") }
        }
        val dir = Files.createTempDirectory("fz-ui-add")
        val manual = dir.resolve("manual-pos-x9-rev-b.pdf").also { Files.write(it, Random.nextBytes(300 * 1024)) }
        val app = AppController(CoroutineScope(SupervisorJob() + Dispatchers.Default), dir)
        app.filePicker = { _, _ -> listOf(manual.toString()) }
        val productName = "POS X9 " + System.currentTimeMillis().toString(36)
        runDesktopComposeUiTest(1280, 860) {
            setContent { FileZireTheme { if (app.screen == AppScreen.Main) MainShell(app) else LoginScreen(app) } }
            runBlocking { app.connect(url!!, null); app.login(pubLogin, "publicador-123") }
            waitText("CATÁLOGO")
            // "+" ao lado de Manual na barra lateral
            onNode(androidx.compose.ui.test.hasContentDescription("Adicionar arquivo em Manual")).performClick()
            waitText("Adicionar arquivo em Manual")
            waitIdleLoad()
            save("add-1-escolher-produto")
            click("Novo produto")
            waitText("Novo produto em Manual")
            field("Nome").performTextInput(productName)
            save("add-2-novo-produto")
            click("Cadastrar")
            waitText("Nome da versão")
            save("add-3-produto-escolhido")
            field("Nome da versão").performTextInput("Manual de instalação (Rev. B)")
            click("Produção — liberada para uso em campo")
            click("Adicionar arquivo principal")
            waitText("manual-pos-x9-rev-b.pdf"); waitText("KB · ", substring = true, timeout = 30_000)
            click("Verificar duplicidade")
            waitText("Nenhuma duplicidade", substring = true)
            click("Continuar")
            waitText("Release notes (opcional)")
            save("add-4-notes-opcional")
            click("Revisar")
            click("Criar e enviar")
            waitUntil(timeoutMillis = 60_000) { onAllNodesWithText("Aguardando o envio", substring = true).fetchSemanticsNodes().isEmpty() && onAllNodesWithText("Publicar versão").fetchSemanticsNodes().isNotEmpty() }
            click("Publicar versão")
            waitText("Publicada")
            save("add-5-publicado")
            // a categoria lista o produto com a última versão
            app.navigate(Route.Category(runBlocking { app.api!!.categories().first { it.name == "Manual" }.id }))
            waitText(productName)
            waitIdleLoad()
            save("add-6-categoria")
            // mesmo arquivo com outro nome de versão: o conteúdo idêntico é acusado
            click("Adicionar arquivo")
            waitText("Adicionar arquivo em Manual")
            waitIdleLoad()
            if (onAllNodesWithText("Nome da versão").fetchSemanticsNodes().isEmpty()) {
                click("Escolher produto…")
                onAllNodesWithText(productName).onLast().performClick()
            }
            waitText("Nome da versão")
            field("Nome da versão").performTextInput("Guia rápido 2026")
            click("Produção — liberada para uso em campo")
            click("Adicionar arquivo principal")
            waitText("KB · ", substring = true, timeout = 30_000)
            click("Verificar duplicidade")
            waitText("é idêntico a", substring = true)
            save("add-7-mesmo-arquivo-outro-nome")
        }
    }

    /** Admin logado; num banco novo, faz a troca obrigatória da senha inicial para [adminPassword]. */
    private fun adminApi(): ApiClient = runBlocking {
        val api = ApiClient(url!!, InMemoryTokenStore(), CIO.create())
        val ok = runCatching { api.login("admin", adminPassword) }.isSuccess
        if (!ok) {
            api.login("admin", "admin-dev-123")
            api.changePassword("admin-dev-123", adminPassword)
        }
        api
    }

    // ---------- auxiliares ----------

    private fun ComposeUiTest.save(name: String) {
        waitForIdle()
        val roots = onAllNodes(isRoot()).fetchSemanticsNodes().size
        val img = onAllNodes(isRoot())[roots - 1].captureToImage().toAwtImage() // com diálogo aberto: a camada do diálogo
        ImageIO.write(img, "png", out.resolve("%02d-%s.png".format(++shot, name)).toFile())
    }

    private fun ComposeUiTest.field(label: String): SemanticsNodeInteraction =
        onNode(hasSetTextAction() and hasText(label)).also { runCatching { it.performScrollTo() }; it.performClick() }

    private fun ComposeUiTest.click(text: String) {
        waitText(text)
        val node = onAllNodesWithText(text)[0]
        runCatching { node.performScrollTo() } // dentro de área rolável: rola até ficar visível
        node.performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.waitText(text: String, substring: Boolean = false, gone: Boolean = false, timeout: Long = 20_000) {
        try {
            waitUntil(timeoutMillis = timeout) { onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty() != gone }
        } catch (e: Throwable) {
            save("FALHA-esperando-" + text.take(30).replace(Regex("[^A-Za-z0-9]+"), "_"))
            throw AssertionError("Texto não apareceu: \"$text\"", e)
        }
    }

    /** Arquivo listado e hash calculado (o trecho "MB · <hash>" aparece). */
    private fun ComposeUiTest.waitHashed() {
        waitText("pos-x9-os-3.1.0.img")
        waitText("MB · ", substring = true, timeout = 60_000)
    }

    /** Espera carregamentos assíncronos (indicador de progresso some). */
    private fun ComposeUiTest.waitIdleLoad() {
        Thread.sleep(800)
        waitForIdle()
    }
}
