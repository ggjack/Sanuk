package com.example.sanuk

import android.Manifest
import android.app.ActivityManager
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import com.example.sanuk.db.AppDatabase
import com.example.sanuk.db.ChatDao
import com.example.sanuk.db.ChatMessage
import com.example.sanuk.db.ChatThread
import com.example.sanuk.llm.LlamaEngine
import com.example.sanuk.llm.NativeLlamaEngine
import com.example.sanuk.orchestration.Orchestrator
import com.example.sanuk.orchestration.OrchestratorEvent
import com.example.sanuk.security.SecurityManager
import com.example.sanuk.ui.*
import com.example.sanuk.ui.theme.SanukTheme
import com.example.sanuk.voice.VoiceManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import java.io.File

class MainActivity : ComponentActivity() {

    private lateinit var dpm: DevicePolicyManager
    private lateinit var deviceAdmin: ComponentName
    private lateinit var securityManager: SecurityManager
    private lateinit var chatDao: ChatDao
    private lateinit var voiceManager: VoiceManager
    
    private val llamaEngine: LlamaEngine = NativeLlamaEngine()
    private val orchestrator = Orchestrator(llamaEngine)
    private var modelPtr by mutableLongStateOf(0L)
    private var isLoadingModel by mutableStateOf(false)
    private var currentChatJob by mutableStateOf<Job?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        
        dpm = getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        deviceAdmin = ComponentName(this, SanukDeviceAdminReceiver::class.java)
        securityManager = SecurityManager(this)
        chatDao = AppDatabase.getDatabase(this).chatDao()
        voiceManager = VoiceManager(this)

        setupKioskMode()

        setContent {
            SanukTheme {
                val snackbarHostState = remember { SnackbarHostState() }
                val scope = rememberCoroutineScope()
                val threads by chatDao.getAllThreads().collectAsState(initial = emptyList())
                
                var currentThreadId by rememberSaveable { mutableLongStateOf(-1L) }
                val currentThread = remember(currentThreadId, threads) { 
                    threads.find { it.id == currentThreadId } 
                }
                
                var currentMessages by remember { mutableStateOf<List<ChatMessage>>(emptyList()) }
                var currentScreen by rememberSaveable { mutableStateOf("threads") }
                var showPinDialog by rememberSaveable { mutableStateOf(false) }
                var showPinSetup by rememberSaveable { mutableStateOf(!securityManager.hasPin()) }
                var wikipediaUrl by rememberSaveable { mutableStateOf<String?>(null) }
                
                var isProcessing by remember { mutableStateOf(false) }
                var streamingText by remember { mutableStateOf("") }
                var isListeningVoice by remember { mutableStateOf(false) }

                val permissionLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestPermission()
                ) { isGranted ->
                    if (isGranted) {
                        currentThread?.let { thread ->
                            startVoiceInput(
                                onStart = { isListeningVoice = true },
                                onEnd = { isListeningVoice = false }
                            ) { text ->
                                sendMessage(thread, text, scope, onWikipediaRequest = { wikipediaUrl = it }) { s, p ->
                                    streamingText = s
                                    isProcessing = p
                                }
                            }
                        }
                    }
                }

                LaunchedEffect(currentThread) {
                    currentThread?.let { thread ->
                        chatDao.getMessagesForThread(thread.id).collect { messages ->
                            currentMessages = messages
                            orchestrator.loadHistory(messages.map { com.example.sanuk.orchestration.Message(it.role, it.content) })
                            
                            // Auto-retry/Auto-resume logic
                            if (messages.isNotEmpty() && messages.last().role == "user" && !isProcessing) {
                                sendMessage(thread, messages.last().content, scope, isRetry = true, onWikipediaRequest = { wikipediaUrl = it }) { s, p ->
                                    streamingText = s
                                    isProcessing = p
                                }
                            }
                        }
                    }
                }

                LaunchedEffect(showPinDialog || showPinSetup || isLoadingModel) {
                    orchestrator.setPaused(showPinDialog || showPinSetup || isLoadingModel)
                }

                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        when (currentScreen) {
                            "threads" -> ThreadListScreen(
                                threads = threads,
                                onThreadClick = { 
                                    currentThreadId = it.id
                                    currentScreen = "chat"
                                },
                                onNewThread = {
                                    scope.launch {
                                        val newThreadId = chatDao.insertThread(ChatThread(title = "New Session"))
                                        currentThreadId = newThreadId
                                        currentScreen = "chat"
                                    }
                                },
                                onDeleteThread = { scope.launch { chatDao.deleteThread(it) } },
                                onAdminSettings = { showPinDialog = true },
                                isKioskActive = isLockTaskModeActive()
                            )
                            "chat" -> currentThread?.let { thread ->
                                ChatScreen(
                                    thread = thread,
                                    messages = currentMessages,
                                    onBack = { 
                                        currentChatJob?.cancel()
                                        currentThreadId = -1L
                                        currentScreen = "threads"
                                        orchestrator.clearHistory()
                                        isProcessing = false
                                        streamingText = ""
                                    },
                                    onSendMessage = { text ->
                                        sendMessage(thread, text, scope, onWikipediaRequest = { wikipediaUrl = it }) { s, p ->
                                            streamingText = s
                                            isProcessing = p
                                        }
                                    },
                                    onAttachFile = { uri ->
                                        scope.launch {
                                            val content = readTextFromUri(uri)
                                            if (content != null) {
                                                orchestrator.addContext(content)
                                                snackbarHostState.showSnackbar("Context attached")
                                            }
                                        }
                                    },
                                    onStartVoice = {
                                        if (isListeningVoice) {
                                            voiceManager.stopListening()
                                        } else {
                                            if (ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                                                startVoiceInput(
                                                    onStart = { isListeningVoice = true },
                                                    onEnd = { isListeningVoice = false }
                                                ) { text ->
                                                    sendMessage(thread, text, scope, onWikipediaRequest = { wikipediaUrl = it }) { s, p ->
                                                        streamingText = s
                                                        isProcessing = p
                                                    }
                                                }
                                            } else {
                                                permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                            }
                                        }
                                    },
                                    onStop = {
                                        currentChatJob?.cancel()
                                        isProcessing = false
                                        streamingText = ""
                                    },
                                    onResearch = {
                                        wikipediaUrl = "https://en.wikipedia.org"
                                    },
                                    isProcessing = isProcessing,
                                    isListening = isListeningVoice,
                                    streamingText = streamingText
                                )
                            }
                        }

                        if (wikipediaUrl != null) {
                            WikipediaScreen(url = wikipediaUrl!!, onClose = { wikipediaUrl = null })
                        }

                        if (isLoadingModel) {
                            LoadingOverlay("Initializing AI Engine...")
                        }

                        if (modelPtr == 0L && currentScreen == "chat" && !isLoadingModel) {
                           ModelPickerOverlay { uri ->
                               scope.launch {
                                   isLoadingModel = true
                                   yield()
                                   val path = copyUriToInternalStorage(uri, "model.gguf")
                                   if (path != null) {
                                       modelPtr = llamaEngine.initModel(path)
                                       if (modelPtr == 0L) snackbarHostState.showSnackbar("Failed to load model")
                                   }
                                   isLoadingModel = false
                               }
                           }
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
                                scope.launch { snackbarHostState.showSnackbar("Admin PIN set") }
                            }
                        )
                    }

                    if (showPinDialog) {
                        AdminPinDialog(
                            onDismiss = { showPinDialog = false },
                            onCorrectPin = {
                                showPinDialog = false
                                exitKioskMode()
                            },
                            onVerifyPin = { pin -> securityManager.verifyPin(pin) }
                        )
                    }
                }
            }
        }
    }

    private fun sendMessage(
        thread: ChatThread,
        text: String,
        scope: kotlinx.coroutines.CoroutineScope,
        isRetry: Boolean = false,
        onWikipediaRequest: (String) -> Unit,
        onUpdate: (String, Boolean) -> Unit
    ) {
        currentChatJob?.cancel()
        currentChatJob = scope.launch {
            if (!isRetry) {
                val userMsg = ChatMessage(threadId = thread.id, role = "user", content = text)
                chatDao.insertMessage(userMsg)
            }
            
            onUpdate("", true)

            if (thread.title == "New Session" && modelPtr != 0L) {
                val newTitle = orchestrator.generateTitle(modelPtr, text)
                if (newTitle.isNotEmpty() && newTitle != "New Session") {
                    chatDao.updateThread(thread.copy(title = newTitle))
                }
            }

            var fullResponse = ""
            try {
                orchestrator.streamResponse(modelPtr, text).collect { event ->
                    when (event) {
                        is OrchestratorEvent.Token -> {
                            fullResponse += event.text
                            // Only stop showing "Thinking..." once we have meaningful text
                            if (fullResponse.trim().isNotEmpty()) {
                                onUpdate(fullResponse, true)
                            }
                        }
                        is OrchestratorEvent.ToolCall -> {
                            if (event.name == "wikipedia") {
                                val query = event.params?.optString("query") ?: ""
                                val url = "https://en.wikipedia.org/wiki/${query.replace(" ", "_")}"
                                onWikipediaRequest(url)
                            }
                        }
                    }
                }

                if (fullResponse.isNotEmpty()) {
                    chatDao.insertMessage(ChatMessage(threadId = thread.id, role = "assistant", content = fullResponse))
                    voiceManager.speak(fullResponse)
                }
            } catch (e: Exception) {
                // Handled in orchestrator
            } finally {
                onUpdate("", false)
            }
        }
    }

    private fun startVoiceInput(onStart: () -> Unit, onEnd: () -> Unit, onResult: (String) -> Unit) {
        onStart()
        voiceManager.startListening(
            onResult = { text -> 
                onEnd()
                onResult(text) 
            },
            onError = { 
                onEnd()
                Toast.makeText(this, "Speech error: $it", Toast.LENGTH_SHORT).show() 
            }
        )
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
            null
        }
    }

    private suspend fun readTextFromUri(uri: Uri): String? = withContext(Dispatchers.IO) {
        return@withContext try {
            contentResolver.openInputStream(uri)?.use { input ->
                input.bufferedReader().readText()
            }
        } catch (e: Exception) {
            null
        }
    }
}

@Composable
fun LoadingOverlay(message: String) {
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = Color.Black.copy(alpha = 0.8f)
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            CircularProgressIndicator()
            Spacer(modifier = Modifier.height(16.dp))
            Text(text = message, color = Color.White)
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
                Text(text = "Please set an Administrative PIN.", style = MaterialTheme.typography.bodyMedium)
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
                    Text("Save PIN")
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
                TextField(value = pin, onValueChange = { pin = it }, label = { Text("Admin PIN") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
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
                        Text("Verify")
                    }
                }
            }
        }
    }
}

@Composable
fun ModelPickerOverlay(onSelect: (Uri) -> Unit) {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { onSelect(it) }
    }
    Box(modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f)), contentAlignment = Alignment.Center) {
        Button(onClick = { launcher.launch(arrayOf("*/*")) }) {
            Text("Select .gguf Model to Start")
        }
    }
}
