package com.shoplist.app

import android.content.SharedPreferences
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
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
import java.util.UUID

private const val PREFIX = "shoplist://join/"
private const val CREDIT = "Made by Rahmonovic"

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
class ListRepo(listId: String) {
    private val col = Firebase.firestore
        .collection("lists").document(listId).collection("items")

    fun observe(): Flow<List<Item>> = callbackFlow {
        val reg = col.orderBy("createdAt").addSnapshotListener { snap, _ ->
            if (snap != null) {
                trySend(snap.documents.map {
                    Item(it.id, it.getString("name") ?: "", it.getBoolean("done") ?: false)
                })
            }
        }
        awaitClose { reg.remove() }
    }

    fun add(name: String) {
        col.add(mapOf("name" to name, "done" to false, "createdAt" to FieldValue.serverTimestamp()))
    }

    fun setDone(id: String, done: Boolean) {
        col.document(id).update("done", done)
    }

    fun delete(id: String) {
        col.document(id).delete()
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val prefs = getSharedPreferences("shoplist", MODE_PRIVATE)
        setContent { MaterialTheme(colorScheme = AppColors) { App(prefs) } }
    }
}

@Composable
fun App(prefs: SharedPreferences) {
    var showSplash by remember { mutableStateOf(true) }
    var ready by remember { mutableStateOf(Firebase.auth.currentUser != null) }
    var failed by remember { mutableStateOf(false) }
    var listId by remember { mutableStateOf(prefs.getString("listId", null)) }

    LaunchedEffect(Unit) {
        delay(2300)
        showSplash = false
    }

    // Silent anonymous sign-in: the user never sees a login.
    LaunchedEffect(Unit) {
        if (!ready) {
            Firebase.auth.signInAnonymously()
                .addOnSuccessListener { ready = true }
                .addOnFailureListener { failed = true }
        }
    }

    val saveId: (String?) -> Unit = { id ->
        prefs.edit().putString("listId", id).apply()
        listId = id
    }

    val current = listId
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        when {
            showSplash -> SplashScreen()
            !ready -> Box(Modifier.fillMaxSize(), Alignment.Center) {
                Text(
                    if (failed) "Connect to the internet once to start." else "Loading...",
                    color = MaterialTheme.colorScheme.outline
                )
            }
            current == null -> HomeScreen(onJoin = saveId)
            else -> ListScreen(current, onLeave = { saveId(null) })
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
                "Shopping List",
                color = Color.White,
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "Two people, one list",
                color = Color.White.copy(alpha = 0.85f),
                style = MaterialTheme.typography.bodyLarge
            )
        }
        Text(
            CREDIT,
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
fun HomeScreen(onJoin: (String) -> Unit) {
    val context = LocalContext.current
    val scanner = rememberLauncherForActivityResult(ScanContract()) { result ->
        val text = result.contents
        if (text != null) {
            if (text.startsWith(PREFIX)) {
                onJoin(text.removePrefix(PREFIX))
            } else {
                Toast.makeText(context, "Not a valid list QR code", Toast.LENGTH_SHORT).show()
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
                .statusBarsPadding(),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Image(
                    painterResource(R.drawable.logo),
                    contentDescription = null,
                    modifier = Modifier.size(130.dp).clip(RoundedCornerShape(30.dp))
                )
                Spacer(Modifier.height(20.dp))
                Text(
                    "Shopping List",
                    color = Color.White,
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "Two people, one list",
                    color = Color.White.copy(alpha = 0.85f),
                    style = MaterialTheme.typography.bodyLarge
                )
            }
        }

        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Button(
                onClick = { onJoin(UUID.randomUUID().toString()) },
                modifier = Modifier.fillMaxWidth().height(56.dp),
                shape = RoundedCornerShape(16.dp)
            ) { Text("Create a new list", style = MaterialTheme.typography.titleMedium) }
            Spacer(Modifier.height(12.dp))
            OutlinedButton(
                onClick = {
                    scanner.launch(
                        ScanOptions()
                            .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                            .setPrompt("Scan the other person's QR code")
                            .setBeepEnabled(false)
                    )
                },
                modifier = Modifier.fillMaxWidth().height(56.dp),
                shape = RoundedCornerShape(16.dp)
            ) { Text("Scan a QR code", style = MaterialTheme.typography.titleMedium) }
            Spacer(Modifier.height(20.dp))
            Text(CREDIT, color = MaterialTheme.colorScheme.outline, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
fun ListScreen(listId: String, onLeave: () -> Unit) {
    val repo = remember(listId) { ListRepo(listId) }
    val list by remember(listId) { repo.observe() }.collectAsState(initial = emptyList())
    var text by remember { mutableStateOf("") }
    var showQr by remember { mutableStateOf(false) }
    var confirmLeave by remember { mutableStateOf(false) }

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
                    "Shopping List",
                    color = Color.White,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                TextButton(
                    onClick = { showQr = true },
                    colors = ButtonDefaults.textButtonColors(contentColor = Color.White)
                ) { Text("Share QR") }
                TextButton(
                    onClick = { confirmLeave = true },
                    colors = ButtonDefaults.textButtonColors(contentColor = Color.White)
                ) { Text("Leave") }
            }
            Spacer(Modifier.height(12.dp))
            Text(
                if (list.isEmpty()) "Nothing here yet" else "$doneCount of ${list.size} bought",
                color = Color.White.copy(alpha = 0.92f),
                style = MaterialTheme.typography.bodyMedium
            )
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
                placeholder = { Text("Add an item") },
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
            ) { Icon(Icons.Default.Add, contentDescription = "Add") }
        }

        // Items
        if (list.isEmpty()) {
            Box(Modifier.fillMaxSize().navigationBarsPadding(), contentAlignment = Alignment.Center) {
                Text(
                    "Your list is empty.\nAdd your first item above.",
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
                                    contentDescription = "Delete",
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
            confirmButton = { TextButton(onClick = { showQr = false }) { Text("Close") } },
            title = { Text("Scan this on the other phone") },
            text = {
                Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = "QR code",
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
            title = { Text("Leave this list?") },
            text = { Text("The list stays for the other person. You can rejoin by scanning their QR code again.") },
            confirmButton = {
                TextButton(onClick = { confirmLeave = false; onLeave() }) { Text("Leave") }
            },
            dismissButton = { TextButton(onClick = { confirmLeave = false }) { Text("Cancel") } }
        )
    }
}
