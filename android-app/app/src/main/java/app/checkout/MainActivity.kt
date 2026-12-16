package app.checkout

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.checkout.core.Stylist
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.DateFormat
import java.util.Date

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // If mirror mode was on (e.g. after an update or an Android 14 reboot), make sure it's running.
        if (Store.mirrorOn && !WakeWordService.running && hasPermission(Manifest.permission.RECORD_AUDIO)) runCatching { WakeWordService.start(this) }
        setContent { CheckoutTheme { MainScreen() } }
    }

    private fun hasPermission(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED
}

@Composable
private fun MainScreen() {
    var tab by remember { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize().background(Bg).systemBarsPadding()) {
        Box(Modifier.weight(1f)) {
            when (tab) {
                0 -> HomeScreen()
                1 -> WardrobeScreen()
                2 -> TodoScreen()
                else -> SettingsScreen()
            }
        }
        NavigationBar(containerColor = Card) {
            listOf("🪞" to "Mirror", "👕" to "Wardrobe", "✅" to "To-Do", "⚙️" to "Settings").forEachIndexed { i, (icon, label) ->
                NavigationBarItem(selected = tab == i, onClick = { tab = i }, icon = { Text(icon, fontSize = 20.sp) }, label = { Text(label) })
            }
        }
    }
}

// ---------------------------------------------------------------- Home / setup
@SuppressLint("BatteryLife")
@Composable
private fun HomeScreen() {
    val ctx = LocalContext.current
    var refresh by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh++ }
    fun granted(p: String) = ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED
    val perms = buildList {
        add(Manifest.permission.RECORD_AUDIO); add(Manifest.permission.CAMERA); add(Manifest.permission.ACCESS_COARSE_LOCATION)
        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
    }
    val askPerms = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refresh++ }
    @Suppress("UNUSED_EXPRESSION") refresh // re-read permission state after returning from settings
    val micOk = granted(Manifest.permission.RECORD_AUDIO) && granted(Manifest.permission.CAMERA)
    val overlayOk = Build.VERSION.SDK_INT < 29 || Settings.canDrawOverlays(ctx)
    val batteryOk = ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName)
    val keyOk = Store.apiKey.isNotBlank()
    var on by remember { mutableStateOf(Store.mirrorOn) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Checkout", fontSize = 30.sp, fontWeight = FontWeight.Bold)
        Text("Stick the phone to your mirror. Say “click” to start an outfit check and “thank you bye” to finish.", color = Dim)

        Row(Modifier.fillMaxWidth().background(Card, RoundedCornerShape(18.dp)).padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Mirror mode", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Text(WakeWordService.state.value, color = if (WakeWordService.state.value == WakeWordService.LISTENING) Green else Dim)
            }
            Switch(checked = on, enabled = micOk && keyOk, onCheckedChange = {
                on = it; Store.mirrorOn = it
                if (it) WakeWordService.start(ctx) else WakeWordService.stop(ctx)
            })
        }
        if (!keyOk) Text("Add your Anthropic API key in Settings to switch it on.", color = Gold)

        Text("Setup", fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
        SetupRow("Microphone, camera, location, notifications", perms.all(::granted)) { askPerms.launch(perms.toTypedArray()) }
        SetupRow("Display over other apps (lets “click” open the check from anywhere)", overlayOk) {
            ctx.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${ctx.packageName}")))
        }
        SetupRow("Don't let battery saving stop it", batteryOk) {
            ctx.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}")))
        }
        SetupRow("API key", keyOk) { }

        OutlinedButton(onClick = { ctx.startActivity(Intent(ctx, ConversationActivity::class.java)) }, enabled = micOk && keyOk, modifier = Modifier.fillMaxWidth()) {
            Text("Try an outfit check now")
        }
        Text("Tip: keep the phone plugged in. On Samsung, also set Settings › Battery › Background usage limits › Never sleeping apps › add Checkout.", color = Dim, fontSize = 13.sp)
    }
}

@Composable
private fun SetupRow(label: String, ok: Boolean, fix: () -> Unit) {
    Row(Modifier.fillMaxWidth().background(Card, RoundedCornerShape(14.dp)).clickable(enabled = !ok, onClick = fix).padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(if (ok) "✅" else "⚠️", fontSize = 18.sp)
        Spacer(Modifier.size(12.dp))
        Text(label, Modifier.weight(1f))
        if (!ok) Text("Fix", color = Gold, fontWeight = FontWeight.Bold)
    }
}

// ---------------------------------------------------------------- Wardrobe
private val CATEGORIES = listOf("Top", "Bottom", "Dress", "Ethnic", "Outerwear", "Shoes", "Accessory", "Other")

@Composable
private fun WardrobeScreen() {
    var adding by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Item?>(null) }
    LazyVerticalGrid(GridCells.Adaptive(150.dp), Modifier.fillMaxSize().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Button(onClick = { adding = true }, Modifier.fillMaxWidth()) { Text("＋ Add a wardrobe item") }
        }
        if (Store.wardrobe.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
            Text("Add your favourite clothes and shoes so Checkout can suggest real swaps.", color = Dim, modifier = Modifier.padding(24.dp))
        }
        items(Store.wardrobe, key = { it.id }) { item ->
            Column(Modifier.background(Card, RoundedCornerShape(14.dp)).clip(RoundedCornerShape(14.dp)).clickable { deleting = item }) {
                val bmp = remember(item.id) { Store.itemPhoto(item.id).takeIf { it.exists() }?.readBytes()?.let(Img::bitmap)?.asImageBitmap() }
                if (bmp != null) Image(bmp, item.name, Modifier.fillMaxWidth().aspectRatio(1f), contentScale = ContentScale.Crop)
                else Box(Modifier.fillMaxWidth().aspectRatio(1f), contentAlignment = Alignment.Center) { Text("👕", fontSize = 40.sp) }
                Column(Modifier.padding(8.dp)) {
                    Text(item.name, fontWeight = FontWeight.Bold)
                    Text(item.category + if (item.colors.isNotBlank()) " · ${item.colors}" else "", color = Dim, fontSize = 13.sp)
                    if (item.description.isNotBlank()) Text(item.description, color = Dim, fontSize = 12.sp)
                }
            }
        }
    }
    if (adding) AddItemDialog { adding = false }
    deleting?.let { item ->
        AlertDialog(onDismissRequest = { deleting = null }, title = { Text("Delete “${item.name}”?") },
            confirmButton = { TextButton({ Store.removeItem(item.id); deleting = null }) { Text("Delete") } },
            dismissButton = { TextButton({ deleting = null }) { Text("Cancel") } })
    }
}

@Composable
private fun AddItemDialog(close: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    var category by remember { mutableStateOf(CATEGORIES[0]) }
    var colors by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var photo by remember { mutableStateOf<ByteArray?>(null) }
    var ai by remember { mutableStateOf(true) }
    val captureUri = remember {
        val f = File(ctx.cacheDir, "wardrobe_capture.jpg")
        FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f)
    }
    val takePicture = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok -> if (ok) photo = Img.fromUri(ctx, captureUri, 512) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri -> if (uri != null) photo = Img.fromUri(ctx, uri, 512) }

    AlertDialog(
        onDismissRequest = close,
        title = { Text("Add wardrobe item") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                photo?.let { p -> remember(p) { Img.bitmap(p)?.asImageBitmap() }?.let { Image(it, null, Modifier.size(120.dp).clip(RoundedCornerShape(10.dp)), contentScale = ContentScale.Crop) } }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton({ takePicture.launch(captureUri) }) { Text("📷 Camera") }
                    OutlinedButton({ pick.launch("image/*") }) { Text("🖼️ Gallery") }
                }
                OutlinedTextField(name, { name = it }, label = { Text("Name, e.g. Navy linen shirt") }, singleLine = true)
                Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    CATEGORIES.take(4).forEach { c -> FilterChip(category == c, { category = c }, { Text(c, fontSize = 12.sp) }) }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    CATEGORIES.drop(4).forEach { c -> FilterChip(category == c, { category = c }, { Text(c, fontSize = 12.sp) }) }
                }
                OutlinedTextField(colors, { colors = it }, label = { Text("Colours") }, singleLine = true)
                OutlinedTextField(notes, { notes = it }, label = { Text("Notes (fit, season…)") })
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(ai, { ai = it }); Text("Let AI describe it from the photo")
                }
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank(), onClick = {
                val p = photo
                val item = Store.addItem(name.trim(), category, colors.trim(), notes.trim(), p)
                if (p != null && ai && Store.apiKey.isNotBlank()) scope.launch {
                    val d = withContext(Dispatchers.IO) { runCatching { Stylist.describeItem(Store.apiKey, p, item.name, item.category) }.getOrNull() }
                    if (!d.isNullOrBlank()) Store.setDescription(item.id, d)
                }
                close()
            }) { Text("Save") }
        },
        dismissButton = { TextButton(close) { Text("Cancel") } },
    )
}

// ---------------------------------------------------------------- To-Do (also used by TodoActivity)
@Composable
fun TodoScreen() {
    var list by remember { mutableStateOf("shopping") }
    var title by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize()) {
        TabRow(selectedTabIndex = if (list == "shopping") 0 else 1, containerColor = Bg) {
            Tab(list == "shopping", { list = "shopping" }, text = { Text("🛍️ Shopping") })
            Tab(list == "tasks", { list = "tasks" }, text = { Text("📝 Tasks") })
        }
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(title, { title = it }, Modifier.weight(1f), placeholder = { Text(if (list == "shopping") "Something to buy…" else "Something to do…") }, singleLine = true)
                Spacer(Modifier.size(8.dp))
                Button(enabled = title.isNotBlank(), onClick = { Store.addTodo(title.trim(), notes.trim(), list); title = ""; notes = "" }) { Text("Add") }
            }
            OutlinedTextField(notes, { notes = it }, Modifier.fillMaxWidth(), placeholder = { Text("Notes (optional)") }, singleLine = true)
        }
        val items = Store.todos.filter { it.list == list }.sortedWith(compareBy<Todo> { it.done }.thenByDescending { it.created })
        LazyColumn(Modifier.weight(1f).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (items.isEmpty()) item {
                Text(if (list == "shopping") "Nothing to buy. Tell Checkout “I need new sneakers” and it shows up here." else "No tasks.", color = Dim, modifier = Modifier.padding(24.dp))
            }
            items(items, key = { it.id }) { t ->
                Row(Modifier.fillMaxWidth().background(Card, RoundedCornerShape(12.dp)).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(t.done, { Store.toggleTodo(t.id) })
                    Column(Modifier.weight(1f)) {
                        Text(t.title, color = if (t.done) Dim else androidx.compose.ui.graphics.Color.Unspecified)
                        if (t.notes.isNotBlank()) Text(t.notes, color = Dim, fontSize = 13.sp)
                        Text((if (t.source == "Checkout") "🪞 added by Checkout · " else "") + DateFormat.getDateInstance().format(Date(t.created)), color = Dim, fontSize = 12.sp)
                    }
                    TextButton({ Store.removeTodo(t.id) }) { Text("✕", color = Dim) }
                }
            }
            if (items.any { it.done }) item {
                TextButton({ Store.clearDone(list) }, Modifier.fillMaxWidth()) { Text("Clear completed") }
            }
        }
    }
}

// ---------------------------------------------------------------- Settings
@Composable
private fun SettingsScreen() {
    var key by remember { mutableStateOf(Store.apiKey) }
    var city by remember { mutableStateOf(Store.city) }
    var effort by remember { mutableStateOf(Store.effort) }
    var lang by remember { mutableStateOf(Store.lang) }
    var saved by remember { mutableStateOf(false) }
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Text("Settings", fontSize = 24.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(key, { key = it; saved = false }, Modifier.fillMaxWidth(), label = { Text("Anthropic API key") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
            Text("Stored only on this phone and sent only to Anthropic. Give the key a low monthly spend limit.", color = Dim, fontSize = 13.sp)
        }
        item {
            Text("How carefully it thinks")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("low" to "Fast", "medium" to "Balanced", "high" to "Careful").forEach { (v, l) -> FilterChip(effort == v, { effort = v; saved = false }, { Text(l) }) }
            }
        }
        item {
            Text("Speech language")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("en-IN" to "English (India)", "en-US" to "US", "en-GB" to "UK", "hi-IN" to "हिन्दी").forEach { (v, l) -> FilterChip(lang == v, { lang = v; saved = false }, { Text(l, fontSize = 12.sp) }) }
            }
            Text("The wake word “click” is always English.", color = Dim, fontSize = 13.sp)
        }
        item {
            OutlinedTextField(city, { city = it; saved = false }, Modifier.fillMaxWidth(), label = { Text("Home city (used if location is off)") }, singleLine = true)
        }
        item {
            Button({ Store.apiKey = key; Store.city = city; Store.effort = effort; Store.lang = lang; saved = true }, Modifier.fillMaxWidth()) {
                Text(if (saved) "Saved ✓" else "Save settings")
            }
        }
        item { Text("Past outfit checks", fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 12.dp)) }
        if (Store.history.isEmpty()) item { Text("None yet.", color = Dim) }
        items(Store.history, key = { it.id }) { h ->
            Row(Modifier.fillMaxWidth().background(Card, RoundedCornerShape(12.dp)).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                val bmp = remember(h.id) { Store.historyPhoto(h.id).takeIf { it.exists() }?.readBytes()?.let(Img::bitmap)?.asImageBitmap() }
                if (bmp != null) Image(bmp, null, Modifier.size(52.dp).clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.Crop)
                Spacer(Modifier.size(10.dp))
                Column {
                    Text("${h.score}/10 · ${h.decision}", fontWeight = FontWeight.Bold)
                    Text(h.headline, color = Dim, fontSize = 13.sp)
                    Text(DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(h.at)), color = Dim, fontSize = 12.sp)
                }
            }
        }
    }
}
