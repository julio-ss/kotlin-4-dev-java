package br.jss.filezire.client.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import br.jss.filezire.client.AppController
import br.jss.filezire.client.userMessage
import br.jss.filezire.shared.Role
import br.jss.filezire.shared.dto.CategoryDto
import br.jss.filezire.shared.dto.CreateUserRequest
import br.jss.filezire.shared.dto.ProductDto
import br.jss.filezire.shared.dto.SaveCategoryRequest
import br.jss.filezire.shared.dto.SaveProductRequest
import br.jss.filezire.shared.dto.UpdateUserRequest
import br.jss.filezire.shared.dto.UserDto
import kotlinx.coroutines.launch
import java.security.SecureRandom

private val tabs = listOf("Usuários", "Categorias", "Produtos", "Assinaturas padrão", "Auditoria")

@Composable
fun AdminScreen(app: AppController) {
    if (!app.isAdmin) { ErrorBanner("Acesso restrito ao administrador"); return }
    var tab by remember { mutableStateOf(0) }
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("Administração", style = MaterialTheme.typography.headlineSmall)
        PrimaryTabRow(selectedTabIndex = tab) {
            tabs.forEachIndexed { i, t -> Tab(tab == i, { tab = i }, text = { Text(t) }) }
        }
        when (tab) {
            0 -> UsersTab(app)
            1 -> CategoriesTab(app)
            2 -> ProductsTab(app)
            3 -> DefaultSubscriptionsTab(app)
            4 -> AuditTab(app)
        }
    }
}

/** Executa uma ação de admin mostrando erro/sucesso e recarregando a lista. */
@Composable
private fun rememberAction(app: AppController, reload: () -> Unit): (String, suspend () -> Unit) -> Unit {
    val scope = rememberCoroutineScope()
    return { success, block ->
        scope.launch {
            try { block(); app.notify(success); reload() } catch (e: Exception) { app.notify(e.userMessage()) }
        }
    }
}

// ---------- usuários ----------

@Composable
private fun UsersTab(app: AppController) {
    val api = app.api ?: return
    val users = rememberLoad(Unit) { api.users() }
    val act = rememberAction(app, users.reload)
    var editing by remember { mutableStateOf<UserDto?>(null) }
    var creating by remember { mutableStateOf(false) }
    var shownPassword by remember { mutableStateOf<Pair<String, String>?>(null) }
    var resetting by remember { mutableStateOf<UserDto?>(null) }

    Section("Usuários", trailing = { Button(onClick = { creating = true }) { Text("Novo usuário") } }) {
        LoadView(users) { list ->
            list.sortedBy { it.displayName.lowercase() }.forEachIndexed { i, u ->
                if (i > 0) HorizontalDivider()
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(u.displayName + if (!u.active) "  (desativado)" else "", style = MaterialTheme.typography.bodyMedium)
                        Text("${u.login} · ${roleName(u.role)}" + if (u.mustChangePassword) " · troca de senha pendente" else "", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = { editing = u }) { Text("Editar") }
                    // A própria senha se troca em Preferências (redefinir aqui trancaria o admin fora).
                    if (u.id != app.user?.id) TextButton(onClick = { resetting = u }) { Text("Redefinir senha") }
                    if (u.id != app.user?.id) TextButton(onClick = {
                        act(if (u.active) "Usuário desativado" else "Usuário reativado") { api.updateUser(u.id, UpdateUserRequest(active = !u.active)) }
                    }) { Text(if (u.active) "Desativar" else "Reativar") }
                }
            }
        }
    }

    if (creating) UserDialog(null, onDismiss = { creating = false }) { login, name, role ->
        creating = false
        val pw = temporaryPassword()
        act("Usuário criado") { api.createUser(CreateUserRequest(login, name, role, pw)); shownPassword = login to pw }
    }
    editing?.let { u ->
        UserDialog(u, onDismiss = { editing = null }) { _, name, role ->
            editing = null
            act("Usuário atualizado") { api.updateUser(u.id, UpdateUserRequest(displayName = name, role = role)) }
        }
    }
    resetting?.let { u ->
        ConfirmDialog(
            "Redefinir senha de ${u.login}",
            "A senha atual de ${u.displayName} deixa de valer agora, as sessões abertas são encerradas e uma senha temporária será exibida uma única vez. No próximo acesso, a troca é obrigatória.",
            "Redefinir",
            onConfirm = {
                resetting = null
                val pw = temporaryPassword()
                act("Senha redefinida") { api.updateUser(u.id, UpdateUserRequest(resetPassword = pw)); shownPassword = u.login to pw }
            },
            onDismiss = { resetting = null },
        )
    }
    shownPassword?.let { (login, pw) ->
        AlertDialog(
            onDismissRequest = { shownPassword = null },
            title = { Text("Senha temporária de $login") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    MonoText(pw, size = 18)
                    Text("Entregue ao usuário por um canal seguro. Ela não será exibida de novo; no primeiro acesso a troca é obrigatória.", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = { TextButton(onClick = { shownPassword = null }) { Text("OK") } },
        )
    }
}

private fun temporaryPassword(): String {
    val chars = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnpqrstuvwxyz23456789"
    val rnd = SecureRandom()
    return (1..14).map { chars[rnd.nextInt(chars.length)] }.joinToString("")
}

@Composable
private fun UserDialog(user: UserDto?, onDismiss: () -> Unit, onSave: (String, String, Role) -> Unit) {
    var login by remember { mutableStateOf(user?.login.orEmpty()) }
    var name by remember { mutableStateOf(user?.displayName.orEmpty()) }
    var role by remember { mutableStateOf(user?.role ?: Role.READER) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (user == null) "Novo usuário" else "Editar ${user.login}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(login, { login = it }, label = { Text("Login") }, singleLine = true, enabled = user == null)
                OutlinedTextField(name, { name = it }, label = { Text("Nome") }, singleLine = true)
                Text("Perfil", style = MaterialTheme.typography.labelLarge)
                Role.entries.forEach { r ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.material3.RadioButton(role == r, { role = r })
                        Text(roleName(r) + when (r) {
                            Role.ADMIN -> " — gerencia usuários, catálogo e descontinua versões"
                            Role.PUBLISHER -> " — envia e publica versões"
                            Role.READER -> " — consulta e baixa"
                        }, style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (user == null) Text("Uma senha temporária será gerada.", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = { onSave(login.trim(), name.trim(), role) }, enabled = login.isNotBlank() && name.isNotBlank()) { Text("Salvar") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

// ---------- categorias ----------

@Composable
private fun CategoriesTab(app: AppController) {
    val api = app.api ?: return
    val cats = rememberLoad(Unit) { api.categories() }
    val act = rememberAction(app, cats.reload)
    var editing by remember { mutableStateOf<CategoryDto?>(null) }
    var creating by remember { mutableStateOf(false) }
    Section("Categorias (tipos de arquivo)", trailing = { Button(onClick = { creating = true }) { Text("Nova categoria") } }) {
        LoadView(cats) { list ->
            list.forEachIndexed { i, c ->
                if (i > 0) HorizontalDivider()
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(c.name)
                        Text(c.slug + if (c.releaseNotesRequired) " · release notes obrigatório" else "", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = { editing = c }) { Text("Editar") }
                }
            }
        }
    }
    if (creating || editing != null) {
        val c = editing
        CategoryDialog(c, onDismiss = { creating = false; editing = null }) { req ->
            creating = false; editing = null
            act("Categoria salva") { if (c == null) api.createCategory(req) else api.updateCategory(c.id, req); app.notify("Catálogo atualizado") }
        }
    }
}

@Composable
private fun CategoryDialog(c: CategoryDto?, onDismiss: () -> Unit, onSave: (SaveCategoryRequest) -> Unit) {
    var name by remember { mutableStateOf(c?.name.orEmpty()) }
    var slug by remember { mutableStateOf(c?.slug.orEmpty()) }
    var required by remember { mutableStateOf(c?.releaseNotesRequired ?: false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (c == null) "Nova categoria" else "Editar categoria") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it; if (c == null) slug = slugify(it) }, label = { Text("Nome") }, singleLine = true)
                OutlinedTextField(slug, { slug = it }, label = { Text("Identificador (slug)") }, singleLine = true)
                CheckRow("Release notes obrigatório", required, { required = it })
            }
        },
        confirmButton = { TextButton(onClick = { onSave(SaveCategoryRequest(name.trim(), slug.trim(), required)) }, enabled = name.isNotBlank() && slug.isNotBlank()) { Text("Salvar") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

private fun slugify(s: String) = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD)
    .replace(Regex("\\p{M}"), "").lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')

// ---------- produtos ----------

@Composable
private fun ProductsTab(app: AppController) {
    val api = app.api ?: return
    val cats = rememberLoad(Unit) { api.categories() }
    var categoryId by remember { mutableStateOf<String?>(null) }
    LoadView(cats) { list ->
        val selected = categoryId ?: list.firstOrNull()?.id ?: return@LoadView
        val products = rememberLoad(selected) { api.products(selected, includeInactive = true) }
        val act = rememberAction(app, products.reload)
        var editing by remember { mutableStateOf<ProductDto?>(null) }
        var creating by remember { mutableStateOf(false) }
        var menu by remember { mutableStateOf(false) }
        Section("Produtos", trailing = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                androidx.compose.foundation.layout.Box {
                    OutlinedButton(onClick = { menu = true }) { Text("Categoria: ${list.first { it.id == selected }.name}") }
                    DropdownMenu(menu, { menu = false }) {
                        list.forEach { c -> DropdownMenuItem({ Text(c.name) }, { categoryId = c.id; menu = false }) }
                    }
                }
                Button(onClick = { creating = true }) { Text("Novo produto") }
            }
        }) {
            LoadView(products) { ps ->
                if (ps.isEmpty()) Text("Nenhum produto nesta categoria.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                ps.forEachIndexed { i, p ->
                    if (i > 0) HorizontalDivider()
                    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(p.name + if (!p.active) "  (inativo)" else "")
                            if (p.description.isNotBlank()) Text(p.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        TextButton(onClick = { editing = p }) { Text("Editar") }
                        TextButton(onClick = { act(if (p.active) "Produto desativado" else "Produto reativado") { api.updateProduct(p.id, SaveProductRequest(p.categoryId, p.name, p.description, !p.active)) } }) {
                            Text(if (p.active) "Desativar" else "Reativar")
                        }
                    }
                }
            }
        }
        if (creating || editing != null) {
            val p = editing
            ProductDialog(p, onDismiss = { creating = false; editing = null }) { name, desc ->
                creating = false; editing = null
                act("Produto salvo") {
                    if (p == null) api.createProduct(SaveProductRequest(selected, name, desc))
                    else api.updateProduct(p.id, SaveProductRequest(p.categoryId, name, desc, p.active))
                }
            }
        }
    }
}

@Composable
private fun ProductDialog(p: ProductDto?, onDismiss: () -> Unit, onSave: (String, String) -> Unit) {
    var name by remember { mutableStateOf(p?.name.orEmpty()) }
    var desc by remember { mutableStateOf(p?.description.orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (p == null) "Novo produto" else "Editar produto") },
        text = {
            Column(Modifier.width(420.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Nome") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(desc, { desc = it }, label = { Text("Descrição") }, minLines = 2, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = { TextButton(onClick = { onSave(name.trim(), desc.trim()) }, enabled = name.isNotBlank()) { Text("Salvar") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

// ---------- assinaturas padrão ----------

@Composable
private fun DefaultSubscriptionsTab(app: AppController) {
    val api = app.api ?: return
    val data = rememberLoad(Unit) { api.categories() to api.defaultSubscriptions().toSet() }
    val act = rememberAction(app, data.reload)
    var selected by remember { mutableStateOf<Set<String>?>(null) }
    Section("Assinaturas padrão para novos usuários") {
        Text("Categorias que um usuário novo já acompanha ao ser criado. Cada usuário pode mudar depois em Preferências.", style = MaterialTheme.typography.bodySmall)
        LoadView(data) { (cats, subs) ->
            val current = selected ?: subs
            cats.forEach { c ->
                CheckRow(c.name, c.id in current, { on -> selected = if (on) current + c.id else current - c.id })
            }
            Button(onClick = { act("Assinaturas padrão salvas") { api.setDefaultSubscriptions(current.toList()) } }) { Text("Salvar") }
        }
    }
}

// ---------- auditoria ----------

@Composable
private fun AuditTab(app: AppController) {
    val api = app.api ?: return
    var before by remember { mutableStateOf<Long?>(null) }
    val page = rememberLoad(before) { api.audit(before) }
    Section("Auditoria", trailing = {
        Row {
            if (before != null) TextButton(onClick = { before = null }) { Text("Mais recentes") }
            page.value?.lastOrNull()?.let { last -> if (page.value!!.size >= 200) TextButton(onClick = { before = last.id }) { Text("Mais antigos") } }
        }
    }) {
        LoadView(page) { list ->
            if (list.isEmpty()) Text("Sem registros.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            list.forEach { e ->
                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    MonoText(formatDate(e.at), Modifier.width(130.dp), size = 11)
                    Text(e.user ?: "sistema", Modifier.width(140.dp), style = MaterialTheme.typography.bodySmall)
                    Text(auditLabel(e.action), Modifier.width(220.dp), style = MaterialTheme.typography.bodySmall.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold))
                    Text(auditDetails(e.details), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

private val auditLabels = mapOf(
    "LOGIN_SUCCESS" to "Login",
    "LOGIN_FAILED" to "Login recusado",
    "ACCOUNT_LOCKED" to "Conta bloqueada",
    "PASSWORD_CHANGED" to "Senha alterada",
    "REFRESH_REUSE_DETECTED" to "Sessão reutilizada (revogada)",
    "ADMIN_BOOTSTRAPPED" to "Admin inicial criado",
    "USER_CREATED" to "Usuário criado",
    "USER_UPDATED" to "Usuário alterado",
    "VERSION_CREATED" to "Rascunho criado",
    "DUPLICATE_RESERVATION" to "Duplicidade com ressalva",
    "FILE_UPLOADED" to "Arquivo enviado",
    "UPLOAD_HASH_MISMATCH" to "Envio corrompido (descartado)",
    "VERSION_PUBLISHED" to "Versão publicada",
    "VERSION_DISCONTINUED" to "Versão descontinuada",
    "RELEASE_NOTES_EDITED" to "Release notes corrigido",
    "DRAFT_DELETED" to "Rascunho excluído",
)

private fun auditLabel(action: String) = auditLabels[action] ?: action

private val detailNames = mapOf(
    "number" to "versão", "size" to "tamanho", "sha256" to "SHA-256", "reason" to "motivo", "note" to "observação",
    "login" to "login", "role" to "perfil", "product" to "produto", "files" to "arquivos",
)

/** Detalhes gravados em JSON viram "chave: valor"; hashes e ids são encurtados. */
private fun auditDetails(details: String?): String {
    if (details.isNullOrBlank()) return ""
    val obj = runCatching { br.jss.filezire.client.api.ClientJson.parseToJsonElement(details) as? kotlinx.serialization.json.JsonObject }.getOrNull()
        ?: return details
    return obj.entries.joinToString(" · ") { (k, v) ->
        val raw = (v as? kotlinx.serialization.json.JsonPrimitive)?.content ?: v.toString()
        val value = when {
            k == "size" -> raw.toLongOrNull()?.let { formatBytes(it) } ?: raw
            raw.length >= 32 && raw.matches(Regex("[0-9a-fA-F-]+")) -> raw.take(12) + "…"
            else -> raw
        }
        "${detailNames[k] ?: k}: $value"
    }
}
