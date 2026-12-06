# Panduan Profiling — Alyn SA-MP Mobile

Tujuan: mengukur dulu sebelum optimasi. Semua hot path game ada di native
(`libAlyn_SAMPMOBILE.so`), jadi profiling difokuskan ke situ.

## 0. Overlay FPS in-game (paling cepat)

1. Masuk server, buka chat, ketik `/dl`.
2. Muncul di kiri atas: `FPS: ... | Frame: ... ms` plus info kendaraan terdekat.
3. Ketik `/dl` lagi untuk mematikan.

Kalau `Frame` stabil di bawah 16.7 ms tapi terasa lag → masalahnya jaringan/server,
bukan render. Kalau `Frame` naik-turun tajam → render/CPU-bound.

## 1. Prasyarat

- Device **rooted** atau build Android **userdebug/eng**, ATAU build `debug`
  (native debug symbols) — `simpleperf --app` hanya bisa attach ke app
  debuggable di device non-root.
- Android SDK + NDK 25.1.8937393 (sesuai `app/build.gradle`).
- `simpleperf` di NDK: `%ANDROID_HOME%\ndk\25.1.8937393\simpleperf\`.

## 2. Build

```powershell
# Dari root repo
.\gradlew.bat assembleDebug
# atau release (minify + R8 aktif)
.\gradlew.bat assembleRelease
```

APK: `app/build/outputs/apk/.../alyn_sampmobile.apk`

> Catatan: build pertama dengan LTO (`-flto=thin`) akan lebih lama, itu normal.

## 3. simpleperf (CPU hotspot)

```powershell
$SP = "$env:ANDROID_HOME\ndk\25.1.8937393\simpleperf"
$APP = "com.rawside.client.launcher"

# Rekam 30 detik saat in-game (reproduksi lag-nya dulu)
python "$SP\app_profiler.py" -p $APP --ndk_path "$env:ANDROID_HOME\ndk\25.1.8937393" -r "-g --duration 30" -o perf.data

# Laporan per simbol
python "$SP\report.py" -i perf.data --sort dso,symbol -n 50
```

Yang dicari:

- `libAlyn_SAMPMOBILE.so` — fungsi mana yang paling mahal? (render ImGui,
  netcode RPC, voice decode)
- `libGTASA.so` / RenderWare — memang engine game, biasanya dominan dan wajar
- `libGLESv2` / driver GPU — kalau besar, render-bound; turunkan resolusi/efek
- thread `GC`, `HeapTaskDaemon`, `hwuiTask` — kalau besar, masalah ada di sisi
  Java/UI (bukan C++)
- `kswapd` / `memcpy` besar — tekanan memori, cek jumlah texture/asset

## 4. Perfetto (timeline + frame pacing)

```powershell
adb shell perfetto -o /data/misc/perfetto-traces/trace.pftrace -t 20s sched freq idle am wm gfx view binder_driver
adb pull /data/misc/perfetto-traces/trace.pftrace
```

Buka di https://ui.perfetto.dev, cek:

- Thread render/game: ada gap antar frame? (frame drop)
- Apakah netcode jalan di thread render (blocking)?
- Wakeup latency thread network.

Alternatif frame stats (khusus View-based, tetap berguna untuk jank):

```powershell
adb shell dumpsys gfxinfo com.rawside.client.launcher reset
# ...main 1 menit...
adb shell dumpsys gfxinfo com.rawside.client.launcher
```

## 5. Latency jaringan (terpisah dari FPS)

```powershell
adb shell ping -c 30 <ip-server>
```

Lalu bandingkan dengan `Frame` overlay: kalau `Frame` bagus tapi karakter
"delay", masalahnya round-trip ke server, bukan client. Optimasi C++ tidak
akan menolong di kasus itu.

## 6. Checklist hasil yang ingin didapat

- [ ] Fungsi teratas di `libAlyn_SAMPMOBILE.so` (sampel + %)
- [ ] Apakah frame time naik saat ada chat/teks/scoreboard (uji dengan `/dl`
      dan buka scoreboard)
- [ ] Apakah netcode/voice memblokir render thread
- [ ] Rata-rata FPS & frame-time distribution (min/avg/max) di device target

Setelah data ini ada, baru tentukan optimasi berikutnya (ImGui draw calls,
alokasi per-frame, tick RakNet, dsb.).
