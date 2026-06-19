package ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Button
import androidx.compose.material.ButtonDefaults
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import model.LogEntry
import model.LogType

@Composable
fun ExecutionConsole(
    logs: List<LogEntry>,
    onClearLogs: () -> Unit
) {
    val scrollState = rememberScrollState()
    val coroutineScope = rememberCoroutineScope()

    LaunchedEffect(logs.size) {
        if (logs.isNotEmpty()) {
            coroutineScope.launch {
                scrollState.animateScrollTo(scrollState.maxValue)
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxHeight()
            .fillMaxWidth(0.55f)
            .padding(16.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "Execution Console",
                fontSize = 18.sp,
                color = Color.White
            )

            Button(
                onClick = onClearLogs,
                colors = ButtonDefaults.buttonColors(
                    backgroundColor = Color(0xFF2C3E50)
                )
            ) {
                Text("Clear Console", color = Color.White, fontSize = 11.sp)
            }
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(Color(0xFF0F1419))
                .padding(12.dp)
        ) {
            if (logs.isEmpty()) {
                Text(
                    "Ready for execution...",
                    fontSize = 13.sp,
                    color = Color(0xFF666666),
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.align(Alignment.TopStart)
                )
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(scrollState)
                ) {
                    logs.forEach { log ->
                        LogEntryItem(log)
                    }
                }
            }
        }
    }
}

@Composable
private fun LogEntryItem(log: LogEntry) {
    val color = when (log.type) {
        LogType.INFO -> Color(0xFF88CCEE)
        LogType.SUCCESS -> Color(0xFF4CAF50)
        LogType.WARNING -> Color(0xFFFFB74D)
        LogType.ERROR -> Color(0xFFEF5350)
    }

    Text(
        log.format(),
        fontSize = 12.sp,
        color = color,
        fontFamily = FontFamily.Monospace,
        modifier = Modifier.padding(vertical = 2.dp)
    )
}
