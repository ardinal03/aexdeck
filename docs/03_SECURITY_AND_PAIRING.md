# Model Keamanan & Protokol Pairing

# Ubuntu Control Panel — Security & Pairing Architecture

Dokumen ini menjelaskan arsitektur keamanan, protokol pairing, model ancaman (*threat model*), dan strategi mitigasi resiko untuk **Ubuntu Control Panel**.

---

## 1. Prinsip Keamanan & Model Ancaman

Meskipun sistem beroperasi di dalam jaringan Wi-Fi lokal (*home/private LAN*), keamanan tetap menjadi prioritas utama untuk mencegah akses tak terotorisasi atau eksekusi perintah berbahaya.

### Prinsip Utama Keamanan
1. **Zero Public Exposure:** Agent hanya mendengarkan (*listen*) pada antarmuka LAN yang ditentukan dan tidak pernah dibuka ke internet publik.
2. **Strict Command Allowlist:** Mencegah eksekusi perintah shell arbitrer (*arbitrary shell execution*).
3. **Non-Root Execution:** Pemasangan sistem memakai pengguna dedikasi `ubuntu-control-panel`; mode development memakai `systemd --user`. Layanan tidak berjalan sebagai root.
4. **Isolasi Chrome CDP:** Port Remote Debugging Chrome (`9222`) terikat eksklusif ke `127.0.0.1` (loopback) dan hanya diakses secara internal oleh Ubuntu Agent.
5. **Transport Terenkripsi:** REST dan SSE memakai HTTPS TLS 1.2+ dengan sertifikat identity ECDSA persisten.
6. **Certificate Identity Pinning:** Fingerprint SPKI SHA-256 dikirim saat pairing, disimpan di Android, dan diverifikasi pada setiap koneksi.
7. **Token-Based Authentication:** Seluruh endpoint kontrol dan stream SSE (kecuali `/health` dan `/pair`) wajib menyertakan token `Bearer` yang valid melalui header.

---

## 2. Protokol Pairing & Alur Autentikasi

Proses pairing memastikan hanya tablet Huawei MatePad yang diizinkan pengguna yang dapat mengontrol desktop Ubuntu.

### Diagram Alur Pairing (Sequence Diagram)

```mermaid
sequenceDiagram
    autonumber
    actor User as Pengguna
    participant Android as Android Client (MatePad)
    participant Agent as Ubuntu Agent (Go)
    participant Keystore as Android Keystore
    participant Conf as Ubuntu Storage (~/.config)

    User->>Agent: Jalankan Ubuntu Agent (Agent generate PIN 6-digit & cetak ke log)
    Agent-->>User: Tampilkan PIN di Terminal / Journalctl (Misal: 482910)
    User->>Android: Buka Layar Koneksi & Masukkan IP + Port + PIN
    Android->>Agent: POST HTTPS /api/v1/pair { "pin": "482910", "client_name": "Huawei MatePad 11.5" }
    
    alt PIN Benar
        Agent->>Agent: Generasi Token Rahasia (ucp_tok_...)
        Agent->>Conf: Simpan SHA-256 Hash Token di ~/.config/ubuntu-control-panel/agent.json (Permission 0600)
        Agent-->>Android: Respons 200 OK { "auth_token": "ucp_tok_...", "client_id": "matepad-115-01" }
        Android->>Keystore: Enkripsi & Simpan Token dan fingerprint SPKI di Android Keystore
        Android-->>User: Tampilkan Status "Terhubung & Paired"
    else PIN Salah
        Agent-->>Android: Respons 401 Unauthorized { "code": "INVALID_PIN" }
        Android-->>User: Tampilkan Error "PIN Salah"
    end

    Note over Android,Agent: Transaksi Perintah Selanjutnya
    Android->>Agent: GET HTTPS /api/v1/system/snapshot (Header: Authorization: Bearer ucp_tok_...)
    Agent->>Conf: Verifikasi Token Hash
    Agent-->>Android: Respons Data Metrik (200 OK)
```

---

## 3. Penyimpanan Kredensial Aman

### A. Android Client (Huawei MatePad)
- Token autentikasi dienkripsi menggunakan **Android Keystore API** sebelum disimpan ke DataStore / EncryptedSharedPreferences.
- Kunci enkripsi dibuat secara acak di dalam Hardware-backed Security Module (TEE/SE pada MatePad) sehingga token tidak dapat dibaca oleh aplikasi lain maupun saat backup file.

### B. Ubuntu Agent
- Token yang diterbitkan disimpan dalam bentuk **SHA-256 Hash** pada file konfigurasi pengguna:
  `~/.local/state/ubuntu-control-panel/agent.json` untuk state development atau `/var/lib/ubuntu-control-panel/agent.json` untuk pemasangan sistem
- File konfigurasi wajib memiliki permission **`0600`** (`-rw-------`), sehingga hanya pengguna desktop yang sedang login yang dapat membaca atau mengubah file tersebut.

Contoh isi `agent.json`:
```json
{
  "server_port": 8080,
  "pairing_pin": "482910",
  "pin_expires_at": 1710003600,
  "paired_clients": [
    {
      "client_id": "matepad-115-01",
      "client_name": "Huawei MatePad 11.5",
      "auth_token_hash": "2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824",
      "paired_at": 1710000000
    }
  ]
}
```

---

## 4. Pengamanan Perintah & Validasi Input

### A. Allowlist Peluncur Aplikasi (Application Launcher)
Ubuntu Agent melarang keras eksekusi perintah shell bebas. Hanya aplikasi yang terdaftar dalam tabel allowlist internal yang dapat dijalankan:

```go
package applications

import (
	"errors"
	"os/exec"
)

var ErrAppNotAllowed = errors.New("APP_NOT_ALLOWED")

var ApplicationAllowlist = map[string]string{
	"chrome":         "/usr/bin/google-chrome-stable",
	"terminal":       "/usr/bin/gnome-terminal",
	"files":          "/usr/bin/nautilus",
	"system-monitor": "/usr/bin/gnome-system-monitor",
}

func LaunchApp(appID string) error {
	execPath, exists := ApplicationAllowlist[appID]
	if !exists {
		return ErrAppNotAllowed
	}
	cmd := exec.Command(execPath)
	return cmd.Start()
}
```

### B. Sanitasi Parameter Perintah Audio
Perintah pengaturan volume (`pactl set-sink-volume`) diverifikasi secara ketat agar nilai persentase berada di rentang **0% hingga 100%**:

```go
package audio

import (
	"errors"
	"fmt"
	"os/exec"
)

var ErrInvalidVolumeRange = errors.New("INVALID_PARAMETER")

func SetVolume(percent int) error {
	if percent < 0 || percent > 100 {
		return ErrInvalidVolumeRange
	}
	volumeStr := fmt.Sprintf("%d%%", percent)
	cmd := exec.Command("pactl", "set-sink-volume", "@DEFAULT_SINK@", volumeStr)
	return cmd.Run()
}
```

---

## 5. Isolasi Chrome DevTools Protocol (CDP)

- Google Chrome dijalankan dengan Remote Debugging Port terbatas pada loopback local:
  `--remote-debugging-port=9222 --remote-debugging-address=127.0.0.1`
- Ubuntu Agent bertindak sebagai proxy perantara (gateway) aman.
- Agent meng-parse struktur JSON dari CDP (`http://127.0.0.1:9222/json`) dan hanya mengekspos endpoint spesifik ke Android Client (seperti switch tab, close tab, reload tab).
- Client Android **tidak pernah diizinkan** mengirimkan perintah CDP JSON-RPC mentah ke Chrome.

---

## 6. Rotasi & Revokasi Token

1. Pengguna dapat mencabut pairing melalui `POST /api/v1/unpair` atau endpoint admin `DELETE /api/v1/devices/{id}`.
2. Revokasi hanya dilaporkan berhasil setelah konfigurasi token registry berhasil disimpan atomik.
3. Android hanya menghapus credential lokal setelah server merespons sukses.
4. Jika revoke server gagal/offline, credential Android tetap tersimpan dan dapat dicoba kembali.

---

## 7. Aturan Lifecycle PIN

- Agent membuat PIN 6-digit acak melalui `crypto/rand` pada setiap startup.
- Masa berlaku PIN adalah **24 jam** sejak dibuat (`pin_expires_at`).
- Validasi dan konsumsi PIN dilakukan secara atomik pada konfigurasi agar dua request simultan tidak dapat memakai PIN yang sama.
- PIN berhasil atau kedaluwarsa dibersihkan dari `agent.json`; PIN yang sudah dipakai atau kedaluwarsa mengembalikan `INVALID_PIN`.
- Jika pembangkitan randomness gagal, agent gagal startup dan tidak menggunakan fallback PIN statis.
