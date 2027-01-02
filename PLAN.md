# Kibox — Plan Induk (Gabungan swlBox + bokuBOX)

> **ATURAN WAJIB:** File ini adalah plan induk dan progress tracker Kibox.
> Setiap sesi/agent yang mengerjakan repo **wajib** memperbarui ceklis di file
> ini (`[ ]` → `[x]`) dan menambah baris di **Progress Log** sebelum sesi
> selesai. Jangan menandai selesai tanpa bukti (CI hijau / hasil tes / log).
> Salinan kerja file ini di repo: `PLAN.md` (root).

Status: Fase 0–3 selesai kecuali verifikasi perangkat operator (1.10, 2.9, 3.5); Fase 4.1, 4.3, 4.4 selesai dan 4.2 sebagian (clone + vanilla di perangkat belum); Fase 5 belum; Fase 6.1–6.5 selesai; 6.6 dan 6.7 menunggu verifikasi perangkat operator (6.7 terimplementasi di commit `0455159`). Detail bukti per sesi (commit, CI, sha256 APK/paket) ada di Progress Log §8. Sesi 2027-01-02: audit repo + refresh toolchain host (Gradle 9.9.4, AGP 9.5.3, core-ktx 1.20.0, activity-ktx 1.13.1, org.json test 20261213; Kotlin tetap 2.4.21), lint CI, hapus resource tak terpakai, bump versi mod boku 1601/1.7 + swl 1201/1.3 untuk paket terbit ulang, brief Compose + M3 Expressive di `/storage/emulated/0/Download/CLAUDE_UI_UX_BRIEF.zip` + `CLAUDE_UI_UX_BRIEF.md`; CI terakhir hijau `53253088899`/`53253088951`, APK `ci-latest` 1.508.712 byte sha256 `621d07e7f8147b954a06d5c3876401dd19d7f7c576f57dfe5026e5f36dc8473d`.

---

## 1. Keputusan yang sudah dikunci

| Hal | Keputusan |
|---|---|
| Workspace | `/storage/emulated/0/.kibox/` dengan repo di `.kibox/kibox/` dan output di `.kibox/artifacts/` |
| Repo | `aeeL211/kibox`, **publik**, commit awal bersih (bukan merge riwayat git), monorepo |
| Identitas app | package `aeeL.kibox`, nama **Kibox**, versi awal `1.0` / `versionCode 1000` |
| ABI & SDK | `arm64-v8a` saja (APK, mod, komponen), `minSdk 24`, `targetSdk 28` (syarat container) |
| Signing | Keystore yang sama dengan swlBox/bokuBOX; secrets `BOKU_KEYSTORE_B64`, `BOKU_KEYSTORE_PASS`, `BOKU_KEY_ALIAS`, `BOKU_KEY_PASS` harus ditambahkan ke repo baru |
| Mod | Sumber di monorepo (`mods/`), **tidak dibundel di APK**, diunduh & di-update dari dalam aplikasi |
| Kanal unduhan | Repo mirror **publik** `aeeL211/kibox-mods` (hanya paket + `mods.json`); sumber tetap di repo `kibox` |
| microG | Komponen unduhan (bukan di APK), untuk login Google + sinkron Play Games (save/achievement/leaderboard) |
| Reinstall | Paket yang sudah diunduh tidak boleh diunduh ulang saat reinstall/update kibox |
| Game | Boku Boku (`com.pixticle.bokuboku`), Stick War: Legacy (`com.maxgames.stickwarlegacy`); Beach Buggy Racing 2 ditambahkan nanti |
| Bahasa | Chat dengan operator: Indonesia. Kode, komentar, dokumen, commit, CI: Inggris |

## 2. Keputusan terbuka (butuh operator)

1. **Kanal unduhan publik — diputuskan.** CI mem-publish paket + index
   (`mods.json`) ke repo mirror publik `aeeL211/kibox-mods` yang hanya berisi
   artefak; sumber tetap di repo `kibox` (awalnya private, dijadikan publik
   2027-01-01 agar CI gratis).
2. **Secrets signing — diputuskan: agent yang memasang.** GitHub tidak
   mengizinkan membaca nilai secrets lama dari repo swlBox/bokuBOX. Karena
   `aeeL.kibox` adalah package baru (tidak perlu update di atas app lama),
   agent membuat keystore rilis khusus Kibox sekali (keytool), lalu memasang
   4 secrets `BOKU_*` di repo `aeeL211/kibox` via `gh secret set` tanpa
   menulis nilai keystore/password ke repo, log, atau chat. Bila operator mau
   memakai keystore lama, operator cukup menyediakan file + password-nya.
3. **Batas "reinstall".** Default: update/pasang-ulang APK di atas instalasi
   lama (data & cache bertahan). Untuk bertahan setelah *uninstall total*,
   sediakan mirror cache di `/storage/emulated/0/Kibox/packages/` (opt-in,
   butuh izin all-files access) — lihat §3.6.
4. **Versi microG yang di-pin** dan persetujuan unduhan >30 MB di CI/operator.
5. **Mulai BBR2** setelah APK Beach Buggy Racing 2 tersedia di perangkat.

## 3. Arsitektur

### 3.1 Peta komponen

| Bagian | Isi | Lokasi |
|---|---|---|
| Host app (di APK) | UI launcher, game catalog, multi-space, playtime | `app/` |
| Engine container | `libkibox.so` = Bcore (NewBlackbox hasil merge) | `app/` native + `third_party/blackbox/` |
| Mod runtime host | callback game start, loader dex+so, settings schema, logging | `app/` |
| Package manager host | download manager, verifikasi sha256, cache paket, index updater | `app/` |
| Mod boku | hook native + UI menu dalam game | `mods/boku/` → `boku-<ver>.kmod` |
| Mod swl | hook native + skema setting (tanpa UI) | `mods/swl/` → `swl-<ver>.kmod` |
| Komponen microG | APK microG yang sudah dipangkas arm64 + re-sign | pipeline CI → `gms-<ver>.kzip` |
| Index unduhan | daftar mod + komponen + versi + sha256 | kanal publik (§2.1) |
| kihook | vendored ShadowHook (rename + patch Kibox), dibangun di host `libkibox.so`; cek upstream mingguan | `third_party/kihook/`, `docs/KIHOOK.md` |

### 3.2 Prinsip inti

- Tanpa mod terpasang, Kibox adalah VM multi-space biasa: clone & jalankan game
  vanilla. Tidak ada fitur mod khusus yang tertanam di APK.
- Engine selalu di dalam APK; mod & komponen diunduh. Update mod tidak butuh
  update/reinstall Kibox.
- Fail-safe: mod hilang, rusak, atau error → game tetap jalan vanilla (error
  dicatat ke log).
- Isolasi per ruang (space): data game, setting mod, status aktif, dan playtime
  tidak bocor antar ruang. File milik launcher disimpan di luar folder ruang.
- Semua biner hanya `arm64-v8a`.

### 3.3 Model game × space

Model lama: 1 game per APK, `SpaceInfo` = user BlackBox + status clone game itu.

Model baru:
- `GameCatalog`: daftar `GameInfo(id, packageName, displayName, modId)`.
  Isi awal: `boku`, `swl`. Entri baru (BBR2) cukup tambah data + dokumentasi.
- Space tetap = user BlackBox (id 0 = Default, tidak bisa dihapus). Nama space
  global untuk semua game.
- Status clone = pasangan `(gameId, spaceId)`: `isInstalled(game, space)`.
- Playtime & setting mod = pasangan `(gameId, spaceId)`.
- Sebelum launch game X di space S: hentikan proses guest game/space lain
  (pool slot proses proxy dipakai bersama semua game), clone/update game X di
  S bila perlu, lalu buka.
- Layout penyimpanan: data external `Android/data/aeeL.kibox/files` (space n →
  `spaces/n/files`), OBB di `Android/obb/aeeL.kibox` (space n → `spaces/n`),
  data aplikasi guest (`data/user/<uid>/<pkg>` dan `data/user_de/<uid>/<pkg>`)
  di external `Android/data/aeeL.kibox/kibox/`; internal hanya menyimpan
  APK/lib native guest dan konfigurasi engine kecil. Data internal lama
  dimigrasi saat boot tanpa menimpa file external yang lebih baru. File milik
  launcher (log, package cache, komponen, database paket, setting host) ada di
  root `Android/data/aeeL.kibox/files/` (plus `kibox/` untuk data guest) dan
  tidak pernah ikut tersalin/terhapus oleh operasi space.

### 3.4 Format paket mod (`.kmod`)

Zip berisi:

```
mod.json
classes.dex                 # opsional (boku: UI menu); swl: tidak ada
lib/arm64-v8a/lib<id>mod.so # hook mod; kihook/xdl di-resolve dari host libkibox.so
assets/...                  # opsional (font/ikon)
```

Contoh `mod.json`:

```json
{
  "schema": 1,
  "id": "swl",
  "name": "SWL Mod",
  "game": "com.maxgames.stickwarlegacy",
  "versionCode": 1200,
  "versionName": "1.2",
  "minKiboxVersion": 1000,
  "abi": "arm64-v8a",
  "native": "lib/arm64-v8a/libswlmod.so",
  "dex": null,
  "entry": "aeeL.mods.swl.Entry",
  "settings": [
    {"type": "toggle", "key": "free_iap", "label": "Pembelian gratis", "default": true},
    {"type": "number", "key": "control_all_mode", "label": "Mode kontrol semua unit",
     "min": 0, "max": 1, "step": 1, "default": 0}
  ],
  "files": {
    "lib/arm64-v8a/libswlmod.so": "<sha256>"
  }
}
```

Aturan:
- `versionCode` mod naik tiap rilis; index menyimpan `sha256` paket + ukuran.
- Entry class mengimplementasikan kontrak host `aeeL.kibox.mods.ModEntry`
  (`fun start(ctx: ModContext)`), dimuat via `DexClassLoader` dengan parent
  classloader host (mod compile `compileOnly` terhadap API host; Kotlin
  runtime & AndroidX ikut host).
- Mod memuat `.so`-nya sendiri via `System.load(path)`; native method JNI
  terikat ke classloader dex mod.
- `settings` opsional: schema dirender generik oleh layar Settings Kibox dan
  ditulis atomik per space ke file yang dibaca native mod. Boku tidak memakai
  ini (settingnya di menu dalam game, SharedPreferences guest per space).
- Verifikasi: sha256 paket dari index → ekstrak → cocokkan `files` → baru aktif.

### 3.5 Format komponen (`.kzip`) dan microG

```
component.json
apks/gmscore.apk      # microG, hanya lib arm64-v8a, di-zipalign+re-sign BOKU
LICENSE               # Apache-2.0
LICENSES/*.txt        # lisensi pihak ketiga microG (Apache-2.0, CC-BY-4.0, CC0-1.0)
NOTICE                # sumber, pin, ringkasan modifikasi
```

`component.json`: `id: "gms"`, `name`, `versionCode/versionName` (versi
microG), `minKiboxVersion`, daftar `apks` (`package`, `file`, `sha256`),
`files`.

Pipeline CI komponen (`components/gms/pin.json` + `build.patch` +
`playgames.patch`, `docs/COMPONENTS.md`):
1. Pin source upstream microG: tag upstream `v0.3.19.252432`, commit
   `998388eba3cc2e09deae4a5387c962e3fc6770e4`; CI memberi commit patch lalu
   tag build `v0.3.21.252432` sehingga versi terbaca `0.3.21.252432` /
   `252432042`, lisensi Apache-2.0 + `LICENSES/*`. Tidak memakai APK mirror
   108 MB; build dari source (disetujui operator) agar ukuran bisa dipangkas.
2. CI menerapkan `build.patch` (hanya `arm64-v8a`, buang modul ML Kit
   barcode/document scanner + aktivitasnya, buang runtime peta mapbox/vtm,
   `modules.nearby=false`) dan `playgames.patch` (backport Kibox atas PR
   upstream #4063, #4064, #4065, #3898, #4008: dialog buat profil Play Games,
   reset profil cache, cloud save/snapshot + resolusi konflik, leaderboard,
   pemulihan akun); commit patch lalu pasang tag build di HEAD.
3. Build `:play-services-core:assembleMapboxDefaultRelease` (JDK 17, SDK 35,
   build-tools 35.0.0), buang `lib/` non-arm64 + signature lama, zipalign,
   re-sign dengan keystore BOKU, kemas `.kzip` deterministik + lisensi;
   gagal bila `.kzip` > 30 MB.
4. Publikasikan ke kanal publik + entri `components` di `mods.json`; workflow
   mods dan komponen berbagi concurrency group agar update index tidak balapan.
   APK Kibox tidak berubah ukuran.

Sisi host:
- Layar **Komponen**: status, unduh/perbarui, lalu satu tombol global
  **Aktifkan di semua ruang** yang memasang APK ke semua space via
  `BlackBoxCore.installPackageAsUser(File apk, spaceId)` (space baru otomatis
  ikut, start/launch merekonsiliasi); **Nonaktifkan** mencopot via
  `uninstallPackageAsUser("com.google.android.gms", spaceId)` dari semua space
  dan menghapus data login tiap space. Satu pref global
  `component_<id>_enabled`; marker per-space lama dimigrasi.
- Untuk komponen yang expose Google sign-in (`ComponentAccounts`: hanya `gms`
  dengan APK `com.google.android.gms`), tiap space terpasang punya tombol
  **Login Google** (`org.microg.gms.auth.login.LoginActivity`) dan **Akun**
  (`org.microg.gms.ui.MainSettingsActivity` + URI `x-gms-settings://accounts`)
  yang di-resolve lalu dijalankan lewat `BlackBoxEngine.startComponentActivity`
  di space tersebut; semua guest lain dihentikan dulu karena pool slot proses
  container dipakai bersama.
- Saat game dibuka, host pastikan paket microG yang aktif global masih
  terpasang di space itu sebelum launch; kegagalan dicatat dan tidak memblokir
  game vanilla.
- Engine: tiga proxy GMS boku (`AuthenticationProxy`,
  `GoogleAccountManagerProxy`, `GmsProxy`) terbukti inert/mock dan dihapus di
  3.3; jalur akun nyata tetap `IAccountManagerProxy` → `BAccountManager`.
  Pembersih GMS lama dari swlBox tidak dipakai (kibox paket baru).
- Login Google dilakukan di dalam ruang lewat microG; Play Games login dari
  game diteruskan ke microG.
- **Catatan risiko microG:** `playgames.patch` menutup #3493 (game tanpa data
  Play Games kini memunculkan dialog buat profil) dan #4064 (profil cache
  di-reset), termasuk perbaikan snapshot/leaderboard. Bila microG masih kurang
  untuk game tertentu, fallback-nya inisialisasi data game sekali dengan Play
  Games asli; #3492 (Support ID) tetap belum tersinkron. Wajib diuji nyata di
  perangkat dan didokumentasikan di README.

### 3.6 Index, unduhan, cache, dan perilaku reinstall

Index `mods.json` di kanal publik (di-generate CI):

```json
{
  "schema": 1,
  "mods": [
    {"id": "boku", "game": "com.pixticle.bokuboku", "versionCode": 1600,
     "versionName": "1.6", "url": "<https-url>", "size": 123456,
     "sha256": "<hex>", "minKiboxVersion": 1000, "notes": "..."}
  ],
  "components": [
    {"id": "gms", "name": "microG (Play Games)", "description": "...",
     "versionCode": 252432042, "versionName": "0.3.21.252432",
     "url": "<https-url>", "size": 12345678, "sha256": "<hex>",
     "minKiboxVersion": 1000, "notes": ["..."]}
  ]
}
```

Perilaku:
- Cek update manual (tombol) + cek otomatis saat layar utama dibuka
  (di-throttle); tidak ada auto-install diam-diam; tampilkan badge update.
- Unduh ke file sementara → verifikasi ukuran + sha256 → rename atomik ke
  cache paket → ekstrak ke `context.filesDir/mods/<id>/<versionCode>/`
  (eksekusi `.so`/dex dari internal storage; targetSdk 28 mengizinkan).
- Cache arsip paket (bukan hasil ekstrak):
  1. `Android/data/aeeL.kibox/files/packages/` — bertahan saat update /
     pasang-ulang APK (signature sama), tidak pernah dihapus operasi space.
  2. Mirror lama `/storage/emulated/0/Kibox/packages/` tidak dipakai lagi;
     arsip `.kmod`/`.kzip` sisa Kibox di sana dibersihkan saat start.
- Reinstall/update Kibox: host memindai cache, verifikasi sha256, daftarkan
  paket tanpa jaringan; state terpasang + setting (di data host yang bertahan)
  dipakai lagi → **tidak ada unduhan ulang**.
- Satu versi aktif per `id` mod secara global; aktif/nonaktif + setting per
  space. Versi lama dihapus setelah update sukses (kecuali sedang dipakai
  proses berjalan).

### 3.7 Merge engine (Bcore)

- Basis: `third_party/blackbox` dari swlBox (lebih baru: NativeLibraryHook,
  AssetManagerHook, dukungan split APK).
- Port dari bokuBOX: file proxy GMS/akun Google + perubahan yang relevan untuk
  microG; review tiap file yang berbeda (daftar diff sudah dicek: BlackBoxCore,
  GmsCore/GmsProxy, BPackageManagerService, ActivityStack, BActivityThread,
  dll).
- Hapus `cleanupLegacyGms` / jalur uninstall GMS; kibox tidak punya clone lama.
- Rename makro rilis (`SWL_RELEASE`/`BOKU_RELEASE` → `KIBOX_RELEASE`), nama
  library `kibox`, `NativeCore` memuat `libkibox.so`.
- `libkibox.so` = Bcore + `kihook` (ShadowHook yang di-rename) + `xdl`. Mod
  `.so` hanya menyertakan header kihook/xdl dan menautkan stub soname
  `libkibox.so` kosong; simbol `kihook_*`/`xdl_*` di-resolve dari host saat
  mod dimuat, sehingga `.so` mod lebih ringan.
- Export map host: `JNI_OnLoad` + API publik `kihook_*`/`xdl_*`; mod export map
  hanya entry JNI mod + pattern impor `kihook_*`/`xdl_*`.

### 3.8 Struktur repo

```
kibox/
├─ app/                        # aplikasi host Kibox
├─ mods/
│  ├─ api/                     # kontrak mod runtime (compileOnly untuk mod)
│  ├─ boku/                    # mod boku (native + UI menu) -> .kmod
│  └─ swl/                     # mod swl (native + schema) -> .kmod
├─ third_party/
│  ├─ blackbox/                # Bcore gabungan
│  └─ kihook/                  # ShadowHook di-rename + patch Kibox
├─ docs/                       # MOD_PACKAGE.md, COMPONENTS.md, ADDING_GAME.md, KIHOOK.md
├─ .github/workflows/          # build.yml, publish.yml, component.yml, kihook-upstream.yml
├─ PLAN.md                     # salinan plan ini (wajib di-update)
├─ AGENTS.md
├─ README.md
├─ build.gradle, settings.gradle, gradle.properties, gradlew, gradle/
└─ .gitignore, .editorconfig, .clang-format
```

### 3.9 CI/CD

- `build.yml` (push `main`): jalankan unit test + `:app:assembleRelease`,
  upload artifact `kibox-apk`, publish release `ci-latest` (pola swlBox).
- `publish.yml` (perubahan `mods/` atau manual): build `boku-*.kmod` dan
  `swl-*.kmod` (Kotlin → d8 `classes.dex`, CMake `.so`, generate `mod.json`,
  zip, sha256), update `mods.json`, unggah ke kanal publik (§2.1).
- `component.yml` (manual/perubahan konfigurasi): bangun `.kzip` microG,
  update `mods.json`.
- Signing hanya dari secrets `BOKU_*`; tidak ada fallback debug untuk rilis.
- Semua build di GitHub Actions; tidak ada Gradle/NDK lokal.

### 3.10 UI Kibox (gaya terminal yang sudah ada)

- **Beranda**: daftar game (nama, status terpasang, jumlah space, versi mod,
  badge update) + pintu ke **Komponen**.
- **Halaman game**: daftar space, tombol utama buka game, buat/hapus space,
  salin data, ekspor/impor data space dalam ZIP lewat file picker Android
  (SAF/DocumentsUI, tanpa izin storage), playtime, panel mod (status,
  Unduh/Perbarui/Hapus, toggle aktif per space, setting dari schema).
- **Halaman Komponen**: microG — status global, unduh/perbarui, satu tombol
  aktif/nonaktif di semua ruang, login/akun per space, catatan kompatibilitas
  Play Games.
- Ikon & tema baru Kibox (tanpa branding lama/BlackBox di permukaan pengguna),
  tetap mirror gaya XML yang ada, portrait + landscape.

---

## 4. Fase & ceklis progress

### Fase 0 — Workspace & repo

- [x] 0.1 Buat folder `/storage/emulated/0/.kibox/kibox` dan `.kibox/artifacts`
- [x] 0.2 Buat repo private `aeeL211/kibox` dan repo publik mirror `aeeL211/kibox-mods` via `gh repo create`; branch `main`, set remote
- [x] 0.3 Salin plan ini ke `kibox/PLAN.md` dan draft `AGENTS.md` ke `kibox/AGENTS.md`
- [x] 0.4 Tulis `.gitignore` (build/, .gradle/, local.properties, artifacts, dump research), `.editorconfig`, `.clang-format`
- [x] 0.5 Impor sumber: `third_party/shadowhook` (identik di kedua repo), `third_party/blackbox` (mulai dari fork swlBox), `mods/boku` (dari `bokuBOX/menu`), `mods/swl` (dari `swlBox/menu`), `app` (kerangka awal dari kedua project, dirapikan di Fase 1)
- [x] 0.6 Commit awal bersih `chore: initialize kibox from swlBox and bokuBOX`, push `main`; repo lama tidak disentuh
- [x] 0.7 Buat keystore rilis Kibox dengan keytool (file sementara di luar repo), pasang 4 secrets `BOKU_*` di repo `kibox` via `gh secret set`, hapus file/jejak sementara; verifikasi `gh secret list -R aeeL211/kibox`
- [x] 0.8 Pastikan file Gradle wrapper & struktur modul valid (tanpa build lokal)
- [x] 0.9 Salin brief UI Claude (`kibox-ui-brief.zip`) ke `.kibox/briefs/` (di luar repo) agar mudah dikirim operator; brief lain menyusul bila ada UI/UX baru yang tidak sederhana. Deliverable hasil Claude **tidak** disalin ke workspace; tetap di `/storage/emulated/0/Download/`
- [x] 0.10 Update Progress Log

### Fase 1 — Engine gabungan & host VM multi-game (tanpa mod)

- [x] 1.1 Merge Bcore: basis swlBox + port proxy GMS/akun dari bokuBOX; hapus cleanup GMS; rename makro ke `KIBOX_RELEASE`
- [x] 1.2 Bangun `libkibox.so` (Bcore saja), rename `NativeCore` load `kibox`, export map host
- [x] 1.3 Kerangka app `aeeL.kibox` ("Kibox", 1.0/1000): `App.kt`, manifest, `BoxClientConfiguration`, tema/ikon/string/net security config
- [x] 1.4 Gabung container: split APK + NativeLibraryHook (swlBox) + salin data + playtime; parameterisasi game (hapus `Game.current` tunggal)
- [x] 1.5 `GameCatalog` + `GameInfo` (boku, swl); status clone per `(game, space)`; stop semua proses guest game/space lain sebelum launch
- [x] 1.6 Playtime per `(game, space)` + penyimpanan & unit test
- [x] 1.7 UI beranda + halaman game + space + salin data + playtime (integrasikan hasil brief UI Claude dari `.kibox/briefs/kibox-ui-brief.zip` dengan state/kontrak nyata)
- [x] 1.8 Unit test lama ikut pindah + test baru (catalog, playtime, space)
- [x] 1.9 `build.yml` hijau: test + `assembleRelease`, artifact `kibox-apk`, release `ci-latest`
- [ ] 1.10 Verifikasi perangkat: Boku & SWL clone + jalan vanilla di Default & space tambahan, salin data, hapus space; log sehat
- [x] 1.11 Update Progress Log

### Fase 2 — Pipeline mod, runtime, unduhan

- [x] 2.1 Tulis `docs/MOD_PACKAGE.md` + skema index
- [x] 2.2 `mods/api`: kontrak `ModEntry`/`ModContext` + parser/validator `mod.json`
- [x] 2.3 `ModHost`: dispatch lifecycle per game, state aktif per space, loader `DexClassLoader` + `System.load`, fail-safe, log
- [x] 2.4 Port mod boku ke `mods/boku`: buang Bcore dari `.so`, entry class baru, assets, build `classes.dex` (d8) + task paket `.kmod`
- [x] 2.5 Port mod swl ke `mods/swl`: `.so` mandiri, schema setting di `mod.json`, file setting per space diteruskan ke native
- [x] 2.6 Workflow `publish.yml`: build `.kmod`, sha256, update `mods.json`, publikasi ke kanal publik (§2.1)
- [x] 2.7 Host: `PackageStore` + download manager + cache (scan cache saat start tanpa jaringan, verifikasi sha256)
- [x] 2.8 UI panel mod (Unduh/Perbarui/Hapus, toggle per space) + renderer setting generik
- [ ] 2.9 Tes manual: tanpa mod = VM vanilla; unduh mod; menu boku jalan; setting swl jalan; update mod versi uji tanpa reinstall kibox; reinstall APK kibox → tidak unduh ulang; mode pesawat dengan cache tetap jalan; paket korup ditolak
- [x] 2.10 Update Progress Log
- [x] 2.11 Perbaiki kegagalan start mod Boku dari log zip: pertahankan runtime Kotlin (`kotlin.**`) di APK R8 agar `DexClassLoader` mod menemukan `kotlin.jvm.internal.Intrinsics` dkk; 21 tipe Kotlin yang dibutuhkan `boku-1500.kmod` terverifikasi ada di APK hasil build
- [x] 2.12 Perbaiki warning `BlackBoxCore.isRunningApplication` (cast `BActivityManagerService` ke `ActivityStack`) dengan cek proses guest lewat `BProcessManagerService.getPackageProcessAsUser`; terkompilasi di CI, log perangkat dicek di 2.9
- [x] 2.13 Tambah ikon game di daftar beranda (ikon `PackageManager`, fallback ikon bawaan, cache per paket); build CI hijau, tampilan dicek di 2.9
- [x] 2.14 Buat brief ikon aplikasi Kibox di `.kibox/briefs/kibox-icon-brief.zip` dan catat di §7
- [x] 2.15 Integrasikan ikon Kibox hasil Claude dari `Download/kibox-icon-deliverable.zip`: 18 PNG adaptive/legacy (6 density) + XML adaptive tetap; validasi dimensi/alpha/safe zone (maks 32,5 dp) dan APK lebih ringan; deliverable tetap di folder `Download/` (tidak disalin ke workspace)
- [x] 2.16 Buat brief UI/UX Maxxing untuk Claude di `.kibox/briefs/kibox-uiux-brief.zip`: audit & penyempurnaan UI/UX yang ada dengan style terminal dipertahankan, wajib komunikasi Bahasa Indonesia, diskusi terbuka sebelum plan, dan konfirmasi plan sebelum implementasi
- [x] 2.17 Integrasikan hasil brief UI/UX Maxxing dari `Download/kibox-ui-deliverable (1).zip` ke repo: shell terminal baru, loader layar penuh, kartu beranda dengan banner, header game transparan, chip ruang, panel mod dengan switch blok dan daftar mode melayang, halaman Komponen per ruang di atas catatan dengan konfirmasi merah; tombol Login Google/Akun dipertahankan di UI baru; deliverable tetap di `Download/`; commit `f3450ef`, CI `52951397788` hijau, APK `ci-latest` disalin ke `.kibox/artifacts/`; uji tampilan di perangkat belum dilakukan (masuk checklist manual)
- [x] 2.18 Buat brief perombakan total UI/UX M3E fluid-imersif (custom view, tanpa Compose) untuk Claude di `.kibox/briefs/kibox-m3e-brief.zip` dengan referensi project K-Reader (`.kr`) dan catat di §7

### Fase 3 — Komponen microG & Play Games

- [x] 3.1 Pin versi microG yang mendukung Play Games (achievements/leaderboard/snapshot) + catatan lisensi: `components/gms/pin.json` (upstream tag `v0.3.19.252432`, commit `998388eba3cc2e09deae4a5387c962e3fc6770e4`, build tag `v0.3.20.252432`, versi `0.3.20.252432`/`252432040`, Apache-2.0 + `LICENSES/{Apache-2.0,CC-BY-4.0,CC0-1.0}.txt`), patch build `components/gms/build.patch` + patch Play Games `components/gms/playgames.patch` (16 file, backport #4063/#4064/#4065/#3898/#4008) lolos `git apply` berurutan di atas `998388eb`, `docs/COMPONENTS.md`
- [x] 3.2 Workflow komponen `component.yml`: clone `upstreamTag`, verifikasi commit pin, terapkan `build.patch` (arm64-only, buang scanner ML Kit & runtime peta, `modules.nearby=false`) + `playgames.patch`, commit patch + tag build `v0.3.20.252432`, cek log `Starting build for GMS version 0.3.20.252432 (252432040)`, buang lib non-arm64 + signature lama, zipalign + re-sign BOKU, kemas `.kzip` deterministik + lisensi, batas 30 MB, publish mirror; CI `52914405527` hijau, `.kzip` `gms-252432040.kzip` 22.003.818 byte sha256 `f7317007ee7796d39bf31e5c9675804b3beec2b32a3048dfecab2d8c3291a65e` (APK di dalam 25.644.149 byte sha256 `6f546278a12aaed8877d70924e84ab2bfc6889defc410016d8df58de7a647bd0`, hanya 2 lib arm64: cronet + conscrypt, signature `KIBOX.SF/RSA`), entri `components` di `mods.json` + paket di mirror (CI sebelumnya `52905269437`/`52905269650` menghasilkan `gms-252432038.kzip`)
- [x] 3.3 Audit proxy GMS hasil merge Bcore: `AuthenticationProxy`, `GoogleAccountManagerProxy`, `GmsProxy` terbukti inert/mock dan dihapus di commit `8c62f5e` (beserta registrasi `HookManager`); jalur akun nyata `IAccountManagerProxy` → `BAccountManager`; terkompilasi & build green di CI `52905269453`
- [x] 3.4 Host: `ComponentIndex`/`ComponentManifestParser`, `ComponentStore`, `ComponentPackageManager` (unduh HTTPS + progress, ukuran/sha256, cache `packages/` + mirror, ekstraksi aman, restore offline, hapus versi lama), `BoxEngine`/`BlackBoxEngine` (`installComponentApk(File, packageName, spaceId)`, `componentVersionName`, `uninstallComponent`, `startComponentActivity`), wiring `RealKiboxBackend` (kartu komponen + status per space, unduh/update/pasang/copot, auto-ensure sebelum launch dengan marker per space, sinkron update + hapus marker saat space dihapus, tombol **Login Google**/**Akun** per space via `ComponentAccounts` untuk `com.google.android.gms`), string pesan; unit test `ComponentIndexTest`, `ComponentPackageManagerTest`, `ComponentAccountsTest` lulus di CI `52914405607`
- [ ] 3.5 Tes manual (menunggu perangkat operator): pasang/perbarui microG `gms-252432042.kzip` ke space, pasang APK `ci-latest` dari commit `4a56bdb` (ukuran 1.456.428 byte, sha256 `1502af44490eb83e0509a598f79de5ccbea9d0f5508facd4a91c4fde1e814a3a`, berisi perbaikan crash login Google + crash detail akun microG + Play Games/PendingIntent result loop + crash rekursi Play Store + izin overlay host + perampingan transaksi binder minor), aktifkan **Display over other apps** untuk Kibox di pengaturan Android, tekan **Login Google**/**Akun**, login akun Google, lalu login Play Games di Boku & SWL dan verifikasi cloud save/snapshot, achievement, leaderboard; catat perilaku + caveat #3492/#3493
- [x] 3.6 Verifikasi APK tetap kecil (microG tidak ada di APK) & komponen tidak diunduh ulang saat reinstall (otomatis): APK `ci-latest` build `5afc96f` 1.421.171 byte sha256 `1aea2316de7cced7955104c5b053388f3db620994b2af13c16df8e1daacc2523`, hanya `lib/arm64-v8a/libkibox.so`, tanpa microG/mod; `restoreCached`/`findCached` diuji tanpa jaringan dan lolos unit test. Reinstall nyata di perangkat tetap dicek di 3.5/2.9
- [x] 3.7 Update Progress Log

### Fase 4 — Beach Buggy Racing 2 & game berikutnya (ditunda)

- [x] 4.1 Tulis `docs/ADDING_GAME.md` (cara tambah entri catalog, mod opsional)
- [ ] 4.2 Saat APK BBR2 tersedia: tambah `GameInfo` (package diverifikasi dari APK terpasang), tes clone + jalan vanilla (GameInfo + unit test selesai; tes clone + jalan vanilla di perangkat belum)
- [x] 4.3 Buat paket mod BBR2 setelah mod-nya dibuat
- [x] 4.4 Update Progress Log

### Fase 5 — Rilis & perapian

- [ ] 5.1 `README.md` kontrak pengguna (fitur, cara pakai, batasan microG, izin)
- [ ] 5.2 Bersihkan sisa nama/branding lama; cek label, ikon, teks pengguna
- [ ] 5.3 Audit ukuran APK: hanya `arm64-v8a`, tanpa mod/microG di dalam APK
- [ ] 5.4 Matriks regresi final: 2 game × vanilla/mod × Default/space tambahan × update × reinstall × microG
- [ ] 5.5 Tag rilis `v1.0` + artifact final di `.kibox/artifacts`
- [ ] 5.6 Update Progress Log

### Fase 6 — Permintaan operator Januari 2027

- [x] 6.1 Pindahkan semua data aplikasi guest VM ke external
  `Android/data/aeeL.kibox/kibox` (data/user + data/user_de), migrasi aman dari
  internal tanpa menimpa file external lebih baru, lindungi dari salin/hapus
  space 0, dan test path/cleanup (commit `e575288`/`a3bb47e`, CI `53245553379` hijau: `SpaceCopierPathsTest` + `PackageCleanupTest` lulus)
- [x] 6.2 Perampingan data aplikasi Kibox: cache paket hanya di
  `Android/data/aeeL.kibox/files/packages/`, mirror root-sdcard lama
  dibersihkan, arsip versi lama dihapus setelah >2 hari (commit `e575288`, unit test lulus CI `53245553379`)
- [x] 6.3 Satu microG global untuk semua ruang: tombol aktif/nonaktif global,
  pref `component_<id>_enabled`, migrasi marker per-space, instal ke semua
  space termasuk space baru, rekonsiliasi saat start/launch, disable mencopot
  dan menghapus data login semua space (commit `e575288`/`a3bb47e`, CI `53245553379` hijau)
- [x] 6.4 Impor/ekspor data game per space dalam ZIP lewat file picker Android
  (SAF), format `manifest.json` + tree `data/`/`de/`/`external/`, tolak
  zip-slip/prefix asing/duplikat/path host terlindungi, rollback penuh bila
  gagal, unit test `SpaceArchiveTest` (commit `e575288`/`796aaee`, `SpaceArchiveTest` lulus CI `53245553379`)
- [x] 6.5 Rename ShadowHook menjadi `kihook` di `third_party/kihook`, bangun di
  host `libkibox.so`, mod `.so` menautkan stub soname `libkibox.so` sehingga
  tidak lagi membawa hook engine, checker upstream `tools/check_kihook_upstream.py`
  + workflow mingguan yang membuka/mengupdate issue, bump versi semua mod
  (`boku 1600/1.6`, `swl 1200/1.2`, `bbr2 104/1.4`) (CI `53245553379` hijau, `Publish mods` `53245343255` hijau: `boku-1600.kmod` 295.912 B, `swl-1200.kmod` 15.261 B, `bbr2-104.kmod` 38.932 B)
- [ ] 6.6 Verifikasi perangkat operator: data pindah ke external, microG aktif
  di semua space, ekspor/impor ZIP, mod hasil kihook tetap berfungsi
- [ ] 6.7 Harga item IAP mengikuti region akun Google dan nominal asli Play
  Store — terimplementasi, menunggu verifikasi perangkat operator. Commit
  `0455159` `feat(billing): route SKU prices through microG FakeStore`:
  `FakeInAppBillingService` mem-fallback lokal ke USD $0.00 dan mem-proxy
  `getSkuDetails` (tx 2) / `getSkuDetailsExtraParams` (tx 901) ke binder remote
  FakeStore guest; `ServiceConnectionDelegate` membungkus binder billing remote
  dengan `FakeInAppBillingService.wrapRemote`; `IActivityManagerProxy.BindServiceCommon`
  hanya mengarahkan billing ke guest `com.android.vending` bila resolvable di
  space (selain itu/gagal tetap lokal) sehingga purchase tidak pernah keluar ke
  Play Store host; `IPackageManagerProxy.GetPackageInfo` memakai info guest
  `com.android.vending` lebih dulu. Komponen `gms-252432044.kzip` kini membawa
  dua APK: `gmscore.apk` (`0.3.22.252432`) + `vending.apk` FakeStore
  (`0.3.22.52225`), dengan `components/gms/billing.patch` menyalakan default
  `vending_billing`, packaging multi-APK + `versionName` per APK, dan host
  memeriksa versi instalasi per APK. Bukti CI `53295293197`: log
  `Starting build for GMS version 0.3.22.252432 (252432044)`, `.kzip`
  25.250.446 B sha256 `4e8c40ea45337c4979b43f02a00d714383f30226066f18f1360f7e8513da109c`
  (gmscore 25.644.149 B sha256 `348e437a3953cd402037c35a0b5b7e9067c93d4547db4aec15ba747e5c843cf3`,
  vending 4.215.907 B sha256 `81c194354d43ce6f8e57ba06883233b4af8bbe298b8874ad12ad83fb8e4036da`),
  mirror `kibox-mods` commit `4f89801`. CI `53297462825` hijau (Test + Build +
  Publish release) untuk commit `1b00108`; APK `ci-latest` 1.509.680 B sha256
  `27f436b691cee4fd1234452d47bafdbf1722dba68874f8d7c876afd98b7fbf08`.
  Verifikasi perangkat yang menunggu: pasang komponen + APK baru, login akun
  Google di space, lalu cek harga item IAP memakai mata uang region akun dan
  nominal SKU asli (fallback $0.00 bila akun/harga gagal).

---

## 5. Definisi selesai (acceptance)

- Kibox bisa clone & menjalankan Boku Boku dan Stick War: Legacy vanilla di
  Default dan space tambahan, dengan salin data, playtime, dan isolasi tetap
  seperti project lama.
- Tanpa paket mod terpasang tidak ada fitur/hook mod di APK; APK hanya berisi
  host + engine.
- Mod boku dan swl diunduh dari dalam Kibox, terverifikasi sha256, aktif hanya
  di space yang dipilih, dan bisa di-update tanpa reinstall Kibox.
- Reinstall/update APK Kibox (signature sama) tidak mengunduh ulang paket yang
  sudah ada di cache; tanpa jaringan, paket cache tetap bisa dipakai.
- Komponen microG bisa diunduh sekali, dipasang per space, dan login Play
  Games + sinkron save/achievement berfungsi (dengan caveat #3493
  terdokumentasi).
- Semua build dan rilis lewat CI hijau; hanya `arm64-v8a`; tidak ada secrets
  di repo; `PLAN.md` ter-update.

## 6. Risiko & catatan teknis

- **Kanal unduhan:** wajib kanal publik terpisah untuk index/paket (§2.1); repo `kibox` kini publik, mirror tetap `aeeL211/kibox-mods`.
- **microG Play Games:** fitur baru & ada bug game data baru (#3493); login
  butuh WebView/akun Google di dalam ruang; harus diuji di perangkat nyata.
- **Lisensi microG:** redistribusi APK modifikasi (pangkas ABI + re-sign)
  harus ikut lisensi/notice dan tautan sumber.
- **targetSdk 28** dipertahankan agar container & pemuatan dex/.so dari
  storage app tetap jalan; app ini memang tidak untuk Play Store.
- **Split APK** game (SWL) sudah ditangani fork swlBox; pastikan ikut terbawa.
- **Cache setelah uninstall total:** hanya bertahan bila mirror folder publik
  (§3.6) diaktifkan dengan izin all-files access.
- **Merge Bcore:** dua fork sudah berbeda; regresi container harus diuji ulang
  (split, file redirect, GMS proxy, stop task).

## 7. Brief UI/aset untuk Claude

Brief dibuat untuk pekerjaan UI/UX yang tidak sederhana (butuh layar/desain
baru) dan dikemas sebagai zip berisi `BRIEF.md` + kontrak + hanya file
referensi yang diperlukan, agar operator tinggal mengirim zip ke Claude.

| Brief | Lokasi | Isi | Status |
|---|---|---|---|
| Host UI Kibox (beranda multi-game, halaman game + panel mod + setting schema, halaman Komponen microG) | `.kibox/briefs/kibox-ui-brief.zip` | `BRIEF.md`, `contract/data-model.md`, referensi `LauncherActivity`/`SpacesViewModel` swl+boku, `Terminal.kt`, model space/playtime/setting, resource UI terpilih | Siap dikirim; hasil diintegrasikan di Fase 1.7/2.8/3.4 |
| Ikon aplikasi Kibox (adaptive + legacy semua density, panduan merek & safe zone) | `.kibox/briefs/kibox-icon-brief.zip` | `BRIEF.md`, `reference/colors.xml`, `reference/styles.xml`, `reference/view_header.xml`, `reference/app_icon.xml` | Selesai: hasil dari `Download/kibox-icon-deliverable.zip` diintegrasikan di commit `98c1b37`; deliverable tetap di `Download/` |
| UI/UX Maxxing Kibox (audit & penyempurnaan UI/UX yang ada, style terminal dipertahankan; komunikasi Indonesia, diskusi terbuka sebelum plan & konfirmasi plan) | `.kibox/briefs/kibox-uiux-brief.zip` | `BRIEF.md`, `contract/data-model.md`, 10 file UI saat ini, resource values/layout/drawable, `AndroidManifest.xml`, `app/build.gradle`, ikon terkini | Selesai: hasil dari `Download/kibox-ui-deliverable (1).zip` (39.204 byte, sha256 `2b48311aab15f90365d3f70a68d7571eb1514a043e494b43504bc3aa809fb932`) diintegrasikan di commit `f3450ef` dan CI `52951397788` hijau; deliverable tetap di `Download/` |
| Perombakan total UI/UX Kibox ke Material 3 Expressive (smooth, fluid, beranimasi, imersif) dengan custom view tanpa Jetpack Compose; referensi UI/UX project K-Reader (`.kr`), desain diserahkan ke Claude | `.kibox/briefs/kibox-m3e-brief.zip` | `BRIEF.md` (goal, constraint, acceptance), `contract/KiboxContract.kt`, 12 file UI + resource + test + manifest/Gradle Kibox saat ini, referensi K-Reader (`core/`, `ui/`, screens terpilih, resource, font Roboto Flex, manifest/Gradle/README) | Siap dikirim ke Claude |
| Perombakan UI/UX Kibox ke Jetpack Compose + Material 3 Expressive (inventaris UI, arsitektur, requirement fungsional, konteks migrasi, referensi resmi & tanggung jawab Claude) | `/storage/emulated/0/Download/CLAUDE_UI_UX_BRIEF.zip` (salinan brief di repo: `CLAUDE_UI_UX_BRIEF.md`) | Brief A–E + 125 file referensi (host `app/`, `mods/api`, resources, tests, docs, Gradle/CI, `tools/package_mods.py` + `tools/test_package_mods.py`, `AGENTS.md`, `PLAN.md`) + checksum `BRIEF_FILES.sha256`; tanpa perubahan UI/dependency Compose di sesi audit | Diserahkan ke Claude untuk implementasi UI/UX; deliverable zip tetap di `Download/` |

Aturan brief berikutnya: hanya sertakan file yang benar-benar diperlukan
Claude + `BRIEF.md`, kemas `.zip`, simpan di `.kibox/briefs/` (dan catat di
tabel ini). Deliverable/hasil dari Claude tetap di folder
`/storage/emulated/0/Download/` dan **tidak** disalin ke workspace; validasi
dari `Download/`, lalu salin hanya file yang diintegrasikan ke repo.

## 8. Progress Log

| Tanggal | Sesi | Perubahan / hasil |
|---|---|---|
| 2026-12-31 | Plan | Draft plan dibuat; belum ada perubahan kode/repo |
| 2026-12-31 | Plan | Mirror publik `kibox-mods` & strategi secrets dikunci; brief UI Claude dibuat (`kibox-ui-brief.zip`) |
| 2026-12-31 | Build | Fase 0 selesai: workspace `.kibox/{kibox,artifacts,briefs}` terisi, repo `aeeL211/kibox` (private) + `aeeL211/kibox-mods` (public) dibuat, commit awal `917be0a` di-push, 4 secrets `BOKU_*` terpasang di repo `kibox`, brief UI disalin ke `.kibox/briefs/` |
| 2026-12-31 | Build | Fase 1.1–1.9 selesai di commit `b0d2650`: Bcore merge (proxy akun/GMS, `KIBOX_RELEASE`, `libkibox.so` via CMake, `NativeCore` load `kibox`), app `aeeL.kibox` 1.0/1000, `RealKiboxBackend` + `BlackBoxEngine` multi-game, `GameCatalog`, UI hasil brief Claude terintegrasi, playtime per `(game, space)`, unit test (`GameCatalogTest`, `SpaceSelectionTest`, `PlayTimeTrackerTest`). CI `52888743649` hijau (Test + Build + Publish release); release `ci-latest` berisi `Kibox-1.0.apk` 1.366.682 byte, `minSdk 24`, `targetSdk 28`, hanya `lib/arm64-v8a/libkibox.so`, tanpa mod/microG. Upload artifact memberi peringatan kuota storage (continue-on-error, tidak memblokir rilis). Aturan AGENTS ditambah (muat skill relevan tiap tugas, larangan komentar pemisah `---`/`===`, kerja produktif saat menunggu CI) dan `docs/MOD_PACKAGE.md` dibuat. 1.10 menunggu verifikasi perangkat operator (tidak ada adb di lingkungan agent). |
| 2026-12-31 | Mods | Fase 2.1–2.3 selesai: `docs/MOD_PACKAGE.md`, modul `:mods:api` (`ModEntry`/`ModContext`/`ModManifest`/`ModSettingSpec`/`ModManifestParser` + test, pakai `org.json`), `ModStore` + `ModFiles` + `ModHost` fail-safe (state/settings per space, verifikasi sha256, `DexClassLoader`/`System.load`), dipanggil dari `GameHooks.afterApplicationOnCreate`. Commit `0e0e2e3`, `cd979bd`, `8f6a2b3`; CI `52890319478` dan `52890858576` hijau (test `:mods:api` + `:app` lulus). |
| 2026-12-31 | Mods | Fase 2.4–2.6 selesai: `mods/boku` jadi dex+`libbokumod.so` (entry `aeeL.mods.Bootstrap` implements `ModEntry`, font di aset, tanpa Bcore), `mods/swl` jadi native-only `libswlmod.so` dengan `JNI_OnLoad` yang membaca property `kibox.mod.settings` + schema 8 setting, `tools/package_mods.py` (d8 `--min-api 24`, sha256, zip deterministik, self-check), `tools/update_mods_index.py`, workflow `publish.yml` + deploy key mirror `MODS_DEPLOY_KEY`. CI `52891822858` (Publish mods) dan `52891822628` (Build Kibox) hijau; mirror publik `aeeL211/kibox-mods` sudah berisi `mods.json` + `boku-1500.kmod` (327.885 B) + `swl-1100.kmod` (47.600 B). |
| 2026-12-31 | Mods | Fase 2.7–2.8 selesai: `ModIndex`/`ModIndexStore` (parser `mods.json` + cache `package_index.json`, cek otomatis di-throttle 6 jam), `ModPackageManager` (unduh HTTPS + progress, verifikasi ukuran/sha256, cache arsip di `Android/data/aeeL.kibox/files/packages/` + mirror opsional `/storage/emulated/0/Kibox/packages/`, ekstraksi aman zip-slip/mismatch/extra file, restore cache saat start tanpa jaringan, hapus versi lama), `ModStore.setSetting`, backend `RealKiboxBackend` (kartu game + status/versi/update mod, toggle per space, renderer setting generik toggle/angka/opsi, unduh/perbarui/hapus, catatan aksi), panel `ModPanel` sudah tersambung. Unit test `ModIndexTest`, `ModPackageManagerTest`, `ModStoreTest`; CI `52892962050` hijau (Test + Build + APK release). 2.9 tes manual menunggu perangkat operator. |
| 2026-12-31 | Bugfix/UI | Log zip `31_12-10-37-15_854.zip` menunjukkan mod Boku terpasang tapi menu tidak muncul karena `ModHost` gagal di `aeeL.mods.Bootstrap.start` (`NoClassDefFoundError: kotlin/jvm/internal/Intrinsics`): APK R8 lama tidak membawa tipe `kotlin.*`, sedangkan `boku-1500.kmod` butuh 21 tipe runtime Kotlin. Fix: keep `kotlin.**` di `app/proguard-rules.pro` + catatan di `docs/MOD_PACKAGE.md`. Sekaligus perbaiki warning `BlackBoxCore.isRunningApplication` (salah cast `BActivityManagerService` ke `ActivityStack`) memakai `BProcessManagerService.getPackageProcessAsUser`, dan tambah ikon game di daftar beranda (`ListRow` dengan `ImageView` + `HomeScreen.iconFor` dari `PackageManager`, fallback `sym_def_app_icon`, cache per paket). Brief ikon aplikasi Kibox dibuat di `.kibox/briefs/kibox-icon-brief.zip` (berisi `BRIEF.md` + 4 referensi resource). Commit `6a35d5a`; CI `52895955800` hijau (Test + Build + Publish release); APK `ci-latest` 1.970.215 byte, sha256 `453f1310dce798f2b07d904ee1a8e198eb31f80ee822ed95d7b67d847f2d2556`, berisi 1.020 tipe `kotlin.*` termasuk seluruh 21 tipe yang dibutuhkan `boku-1500.kmod`, tanpa mod/microG dan hanya `lib/arm64-v8a/libkibox.so`. Warning GMS/PlayCore lain di log berasal dari microG yang belum dipasang (Fase 3). Verifikasi menu Boku, ikon beranda, dan hilangnya warning `isRunningApplication` di perangkat masuk 2.9. |
| 2026-12-31 | Ikon/UI | Hasil brief ikon Claude ditemukan di `Download/kibox-icon-deliverable.zip` (71.724 byte, sha256 `623859c78aff17eb84e6422888106e3b6c4eb7a480522dc3fc4d6f0bc0ecec14`), divalidasi dan diintegrasikan langsung dari `Download/` (tidak disalin ke workspace; salinan lama di `.kibox/briefs/` dihapus). Validasi: 18 PNG (app_icon/background/foreground × 6 density) sesuai dimensi, legacy/background opaque, foreground RGBA transparan, radius aman foreground maks 32,5 dp (batas 33 dp), XML adaptive sama dengan yang lama, tidak ada perubahan kode/manifest. Commit `98c1b37`; CI `52898070749` hijau; APK `ci-latest` 1.392.723 byte, sha256 `39c6aaed771c954a04aa59cf8466620a617ce19bc33721861fb6c1baaa1605e8`, tetap membawa 1.020 tipe `kotlin.*` tanpa mod/microG dan hanya `lib/arm64-v8a/libkibox.so`; ukuran turun karena aset ikon lama (~590 KB) diganti ikon baru yang jauh lebih kecil (18 ikon terverifikasi pixel-identik di APK). Brief UI/UX Maxxing untuk Claude dibuat di `.kibox/briefs/kibox-uiux-brief.zip` (30 file, sha256 `bca7da4f53ea45822e770e2571b744094cec2538d29a96f2a5220489bda65508`): berisi audit UI saat ini + resource, wajib komunikasi Bahasa Indonesia, diskusi terbuka sebelum membuat plan, dan konfirmasi plan sebelum implementasi. Tampilan ikon di perangkat tetap dicek di 2.9. |
| 2026-12-31 | Aturan | Catatan operator: deliverable dari Claude tidak disalin ke workspace, cukup tetap di folder `Download/`. Aturan ditambahkan ke `AGENTS.md` dan `PLAN.md`; salinan `kibox-icon-deliverable.zip` dan `kibox-ui-deliverable.zip` di `.kibox/briefs/` dihapus, file asli tetap di `Download/`. |
| 2026-12-31 | Komponen | Fase 3.1–3.4, 3.6 (otomatis), 3.7 selesai; 3.5 menunggu perangkat operator. Commit `8c62f5e` (hapus 3 proxy GMS inert `GmsProxy`/`GoogleAccountManagerProxy`/`AuthenticationProxy` + registrasinya di `HookManager`), `a1b0e41` (pin microG + `components/gms/build.patch` + `tools/package_component.py`/`test_package_component.py` + `update_mods_index.py` dukung `--component-dist` + `docs/COMPONENTS.md` + workflow `component.yml`, concurrency mirror dibagi dengan `publish.yml`), `a7aaa1d` (host `ComponentIndex`/`ComponentStore`/`ComponentPackageManager`, operasi komponen `BoxEngine`/`BlackBoxEngine`, wiring `RealKiboxBackend` + auto-ensure per space, string, unit test). CI `52905269453` (Build Kibox) hijau: Test + Build; APK `ci-latest` 1.413.891 byte sha256 `b299fab235a15527e4d21a59e972d200f80c1fa9c0c14841cdd49b9cced9857e`, hanya `lib/arm64-v8a/libkibox.so`, tanpa mod/microG. CI `52905269437` (Publish component microG) hijau: build source tag `v0.3.19.252432` (commit pin cocok, versi terhitung `0.3.19.252432`/`252432038`) dengan patch arm64-only + buang scanner ML Kit/runtime peta, re-sign BOKU, hasil `.kzip` 21.986.706 byte (<30 MB) sha256 `69c331d2bce7e54ccc94ed82b36389f6373a71d6729d32f79c4734c1d08ef986`; APK dalam komponen 25.623.669 byte sha256 `2dc874d53c9cbbccbfcaee224675cff41f1947bc7eacb8761631de4232916a49`, hanya `lib/arm64-v8a/libcronet.102.0.5005.125.so` + `libconscrypt_gmscore_jni.so`, berisi `LICENSE`, `LICENSES/*.txt`, `NOTICE`; mirror publik `mods.json` kini punya entri `gms` + `packages/gms-252432038.kzip`. CI `52905269650` (Publish mods) hijau sesudahnya dan mempertahankan entri komponen. Brief UI/UX Maxxing masih menunggu hasil Claude. |
| 2026-12-31 | Komponen/Play Games | Menindaklanjuti tes manual operator (tidak ada tempat login Google; Play Games belum berfungsi). Commit `5afc96f`: (1) host menambah `ComponentAccounts` (`gms`/`com.google.android.gms`, `LoginActivity`, `MainSettingsActivity` + `x-gms-settings://accounts`), `BoxEngine.startComponentActivity` diimplementasikan `BlackBoxEngine` via `resolveActivity` + `BlackBoxCore.startActivity(intent, spaceId)`, `RealKiboxBackend.loginComponent/openComponentAccounts` (stop guest lain dulu, cek space/komponen terpasang), tombol **Login Google**/**Akun** + hint di layar Komponen, string, unit test `ComponentAccountsTest`; (2) `components/gms/playgames.patch` (16 file, +669/-82) backport PR microG #4063/#4064/#4065/#3898/#4008 (dialog buat profil Play Games, reset profil cache saat 404/401, lupa akun terhapus, cloud save/snapshot + resolusi konflik, leaderboard + submit skor, timeout request 10 s) + `pin.json` upstreamTag `v0.3.19.252432` / build tag `v0.3.20.252432` / versi `0.3.20.252432` (`252432040`); workflow komponen clone `upstreamTag`, verifikasi commit `998388eb`, apply `build.patch` + `playgames.patch`, commit identitas CI, tag build, cek log versi; packaging/NOTICE/docs/test disesuaikan. Verifikasi lokal: `test_package_component.py` + `test_package_mods.py` lulus, `git diff --check` bersih, apply gabungan kedua patch bersih di atas `998388eb`. CI `52914405527` (Publish component microG) hijau: log `Starting build for GMS version 0.3.20.252432 (252432040)`, `.kzip` `gms-252432040.kzip` 22.003.818 byte sha256 `f7317007ee7796d39bf31e5c9675804b3beec2b32a3048dfecab2d8c3291a65e` (<30 MB), APK di dalam 25.644.149 byte sha256 `6f546278a12aaed8877d70924e84ab2bfc6889defc410016d8df58de7a647bd0` (hanya lib arm64 cronet+conscrypt, signature `KIBOX.SF/RSA`), `NOTICE` mencantumkan upstream/build tag, mirror `mods.json` entri `gms` versi `252432040` + `packages/gms-252432040.kzip`; upload artifact kena kuota storage (continue-on-error, tidak memblokir). CI `52914405607` (Build Kibox) hijau: Test + Build; APK `ci-latest` 1.421.171 byte sha256 `1aea2316de7cced7955104c5b053388f3db620994b2af13c16df8e1daacc2523` tanpa mod/microG, hanya `lib/arm64-v8a/libkibox.so`, disalin ke `.kibox/artifacts/Kibox-1.0.apk`. 3.5 menunggu tes ulang operator: pasang/perbarui microG, tekan Login Google/Akun, login Play Games di Boku & SWL. |
| 2026-12-31 | Bugfix/Login microG | Log crash operator `31_12-13-36-20_641.zip` (RMX3506, SDK 30) dianalisis: (1) `java.lang.SecurityException: UID [10003] is not related to packageName [com.google.android.gms] (seems to be aeeL.kibox)` dari `DroidGuardServiceBroker.getService` → `PackageUtils.getAndCheckPackage` karena `BActivityManagerService.getRunningAppProcesses` mengembalikan `pkgList` proses host `aeeL.kibox`; (2) `ClassNotFoundException: org.microg.gms.ui.SettingsActivity` setelah `:ui` restart karena cabang cold-start `HCallbackProxy.handleLaunchActivity` mengganti target intent dengan launcher intent (activity-alias `SettingsActivity`) padahal `ActivityInfo` tetap `MainSettingsActivity`. Fix commit `8f8f360`: (a) `getRunningAppProcesses` mengisi `uid = processRecord.buid` dan `pkgList = [processRecord.info.packageName]` untuk proses guest; (b) cold-start mempertahankan `stubRecord.mTarget` asli. Tidak ada perubahan microG/kontrak komponen (`gms-252432040.kzip` tetap). Verifikasi: `git diff --check` bersih; CI `52918397854` (Build Kibox) hijau (Test + Build); APK `ci-latest` 1.421.167 byte sha256 `550371f479d7244ea626c92e8eb4168e781ee1c91f246ed7455ca3495893b35a`, hanya `lib/arm64-v8a/libkibox.so`, tanpa microG/mod, disalin ke `.kibox/artifacts/Kibox-1.0.apk`. CI docs-only `52919125038` (commit `aa0da87`) hijau; rebuild hanya mengubah `META-INF/version-control-info.textproto` (`classes.dex` sha256 awal `970b893a055e47cb…` identik, aset `ci-latest` sha256 `3e14d14f638bd905a25381410a5985fee9590854d716c19df32bc99f07219c4c` disalin ke `.kibox/artifacts/Kibox-1.0.apk`); rebuild docs berikutnya bisa mengubah sha yang sama. 3.5 menunggu operator pasang APK `ci-latest` ini lalu ulang tes login Google/Play Games. |
| 2026-12-31 | UI/UX | Hasil brief UI/UX Maxxing Claude ditemukan di `Download/kibox-ui-deliverable (1).zip` (39.204 byte, sha256 `2b48311aab15f90365d3f70a68d7571eb1514a043e494b43504bc3aa809fb932`, file terbaru di folder Download) dan diintegrasikan langsung dari `Download/` tanpa menyalin deliverable ke workspace. File yang disalin: 7 file UI diubah (`LauncherActivity`, `HomeScreen`, `GameScreen`, `ModPanel`, `ComponentsScreen`, `Dialogs`, `KiboxUi`), 2 file UI baru (`UiLogic.kt`, `Visuals.kt`), 4 layout diubah, 7 resource baru (`strings_ui.xml`, `bg_button_primary`, `bg_item`, `bg_outline`, `fg_card`, `ic_back`, `ic_refresh`), dan unit test `UiLogicTest`; kontrak, manifest, Gradle, backend, ikon, dan dependency tidak berubah. Karena deliverable dibuat dari brief sebelum fitur login microG ada, `ComponentsScreen` diadaptasi agar tombol **Login Google**/**Akun** per ruang dan hint login tetap tersedia, konfirmasi copot memakai mode merah, dan baris instalasi memakai gaya baru. Verifikasi: `git diff --check` bersih; commit `f3450ef`; CI `52951397788` (Build Kibox) hijau (Test termasuk `UiLogicTest` + Build + Publish release; upload artifact hanya peringatan kuota storage). APK `ci-latest` 1.455.532 byte sha256 `7b1f4b45a4651898e1c0ac4f5ef2288eeaee3ca6ca82163b35d5833040d34458` ditandatangani sertifikat Kibox, hanya `lib/arm64-v8a/libkibox.so`, tanpa mod/microG, membawa 1.060 tipe `kotlin.*` termasuk `kotlin.jvm.internal.Intrinsics`; disalin ke `.kibox/artifacts/Kibox-1.0.apk` + `.sha256`. CI docs-only `52953670970` (commit `b380c19`) hijau dan membangun ulang `ci-latest`; perbedaan hanya `META-INF/version-control-info.textproto` (`classes.dex` sha256 `a32f1d4c990d96c06c7384cf5c8464b4014ea64c20b195c65a5136fc41578f2e`, `libkibox.so`, `resources.arsc`, dan manifest identik), aset `ci-latest` sha256 `74ff9741a01a988a55e8f044581786976bef676940c604584c8de3ad5305c8f7` disalin ke `.kibox/artifacts/Kibox-1.0.apk`; rebuild docs berikutnya bisa mengubah sha yang sama. Belum: build Gradle/lint lokal (aturan CI-only), uji tampilan perangkat/emulator dan checklist manual deliverable (HP kecil, landscape, tablet, notch, TalkBack, font 130%, animasi mati, rotasi saat unduhan/loader). |
| 2026-12-31 | Bugfix/microG+Play Games | Menindaklanjuti log operator `31_12-15-00-46_644.zip` (RMX3506, SDK 30): (1) crash detail akun `AccountDetailsFragment.onStart` → `ContextCompat.registerReceiver` → `PermissionChecker.checkSelfPermission("com.google.android.gms.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION")`; fix `IActivityManagerProxy.checkPermission` + `IPackageManagerProxy.checkPermission/checkSelfPermission` meng-grant permission dinamis guest, manifest microG via `build.patch` mendeklarasikan permission + uses-permission; (2) Play Games gagal `SERVICE_INVALID`/bind ke GMS asli: `IActivityManagerProxy.GetContentProvider` kini mencoba provider guest (`resolveContentProvider`) dulu untuk authority GMS sebelum fallback host; fake `com.android.vending` menyalin `signatures`/`signingInfo` Play Store host (fallback GMS host); `BProcessManagerService.getProcessesAsUser` + `BActivityManagerService.getRunningAppProcesses` mengembalikan semua proses guest satu space agar `PackageUtils` menemukan package pemanggil. `AGENTS.md` ditambah aturan mutlak ringkas (langsung edit, solusi minimal, asumsi sederhana, satu perintah verifikasi). Verifikasi lokal `test_package_component.py` + `git diff --check` + `git apply --check` hunk manifest lulus. Commit `7d8d44c`; CI `52971548433` (Publish component microG) hijau: versi `0.3.21.252432` (`252432042`), `gms-252432042.kzip` 22.003.680 byte sha256 `7ecd04bc74d422dd4aa7cb6a26eb576d9e6a4945707ea3671d55ceca57aa7011` (APK dalam 25.644.149 byte sha256 `e22c2847a57b99abf99e6006a0e45be6daae65333c424da585f1f2ba51737431`), mirror `mods.json` entri `gms` versi `252432042`; CI `52971548456` (Build Kibox) hijau: Test + Build + Publish release, APK `ci-latest` 1.455.880 byte sha256 `2739d1edd6a11385ff5fe2ef40b42a5a4e11867e8a114bba1a59d8fdffccb1eb`, tanpa mod/microG, hanya `lib/arm64-v8a/libkibox.so`; disalin ke `.kibox/artifacts/Kibox-1.0.apk` (+ `.sha256`) dan `.kibox/artifacts/gms-252432042.kzip`; rebuild docs-only berikutnya hanya dapat mengubah `META-INF/version-control-info.textproto` sehingga sha APK dapat berbeda. 3.5 menunggu tes operator (pasang/perbarui microG `gms-252432042.kzip`, pasang APK `ci-latest`, cek detail akun, Login Google, Play Games Boku & SWL). |
| 2027-01-01 | Bugfix/Play Store recursion | Log terbaru `01_01-06-21-18_802.zip` (RMX3506, SDK 30) menunjukkan 3 crash `StackOverflowError` (microG `:ui`, SWL `ScionFrontendApi` + `GoogleApiHandler`) dari rekursi tak terbatas `IPackageManagerProxy.GetPackageInfo` → `createFakeGooglePlayServicesPackageInfo` → `ApplicationPackageManager.getPackageInfo("com.android.vending")` → `$Proxy35.getPackageInfo` → hook yang sama (fix signature commit `7d8d44c` memanggil PackageManager host lewat jalur yang ter-hook). Fix commit `e15ba92`: signature diambil dengan memanggil `method.invoke(who, ...)` langsung ke `IPackageManager` asli (bypass proxy) dengan flag `GET_SIGNING_CERTIFICATES|GET_SIGNATURES` (fallback `com.google.android.gms`), tanpa memanggil `PackageManager` host; komponen microG `gms-252432042.kzip` tidak berubah. Verifikasi lokal `git diff --check` + `test_package_component.py` lulus. CI `53055172317` (Build Kibox) gagal sebelum runner mulai karena billing GitHub Actions (`recent account payments have failed or your spending limit needs to be increased`); operator mengubah repo `aeeL211/kibox` menjadi publik agar CI gratis, lalu rerun workflow `53055230664` hijau (Test + Build + Publish release; commit `7779414`). APK `ci-latest` 1.456.084 byte sha256 `6f5002ae57030e05c34f0b4c929953f86e90b7b93d1186aafb481da03d38e8b8`, tanpa mod/microG, hanya `lib/arm64-v8a/libkibox.so`, disalin ke `.kibox/artifacts/Kibox-1.0.apk` (+ `.sha256`); komponen `gms-252432042.kzip` tidak berubah. Rebuild docs-only berikutnya hanya dapat mengubah `META-INF/version-control-info.textproto` sehingga sha APK dapat berbeda. 3.5 menunggu tes perangkat operator dengan APK baru. |
| 2027-01-01 | Bugfix/Play Games | Log terbaru `01_01-06-51-34_055.zip` (RMX3506, SDK 30) dianalisis: (1) crash `aeeL.kibox:p2` PID 27664 `DeadSystemException` didahului `FAILED BINDER TRANSACTION (parcel size = 312)` dan `handleApplicationCrash` gagal `DeadObjectException: Transaction failed on small parcel; remote process probably died`; `DeadSystemException` adalah akibat `system_server` Android mati/restart (bukan stack Kibox), p2 lalu restart sebagai PID 27821 dan berjalan normal, tidak ada perubahan kode untuk crash ini; (2) loop Play Games: microG `GamesConnectService.signIn` membuat PendingIntent activity ke `GamesSignInActivity`, hook `IActivityManagerProxy.GetIntentSender` membungkusnya menjadi `ProxyPendingActivity$P1`; `ProxyPendingActivity` langsung `finish()` lalu `startActivity` dengan `FLAG_ACTIVITY_NEW_TASK` sehingga `ActivityStack` tidak menemukan `resultTo` (token ProxyPendingActivity tidak terdaftar), `GamesSignInActivity` early-finish karena `callingActivity` fallback ke host `aeeL.kibox`, `GamesResolutionActivity` menerima RESULT_CANCELED (`Resolution attempt was canceled`), dan sign-in diulang. Fix commit `1369837`: `PendingIntentRecord.targetIntent` menyimpan Intent asli guest; `IBActivityManagerService.getIntentSender(...)` menerima target Intent + method `getIntentSenderIntent`, `IActivityManagerProxy.GetIntentSender` menyimpannya, dan hook baru `ActivityManagerCommonProxy.StartActivityIntentSender` (hanya proses guest) mengarahkan `startActivityIntentSender` untuk IntentSender buatan guest ke `startActivityAms` dengan `resultTo`/`requestCode` asli sehingga `GamesSignInActivity` mendapat `callingActivity` package game dan hasil `RESULT_OK` kembali ke `GamesResolutionActivity`; PendingIntent non-guest/sistem tetap lewat jalur lama. Verifikasi lokal `git diff --check` bersih; CI `53059984410` (Build Kibox) hijau (Test + Build + Publish release); APK `ci-latest` 1.456.288 byte sha256 `9ee94059b46b12d8102dadbd4dcbcb586da9919f304a7b657606eba840b25f6f`, tanpa mod/microG, hanya `lib/arm64-v8a/libkibox.so`, disalin ke `.kibox/artifacts/Kibox-1.0.apk` (+ `.sha256`); komponen `gms-252432042.kzip` tidak berubah. 3.5 menunggu tes perangkat operator: pasang APK baru, ulang Play Games (layar login Play Games harus terbuka dan hasil login kembali ke game tanpa loop cancel). |
| 2027-01-01 | Bugfix/overlay+binder | Log `01_01-07-25-17_338.zip` (RMX3506, SDK 30) dianalisis untuk popup Play Games dan 2 masalah minor: (1) 7/7 `AccountPromptManager.show` gagal `BadTokenException` type 2038 karena host belum punya izin overlay; fix `app/src/main/AndroidManifest.xml` menambah `<uses-permission android:name="android.permission.SYSTEM_ALERT_WINDOW" />` (operator perlu mengaktifkan **Display over other apps** untuk Kibox; `IWindowSessionProxy.AddToDisplay` sudah menulis `lp.packageName = hostPkg`); (2) 41× `BlackManager: RemoteException in getApplicationInfo` (parcel request 200 byte, reply `ApplicationInfo` membawa 383 meta-data microG ~119 KB) dan 2× `acquireContentProviderClient` gagal `FAILED BINDER TRANSACTION` (parcel 119636 byte) saat buffer binder proses guest p1 sempit: `BPackageManager.getApplicationInfo` kini mengulang panggilan tanpa `GET_META_DATA` bila gagal (reply kecil, fallback tetap ada), dan `BActivityManagerService.acquireContentProviderClient` hanya mengirim `ProviderInfo` berisi `authority` ke guest karena `BActivityThread.acquireContentProviderClient` hanya memakai field itu. Verifikasi lokal `git diff --check` bersih; CI `53065907779` (Build Kibox) hijau (Test + Build + Publish release); APK `ci-latest` 1.456.428 byte sha256 `1502af44490eb83e0509a598f79de5ccbea9d0f5508facd4a91c4fde1e814a3a`, tanpa mod/microG, hanya `lib/arm64-v8a/libkibox.so`, disalin ke `.kibox/artifacts/Kibox-1.0.apk` (+ `.sha256`); komponen `gms-252432042.kzip` tidak berubah. 3.5 menunggu tes perangkat operator dengan APK baru dan izin overlay aktif. |
| 2027-01-01 | Mod BBR2 | Sumber mod BBR2 untuk `com.vectorunit.cobalt.googleplay` (build 506) disiapkan: UI/UX Kotlin disalin dari Boku (fitur 100–110, default nonaktif), native 7 hook (`profileStat`/`globalStat`/`verifyPurchase`/`isDriverUnlocked`/`isVehicleUnlocked`/`driverSkinUnlocked`/`vehicleSkinUnlocked`) dengan cek prologue dan fallback vanilla, `flushPending` hanya menulis profil aktif, alias mata uang (`Gems`/`PC`/`PremiumCurrency`, `SC`/`StandardCurrency`) hanya ditulis bila key sudah ada, free IAP lewat `6b5aa8`+`6b655c` saat `vm[88]` bit0 aktif. Host: `AssetManagerHook` memblokir `audience_network.dex` root juga (Boku). Dokumentasi `docs/ADDING_GAME.md` dan `docs/BBR2_HOOKS.md` ditulis/diperbarui. Verifikasi lokal `python3 tools/test_package_mods.py` lulus (`bbr2-100.kmod` terbentuk, self-check packaging lulus). Belum: build CI, commit/push, dan tes perangkat; ceklis 4.1–4.4 belum dicentang. |
| 2027-01-01 | Mod BBR2/CI | Commit `00a6ff1` di-push ke `main`. CI `53129493084` (Publish mods) hijau: `:mods:bbr2:assembleRelease` + packaging lulus, `bbr2-100.kmod` 263.834 byte sha256 `743f61d067649210d370977b721384e291eec58b31ef8fb1e973cde10dcd5722`; mirror `aeeL211/kibox-mods` commit `54d978d` menambah `packages/bbr2-100.kmod` + entri `mods.json`. CI `53129492996` (Build Kibox) hijau (Test + Build + Publish release): APK `ci-latest` 1.456.552 byte sha256 `19caa0563b2650793282d89a59101f83df55fc3ccba260c556172b1a44d008b9`, tanpa mod/microG, hanya `lib/arm64-v8a/libkibox.so`; disalin ke `.kibox/artifacts/Kibox-1.0.apk` (+ `.sha256`). Ceklis 4.1, 4.3, 4.4 dicentang; 4.2 sebagian (GameInfo + `GameCatalogTest` lulus CI, tes clone + jalan vanilla di perangkat belum). Tes perangkat BBR2 dan verifikasi build/device Boku (anti `audience_network.dex`) belum. Rebuild docs-only berikutnya hanya dapat mengubah `META-INF/version-control-info.textproto` sehingga sha APK dapat berbeda. |
| 2027-01-01 | Bugfix/BBR2 crash | Log operator `01-01 18:13` (RMX3506, API 30) menunjukkan BBR2 crash `NoClassDefFoundError: androidx.datastore.core.SharedCounter` pada `Firebase-Background-Thread`, disebabkan `UnsatisfiedLinkError: KIBOX blocked native library .../libdatastore_shared_counter.so`. Fix commit `5ce6e93`: hapus `libdatastore_shared_counter.so` dari `kBlockedLibraries` di `NativeLibraryHook.cpp` (blokir `libcrashlytics*.so` tetap); DataStore SharedCounter gagal inisialisasi kelas bila library-nya diblokir. Verifikasi lokal `git diff --check` bersih; CI `53130650541` (Build Kibox) hijau (Test + Build + Publish release); APK `ci-latest` 1.456.548 byte sha256 `9f2e054ff0348639780127d472ad142255867df610f993dc657b32be0dc79ba3`, tanpa mod/microG, hanya `lib/arm64-v8a/libkibox.so`; disalin ke `.kibox/artifacts/Kibox-1.0.apk` (+ `.sha256`). Menunggu tes operator ulang BBR2 (game load + menu). |
| 2027-01-01 | Auto-hapus package lama + aturan docs | Permintaan operator: auto hapus package lama bila package baru sudah terinstal lebih dari 2 hari, dan update docs tidak perlu menunggu CI. Implementasi: `PackageCleanup.kt` (`OLD_PACKAGE_RETENTION_MS` 2 hari, `pruneOldArchives`) dipanggil dari `restoreCached` `ModPackageManager` dan `ComponentPackageManager` saat start; menghapus arsip `.kmod`/`.kzip` versi lebih lama di cache utama dan mirror setelah direktori versi aktif berumur >2 hari, sedangkan arsip versi aktif dan versi lebih baru dipertahankan. Unit test `prunesOldCachedArchivesAfterTwoDays` ditambah di `ModPackageManagerTest` dan `ComponentPackageManagerTest`; `AGENTS.md` ditambah aturan docs-only tidak menunggu CI (salinan root `.kibox/AGENTS.md` disinkronkan); `docs/MOD_PACKAGE.md` dan `docs/COMPONENTS.md` diperbarui. Verifikasi lokal `git diff --check` bersih. Commit `f43e129`; CI `53131425942` gagal di Test karena direktori cache package belum dibuat di test (`FileNotFoundException`), diperbaiki di commit `2912b61`; CI `53131651700` hijau (Test + Build + Publish release). APK `ci-latest` 1.457.292 byte sha256 `8feb9d1d7eed8451f7c90be16085e4686c502a9a7521b3685ee74120aff170e0` disalin ke `.kibox/artifacts/Kibox-1.0.apk` (+ `.sha256`); sebelumnya artefak dari CI `53130927444` (commit `6f3820f`, sha256 `beab76dd6da19406f129ef0113c48e13bcac7ee8458e8ef114b71a9132362f71`) juga sudah disalin. Update docs-only (baris Progress Log ini) di-push tanpa menunggu CI sesuai aturan baru. |
| 2027-01-01 | Bugfix/BBR2 libs + cleanup Boku | Dua perbaikan untuk BBR2 setelah log operator `libmain.so base not found` + toast Boku `User_Name.txt`: (1) commit `9059dc8` `fix(blackbox): extract native libs from split APKs` — `NativeUtils.copyNativeLibs` menyalin `.so` dari base APK + `splitSourceDirs`/`splitPublicSourceDirs` ke `BEnvironment.getAppLibDir(pkg)`, `CopyExecutor` menyalin lib untuk semua paket termasuk `FLAG_SYSTEM`, `PackageManagerCompat.generateApplicationInfo` selalu men-set `nativeLibraryDir` ke app lib dir, `Settings.updatePackageLP` untuk clone lama `FLAG_SYSTEM` menyalin lib dalam try/catch terpisah (gagal copy tidak menghapus clone) dan memperbarui `nativeLibraryDir`; (2) commit `497b9e6` `refactor(bbr2): remove leftover Boku menu features` — hapus `toast.cpp`/`toast.h` (parser `Setting/User_Name.txt`, toast `MODS: Masuk sebagai`), helper JNI context/rootStorage/packageApplication yatim, `Player.kt`/`RoomController.kt`, `MenuGateway`/`NativeMenuGateway`/`Bridge.kt`/`menu setup.cpp`/`menu.cpp`/`menu.hpp` room/player/aura/kick/follow/visit/takeover/disband, `FeatureCatalog` row `PlayerList`/`LivePos` + ID world/refresh/free-cam, `FeatureExplanation` kamera bebas, `FeaturePreferences` special-case `FREE_CAM`, UI room/player/world/position/aura/kick + special slider 23/24, dan `IconPattern` menyisakan ikon yang dipakai fitur BBR2 100–110 + pengaturan/link (nama ikon Boku ikut dibersihkan). Verifikasi lokal `git diff --check` bersih + grep sisa simbol Boku bersih. CI `53134327674` (Build Kibox) hijau (Test + Build + Publish release) dan CI `53134327699` (Publish mods) hijau: `bbr2-100.kmod` baru 240.493 byte sha256 `61d799da756aca1e7f4764f023640de797d7f152a027661dc23eea503ef1b111` (isi tidak lagi memuat string/simbol `User_Name`/`Masuk sebagai`/`RoomController`), APK `ci-latest` 1.457.484 byte sha256 `4b564d26c1f1dba10c28e09299b330452a10df68db86bf4e518bd643e21fbfb1` disalin ke `.kibox/artifacts/Kibox-1.0.apk` (+ `.sha256`). Menunggu uji perangkat operator: clone lama BBR2 harus otomatis mendapat lib di `data/app/<pkg>/lib` saat engine start/launch, log `Hooks installed` > 0, tidak ada toast/error `User_Name.txt`, fitur 100–110 aktif. |
| 2027-01-01 | Fix BBR2 stats/unlock/iklan | Menindaklanjuti laporan operator fitur numerik tidak berefek dan unlock hanya visual (`1/sekian`): commit `ba76663` `fix(bbr2): apply canonical stats and real ownership flags`. Native: hook publish `0x7c623c` (prologue `fc1b0fe8`/`a9017bfd`) menerapkan ulang ownership + stat aktif tiap tick sebelum publisher asli; stat kanonik profil aktif (`*[0xe84ff0]`) SC/PC XOR mask `*[0xe85528]` di `profile+0x490..0x49c`/`+0x4a8..0x4b4`, XP/level `+0x468`/`+0x46c` lewat tabel threshold; getter hanya override sret; alias profil/global hanya ditulis bila key numerik sudah ada (`0x8cfa50` cek tipe), `XP`/`Level` get-or-create `0x8cff94`; tulis scalar `Coins`/`Gems` baru dihapus. Unlock nyata: patch flag `+57` driver/mobil (hanya `gate==0 && default==0`), skin `+78`/`+52` (parent tidak hidden, `gate==0 && default==0`), insert nama color/decal eligible (`+100`/`+98`) ke map owned `ctx+0x558` via `0x6db82c`/`0x6db9b0`, state machine mask 100..103 me-restore flag + erase nama via `0x6df030` saat mask berubah, tidak lagi menulis byte `UnlockAll` `ctx+264`. Free IAP tanpa gate `vm[88]` (record lookup `0x6b56ac` -> `Item`+token -> `0x6b5aa8`+`0x6b655c`, fallback vanilla). Fitur `111` matikan iklan default aktif (`disableAds{true}`, hook `0x7c50c0`/`0x7c5278`/`0x7c5460` -> `6b23c8`/`6b2450`), baris `CollapseAdd_111_Toggle_True_Matikan iklan`, parser `_True` + `loadBoolean` default saat save off. Level clamp 20 di `feature_registry.cpp`, input maksimum `2147483647` untuk fitur numerik non-level. Docs `docs/BBR2_HOOKS.md` diperbarui. Verifikasi lokal `git diff --check` bersih. CI `53146017962` (Build Kibox) hijau, APK `ci-latest` tetap 1.457.484 byte sha256 `4b564d26c1f1dba10c28e09299b330452a10df68db86bf4e518bd643e21fbfb1` (host tidak berubah); CI `53146017959` (Publish mods) hijau: `bbr2-100.kmod` 243.893 byte sha256 `1f091622a3caa89d7af2b1c629dd78578500be165d318ef344b2bd97f367d91e`, mirror `kibox-mods` commit `c840cf6`. Menunggu uji perangkat operator: semua fitur 100–111, counter koleksi terdata, iklan mati default, kirim `bbr2.log`. |
| 2027-01-01 | Brief M3E | Permintaan operator: brief perombakan total UI/UX Kibox ke style Material 3 Expressive yang smooth, fluid, beranimasi, dan imersif dengan custom view (tanpa Jetpack Compose), memakai UI/UX project K-Reader (`.kr`) sebagai referensi matang; desain diserahkan ke Claude. Brief dibuat di `.kibox/briefs/kibox-m3e-brief.zip` (623.577 byte, 113 file, sha256 `bbb8d0dc5aaee4cde91f5abd59d96ac600d75b6597bb7157a25d085ab650f0e0`): `BRIEF.md` berisi goal, konteks produk, cakupan layar/state yang harus dipertahankan, goal M3E smooth/fluid/imersif, aturan keras (custom view, tanpa Compose/dependency baru, kontrak `KiboxContract.kt` utuh termasuk login/akun, APK kecil, aksesibilitas, reduced motion, API minSdk 24), protokol kerja, deliverable/checklist; `contract/KiboxContract.kt`; referensi UI Kibox saat ini (12 file Kotlin, resource, `UiLogicTest`, manifest, `build.gradle`); referensi K-Reader (`core/`, `ui/`, screens terpilih, resource day/night, font Roboto Flex + lisensi, manifest/Gradle/README). Tidak ada perubahan kode aplikasi. |
| 2027-01-02 | Perbaikan mod BBR2 (8 isu) | Menindaklanjuti laporan operator: commit `b819de4` `fix(bbr2): repair deco crash, free IAP, decals, powerups and XP`. (1) Crash unlock skin: operasi map dekorasi (insert/erase `6db82c`/`6db9b0`/`6df030`) memakai objek dekorasi `*[0xe85000]` (`deco+0x558`), bukan main context, dan dilewati bila `deco` null; (2) free IAP: intercept awal bridge Java `startPurchase` di `0x7be88c` (prologue dicek) yang langsung memberi item via `6b5aa8(self,item,"",0,1)` + `6b655c(self,"IAP_SUCCESS")` saat aktif, fallback ke original bila record tidak valid, hook verify `0x7c0514` tetap sebagai cadangan; (3) koin/gems: `writeCurrencyField` mempertahankan nilai `Initial` dan menulis selisih target ke `Earned`/`Spent` dengan bucket lain di-nol-kan; (4) set decals: menambah delta quantity semua decal hidden (`item[97]==1` di `*[0xe85548]+0x310..0x318`) lewat `6c1428`/`6c120c` pada main context tanpa mengurangi/menghapus saldo user, plus update teks fitur 107; (5) mobil Hot Wheels: bit 2 unlock kendaraan kini men-set `item[57]=1` untuk semua kendaraan tanpa guard `[59]/[60]`; (6) fitur 110 di-rename menjadi **Set powerup** (`SET_POWERUP`, field `powerUpItems`, `kSetPowerUp`) dan menulis field canonical power-up `node+0x5c` di list `profile+0x4c8`, dead key `ITEM_AMOUNT` dihapus; (7) XP dipetakan sebagai total kumulatif dari level 1 memakai threshold vector, yang ditulis ke stat `XP` adalah sisa XP level saat ini dan `Level` = level hasil; (8) `Matikan iklan` (111) dipindah ke section Ekonomi dan `Collapse_Tampilan` dihapus. Docs `docs/BBR2_HOOKS.md` diperbarui. Verifikasi lokal `git diff --check` bersih + `python3 tools/test_package_mods.py` self-check lulus. CI `53225579295` (Publish mods) hijau: `bbr2-100.kmod` 244.251 byte sha256 `d940be0b22efa53a3df5b105694bed69253cd1bce209e708b234f4383a5e640f`, mirror `kibox-mods` commit `d811a1a`. CI `53225579161` (Build Kibox) hijau; APK `ci-latest` 1.457.484 byte sha256 `0a11740c8712482e8560534ca68095baf34be6216ab531ec115a265b4a0be68b`. Menunggu uji perangkat operator untuk kedelapan perbaikan. |
| 2027-01-02 | Fix install mod `Package is larger than expected` | Laporan operator: install mod BBR2 gagal dengan error `Package is larger than expected`. Akar masalah: `bbr2-100.kmod` ditimpa di mirror saat update konten tanpa menaikkan `versionCode`, sehingga index `mods.json` lama di cache perangkat menunjuk ukuran/sha lama untuk URL yang sama; `ModPackageManager.downloadToTemp` berhenti saat byte unduhan melebihi `info.size`. Fix commit `52e746f`: `ModPackageManager.install` menerima callback `refreshInfo`, bila unduhan gagal (IOException) memuat ulang index fresh dan mencoba unduh sekali lagi dengan metadata baru sebelum menyerah; `RealKiboxBackend.installMod` meneruskan `loadFreshIndex()?.mods?.get(modId)`; unit test `retriesWithRefreshedIndexWhenPackageChanged` ditambahkan (server HTTP lokal, metadata basi lalu retry sukses). `bbr2` dinaikkan ke `versionCode 101`/`versionName 1.1` di `tools/package_mods.py` agar URL paket baru `bbr2-101.kmod` dan tidak menimpa file lama; self-check `tools/test_package_mods.py` disesuaikan. Verifikasi lokal `git diff --check` bersih + `python3 tools/test_package_mods.py` lulus. CI `53226517667` (Publish mods) hijau: `bbr2-101.kmod` 244.252 byte sha256 `d26d00e5ccf1688bcf83147d56c6e254097fa4013c5ee6bd17d7f0aecd3220e1`, mirror `kibox-mods` commit `eca34ca`. CI `53226517650` (Build Kibox) hijau (Test + Build + Publish release); APK `ci-latest` 1.458.908 byte sha256 `39aa7b83245edbc53364ce023ae2b5309ae1c0aa12b889cfc4f826591cc50e37`. Operator perlu pasang APK `ci-latest` baru lalu install ulang mod BBR2 (101). |
| 2027-01-02 | Sinkron artifact APK | `.kibox/artifacts/Kibox-1.0.apk` + `.sha256` diperbarui dari release `ci-latest` hasil CI hijau `53226929927` (Build Kibox, commit `c674e18`): 1.458.908 byte sha256 `3efd74840266d2b714c2c6f8979b52dd7bf2c54b86b35c3ad96ee9ad2eda221e` (sebelumnya masih APK lama 1.457.484 byte sha256 `4b564d26c1f1dba10c28e09299b330452a10df68db86bf4e518bd643e21fbfb1`). |
| 2027-01-02 | Update mod BBR2 (UI + 6 permintaan) | Update UI dari `ui-bbr2 (1).zip` (font `chewy.ttf` menggantikan `itim.ttf`, `Theme`/`Menu`/`MenuDialog`/`CategoryRail`/`HeaderButton` inset 3dp, dialog & rail baru) dan 6 permintaan operator: (1) Set decals (107) mengisi quantity delta positif di 8 vektor item modifikasi kendaraan (`0x2b0` colors, `0x310` decals, `0x340` wheels, `0x370` wheel parts, `0x3a0`, `0x3d0` attachments, `0x400` horns, `0x430`) tanpa filter `[97]`, ownership decal dipindah dari unlock skin mobil (103) ke fitur 107 (`applyDecalOwned`, erase via `0x6df030` saat off); (2) fitur 112 **Max level powerup** (`InputValue` maks 9999) menaikkan `node+0x58` di list `profile+0x4c8` tanpa menurunkan level lebih tinggi; (3) fitur 113 **Ganti semua chest termewah** (`Toggle`) hook `0x79f7d8` memaksa toolbox `"Star"` level `0x7fffffff` (clamp game `0x5a0618`); (4) isolasi fitur: XP (108)/Level (109) saling eksklusif, `gLastProgress` hanya update saat target > 0, `loadInt/loadLong/loadString` saat Simpan preferensi mati mengirim nilai 0, `resetNative()` dipanggil saat Simpan preferensi dimatikan; (5) perbaikan koin/gems: `writeCurrencyField` menulis `Initial = value` dan mengosongkan `Earned/Purchased/Spent` di SC (`profile+0x488`) dan PC (`profile+0x4a0`), `resetGlobalCurrencyCounters` mengosongkan `Game.StandardCurrency`/`Game.PremiumCurrency` `Earned/Purchased/Spent` agar sinkron HUD `0x6f81fc` konsisten, ledger hanya ditulis sekali per target berubah pada perubahan menu (bukan tiap publish tick), getter override koin/gems dihapus (hanya `Decals`); (6) aturan mutlak `AGENTS.md` + salinan root: bump `versionCode`/`versionName` tiap update mod dan jangan verifikasi ulang hasil subagent; versi mod BBR2 dinaikkan ke `102`/`1.2`. Docs `docs/BBR2_HOOKS.md` dan teks penjelasan 105/106 diperbarui. Verifikasi lokal `git diff --check` bersih + `python3 tools/test_package_mods.py` self-check lulus. CI `53233609282` (Publish mods) gagal kompilasi Kotlin `Unresolved reference 'INSET_DP'` di `HeaderButton.kt`, diperbaiki di commit `0588718`; CI `53233824979` (Publish mods) hijau: `bbr2-102.kmod` 219.076 byte sha256 `20919fd89d308af93f8777c547cda98ee0543e2945f80ebdb9e631e24fa9ac0a`, mirror `kibox-mods` commit `854fa54`. CI `53233824941` (Build Kibox) hijau (Test + Build + Publish release); APK `ci-latest` 1.458.908 byte sha256 `47b312b767fde6acfa6f7182b19f17cba05058ff79de4e9d44a8e88e5913139b` disalin ke `.kibox/artifacts/Kibox-1.0.apk` (+ `.sha256`). Menunggu uji perangkat operator untuk UI baru, fitur 100–113, saldo gems/coins setelah free IAP, dan chest termewah. |
| 2027-01-02 | BBR2 native-only + billing $1 + overlay | Tiga commit: `dec595b` fix(billing) semua item berbayar di semua game USD \$1.00 (`PRICE_MICROS=1000000`, `formattedPrice "$1.00"`, `priceCurrencyCode "USD"`); `61b0d05` fix(mods) hapus izin `SYSTEM_ALERT_WINDOW` dari Manifest host dan `MenuWindow` Boku menutup dialog + melepas menu dari window saat `onActivityPaused` sehingga ikon mengambang tidak tertinggal saat keluar Kibox; `4d5784f` feat(bbr2) mod BBR2 menjadi native-only (tanpa dex/UI/font/menu, settings lewat panel host `ModPanel` + input angka `Dialogs.number` dan file `kibox.mod.settings` yang di-polling 500 ms), fitur koin/gems/chest termewah dihapus, `max_powerup_level` menaikkan tiap powerup ke level maksimumnya via lookup biaya upgrade `0x5a4eb8`, `custom_design` menambah quantity 8 vektor item modifikasi kendaraan sesuai input user + ownership decal, free IAP/XP/level/unlock/ads dipertahankan; BBR2 naik ke `103`/`1.3`, docs `docs/BBR2_HOOKS.md`/`docs/ADDING_GAME.md` diperbarui. Verifikasi lokal `git diff --check` bersih + `python3 tools/test_package_mods.py` lulus. CI `53238553428` (Publish mods) hijau: `bbr2-103.kmod` 70.529 byte sha256 `e3535d4dde507f444c2dc205c0f3727d0fc269a5fc77ece5838624c39db71611`, mirror `kibox-mods` commit `e1b50a2`. CI `53238553437` (Build Kibox) hijau (Test + Build + Publish release); APK `ci-latest` 1.459.392 byte sha256 `446a4df695116d44d9a4146e52d7d792abb18939d3684d760dd2a435b201eb80` disalin ke `.kibox/artifacts/Kibox-1.0.apk` (+ `.sha256`). Catatan: settings runtime BBR2 dibaca saat launch game (perubahan live saat game berjalan belum memperbarui file runtime) dan log/crash handler native file BBR2 tidak lagi diinisialisasi dari Java. Menunggu uji perangkat operator. |
| 2027-01-02 | Fase 6 (microG global, data external, ZIP, kihook) | Commit `e575288` berisi: (1) data aplikasi guest pindah ke external `Android/data/aeeL.kibox/kibox/data/user` + `data/user_de` dengan migrasi salin-lalu-hapus aman dari internal, path host space 0 dilindungi dari salin/hapus/ekspor/impor; (2) cache paket hanya di `Android/data/aeeL.kibox/files/packages`, mirror `/storage/emulated/0/Kibox/packages` dibersihkan best-effort; (3) satu microG global untuk semua space dengan pref `component_<id>_enabled`, migrasi marker per-space, instal ke semua space + space baru, rekonsiliasi saat start/launch, nonaktif mencopot dari semua space; (4) ekspor/impor ZIP data game per space via SAF (`CreateDocument`/`OpenDocument`) format `manifest.json` + tree `data/`/`de/`/`external/`, validasi zip-slip/prefix/duplikat/path host, stop proses target, rollback penuh; (5) `third_party/shadowhook` diganti `third_party/kihook` (upstream ShadowHook 2.0.1 commit `6db881581301733d1a305d21f37b6596a3bf5912`), dibangun statis di `libkibox.so`, mod menautkan stub soname `libkibox.so`, checker `tools/check_kihook_upstream.py` + workflow mingguan `kihook-upstream.yml`, versi mod naik `boku 1600/1.6`, `swl 1200/1.2`, `bbr2 104/1.4`; docs `KIHOOK.md`/`MOD_PACKAGE.md`/`COMPONENTS.md`/`ADDING_GAME.md`/README diperbarui. Perbaikan lanjutan: `796aaee` membuat fixture `de` di `SpaceArchiveTest`; `a3bb47e` mencegah uninstall satu paket di space tambahan menghapus seluruh tree external/OBB space (dipakai saat disable microG). Verifikasi lokal: `git diff --check`, `python3 tools/test_check_kihook_upstream.py`, `python3 tools/check_kihook_upstream.py` (current), `python3 tools/test_package_mods.py`, `python3 tools/test_package_component.py` lulus. CI `53245343248` gagal di Test `SpaceArchiveTest` (fixture), diperbaiki; CI `53245553379` hijau; CI final `53245944121` (Build Kibox, commit `a3bb47e`) hijau Test + Build + Publish release: APK `ci-latest` 1.519.804 byte sha256 `7f1a9b11ef9b89f6300b139e93d1ae9216bbbb695f8bd4650b640c5fd830558a`, hanya `lib/arm64-v8a/libkibox.so` (161.072 byte) + `classes.dex`, tanpa mod/microG, disalin ke `.kibox/artifacts/Kibox-1.0.apk` (+ `.sha256`). CI `53245343255` (Publish mods, commit `e575288`) hijau: `boku-1600.kmod` 295.912 byte sha256 `9715a0deb3bb73670d1c7bc145ba930fedd063fc22200e1304a7e65d873d7061`, `swl-1200.kmod` 15.261 byte sha256 `4ceea1968bb7e9b15179922d9af42ca3579e23a8c0c2c3316d81df469b2b73d4`, `bbr2-104.kmod` 38.932 byte sha256 `d74deb76abdb610a097203c7956620fcd769a4f55e3c140f8098047c34426e4c`, mirror `aeeL211/kibox-mods` `mods.json` + paket terbarui. Workflow `kihook-upstream` dipicu manual (`53246264244`) hijau (pin current). Ceklis 6.1–6.5 dicentang; 6.6 verifikasi perangkat operator menunggu: data pindah ke external, microG aktif di semua space, ekspor/impor ZIP, dan mod hasil kihook tetap berfungsi. |
| 2027-01-02 | BBR2 skip tutorial 100% | Permintaan operator: toggle **Skip tutorial 100%** untuk mod BBR2. Commit `2dfd451` `feat(bbr2): add skip tutorial 100% toggle`: settings `skip_tutorial` (default off) di `tools/package_mods.py` + parser `main.cpp`/`feature_flags.h`; 10 hook onboarding di `hooks.cpp` (`0x4f7f48` IsFinished mengembalikan `{3,1}`, `0x4f835c` Trigger dengan byte sementara `+1136=1`, `0x5a245c`/`0x5a291c` refresh memaksa property `OnboardingFinished`, `0x5b6cec` StartTutorial mengembalikan null, `0x6ceb68` CompleteOnboarding `true` dan `0x6d0468` early-return tanpa menulis profil/event, `0x6d30a8` config filter mode sanitize, `0x76a2a4`/`0x76a8e0` config game fallback step `-1`) semuanya dengan cek prologue 2 word + fallback vanilla; field profil `+1136`/`+1140` hanya diubah sementara dan dipulihkan (tidak menulis save); `0x75de88` (achievement `F2P_ACH_11`) sengaja tidak di-hook. Versi mod BBR2 naik ke `105`/`1.5`; docs `docs/BBR2_HOOKS.md` diperbarui (tabel hook, bagian skip tutorial, setting key). Verifikasi lokal `python3 tools/test_package_mods.py` lulus (`package_mods self-check passed`) + `git diff --check` bersih. CI `53251045312` (Publish mods) hijau: `bbr2-105.kmod` 40.106 byte sha256 `acc924b75ace9c7fc1c831ebbdc3d1b329d6e9be7ef39122d4fb28cc02b9fecb`, mirror `kibox-mods` commit `e0192a0`; CI `53251045398` (Build Kibox) hijau (Test + Build + Publish release). Belum: verifikasi perangkat operator (profil baru dengan toggle on, toggle on/off, save/reload, file profil tetap memuat `OnboardingFinished`/`OnboardingStep` lama saat skip aktif, fallback config `-1` dan cabang callback `Complete`). |
| 2027-01-02 | Audit & perampingan repo | Audit penuh repo + refresh toolchain host di commit `9cfb02d`: Gradle 9.9.2→9.9.4, AGP 9.5.2→9.5.3, core-ktx 1.19.1→1.20.0, activity-ktx 1.13.0→1.13.1, org.json test 20240303→20261213 (alias katalog `org-json`), setup-gradle v6.4.1→v6.5.0; Kotlin 2.5.0 sempat dicoba lalu dikembalikan ke 2.4.21 di commit `b356774` karena d8 build-tools 36.0.0 hanya mendukung metadata Kotlin sampai 2.4.0 (peringatan `malformed kotlin.metadata()`) dan mengubah bytecode paket mod. CI `build.yml` kini menjalankan `:mods:api:lintRelease` + `:app:lintRelease` di step `Test and lint`; `app/build.gradle` mematikan `ExpiredTargetSdkVersion` (targetSdk 28 dipin); `publish.yml` memicu perubahan `tools/test_package_mods.py` dan menjalankan self-check sebelum build. Hapus 28 string, 1 color, 5 dimens tidak terpakai; perbaiki komentar usang dan klaim repo private / path brief lama di docs. Karena toolchain baru menghasilkan ulang paket dengan byte berbeda pada versionCode lama, versi `boku` dinaikkan ke `1601/1.7` dan `swl` ke `1201/1.3` (commit `b356774`); paket lama `boku-1600`/`swl-1200`/`bbr2-104` di mirror dipulihkan ke byte asli agar index cache lama tetap cocok, sedangkan `bbr2-105` tidak berubah. Verifikasi lokal `python3 tools/test_package_mods.py` lulus. CI `53253088951` (Publish mods) hijau: `boku-1601.kmod` 295.911 B sha256 `ec59e28aecc9aa4a23a0eb08b630e3cd6f09349733d955206923a78d5bc56b17`, `swl-1201.kmod` 15.265 B sha256 `517963c60cc97d8b79f92b6c4d4c9fab4b3b4ad322ef6535ef196c6178264d18`, `bbr2-105.kmod` 40.106 B sha256 `acc924b75ace9c7fc1c831ebbdc3d1b329d6e9be7ef39122d4fb28cc02b9fecb`, mirror `kibox-mods` commit `5f10f8c`. CI `53253088899` (Build Kibox) hijau: `:mods:api:testDebugUnitTest`, `:app:testDebugUnitTest`, `:mods:api:lintRelease`, `:app:lintRelease`, `:app:assembleRelease`; APK `ci-latest` 1.508.712 byte sha256 `621d07e7f8147b954a06d5c3876401dd19d7f7c576f57dfe5026e5f36dc8473d`, disalin ke `.kibox/artifacts/Kibox-1.0.apk` (+ `.sha256`). Brief handover Compose + Material 3 Expressive: `CLAUDE_UI_UX_BRIEF.md` (ringkasan di repo) + `/storage/emulated/0/Download/CLAUDE_UI_UX_BRIEF.zip` (126 entri: brief A–E + 125 file referensi host/mod-api/resource/test/docs/Gradle/CI/package_mods + `BRIEF_FILES.sha256`); tidak ada perubahan UI, migrasi Compose, atau dependency Compose di sesi ini. Verifikasi perangkat operator (1.10, 2.9, 3.5, 6.6) dan checklist manual UI tetap menunggu. |
| 2027-01-02 | BBR2 helper pencari alamat pasca-update | BBR2 memakai engine C++ in-house stripped, bukan Unity/IL2CPP, jadi alamat hook harus di-derive ulang tiap update game. Tambah `tools/find_bbr2_addresses.py` (stdlib Python: parser ELF64, FDE `.eh_frame_hdr`, signature AArch64 ternormalisasi + call/caller hint, fallback anchor string, resolusi global `ADRP`+`ADD`, stub PLT `_ZdlPvm`), manifest build 506 `tools/bbr2_targets.json` (37 fungsi, 11 anchor helper, 5 global, 1 PLT), self-test `tools/test_find_bbr2_addresses.py`, dan panduan di `docs/BBR2_HOOKS.md`. Verifikasi lokal: `python3 tools/test_find_bbr2_addresses.py` lulus; `python3 tools/find_bbr2_addresses.py` pada `libmain.so` build 506 exit 0 dan semua alamat/prologue cocok dengan konstanta `hooks.cpp`; `git diff --check` bersih. CI `53253970670` (Build Kibox, commit `6bd11d9`) hijau (Test + Build + Publish release); Publish mods tidak terpicu karena tidak ada perubahan mod/paket. |
| 2027-01-02 | BBR2 skip tutorial persist + ability/powerup | Commit `5b92813`: `skip_tutorial` kini menulis permanen `profile+1136=1` lewat jalur asli `CompleteOnboarding` (`0x6ceb68`, memicu `OnOnboardingFinished` sekali) dan tidak lagi memakai byte transient untuk `+1136`; `flushPending`/`publishStats` ikut menulis profil aktif. Tambah 3 fitur: `unlimited_ability` hook gate `0x67e834` (restore uses ter-XOR `self+0xc8` dengan key `*[bias+0xe85528]`, isi 2 bila nol) dan hook decrement `0x661234` (restore `AbilityState+0x18c`); `ability_no_cooldown` set elapsed `self+0xb8` = threshold `self+0xb4` dan cooldown `self+0xbc` = 0 sebelum gate; `powerup_no_cooldown` hook `0x67e424` untuk racer manusia (`0x6585b4 >= 0`) set slot elapsed `B+0x28` = threshold `B+0x24` dan lockout `B+0x2c` = 0 tanpa mengubah sisa uses. Semua hook cek prologue dan fallback vanilla saat toggle off; schema 15 setting + test packaging diperbarui, versi mod naik ke `106`/`1.6`, `docs/BBR2_HOOKS.md` + `tools/bbr2_targets.json` diperbarui. Verifikasi lokal `python3 tools/test_package_mods.py` lulus + `git diff --check` bersih; CI `53276803500` (Publish mods) hijau: `bbr2-106.kmod` 40.869 byte sha256 `59ca5898cc5d09329049ee0301f8b544414416ddabf24456b808e429b90c4799`, mirror `kibox-mods` commit `bdfad47`. Menunggu uji perangkat operator untuk persistensi tutorial dan 3 fitur baru. |
| 2027-01-02 | Fix keyboard layar microG | Commit `4d2cf4c`: `AppInstrumentation` tidak lagi memanggil `ActivityCompat.applyFullscreen` untuk activity paket layanan Google (`GmsCore.isGoogleService`, mencakup microG Login/Settings); layar form memakai system bars/IME normal, game tetap fullscreen. Verifikasi lokal `git diff --check` bersih; CI `53285580460` (Build Kibox) hijau setelah rerun (kegagalan awal file AIDL generated terpotong, bukan perubahan kode). Menunggu uji perangkat operator. |
| 2027-01-02 | BBR2 local-player guard + tutorial races | Commit `3972cd9`: guard `unlimited_ability`/`ability_no_cooldown`/`powerup_no_cooldown` dan restore `AbilityState+0x18c` memakai `isLocalPlayerRacer` (`0x6a47e8() == racer`, cek prologue `0xa9bb7bfd`/`0xa90167fa`, hanya dipanggil saat toggle aktif), sehingga NPC/AI tidak tersentuh; cooldown ability/powerup di-clear sebelum dan sesudah original; `tools/bbr2_targets.json` ganti `kHumanPlayerIndex` → `kLocalPlayerRacer`. `skip_tutorial`: builder `0x76a2a4`/`0x76a8e0` menjalankan onboarding dengan step transient `-1` lalu memangkas vektor config `+0x400` (elemen `0x210`, dtor `0x681aa0`) ke entry base agar 3 forced tutorial race hilang; Tutorial tidak lagi redirect mentah ke builder onboarding. Versi `107`/`1.7`, `docs/BBR2_HOOKS.md` diperbarui. Verifikasi lokal `python3 tools/test_package_mods.py` lulus + `git diff --check` bersih; CI `53286272608` (Publish mods) hijau: `bbr2-107.kmod` 41.143 byte sha256 `59d63386f96b31cf01b597fd13bc6afd3af306506377e986b7cb4194f9d80dc6`, mirror `kibox-mods` commit `aa88c53`; CI `53286272766` (Build Kibox) hijau. Menunggu uji perangkat operator. |
| 2027-01-02 | Harga IAP real (ditunda) | Investigasi bug harga item IAP; respons `FakeInAppBillingService` saat ini USD $1.00 untuk semua SKU (`dec595b`). Jalur Play Store v3 (`getSkuDetails`, tx 2) dan v5 (`queryProductDetails`, tx 901) sama-sama berakhir di `xsq.i` → `wsi.t` yang memvalidasi `getPackagesForUid(Binder.getCallingUid())`, sehingga package guest ditolak dari UID host `aeeL.kibox` (log `"Package name %s does not match UID %d"`). `BillingService` (`IBillingService`) dilindungi permission signature `com.android.vending.billing.BILLING_SERVICE`; komponen exported Play Store (`DetailsService`, `MarketCatalogService`, dll.) tidak menyediakan harga per-SKU IAP; endpoint internal `/fdfe/skuDetails` butuh OAuth akun Google; web Play Store hanya memuat rentang harga (SWL Rp 11.900–Rp 1.190.000, BBR2 Rp 7.000–Rp 724.000). Log perangkat SWL memuat harga IDR asli per-SKU (32 nilai unik), `IAPs.bin` BBR2 hanya Reference Price USD, dan belum ada log billing BBR2 standalone. Paket `com.android.vending.billing.InAppBillingService.BINN` (proxy IAP pihak ketiga) serta GMS asli memuat referensi `IInAppBillingService`, tetapi query tetap melewati validasi UID Play Store. Operator memilih menunda karena work profile tidak bisa memasang hook: hook Kibox hidup di proses host dan tidak bisa disuntik ke game asli di work profile tanpa root/LSPosed/Zygisk atau re-sign APK. Tidak ada perubahan kode; ceklis 6.7 ditambahkan sebagai ditunda. Verifikasi lokal `git diff --check` bersih; push docs-only tanpa menunggu CI. |
| 2027-01-02 | Investigasi microG untuk harga IAP | Menjawab pertanyaan operator "kan ada microg bro? masih gabisa?": APK microG Kibox `gmscore.apk` (`0.3.21.252432`) tidak memuat `IInAppBillingService`/`com.android.vending.billing`/endpoint `fdfe`; workflow `component.yml` hanya build `:play-services-core:assembleMapboxDefaultRelease`, sedangkan billing microG ada di modul terpisah `vending-app` (FakeStore, package `com.android.vending`) yang tidak ikut dibangun. Upstream FakeStore punya `InAppBillingService` dan `IAPCore.getSkuDetails` yang POST ke `https://play-fe.googleapis.com/fdfe/skuDetails` memakai OAuth akun Google scope `googleplay`; APK GmsCore Kibox sudah menyediakan AuthManager, GServicesProvider (`android_id`) dan CheckinService yang dibutuhkan FakeStore. Namun integrasi butuh APK kedua dalam komponen (kzip sekarang 22.003.680 B dari batas 30 MB), perubahan packaging/CI, perubahan Bcore yang kini memalsukan package `com.android.vending` dan binding billing, serta memastikan purchase tetap lewat hook lokal; belum diimplementasikan dan menunggu keputusan operator. Respons USD $1.00 (`dec595b`) tetap berlaku; tidak ada perubahan kode. Verifikasi lokal `git diff --check` bersih; push docs-only tanpa menunggu CI. |
| 2027-01-02 | Harga IAP real via FakeStore | Commit `0455159` `feat(billing): route SKU prices through microG FakeStore`: fallback lokal `$0.00`; proxy remote `getSkuDetails` (tx 2) dan `getSkuDetailsExtraParams` (tx 901) di `FakeInAppBillingService`, wrap binder remote billing di `ServiceConnectionDelegate`, routing `BindServiceCommon` ke guest `com.android.vending` hanya bila resolvable (purchase tetap lokal, tidak pernah ke Play Store host), `GetPackageInfo` pakai info guest vending lebih dulu; pin microG `v0.3.22.252432`/`252432044` + `components/gms/billing.patch` (default `vending_billing` ON); workflow build `vending-app` dan packaging dua APK + `versionName` per APK; host `ComponentIndex`/`RealKiboxBackend` cek versi instalasi per APK; docs `COMPONENTS.md` diperbarui. Perbaikan fixture test `ComponentIndexTest` di commit `556e587` dan `1b00108` (semula run `53295293138` gagal kompilasi release AIDL dari cache korup, rerun gagal assertion fixture `versionName`/checksum). CI `53295293197` (Publish component microG) hijau: log `Starting build for GMS version 0.3.22.252432 (252432044)`, `.kzip` `gms-252432044.kzip` 25.250.446 B sha256 `4e8c40ea45337c4979b43f02a00d714383f30226066f18f1360f7e8513da109c` berisi `gmscore.apk` 25.644.149 B sha256 `348e437a3953cd402037c35a0b5b7e9067c93d4547db4aec15ba747e5c843cf3` (`0.3.22.252432`) dan `vending.apk` 4.215.907 B sha256 `81c194354d43ce6f8e57ba06883233b4af8bbe298b8874ad12ad83fb8e4036da` (`0.3.22.52225`), mirror `kibox-mods` commit `4f89801`; salinan di `.kibox/artifacts/gms-252432044.kzip`. CI `53297462825` (Build Kibox) hijau (Test + Build + Publish release) untuk commit `1b00108`: APK `ci-latest` 1.509.680 B sha256 `27f436b691cee4fd1234452d47bafdbf1722dba68874f8d7c876afd98b7fbf08` disalin ke `.kibox/artifacts/Kibox-1.0.apk` (+ `.sha256`). Menunggu verifikasi perangkat operator: pasang komponen + APK baru, login Google, cek harga item IAP mata uang region + nominal asli per SKU, fallback `$0.00` bila gagal. |
| 2027-01-02 | BBR2 skip tutorial path/type + refactor hook | Menindaklanjuti laporan operator layar tutorial (tombol Play/Change Driver) masih muncul dan Play tidak bereaksi: commit `1a7fc31` `fix(bbr2): redirect tutorial path and type to normal race flow`. Native: tambah hook callback properti `"Game Path"` `0x4f79c0` dan `"Game Type"` `0x4f7cac` (prologue `0xa9bf7bfd`/`0x910003fd`); setelah original dijalankan, saat `skip_tutorial` aktif remap `mode+8` dari `2` (Tutorial) ke `8` (Simple) dan `mode+12` dari `1` (Tutorial) ke `0` (Race) lewat mode global `*[bias+0xe85538]`. Screen factory `0x72f480` memilih kelas layar tutorial dari `mode+12` dan open-screen `0x72e534` memilih layout `"Tutorial"` saat `mode+8 == 2`, sehingga remap membuat layout/screen race normal dipakai dan Play masuk alur race standar; toggle off tetap vanilla. Refactor `hooks.cpp`: 30+ blok `matchesPrologue`+`installAddrHook` diganti tabel `HookSpec` + `installHooks` dengan cek prologue 2 word dan fallback vanilla yang sama; guard local-player ability/powerup tidak berubah. `tools/bbr2_targets.json` tambah fingerprint `kGamePathTrigger`/`kGameTypeTrigger`, `docs/BBR2_HOOKS.md` diperbarui, versi mod BBR2 naik ke `108`/`1.8`. Verifikasi lokal: `python3 tools/test_package_mods.py`, `python3 tools/test_find_bbr2_addresses.py`, dan `git diff --check` lulus. CI `53298031525` (Publish mods) hijau: `bbr2-108.kmod` 40.856 B sha256 `58e5a8d1b1c727d7f7c335820c11cadc631a1c175b44d13b8d825a5a940ab881`, mirror `kibox-mods` commit `d88bb81`. Build Kibox tanpa perubahan host: run `53298031330` untuk `1a7fc31` ter-cancel oleh commit docs `7f49597`; CI `53298034721` (Build Kibox untuk `7f49597`, memuat perubahan BBR2) hijau (Test + Build + Publish release). Menunggu uji perangkat operator: dengan `skip_tutorial` aktif layar tutorial tidak muncul, Play langsung masuk race normal, toggle off tetap vanilla, fitur lain tetap berfungsi. |
| 2027-01-02 | Update komponen manual + BBR2 Play tutorial | (1) Update komponen manual dari `Android/data/aeeL.kibox/files/packages/`: commit `bc3d2fe` menambah `ComponentPackageManager.findLocalUpdate`/`localUpdateInfo` (scan `<id>-<versionCode>.kzip` terbaru > versi aktif, validasi nama/manifest id+versi, ekstraksi lewat `extractAndActivate` dengan cek path/checksum/APK + `minKiboxVersion`), `RealKiboxBackend` menampilkan badge update dan memakai arsip lokal tanpa unduh; commit `15b17fb` memprioritaskan arsip lokal tanpa request indeks (offline) dan menambah kasus file sementara/non-numerik di `ComponentPackageManagerTest`; `docs/COMPONENTS.md` diperbarui. (2) BBR2 `skip_tutorial`: commit `fb5fe2b` menghapus hook remap `"Game Path"`/`"Game Type"` (`0x4f79c0`/`0x4f7cac`) yang mati dan mengubah `hookStartTutorialAction` (`0x5b6cec`) agar tetap `persistOnboarding` lalu meneruskan ke original sehingga `"OnStartTutorial"` terpanggil dan tombol Play tutorial berfungsi; `tools/bbr2_targets.json`, `docs/BBR2_HOOKS.md` diperbarui, versi BBR2 naik `109`/`1.9`. Verifikasi lokal `python3 tools/test_package_mods.py`, `python3 tools/test_find_bbr2_addresses.py`, `git diff --check` lulus. CI `53299588154` (Build Kibox `fb5fe2b`) hijau; CI `53299588180` (Publish mods) hijau: `bbr2-109.kmod` 40.633 B sha256 `55fdee78e1d0d3fa6e335103f6ad418043c486e7a16c24db8be799f25a23fdd2`, mirror `kibox-mods` commit `a9cfc02`; CI `53300054183` (Build Kibox `15b17fb`) hijau (Test + lint + Build + Publish release), APK `ci-latest` 1.511.420 B sha256 `c7825f69ce7f3f2f2d858f9ad1c137de583fcee2e918384dd5fefbf9c5f28234` disalin ke `.kibox/artifacts/Kibox-1.0.apk` (+ `.sha256`). Menunggu verifikasi perangkat operator: salin `.kzip` lebih baru ke folder packages (badge muncul, update tanpa jaringan, arsip invalid tidak merusak komponen aktif) dan `skip_tutorial` aktif lalu tekan Play di layar tutorial awal. |
