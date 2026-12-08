package br.jss.filezire.client.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.AdminPanelSettings
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import br.jss.filezire.client.AppController
import br.jss.filezire.client.Route
import br.jss.filezire.client.transfer.TransferStatus
import kotlinx.coroutines.delay

@Composable
fun MainShell(app: AppController) {
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        TopBar(app)
        Row(Modifier.fillMaxSize()) {
            Sidebar(app, Modifier.width(280.dp).fillMaxHeight())
            Box(Modifier.weight(1f).fillMaxHeight()) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp)) {
                    when (val r = app.route) {
                        Route.Home -> HomeScreen(app)
                        is Route.Category -> CategoryScreen(app, r.categoryId)
                        is Route.AddFile -> AddFileScreen(app, r.categoryId)
                        is Route.Product -> ProductScreen(app, r.productId)
                        is Route.Version -> VersionDetailScreen(app, r.versionId)
                        is Route.NewVersion -> UploadWizardScreen(app, r.productId, r.draftVersionId)
                        Route.Transfers -> TransfersScreen(app)
                        Route.Notifications -> NotificationsScreen(app)
                        Route.Preferences -> PreferencesScreen(app)
                        Route.Admin -> AdminScreen(app)
                        is Route.Search -> SearchScreen(app, r.query)
                    }
                }
                SnackbarHost(app, Modifier.align(Alignment.BottomCenter).padding(16.dp))
            }
        }
    }
}

@Composable
private fun TopBar(app: AppController) {
    var query by remember { mutableStateOf("") }
    var menu by remember { mutableStateOf(false) }
    val transfers = app.transfers?.items?.collectAsState()?.value.orEmpty()
    val active = transfers.count { it.status == TransferStatus.RUNNING || it.status == TransferStatus.QUEUED }

    Row(
        Modifier.fillMaxWidth().background(Palette.Ink).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(Modifier.clickable { app.navigate(Route.Home) }, verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.foundation.Image(AppIconPainter(), null, Modifier.size(28.dp))
            Spacer(Modifier.width(8.dp))
            Text("FileZire", color = Color.White, style = MaterialTheme.typography.titleMedium)
        }
        Spacer(Modifier.width(24.dp))
        OutlinedTextField(
            query, { query = it },
            placeholder = { Text("Buscar produto, versão ou release notes…", color = Color.White.copy(alpha = 0.6f)) },
            leadingIcon = { Icon(Icons.Outlined.Search, null, tint = Color.White.copy(alpha = 0.8f)) },
            singleLine = true,
            modifier = Modifier.width(460.dp).onEnter { if (query.trim().length >= 2) app.navigate(Route.Search(query.trim())) },
            colors = TextFieldDefaults.colors(
                focusedContainerColor = Color.White.copy(alpha = 0.08f), unfocusedContainerColor = Color.White.copy(alpha = 0.08f),
                focusedTextColor = Color.White, unfocusedTextColor = Color.White,
            ),
            shape = RoundedCornerShape(8.dp),
        )
        Spacer(Modifier.weight(1f))
        if (!app.connectedLive) Text("● offline", color = Palette.Amber, style = MaterialTheme.typography.labelSmall)
        IconButton(onClick = { app.navigate(Route.Transfers) }) {
            BadgedBox(badge = { if (active > 0) Badge { Text("$active") } }) { Icon(Icons.Outlined.SwapVert, "Transferências", tint = Color.White) }
        }
        IconButton(onClick = { app.navigate(Route.Notifications) }) {
            BadgedBox(badge = { if (app.unread > 0) Badge(containerColor = Palette.Amber) { Text("${app.unread}") } }) {
                Icon(Icons.Outlined.Notifications, "Novidades", tint = Color.White)
            }
        }
        Box {
            TextButton(onClick = { menu = true }) { Text(app.user?.displayName ?: "", color = Color.White) }
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem({ Text("Preferências") }, { menu = false; app.navigate(Route.Preferences) }, leadingIcon = { Icon(Icons.Outlined.Settings, null) })
                if (app.isAdmin) DropdownMenuItem({ Text("Administração") }, { menu = false; app.navigate(Route.Admin) }, leadingIcon = { Icon(Icons.Outlined.AdminPanelSettings, null) })
                HorizontalDivider()
                DropdownMenuItem({ Text("Sair") }, { menu = false; app.logout() }, leadingIcon = { Icon(Icons.AutoMirrored.Outlined.Logout, null) })
            }
        }
    }
}

@Composable
private fun Sidebar(app: AppController, modifier: Modifier) {
    val api = app.api ?: return
    val categories = rememberLoad(app.catalogChanged) { api.categories() }
    val expanded = remember { mutableStateMapOf<String, Boolean>() }
    val selectedProduct = (app.route as? Route.Product)?.productId

    Surface(modifier, color = MaterialTheme.colorScheme.surface) {
        LazyColumn(Modifier.fillMaxSize().padding(vertical = 12.dp)) {
            item { Text("CATÁLOGO", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) }
            val list = categories.value
            if (list == null) item { LoadView(categories) {} }
            else items(list, key = { it.id }) { cat ->
                val open = expanded[cat.id] ?: false
                val current = (app.route as? Route.Category)?.categoryId == cat.id || (app.route as? Route.AddFile)?.categoryId == cat.id
                Row(
                    Modifier.fillMaxWidth()
                        .background(if (current) Palette.TealSoft else Color.Transparent)
                        .clickable { expanded[cat.id] = true; app.navigate(Route.Category(cat.id)) }
                        .padding(start = 4.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = { expanded[cat.id] = !open }, modifier = Modifier.size(32.dp)) {
                        Icon(if (open) Icons.Outlined.ExpandMore else Icons.Outlined.ChevronRight, if (open) "Recolher" else "Expandir", Modifier.size(18.dp))
                    }
                    Text(
                        cat.name, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = if (current) Palette.Teal else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f).padding(vertical = 8.dp),
                    )
                    if (app.canPublish) {
                        IconButton(onClick = { app.navigate(Route.AddFile(cat.id)) }, modifier = Modifier.size(32.dp)) {
                            Icon(Icons.Outlined.Add, "Adicionar arquivo em ${cat.name}", Modifier.size(18.dp), tint = Palette.Teal)
                        }
                    }
                }
                if (open) {
                    val products = rememberLoad(cat.id, app.catalogChanged) { api.products(cat.id) }
                    when (val p = products.value) {
                        null -> LoadView(products) {}
                        else -> if (p.isEmpty()) Text("Nenhum produto", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 42.dp, bottom = 6.dp))
                        else p.forEach { prod ->
                            val selected = prod.id == selectedProduct
                            Text(
                                prod.name,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (selected) Palette.Teal else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.fillMaxWidth()
                                    .background(if (selected) Palette.TealSoft else Color.Transparent)
                                    .clickable { app.navigate(Route.Product(prod.id)) }
                                    .padding(start = 42.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
                            )
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(12.dp)) }
        }
    }
}

@Composable
private fun SnackbarHost(app: AppController, modifier: Modifier) {
    val current = app.messages.firstOrNull() ?: return
    LaunchedEffect(current, app.messages.size) {
        delay(4000)
        if (app.messages.isNotEmpty()) app.messages.removeAt(0)
    }
    Surface(modifier.width(560.dp), shape = RoundedCornerShape(8.dp), color = Palette.Ink, shadowElevation = 6.dp) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(current, color = Color.White, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = { if (app.messages.isNotEmpty()) app.messages.removeAt(0) }) { Text("OK", color = Palette.TealSoft) }
        }
    }
}
