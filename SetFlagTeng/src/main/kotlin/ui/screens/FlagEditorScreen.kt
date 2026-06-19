package ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.Button
import androidx.compose.material.ButtonDefaults
import androidx.compose.material.Divider
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Text
import androidx.compose.material.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import viewmodel.MainViewModel

@Composable
fun FlagEditorScreen(viewModel: MainViewModel) {
    val flags = viewModel.flags.collectAsState().value

    var editingId by remember { mutableStateOf<String?>(null) }
    var nameField by remember { mutableStateOf("") }
    var descriptionField by remember { mutableStateOf("") }
    var commandField by remember { mutableStateOf("") }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    fun clearForm() {
        editingId = null
        nameField = ""
        descriptionField = ""
        commandField = ""
        errorMessage = null
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0D1B2A))
    ) {
        // Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "Flag Editor",
                fontSize = 28.sp,
                color = Color.White
            )

            Button(
                onClick = { viewModel.navigateToMain() },
                colors = ButtonDefaults.buttonColors(
                    backgroundColor = Color(0xFF2C3E50)
                )
            ) {
                Text("← Back to Main", color = Color.White, fontSize = 12.sp)
            }
        }

        Divider(color = Color(0xFF2C3E50), thickness = 1.dp)

        // Form Section
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            Text(
                if (editingId == null) "Add New Flag" else "Edit Flag",
                fontSize = 18.sp,
                color = Color.White,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(bottom = 16.dp)
            )

            val fieldColors = TextFieldDefaults.outlinedTextFieldColors(
                textColor = Color.White,
                focusedBorderColor = Color(0xFF4CAF50),
                unfocusedBorderColor = Color(0xFF2C3E50),
                focusedLabelColor = Color(0xFF4CAF50),
                unfocusedLabelColor = Color.Gray,
                cursorColor = Color.White
            )

            OutlinedTextField(
                value = nameField,
                onValueChange = { nameField = it; errorMessage = null },
                label = { Text("Flag Name") },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp),
                colors = fieldColors,
                singleLine = true
            )

            OutlinedTextField(
                value = descriptionField,
                onValueChange = { descriptionField = it },
                label = { Text("Description") },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp),
                colors = fieldColors,
                singleLine = true
            )

            OutlinedTextField(
                value = commandField,
                onValueChange = { commandField = it; errorMessage = null },
                label = { Text("ADB Command") },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp),
                colors = fieldColors,
                singleLine = true,
                textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp)
            )

            if (errorMessage != null) {
                Text(
                    errorMessage!!,
                    color = Color(0xFFEF5350),
                    fontSize = 12.sp,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = {
                        when {
                            nameField.isBlank() -> errorMessage = "Flag name is required"
                            commandField.isBlank() -> errorMessage = "ADB command is required"
                            else -> {
                                if (editingId == null) {
                                    viewModel.addFlag(nameField, descriptionField, commandField)
                                } else {
                                    viewModel.updateFlag(editingId!!, nameField, descriptionField, commandField)
                                }
                                clearForm()
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        backgroundColor = Color(0xFF4CAF50)
                    )
                ) {
                    Text(
                        if (editingId == null) "Add Flag" else "Save Changes",
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp
                    )
                }

                if (editingId != null) {
                    Button(
                        onClick = { clearForm() },
                        colors = ButtonDefaults.buttonColors(
                            backgroundColor = Color(0xFF2C3E50)
                        )
                    ) {
                        Text("Cancel", color = Color.White, fontSize = 12.sp)
                    }
                }
            }
        }

        Divider(color = Color(0xFF2C3E50), thickness = 1.dp)

        // List Section
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(16.dp)
        ) {
            Text(
                "Existing Flags (${flags.size})",
                fontSize = 18.sp,
                color = Color.White,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(bottom = 12.dp)
            )

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                items(flags, key = { it.id }) { flag ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 6.dp)
                            .background(Color(0xFF1A2332))
                            .padding(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                flag.name,
                                fontSize = 14.sp,
                                color = Color.White
                            )
                            Text(
                                flag.description,
                                fontSize = 12.sp,
                                color = Color.Gray
                            )
                            Text(
                                flag.command,
                                fontSize = 10.sp,
                                color = Color(0xFF999999),
                                fontFamily = FontFamily.Monospace
                            )
                        }

                        Button(
                            onClick = {
                                editingId = flag.id
                                nameField = flag.name
                                descriptionField = flag.description
                                commandField = flag.command
                                errorMessage = null
                            },
                            modifier = Modifier.padding(start = 4.dp),
                            colors = ButtonDefaults.buttonColors(
                                backgroundColor = Color(0xFF2C3E50)
                            )
                        ) {
                            Text("Edit", color = Color.White, fontSize = 12.sp)
                        }

                        Button(
                            onClick = {
                                if (editingId == flag.id) clearForm()
                                viewModel.deleteFlag(flag.id)
                            },
                            modifier = Modifier.padding(start = 4.dp),
                            colors = ButtonDefaults.buttonColors(
                                backgroundColor = Color(0xFFEF5350)
                            )
                        ) {
                            Text("Delete", color = Color.White, fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}
