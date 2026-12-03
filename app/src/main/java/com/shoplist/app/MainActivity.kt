package com.shoplist.app

import android.content.SharedPreferences
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import java.util.UUID

private const val PREFIX = "shoplist://join/"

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
        val prefs = getSharedPreferences("shoplist", MODE_PRIVATE)
        setContent { MaterialTheme { App(prefs) } }
    }
}

@Composable
fun App(prefs: SharedPreferences) {
    var ready by remember { mutableStateOf(Firebase.auth.currentUser != null) }
    var failed by remember { mutableStateOf(false) }
    var listId by remember { mutableStateOf(prefs.getString("listId", null)) }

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
    Surface(Modifier.fillMaxSize()) {
        when {
            !ready -> Box(Modifier.fillMaxSize(), Alignment.Center) {
                Text(if (failed) "Connect to the internet once to start." else "Loading...")
            }
            current == null -> HomeScreen(onJoin = saveId)
            else -> ListScreen(current, onLeave = { saveId(null) })
        }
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

    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("Shared Shopping List", style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(32.dp))
        Button(
            onClick = { onJoin(UUID.randomUUID().toString()) },
            modifier = Modifier.fillMaxWidth()
        ) { Text("Create a new list") }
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
            modifier = Modifier.fillMaxWidth()
        ) { Text("Scan a QR code") }
    }
}

@Composable
fun ListScreen(listId: String, onLeave: () -> Unit) {
    val repo = remember(listId) { ListRepo(listId) }
    val list by remember(listId) { repo.observe() }.collectAsState(initial = emptyList())
    var text by remember { mutableStateOf("") }
    var showQr by remember { mutableStateOf(false) }
    var confirmLeave by remember { mutableStateOf(false) }

    Column(
        Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding().padding(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Shopping list",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = { showQr = true }) { Text("Share QR") }
            TextButton(onClick = { confirmLeave = true }) { Text("Leave") }
        }

        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                modifier = Modifier.weight(1f),
                singleLine = true,
                placeholder = { Text("Add an item") }
            )
            Spacer(Modifier.width(8.dp))
            Button(onClick = {
                if (text.isNotBlank()) {
                    repo.add(text.trim())
                    text = ""
                }
            }) { Text("Add") }
        }

        LazyColumn(Modifier.fillMaxSize()) {
            items(list, key = { it.id }) { item ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = item.done,
                        onCheckedChange = { repo.setDone(item.id, it) }
                    )
                    Text(
                        item.name,
                        modifier = Modifier.weight(1f),
                        textDecoration = if (item.done) TextDecoration.LineThrough else null,
                        color = if (item.done) MaterialTheme.colorScheme.outline
                        else MaterialTheme.colorScheme.onSurface
                    )
                    IconButton(onClick = { repo.delete(item.id) }) {
                        Icon(Icons.Default.Delete, contentDescription = "Delete")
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
            title = { Text("Leave this list?") },
            text = { Text("The list stays for the other person. You can rejoin by scanning their QR code again.") },
            confirmButton = {
                TextButton(onClick = { confirmLeave = false; onLeave() }) { Text("Leave") }
            },
            dismissButton = { TextButton(onClick = { confirmLeave = false }) { Text("Cancel") } }
        )
    }
}
