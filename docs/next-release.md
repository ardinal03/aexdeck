# Next Release Plan

- **Base Release:** `v1.1.0`
- **Target Version:** `v1.2.0` (Minor release — fitur baru + bugfix + UI/UX redesign)
- **Status:** `Release Ready` (Phase 1, Phase 2, hardening & screenshot selesai — versi dibump ke `1.2.0`)

---

## Urutan Eksekusi (Execution Order)

### Phase 1 — Quick Wins & Foundation (Tanpa Perubahan Protokol `ucp-1`)
1. **Bugfix #1:** Fix `lock_screen` Polkit Admin Password Dialog di Ubuntu Desktop (Host).
2. **Feature #3:** Battery-Aware Keep Screen Awake + upgrade `Settings & Diagnostics` sheet + penyederhanaan TopBar (Android — menjadi fondasi UI untuk semua client preferences).
3. **UI/UX #1:** Redesign Homepage Bento Layout + 4-slot Quick Actions Strip + perbaikan `headerItemCount` dinamis (Android).

### Phase 2 — Cross-Stack `ucp-1` Protocol Features
4. **Feature #2:** System Resources Telemetry Ultra-Ringan (CPU · RAM/Swap · Disk `/` · Network `↓/↑` · Uptime) di Layar Power & Thermal (optional fields di `PowerState`).
5. **Feature #1:** Mirror Notifikasi Desktop Ubuntu → Android (`notification_event` one-way push).

---

## Bugfixes

### 1. Fix `lock_screen` Polkit Admin Password Dialog di Ubuntu Desktop
- **Status:** `Implemented` (menunggu verifikasi manual di Ubuntu GNOME)
- **Scope:** Ubuntu Host (`internal/service/macro.go` & test terkait)
- **Masalah:**
  Action `lock_screen` saat ini menjalankan `loginctl lock-sessions` (plural) yang membutuhkan Polkit `org.freedesktop.login1.lock-sessions` (`implicit active: auth_admin_keep`), sehingga memunculkan dialog password admin di desktop. Berbeda dengan `Suspend`, `Restart`, dan `Shutdown` yang memanggil `org.freedesktop.login1.Manager` (`interactive=false`, `implicit active: yes`).
- **Keputusan Desain:**
  - **Host:** Ubah `lock_screen` dengan urutan fallback:
    1. Session D-Bus `org.gnome.ScreenSaver` (`/org/gnome/ScreenSaver`, method `Lock`) — berjalan langsung di bawah `systemd --user` tanpa prompt Polkit.
    2. Fallback Session D-Bus `org.freedesktop.ScreenSaver` (`/org/freedesktop/ScreenSaver`, method `Lock`).
    3. Fallback terakhir: kunci session milik user sendiri saja (`org.freedesktop.login1.Manager` `LockSession` untuk session aktif milik user / `loginctl lock-session <id>`, **bukan** `lock-sessions` plural).
  - **Android:** Tetap 1x tap langsung tanpa dialog konfirmasi di `PowerScreen` maupun tile `Lock Screen` di Dashboard/Macro Deck (karena Lock bersifat non-destruktif).
- **Verifikasi:**
  - Unit test Go untuk urutan prioritas lock & fallback (mocked runner/D-Bus).
  - Tes manual pada Ubuntu 24.04+ GNOME (mode dev dan `systemd --user`) dari tombol Lock di Power Screen dan Dashboard — layar langsung terkunci tanpa dialog Polkit.

---

## Features

### 1. Mirror Notifikasi Desktop Ubuntu → Android
- **Status:** `Implemented` (Phase 2 — menunggu tes manual `notify-send` Ubuntu ↔ Android)
- **Scope:** Cross-stack (`ucp-1` protocol `notification_event` + Ubuntu Host private Session D-Bus monitor + Android NotificationManager, BroadcastReceiver/Service action, TopBar Bell & History Sheet)
- **Keputusan Desain:**
  - **Arsitektur & Arah Sync:**
    - **One-way murni (Ubuntu → Android):** Host cukup memantau `org.freedesktop.Notifications.Notify` dan mendorong event ke Android. Tidak melakukan sync dismissal balik (`NotificationClosed`) agar sederhana, stabil, dan notifikasi yang auto-expire 5 detik di GNOME tidak mendadak hilang di HP.
    - **Client-side Filtering untuk Preferensi User:** Status `Pause/Mute` dan daftar `Mute per-app` dievaluasi sepenuhnya di sisi Android (tanpa command RPC baru ke host).
  - **Host (Ubuntu):**
    - Gunakan koneksi D-Bus privat terpisah (`dbus.SessionBusPrivate()` + `org.freedesktop.DBus.Monitoring.BecomeMonitor` — **jangan pernah** memakai shared session bus agar tidak mengganggu service D-Bus lain) untuk memantau `type='method_call',interface='org.freedesktop.Notifications',member='Notify'`.
    - Kirim payload `notification_event` (`id`, `app_name`, `summary`, `body`, `replaces_id`, `urgency`, `timestamp`) via `ucp-1` setelah sanitasi: strip basic HTML/Pango markup (`<b>`, `<i>`, `<u>`, `<a ...>`, dsb. + unescape entity), normalisasi whitespace, dan batas panjang karakter.
    - Filter sisi host:
      - Anti-loop (abaikan notifikasi dari `Ubuntu Control Panel` sendiri).
      - Hormati **GNOME Do Not Disturb** (`org.gnome.desktop.notifications show-banners`).
      - Abaikan noise/transient bawaan GNOME seperti `"<App> is ready"` / `"ready to launch"` (termasuk saat launch app dari UCP App Launcher) serta OSD hint (`x-canonical-private-synchronous`).
      - Rate-limit ringan (burst cap) untuk mencegah banjir frame.
    - Tetap mirror saat layar Ubuntu terkunci.
  - **UI / UX Android:**
    - **TopBar:** Tambah tombol squircle 36dp **Bell** di TopBar Dashboard (dengan dot badge saat ada notifikasi belum dilihat dan state visual muted saat dipause) untuk membuka **Notification History Sheet**.
    - **Native Android Notification:**
      - Channel terpisah `ucp_ubuntu_notifications` (`Ubuntu Notifications`, `IMPORTANCE_DEFAULT`) agar user bisa atur suara/getar sendiri.
      - Gunakan **Android Notification Grouping** (`setGroup` + summary) agar rapi saat banyak notifikasi masuk.
      - Set **`VISIBILITY_PRIVATE`** agar mengikuti kebijakan privasi lockscreen HP Android (tidak membocorkan isi OTP/chat saat HP terkunci).
      - **Selalu post** notifikasi native baik saat UCP di foreground maupun background/screen-off (supaya tetap masuk shade & smartwatch).
      - Dedupe/update notifikasi berdasarkan `replaces_id` (jika > 0).
      - **Tap notifikasi** langsung membuka Dashboard dan memunculkan **Notification History Sheet**.
      - Sediakan tombol aksi cepat **`Mute <App>`** langsung di notification shade Android (menambah app ke daftar mute DataStore dan langsung men-cancel notifikasi tersebut).
      - Cek runtime permission `POST_NOTIFICATIONS` di Android 13+ (jika ditolak, History Sheet tetap berjalan normal dengan prompt inline untuk mengaktifkan notifikasi sistem).
    - **Filtering, Riwayat & Unmute:**
      - Default **aktif** saat tersambung. Persistensi `notificationsEnabled` dan `mutedNotificationApps` (`stringSetPreferencesKey`) di `AppPreferencesDataSource` (DataStore).
      - Saat `Pause/Mute` aktif atau `app_name` ada di daftar mute: **skip total** (tidak di-post ke `NotificationManager` dan tidak masuk list riwayat).
      - **History Sheet** menampilkan 15–20 notifikasi terakhir (in-memory, tidak hilang saat reconnect singkat ke host yang sama), tombol cepat **Pause/Mute**, **Clear**, tombol mute per item, serta section chip **`Muted Apps (N)`** untuk 1-tap unmute (juga dapat diakses dari `Settings & Diagnostics`).
- **Verifikasi:**
  - Protocol contract lockstep (`ucp-1` `notification_event` + golden fixtures + contract tests Go & Kotlin + `docs/android-server-protocol.md`).
  - Unit test filter noise (`is ready`, self-loop, DND, OSD hint, rate-limit, panjang payload, strip HTML/Pango markup, dedupe `replaces_id`) dan persistensi DataStore mute per-app + client-side filtering.
  - Tes manual kirim `notify-send` di Ubuntu dan verifikasi tampil di Android (foreground & screen-off), tap → History Sheet, inline `Mute <App>`, unmute via chip, serta koneksi D-Bus lain tetap normal.

### 2. System Resources Telemetry Ultra-Ringan di Layar Power & Thermal
- **Status:** `Implemented` (Phase 2 — menunggu verifikasi visual Portrait & Landscape)
- **Scope:** Cross-stack (`ucp-1` `PowerState` optional `resources` payload + Ubuntu Host `/proc` & `unix.Statfs` reader + Android `PowerScreen`)
- **Keputusan Desain:**
  - **Prinsip Zero-Overhead (< 0.2 ms/poll, zero subprocess, zero sleep):** Semua metrik dibaca langsung dari kernel via syscall Go tanpa spawn proses eksternal dan tanpa `time.Sleep` di request handler.
  - **Metrik Host:**
    - **CPU%:** Hitung dari **delta 2 sampel** `/proc/stat`. Jika belum ada baseline atau sampel sebelumnya stale (`> 10 detik`), reset baseline dan kirim `null` (`omitempty`) — Android menampilkan `--` sebentar lalu langsung live pada poll 2.5 detik berikutnya.
    - **RAM & Swap:** RAM terpakai dari `MemTotal - MemAvailable` di `/proc/meminfo` (cocok dengan GNOME System Monitor), plus Swap (`SwapTotal - SwapFree`, hanya ditampilkan di UI jika `swap_used_bytes > 0`).
    - **Disk `/`:** Baca via `unix.Statfs("/")` (`used / total GB` + `%`), di-cache 30 detik karena jarang berubah.
    - **Live Network Speed (`↓ / ↑`):** Hitung delta RX/TX bytes/sec dari `/proc/net/dev` khusus interface fisik/aktif non-loopback & non-virtual (memeriksa `/sys/class/net/<iface>/device` dengan fallback filter prefix `lo`/`docker*`/`br-*`/`veth*`/`virbr*`/`tun*`/`tap*`/`wg*`/`tailscale*` agar traffic container/VPN tidak terhitung ganda). Menggunakan aturan stale baseline `> 10 detik` → `null` (`--`) yang sama seperti CPU%.
    - **Uptime:** Baca dari `/proc/uptime` (detik).
  - **UI / UX Android (`PowerScreen`):**
    - 1 kartu khusus **`SYSTEM RESOURCES`** (`ucpGlassSurface`) dengan progress bar ringkas untuk CPU/RAM/(opsional Swap)/Disk `/`, angka monospace `↓ / ↑` untuk Network, dan `Uptime` di header kartu.
    - **Posisi Kartu:**
      - **Portrait:** Tepat di bawah `Fan & Thermal` (sebelum `System Power Actions`).
      - **Landscape:** Di **kolom kanan paling atas** (di atas `Batteries`) agar tinggi kolom kiri dan kanan seimbang.
    - **Efisiensi:** Hanya di-poll saat `PowerScreen` aktif (mengikuti polling 2.5 detik yang sudah ada di `PowerViewModel`).
- **Verifikasi:**
  - Protocol contract lockstep (`ucp-1` backward-compatible optional `resources` field + golden fixtures + contract tests + `docs/android-server-protocol.md`).
  - Unit test parser delta `/proc/stat` (termasuk cold/stale baseline), `MemTotal - MemAvailable` & Swap `/proc/meminfo`, `unix.Statfs`, delta `/proc/net/dev` + filter interface virtual, dan `/proc/uptime` di Go.
  - Verifikasi visual di `PowerScreen` (Portrait & Landscape).

### 3. Battery-Aware Keep Screen Awake (Android) & Settings Sheet
- **Status:** `Implemented` (Phase 1 — menunggu verifikasi manual di HP Android)
- **Scope:** Android Client (`MainActivity.kt`, `AppPreferencesDataSource.kt`, `AppPreferences`, `AboutDiagnosticsSheet.kt` → `Settings & Diagnostics`, `DashboardScreen.kt` TopBar, serta unit test terkait; tanpa perubahan protokol `ucp-1` dan tanpa permission Android baru)
- **Masalah:**
  - Layar Android sering auto-lock saat UCP digunakan sebagai companion control panel, namun memaksa layar selalu menyala tanpa batas baterai berisiko menguras baterai HP saat low battery.
- **Keputusan Desain:**
  - **Mekanisme & Cakupan:** Gunakan `WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON` pada `MainActivity` sehingga **aktif di semua layar app** (Dashboard, Power, Audio, Display, Apps, Web Links) selama tersambung dan app di foreground, dikendalikan reaktif dari state koneksi, DataStore, dan `Intent.ACTION_BATTERY_CHANGED` (level baterai & status charging).
  - **Syarat Aktif:** Aktif apabila **tersambung ke Ubuntu**, app di **foreground**, toggle ON, dan (**`baterai HP ≥ batas%` ATAU HP sedang di-charge**). Otomatis dilepas saat disconnect, masuk background, atau baterai turun di bawah batas (saat tidak di-charge).
  - **Default & Kontrol:**
    - Toggle **default ON** dengan batas default **`30%`**.
    - Preset chips: **`15%` · `20%` · `30%` · `50%` · `Always`** (`0%`).
    - Indikator status live cukup di dalam sheet (`"Active · Battery 72%"`, `"Active · Charging"`, `"Paused · Battery 22% (< 30%)"`, `"Off"`, `"Inactive · Disconnected"`) agar Dashboard tetap bersih.
    - Disimpan di `AppPreferencesDataSource` (DataStore, tanpa migrasi Room).
  - **Upgrade TopBar & Sheet:**
    - Ubah tombol Info di TopBar Dashboard menjadi ikon **Settings (gear)** yang membuka sheet **Settings & Diagnostics** (section *Client Preferences* di atas — memuat Keep Screen Awake + chips baterai + status live, dan di Phase 2 ditambah kontrol Mirror Notifikasi — lalu section *About & Diagnostics* di bawah).
    - Ringkas tombol **Ping** di TopBar menjadi squircle 36dp (ikon saja, karena angka latency `ms` sudah tampil di subtitle host) supaya TopBar tetap lega di HP layar sempit saat tombol Bell ditambahkan di Phase 2.
- **Verifikasi:**
  - Unit test pure function evaluator `shouldKeepScreenAwake(enabled, isConnected, batteryPercent, isCharging, minBatteryPercent)` untuk semua kombinasi edge case (`Always`/0%, charging di bawah threshold, disconnect, toggle off).
  - `./scripts/detekt.sh` dan `./gradlew testDebugUnitTest lintDebug --no-daemon`.
  - Tes manual di HP Android (termasuk Huawei): pastikan layar tetap menyala di semua screen saat connected di atas threshold / sedang dicas, dan kembali normal saat di bawah threshold atau toggle dimatikan.

---

## UI / UX & Polish

### 1. Redesign Homepage Bento Layout (Display & Quick Actions Strip)
- **Status:** `Implemented` (Phase 1 — menunggu cek visual Portrait & Landscape)
- **Scope:** Android Client (`DashboardScreen.kt`, `DashboardViewModel.kt`, serta unit test terkait)
- **Masalah:**
  - `QuickActionsBentoRow` saat ini menjejalkan hingga 3 tile (`Lock`, `Mic`, `Fan`) di dalam kolom kanan yang lebarnya hanya 50%, sehingga tile terasa sempit/sesak.
  - Tinggi kolom kiri (`PeripheralBatteryCard`, hingga 3 device baterai) dan kolom kanan (`DisplayBentoCard` + `QuickActionsBentoRow`) sering tidak seimbang dan menyisakan ruang kosong.
  - Ingin menambah/memperluas quick actions di area homepage.
- **Keputusan Desain:**
  - **Baris 1 — Bento 2-Kolom Simetris (`Power & Battery` | `Display`):**
    - `Power & Battery` (kiri) dan `Display` (kanan) duduk sejajar 2 kolom dengan tinggi seimbang (`IntrinsicSize.Min` + `fillMaxHeight()`).
    - Perkaya `DisplayBentoCard` agar simetris secara visual dengan kartu Power: tampilkan ringkasan per-monitor (nama display, persentase brightness, dan mini brightness bar, maks 2–3 baris; atau tampilan ringkas hero `%` + bar + info Night Light untuk single display).
  - **Baris 2 — Strip Quick Actions Full-Width (100% lebar):**
    - Pisahkan Quick Actions keluar dari kolom kanan menjadi 1 baris penuh tepat di bawah Bento 2-kolom (konsisten di Portrait HP dan Landscape left pane Tablet).
    - **4 Slot sejajar dengan lebar sama (`ucpGlassSurface`, ikon + label + status singkat):**
      1. **`Lock`** — 1x tap langsung lock screen.
      2. **`Mic`** (`Muted`/`Live`) — toggle mute mic; fallback ke **`Audio`** (buka Audio Studio) jika mic tidak tersedia.
      3. **`Fan`** (`Auto`/`Max`) — toggle Auto/Max (atau buka `PowerScreen` jika `setupRequired`). Jika host tidak mendukung Fan control, fallback ke **`Power Profile`** yang **langsung cycle profile di tempat** (`Power Saver` → `Balanced` → `Performance`, mengikuti `available_profiles` di host) dengan banner feedback; jika power profile juga tidak didukung, buka `PowerScreen`.
      4. **`Night Light`** (`On`/`Off`) — quick toggle langsung via action `display_set_night_light` di `DashboardViewModel`; fallback ke **`Display`** (buka Display Screen) jika Night Light tidak didukung.
  - **Drag-to-Reorder Safety:** Ubah `headerItemCount` di `PortraitDashboardContent` menjadi **dinamis** (mengikuti susunan header termasuk *Quick Actions Strip* yang terpisah) agar drag-to-reorder `PinnedApps` tidak pernah salah index atau crash.
- **Verifikasi:**
  - Unit test `DashboardViewModelTest` untuk quick toggle baru (`Night Light`, `Power Profile` cycle fallback) serta index mapping drag-to-reorder dengan header dinamis.
  - `./scripts/detekt.sh` dan `./gradlew testDebugUnitTest lintDebug --no-daemon`.
  - Cek visual pada HP Portrait (Compact) dan Tablet Landscape (Expanded), baik saat 1 monitor maupun multi-monitor, serta host dengan & tanpa dukungan Fan.

---

## Tech Debt / Maintenance

- _Belum ada item — akan ditambahkan bertahap._

---

## Release Readiness Checklist

- [x] Update versi ke `v1.2.0` di `CHANGELOG.md`, packaging, `build.gradle.kts`, dan `site/`.
- [x] Jalankan `./scripts/daily-check.sh` & `./.agents/skills/ucp-release-and-packaging/scripts/preflight-release.sh` dan pastikan semua check lulus.
- [ ] Push branch `release/v1.2.0`, buka PR/MR ke `main` (protected), tunggu CI hijau & merge, lalu tag `v1.2.0` di `main`.
