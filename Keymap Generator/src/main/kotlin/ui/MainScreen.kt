package ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import viewmodel.MainViewModel

@Composable
fun MainScreen(viewModel: MainViewModel) {
    Row(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Column(modifier = Modifier.weight(1f)) {
            TextField(
                value = viewModel.searchQuery.value,
                onValueChange = { viewModel.searchQuery.value = it },
                label = { Text("Pesquisar adquirente") },
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(Modifier.height(16.dp))

            LazyColumn {
                val filtered = viewModel.acquirers.filter {
                    it.name.contains(viewModel.searchQuery.value, ignoreCase = true)
                }
                items(filtered) { acquirer ->
                    Row(modifier = Modifier.fillMaxWidth().padding(8.dp)) {
                        Checkbox(
                            checked = viewModel.selectedAcquirers.contains(acquirer),
                            onCheckedChange = { viewModel.toggleSelection(acquirer) }
                        )
                        Text(acquirer.name)
                    }
                }
            }

            Spacer(Modifier.height(16.dp))

            Button(onClick = {
                viewModel.generateFile("keymap.dat")
            }) {
                Text("Gerar keymap.dat")
            }
        }

        Column(modifier = Modifier.weight(1f).padding(start = 16.dp)) {
            Text("Keymaps Selecionados:")
            viewModel.selectedAcquirers.forEach { acquirer ->
                Text(acquirer.name)
                acquirer.keyMaps.forEach {
                    Text(it.toFormattedString())
                }
            }
        }
    }
}
