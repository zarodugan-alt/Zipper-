package com.zipper.phoneagent

import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.provider.Settings
import android.speech.RecognizerIntent
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { PhoneAgentHome() }
    }
}

@androidx.compose.runtime.Composable
private fun PhoneAgentHome() {
    val context = LocalContext.current
    val status by AgentSession.status.collectAsState()
    val capturing by AgentSession.isCapturing.collectAsState()
    val running by AgentSession.isRunning.collectAsState()
    val pending by ApprovalGate.pending.collectAsState()
    val latestFrame by AgentSession.latestFrame.collectAsState()
    val previewBitmap = remember(latestFrame) {
        latestFrame?.let { android.graphics.BitmapFactory.decodeByteArray(it.jpeg, 0, it.jpeg.size) }
    }
    val lifecycleOwner = LocalLifecycleOwner.current

    var accessibilityEnabled by remember { mutableStateOf(AgentAccessibilityService.isEnabled()) }
    var endpoint by rememberSaveable { mutableStateOf(AgentPreferences.endpoint(context)) }
    var model by rememberSaveable { mutableStateOf(AgentPreferences.model(context)) }
    var apiKey by remember { mutableStateOf("") }
    var hasSavedKey by remember { mutableStateOf(AgentPreferences.hasApiKey(context)) }
    var task by rememberSaveable { mutableStateOf("") }
    var showSetup by rememberSaveable { mutableStateOf(false) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) accessibilityEnabled = AgentAccessibilityService.isEnabled()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val captureLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val data = result.data
        if (result.resultCode == android.app.Activity.RESULT_OK && data != null) {
            ScreenAgentService.startCapture(context, result.resultCode, data)
        } else AgentSession.status("Screen capture was not approved.")
    }
    val voiceLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val spoken = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (!spoken.isNullOrBlank()) {
            task = spoken
            if (running) AgentSession.updateInstruction(spoken)
        }
    }
    MaterialTheme {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(
                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("Zipper Phone Agent", style = MaterialTheme.typography.headlineMedium)
                Text("A personal Android 9 screen agent · bring your own model key")

                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Session", style = MaterialTheme.typography.titleLarge)
                        Text(status, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            if (capturing) "Screen capture: ON (system-approved)" else "Screen capture: OFF",
                            color = if (capturing) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(if (accessibilityEnabled) "Screen control: enabled" else "Screen control: needs setup")
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = {
                                context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                            }) { Text("Enable screen control") }
                            Button(onClick = {
                                if (capturing) {
                                    ScreenAgentService.stop(context)
                                } else {
                                    val manager = context.getSystemService(android.content.Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                                    captureLauncher.launch(manager.createScreenCaptureIntent())
                                }
                            }) { Text(if (capturing) "Stop session" else "Share screen") }
                        }
                    }
                }

                if (previewBitmap != null) {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Live screen preview", style = MaterialTheme.typography.titleMedium)
                            androidx.compose.foundation.Image(
                                bitmap = previewBitmap.asImageBitmap(),
                                contentDescription = "Latest user-approved screen frame sent to the model",
                                modifier = Modifier.fillMaxWidth().height(260.dp),
                                contentScale = androidx.compose.ui.layout.ContentScale.Fit
                            )
                        }
                    }
                }

                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Task", style = MaterialTheme.typography.titleLarge)
                        OutlinedTextField(
                            value = task,
                            onValueChange = { task = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("What should the agent do?") },
                            placeholder = { Text("Example: Open Settings and turn on dark mode") },
                            minLines = 2
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = {
                                launchSpeechInput(voiceLauncher)
                            }) { Text(if (running) "Speak update" else "Speak task") }
                            if (running) {
                                Button(
                                    enabled = task.isNotBlank(),
                                    onClick = {
                                        AgentSession.updateInstruction(task.trim())
                                        AgentSession.status("Correction queued for the next model step.")
                                    }
                                ) { Text("Send update") }
                                OutlinedButton(onClick = { ScreenAgentService.stop(context) }) { Text("Stop") }
                            } else {
                                Button(
                                    enabled = task.isNotBlank(),
                                    onClick = { ScreenAgentService.runTask(context, task.trim()) }
                                ) { Text("Run task") }
                            }
                        }
                        Text(
                            "The first version uses one image + UI snapshot per decision. It does not record video to disk.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }

                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Model & BYOK", style = MaterialTheme.typography.titleLarge)
                        OutlinedTextField(
                            value = endpoint,
                            onValueChange = { endpoint = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("HTTPS Chat Completions endpoint") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, capitalization = KeyboardCapitalization.None),
                            singleLine = true
                        )
                        OutlinedTextField(
                            value = model,
                            onValueChange = { model = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("Vision-capable model ID") },
                            singleLine = true
                        )
                        OutlinedTextField(
                            value = apiKey,
                            onValueChange = { apiKey = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text(if (hasSavedKey && apiKey.isBlank()) "API key saved · enter to replace" else "API key") },
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, capitalization = KeyboardCapitalization.None),
                            singleLine = true
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = {
                                if (!endpoint.trim().startsWith("https://", true)) {
                                    AgentSession.status("Use an HTTPS endpoint. Plain HTTP is disabled.")
                                } else if (model.isBlank()) {
                                    AgentSession.status("Enter the model ID supported by your provider.")
                                } else {
                                    AgentPreferences.saveConfig(context, endpoint, model)
                                    if (apiKey.isNotBlank()) {
                                        AgentPreferences.saveApiKey(context, apiKey.trim())
                                        apiKey = ""
                                        hasSavedKey = true
                                    }
                                    AgentSession.status("Settings saved. The API key is encrypted with Android Keystore on this device.")
                                }
                            }) { Text("Save settings") }
                            if (hasSavedKey) OutlinedButton(onClick = {
                                AgentPreferences.clearApiKey(context)
                                hasSavedKey = false
                                AgentSession.status("Saved API key removed from this device.")
                            }) { Text("Forget key") }
                        }
                        Text(
                            "Each task sends screen images and accessible UI text to the endpoint above. The API key stays on-device, encrypted at rest; use a provider and account you trust.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }

                TextButton(onClick = { showSetup = !showSetup }) {
                    Text(if (showSetup) "Hide setup notes" else "Android 9 setup notes")
                }
                if (showSetup) {
                    Text("1. Save an HTTPS endpoint, vision model ID, and your API key.\n2. Enable Phone Agent Screen Control under Android Settings → Accessibility.\n3. Tap Share screen and approve Android's prompt.\n4. Enter a task and run it. Use Stop in the app or persistent notification to halt the session.\n\nNo root or ADB is used by the app. This prototype only supports OpenAI-compatible Chat Completions with image input; it is not yet a continuous audio/video realtime client.")
                }
                Spacer(Modifier.height(18.dp))
            }
        }
    }

    if (pending != null) {
        AlertDialog(
            onDismissRequest = { ApprovalGate.resolve(false) },
            title = { Text("Confirm this action") },
            text = { Text("${pending!!.description()}\n\n${pending!!.reason}") },
            confirmButton = { TextButton(onClick = { ApprovalGate.resolve(true) }) { Text("Allow once") } },
            dismissButton = { TextButton(onClick = { ApprovalGate.resolve(false) }) { Text("Cancel") } }
        )
    }
}

private fun launchSpeechInput(
    launcher: androidx.activity.result.ActivityResultLauncher<Intent>
) {
    val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        .putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak a task for the phone agent")
    try { launcher.launch(intent) }
    catch (_: Exception) { AgentSession.status("No speech recognition app is available on this device.") }
}
