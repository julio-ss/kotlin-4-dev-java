package ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.Divider
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import model.ExecutionSummary

@Composable
fun ExecutionSummaryCard(summary: ExecutionSummary, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .background(Color(0xFF1A2332))
            .padding(16.dp)
    ) {
        Text(
            "Execution Summary",
            fontSize = 14.sp,
            color = Color.White,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(bottom = 10.dp)
        )

        // Per-device table (only when more than one device or always)
        if (summary.deviceResults.isNotEmpty()) {
            // Header row
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("Device", fontSize = 11.sp, color = Color.Gray, modifier = Modifier.weight(1f))
                Text("Model", fontSize = 11.sp, color = Color.Gray, modifier = Modifier.weight(1f))
                Text("✓", fontSize = 11.sp, color = Color(0xFF4CAF50), fontWeight = FontWeight.Bold, modifier = Modifier.weight(0.4f))
                Text("✗", fontSize = 11.sp, color = Color(0xFFEF5350), fontWeight = FontWeight.Bold, modifier = Modifier.weight(0.4f))
                Text("Time", fontSize = 11.sp, color = Color.Gray, modifier = Modifier.weight(0.5f))
            }

            Divider(color = Color(0xFF2C3E50), thickness = 1.dp, modifier = Modifier.padding(bottom = 4.dp))

            summary.deviceResults.forEach { r ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 3.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(r.serialNumber, fontSize = 11.sp, color = Color.White, modifier = Modifier.weight(1f))
                    Text(r.model.take(14), fontSize = 11.sp, color = Color(0xFF888888), modifier = Modifier.weight(1f))
                    Text(
                        "${r.successCount}",
                        fontSize = 13.sp,
                        color = Color(0xFF4CAF50),
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(0.4f)
                    )
                    Text(
                        "${r.failureCount}",
                        fontSize = 13.sp,
                        color = if (r.failureCount > 0) Color(0xFFEF5350) else Color.Gray,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(0.4f)
                    )
                    Text("${r.timeSeconds}s", fontSize = 11.sp, color = Color.White, modifier = Modifier.weight(0.5f))
                }
            }

            Divider(color = Color(0xFF2C3E50), thickness = 1.dp, modifier = Modifier.padding(vertical = 6.dp))
        }

        // Global totals
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(24.dp)
        ) {
            Column {
                Text("Success", fontSize = 11.sp, color = Color.Gray)
                Text("${summary.successCount}", fontSize = 18.sp, color = Color(0xFF4CAF50), fontWeight = FontWeight.Bold)
            }
            Column {
                Text("Failures", fontSize = 11.sp, color = Color.Gray)
                Text(
                    "${summary.failureCount}",
                    fontSize = 18.sp,
                    color = if (summary.failureCount > 0) Color(0xFFEF5350) else Color.Gray,
                    fontWeight = FontWeight.Bold
                )
            }
            Column {
                Text("Total Time", fontSize = 11.sp, color = Color.Gray)
                Text("${summary.totalTimeSeconds}s", fontSize = 18.sp, color = Color.White, fontWeight = FontWeight.Bold)
            }
            Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                Text("Success Rate", fontSize = 11.sp, color = Color.Gray)
                Text("${summary.successPercentage}%", fontSize = 18.sp, color = Color(0xFF4CAF50), fontWeight = FontWeight.Bold)
            }
        }
    }
}
