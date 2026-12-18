# QEMU Hypervisor (Android, arm64-v8a)
QEMU (из Termux) и noVNC скачиваются автоматически при сборке (tools/fetch_qemu.py, нужен python3 и интернет).
Если хотите свои бинарники — положите их заранее:
1. app/src/main/jniLibs/arm64-v8a/libqemu_x86_64.so  (qemu-system-x86_64, собранный под Android/bionic, arm64, с VNC+websocket, qcow2)
2. app/src/main/jniLibs/arm64-v8a/libqemu_img.so     (qemu-img)
3. app/src/main/assets/novnc/  — релиз noVNC (vnc.html, app/, core/, vendor/)
4. Для UEFI: OVMF_CODE.fd и OVMF_VARS.fd в <filesDir>/fw/ (например, через adb push или копирование из assets при первом запуске).
Сборка: gradle :app:assembleDebug (AGP 8.7, JDK 17). Gradle wrapper не включён — сгенерируйте `gradle wrapper`.
Заметки: QEMU запускается с -accel tcg,thread=multi (без KVM). Снапшоты (savevm/loadvm) требуют qcow2-диск.
Если у QEMU нет функций у сборки (websocket, blockdev-*), проверьте `qemu -vnc help`/`query-commands`.
