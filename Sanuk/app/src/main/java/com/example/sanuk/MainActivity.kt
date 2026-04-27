package com.example.sanuk

import android.app.ActivityManager
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.sanuk.llm.LlamaEngine
import com.example.sanuk.llm.NativeLlamaEngine
import com.example.sanuk.orchestration.Orchestrator
import com.example.sanuk.orchestration.OrchestratorEvent
import com.example.sanuk.security.SecurityManager
import com.example.sanuk.ui.theme.SanukTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import java.io.File
import java.util.*

class MainActivity : ComponentActivity() {

    private lateinit var dpm: DevicePolicyManager
    private lateinit var deviceAdmin: ComponentName
    private lateinit var securityManager: SecurityManager
    private val llamaEngine: LlamaEngine = NativeLlamaEngine()
    private val orchestrator = Orchestrator(llamaEngine)
    private var modelPtr by mutableLongStateOf(0L)
    private var isLoadingModel by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        
        dpm = getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        deviceAdmin = ComponentName(this, SanukDeviceAdminReceiver::class.java)
        securityManager = SecurityManager(this)

        setupKioskMode()

        setContent {
            SanukTheme {
                val snackbarHostState = remember { SnackbarHostState() }
                val scope = rememberCoroutineScope()

                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    var currentScreen by remember { mutableStateOf("dashboard") }
                    var showPinDialog by remember { mutableStateOf(false) }
                    var showPinSetup by remember { mutableStateOf(!securityManager.hasPin()) }

                    LaunchedEffect(showPinDialog || showPinSetup || isLoadingModel) {
                        orchestrator.setPaused(showPinDialog || showPinSetup || isLoadingModel)
                    }

                    Box(modifier = Modifier.fillMaxSize()) {
                        when (currentScreen) {
                            "dashboard" -> DashboardScreen(
                                isKioskActive = isLockTaskModeActive(),
                                onModuleClick = { currentScreen = it },
                                onShowPinDialog = { showPinDialog = true }
                            )
                            "Reading", "Math" -> ModuleScreen(
                                name = currentScreen,
                                orchestrator = orchestrator,
                                modelPtr = modelPtr,
                                onBack = { currentScreen = "dashboard" },
                                onLoadModel = { uri -> 
                                    scope.launch {
                                        isLoadingModel = true
                                        // Yield to allow the UI to render the loading state
                                        yield()
                                        
                                        val path = copyUriToInternalStorage(uri, "model.gguf")
                                        if (path != null) {
                                            modelPtr = llamaEngine.initModel(path)
                                            if (modelPtr == 0L) {
                                                snackbarHostState.showSnackbar("Failed to load model. Check GGUF compatibility.")
                                            } else {
                                                snackbarHostState.showSnackbar("Model loaded successfully")
                                            }
                                        } else {
                                            snackbarHostState.showSnackbar("Failed to access model file")
                                        }
                                        isLoadingModel = false
                                    }
                                },
                                onAttachFile = { uri ->
                                    scope.launch {
                                        val content = readTextFromUri(uri)
                                        if (content != null) {
                                            orchestrator.addContext(content)
                                            snackbarHostState.showSnackbar("Context attached from file")
                                        } else {
                                            snackbarHostState.showSnackbar("Failed to read context file")
                                        }
                                    }
                                }
                            )
                        }

                        if (isLoadingModel) {
                            LoadingOverlay("Initializing AI Engine...")
                        }

                        SnackbarHost(
                            hostState = snackbarHostState,
                            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 32.dp)
                        )
                    }

                    if (showPinSetup) {
                        PinSetupDialog(
                            onPinSet = { pin ->
                                securityManager.setAdminPin(pin)
                                showPinSetup = false
                                scope.launch { snackbarHostState.showSnackbar("Admin PIN set successfully") }
                            }
                        )
                    }

                    if (showPinDialog) {
                        AdminPinDialog(
                            onDismiss = { showPinDialog = false },
                            onCorrectPin = {
                                showPinDialog = false
                                scope.launch {
                                    snackbarHostState.showSnackbar("Exiting Kiosk Mode...")
                                    exitKioskMode()
                                }
                            },
                            onVerifyPin = { pin -> 
                                val isValid = securityManager.verifyPin(pin)
                                if (!isValid) {
                                    scope.launch { snackbarHostState.showSnackbar("Invalid PIN") }
                                }
                                isValid
                            }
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
        if (isLockTaskModeActive()) {
            stopLockTask()
        }
        finish()
    }

    private suspend fun copyUriToInternalStorage(uri: Uri, fileName: String): String? = withContext(Dispatchers.IO) {
        return@withContext try {
            val destinationFile = File(filesDir, fileName)
            contentResolver.openInputStream(uri)?.use { input ->
                destinationFile.outputStream().use { output ->
                    input.copyTo(output)
                }
            }
            destinationFile.absolutePath
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    private suspend fun readTextFromUri(uri: Uri): String? = withContext(Dispatchers.IO) {
        return@withContext try {
            contentResolver.openInputStream(uri)?.use { input ->
                input.bufferedReader().readText()
            }
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }
}

@Composable
fun LoadingOverlay(message: String) {
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background.copy(alpha = 0.9f)
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            CircularProgressIndicator(strokeWidth = 6.dp)
            Spacer(modifier = Modifier.height(24.dp))
            Text(text = message, style = MaterialTheme.typography.titleLarge)
        }
    }
}

@Composable
fun DashboardScreen(
    isKioskActive: Boolean,
    onModuleClick: (String) -> Unit,
    onShowPinDialog: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(text = "Sanuk Educational OS", style = MaterialTheme.typography.headlineLarge, color = MaterialTheme.colorScheme.primary)
        Spacer(modifier = Modifier.height(48.dp))
        
        Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            ModuleCard("Reading") { onModuleClick("Reading") }
            ModuleCard("Math") { onModuleClick("Math") }
        }

        Spacer(modifier = Modifier.height(80.dp))
        
        Button(
            onClick = { onShowPinDialog() },
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary)
        ) {
            Text(if (isKioskActive) "Admin Settings" else "Exit App")
        }
        
        if (!isKioskActive) {
            Text(
                text = "Kiosk mode not active. Set as Device Owner.", 
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(top = 16.dp),
                style = MaterialTheme.typography.labelMedium
            )
        }
    }
}

@Composable
fun ModuleCard(name: String, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        modifier = Modifier.size(160.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 8.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
            Text(text = name, style = MaterialTheme.typography.headlineSmall)
        }
    }
}

@Composable
fun ModuleScreen(
    name: String,
    orchestrator: Orchestrator,
    modelPtr: Long,
    onBack: () -> Unit,
    onLoadModel: (Uri) -> Unit,
    onAttachFile: (Uri) -> Unit
) {
    var prompt by remember { mutableStateOf("") }
    var response by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current

    val modelPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
        onResult = { uri -> uri?.let { onLoadModel(it) } }
    )

    val contextPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
        onResult = { uri -> uri?.let { onAttachFile(it) } }
    )

    Column(modifier = Modifier.fillMaxSize().padding(24.dp).imePadding()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("< Dashboard") }
            Spacer(modifier = Modifier.width(16.dp))
            Text(text = "$name Module", style = MaterialTheme.typography.headlineMedium)
        }
        
        Spacer(modifier = Modifier.height(24.dp))

        if (modelPtr == 0L) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Button(onClick = { modelPickerLauncher.launch(arrayOf("*/*")) }) {
                    Text("Select .gguf Model to Start")
                }
            }
        } else {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.3f))
            ) {
                Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("AI Engine Ready", style = MaterialTheme.typography.labelLarge)
                    Spacer(modifier = Modifier.weight(1f))
                    Button(onClick = { contextPickerLauncher.launch(arrayOf("text/plain", "application/pdf")) }) {
                        Text("Attach Context")
                    }
                }
            }
            
            Spacer(modifier = Modifier.height(24.dp))
            
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                Text(text = response, modifier = Modifier.fillMaxSize())
            }

            Spacer(modifier = Modifier.height(16.dp))
            
            Row(verticalAlignment = Alignment.Bottom) {
                TextField(
                    value = prompt,
                    onValueChange = { prompt = it },
                    modifier = Modifier.weight(1f),
                    label = { Text("Ask something...") },
                    maxLines = 4
                )
                Spacer(modifier = Modifier.width(8.dp))
                Button(
                    onClick = {
                        scope.launch {
                            val userText = prompt
                            prompt = ""
                            response = "Thinking..."
                            orchestrator.streamResponse(modelPtr, userText).collect { event ->
                                when (event) {
                                    is OrchestratorEvent.Token -> {
                                        if (response == "Thinking...") response = ""
                                        response += event.text
                                    }
                                    is OrchestratorEvent.ToolCall -> {
                                        Toast.makeText(context, "Tool Call: ${event.name}", Toast.LENGTH_LONG).show()
                                        response += "\n[System: Launching tool ${event.name}]"
                                    }
                                }
                            }
                        }
                    },
                    modifier = Modifier.height(56.dp)
                ) {
                    Text("Send")
                }
            }
        }
    }
}

@Composable
fun PinSetupDialog(onPinSet: (String) -> Unit) {
    var pin by remember { mutableStateOf("") }
    var confirmPin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }

    Dialog(
        onDismissRequest = { }, 
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false, usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.padding(24.dp).fillMaxWidth().imePadding().wrapContentHeight(),
            shape = MaterialTheme.shapes.large,
            tonalElevation = 6.dp
        ) {
            Column(modifier = Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(text = "Initial Security Setup", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
                Spacer(modifier = Modifier.height(8.dp))
                Text(text = "Please set an Administrative PIN. This will be required to exit the learning environment.", style = MaterialTheme.typography.bodyMedium)
                Spacer(modifier = Modifier.height(24.dp))
                TextField(value = pin, onValueChange = { pin = it }, label = { Text("New PIN") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                Spacer(modifier = Modifier.height(8.dp))
                TextField(value = confirmPin, onValueChange = { confirmPin = it }, label = { Text("Confirm PIN") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                if (error.isNotEmpty()) {
                    Text(text = error, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp))
                }
                Spacer(modifier = Modifier.height(32.dp))
                Button(
                    onClick = {
                        if (pin.length < 4) {
                            error = "PIN must be at least 4 characters"
                        } else if (pin != confirmPin) {
                            error = "PINs do not match"
                        } else {
                            onPinSet(pin)
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Save & Lock Device")
                }
            }
        }
    }
}

@Composable
fun AdminPinDialog(onDismiss: () -> Unit, onCorrectPin: () -> Unit, onVerifyPin: (String) -> Boolean) {
    var pin by remember { mutableStateOf("") }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.padding(24.dp).fillMaxWidth().imePadding().wrapContentHeight(),
            shape = MaterialTheme.shapes.large,
            tonalElevation = 6.dp
        ) {
            Column(modifier = Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(text = "Admin Authorization", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
                Spacer(modifier = Modifier.height(16.dp))
                Text(text = "Enter PIN to exit Kiosk mode", style = MaterialTheme.typography.bodyMedium)
                Spacer(modifier = Modifier.height(24.dp))
                TextField(
                    value = pin, 
                    onValueChange = { pin = it }, 
                    label = { Text("Admin PIN") }, 
                    modifier = Modifier.fillMaxWidth(), 
                    singleLine = true
                )
                Spacer(modifier = Modifier.height(32.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss) { Text("Cancel") }
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(onClick = {
                        if (onVerifyPin(pin)) {
                            onCorrectPin()
                        } else {
                            pin = ""
                        }
                    }) {
                        Text("Verify & Exit")
                    }
                }
            }
        }
    }
}

@androidx.compose.ui.tooling.preview.Preview(showBackground = true)
@Composable
fun DashboardPreview() {
    SanukTheme {
        DashboardScreen(isKioskActive = true, onModuleClick = {}, onShowPinDialog = {})
    }
}
