# Next Release Plan

- **Base Release:** `v1.1.0`
- **Target Version:** `v1.2.0` (Minor release — fitur baru + bugfix + UI/UX redesign)
- **Status:** `Planning`

---

## Urutan Eksekusi (Execution Order)

### Phase 1 — Quick Wins & Foundation (Tanpa Perubahan Protokol `ucp-1`)
1. **Bugfix #1:** Fix `lock_screen` Polkit Admin Password Dialog di Ubuntu Desktop (Host).
2. **Feature #3:** Battery-Aware Keep Screen Awake + upgrade `Settings & Diagnostics` sheet (Android — menjadi fondasi UI untuk semua client preferences).
3. **UI/UX #1:** Redesign Homepage Bento Layout + perbaikan `headerItemCount` dinamis (Android).

### Phase 2 — Cross-Stack `ucp-1` Protocol Features
4. **Feature #2:** System Resources Telemetry Ultra-Ringan (CPU · RAM/Swap · Disk `/` · Network `↓/↑` · Uptime) di Layar Power & Thermal (optional fields di `PowerState`).
5. **Feature #1:** Mirror Notifikasi Desktop Ubuntu → Android.

---

## Bugfixes

### 1. Fix `lock_screen` Polkit Admin Password Dialog di Ubuntu Desktop
- **Status:** `Planned`
- **Scope:** Ubuntu Host (`internal/service/macro.go` & test terkait)
- **Masalah:**
  Action `lock_screen` saat ini menjalankan `loginctl lock-sessions` (plural) yang membutuhkan Polkit `org.freedesktop.login1.lock-sessions` (`implicit active: auth_admin_keep`), sehingga memunculkan dialog password admin di desktop. Berbeda dengan `Suspend`, `Restart`, dan `Shutdown` yang memanggil `org.freedesktop.login1.Manager` (`interactive=false`, `implicit active: yes`).
- **Keputusan Desain:**
  - **Host:** Ubah `lock_screen` agar memanggil Session D-Bus `org.gnome.ScreenSaver` (`/org/gnome/ScreenSaver`, method `Lock`) sebagai prioritas utama (berjalan langsung di bawah `systemd --user` tanpa prompt Polkit), dengan fallback mengunci session milik user sendiri saja (`loginctl lock-session` / session aktif milik user di `logind`, bukan `lock-sessions` plural).
  - **Android:** Tetap 1x tap langsung tanpa dialog konfirmasi di `PowerScreen` maupun tile `Lock Screen` di Macro Deck (karena Lock bersifat non-destruktif).
- **Verifikasi:**
  - Unit test Go untuk mekanisme lock & fallback.
  - Tes manual pada Ubuntu 24.04+ GNOME (mode dev dan `systemd --user`) dari tombol Lock di Power Screen dan Macro Deck — layar langsung terkunci tanpa dialog Polkit.

---

## Features

### 1. Mirror Notifikasi Desktop Ubuntu → Android
- **Status:** `Planned`
- **Scope:** Cross-stack (`ucp-1` protocol + Ubuntu Host private Session D-Bus monitor + Android NotificationManager & TopBar sheet)
- **Keputusan Desain:**
  - **Host:** Memantau `org.freedesktop.Notifications.Notify` secara lokal & read-only menggunakan koneksi D-Bus privat terpisah (`dbus.SessionBusPrivate()` + `org.freedesktop.DBus.Monitoring.BecomeMonitor` — jangan pernah memakai shared session bus agar tidak merusak service D-Bus lain), lalu mengirim ringkasan (`app_name`, `summary`, `body` tersanitasi, strip basic HTML/Pango markup seperti `<b>`/`<i>`, & dibatasi panjangnya) ke Android via `ucp-1`, serta dedupe/update notifikasi menggunakan `replaces_id`.
  - **UI / UX Android:**
    - Tampil sebagai **Notifikasi Android native** pada channel terpisah (`Ubuntu Notifications`) agar user bisa atur suara/getar sendiri. Cek runtime permission `POST_NOTIFICATIONS` di Android 13+ (jika ditolak, sheet riwayat tetap berfungsi tanpa error).
    - Ikon lonceng di TopBar Dashboard untuk membuka sheet riwayat 15–20 notifikasi terakhir (in-memory) lengkap dengan tombol cepat **Pause/Mute**.
  - **Default, Persistensi & Filtering:**
    - Aktif secara default saat tersambung; tetap mirror saat Ubuntu terkunci.
    - Simpan daftar **mute per-app** (`stringSetPreferencesKey`) dan status **Pause/Mute** secara persisten di `AppPreferencesDataSource` (DataStore).
    - Filter anti-loop (abaikan notifikasi dari `Ubuntu Control Panel` sendiri).
    - Hormati status **GNOME Do Not Disturb** (`org.gnome.desktop.notifications show-banners`).
    - Filter otomatis notifikasi noise/transient bawaan GNOME seperti `"<App> is ready"` / `"ready to launch"` (termasuk saat launch app dari UCP App Launcher).
    - Rate-limit ringan + opsi **mute per-app** langsung dari sheet riwayat notifikasi.
- **Verifikasi:**
  - Protocol contract lockstep (`ucp-1` payload + golden fixtures + contract tests).
  - Unit test filter noise (`is ready`, self-loop, DND, rate-limit, panjang payload, strip HTML/Pango markup, dedupe `replaces_id`) dan persistensi DataStore mute per-app.
  - Tes manual kirim `notify-send` di Ubuntu dan verifikasi tampil di Android + per-app mute + koneksi D-Bus lain tetap normal.

### 2. System Resources Telemetry Ultra-Ringan di Layar Power & Thermal
- **Status:** `Planned`
- **Scope:** Cross-stack (`ucp-1` `PowerState` optional telemetry payload + Ubuntu Host `/proc` & `unix.Statfs` reader + Android `PowerScreen`)
- **Keputusan Desain:**
  - **Prinsip Zero-Overhead (< 0.2 ms/poll, zero subprocess):** Semua metrik dibaca langsung dari kernel via syscall Go tanpa spawn proses eksternal (hindari `ps`/`top`/`df`/`nvidia-smi` dan hindari scan `/proc/[pid]`).
  - **Metrik Host:**
    - **CPU%:** Hitung dari **delta 2 sampel** `/proc/stat` (bukan 1 sampel rata-rata sejak boot; tangani sampel awal dengan bersih).
    - **RAM & Swap:** Hitung RAM terpakai dari `MemTotal - MemAvailable` di `/proc/meminfo` (cocok dengan GNOME System Monitor), plus Swap (`SwapTotal - SwapFree`, tampil di UI jika Swap sedang terpakai).
    - **Disk `/`:** Baca via `unix.Statfs("/")` (`used / total GB` + `%`), di-cache 30 detik karena jarang berubah.
    - **Live Network Speed (`↓ / ↑`):** Hitung delta byte RX/TX pada interface aktif non-loopback dari `/proc/net/dev`.
    - **Uptime:** Baca dari `/proc/uptime`.
  - **UI / UX Android (`PowerScreen`):**
    - 1 kartu khusus **`SYSTEM RESOURCES`** (`ucpGlassSurface`) dengan progress bar ringkas untuk CPU/RAM/Disk, angka monospace `↓ / ↑` untuk Network, dan `Uptime` di header kartu.
    - **Efisiensi:** Hanya di-poll saat `PowerScreen` aktif (mengikuti lifecycle polling telemetry yang sudah ada di `PowerScreen`) agar hemat baterai dan bandwidth.
- **Verifikasi:**
  - Protocol contract lockstep (`ucp-1` backward-compatible optional fields + golden fixtures + contract tests).
  - Unit test parser delta `/proc/stat`, `MemTotal - MemAvailable` & Swap `/proc/meminfo`, `unix.Statfs`, delta `/proc/net/dev`, dan `/proc/uptime` di Go.
  - Verifikasi visual di `PowerScreen` (Portrait & Landscape).

### 3. Battery-Aware Keep Screen Awake (Android) & Settings Sheet
- **Status:** `Planned`
- **Scope:** Android Client (`MainActivity.kt`, `AppPreferencesDataSource.kt`, `AppPreferences`, `AboutDiagnosticsSheet.kt` → `Settings & Diagnostics`, serta unit test terkait; tanpa perubahan protokol `ucp-1` dan tanpa permission Android baru)
- **Masalah:**
  - Layar Android sering auto-lock saat UCP digunakan sebagai companion control panel, namun memaksa layar selalu menyala tanpa batas baterai berisiko menguras baterai HP saat low battery.
- **Keputusan Desain:**
  - **Mekanisme:** Gunakan `WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON` pada `MainActivity` yang dikendalikan secara reaktif berdasarkan state koneksi, preferensi DataStore, dan `Intent.ACTION_BATTERY_CHANGED` (level baterai & status charging).
  - **Syarat Aktif:** Hanya aktif saat **tersambung ke Ubuntu** dan app berada di **foreground**, apabila **`baterai HP ≥ batas%` ATAU HP sedang di-charge**. Otomatis dilepas saat disconnect, masuk background, atau baterai turun di bawah batas (saat tidak di-charge).
  - **Default & Kontrol:**
    - Toggle **default ON** dengan batas default **`30%`**.
    - Pilihan batas cepat berupa preset chips: **`15%` · `20%` · `30%` · `50%` · `Always`** (`0%`).
    - Tampilkan **indikator status live** di sheet (`"Active · Battery 72%"`, `"Active · Charging"`, atau `"Paused · Battery 22% (< 30%)"`).
    - Disimpan di `AppPreferencesDataSource` (DataStore, tanpa migrasi Room).
  - **Lokasi UI:** Upgrade tombol Info di TopBar Dashboard menjadi sheet **Settings & Diagnostics** (section *Client Preferences* di atas — memuat Keep Screen Awake + chips baterai + status live dan toggle Mirror Notifikasi — lalu section *Diagnostics & About* di bawah agar TopBar tetap bersih).
- **Verifikasi:**
  - Unit test pure function evaluator `shouldKeepScreenAwake(enabled, isConnected, batteryPercent, isCharging, minBatteryPercent)` untuk semua kombinasi edge case (`Always`/0%, charging di bawah threshold, disconnect, toggle off).
  - `./scripts/detekt.sh` dan `./gradlew testDebugUnitTest lintDebug --no-daemon`.
  - Tes manual di HP Android (termasuk Huawei): pastikan layar tetap menyala saat connected di atas threshold / sedang dicas, dan kembali normal saat di bawah threshold atau toggle dimatikan.

---

## UI / UX & Polish

### 1. Redesign Homepage Bento Layout (Display & Quick Actions Strip)
- **Status:** `Planned`
- **Scope:** Android Client (`DashboardScreen.kt`, `DashboardViewModel.kt`, serta unit test terkait)
- **Masalah:**
  - `QuickActionsBentoRow` saat ini menjejalkan hingga 3 tile (`Lock`, `Mic`, `Fan`) di dalam kolom kanan yang lebarnya hanya 50%, sehingga tile terasa sempit/sesak.
  - Tinggi kolom kiri (`PeripheralBatteryCard`, hingga 3 device baterai) dan kolom kanan (`DisplayBentoCard` + `QuickActionsBentoRow`) sering tidak seimbang dan menyisakan ruang kosong.
  - Ingin menambah/memperluas quick actions di area homepage.
- **Keputusan Desain:**
  - **Baris 1 — Bento 2-Kolom Simetris (`Power & Battery` | `Display`):**
    - `Power & Battery` (kiri) dan `Display` (kanan) duduk sejajar 2 kolom dengan tinggi seimbang (`IntrinsicSize.Min` + `fillMaxHeight()`).
    - Perkaya `DisplayBentoCard` agar simetris secara visual dengan kartu Power: tampilkan ringkasan per-monitor (nama display, persentase brightness, dan mini brightness bar, maks 2–3 baris; atau tampilan ringkas + info Night Light untuk single display).
  - **Baris 2 — Strip Quick Actions Full-Width (100% lebar):**
    - Pisahkan Quick Actions keluar dari kolom kanan menjadi 1 baris penuh tepat di bawah Bento 2-kolom (konsisten di Portrait HP dan Landscape left pane Tablet).
    - **4 Slot:** `Lock` · `Mic` · `Fan` · `Night Light` (fallback otomatis ke `Power Profile` / `Audio Studio` jika Fan atau Mic tidak didukung di host).
    - **Gaya Visual:** 4 tile glass terpisah (`ucpGlassSurface`) sejajar dengan lebar sama, masing-masing menampilkan ikon, label, dan status singkat (`Auto`/`Max`, `Muted`/`Live`, `On`/`Off`, dsb.).
    - **Wiring:** Tambahkan/hubungkan quick toggle `Night Light` (menggunakan action `display_set_night_light` yang sudah ada di host) di `DashboardViewModel` jika belum diekspos di dashboard.
  - **Drag-to-Reorder Safety:** Ubah `headerItemCount` di `PortraitDashboardContent` menjadi **dinamis** (mengikuti susunan header termasuk *Quick Actions Strip* yang terpisah) agar drag-to-reorder `PinnedApps` tidak pernah salah index atau crash.
- **Verifikasi:**
  - Unit test `DashboardViewModelTest` untuk quick toggle baru (`Night Light` / fallback) serta index mapping drag-to-reorder dengan header dinamis.
  - `./scripts/detekt.sh` dan `./gradlew testDebugUnitTest lintDebug --no-daemon`.
  - Cek visual pada HP Portrait (Compact) dan Tablet Landscape (Expanded), baik saat 1 monitor maupun multi-monitor, serta host dengan & tanpa dukungan Fan.

---

## Tech Debt / Maintenance

- _Belum ada item — akan ditambahkan bertahap._

---

## Release Readiness Checklist

- [ ] Update versi ke `v1.2.0` di `CHANGELOG.md`, packaging, dan `buildinfo`.
- [ ] Jalankan `./scripts/daily-check.sh` dan pastikan semua check lulus.
- [ ] Ikuti workflow `ucp-release-and-packaging` (Debian packaging, tag `v1.2.0`, release APK/DEB).
