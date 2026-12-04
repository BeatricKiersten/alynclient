# AlynWeb — Panduan Sisi Server (SA-MP 0.3.7 + Pawn.RakNet)

Dokumen ini untuk **scripter server** yang mau bikin UI HTML/JS di client Alyn
SA-MP Mobile (Android). Semua yang ditulis di sini sudah **teruji di server
test** (`D:\test\alynweb_testserver`) dengan bukti di log — bukan teori.

Untuk protokol/wire format dan sisi client, lihat `docs/ALYNWEB.md`.

---

## Status: apa yang SUDAH terbukti jalan

- Panel HTML dari server **tampil** di client (RPC 208 CREATE + VISIBLE).
- **Touch masuk ke WebView** — drag kartu dan tap tombol bekerja.
- **Event client → server masuk** (RPC 209): `ready`, `tap`, `ping`, `tolldrop`.
- **Event server → client masuk** (`Web_Send` → `alynweb.on(...)` di halaman).
- `alynweb.close()` dari halaman → `OnWebClosed` di server.
- **Tanpa crash** (perbaikan `CallLocalFunction` sudah masuk, lihat bawah).

Bukti di log testserver:

```
[tolltest] open p=0 view=42 html=1282 bytes ...
[tolltest] p=0 view=42 event='ready' payload='touch'
[tolltest] p=0 view=42 event='tap' payload='1'
[tolltest] p=0 closed view 42
```

---

## 1. Persiapan server (WAJIB — 90% masalah ada di sini)

### pawnraknet.dll

Hanya **satu** build yang benar untuk SA-MP 0.3.7-R2:

| Properti | Nilai benar |
|---|---|
| Ukuran | **458.752 byte** |
| SHA256 (awalan) | `0512D24601406450…` |
| Versi | Pawn.RakNet 1.6.0 win32 (katursis, resmi) |

Build **salah** yang beredar: 537.031 byte (ada 2 varian berbeda). Cirinya:
`Loading plugin: pawnraknet.dll ... Failed.` dan semua command yang butuh
plugin hilang. Ada copy jelek di `D:\test\scriptfiles\pawnraknet.dll` —
**jangan** dipakai.

Lokasi: `<server>\plugins\pawnraknet.dll`, dan **harus ditulis pertama** di
`server.cfg`:

```
plugins pawnraknet.dll
```

`pawnraknet.cfg` cukup:

```
InterceptIncomingRPC = true
```

(Tanpa itu, `ICustomRPC:209` tidak pernah dipanggil.)

### Jangan dua server sekaligus

Windows mengizinkan **dua proses bind UDP port yang sama**. Akibatnya event
client bisa kebagian ke proses yang salah — gejala aneh (event kadang masuk
kadang tidak). Selalu pastikan **satu instance**:

```powershell
Get-Process samp-server | Select-Object Id, StartTime
netstat -ano | findstr :7155
```

### DLL kadang "Failed." padahal file-nya benar

Sesaat setelah file DLL di-copy, antivirus masih memindai → LoadLibrary gagal.
Tunggu beberapa detik lalu start ulang. Kalau DLL sering ketimpa build salah
oleh launcher, set read-only:

```powershell
Set-ItemProperty plugins\pawnraknet.dll -Name IsReadOnly -Value $true
```

---

## 2. Include: `alynweb.inc`

Include yang dipakai compile: `D:\test\pawno\include\alynweb.inc`
(copy identik ada di `alyn_samp_v17_1\server\` dan
`alynweb_testserver\gamemodes\` — **jaga ketiganya tetap sama**).

```pawn
#include <Pawn.RakNet>   // WAJIB sebelum alynweb
#include <alynweb>
```

**Script yang meng-include alynweb WAJIB mengimplementasikan dua callback**
(dipanggil langsung, jadi kalau tidak ada = error compile, bukan diam-diam
dilewati):

```pawn
public OnWebEvent(playerid, viewid, const event[], const payload[])
public OnWebClosed(playerid, viewid)
```

### API cepat

| Fungsi | Fungsi |
|---|---|
| `Web_Create(playerid, viewid, html[], x, y, w, h, interactive, staticview=false)` | Bikin view **dan otomatis menampilkannya** (bug client CREATE-tidak-show sudah ditangani di sini). Koordinat 0.0–1.0 dari layar. `staticview=true` = WebView dedicated di-pin ke viewid (state JS bertahan, update via `Web_Send`); default = shared dari pool warm-up. |
| `Web_Show(playerid, viewid, bool)` | Tampil/sembunyi tanpa reload. |
| `Web_SetBounds(playerid, viewid, x, y, w, h)` | Pindah/resize **tanpa reload** (state JS tetap). Bagus untuk animasi buka/tutup. |
| `Web_SetInteractive(playerid, viewid, bool)` | `false` = display-only (render tapi sentuhan tembus ke game). |
| `Web_Send(playerid, viewid, event[], payload[])` | Server → JS: diterima `alynweb.on(event, cb)`. |
| `Web_Execute(playerid, viewid, js[])` | Jalankan JS mentah di view. |
| `Web_Destroy(playerid, viewid)` | Tutup satu view. |
| `Web_DestroyAll(playerid)` | Tutup semua view player. |
| `Web_Pause(playerid, bool)` | Pause/resume semua WebView player. |
| `AlynWeb_AppendShim(html[])` | Tambah shim JS ke halaman yang kamu bangun (WAJIB, lihat §3). |

Catatan:
- Client mendukung **banyak view bersamaan**, tiap view dikontrol per `viewid`;
  id valid 1–65535. View **shared** (default) meminjam WebView dari pool yang
  sudah di-warm-up — cepat dibuka, state dibuang saat destroy. View **static**
  (`staticview=true`) dapat WebView dedicated yang state DOM/JS-nya bertahan;
  ideal untuk HUD/peta non-interaktif yang di-refresh tiap menit pakai
  `Web_Send` (tanpa reload). Tiap static view = 1 renderer Chromium, jadi
  jangan berlebihan di device kelas bawah.
- Nama event maks 63 karakter; payload maks 8192 karakter
  (`ALYNWEB_MAX_PAYLOAD - 1`).

---

## 3. Membuat halaman

Aturan keras:

1. **HTML maks 8192 karakter** (payload satu RPC). Bangun dengan `strcat` ke
   buffer `new html[ALYNWEB_MAX_PAYLOAD];` dan ukur dengan `strlen()`.
2. **Setiap halaman HARUS punya shim `window.alynweb`** — client rilis
   TIDAK menyuntik shim-nya ke halaman server. Tanpa shim: halaman tetap
   tampil (CSS jalan) tapi **semua JavaScript mati diam-diam** — tombol
   "tidak bisa dipencet", tidak ada event `ready`.
3. Script halamanmu ditulis **setelah** shim.

Pola minimal (resep lengkap, tinggal ganti isinya):

```pawn
new html[ALYNWEB_MAX_PAYLOAD];
strcat(html, "<div id='o'>halo</div>");
AlynWeb_AppendShim(html);                       // <script>shim</script>
strcat(html, "<script>alynweb.emit('ready','');</script>");
Web_Create(playerid, 1, html, 0.30, 0.30, 0.40, 0.30);
```

JS yang tersedia di halaman:

```js
alynweb.emit('namaEvent', 'payload');  // → OnWebEvent(playerid, viewid, "namaEvent", "payload")
alynweb.on('namaEvent', function(p){}); // ← Web_Send(playerid, viewid, "namaEvent", "...")
alynweb.close();                        // → OnWebClosed(playerid, viewid)
```

Tips UX mobile:
- Jangan wajib-kan drag — beri **fallback tap** (kartu toll: klik terminal
  juga membayar).
- Untuk area yang harus menerima sentuhan: `touch-action:none` +
  dengarkan `pointerdown`/`touchstart`.
- `interactive = false` untuk HUD display-only (sentuhan tembus ke game).

---

## 4. Tiga jebakan client & penanganannya

| # | Jebakan | Penanganan |
|---|---|---|
| 1 | `Web_Create` (opcode CREATE) **tidak menampilkan** view — `WebUI.create()` client memanggil `setVisible(false)`. Dulu harus `Web_Show` manual setiap kali. | **Sudah otomatis di inc**: `Web_Create` selalu mengirim VISIBLE setelah CREATE. |
| 2 | Client **tidak menyuntik shim** `window.alynweb` ke halaman server → JS mati. (Halaman bawaan client tidak masalah karena mendefinisikan sendiri.) | Halaman harus definisikan sendiri — pakai `AlynWeb_AppendShim()`. |
| 3 | **`CallLocalFunction` di dalam `ICustomRPC:209` crash server.** Pawn.RakNet memanggil handler lewat `amx_Exec()` di luar callback SA-MP, jadi pointer "current script" SA-MP salah → string argumen dibaca dari AMX lain → exception di `samp-server.exe` (alamat 0x0047467C, terlihat `"ddss"` + `"OnWebEvent"` di stack). | **Sudah fix di inc**: handler memanggil `OnWebEvent`/`OnWebClosed` **langsung** (direct call, satu AMX). Jangan kembalikan `CallLocalFunction` di jalur RPC. |

---

## 5. Troubleshooting (gejala → penyebab → solusi)

| Gejala | Penyebab | Solusi |
|---|---|---|
| Command `/test*` tidak ada / "Unknown command" | Plugin gagal load: `Loading plugin: pawnraknet.dll ... Failed.` | Cek DLL = 458.752 byte SHA `0512D246…`; tunggu AV selesai scan; start ulang. |
| Panel tidak muncul sama sekali | (dulu) CREATE tanpa VISIBLE | Sekarang otomatis di `Web_Create`. Kalau pakai inc lama → tambah `Web_Show`. |
| Panel muncul tapi tidak bisa diinteraksi / JS mati | Halaman tanpa shim `window.alynweb` | `AlynWeb_AppendShim(html)` sebelum script halamanmu. |
| Counter/tap tidak pernah bertambah | JS halaman error parse (mis. string shim rusak saat generate) | Uji JS-nya: extract `<script>…</script>` lalu `node --check file.js`. |
| **Server crash** beberapa detik setelah panel dibuka | `CallLocalFunction` di `ICustomRPC:209` (lihat §4.3) | Sudah fix di inc (direct call). Cek `crashinfo.txt`: kalau stack berisi `"ddss"`/`"OnWebEvent"` berarti inc lama terpasang. |
| Event kadang masuk, kadang tidak | Dua `samp-server` jalan bersamaan (UDP bisa double-bind) | Matikan semua, jalankan SATU. `netstat -ano | findstr :PORT`. |
| Event `ready` tidak pernah masuk padahal halaman tampil | JS mati (shim) ATAU `InterceptIncomingRPC` mati | Shim + `pawnraknet.cfg`. |
| Panel toll test berbeda dengan produksi | HTML toll di-generate ulang ke `tolltest.pwn` | Regenerate dari `TOLLWEB.pwn` agar byte identik; **cek `emit(''+n` tidak berubah jadi `emit('+n`** (bug mangling string PowerShell — sudah pernah kejadian). |

---

## 6. Uji di testserver (`D:\test\alynweb_testserver`, port 7155)

Filterscript: `tolltest.amx` (HTML toll byte-identik dengan produksi).
Urutan tes dari paling dasar:

| Command | Yang diuji | Hasil benar |
|---|---|---|
| `/testtouch` | JS + touch + RPC 209 | Teks jadi **"JS OK - TAP DI SINI"**; tiap tap: **"TOUCH OK"** + angka naik; log: `event='ready' payload='touch'`, `event='tap' payload='N'`. |
| `/testuim` | Payload kecil + Web_Send | Tombol PING → teks jadi **"PONG OK"**. |
| `/testui` | Panel toll asli | Tarik kartu ke terminal **atau ketuk terminal** → **"LUNAS"**; log: `event='ready'`, `event='tolldrop'`. |
| `/testuib`, `/testuif` | View id lain / fullscreen | Sama seperti `/testui`. |
| `/testuix` | Tutup view | Panel hilang; log: `closed view 42`. |

Di produksi (gamemode `Reactive`):

| Command | Fungsi |
|---|---|
| `/testui` | Panel ping kecil (view 43) — cek jalur dua arah. |
| `/testui toll` | Paksa buka panel toll asli (lewati cek Floo/saldo/driver). |

Panel toll produksi **otomatis terbuka** saat masuk area gerbang tol
(mobil, bukan Floo, saldo e-toll > 0, **kendaraan mendekat ke palang**).
Area berupa sphere radius 10, jadi tanpa cek arah panel ikut muncul saat mobil
lewat dari arah keluar/menjauh — lalu tombol bayar gagal dengan pesan
"Kamu tidak dekat gerbang toll". `TollWeb_IsApproaching()` memakai dot product
velocity kendaraan terhadap vektor ke `TollGatePoint`; diam (antre) diizinkan.
Alasan skip ter-log via `TollWeb_Skip`: `belum login`, `bukan driver`,
`arah menjauh`, `floo auto-toll`, `saldo etoll 0`.

**Klakson dan `/paytoll` tetap berfungsi** untuk client non-AlynWeb —
jalur lama tidak dihapus.

---

## 7. Checklist deploy produksi

1. `pawnraknet.dll` benar (458.752 / `0512D246…`), **pertama** di plugins.
2. `pawnraknet.cfg`: `InterceptIncomingRPC = true`.
3. `pawno\include\alynweb.inc` versi terbaru (punya auto-show + direct call
   + `AlynWeb_AppendShim`).
4. Compile `Reactive.pwn` (3 warning lama = normal):
   ```powershell
   & "D:\test\pawno\pawncc.exe" "D:\test\gamemodes\Reactive.pwn" `
     "-oD:\test\gamemodes\Reactive.amx" "-iD:\test\pawno\include" `
     "-iD:\test\gamemodes" "-d3" "-w203"
   ```
5. Pastikan **tidak ada** proses `samp-server` lain, baru start.
6. Tes: masuk gerbang tol naik mobil → panel muncul → tarik/ketuk → LUNAS.
   Uji juga klakson di gerbang (client biasa) dan `/paytoll`.

---

## 8. File penting

| File | Isi |
|---|---|
| `pawno\include\alynweb.inc` | API + shim + handler RPC 209 (single source of truth) |
| `gamemodes\library\Vehicle\TOLLWEB.pwn` | Panel toll (HTML 8183 byte, drag + tap fallback) |
| `gamemodes\library\Vehicle\PAYTOLL.pwn` | Gerbang, klakson, `/paytoll` (jalur lama) |
| `gamemodes\Reactive.pwn` | Routing `OnWebEvent`/`OnWebClosed` view 42/43 |
| `alynweb_testserver\filterscripts\tolltest.pwn` | Halaman uji (generate dari TOLLWEB.pwn) |
| `alyn_samp_v17_1\docs\ALYNWEB.md` | Dokumen protokol/client |

> Catatan: `gamemodes\Reactive_alynweb_test.pwn` adalah copy uji lama yang
> tidak mengimplementasikan `OnWebEvent`/`OnWebClosed` — dengan inc sekarang
> file itu **tidak akan compile**. Hapus atau tambahkan stub kalau mau dipakai.
