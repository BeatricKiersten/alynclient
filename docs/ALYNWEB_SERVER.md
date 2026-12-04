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
- **Multi-view** (beberapa WebView bersamaan, static + shared) sudah di client;
  lihat §4 untuk contoh dan checklist uji device-nya.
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
| `Web_Create(playerid, viewid, html[], x, y, w, h, interactive, staticview=false)` | Bikin view **dan otomatis menampilkannya** (bug client CREATE-tidak-show sudah ditangani di sini). Koordinat 0.0–1.0 dari layar. `staticview=true` = WebView dedicated di-pin ke viewid (state JS bertahan, update via `Web_Send`), dirender **di belakang tombol game**; default = shared dari pool warm-up (di layer atas). |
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

## 4. Multi-view: dua view bersamaan (static + shared)

Client mendukung **banyak view hidup bersamaan**, masing-masing dikontrol
per `viewid`. Pilih jenisnya lewat argumen terakhir `Web_Create`:

| Jenis | `staticview` | WebView | Cocok untuk |
|---|---|---|---|
| **Shared** (default) | `false` | Dipinjam dari pool yang sudah di-warm-up saat loading screen. `Web_Destroy` → DOM dikosongkan, WebView balik ke pool (paused). | Menu, dialog, panel interaktif yang sering buka-tutup. |
| **Static/dedicated** | `true` | Di-pin ke viewid itu, dibuat **lazy** saat server minta, tidak pernah masuk pool. DOM + state JS **bertahan** saat `Web_Show(false)`; baru benar-benar mati oleh `Web_Destroy`/`Web_DestroyAll`. | HUD/peta/status non-interaktif yang di-refresh berkala. |

Bedanya juga di **posisi layer**:

```
game 3D  <  WebView static  <  tombol game (punch, dll)  <  overlay lain  <  WebView shared
```

Artinya static view tampil **di belakang tombol punch/gerak**: tombol tetap
terlihat dan tetap bisa ditekan, sementara panel HTML tetap muncul di area yang
tidak tertutup tombol. Sentuhan di area panel (yang tidak ada tombolnya) juga
tembus ke game karena static view selalu display-only — flag `interactive`
diabaikan untuk view static. View **shared** tetap di layer paling atas supaya
menu/dialog bisa interaktif.

Contoh lengkap: HUD peta **static** + menu **shared**, update peta tiap 60
detik tanpa reload:

```pawn
#define VIEW_MAP  (10)   // static/dedicated
#define VIEW_MENU (20)   // shared/pool

new bool:g_MapUp[MAX_PLAYERS];

ShowMapForPlayer(playerid)
{
    new html[ALYNWEB_MAX_PAYLOAD];
    strcat(html, "<div id='pos'>-</div><div id='cnt'>0</div>");
    AlynWeb_AppendShim(html);   // WAJIB: shim window.alynweb

    // interactive=false: sentuhan tembus ke game.
    // staticview=true  : WebView dedicated, state JS bertahan.
    Web_Create(playerid, VIEW_MAP, html, 0.02, 0.05, 0.30, 0.40,
        false, true);
    g_MapUp[playerid] = true;
    return 1;
}

UpdateMap(playerid)  // dipanggil timer tiap 60 detik
{
    if (!g_MapUp[playerid]) return 1;
    // TIDAK perlu Web_Create ulang: DOM tetap, tidak reload, tidak flash.
    Web_Send(playerid, VIEW_MAP, "mapupdate",
        "{\"pos\":\"LS Airport\",\"players\":12}");
    return 1;
}

public OnWebEvent(playerid, viewid, const event[], const payload[])
{
    // viewid membedakan asal event walau dua view hidup bersamaan
    if (viewid == VIEW_MENU && !strcmp(event, "ready"))
        Web_Send(playerid, VIEW_MENU, "saldo", "12500");
    return 1;
}

// Sembunyikan tanpa kehilangan state (peta tetap di memori, paused):
Web_Show(playerid, VIEW_MAP, false);
// Tampilkan lagi: instan, HTML tidak dikirim ulang.
Web_Show(playerid, VIEW_MAP, true);
// Baru di sini WebView static benar-benar dibebaskan:
Web_Destroy(playerid, VIEW_MAP);
```

Di JS halaman peta, terima update-nya:

```js
alynweb.on('mapupdate', function (p) {
    var d = JSON.parse(p);
    document.getElementById('pos').textContent = d.pos;
    document.getElementById('cnt').textContent = d.players;
});
```

Aturan main multi-view:

- **Update berkala → `Web_Send`/`Web_Execute`, bukan `Web_Create` ulang.**
  `Web_Create` ulang me-reload halaman (bayar parse+layout lagi); `Web_Send`
  cuma `evaluateJavascript` — paling murah dan tidak ada flash placeholder.
- `Web_Send`/`Web_Execute` ke view yang **sedang disembunyikan tetap jalan**
  (view hidden di-pause dari rendering, JS update tetap dieksekusi); saat
  `Web_Show(true)` lagi, isinya sudah terbaru.
- Z-order: view yang paling baru di-`Web_Show` muncul **di atas**.
- **Backward/forward compat**: byte `state` dikirim **opsional di akhir**
  opcode CREATE. Server baru + client lama: byte diabaikan (jalan sebagai
  shared). Server lama + client baru: byte tidak ada → default shared.
- Tiap static view = 1 renderer Chromium (±belasan MB). Dibuat lazy tanpa
  batas keras, tapi di device kelas bawah (contoh: Helio P35) jaga total
  view aktif secukupnya — jumlahnya terlihat di logcat client.

### 4.1 Checklist test device (multi-view)

Jalankan di client Android sambil melihat `adb logcat` (filter: `WebUI`,
`WebRPC`):

| # | Yang diuji | Hasil benar | Log yang harus muncul |
|---|---|---|---|
| 1 | `Web_Create` 2 view berbeda id (1 static + 1 shared) bersamaan | Kedua panel tampil bersamaan | `WebRPC: CREATE view N (… state 1)` dan `state 0`; `WebUI: create: static view N (active: N)` |
| 2 | Static view `interactive=false`, posisi di belakang tombol punch | Panel terlihat, **tombol punch/gerak tergambar di atasnya dan tetap bisa ditekan**; sentuhan di luar tombol tembus ke game | — |
| 3 | `Web_Send` update ke static view tiap 60 dtk | Isi berubah **tanpa reload/flash placeholder** | (tidak ada `loadHtml` baru untuk view itu) |
| 4 | `Web_Show(false)` lalu `Web_Show(true)` static view | Muncul lagi **instan**, isinya tetap terbaru | Tidak ada `CREATE` ulang di log |
| 5 | `Web_Destroy` shared view lalu `Web_Create` id baru | Panel kedua terbuka **nyaris instan** (dari pool warm) | `WebUI: create: shared view N from warm pool`; `first draw view N < 300 ms after load` |
| 6 | FPS game dengan 1 static + 1 shared tampil | Tidak ada drop tajam vs tanpa panel (view hidden di-pause) | — |
| 7 | Buka-tutup panel berulang (~10x) | Tidak ada peningkatan memori menetap (pool direuse, static di-destroy beneran) | `active:` di log tidak menumpuk |

Kalau #5 masih lambat (~1 dtk) → pool warm-up tidak jalan; cek log
`WebUI: warmUp: 2 pooled WebViews ready` muncul saat loading screen.

---

## 5. Tiga jebakan client & penanganannya

| # | Jebakan | Penanganan |
|---|---|---|
| 1 | `Web_Create` (opcode CREATE) **tidak menampilkan** view — `WebUI.create()` client memanggil `setVisible(false)`. Dulu harus `Web_Show` manual setiap kali. | **Sudah otomatis di inc**: `Web_Create` selalu mengirim VISIBLE setelah CREATE. |
| 2 | Client **tidak menyuntik shim** `window.alynweb` ke halaman server → JS mati. (Halaman bawaan client tidak masalah karena mendefinisikan sendiri.) | Halaman harus definisikan sendiri — pakai `AlynWeb_AppendShim()`. |
| 3 | **`CallLocalFunction` di dalam `ICustomRPC:209` crash server.** Pawn.RakNet memanggil handler lewat `amx_Exec()` di luar callback SA-MP, jadi pointer "current script" SA-MP salah → string argumen dibaca dari AMX lain → exception di `samp-server.exe` (alamat 0x0047467C, terlihat `"ddss"` + `"OnWebEvent"` di stack). | **Sudah fix di inc**: handler memanggil `OnWebEvent`/`OnWebClosed` **langsung** (direct call, satu AMX). Jangan kembalikan `CallLocalFunction` di jalur RPC. |

---

## 6. Troubleshooting (gejala → penyebab → solusi)

| Gejala | Penyebab | Solusi |
|---|---|---|
| Command `/test*` tidak ada / "Unknown command" | Plugin gagal load: `Loading plugin: pawnraknet.dll ... Failed.` | Cek DLL = 458.752 byte SHA `0512D246…`; tunggu AV selesai scan; start ulang. |
| Panel tidak muncul sama sekali | (dulu) CREATE tanpa VISIBLE | Sekarang otomatis di `Web_Create`. Kalau pakai inc lama → tambah `Web_Show`. |
| Panel muncul tapi tidak bisa diinteraksi / JS mati | Halaman tanpa shim `window.alynweb` | `AlynWeb_AppendShim(html)` sebelum script halamanmu. |
| Counter/tap tidak pernah bertambah | JS halaman error parse (mis. string shim rusak saat generate) | Uji JS-nya: extract `<script>…</script>` lalu `node --check file.js`. |
| **Server crash** beberapa detik setelah panel dibuka | `CallLocalFunction` di `ICustomRPC:209` (lihat §5 poin 3) | Sudah fix di inc (direct call). Cek `crashinfo.txt`: kalau stack berisi `"ddss"`/`"OnWebEvent"` berarti inc lama terpasang. |
| Event kadang masuk, kadang tidak | Dua `samp-server` jalan bersamaan (UDP bisa double-bind) | Matikan semua, jalankan SATU. `netstat -ano | findstr :PORT`. |
| Event `ready` tidak pernah masuk padahal halaman tampil | JS mati (shim) ATAU `InterceptIncomingRPC` mati | Shim + `pawnraknet.cfg`. |
| Panel toll test berbeda dengan produksi | HTML toll di-generate ulang ke `tolltest.pwn` | Regenerate dari `TOLLWEB.pwn` agar byte identik; **cek `emit(''+n` tidak berubah jadi `emit('+n`** (bug mangling string PowerShell — sudah pernah kejadian). |
| Panel static menutupi tombol punch | Client lama: semua WebView di layer paling atas | Pakai client terbaru (dual-host): static view otomatis di belakang tombol; shared tetap di atas. |

---

## 7. Uji di testserver (`D:\test\alynweb_testserver`, port 7155)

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

## 7.1 EKSPERIMEN: offscreen HTML → texture ("Ultralight style")

Tujuan: HTML tetap ditulis di server, tetapi **digambar di dalam frame game
dan di BELAKANG widget sentuh native** (tombol pukul/sprint). Ini tidak bisa
dilakukan WebView on-screen: `SurfaceView` game selalu berada di bawah
hierarki View Android, jadi WebView (termasuk static/backHost) selalu di
atas tombol native.

### Arsitektur (khusus client `alyn_samp_v17_1`)

```
Web_Create/Web_Send (view id 60000..60999)
        │
        ▼
OffscreenHud.java   WebView 1x1 di luar layar (software layer)
        │           render HTML -> Bitmap (on demand, bukan tiap frame)
        │  JNI: nativePush(id, w, h, ByteBuffer RGBA, bounds)
        ▼
HudTexture.cpp      RwImage -> RwRaster (upload di render thread)
        │
        ▼
Render2dStuff hook  draw SEBELUM pass 2D game
        │
        ▼
HTML tampil di belakang radar/textdraw/tombol pukul & sprint
```

### Aturan penting

- **View id 60000–60999 dicadangkan** untuk jalur offscreen. Jangan pakai
  untuk menu/dialog interaktif (tidak ada sentuhan & tidak ada event balik
  ke server; halaman hanya digambar).
- Semua id lain **tidak berubah** — tetap WebView on-screen (`WebUI`).
  Panel toll/menu/dialog tidak tersentuh eksperimen ini.
- Capture hanya saat halaman selesai load dan saat server mengirim
  `Web_Send`/`Web_Execute` (plus beberapa capture susulan ~0.1–0.6 s).
  Tidak ada render per frame; HUD statis-berubah aman. Animasi/video/CSS
  transition berat **tidak** cocok.
- Alpha bitmap WebView sudah premultiplied; `HudTexture` memakai blend
  `ONE / INVSRCALPHA`. Kalau tepi kartu terlihat terlalu gelap/terang,
  itu titik pertama yang perlu dicek.
- Bitmap dibatasi ~2 MP per view (RGBA). Satu HUD biasanya < 2 MB.

### Ukuran & posisi (WAJIB untuk HUD)

Fakta terukur di device uji (720×1600 @density 300, game **landscape**):

- Content view game ≈ **1555×720 px**, dpr **1.875** → CSS viewport layar
  hanya ≈ **829×384**. Halaman di dalam WebView offscreen di-layout dengan
  `innerWidth/innerHeight` = **bounds × ukuran view ÷ dpr** (contoh bounds
  0.58×0.30 → `481×115` CSS).
- Jadi elemen CSS setinggi ~100 px tampil ≈ **26% tinggi layar** — dock yang
  wajar di portrait akan terlihat "besar sekali" di landscape.
- Navigation bar **overlay** di `y 692..720` (≈ 0.961..1.0). Bounds yang
  mentok `y + h = 1.0` pasti **kepotong**. Sisakan ≤ 0.95.

Pola yang dipakai `hbetest.pwn` (dan harus dipakai HUD berikutnya):

1. CSS: `#d{transform-origin:100% 100%}` + body flex kanan-bawah.
   **Jangan pakai `padding-bottom` dalam persen** — padding persen selalu
   relatif ke **lebar**, bukan tinggi (`padding:0 2% 3% 0` pada box 481×115
   menghasilkan padding-bottom 14.4 px, bukan 3.5 px). Jangkar scale ikut
   naik dan **bagian atas dock terpotong**. Pakai px: `padding:0 2% 6px 0`.
2. JS `fit()`: `d.style.transform='none'` → ukur `max(offsetWidth,scrollWidth)`
   dan `max(offsetHeight,scrollHeight)` →
   `s = min(1, clientWidth*0.96/w, (clientHeight-8)/h)` →
   `transform:scale(s)`. Panggil saat load, `resize`, dan setelah
   `alynweb.emit('ready')`. Abaikan bila body belum ter-layout
   (`clientWidth<8 || clientHeight<16`) — kalau tidak, `s` jadi 0 dan dock
   hilang. Hasilnya dock selalu utuh di dalam box (uniform shrink, bukan
   reflow), di portrait maupun landscape.
3. **Blok teks harus bisa menyusut**: `#l{flex:1 1 0;min-width:0}` + `#rt{flex:0 0 auto}`
   + ellipsis, ring 26 px, gap 5 px. Tanpa ini, pada box sempit (`w=40%`)
   isi `#r` (teks + 4 ring + 2 bar) meluber ke kanan dan **1–2 ring/bar
   terpotong** — gejala "muncul cuma setengah". Scaling saja TIDAK bisa
   memperbaiki overflow ke kanan karena jangkarnya di tepi kanan box.
   Ukur `scrollWidth` tetap dipakai sebagai jaga-jaga.
3. Box menentukan **ukuran maksimum di layar**: tinggi box ≈ `s × tinggi
   natural dock` (dock ≈ 80 CSS px). Karena tinggi yang membatasi, tinggi
   dock di layar ≈ `box_height - 8px` (CSS), berapa pun tinggi naturalnya.
   Default HBE: `x 0.40 y 0.75 w 0.58 h 0.20` (bottom 0.95) → dock ≈
   **709×129 px** pada content view 1555×720. Contoh lebih kecil: `h 0.14`
   → **508×86 px**.
4. Tuning live tanpa rebuild: `/hbe bounds <x> <y> <w> <h>` (persen layar,
   boleh desimal) → `Web_SetBounds`; halaman auto-refit karena `resize`.
   Contoh: default `/hbe bounds 40 75 58 20`, lebih kecil
   `/hbe bounds 45 81 50 14`, paling kecil `/hbe bounds 50 85 44 11`.

5. **Viewport WAJIB di-pin ulang setiap bitmap berubah** (fix client
   `OffscreenHud`). Halaman di-layout dalam CSS px, bitmap capture dalam px
   fisik: `width(CSS) × dpr == bitmapW`. Kalau meta viewport hanya dipasang
   sekali saat `loadHtml` (ukuran bounds pertama), `Web_SetBounds` berikutnya
   hanya mengecilkan bitmap — halaman tetap selebar bounds lama dan **tepi
   kanan kepotong** (persis: ring stress/stamina & bar armor hilang).
   `OffscreenHud` sekarang (a) menulis ulang meta setiap ukuran bitmap
   berubah, (b) mengkalibrasi `dpr` dari `window.devicePixelRatio` halaman
   (bukan `DisplayMetrics.density`), dan (c) menambah capture susulan
   `bounds-settle` karena relayout Chromium asinkron. Verifikasi dari logcat:
   `calibrate ... rendered=... bitmapW=... ok` (bukan `MISMATCH`).

### Cara uji (testserver)

| Command | Fungsi |
|---|---|
| `/hbe` | HUD otomatis tampil saat spawn, default **mode TEXTURE** (view 60000). |
| `/hbe hp 40` | Update stat → capture baru → texture ter-update. |
| `/hbe mode` | A/B test tanpa rebuild APK: ganti **TEXTURE (60000)** ↔ **WEBVIEW (44)**. |
| `/hbe bounds 40 75 58 20` | Tuning posisi/ukuran box live (persen layar); halaman auto-fit. |
| `/hudtex` | Kill switch client: toggle gambar offscreen HUD (ON/OFF). |

Kalau `mode TEXTURE` tidak tampil: cek logcat tag `OffscreenHud`
(`loadHtml`, `capture ... push=...us`) dan `HudTexture`. Kalau log capture
ada tetapi layar kosong, berarti masalah upload/draw raster, bukan WebView.
Kalau log capture berisi `(EMPTY! software draw may have failed)`, berarti
WebView software-render tidak menghasilkan piksel di device itu — jalur
alternatif yang didukung Google adalah `VirtualDisplay` + `Presentation`
(+ `ImageReader`/`SurfaceTexture`); itu langkah berikutnya kalau diperlukan.

### Kill switch / rollback

1. `/hbe mode` → kembali ke WebView on-screen (view 44) tanpa rebuild.
2. Server: berhenti memakai id 60000+ (semua fitur kembali ke jalur lama).
3. Client: `/hudtex` mematikan drawing; set `OffscreenHud.ENABLED = false`
   atau `HUDTEXTURE_EXPERIMENT 0` lalu rebuild untuk mematikan total.
4. Rollback penuh: backup `D:\test_backups\pre-ultralight_20261204_192828`.

### File eksperimen (client)

| File | Isi |
|---|---|
| `app/src/main/java/.../ui/widgets/OffscreenHud.java` | WebView offscreen + capture + JNI push |
| `app/src/main/cpp/.../UI/HudTexture.cpp/.h` | RwRaster upload + draw + kill switch |
| `app/src/main/cpp/.../Game/Hooks.cpp` | `HudTexture::render()` sebelum pass 2D |
| `app/src/main/java/.../ui/UI.java` | Routing id 60000+ (jalur lama tetap) |
| `app/src/main/cpp/.../ClientCmds.cpp` | Command `/hudtex` |

---

## 8. Checklist deploy produksi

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

## 9. File penting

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
