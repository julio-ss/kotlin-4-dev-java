package ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.Button
import androidx.compose.material.ButtonDefaults
import androidx.compose.material.Checkbox
import androidx.compose.material.CheckboxDefaults
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import model.FlagItem

@Composable
fun FlagListPanel(
    flags: List<FlagItem>,
    selectedCount: Int,
    isExecuting: Boolean,
    onToggleFlag: (String) -> Unit,
    onSelectAll: () -> Unit,
    onClearAll: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
    ) {
        Text(
            "Available Flags (${selectedCount}/${flags.size})",
            fontSize = 18.sp,
            color = Color.White,
            modifier = Modifier.padding(bottom = 12.dp)
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = onSelectAll,
                enabled = !isExecuting,
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(
                    backgroundColor = Color(0xFF2C3E50),
                    disabledBackgroundColor = Color(0xFF2C3E50)
                )
            ) {
                Text("Select All", color = Color.White, fontSize = 12.sp)
            }

            Button(
                onClick = onClearAll,
                enabled = !isExecuting,
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(
                    backgroundColor = Color(0xFF2C3E50),
                    disabledBackgroundColor = Color(0xFF2C3E50)
                )
            ) {
                Text("Clear All", color = Color.White, fontSize = 12.sp)
            }
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(vertical = 8.dp)
        ) {
            items(flags) { flag ->
                FlagItemRow(
                    flag = flag,
                    enabled = !isExecuting,
                    onToggle = { onToggleFlag(flag.id) }
                )
            }
        }
    }
}

@Composable
private fun FlagItemRow(
    flag: FlagItem,
    enabled: Boolean,
    onToggle: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF1A2332)),
            verticalAlignment = Alignment.Top
        ) {
            Checkbox(
                checked = flag.isSelected,
                onCheckedChange = { onToggle() },
                enabled = enabled,
                modifier = Modifier.padding(top = 8.dp, start = 8.dp),
                colors = CheckboxDefaults.colors(
                    checkedColor = Color(0xFF4CAF50),
                    uncheckedColor = Color.Gray
                )
            )

            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(8.dp)
            ) {
                Text(
                    flag.name,
                    fontSize = 14.sp,
                    color = Color.White,
                    modifier = Modifier.padding(bottom = 4.dp)
                )
                Text(
                    flag.description,
                    fontSize = 12.sp,
                    color = Color.Gray,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF0F1419))
                        .padding(4.dp)
                ) {
                    Text(
                        flag.command,
                        fontSize = 10.sp,
                        color = Color(0xFF999999),
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.padding(4.dp)
                    )
                }
            }
        }
    }
}
