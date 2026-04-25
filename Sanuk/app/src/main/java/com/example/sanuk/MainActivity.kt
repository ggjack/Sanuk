package com.example.sanuk

import android.app.ActivityManager
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.sanuk.llm.LlamaEngine
import com.example.sanuk.llm.NativeLlamaEngine
import com.example.sanuk.orchestration.Orchestrator
import com.example.sanuk.orchestration.OrchestratorEvent
import com.example.sanuk.ui.theme.SanukTheme
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import org.json.JSONObject

class MainActivity : ComponentActivity() {

    private lateinit var dpm: DevicePolicyManager
    private lateinit var deviceAdmin: ComponentName
    private val llamaEngine: LlamaEngine = NativeLlamaEngine()
    private val orchestrator = Orchestrator(llamaEngine)
    private var modelPtr by mutableLongStateOf(0L)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        
        dpm = getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        deviceAdmin = ComponentName(this, SanukDeviceAdminReceiver::class.java)

        setupKioskMode()

        setContent {
            SanukTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    var currentScreen by remember { mutableStateOf("dashboard") }

                    when (currentScreen) {
                        "dashboard" -> DashboardScreen(
                            onExitKiosk = { exitKioskMode() },
                            isKioskActive = isLockTaskModeActive(),
                            onModuleClick = { currentScreen = it }
                        )
                        "Reading", "Math" -> ModuleScreen(
                            name = currentScreen,
                            orchestrator = orchestrator,
                            modelPtr = modelPtr,
                            onBack = { currentScreen = "dashboard" },
                            onLoadModel = { path: String -> modelPtr = llamaEngine.initModel(path) }
                        )
                    }
                }
            }
        }
    }

    private fun setupKioskMode() {
        if (dpm.isDeviceOwnerApp(packageName)) {
            dpm.setLockTaskPackages(deviceAdmin, arrayOf(packageName))
            startLockTask()
        }
    }

    private fun isLockTaskModeActive(): Boolean {
        val activityManager = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        return activityManager.lockTaskModeState != ActivityManager.LOCK_TASK_MODE_NONE
    }

    private fun exitKioskMode() {
        stopLockTask()
        finish()
    }
}

@Composable
fun DashboardScreen(
    onExitKiosk: () -> Unit, 
    isKioskActive: Boolean,
    onModuleClick: (String) -> Unit
) {
    var showPinDialog by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(text = "Sanuk Educational OS", style = MaterialTheme.typography.headlineMedium)
        Spacer(modifier = Modifier.height(32.dp))
        
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            ModuleCard("Reading") { onModuleClick("Reading") }
            ModuleCard("Math") { onModuleClick("Math") }
        }

        Spacer(modifier = Modifier.height(64.dp))
        
        if (isKioskActive) {
            Button(onClick = { showPinDialog = true }) {
                Text("Admin Settings")
            }
        } else {
            Text(text = "Kiosk mode not active. Set as Device Owner.", color = MaterialTheme.colorScheme.error)
            Spacer(modifier = Modifier.height(16.dp))
            Button(onClick = { onExitKiosk() }) {
                Text("Exit App")
            }
        }
    }

    if (showPinDialog) {
        AdminPinDialog(
            onDismiss = { showPinDialog = false },
            onCorrectPin = {
                showPinDialog = false
                onExitKiosk()
            }
        )
    }
}

@Composable
fun ModuleCard(name: String, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        modifier = Modifier.size(150.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
            Text(text = name, style = MaterialTheme.typography.titleLarge)
        }
    }
}

@Composable
fun ModuleScreen(
    name: String,
    orchestrator: Orchestrator,
    modelPtr: Long,
    onBack: () -> Unit,
    onLoadModel: (String) -> Unit
) {
    var prompt by remember { mutableStateOf("") }
    var response by remember { mutableStateOf("") }
    var modelPath by remember { mutableStateOf("/sdcard/model.gguf") }
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = onBack) { Text("Back") }
            Spacer(modifier = Modifier.width(16.dp))
            Text(text = "$name Module", style = MaterialTheme.typography.headlineSmall)
        }
        
        Spacer(modifier = Modifier.height(16.dp))

        if (modelPtr == 0L) {
            TextField(
                value = modelPath,
                onValueChange = { modelPath = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Model Path") }
            )
            Button(onClick = { onLoadModel(modelPath) }) {
                Text("Load Model")
            }
        } else {
            Text("Model Loaded", color = MaterialTheme.colorScheme.primary)
            Spacer(modifier = Modifier.height(16.dp))
            TextField(
                value = prompt,
                onValueChange = { prompt = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Ask something...") }
            )
            Button(onClick = {
                scope.launch {
                    response = ""
                    orchestrator.streamResponse(modelPtr, prompt).collect { event ->
                        when (event) {
                            is OrchestratorEvent.Token -> response += event.text
                            is OrchestratorEvent.ToolCall -> {
                                Toast.makeText(context, "Tool Call: ${event.name}", Toast.LENGTH_LONG).show()
                                response += "\n[System: Launching tool ${event.name}]"
                            }
                        }
                    }
                }
            }) {
                Text("Send")
            }
            Spacer(modifier = Modifier.height(16.dp))
            Text(text = response)
        }
    }
}

@androidx.compose.ui.tooling.preview.Preview(showBackground = true)
@Composable
fun DashboardPreview() {
    SanukTheme {
        DashboardScreen(onExitKiosk = {}, isKioskActive = true, onModuleClick = {})
    }
}

@androidx.compose.ui.tooling.preview.Preview(showBackground = true)
@Composable
fun ModulePreview() {
    val mockEngine = object : LlamaEngine {
        override fun initModel(modelPath: String): Long = 1L
        override fun deinitModel(modelPtr: Long) {}
        override fun streamTokens(modelPtr: Long, prompt: String): Flow<String> = flowOf("Hello ", "world!")
    }
    val mockOrchestrator = Orchestrator(mockEngine)
    SanukTheme {
        ModuleScreen(
            name = "Math",
            orchestrator = mockOrchestrator,
            modelPtr = 1L,
            onBack = {},
            onLoadModel = {}
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AdminPinDialog(onDismiss: () -> Unit, onCorrectPin: () -> Unit) {
    var pin by remember { mutableStateOf("") }
    val correctPin = "1234" // Default PIN

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Admin Access") },
        text = {
            Column {
                Text("Enter PIN to exit Kiosk mode")
                Spacer(modifier = Modifier.height(8.dp))
                TextField(
                    value = pin,
                    onValueChange = { pin = it },
                    label = { Text("PIN") }
                )
            }
        },
        confirmButton = {
            Button(onClick = {
                if (pin == correctPin) {
                    onCorrectPin()
                }
            }) {
                Text("Confirm")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}
