package ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.Button
import androidx.compose.material.ButtonDefaults
import androidx.compose.material.Icon
import androidx.compose.material.Text
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import model.DeviceInfo

@Composable
fun DeviceStatusBar(
    devices: List<DeviceInfo>,
    onRefresh: () -> Unit,
    isExecuting: Boolean
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("Set Flag Teng", fontSize = 24.sp, color = Color.White)

        Row(
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (devices.isEmpty()) {
                Text("No Android device connected", color = Color.Red, fontSize = 13.sp)
            } else {
                Column(
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    horizontalAlignment = Alignment.End
                ) {
                    Text(
                        "${devices.size} device(s) connected",
                        fontSize = 11.sp,
                        color = Color(0xFF888888),
                        fontWeight = FontWeight.Bold
                    )
                    devices.forEach { device ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .background(Color(0xFF4CAF50), CircleShape)
                            )
                            Text(device.serialNumber, fontSize = 12.sp, color = Color.White)
                            if (device.model != "Unknown") {
                                Text("(${device.model})", fontSize = 11.sp, color = Color(0xFF888888))
                            }
                        }
                    }
                }
            }

            Button(
                onClick = onRefresh,
                modifier = Modifier.size(36.dp),
                enabled = !isExecuting,
                colors = ButtonDefaults.buttonColors(backgroundColor = Color(0xFF2C3E50)),
                contentPadding = PaddingValues(4.dp)
            ) {
                Icon(
                    Icons.Filled.Refresh,
                    contentDescription = "Refresh",
                    tint = Color.White,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}
