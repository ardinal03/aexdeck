# Phase 1 — Foundation, Security, API, dan Device Pairing

Fase ini mencakup service backend, authentication, pairing, networking, state/persistence, dan integrasi Android foundation.

## P0

### TD-P1-01 — PIN tidak memiliki masa berlaku atau penggunaan tunggal
- **Status:** Tereksekusi
- **Dampak sebelum perbaikan:** PIN tidak kedaluwarsa dan dapat dipakai berulang untuk membuat token baru.
- **Evidence lama:** `backend/internal/api/handlers/pair.go:41-81`
- **Implementasi:**
  - Generator PIN tetap menghasilkan nilai 6-digit acak secara kriptografis dan sekarang mengembalikan error bila RNG gagal.
  - Startup menetapkan `pin_expires_at` 24 jam setelah PIN dibuat.
  - Pairing memakai operasi atomik `ConsumePairingPIN` yang memvalidasi PIN dan masa berlaku sebelum menambah client.
  - PIN serta `pin_expires_at` dihapus setelah pairing berhasil; PIN kedaluwarsa juga dibersihkan saat digunakan.
  - Penggunaan ulang mengembalikan `INVALID_PIN` dengan HTTP `401`.
- **Verifikasi:** Unit test `ConsumePairingPIN`, `ConsumePairingPINExpired`, dan generator PIN pada paket backend.

### TD-P1-02 — Transport REST/SSE masih cleartext
- **Status:** Tereksekusi
- **Dampak:** PIN dan Bearer token dapat terpantau pada jaringan LAN.
- **Evidence:**
  - `android/app/src/main/AndroidManifest.xml:9-15`
  - `android/app/src/main/java/com/ubuntucontrolpanel/core/network/SseClient.kt:46-50`
- **Implementasi:** Backend memakai HTTPS TLS 1.2+ dengan sertifikat ECDSA lokal persisten dan fingerprint SPKI SHA-256. Android memakai HTTPS, menolak cleartext, dan menyimpan fingerprint sebagai identity per perangkat. SSE memakai Authorization Bearer, bukan query parameter. mDNS mengiklankan scheme HTTPS dan fingerprint.
- **Verifikasi:** Go build/test; Android compile perlu JAVA_HOME; inspeksi manifest dan unit test akan memperbarui HTTPS.

### TD-P1-03 — Listener backend tidak dibatasi interface aman
- **Status:** Tereksekusi
- **Dampak:** Backend dapat diterima pada semua interface bila firewall tidak membatasi.
- **Evidence:** `backend/cmd/agent/main.go:116-123`
- **Implementasi:** Backend mendukung `listen_host` dan override `UCP_LISTEN_HOST`, memakai IP lokal eksplisit atau loopback dan 
et.JoinHostPort`. Installer membuat systemd drop-in untuk IP LAN aktif dan UFW dibatasi ke alamat tersebut.
- **Verifikasi:** Pengujian Go, pemeriksaan shell syntax, dan struktur unit systemd.

### TD-P1-04 — User-session desktop belum konsisten pada system-level service
- **Status:** Tereksekusi
- **Dampak:** Audio dan MPRIS dapat gagal karena service tidak memiliki sesi desktop yang benar.
- **Evidence:** `backend/deploy/systemd/ubuntu-control-panel.service:10-34`
- **Implementasi:** Installer mendeteksi sesi desktop aktif dan mengisi `XDG_RUNTIME_DIR` serta `DBUS_SESSION_BUS_ADDRESS` pada systemd drop-in. Audio dan MPRIS tidak lagi menyimulasikan sukses; kegagalan session dikembalikan sebagai error. Development memakai systemd `--user` dengan XDG runtime dan state.
- **Verifikasi:** Pengujian backend audio/MPRIS dan validasi shell/bash.

### TD-P1-05 — Lokasi persistent state tidak konsisten
- **Status:** Tereksekusi
- **Dampak:** Config, PIN, dan token dapat tersimpan di lokasi berbeda antara instalasi/dev mode.
- **Evidence:** `backend/internal/config/config.go:40-64`
- **Implementasi:** Sistem memakai `/var/lib/ubuntu-control-panel` untuk state, `/etc/ubuntu-control-panel` untuk konfigurasi, dan `/run/ubuntu-control-panel` untuk runtime. Development memakai `$XDG_STATE_HOME/ubuntu-control-panel` atau `~/.local/state/ubuntu-control-panel`, dengan konfigurasi `$XDG_CONFIG_HOME/ubuntu-control-panel` atau `~/.config/ubuntu-control-panel`. Env `UCP_CONFIG_PATH`, `UCP_STATE_DIR`, dan `UCP_CONFIG_DIR` memberikan precedence deterministik; write memakai file sementara + rename + mode 0600.

## P1

### TD-P1-06 — Revolusi pairing lama masih belum mengikuti pairing spec evolusi
- **Status:** Tereksekusi
- **Keputusan Final:** PIN 6-digit sekali pakai yang terikat TLS adalah model final P1/MVP. QR/public-key/challenge-response/approval ditunda sebagai evolusi fitur berikutnya.
- **Alasan:** Tidak mengubah transport dan kontrak P1 secara bersamaan; PIN sudah memiliki expiry, konsumsi atomik, dan TLS fingerprint identity.
- **Evidence:**
  - `backend/cmd/agent/main.go:74-103`
  - `backend/internal/api/handlers/pair.go:29-81`
- **Tindakan:** Pilih model resmi, lakukan migrasi dokumentasi, lalu implementasikan flow QR/public-key atau dokumentasikan PIN sebagai model final yang diterima.

### TD-P1-07 — Tidak ada device management
- **Status:** Tereksekusi
- **Implementasi:** Endpoint `GET/PATCH/DELETE /api/v1/devices/{id}` dengan nama, paired_at, last_seen_at, pairing_method, rename, dan revoke atomik.
- **Evidence:** `backend/internal/api/handlers/pair.go:84-127`

### TD-P1-08 — Gagal menyimpan revocation dapat dilaporkan sukses
- **Status:** Tereksekusi
- **Implementasi:** Revokasi self dan revoke-by-id mengembalikan HTTP 500 bila penyimpanan gagal; tidak ada perubahan sukses tanpa write atomik berhasil.
- **Evidence:** `backend/internal/api/handlers/pair.go:124-127`

### TD-P1-09 — Revokasi Android tidak atomic
- **Status:** Tereksekusi
- **Implementasi:** Credential lokal hanya dihapus setelah response revoke sukses. Jika server gagal atau offline, state credential tetap dipertahankan dan UI menyediakan retry.
- **Evidence:** `android/app/src/main/java/com/ubuntucontrolpanel/feature/settings/PairingViewModel.kt:121-135`

## P2

### TD-P1-10 — Keystore dapat fallback ke plaintext
- **Status:** Tereksekusi
- **Implementasi:** Tidak ada SharedPreferences plaintext fallback. Pembuatan EncryptedSharedPreferences dan commit credential yang gagal menghasilkan error.
- **Evidence:** `android/app/src/main/java/com/ubuntucontrolpanel/core/database/KeystoreStorage.kt:31-33`

### TD-P1-11 — `allowBackup` perlu dikonsentrasikan
- **Status:** Tereksekusi
- **Implementasi:** Backup eksplisit melalui `backup_rules.xml` dan `data_extraction_rules.xml`; secure prefs dan DataStore pairing state dikecualikan.
- **Evidence:** `android/app/src/main/AndroidManifest.xml:9-15`

### TD-P1-12 — Query parameter SSE membawa token
- **Status:** Tereksekusi
- **Implementasi:** SSE hanya memakai header `Authorization: Bearer` dan URL tidak memuat token.
- **Evidence:** `android/app/src/main/java/com/ubuntucontrolpanel/core/network/SseClient.kt:46-50`

### TD-P1-13 — mDNS discovery tidak memiliki lifecycle pemulihan penuh
- **Status:** Tereksekusi
- **Implementasi:** Discovery direstart saat Wi-Fi tersedia dan saat start discovery gagal; discovery dihentikan saat jaringan Wi-Fi hilang. Reconnect host dan backoff SSE dapat ditindaklanjuti pada P2.
