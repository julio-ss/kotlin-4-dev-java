package ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Button
import androidx.compose.material.ButtonDefaults
import androidx.compose.material.Divider
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import model.LogEntry
import model.LogType
import ui.components.DeviceStatusBar
import ui.components.ExecutionSummaryCard
import ui.components.FlagListPanel
import ui.components.ProgressBar
import viewmodel.MainViewModel

@Composable
fun MainScreen(viewModel: MainViewModel) {
    val device = viewModel.selectedDevice.collectAsState().value
    val flags = viewModel.flags.collectAsState().value
    val logs = viewModel.logs.collectAsState().value
    val isExecuting = viewModel.isExecuting.collectAsState().value
    val progress = viewModel.progress.collectAsState().value
    val selectedCount = viewModel.selectedCount.collectAsState().value
    val summary = viewModel.executionSummary.collectAsState().value
    val showExecutionInfo = remember { mutableStateOf(true) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0D1B2A))
    ) {
        // Header
        DeviceStatusBar(
            device = device,
            onRefresh = { viewModel.refreshDevice() }
        )

        Divider(color = Color(0xFF2C3E50), thickness = 1.dp)

        // Main Content - 2 Columns (50/50)
        Row(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            // Left Column - Flags
            FlagListPanel(
                flags = flags,
                selectedCount = selectedCount,
                isExecuting = isExecuting,
                onToggleFlag = { viewModel.toggleFlag(it) },
                onSelectAll = { viewModel.selectAll() },
                onClearAll = { viewModel.clearAll() },
                modifier = Modifier
                    .fillMaxHeight()
                    .weight(1f)
                    .padding(16.dp)
            )

            Divider(
                modifier = Modifier
                    .fillMaxHeight()
                    .padding(vertical = 16.dp),
                color = Color(0xFF2C3E50),
                thickness = 1.dp
            )

            // Right Column - Execution Info (Ocultável)
            if (showExecutionInfo.value) {
                Column(
                    modifier = Modifier
                        .fillMaxHeight()
                        .weight(1f)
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
                            "Execution Info",
                            fontSize = 14.sp,
                            color = Color.White,
                            fontWeight = FontWeight.Bold
                        )

                        Button(
                            onClick = { showExecutionInfo.value = false },
                            colors = ButtonDefaults.buttonColors(
                                backgroundColor = Color(0xFF2C3E50)
                            ),
                            modifier = Modifier.padding(0.dp)
                        ) {
                            Text("✕", color = Color.White, fontSize = 12.sp)
                        }
                    }

                    ExecutionInfoPanel(
                        logs = logs,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    )
                }
            } else {
                // Show toggle button when hidden
                Column(
                    modifier = Modifier
                        .fillMaxHeight()
                        .weight(1f)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Button(
                        onClick = { showExecutionInfo.value = true },
                        colors = ButtonDefaults.buttonColors(
                            backgroundColor = Color(0xFF2C3E50)
                        )
                    ) {
                        Text("Show Execution Info", color = Color.White, fontSize = 12.sp)
                    }
                }
            }
        }

        Divider(color = Color(0xFF2C3E50), thickness = 1.dp)

        // Progress Bar
        if (isExecuting) {
            ProgressBar(
                progress = progress,
                totalCount = flags.count { it.isSelected },
                currentIndex = (progress * flags.count { it.isSelected }) / 100
            )
        }

        // Buttons
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = { viewModel.clearLogs() },
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(
                    backgroundColor = Color(0xFF2C3E50)
                )
            ) {
                Text("Clear Console", color = Color.White, fontSize = 12.sp)
            }

            Button(
                onClick = { viewModel.executeSelectedFlags() },
                enabled = device != null && !isExecuting,
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(
                    backgroundColor = Color(0xFFFFFFFF),
                    contentColor = Color.Black,
                    disabledBackgroundColor = Color(0xFFCCCCCC)
                )
            ) {
                Text(
                    if (isExecuting) "Executing..." else "Apply Selected Flags ($selectedCount)",
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp
                )
            }
        }
    }
}

@Composable
fun ExecutionInfoPanel(
    logs: List<LogEntry>,
    modifier: Modifier = Modifier
) {
    val scrollState = rememberScrollState()
    val coroutineScope = rememberCoroutineScope()

    LaunchedEffect(logs.size) {
        coroutineScope.launch {
            if (logs.isNotEmpty()) {
                scrollState.animateScrollTo(scrollState.maxValue)
            }
        }
    }

    Box(
        modifier = modifier
            .background(Color(0xFF000000))
            .padding(12.dp)
    ) {
        if (logs.isEmpty()) {
            Text(
                "Waiting for execution...",
                fontSize = 12.sp,
                color = Color(0xFF888888),
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.align(Alignment.TopStart)
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(scrollState)
            ) {
                logs.takeLast(20).forEach { log ->
                    LogEntryText(log)
                }
            }
        }
    }
}

@Composable
private fun LogEntryText(log: LogEntry) {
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
