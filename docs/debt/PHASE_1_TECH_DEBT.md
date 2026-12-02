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
- **Status:** Belum dieksekusi
- **Dampak:** Backend dapat diterima pada semua interface bila firewall tidak membatasi.
- **Evidence:** `backend/cmd/agent/main.go:116-123`
- **Tindakan:** Pilih binding yang eksplisit: loopback untuk koneksi browser lokal atau subnet/valid interface yang dikonfigurasi untuk Android LAN.

### TD-P1-04 — User-session desktop belum konsisten pada system-level service
- **Status:** Sebagian—service system-level sudah ada, desktop session integration belum lengkap
- **Dampak:** Audio dan MPRIS dapat gagal karena service tidak memiliki sesi desktop yang benar.
- **Evidence:** `backend/deploy/systemd/ubuntu-control-panel.service:10-34`
- **Tindakan:** Jalankan service dalam sesi desktop yang sesuai, atau inject `DBUS_SESSION_BUS_ADDRESS`, `XDG_RUNTIME_DIR`, dan user/group yang tepat secara aman.

### TD-P1-05 — Lokasi persistent state tidak konsisten
- **Status:** Belum dieksekusi
- **Dampak:** Config, PIN, dan token dapat tersimpan di lokasi berbeda antara instalasi/dev mode.
- **Evidence:** `backend/internal/config/config.go:40-64`
- **Tindakan:** Tetapkan satu hierarchy config/state yang deterministik untuk system service dan development.

## P1

### TD-P1-06 — Revolusi pairing lama masih belum mengikuti pairing spec evolusi
- **Status:** Belum dieksekusi
- **Dampak:** Tidak ada QR, public-key identity, challenge-response, approval, atau secure session.
- **Evidence:**
  - `backend/cmd/agent/main.go:74-103`
  - `backend/internal/api/handlers/pair.go:29-81`
- **Tindakan:** Pilih model resmi, lakukan migrasi dokumentasi, lalu implementasikan flow QR/public-key atau dokumentasikan PIN sebagai model final yang diterima.

### TD-P1-07 — Tidak ada device management
- **Status:** Belum dieksekusi
- **Dampak:** Tidak dapat meninjau, menamai, atau mencabut satu perangkat tanpa sisi lain menghapus seluruh state terkait.
- **Evidence:** `backend/internal/api/handlers/pair.go:84-127`
- **Tindakan:** Tambahkan daftar/rename/revoke device dan token identity per perangkat.

### TD-P1-08 — Gagal menyimpan revocation dapat dilaporkan sukses
- **Status:** Belum dieksekusi
- **Dampak:** Token server dapat tetap aktif meskipun Android menganggap pairing dibatalkan.
- **Evidence:** `backend/internal/api/handlers/pair.go:124-127`
- **Tindakan:** Jangan ignore error `SaveConfig`; gunakan response error dan rollback/consistency policy.

### TD-P1-09 — Revokasi Android tidak atomic
- **Status:** Belum dieksekusi
- **Dampak:** Android dapat menghapus credential lokal saat server gagal atau tidak menerima unpair.
- **Evidence:** `android/app/src/main/java/com/ubuntucontrolpanel/feature/settings/PairingViewModel.kt:121-135`
- **Tindakan:** Pertahankan credential jika unpair server gagal; dukung retry/unpair pending secara eksplisit.

## P2

### TD-P1-10 — Keystore dapat fallback ke plaintext
- **Status:** Belum dieksekusi
- **Dampak:** Credential/preferences dapat tersimpan tanpa EncryptedSharedPreferences jika EncryptedSharedPreferences gagal.
- **Evidence:** `android/app/src/main/java/com/ubuntucontrolpanel/core/database/KeystoreStorage.kt:31-33`
- **Tindakan:** Jangan fallback ke plaintext. Gagal menyimpan harus menghasilkan error dan tidak menyimpan credential baru.

### TD-P1-11 — `allowBackup` perlu dikonsentrasikan
- **Status:** Belum dieksekusi
- **Dampak:** Android backup dapat membawa preferences atau credential tertentu bila lifecycle policy berubah.
- **Evidence:** `android/app/src/main/AndroidManifest.xml:9-15`
- **Tindakan:** Tetapkan backup rules eksplisit dan eksklusi yang memadai untuk pairing credentials.

### TD-P1-12 — Query parameter SSE membawa token
- **Status:** Belum dieksekusi
- **Dampak:** Bearer token dapat muncul pada log proxy, history, atau diagnostic artifacts.
- **Evidence:** `android/app/src/main/java/com/ubuntucontrolpanel/core/network/SseClient.kt:46-50`
- **Tindakan:** Utamakan header Bearer yang kompatibel di SSE client atau implementasikan pendekatan event stream yang aman.

### TD-P1-13 — mDNS discovery tidak memiliki lifecycle pemulihan penuh
- **Status:** Belum dieksekusi
- **Dampak:** Perubahan Wi-Fi, IP, atau backend dapat membuat host tidak terjangkau tanpa pairing ulang.
- **Evidence:**
  - `android/app/src/main/java/com/ubuntucontrolpanel/feature/settings/PairingViewModel.kt:39-60`
  - `android/app/src/main/java/com/ubuntucontrolpanel/core/network/NsdDiscoveryManager.kt:93-103`
- **Tindakan:** Jadikan discovery service-lifecycle global dengan restart saat Wi-Fi berubah dan rediscovery saat host gagal.
