package com.shoplist.app

import android.Manifest
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.firestore
import com.google.zxing.BarcodeFormat
import com.journeyapps.barcodescanner.BarcodeEncoder
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkManager
import java.util.UUID
import java.util.concurrent.TimeUnit

private const val PREFIX = "shoplist://join/"

// ---- Look & feel (matches the app icon) ----
private val BrandBlue = Color(0xFF1565FF)
private val BrandSky = Color(0xFF0AA4FF)
private val BrandPurple = Color(0xFF8B5CF6)
private val HeaderBrush = Brush.linearGradient(listOf(BrandSky, BrandBlue, BrandPurple))

private val AppColors = lightColorScheme(
    primary = BrandBlue,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDCE8FF),
    onPrimaryContainer = Color(0xFF0A2A6B),
    secondary = BrandPurple,
    background = Color(0xFFF3F6FF),
    surface = Color.White,
    onSurface = Color(0xFF16213E),
    outline = Color(0xFF8E9ABB)
)

data class Item(val id: String = "", val name: String = "", val done: Boolean = false)

/** All reads/writes of one shared list. Firestore handles sync and offline cache. */
class ListRepo(private val context: Context, private val listId: String) {
    private val col = Firebase.firestore
        .collection("lists").document(listId).collection("items")

    fun observe(): Flow<List<Item>> = callbackFlow {
        val reg = col.orderBy("createdAt").addSnapshotListener { snap, _ ->
            if (snap != null) {
                Notifier.process(context, listId, snap.documents)
                trySend(snap.documents.map {
                    Item(it.id, it.getString("name") ?: "", it.getBoolean("done") ?: false)
                })
            }
        }
        awaitClose { reg.remove() }
    }

    fun add(name: String) {
        col.add(
            mapOf(
                "name" to name,
                "done" to false,
                "by" to (Firebase.auth.currentUser?.uid ?: ""),
                "createdAt" to FieldValue.serverTimestamp()
            )
        )
    }

    fun setDone(id: String, done: Boolean) {
        col.document(id).update("done", done)
    }

    fun delete(id: String) {
        col.document(id).delete()
    }
}

class MainActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(Lang.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val prefs = getSharedPreferences("shoplist", MODE_PRIVATE)
        setContent { MaterialTheme(colorScheme = AppColors) { App(prefs) } }
        scheduleChecks()
    }

    override fun onStart() {
        super.onStart()
        AppState.visible = true
    }

    override fun onStop() {
        super.onStop()
        AppState.visible = false
    }

    private fun scheduleChecks() {
        val request = PeriodicWorkRequest.Builder(CheckWorker::class.java, 15, TimeUnit.MINUTES)
            .setConstraints(
                Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
            )
            .build()
        WorkManager.getInstance(this).enqueueUniquePeriodicWork(
            "check_new_items", ExistingPeriodicWorkPolicy.KEEP, request
        )
    }
}

@Composable
fun App(prefs: SharedPreferences) {
    var showSplash by rememberSaveable { mutableStateOf(true) }
    var ready by remember { mutableStateOf(Firebase.auth.currentUser != null) }
    var failed by remember { mutableStateOf(false) }
    var listId by remember { mutableStateOf(prefs.getString("listId", null)) }
    // The last list the user left: kept so they can go back to it after leaving by mistake.
    var previousId by remember { mutableStateOf(prefs.getString("prevListId", null)) }

    LaunchedEffect(Unit) {
        if (showSplash) {
            delay(2300)
            showSplash = false
        }
    }

    // Silent anonymous sign-in: the user never sees a login.
    LaunchedEffect(Unit) {
        if (!ready) {
            Firebase.auth.signInAnonymously()
                .addOnSuccessListener { ready = true }
                .addOnFailureListener { failed = true }
        }
    }

    // New list created on this phone: the remembered previous list is kept.
    val createList: (String) -> Unit = { id ->
        prefs.edit().putString("listId", id).apply()
        listId = id
    }
    // New QR code scanned: it replaces the remembered one, which is forgotten.
    val joinScanned: (String) -> Unit = { id ->
        prefs.edit().putString("listId", id).remove("prevListId").apply()
        previousId = null
        listId = id
    }
    // Go back to the list that was left.
    val returnToPrevious: () -> Unit = {
        val prev = previousId
        if (prev != null) {
            prefs.edit().putString("listId", prev).remove("prevListId").apply()
            previousId = null
            listId = prev
        }
    }
    // Leaving a list remembers it as the previous one.
    val leaveList: (String) -> Unit = { id ->
        prefs.edit().remove("listId").putString("prevListId", id).apply()
        previousId = id
        listId = null
    }

    val current = listId
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        when {
            showSplash -> SplashScreen()
            !ready -> Box(Modifier.fillMaxSize(), Alignment.Center) {
                Text(
                    stringResource(if (failed) R.string.need_internet else R.string.loading),
                    color = MaterialTheme.colorScheme.outline
                )
            }
            current == null -> HomeScreen(
                hasPrevious = previousId != null,
                onCreate = createList,
                onScanned = joinScanned,
                onReturn = returnToPrevious
            )
            else -> ListScreen(current, onLeave = { leaveList(current) })
        }
    }
}

@Composable
fun LanguageSelector(color: Color, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val current = LocalConfiguration.current.locales[0].language
    val langs = listOf("en" to "EN", "fr" to "FR", "ar" to "عربي")
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        langs.forEach { (code, label) ->
            val selected = code == current
            Text(
                label,
                color = color.copy(alpha = if (selected) 1f else 0.6f),
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { if (!selected) Lang.set(context, code) }
                    .padding(horizontal = 8.dp, vertical = 6.dp)
            )
        }
    }
}

@Composable
fun SplashScreen() {
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { visible = true }
    val alpha by animateFloatAsState(if (visible) 1f else 0f, tween(900), label = "alpha")
    val scale by animateFloatAsState(if (visible) 1f else 0.8f, tween(900), label = "scale")

    Box(Modifier.fillMaxSize().background(HeaderBrush), contentAlignment = Alignment.Center) {
        Column(Modifier.alpha(alpha), horizontalAlignment = Alignment.CenterHorizontally) {
            Image(
                painterResource(R.drawable.logo),
                contentDescription = null,
                modifier = Modifier.size(150.dp).scale(scale).clip(RoundedCornerShape(34.dp))
            )
            Spacer(Modifier.height(24.dp))
            Text(
                stringResource(R.string.app_name),
                color = Color.White,
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(6.dp))
            Text(
                stringResource(R.string.subtitle),
                color = Color.White.copy(alpha = 0.85f),
                style = MaterialTheme.typography.bodyLarge
            )
        }
        Text(
            stringResource(R.string.credit),
            color = Color.White,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Medium,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 36.dp)
                .alpha(alpha)
        )
    }
}

@Composable
fun HomeScreen(
    hasPrevious: Boolean,
    onCreate: (String) -> Unit,
    onScanned: (String) -> Unit,
    onReturn: () -> Unit
) {
    val context = LocalContext.current
    val invalidMsg = stringResource(R.string.invalid_qr)
    val scanPrompt = stringResource(R.string.scan_prompt)
    val scanner = rememberLauncherForActivityResult(ScanContract()) { result ->
        val text = result.contents
        if (text != null) {
            if (text.startsWith(PREFIX)) {
                onScanned(text.removePrefix(PREFIX))
            } else {
                Toast.makeText(context, invalidMsg, Toast.LENGTH_SHORT).show()
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(bottomStart = 36.dp, bottomEnd = 36.dp))
                .background(HeaderBrush)
                .statusBarsPadding()
        ) {
            LanguageSelector(
                Color.White,
                Modifier.align(Alignment.TopEnd).padding(horizontal = 8.dp, vertical = 8.dp)
            )
            Column(
                Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Image(
                    painterResource(R.drawable.logo),
                    contentDescription = null,
                    modifier = Modifier.size(130.dp).clip(RoundedCornerShape(30.dp))
                )
                Spacer(Modifier.height(20.dp))
                Text(
                    stringResource(R.string.app_name),
                    color = Color.White,
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    stringResource(R.string.subtitle),
                    color = Color.White.copy(alpha = 0.85f),
                    style = MaterialTheme.typography.bodyLarge
                )
            }
        }

        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (hasPrevious) {
                Button(
                    onClick = onReturn,
                    modifier = Modifier.fillMaxWidth().height(56.dp),
                    shape = RoundedCornerShape(16.dp)
                ) { Text(stringResource(R.string.return_last), style = MaterialTheme.typography.titleMedium) }
                Spacer(Modifier.height(12.dp))
                FilledTonalButton(
                    onClick = { onCreate(UUID.randomUUID().toString()) },
                    modifier = Modifier.fillMaxWidth().height(56.dp),
                    shape = RoundedCornerShape(16.dp)
                ) { Text(stringResource(R.string.create_list), style = MaterialTheme.typography.titleMedium) }
            } else {
                Button(
                    onClick = { onCreate(UUID.randomUUID().toString()) },
                    modifier = Modifier.fillMaxWidth().height(56.dp),
                    shape = RoundedCornerShape(16.dp)
                ) { Text(stringResource(R.string.create_list), style = MaterialTheme.typography.titleMedium) }
            }
            Spacer(Modifier.height(12.dp))
            OutlinedButton(
                onClick = {
                    scanner.launch(
                        ScanOptions()
                            .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                            .setCaptureActivity(PortraitCaptureActivity::class.java)
                            .setOrientationLocked(false) // orientation is fixed by the activity itself
                            .setPrompt(scanPrompt)
                            .setBeepEnabled(false)
                    )
                },
                modifier = Modifier.fillMaxWidth().height(56.dp),
                shape = RoundedCornerShape(16.dp)
            ) { Text(stringResource(R.string.scan_qr), style = MaterialTheme.typography.titleMedium) }
            Spacer(Modifier.height(20.dp))
            Text(
                stringResource(R.string.credit),
                color = MaterialTheme.colorScheme.outline,
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

@Composable
fun ListScreen(listId: String, onLeave: () -> Unit) {
    val appContext = LocalContext.current.applicationContext
    val repo = remember(listId) { ListRepo(appContext, listId) }
    val list by remember(listId) { repo.observe() }.collectAsState(initial = emptyList())
    var text by remember { mutableStateOf("") }
    var showQr by remember { mutableStateOf(false) }
    var confirmLeave by remember { mutableStateOf(false) }

    val permissionLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(appContext, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    val doneCount = list.count { it.done }
    val submit = {
        if (text.isNotBlank()) {
            repo.add(text.trim())
            text = ""
        }
    }

    Column(Modifier.fillMaxSize().imePadding()) {
        // Header with progress
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(bottomStart = 28.dp, bottomEnd = 28.dp))
                .background(HeaderBrush)
                .statusBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(top = 8.dp, bottom = 20.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Image(
                    painterResource(R.drawable.logo),
                    contentDescription = null,
                    modifier = Modifier.size(38.dp).clip(RoundedCornerShape(10.dp))
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    stringResource(R.string.app_name),
                    color = Color.White,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                TextButton(
                    onClick = { showQr = true },
                    colors = ButtonDefaults.textButtonColors(contentColor = Color.White)
                ) { Text(stringResource(R.string.share_qr), maxLines = 1) }
                TextButton(
                    onClick = { confirmLeave = true },
                    colors = ButtonDefaults.textButtonColors(contentColor = Color.White)
                ) { Text(stringResource(R.string.leave), maxLines = 1) }
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (list.isEmpty()) stringResource(R.string.nothing_yet)
                    else stringResource(R.string.bought_count, doneCount, list.size),
                    color = Color.White.copy(alpha = 0.92f),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f)
                )
                LanguageSelector(Color.White)
            }
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(
                progress = { if (list.isEmpty()) 0f else doneCount.toFloat() / list.size },
                modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
                color = Color.White,
                trackColor = Color.White.copy(alpha = 0.3f)
            )
        }

        // Add item
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                modifier = Modifier.weight(1f),
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                placeholder = { Text(stringResource(R.string.add_item)) },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submit() }),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = Color.White,
                    unfocusedContainerColor = Color.White,
                    unfocusedBorderColor = Color(0xFFD5DDF2)
                )
            )
            Spacer(Modifier.width(10.dp))
            Button(
                onClick = { submit() },
                modifier = Modifier.size(56.dp),
                shape = RoundedCornerShape(16.dp),
                contentPadding = PaddingValues(0.dp)
            ) { Icon(Icons.Default.Add, contentDescription = stringResource(R.string.add)) }
        }

        // Items
        if (list.isEmpty()) {
            Box(Modifier.fillMaxSize().navigationBarsPadding(), contentAlignment = Alignment.Center) {
                Text(
                    stringResource(R.string.empty_list),
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.outline
                )
            }
        } else {
            LazyColumn(
                Modifier.fillMaxSize().navigationBarsPadding(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(list, key = { it.id }) { item ->
                    Card(
                        Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = if (item.done) Color(0xFFEAF0FF) else Color.White
                        ),
                        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = item.done,
                                onCheckedChange = { repo.setDone(item.id, it) }
                            )
                            Text(
                                item.name,
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.bodyLarge,
                                textDecoration = if (item.done) TextDecoration.LineThrough else null,
                                color = if (item.done) MaterialTheme.colorScheme.outline
                                else MaterialTheme.colorScheme.onSurface
                            )
                            IconButton(onClick = { repo.delete(item.id) }) {
                                Icon(
                                    Icons.Default.Delete,
                                    contentDescription = stringResource(R.string.delete),
                                    tint = MaterialTheme.colorScheme.outline
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showQr) {
        val bitmap = remember(listId) {
            BarcodeEncoder().encodeBitmap(PREFIX + listId, BarcodeFormat.QR_CODE, 700, 700)
        }
        AlertDialog(
            onDismissRequest = { showQr = false },
            shape = RoundedCornerShape(24.dp),
            containerColor = Color.White,
            confirmButton = {
                TextButton(onClick = { showQr = false }) { Text(stringResource(R.string.close)) }
            },
            title = { Text(stringResource(R.string.qr_title)) },
            text = {
                Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = stringResource(R.string.qr_desc),
                    modifier = Modifier.fillMaxWidth().aspectRatio(1f)
                )
            }
        )
    }

    if (confirmLeave) {
        AlertDialog(
            onDismissRequest = { confirmLeave = false },
            shape = RoundedCornerShape(24.dp),
            containerColor = Color.White,
            title = { Text(stringResource(R.string.leave_title)) },
            text = { Text(stringResource(R.string.leave_msg)) },
            confirmButton = {
                TextButton(onClick = { confirmLeave = false; onLeave() }) {
                    Text(stringResource(R.string.leave))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmLeave = false }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }
}
