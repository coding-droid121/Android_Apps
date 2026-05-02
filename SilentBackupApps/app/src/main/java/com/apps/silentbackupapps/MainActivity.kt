package com.apps.silentbackupapps

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.firebase.FirebaseApp
import com.google.firebase.Firebase
import com.google.firebase.firestore.firestore
import java.text.SimpleDateFormat
import java.util.*

class MainActivity : ComponentActivity() {

    private val requiredPermissions = mutableListOf(
        Manifest.permission.READ_CALL_LOG,
    ).apply {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            add(Manifest.permission.READ_MEDIA_IMAGES)
            add(Manifest.permission.READ_MEDIA_VIDEO)
            add(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            add(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
    }.toTypedArray()

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val allGranted = results.values.all { it }
        if (allGranted) {
            onPermissionsGranted()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        
        if (FirebaseConfig.API_KEY != "PASTE_YOUR_API_KEY_HERE") {
            FirebaseApp.initializeApp(this)
            BackupWorker.schedule(this)
        }

        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme()
            ) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    DashboardScreen(
                        onStartSetup = { permissionLauncher.launch(requiredPermissions) }
                    )
                }
            }
        }
    }

    private fun onPermissionsGranted() {
        requestBatteryOptimizationExemption()
        BackupWorker.schedule(this)
    }

    private fun requestBatteryOptimizationExemption() {
        val pm = getSystemService(android.os.PowerManager::class.java)
        if (!pm.isIgnoringBatteryOptimizations(packageName)) {
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:$packageName")
            }
            startActivity(intent)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(onStartSetup: () -> Unit) {
    val context = LocalContext.current
    val deviceId = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
    
    var lastBackup by remember { mutableStateOf<Date?>(null) }
    var photosUploaded by remember { mutableLongStateOf(0L) }
    var videosUploaded by remember { mutableLongStateOf(0L) }
    var callsUploaded by remember { mutableLongStateOf(0L) }
    var isFirebaseConfigured by remember { mutableStateOf(FirebaseConfig.API_KEY != "PASTE_YOUR_API_KEY_HERE") }

    LaunchedEffect(Unit) {
        if (isFirebaseConfigured) {
            Firebase.firestore.collection("backup_summary")
                .document(deviceId)
                .addSnapshotListener { doc, _ ->
                    if (doc != null && doc.exists()) {
                        lastBackup = doc.getTimestamp("last_backup")?.toDate()
                        photosUploaded = doc.getLong("photos_uploaded") ?: 0
                        videosUploaded = doc.getLong("videos_uploaded") ?: 0
                        callsUploaded = doc.getLong("calls_uploaded") ?: 0
                    }
                }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Silent Backup Dashboard", fontWeight = FontWeight.Bold) },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                    titleContentColor = MaterialTheme.colorScheme.onSurfaceVariant
                )
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            if (!isFirebaseConfigured) {
                SetupRequiredCard()
            } else {
                StatusCard(lastBackup)
                
                Text("Backup Statistics", style = MaterialTheme.typography.titleMedium)
                
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatBox(Modifier.weight(1f), "Photos", photosUploaded.toString(), Icons.Default.Photo, MaterialTheme.colorScheme.primary)
                    StatBox(Modifier.weight(1f), "Videos", videosUploaded.toString(), Icons.Default.VideoLibrary, MaterialTheme.colorScheme.secondary)
                    StatBox(Modifier.weight(1f), "Calls", callsUploaded.toString(), Icons.Default.Call, MaterialTheme.colorScheme.tertiary)
                }

                NextBackupCard()

                HorizontalDivider()

                Text("Actions", style = MaterialTheme.typography.titleMedium)

                Button(
                    onClick = { 
                        BackupWorker.runOnce(context)
                        android.widget.Toast.makeText(context, "Backup started in background", android.widget.Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium
                ) {
                    Icon(Icons.Default.Backup, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Backup Now")
                }

                OutlinedButton(
                    onClick = { onStartSetup() },
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium
                ) {
                    Icon(Icons.Default.Settings, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Check Permissions")
                }

                OutlinedButton(
                    onClick = { 
                        removeLauncherIcon(context)
                        (context as? ComponentActivity)?.finish()
                    },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    shape = MaterialTheme.shapes.medium
                ) {
                    Icon(Icons.Default.VisibilityOff, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Go Invisible (Hide Icon)")
                }
            }
            
            Spacer(Modifier.height(16.dp))
            Text(
                "Device ID: $deviceId",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                modifier = Modifier.align(Alignment.CenterHorizontally)
            )
        }
    }
}

@Composable
fun StatusCard(lastBackup: Date?) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (lastBackup != null) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.errorContainer
        )
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = if (lastBackup != null) Icons.Default.CheckCircle else Icons.Default.Warning,
                contentDescription = null,
                modifier = Modifier.size(32.dp),
                tint = if (lastBackup != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
            )
            Spacer(Modifier.width(16.dp))
            Column {
                val status = if (lastBackup != null) "System Active" else "No Backup Yet"
                Text(status, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge)
                val timeStr = lastBackup?.let { 
                    SimpleDateFormat("MMM dd, yyyy 'at' HH:mm", Locale.getDefault()).format(it)
                } ?: "Connect to Firebase and run setup"
                Text("Last run: $timeStr", style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
fun StatBox(modifier: Modifier, label: String, value: String, icon: ImageVector, color: androidx.compose.ui.graphics.Color) {
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(icon, contentDescription = null, tint = color)
            Text(value, fontWeight = FontWeight.Bold, fontSize = 20.sp)
            Text(label, style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
fun NextBackupCard() {
    Card(
        modifier = Modifier.fillMaxWidth(),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Schedule, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text("Next Scheduled Backup", fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "Backup runs automatically at ${FirebaseConfig.BACKUP_HOUR_24H}:00 AM every ${FirebaseConfig.BACKUP_EVERY_N_DAYS} days.",
                style = MaterialTheme.typography.bodyMedium
            )
        }
    }
}

@Composable
fun SetupRequiredCard() {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("Setup Required", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(8.dp))
            Text("Please add your Firebase keys to FirebaseConfig.kt first. See SETUP_GUIDE.md for details.")
        }
    }
}

private fun removeLauncherIcon(context: Context) {
    val component = ComponentName(context, MainActivity::class.java)
    context.packageManager.setComponentEnabledSetting(
        component,
        PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
        PackageManager.DONT_KILL_APP
    )
    android.util.Log.d("SilentBackup", "Icon removed. App is now fully invisible.")
}
