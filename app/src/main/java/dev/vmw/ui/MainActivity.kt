package dev.vmw.ui
import android.Manifest
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.vmw.data.*
import dev.vmw.service.VmService
import kotlinx.coroutines.delay

sealed interface Route { object List : Route; data class Settings(val id: String) : Route; data class Run(val id: String) : Route }

class MainActivity : ComponentActivity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        setContent { MaterialTheme(colorScheme = darkColorScheme()) { Surface(Modifier.fillMaxSize()) { App() } } }
    }
}

@Composable fun App() {
    var route by remember { mutableStateOf<Route>(Route.List) }
    when (val r = route) {
        is Route.List -> VmList({ route = it })
        is Route.Settings -> VmSettingsScreen(r.id) { route = Route.List }
        is Route.Run -> VmScreen(r.id) { route = Route.List }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable fun VmList(go: (Route) -> Unit) {
    val ctx = LocalContext.current; val store = remember { VmStore(ctx) }
    var vms by remember { mutableStateOf(store.all()) }
    LaunchedEffect(Unit) { while (true) { vms = store.all(); delay(1000) } }
    val imp = rememberLauncherForActivityResultOpen { uri ->
        ctx.contentResolver.openInputStream(uri)?.bufferedReader()?.readText()?.let { runCatching { store.importJson(it) } }
        vms = store.all() }
    var exportId by remember { mutableStateOf<String?>(null) }
    val exp = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) exportId?.let { id -> ctx.contentResolver.openOutputStream(uri)?.use { it.write(store.exportJson(id)!!.toByteArray()) } } }
    Scaffold(topBar = { TopAppBar(title = { Text("Виртуальные машины") },
        actions = { IconButton({ imp.launch(arrayOf("*/*")) }) { Icon(Icons.Default.FileOpen, "Импорт") } }) },
        floatingActionButton = { FloatingActionButton({
            val v = Vm(vncDisplay = store.nextDisplay()); store.save(v); go(Route.Settings(v.id)) }) { Icon(Icons.Default.Add, "Новая ВМ") } }) { p ->
        LazyColumn(Modifier.padding(p).padding(8.dp)) {
            items(vms.sortedBy { it.name }) { vm ->
                Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) { Column(Modifier.padding(12.dp)) {
                    Text(vm.name, style = MaterialTheme.typography.titleMedium)
                    Text("${vm.status} • ${vm.cpus} CPU • ${vm.ramMb} МБ • ${vm.chipset}/${if (vm.uefi) "UEFI" else "BIOS"}")
                    Row {
                        val running = vm.status == VmStatus.Running || vm.status == VmStatus.Paused
                        if (running) TextButton({ go(Route.Run(vm.id)) }) { Text("Открыть") }
                        else TextButton({ VmService.start(ctx, vm.id); go(Route.Run(vm.id)) }) { Text("Запуск") }
                        TextButton({ go(Route.Settings(vm.id)) }, enabled = !running) { Text("Настройки") }
                        TextButton({ store.clone(vm.id); vms = store.all() }, enabled = !running) { Text("Клон") }
                        TextButton({ exportId = vm.id; exp.launch(vm.name + ".vm.json") }) { Text("Экспорт") }
                        TextButton({ store.delete(vm.id); vms = store.all() }, enabled = !running) { Text("Удалить") }
                    } } }
            }
        }
    }
}

@Composable fun rememberLauncherForActivityResultOpen(onUri: (android.net.Uri) -> Unit) =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(onUri) }
