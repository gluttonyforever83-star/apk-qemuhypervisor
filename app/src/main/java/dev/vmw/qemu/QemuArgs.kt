package dev.vmw.qemu
import dev.vmw.data.Vm
import java.io.File

object QemuArgs {
    fun build(vm: Vm, qmpSock: String, fwDir: File, shareDir: File): List<String> {
        val a = mutableListOf<String>()
        a += listOf("-L", shareDir.path)
        a += listOf("-machine", "${vm.chipset},accel=tcg", "-accel", "tcg,thread=multi")
        a += listOf("-cpu", "max", "-smp", vm.cpus.toString(), "-m", vm.ramMb.toString(), "-name", vm.name)
        if (vm.uefi) {
            val code = File(fwDir, "OVMF_CODE.fd"); val vars = File(fwDir, "${vm.id}_VARS.fd")
            if (!vars.exists()) File(fwDir, "OVMF_VARS.fd").copyTo(vars)
            a += listOf("-drive", "if=pflash,format=raw,unit=0,readonly=on,file=${code.path}")
            a += listOf("-drive", "if=pflash,format=raw,unit=1,file=${vars.path}")
        }
        val hdBoot = if (vm.bootCdFirst) 2 else 1; val cdBoot = if (vm.bootCdFirst) 1 else 2
        if (vm.chipset == "q35" || vm.disks.any { it.iface == "sata" }) a += listOf("-device", "ahci,id=ahci")
        var sata = 0
        vm.disks.forEachIndexed { i, d ->
            a += listOf("-drive", "if=none,id=hd$i,file=${d.path},format=${d.format},cache=writeback,discard=unmap")
            val bi = if (i == 0) ",bootindex=$hdBoot" else ""
            a += listOf("-device", when (d.iface) {
                "virtio" -> "virtio-blk-pci,drive=hd$i$bi"
                "sata" -> "ide-hd,drive=hd$i,bus=ahci.${sata++}$bi"
                else -> "ide-hd,drive=hd$i$bi"
            })
        }
        // CD-ROM всегда есть (для горячей смены ISO); на q35 — на AHCI, на pc — на IDE
        val cd = vm.isoPath?.let { ",file=$it,format=raw,readonly=on" } ?: ""
        a += listOf("-drive", "if=none,id=cd0$cd,media=cdrom")
        val cdBus = if (vm.chipset == "q35") "ide-cd,drive=cd0,id=cdrom0,bus=ahci.${if (vm.disks.any{it.iface=="sata"}) 5 else 0},bootindex=$cdBoot"
                    else "ide-cd,drive=cd0,id=cdrom0,bootindex=$cdBoot"
        a += listOf("-device", cdBus)
        a += listOf("-device", when (vm.video) { "qxl" -> "qxl-vga"; "virtio-vga" -> "virtio-vga"; "cirrus" -> "cirrus-vga"; else -> "VGA" })
        val fw = vm.fwd.joinToString("") { ",hostfwd=${it.proto}::${it.host}-:${it.guest}" }
        a += listOf("-netdev", "user,id=n0$fw", "-device", "${vm.nic},netdev=n0")
        if (vm.sound) a += listOf("-device", "intel-hda", "-device", "hda-duplex")
        vm.sharedDir?.takeIf { it.isNotBlank() }?.let {
            a += listOf("-drive", "if=none,id=shr,file=fat:rw:$it,format=raw", "-device", "ide-hd,drive=shr") }
        a += listOf("-usb", "-device", "usb-tablet", "-device", "usb-mouse", "-device", "usb-kbd")
        a += listOf("-vnc", "127.0.0.1:${vm.vncDisplay},password=off,websocket=${vm.wsPort}")
        a += listOf("-qmp", "unix:$qmpSock,server,nowait", "-display", "none")
        if (vm.extra.isNotBlank()) a += vm.extra.trim().split(Regex("\\s+"))
        return a
    }
    fun cliString(bin: String, args: List<String>) =
        (listOf(bin) + args).joinToString(" ") { if (it.any { c -> c == ' ' || c == '"' || c == '\'' }) "'$it'" else it }
}
