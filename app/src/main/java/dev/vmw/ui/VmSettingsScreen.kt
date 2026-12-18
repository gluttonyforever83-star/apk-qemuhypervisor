package dev.vmw.ui
import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.vmw.data.*
import dev.vmw.qemu.FileImporter
import dev.vmw.qemu.QemuEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun Chips(label: String, opts: List<String>, sel: String, on: (String) -> Unit) {
    Text(label, style = MaterialTheme.typography.labelLarge)
    Row(Modifier.horizontalScroll(rememberScrollState())) { opts.forEach { FilterChip(sel == it, { on(it) }, { Text(it) }, Modifier.padding(end = 6.dp)) } }
}
@OptIn(ExperimentalMaterial3Api::class)
@Composable fun VmSettingsScreen(id: String, back: () -> Unit) {
    val ctx = LocalContext.current; val store = remember { VmStore(ctx) }; val scope = rememberCoroutineScope()
    var vm by remember { mutableStateOf(store.get(id) ?: Vm(id = id)) }
    var progress by remember { mutableStateOf<Int?>(null) }; var msg by remember { mutableStateOf("") }
    var diskGb by remember { mutableStateOf("32") }; var diskIface by remember { mutableStateOf("ide") }
    var fwdText by remember { mutableStateOf(vm.fwd.joinToString(",") { "${it.host}:${it.guest}" }) }
    val totalMb = remember { ActivityManager.MemoryInfo().also { (ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(it) }.totalMem / 1048576 }

    val pickIso = rememberLauncherForActivityResultOpen { uri: Uri ->
        val dst = FileImporter.destFor(ctx, uri, "iso", vm.id)
        scope.launch { FileImporter.copy(ctx, uri, dst).collect { progress = it }; progress = null; vm = vm.copy(isoPath = dst.path) } }
    val pickDisk = rememberLauncherForActivityResultOpen { uri: Uri ->
        val dst = FileImporter.destFor(ctx, uri, "disks", vm.id)
        scope.launch { FileImporter.copy(ctx, uri, dst).collect { progress = it }; progress = null
            val ext = dst.extension.lowercase().let { if (it == "img") "raw" else if (it in listOf("qcow2","raw","vmdk","vdi","vhdx")) it else "raw" }
            vm = vm.copy(disks = vm.disks + DiskCfg(dst.path, ext, diskIface)) } }

    Scaffold(topBar = { TopAppBar(title = { Text("Настройки ВМ") }, navigationIcon = { TextButton(back) { Text("←") } },
        actions = { TextButton({
            val f = fwdText.split(",").mapNotNull { s -> s.trim().split(":").takeIf { it.size == 2 }?.let { p -> p[0].toIntOrNull()?.let { h -> p[1].toIntOrNull()?.let { g -> PortFwd(h, g) } } } }
            store.save(vm.copy(fwd = f, status = store.get(id)?.status ?: VmStatus.Stopped)); back() }) { Text("Сохранить") } }) }) { p ->
        Column(Modifier.padding(p).padding(12.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(vm.name, { vm = vm.copy(name = it) }, label = { Text("Имя") }, modifier = Modifier.fillMaxWidth())
            Chips("Архитектура", listOf("x86_64", "i386"), vm.arch) { vm = vm.copy(arch = it) }
            Chips("Чипсет", listOf("pc", "q35"), vm.chipset) { vm = vm.copy(chipset = it) }
            Chips("Прошивка", listOf("Legacy BIOS", "UEFI OVMF"), if (vm.uefi) "UEFI OVMF" else "Legacy BIOS") { vm = vm.copy(uefi = it.startsWith("UEFI")) }
            OutlinedTextField(vm.cpus.toString(), { it.toIntOrNull()?.let { n -> vm = vm.copy(cpus = n.coerceIn(1, 16)) } }, label = { Text("Ядра CPU (-smp)") })
            OutlinedTextField(vm.ramMb.toString(), { it.toIntOrNull()?.let { n -> vm = vm.copy(ramMb = n) } }, label = { Text("ОЗУ, МБ (-m)") })
            if (vm.ramMb > totalMb * 0.6) Text("⚠ Выбрано больше 60% памяти устройства ($totalMb МБ): система может убить процесс.", color = MaterialTheme.colorScheme.error)
            HorizontalDivider()
            Text("Диски", style = MaterialTheme.typography.titleSmall)
            vm.disks.forEachIndexed { i, d -> Row { Text("${d.format}/${d.iface}: ${d.path.substringAfterLast('/')}", Modifier.weight(1f))
                TextButton({ vm = vm.copy(disks = vm.disks.filterIndexed { j, _ -> j != i }) }) { Text("✕") } } }
            Chips("Интерфейс нового диска", listOf("ide", "sata", "virtio"), diskIface) { diskIface = it }
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                OutlinedTextField(diskGb, { diskGb = it }, label = { Text("ГБ") }, modifier = Modifier.width(90.dp))
                Button({ scope.launch {
                    val path = "${ctx.filesDir}/disks/${vm.id}/disk${vm.disks.size}.qcow2"
                    val (rc, out) = withContext(Dispatchers.IO) { QemuEngine.createQcow2(ctx, path, diskGb.toIntOrNull() ?: 32) }
                    if (rc == 0) vm = vm.copy(disks = vm.disks + DiskCfg(path, "qcow2", diskIface)) else msg = out } }) { Text("Создать qcow2") }
            }
            OutlinedButton({ pickDisk.launch(arrayOf("*/*")) }) { Text("Подключить образ (qcow2/raw/vmdk/vdi/vhdx/img)") }
            HorizontalDivider()
            Text("CD/DVD: ${vm.isoPath?.substringAfterLast('/') ?: "нет"}")
            Row { OutlinedButton({ pickIso.launch(arrayOf("*/*")) }) { Text("Выбрать ISO") }
                TextButton({ vm = vm.copy(isoPath = null) }) { Text("Убрать") } }
            progress?.let { LinearProgressIndicator(progress = { it / 100f }, modifier = Modifier.fillMaxWidth()); Text("Копирование: $it%") }
            Chips("Порядок загрузки", listOf("CD-ROM первым", "HDD первым"), if (vm.bootCdFirst) "CD-ROM первым" else "HDD первым") { vm = vm.copy(bootCdFirst = it.startsWith("CD")) }
            HorizontalDivider()
            Chips("Видеоадаптер", listOf("std", "qxl", "virtio-vga", "cirrus"), vm.video) { vm = vm.copy(video = it) }
            Chips("Сетевая карта", listOf("rtl8139", "e1000", "virtio-net-pci"), vm.nic) { vm = vm.copy(nic = it) }
            OutlinedTextField(fwdText, { fwdText = it }, label = { Text("Проброс портов host:guest,… (напр. 2222:22)") }, modifier = Modifier.fillMaxWidth())
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) { Switch(vm.sound, { vm = vm.copy(sound = it) }); Text("  Звук (intel-hda)") }
            OutlinedTextField(vm.sharedDir ?: "", { vm = vm.copy(sharedDir = it) }, label = { Text("Общая папка VVFAT (путь)") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(vm.extra, { vm = vm.copy(extra = it) }, label = { Text("Доп. флаги QEMU") }, modifier = Modifier.fillMaxWidth())
            if (msg.isNotBlank()) Text(msg, color = MaterialTheme.colorScheme.error)
        }
    }
}
