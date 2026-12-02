# Pairing System Specification

**Ubuntu Control Panel**

| Metadata | Detail |
| :--- | :--- |
| **Status** | Ready for Implementation |
| **Scope** | MVP |
| **Platform** | Ubuntu Linux + Android |
| **Project** | `ubuntu-control-panel` |

---

## 1. Overview

Pairing System memungkinkan aplikasi Android terhubung dengan Ubuntu Control Panel secara aman, sederhana, dan otomatis.

MVP menyediakan satu metode *initial pairing*:

1. **QR Code Pairing** — metode utama dan satu-satunya metode pairing yang didukung.

Setelah pairing berhasil, komunikasi kontrol menggunakan Wi-Fi melalui **Secure WebSocket**.

---

## 2. Goals

- Pairing hanya dilakukan satu kali per perangkat.
- Tidak memerlukan konfigurasi IP address manual.
- Mendukung QR Code pairing.
- Mendukung *automatic device discovery*.
- Mendukung *automatic reconnection*.
- Mendukung *multiple Android devices*.
- Menyediakan mekanisme *revoke* dan *unpair*.
- Menjaga keamanan komunikasi lokal.

---

## 3. Architecture

### 3.1 Components

| Component | Responsibility |
| :--- | :--- |
| **Pairing Manager** | Mengelola proses pairing QR Code |
| **QR Pairing Provider** | Menghasilkan QR Code dan temporary token |
| **mDNS Discovery** | Menemukan Ubuntu melalui jaringan lokal |
| **Authentication Manager** | Mengelola autentikasi perangkat |
| **Device Registry** | Menyimpan perangkat yang telah dipasangkan |
| **WebSocket Server** | Menangani komunikasi Android dan Ubuntu |
| **Connection Manager** | Mengelola koneksi dan reconnection |

### 3.2 Technology

| Component | Technology |
| :--- | :--- |
| **Device Discovery** | mDNS / DNS-SD |
| **QR Pairing** | QR Code |
| **Communication** | WebSocket Secure (WSS) |
| **Authentication** | Public-key cryptography |
| **Credential Storage (Android)** | Android Keystore |
| **Credential Storage (Ubuntu)** | Restricted-permission local storage |
| **Service Management** | systemd |

---

## 4. Pairing Method

### 4.1 QR Code Pairing

#### Ubuntu Flow

1. Pengguna membuka Ubuntu Control Panel.
2. Memilih **Add Device**.
3. Ubuntu membuat *temporary pairing session*.
4. Sistem menghasilkan QR Code.
5. QR Code ditampilkan pada dashboard.
6. Ubuntu menunggu permintaan pairing.
7. Ubuntu menampilkan identitas Android.
8. Pengguna memberikan persetujuan.
9. Kedua perangkat menyelesaikan autentikasi.
10. Perangkat disimpan sebagai *trusted device*.

#### Android Flow

1. Pengguna membuka aplikasi.
2. Memilih **Pair New Device**.
3. Memindai QR Code Ubuntu.
4. Android memvalidasi informasi pairing.
5. Android mengirim *pairing request*.
6. Pengguna menunggu persetujuan Ubuntu.
7. Android menerima hasil autentikasi.
8. Kredensial disimpan melalui Android Keystore.
9. Perangkat masuk ke daftar *paired devices*.

#### QR Payload

Informasi minimal:

- Protocol identifier.
- Protocol version.
- Ubuntu device identifier.
- Pairing session identifier.
- Temporary pairing token.
- Ubuntu public key atau fingerprint.
- Connection endpoint.

> **Penting:** Temporary token tidak boleh digunakan sebagai *permanent device credential*.

---

## 5. Device Authentication

Setiap perangkat memiliki identitas kriptografis tersendiri.

### Requirements

- Setiap Android device memiliki *key pair* unik.
- Private key disimpan menggunakan Android Keystore.
- Ubuntu memverifikasi identitas perangkat melalui public key.
- Setiap perangkat memiliki *unique device identifier*.
- Permanent authentication tidak menggunakan *temporary pairing token*.
- Semua koneksi kontrol wajib melalui autentikasi.
- Perangkat yang telah di-*revoke* tidak dapat melakukan autentikasi kembali.

> Gunakan mekanisme *challenge-response* berbasis *public-key cryptography* untuk membuktikan kepemilikan private key.

---

## 6. Automatic Device Discovery

Setelah *initial pairing*, Android tidak perlu melakukan pairing ulang.

### Discovery Flow

1. Ubuntu service berjalan ketika sistem boot.
2. Ubuntu mengumumkan layanan melalui mDNS / DNS-SD.
3. Android mencari layanan Ubuntu pada jaringan lokal.
4. Android menemukan Ubuntu berdasarkan *service identifier*.
5. Android melakukan autentikasi.
6. Secure WebSocket dibuat.
7. Connection status berubah menjadi **Connected**.

### Requirements

- Tidak memerlukan input IP address manual.
- Mendukung perubahan IP address.
- Mendukung beberapa Ubuntu devices.
- Discovery berjalan selama aplikasi aktif.
- Kegagalan discovery tidak menghapus *paired credentials*.

---

## 7. Automatic Reconnection

Jika koneksi terputus:

1. Android mendeteksi koneksi terputus.
2. Connection Manager menjalankan discovery ulang.
3. Android mencari Ubuntu yang telah dipercaya.
4. Android melakukan autentikasi ulang.
5. Secure WebSocket dibuat kembali.
6. Status berubah menjadi **Connected**.

> Gunakan *exponential backoff* dengan batas maksimum interval retry. Tidak boleh membuat *pairing session* baru ketika koneksi terputus.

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

- Add Device
- QR Code Pairing
- Pending Pairing Requests
- Paired Devices
- Remove Device

### Android Application

**Menu:** Device Connection

- Pair New Device
- Scan QR Code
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

- Temporary pairing token memiliki masa berlaku terbatas.
- Pairing token hanya dapat digunakan satu kali.
- Pairing session harus dibatalkan setelah timeout.
- Ubuntu wajib meminta persetujuan pengguna.
- Tidak boleh menyimpan *permanent credential* dalam QR payload.
- Komunikasi kontrol harus menggunakan enkripsi.
- Public key harus diverifikasi sebelum dipercaya.
- Revoke harus langsung membatalkan akses perangkat.
- Local network discovery tidak otomatis memberikan hak akses.

---

## 11. MVP Scope

### Included

- QR Code pairing.
- Ubuntu pairing approval.
- Public-key device authentication.
- Device Registry.
- mDNS / DNS-SD discovery.
- Secure WebSocket authentication.
- Automatic connection.
- Automatic reconnection.
- Multiple paired devices.
- Device management.
- Unpair and revoke.

### Excluded

- Cloud account.
- Remote pairing over the internet.
- Internet-based device discovery.
- Bluetooth Classic and Bluetooth Low Energy pairing.
- USB pairing.
- PIN-only authentication.
- Cross-network automatic discovery.

---

## 12. Acceptance Criteria

1. Android dapat melakukan pairing menggunakan QR Code.
2. Ubuntu selalu meminta persetujuan sebelum menerima perangkat baru.
3. QR pairing menghasilkan identitas perangkat yang trusted dan aman.
4. Permanent credentials tersimpan dengan aman.
5. Android dapat menemukan Ubuntu secara otomatis melalui mDNS.
6. Android dapat terhubung tanpa memasukkan IP address.
7. Koneksi dapat pulih setelah jaringan terputus.
8. Multiple Android devices dapat dipasangkan.
9. Ubuntu dapat menghapus dan *revoke* perangkat.
10. Perangkat yang di-*revoke* tidak dapat melakukan autentikasi kembali.
11. Tidak ada dependency atau flow pairing berbasis Bluetooth dalam MVP.

---

## 13. Implementation Priority

| Phase | Implementation |
| :--- | :--- |
| **Phase 1** | Pairing architecture dan device identity |
| **Phase 2** | QR Code pairing |
| **Phase 3** | Authentication dan Device Registry |
| **Phase 4** | mDNS discovery |
| **Phase 5** | Secure WebSocket connection |
| **Phase 6** | Automatic reconnection |
| **Phase 7** | Device management dan security validation |

---

## 14. Final Architecture Decision

QR Code adalah satu-satunya metode *initial pairing* dalam MVP. Implementasi Bluetooth tidak termasuk scope MVP dan dapat dipertimbangkan sebagai fitur masa depan setelah kebutuhan MVP terpenuhi.

Pairing, autentikasi, dan Device Registry menggunakan satu sistem identitas. Setelah pairing, seluruh komunikasi kontrol menggunakan Wi-Fi melalui Secure WebSocket.

> **Primary Principle:** *Pair Once, Connect Automatically.*