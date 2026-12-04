# AlynWeb — Dokumentasi RPC Sisi Server (SA-MP 0.3.7)

Dokumen ini menjelaskan **protokol RPC dan API Pawn dari sisi server** untuk
AlynWeb: bagaimana server SA-MP 0.3.7 mengirim perintah ke WebView di klien
Android Alyn, dan bagaimana event dari halaman HTML/JS kembali ke server.

> Untuk gambaran arsitektur klien (C++/Java), lihat [`ALYNWEB.md`](ALYNWEB.md).
> Untuk panduan pemasangan dan penggunaan cepat, lihat
> [`server/README.md`](../server/README.md).

---

## 1. Ringkasan

AlynWeb memakai **koneksi RakNet SA-MP yang sudah ada** — tidak ada port
tambahan, tidak ada server HTTP.

```
  Script Pawn ── Web_Create / Web_Send / ... ──► RPC 208 ──► Alyn client (WebView)
       ▲                                                          │
       └──────── OnWebEvent / OnWebClosed ◄── RPC 209 ◄── window.alynweb.emit()
```

| Arah | RPC ID | Pengirim | Penerima | Isi |
|---|---|---|---|---|
| S2C | **208** | server (Pawn) | klien Android | perintah buat/destroy/tampilkan/webview, kirim event ke JS |
| C2S | **209** | klien Android | server (Pawn) | event JS → `OnWebEvent`, tombol close → `OnWebClosed` |

ID 208/209 berada di atas rentang RPC bawaan SA-MP 0.3.7 dan di bawah batas
256 handler Pawn.RakNet. Klien mendaftarkan ID yang sama, jadi kedua sisi
harus menggunakan angka yang persis identik.

**Prasyarat:** SA-MP 0.3.7 + plugin
[Pawn.RakNet](https://github.com/katursis/Pawn.RakNet) **1.6.x (branch
`0.3.7`)**. Branch `omp` tidak didukung.

---

## 2. Konstanta dan enumerasi

Semua konstanta didefinisikan di [`server/alynweb.inc`](../server/alynweb.inc):

```pawn
#define ALYNWEB_RPC_S2C        (208)
#define ALYNWEB_RPC_C2S        (209)
#define ALYNWEB_MAX_PAYLOAD    (8193)
```

### 2.1 Opcode server → klien (RPC 208)

| Nilai | Nama | Kegunaan |
|---|---|---|
| 1 | `ALYNWEB_OP_CREATE` | Buat / ganti WebView untuk sebuah `viewid` |
| 2 | `ALYNWEB_OP_DESTROY` | Hancurkan satu view |
| 3 | `ALYNWEB_OP_VISIBLE` | Tampilkan / sembunyikan view (tanpa reload) |
| 4 | `ALYNWEB_OP_EXECUTE` | Jalankan JavaScript arbitrer di halaman |
| 5 | `ALYNWEB_OP_EVENT` | Kirim event ke `alynweb.on(...)` di JS |
| 6 | `ALYNWEB_OP_PAUSE` | Jeda / lanjutkan rendering & timer semua WebView player |
| 7 | `ALYNWEB_OP_DESTROY_ALL` | Hancurkan semua view player |
| 8 | `ALYNWEB_OP_BOUNDS` | Geser / ubah ukuran view secara live (tanpa reload) |
| 9 | `ALYNWEB_OP_INTERACTIVE` | Ubah mode sentuh saat runtime (click-through) |

### 2.2 Opcode klien → server (RPC 209)

| Nilai | Nama | Kegunaan |
|---|---|---|
| 1 | `ALYNWEB_C2S_EVENT` | `alynweb.emit(event, payload)` dari JS |
| 2 | `ALYNWEB_C2S_CLOSED` | `alynweb.close()` dari JS |

---

## 3. Alur pesan

### 3.1 Server → halaman (S2C / RPC 208)

1. Fungsi `Web_*` di Pawn membuat `BitStream` baru.
2. Field ditulis dalam **urutan tetap** (lihat bagian 4), diawali opcode.
3. `PR_SendRPC(bs, playerid, 208)` mengirim paket dengan mode
   `RELIABLE_ORDERED`.
4. `BS_Delete(bs)` dipanggil segera setelahnya — **jangan dihapus**.
5. Di klien, `handleWebS2C` mem-parse opcode, lalu meneruskannya lewat JNI ke
   `UI.web*` → `WebUI` di thread UI Android.
6. `Web_Send` berakhir sebagai
   `evaluateJavascript("window.__alynwebDispatch(...)")`, yang memanggil
   callback yang didaftarkan dengan `alynweb.on(event, ...)`.

### 3.2 Halaman → server (C2S / RPC 209)

1. JS memanggil `alynweb.emit("event", payload)`. Object JSON di-stringify
   terlebih dahulu oleh shim.
2. `AlynBridge.emit` → `UI.sendWebEvent` (JNI) →
   `WebRPC::SendEventToServer`.
3. Klien menulis opcode 1 + `viewid` + string ke `BitStream`, lalu mengirim
   RPC 209 (hanya jika `GAMESTATE_CONNECTED`).
4. Pawn.RakNet memicu handler `ICustomRPC:209` di `alynweb.inc`.
5. Handler mem-parse BitStream dan memanggil `OnWebEvent` /
   `OnWebClosed` milik script Anda.

Untuk `alynweb.close()`, klien **sudah menyembunyikan / menghancurkan** view
di sisi Android; server tetap perlu membebaskan state-nya sendiri lewat
`Web_Destroy` di dalam `OnWebClosed`.

---

## 4. Format wire (byte-level)

### 4.1 Aturan string

| Penulisan | Prefix | Dipakai di |
|---|---|---|
| `BS_WriteString8` | 1 byte panjang (uint8) + byte UTF-8 mentah | C2S: nama event |
| `BS_WriteString32` | 4 byte panjang (uint32) + byte UTF-8 mentah | S2C: html, js, event, payload; C2S: payload |

Ini kompatibel dengan `BS_WriteString8/32` milik Pawn.RakNet. **Handler RPC
menerima BitStream tanpa byte RPC ID** — parsing dimulai langsung dari opcode.

### 4.2 RPC 208 — layout per opcode

Semua field ditulis berurutan sebagai: `[opcode u8] [viewid u16] ...`.

| Opcode | Layout setelah opcode |
|---|---|
| `1 CREATE` | `uint16 view`, `uint8 interactive`, `float x`, `float y`, `float w`, `float h`, `string32 html`, `uint8 state` (opsional, default `0`) |
| `2 DESTROY` | `uint16 view` |
| `3 VISIBLE` | `uint16 view`, `uint8 visible` |
| `4 EXECUTE` | `uint16 view`, `string32 js` |
| `5 EVENT` | `uint16 view`, `string32 event`, `string32 payload` |
| `6 PAUSE` | `uint8 paused` (**tanpa viewid** — berlaku untuk semua view player) |
| `7 DESTROY_ALL` | — (hanya opcode) |
| `8 BOUNDS` | `uint16 view`, `float x`, `float y`, `float w`, `float h` |
| `9 INTERACTIVE` | `uint16 view`, `uint8 interactive` |

Contoh `CREATE` dengan `view=1, interactive=1, x=0.15, y=0.2, w=0.7, h=0.6,
html="<h1>Halo</h1>"`:

| Offset | Tipe | Nilai |
|---|---|---|
| 0 | uint8 | `1` (CREATE) |
| 1 | uint16 | `1` (viewid) |
| 3 | uint8 | `1` (interactive) |
| 4 | float | `0.15` |
| 8 | float | `0.2` |
| 12 | float | `0.7` |
| 16 | float | `0.6` |
| 20 | uint32 | `14` (panjang html) |
| 24 | bytes | `<h1>Halo</h1>` |
| 38 | uint8 | `0` (state: `0`=shared, `1`=static — opsional, default `0`) |

Nilai `uint8` untuk boolean selalu `1` (true) atau `0` (false). Koordinat
`x, y, w, h` **ternormalisasi (0.0–1.0)** terhadap ukuran layar/container;
klien yang mengalikannya dengan ukuran view Android.

### 4.3 RPC 209 — layout per opcode

| Opcode | Layout |
|---|---|
| `1 EVENT` | `uint16 view`, `string8 event`, `string32 payload` |
| `2 CLOSED` | `uint16 view` |

Contoh persis seperti yang dibangun klien (dan dipakai `rpctest.pwn`):

```pawn
BS_WriteUint8(bs, ALYNWEB_C2S_EVENT);   // 1
BS_WriteUint16(bs, 77);                 // viewid
BS_WriteString8(bs, "ping");            // u8 4 + "ping"
BS_WriteString32(bs, "{\"t\":12345}");  // u32 11 + bytes
```

---

## 5. API Pawn (sisi server)

Semua fungsi adalah `stock`, mengembalikan hasil `PR_SendRPC` (nonzero =
berhasil dikirim), dan otomatis memanggil `BS_Delete`.

| Fungsi | Keterangan |
|---|---|
| `Web_Create(playerid, viewid, const html[], Float:x=0.0, Float:y=0.0, Float:w=1.0, Float:h=1.0, bool:interactive=true, bool:staticview=false)` | Membuat atau memperbarui view. `html` boleh dokumen lengkap atau fragmen. `staticview=true` = WebView **dedicated** yang di-pin ke viewid itu (state DOM/JS bertahan, cocok untuk HUD/map yang di-update via `Web_Send`); default = **shared**, meminjam WebView dari pool yang sudah di-warm-up (state dibuang saat `Web_Destroy`). |
| `Web_Destroy(playerid, viewid)` | Menghancurkan view dan membebaskan konten WebView-nya. |
| `Web_DestroyAll(playerid)` | Menghancurkan seluruh view milik player. |
| `Web_Show(playerid, viewid, bool:show=true)` | Tampilkan/sembunyikan tanpa me-reload HTML. |
| `Web_SetBounds(playerid, viewid, Float:x, Float:y, Float:w, Float:h)` | Geser/ubah ukuran live; state JS (variabel, scroll, input) tetap terjaga. |
| `Web_SetInteractive(playerid, viewid, bool:interactive=true)` | `false` = overlay display-only: tetap terlihat, tapi semua sentuhan menembus ke game. |
| `Web_Execute(playerid, viewid, const js[])` | Menjalankan JavaScript arbitrer di halaman. |
| `Web_Send(playerid, viewid, const event[], const payload[])` | Mengirim event ke `alynweb.on(event, cb)` di JS. |
| `Web_Pause(playerid, bool:paused=true)` | Menjeda/memulai timer & rendering WebView player. |

`viewid` dipilih server, rentang **1–65535** (`uint16`). Klien mendukung
**banyak view hidup bersamaan** — tiap view punya WebView sendiri dan di-address
per `viewid`. Ada dua jenis view (flag `state` di opcode CREATE):

- **Shared** (`state=0`, default): WebView diambil dari pool kecil yang sudah
  di-warm-up saat loading screen, jadi membuka panel cepat. Saat
  `Web_Destroy(viewid)` WebView dikosongkan dan dikembalikan ke pool (state JS
  dibuang). Cocok untuk menu/dialog interaktif.
- **Static/dedicated** (`state=1`, via `Web_Create(..., staticview=true)`):
  WebView khusus yang di-pin ke viewid itu, dibuat hanya saat diminta server,
  tidak pernah masuk pool. DOM + state JS-nya **bertahan** saat
  `Web_Show(false)` — sempurna untuk HUD non-interaktif (peta, statistik) yang
  cukup di-refresh tiap ~1 menit dengan `Web_Send`/`Web_Execute` tanpa reload.
  Dihancurkan hanya oleh `Web_Destroy(viewid)` / `Web_DestroyAll()`.

Catatan performa: tiap WebView = satu renderer Chromium. View yang tersembunyi
otomatis di-pause (tidak menggambar). Karena static view dibuat lazy tanpa
batas keras, jumlah view aktif dicatat di logcat (`WebUI: create: static view
N (active: N)`) supaya bisa dipantau — jangan buat puluhan view static
bersamaan di perangkat kelas bawah.

### 5.1 Contoh penggunaan

```pawn
#define VIEW_MENU (1)

public OnPlayerSpawn(playerid)
{
    Web_Create(playerid, VIEW_MENU, g_MenuHtml, 0.15, 0.20, 0.70, 0.60, true);
    Web_Send(playerid, VIEW_MENU, "saldo", "12500");
    return 1;
}

// Geser panel tanpa kehilangan state:
Web_SetBounds(playerid, VIEW_MENU, 0.55, 0.40, 0.40, 0.55);

// Jadikan display-only (HUD pasif), lalu aktifkan lagi:
Web_SetInteractive(playerid, VIEW_MENU, false);
Web_SetInteractive(playerid, VIEW_MENU, true);

// Panggil JS langsung:
Web_Execute(playerid, VIEW_MENU, "document.title='Menu'");
```

---

## 6. Callback / forward

Dua `forward` dideklarasikan di include. **Jika tidak diimplementasikan, event
dibuang** (include mengecek `funcidx` sebelum `CallLocalFunction`).

```pawn
forward OnWebEvent(playerid, viewid, const event[], const payload[]);
forward OnWebClosed(playerid, viewid);
```

Implementasi minimal:

```pawn
public OnWebEvent(playerid, viewid, const event[], const payload[])
{
    if (!strcmp(event, "ping"))
    {
        Web_Send(playerid, viewid, "pong", "hello");
    }
    return 1;
}

public OnWebClosed(playerid, viewid)
{
    // klien sudah menutup tampilannya; bebaskan sisi server juga
    Web_Destroy(playerid, viewid);
    return 1;
}
```

`payload` bebas bentuknya, tetapi **JSON direkomendasikan** untuk data
terstruktur. Contoh penanganan JSON dengan `sscanf` / parsing manual terserah
gamemode Anda.

---

## 7. Handler RPC 209 (detail internal)

Pada Pawn.RakNet 1.6.0 / branch `0.3.7`, ID RPC adalah **nama handler**, jadi
deklarasinya harus persis:

```pawn
ICustomRPC:209(playerid, BitStream:bs)
```

> Di branch `omp` (open.mp, di luar cakupan ini) bentuknya adalah
> `ICustomRPC:AlynWeb_Incoming(playerid, BitStream:bs)<209>`.

### 7.1 Langkah parsing

```
1. BS_ReadUint8(bs, opcode)
2. BS_ReadUint16(bs, viewid)
3. if opcode == 1 (EVENT):
     a. BS_ReadUint8(bs, length)      -> panjang nama event, dibatasi 63
        BS_ReadString(bs, event, length); event[length] = '\0'
     b. BS_ReadUint32(bs, length)     -> panjang payload, dibatasi 8192
        BS_ReadString(bs, payload, length); payload[length] = '\0'
     c. CallLocalFunction("OnWebEvent", "ddss", playerid, viewid, event, payload)
   else if opcode == 2 (CLOSED):
     CallLocalFunction("OnWebClosed", "dd", playerid, viewid)
4. return 1
```

Format string `"ddss"` berarti: `d` = `playerid`, `d` = `viewid`,
`s` = `event`, `s` = `payload`.

### 7.2 Kenapa buffer memakai `static`

```pawn
static event[64];
static payload[ALYNWEB_MAX_PAYLOAD];   // 8193 cell ≈ 32 KB
```

`payload[8193]` jika diletakkan di stack akan **melebihi stack AMX default
16 KB**. Buffer dideklarasikan `static` (data statis, bukan stack). Karena
SA-MP single-threaded, pemakaian ulang buffer antar-event aman.

### 7.3 Batasan penting

| Field | Batas klien | Batas server (include) |
|---|---|---|
| Nama event | 255 byte | **63 byte** (`event[64]`) — lebih panjang dipotong |
| Payload | hard cap 1 MB; batas praktis per field 8193 byte | **8192 byte** (`ALYNWEB_MAX_PAYLOAD - 1`) — lebih panjang dipotong |

Jadi meskipun klien mengizinkan nama event sampai 255 byte, **server hanya
menerima 63 byte pertama**. Gunakan nama event pendek (`ping`, `count`,
`buy_item`) dan letakkan data di `payload`.

---

## 8. Kontrak JavaScript di halaman

Klien menyuntikkan shim ini ke setiap halaman sebelum script halaman berjalan:

```js
alynweb.on(event, callback)  // menerima event dari Web_Send
alynweb.emit(event, payload) // mengirim event ke OnWebEvent
alynweb.close()              // sembunyikan view + memicu OnWebClosed
```

`payload` boleh string atau object yang bisa di-JSON-kan (object otomatis
di-stringify). Halaman minimal:

```html
<div id="out">waiting…</div>
<button onclick="alynweb.emit('ping','1')">Ping</button>
<script>
  alynweb.on('pong', function (p) {
    document.getElementById('out').textContent = 'pong: ' + p;
  });
</script>
```

Pasangan server-nya:

```pawn
public OnWebEvent(playerid, viewid, const event[], const payload[])
{
    if (!strcmp(event, "ping"))
        Web_Send(playerid, viewid, "pong", "1");
    return 1;
}
```

---

## 9. Praktik baik & jebakan

1. **Urutan include.** `alynweb.inc` harus di-include **setelah**
   `<Pawn.RakNet>`; jika tidak, include akan `#error`.
2. **Filterscript.** Letakkan `#define FILTERSCRIPT` sebelum include
   Pawn.RakNet, kalau tidak plugin akan log warning saat load.
3. **Satu pemilik per `viewid`.** Jika beberapa filterscript/gamemode
   mengirim ke view yang sama, tentukan satu pemilik agar tidak race.
4. **`BS_Delete(bs)` wajib** setelah setiap `PR_SendRPC`.
5. **Jangan kirim file lewat event.** Ini kanal UI/event (`RELIABLE_ORDERED`);
   payload besar memperlambat koneksi. Jaga html/js tetap ringkas (puluhan KB).
6. **Escape data dinamis.** Nama player, chat, atau nilai dari database harus
   di-escape sebelum disisipkan ke HTML/JS — perlakukan seperti string
   tidak tepercaya (XSS).
7. **Nama event pendek.** Server memotong nama event pada 63 byte (§7.3).
8. **Hemat GPU.** Jangan membuka WebView otomatis saat spawn; buka hanya
   saat diminta (contoh `/webui`) — overlay WebView aktif memakai waktu GPU
   di perangkat low-end.
9. **Flag kompilasi.** Contoh kompatibel dengan `-d3 -;+ -(+ -Z+`. Gamemode
   berbasis **YSI jangan memakai `-;+`** (duplikat simbol `y_hooks`); pakai
   `-r -w203`. `alynweb.inc` sendiri agnostic terhadap flag.
10. **Versi plugin.** Pastikan memakai Pawn.RakNet **1.6.x branch `0.3.7`**;
    branch `omp` memakai deklarasi handler berbeda dan menarget open.mp.

---

## 10. Pengujian tanpa perangkat Android

[`server/examples/rpctest.pwn`](../server/examples/rpctest.pwn) adalah
filterscript yang menyimulasikan klien: ia membangun BitStream C2S **persis**
seperti `WebRPC.cpp`, lalu memanggil handler yang terdaftar.

```pawn
new BitStream:bs = BS_New();
BS_WriteUint8(bs, ALYNWEB_C2S_EVENT);
BS_WriteUint16(bs, 77);
BS_WriteString8(bs, "ping");
BS_WriteString32(bs, "{\"t\":12345}");
CallLocalFunction("pr_icr_209", "ii", 0, _:bs);
BS_Delete(bs);
```

Keluaran yang diharapkan:

```text
[rpctest] filterscript loaded
[rpctest] OnWebEvent: player=0 view=77 event='ping' payload='{"t":12345}'
[rpctest] dispatch EVENT -> 1
[rpctest] OnWebClosed: player=0 view=77
[rpctest] dispatch CLOSED -> 1
```

**Kenapa tidak `PR_EmulateIncomingRPC`?** Di Pawn.RakNet 1.6.0 branch `0.3.7`,
native itu mencari ID di tabel handler **SA-MP original** dan melempar
`Invalid rpcid` untuk ID kustom seperti 209. RPC kustom didispatch lewat
public yang didaftarkan `PR_RegHandler` — untuk `ICustomRPC:209` public-nya
bernama `pr_icr_209`, itulah yang dipanggil test.

Contoh filterscript interaktif lain ada di
[`server/examples/webtest.pwn`](../server/examples/webtest.pwn) (`/webui`,
`/webping`, `/webclose`, `/webpass`, `/webresize`).

---

## 11. Peta file

| File | Peran |
|---|---|
| [`server/alynweb.inc`](../server/alynweb.inc) | API `Web_*`, konstanta, handler `ICustomRPC:209` |
| [`server/README.md`](../server/README.md) | Instalasi + panduan penggunaan server |
| [`server/examples/webtest.pwn`](../server/examples/webtest.pwn) | Filterscript demo interaktif |
| [`server/examples/rpctest.pwn`](../server/examples/rpctest.pwn) | Self-test C2S tanpa klien Android |
| [`docs/ALYNWEB.md`](ALYNWEB.md) | Arsitektur & sisi klien (C++/Java) |
| `app/src/main/cpp/Alyn_SAMPMOBILE/Net/WebRPC.{h,cpp}` | Implementasi protokol klien |
| `app/src/main/java/.../ui/widgets/WebUI.java` | Overlay WebView + `AlynBridge` |
