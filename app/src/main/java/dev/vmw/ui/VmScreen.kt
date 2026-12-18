package dev.vmw.ui
import android.annotation.SuppressLint
import android.content.Context
import android.view.inputmethod.InputMethodManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import dev.vmw.data.*
import dev.vmw.qemu.FileImporter
import dev.vmw.service.VmService
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

enum class Scale(val label: String, val q: String) { Fit("Вписать", "resize=scale"), One("1:1", "resize=off"), Full("Полный", "resize=scale") }

@SuppressLint("SetJavaScriptEnabled")
@OptIn(ExperimentalMaterial3Api::class)
@Composable fun VmScreen(id: String, back: () -> Unit) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope(); val clip = LocalClipboardManager.current
    val store = remember { VmStore(ctx) }; val vm = remember { store.get(id)!! }
    var engine by remember { mutableStateOf(VmService.engines[id]) }
    LaunchedEffect(Unit) { while (engine == null) { delay(200); engine = VmService.engines[id] } }
    val qmp = engine?.qmp
    var status by remember { mutableStateOf(vm.status) }
    LaunchedEffect(Unit) { while (true) { status = store.get(id)?.status ?: VmStatus.Stopped; delay(700) } }
    var scale by remember { mutableStateOf(Scale.Fit) }; var touchpad by remember { mutableStateOf(false) }
    var panel by remember { mutableStateOf<String?>(null) }; var bar by remember { mutableStateOf(true) }
    var web by remember { mutableStateOf<WebView?>(null) }; var err by remember { mutableStateOf("") }
    val mods = remember { mutableStateMapOf<String, Boolean>() }
    val logs = remember { mutableStateListOf<String>() }
    LaunchedEffect(engine) { engine?.log?.collect { logs.add(it); if (logs.size > 1500) logs.removeAt(0) } }
    fun q(block: suspend dev.vmw.qemu.QmpClient.() -> Unit) { scope.launch { try { qmp?.block(); err = "" } catch (e: Exception) { err = e.message ?: "ошибка" } } }
    val pickIso = rememberLauncherForActivityResultOpen { uri ->
        val dst = FileImporter.destFor(ctx, uri, "iso", id)
        scope.launch { FileImporter.copy(ctx, uri, dst).collect { }; q { changeIso(dst.path) } } }
    var snapName by remember { mutableStateOf("snap1") }; var snapInfo by remember { mutableStateOf("") }

    Column(Modifier.fillMaxSize()) {
        if (bar) {
            Surface(tonalElevation = 4.dp) { Column {
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(back) { Text("←") }
                    Text(status.name, Modifier.padding(horizontal = 6.dp))
                    TextButton({ q { powerdown() } }) { Text("Выкл (ACPI)") }
                    TextButton({ VmService.cmd(ctx, id, "KILL") }) { Text("Выдернуть") }
                    TextButton({ q { reset() } }) { Text("Reset") }
                    TextButton({ VmService.cmd(ctx, id, "PAUSE") }) { Text(if (status == VmStatus.Paused) "▶ Cont" else "⏸ Stop") }
                    TextButton({ panel = if (panel == "snap") null else "snap" }) { Text("Снимки") }
                    TextButton({ panel = if (panel == "iso") null else "iso" }) { Text("ISO") }
                    TextButton({ panel = if (panel == "keys") null else "keys" }) { Text("Клавиши") }
                    TextButton({ panel = if (panel == "log") null else "log" }) { Text("Логи") }
                    Scale.values().forEach { s -> FilterChip(scale == s, { scale = s; if (s == Scale.Full) bar = false
                        web?.loadUrl(url(vm, s)) }, { Text(s.label) }, Modifier.padding(end = 4.dp)) }
                    FilterChip(touchpad, { touchpad = !touchpad }, { Text(if (touchpad) "Тачпад" else "Тап") })
                    TextButton({ web?.let { w -> w.requestFocus(); w.evaluateJavascript("document.getElementById('noVNC_keyboardinput')&&document.getElementById('noVNC_keyboardinput').focus()", null)
                        (ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(w, 0) } }) { Text("⌨") }
                }
                if (err.isNotBlank()) Text(err, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 8.dp))
                when (panel) {
                    "snap" -> Column(Modifier.padding(8.dp)) {
                        OutlinedTextField(snapName, { snapName = it.filter { c -> c.isLetterOrDigit() || c == '_' } }, label = { Text("Имя снимка") })
                        Row { TextButton({ q { saveSnapshot(snapName); snapInfo = listSnapshots() } }) { Text("Создать") }
                            TextButton({ q { loadSnapshot(snapName) } }) { Text("Откатить") }
                            TextButton({ q { deleteSnapshot(snapName); snapInfo = listSnapshots() } }) { Text("Удалить") }
                            TextButton({ q { snapInfo = listSnapshots() } }) { Text("Список") } }
                        if (snapInfo.isNotBlank()) Text(snapInfo, style = MaterialTheme.typography.bodySmall) }
                    "iso" -> Row(Modifier.padding(8.dp)) { Button({ pickIso.launch(arrayOf("*/*")) }) { Text("Сменить ISO") }
                        Spacer(Modifier.width(8.dp)); OutlinedButton({ q { ejectIso() } }) { Text("Извлечь") } }
                    "keys" -> Column(Modifier.padding(8.dp)) {
                        Row(Modifier.horizontalScroll(rememberScrollState())) {
                            TextButton({ q { ctrlAltDel() } }) { Text("Ctrl+Alt+Del") }; TextButton({ q { altTab() } }) { Text("Alt+Tab") }
                            TextButton({ q { win() } }) { Text("Win") }; TextButton({ q { altF4() } }) { Text("Alt+F4") }
                            TextButton({ q { taskMgr() } }) { Text("Ctrl+Shift+Esc") } }
                        Row(Modifier.horizontalScroll(rememberScrollState())) {
                            listOf("ctrl" to "Ctrl", "alt" to "Alt", "shift" to "Shift", "meta_l" to "Win").forEach { (k, l) ->
                                FilterChip(mods[k] == true, { val n = mods[k] != true; mods[k] = n; q { keyState(k, n) } }, { Text(l) }, Modifier.padding(end = 4.dp)) }
                            listOf("esc" to "Esc", "tab" to "Tab").forEach { (k, l) -> TextButton({ q { sendKeys(k) } }) { Text(l) } } }
                        Row(Modifier.horizontalScroll(rememberScrollState())) { (1..12).forEach { n -> TextButton({ q { sendKeys("f$n") } }) { Text("F$n") } } } }
                    "log" -> Column(Modifier.height(220.dp).padding(8.dp)) {
                        TextButton({ clip.setText(AnnotatedString(engine?.commandLine() ?: "")) }) { Text("Копировать CLI-команду") }
                        LazyColumn(reverseLayout = true) { items(logs.reversed()) { Text(it, style = MaterialTheme.typography.bodySmall) } } }
                }
            } }
        } else TextButton({ bar = true }) { Text("▼ Панель") }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            AndroidView(factory = { c -> WebView(c).apply {
                settings.javaScriptEnabled = true; settings.domStorageEnabled = true
                settings.allowFileAccess = true; settings.allowFileAccessFromFileURLs = true; settings.allowUniversalAccessFromFileURLs = true
                val loader = androidx.webkit.WebViewAssetLoader.Builder()
                    .addPathHandler("/assets/", androidx.webkit.WebViewAssetLoader.AssetsPathHandler(c)).build()
                settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(v: WebView, r: android.webkit.WebResourceRequest) = loader.shouldInterceptRequest(r.url)
                }
                loadUrl(url(vm, scale)); web = this } }, modifier = Modifier.fillMaxSize())
            if (touchpad) {
                Box(Modifier.fillMaxSize().pointerInput(Unit) { detectDragGestures { c, d -> c.consume(); q { mouseRel(d.x.toInt() * 2, d.y.toInt() * 2) } } }
                    .pointerInput(Unit) { detectTapGestures(onTap = { q { click("left") } }, onLongPress = { q { click("right") } }, onDoubleTap = { q { click("left"); click("left") } }) })
                Row(Modifier.align(Alignment.BottomCenter).padding(8.dp)) {
                    Button({ q { click("left") } }) { Text("ЛКМ") }; Spacer(Modifier.width(6.dp))
                    Button({ q { click("right") } }) { Text("ПКМ") }; Spacer(Modifier.width(6.dp))
                    Button({ q { click("wheel-up") } }) { Text("▲") }; Spacer(Modifier.width(6.dp))
                    Button({ q { click("wheel-down") } }) { Text("▼") } }
            }
        }
    }
}
private fun url(vm: Vm, s: Scale) = "https://appassets.androidplatform.net/assets/novnc/vnc.html?host=127.0.0.1&port=${vm.wsPort}&autoconnect=true&${s.q}&reconnect=true&show_dot=true"
