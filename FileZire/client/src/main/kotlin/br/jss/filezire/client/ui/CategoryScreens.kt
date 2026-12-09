package br.jss.filezire.client.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import br.jss.filezire.client.AppController
import br.jss.filezire.client.Route
import br.jss.filezire.client.userMessage
import br.jss.filezire.shared.dto.ProductDto
import br.jss.filezire.shared.dto.SaveProductRequest
import kotlinx.coroutines.launch

/** Visão de uma categoria (ex.: Manual): produtos e a ação "Adicionar arquivo". */
@Composable
fun CategoryScreen(app: AppController, categoryId: String) {
    val api = app.api ?: return
    val data = rememberLoad(categoryId, app.catalogChanged) {
        api.categories().first { it.id == categoryId } to api.products(categoryId)
    }
    LoadView(data) { (category, products) ->
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(category.name, style = MaterialTheme.typography.headlineSmall)
                    Text(
                        if (category.releaseNotesRequired) "Release notes obrigatório nesta categoria" else "Release notes opcional",
                        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (app.canPublish) Button(onClick = { app.navigate(Route.AddFile(categoryId)) }) {
                    Icon(Icons.Outlined.Add, null); Spacer(Modifier.width(6.dp)); Text("Adicionar arquivo")
                }
            }
            Section("Produtos (${products.size})") {
                if (products.isEmpty()) Text(
                    "Nenhum produto em ${category.name}." + if (app.canPublish) " Use \"Adicionar arquivo\" para cadastrar o primeiro." else "",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                products.forEachIndexed { i, p ->
                    if (i > 0) HorizontalDivider()
                    ProductRow(app, p)
                }
            }
        }
    }
}

@Composable
private fun ProductRow(app: AppController, p: ProductDto) {
    val api = app.api ?: return
    val versions = rememberLoad(p.id, app.catalogChanged) { api.versions(p.id) }
    Row(
        Modifier.fillMaxWidth().clickable { app.navigate(Route.Product(p.id)) }.padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(p.name, style = MaterialTheme.typography.bodyLarge)
            if (p.description.isNotBlank()) Text(p.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        val latest = versions.value?.firstOrNull()
        when {
            versions.value == null -> {}
            latest == null -> Text("sem versões", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            else -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("última:", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                MonoText(latest.number, size = 13)
                ReleaseTypeChip(latest.releaseType)
                StatusChip(latest.status, latest.duplicateWithReservation)
            }
        }
    }
}

/**
 * "Adicionar arquivo" a partir da categoria: escolhe (ou cadastra) o produto
 * e segue no mesmo assistente da "Nova versão".
 */
@Composable
fun AddFileScreen(app: AppController, categoryId: String) {
    val api = app.api ?: return
    var reload by remember { mutableStateOf(0) }
    val data = rememberLoad(categoryId, reload) {
        api.categories().first { it.id == categoryId } to api.products(categoryId)
    }
    var productId by remember(categoryId) { mutableStateOf<String?>(null) }
    var step by remember(categoryId) { mutableStateOf(0) }
    var creating by remember { mutableStateOf(false) }

    LoadView(data) { (category, products) ->
        androidx.compose.runtime.LaunchedEffect(products) { if (productId == null && products.size == 1) productId = products.single().id }
        val selected = products.firstOrNull { it.id == productId }

        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            TextButton(onClick = { app.navigate(Route.Category(categoryId)) }) { Text("← ${category.name}") }
            Text("Adicionar arquivo em ${category.name}", style = MaterialTheme.typography.headlineSmall)

            Section("Produto") {
                if (step > 0 && selected != null) {
                    Text(selected.name, style = MaterialTheme.typography.bodyLarge) // travado depois do 1º passo
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (products.isNotEmpty()) ProductPicker(products, selected) { productId = it.id; step = 0 }
                        OutlinedButton(onClick = { creating = true }) { Text("Novo produto") }
                    }
                    when {
                        products.isEmpty() -> Text(
                            "Ainda não há produtos em ${category.name}. Use \"Novo produto\" para cadastrar o produto ao qual o arquivo pertence.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
                        )
                        selected == null -> Text(
                            "Escolha a qual produto o arquivo pertence (ex.: o terminal ou o sistema do manual).",
                            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }

            selected?.let { p ->
                key(p.id) { UploadWizardScreen(app, p.id, null, embedded = true, onStepChange = { step = it }) }
            }
        }

        if (creating) NewProductDialog(category.name, onDismiss = { creating = false }) { name, desc, onError ->
            api.createProduct(SaveProductRequest(categoryId, name, desc)).also {
                creating = false
                productId = it.id
                reload++
                app.notify("Produto ${it.name} cadastrado")
            }
        }
    }
}

@Composable
private fun ProductPicker(products: List<ProductDto>, selected: ProductDto?, onPick: (ProductDto) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }) {
            Text(selected?.name ?: "Escolher produto…")
            Icon(Icons.Outlined.ExpandMore, null)
        }
        DropdownMenu(open, { open = false }) {
            products.forEach { p -> DropdownMenuItem({ Text(p.name) }, { open = false; onPick(p) }) }
        }
    }
}

@Composable
private fun NewProductDialog(categoryName: String, onDismiss: () -> Unit, onSave: suspend (String, String, (String) -> Unit) -> Unit) {
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    var desc by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Novo produto em $categoryName") },
        text = {
            Column(Modifier.width(420.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Nome") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                SpellTextField(desc, { desc = it }, label = { Text("Descrição (opcional)") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                ErrorBanner(error)
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank() && !busy, onClick = {
                busy = true; error = null
                scope.launch {
                    try { onSave(name.trim(), desc.trim()) { error = it } } catch (e: Exception) { error = e.userMessage() }
                    busy = false
                }
            }) { Text("Cadastrar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}
