# Pairing System Specification

**Ubuntu Control Panel**

> **Status keputusan P1:** Dokument ini ditetapkan sebagai baseline evolusi, bukan kontrak implementasi aktif. Implementasi P1/MVP saat ini memakai PIN 6-digit sekali pakai + HTTPS certificate fingerprint + bearer token. QR/public-key/challenge-response/desktop approval ditunda sebagai evolusi terpisah.

| Metadata | Detail |
| :--- | :--- |
| **Status** | Ready for Implementation |
| **Scope** | MVP |
| **Platform** | Ubuntu Linux + Android |
| **Project** | `ubuntu-control-panel` |

---

## 1. Overview

Pairing System memungkinkan aplikasi Android terhubung dengan Ubuntu Control Panel secara aman, sederhana, dan otomatis.

MVP P1 menyediakan satu metode *initial pairing*:

1. **PIN Pairing — satu kali pakai** — Agent menampilkan PIN 6-digit, Android mengirim PIN melalui HTTPS, lalu menerima bearer token dan TLS fingerprint.

Untuk evolusi berikutnya, metode QR/public-key/challenge-response dapat ditambahkan tanpa mengubah registry perangkat dan bearer auth P1.

---

## 2. Goals

- Pairing dilakukan sekali untuk setiap perangkat.
- Mendukung PIN 6-digit sekali pakai sebagai metode initial pairing P1.
- Mendukung discovery otomatis melalui mDNS/DNS-SD.
- Mendukung recovery discovery saat jaringan Wi-Fi berubah.
- Mendukung multiple paired devices.
- Menyediakan rename, revoke, dan unpair.
- Menjaga keamanan komunikasi lokal melalui HTTPS dan bearer token.

---

## 3. Architecture

### 3.1 Components

| Component | Responsibility |
| :--- | :--- |
| **Pairing Manager** | Mengelola PIN 6-digit, expiry, dan consumsi atomik |
| **mDNS Discovery** | Menemukan Ubuntu melalui jaringan lokal |
| **Authentication Manager** | Mengelola bearer token dan revoke |
| **Device Registry** | Menyimpan identity hash, nama, dan metadata perangkat |
| **REST/SSE Server** | Menangani kontrol HTTPS dan stream metrics |
| **Connection Manager** | Mengelola host/port aktif dan rediscovery |

### 3.2 Technology

| Component | Technology |
| :--- | :--- |
| **Device Discovery** | mDNS / DNS-SD |
| **Initial Pairing** | PIN kriptografis 6-digit |
| **Communication** | HTTPS REST + SSE |
| **Authentication** | Bearer token + TLS certificate fingerprint |
| **Credential Storage (Android)** | EncryptedSharedPreferences berbasis Android Keystore |
| **Credential Storage (Ubuntu)** | State JSON terbatas permission 0600 |
| **Service Management** | systemd |

---

## 4. Pairing Method

### 4.1 PIN Pairing P1 (Model Final MVP)

1. Agent membuat PIN 6-digit kriptografis saat startup.
2. PIN berlaku 24 jam dan dibersihkan setelah dipakai atau kedaluwarsa.
3. Android mengirim PIN dan nama perangkat melalui `POST /api/v1/pair`.
4. Server mengonsumsi PIN atomik sebelum menambah device registry.
5. Server mengembalikan bearer token, `client_id`, `paired_at`, dan TLS SPKI fingerprint.
6. Android menyimpan bearer token hanya pada EncryptedSharedPreferences tanpa fallback plaintext.
7. Unpair menghapus registry server terlebih dahulu, lalu credential lokal.

### 4.2 Evolusi QR Code Pairing (Belum Diimplementasikan)

QR/public-key/challenge-response/desktop approval adalah jalur masa depan. Tidak boleh dilabeli sebagai fitur P1 yang sudah aktif.

---

## 5. Device Authentication

Setiap perangkat P1 memiliki `client_id` unik dan bearer token permanen sampai direvoke.

### Requirements P1

- Token permanen disimpan sebagai SHA-256 hash pada Ubuntu registry.
- Credential token disimpan aman melalui EncryptedSharedPreferences Android.
- Semua request REST/SSE kontrol wajib membawa Authorization Bearer.
- Revoke menghapus record registry sehingga autentikasi berikutnya ditolak.
- Public-key challenge-response adalah evolusi masa depan dan belum menjadi bagian P1.

## 6. Automatic Device Discovery

Setelah initial pairing, Android menyimpan host/port dan dapat memperbaruinya melalui mDNS.

### Discovery Flow P1

1. Ubuntu service mengiklankan layanan `_ubuntu-control-panel._tcp` melalui mDNS.
2. Android memulai discovery saat aplikasi aktif.
3. Android memperbarui host/port dari service yang berhasil di-resolve.
4. Android mempertahankan credential yang sudah paired jika discovery gagal.
5. Wi-Fi available/lost memulai atau menghentikan discovery; kegagalan discovery dijadwalkan untuk restart.

## 7. Automatic Reconnection

P1 menyediakan rediscovery host/port. SSE reconnect dengan backoff dan full connection state adalah bagian penguatan P2.

> Tidak boleh membuat pairing baru saat koneksi hanya terputus; gunakan credential dan registry yang sudah ada.

---

## 8. Device Management

Ubuntu Control Panel harus menyediakan manajemen perangkat.

### Features

- View paired devices.
- View device name.
- View device identifier.
- View pairing method.
- View connection status.
- View last connected timestamp.
- Rename device.
- Remove paired device.
- Revoke device authentication.

> Menghapus perangkat harus menghapus *trusted credentials* dari Device Registry.

---

## 9. User Interface

### Ubuntu Dashboard

**Menu:** Device Management

- PIN tersedia untuk pairing awal
- Paired Devices
- Rename Device
- Remove/Revoke Device

### Android Application

**Menu:** Device Connection

- Pair dengan PIN
- Paired Ubuntu Devices
- Connection Status
- Automatic Reconnection
- Unpair Device

### Connection States

| State | Description |
| :--- | :--- |
| **Disconnected** | Tidak terhubung |
| **Discovering** | Mencari Ubuntu |
| **Pairing** | Proses pairing berlangsung |
| **Pending Approval** | Menunggu persetujuan Ubuntu |
| **Authenticating** | Memverifikasi identitas |
| **Connecting** | Membuat koneksi |
| **Connected** | Koneksi berhasil |
| **Reconnecting** | Mencoba menghubungkan ulang |
| **Failed** | Koneksi gagal |

---

## 10. Security Requirements

- PIN temporary memiliki masa berlaku terbatas dan dipakai satu kali.
- PIN dibatalkan setelah berhasil atau kedaluwarsa.
- Bearer token permanen disimpan sebagai SHA-256 hash pada Ubuntu.
- Android menyimpan token dengan EncryptedSharedPreferences; plaintext fallback dilarang.
- Komunikasi kontrol memakai HTTPS dan fingerprint certificate SPKI SHA-256.
- Revoke langsung menghapus registry sehingga akses berikutnya ditolak.
- Android tidak menghapus credential lokal sebelum revoke server berhasil.
- Backup pairing credential dan state dikecualikan.
- Public-key QR/challenge-response bukan requirement P1 dan tidak boleh dianggap tersedia.

---

## 11. MVP Scope

### Included

- PIN 6-digit sekali pakai selama 24 jam.
- TLS 1.2+ dengan certificate identity fingerprint.
- Bearer token per perangkat.
- Device Registry.
- mDNS / DNS-SD discovery.
- REST/SSE authentication.
- Automatic reconnection dan discovery recovery sebagai bagian integrasi aktif/berikutnya.
- Multiple paired devices.
- Device management, unpair, dan revoke.

### Excluded

- Cloud account.
- Remote pairing over the internet.
- Internet-based device discovery.
- Bluetooth Classic and Bluetooth Low Energy pairing.
- USB pairing.
- QR/public-key/challenge-response pada implementasi P1 aktif.

---

## 12. Acceptance Criteria

1. Android dapat melakukan pairing menggunakan PIN 6-digit sekali pakai.
2. PIN kedaluwarsa 24 jam dan dikonsumsi atomik.
3. Pairing menghasilkan bearer token per perangkat dan TLS fingerprint.
4. Permanent credentials tersimpan EncryptedSharedPreferences tanpa fallback plaintext.
5. Android dapat menemukan Ubuntu secara otomatis melalui mDNS.
6. Android dapat terhubung tanpa memasukkan IP address.
7. Koneksi dapat pulih setelah Wi-Fi berubah atau discovery gagal.
8. Multiple Android devices dapat dipasangkan.
9. Ubuntu dapat mengganti nama dan *revoke* perangkat.
10. Perangkat yang di-*revoke* tidak dapat melakukan autentikasi kembali.
11. Tidak ada dependency atau flow pairing berbasis Bluetooth dalam MVP.

---

## 13. Implementation Priority

| Phase | Implementation |
| :--- | :--- |
| **Phase 1** | PIN architecture, TLS identity, device registry, dan revoke |
| **Phase 2** | SSE reconnect dan discovery lifecycle recovery |
| **Phase 3** | QR/public-key/challenge-response sebagai evolusi |
| **Phase 4** | Mobile desktop approval bila dipilih |
| **Phase 5** | Secure session transport lanjutan |

## 14. Final Architecture Decision

Untuk P1/MVP, PIN 6-digit sekali pakai adalah metode initial pairing final yang diterima. QR/public-key/challenge-response adalah target evolusi dan tidak boleh dianggap tersedia sampai diimplementasikan serta diuji.

Perangkat permanen disimpan dalam Device Registry dengan token hash; seluruh revoke aktual membatalkan registry server sebelum credential Android dihapus.
