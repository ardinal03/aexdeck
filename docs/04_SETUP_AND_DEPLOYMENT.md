# Panduan Setup & Deployment

# Ubuntu Control Panel — Setup & Deployment Guide

Dokumen ini berisi panduan langkah demi langkah untuk mengkompilasi, mengonfigurasi, dan memasang **Ubuntu Control Panel** di laptop HP OMEN Ubuntu serta **Android Client** di tablet Huawei MatePad 11.5.

---

## 1. Prasyarat Perangkat Keras & Lunak

### Host Ubuntu (HP OMEN 15)
- **Sistem Operasi:** Ubuntu 26.04 LTS (atau 22.04 / 24.04 LTS).
- **Go Environment:** Go versi 1.22 atau yang lebih baru (`go version`).
- **Audio Utility:** `pactl` (bagian dari `pulseaudio-utils` / `pipewire-pulse`).
- **NVIDIA Driver:** Perintah `nvidia-smi` dapat berjalan di terminal.
- **Browser:** Google Chrome terpasang.

### Client Android (Huawei MatePad 11.5 PaperMatte)
- **Sistem Operasi:** HarmonyOS / Android-compatible environment.
- **Jaringan:** Terhubung ke jaringan Wi-Fi lokal yang sama dengan laptop Ubuntu.
- **Tools Opsional:** `adb` (Android Debug Bridge) pada laptop untuk instalasi APK cepat.

---

## 2. Setup & Deployment Ubuntu Control Panel (Backend Go)

### Cara Cepat (Otomatis & Desktop Launcher)

Anda dapat menjalankan skrip automasi serba-bisa tanpa memerlukan perintah `sudo`:

```bash
./start.sh
```

Atau cukup **klik 2x** pada icon **`Ubuntu Control Panel`** yang muncul di **Desktop Ubuntu** atau **Menu Aplikasi**.

Skrip ini akan secara otomatis:
1. Memeriksa dependensi sistem (`go`, `pactl`, `jq`, `curl`).
2. Mengkompilasi binary Go agent ke `backend/bin/ubuntu-control-panel`.
3. Mendaftarkan dan mengaktifkan service user systemd (`ubuntu-control-panel.service`).
4. Membuat launcher `.desktop` di `~/Desktop` dan `~/.local/share/applications/`.
5. Menampilkan **Alamat IP Host** dan **PIN Pairing 6-digit** aktif untuk dikoneksikan ke tablet Huawei MatePad.

---

### Langkah Manual (Manual Step-by-Step)

#### Langkah 1: Kompilasi Binary Go Agent
Buka terminal di laptop Ubuntu dan jalankan perintah berikut:

```bash
cd /path/to/ubuntu-control-panel/backend

# Download dependensi Go
go mod download

# Kompilasi binary agent ke folder bin/
mkdir -p bin
go build -o bin/ubuntu-control-panel cmd/agent/main.go

# Berikan izin eksekusi pada binary
chmod +x bin/ubuntu-control-panel
```

---

### Langkah 2: Pilihan Layanan Systemd
Untuk development, sistemd `--user` menjaga agent tetap memakai sesi desktop pengguna. Untuk pemasangan permanen, installer menyediakan layanan sistem terpisah dengan state di `/var/lib`.

1. Buat file service systemd di direktori user:
```bash
mkdir -p ~/.config/systemd/user
nano ~/.config/systemd/user/ubuntu-control-panel.service
```

2. Isi file `ubuntu-control-panel.service` dengan konfigurasi berikut (menggunakan specifier `%h` yang otomatis meresolusi direktori home pengguna):
```ini
[Unit]
Description=Ubuntu Control Panel Agent Daemon
After=network.target sound.target

[Service]
Type=simple
ExecStart=%h/projects/ubuntu-control-panel/backend/bin/ubuntu-control-panel
WorkingDirectory=%h/projects/ubuntu-control-panel/backend
Restart=on-failure
RestartSec=3
Environment=PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin
Environment=XDG_RUNTIME_DIR=/run/user/%U

[Install]
WantedBy=default.target
```
*(Catatan: Sesuaikan path `projects/ubuntu-control-panel` jika lokasi proyek Anda berbeda).*

3. Muat ulang daemon systemd user dan aktifkan service:
```bash
systemctl --user daemon-reload
systemctl --user enable --now ubuntu-control-panel.service
```

4. Periksa status jalannya service:
```bash
systemctl --user status ubuntu-control-panel.service
```

---

### Langkah 3: Konfigurasi UFW Firewall (Jika UFW Aktif)
Buka port HTTPS `8080` hanya untuk IP LAN Ubuntu yang terdeteksi. Jangan membuka wildcard kecuali firewall dan binding dikonfigurasi secara sengaja:

```bash
# Opsi A: Buka port 8080 untuk semua LAN lokal
sudo ufw allow 8080/tcp comment 'Ubuntu Control Panel Agent'

# Opsi B: Buka port 8080 khusus untuk IP MatePad (Misal: 192.168.1.150)
sudo ufw allow from 192.168.1.150 to any port 8080 proto tcp
```

---

## 3. Konfigurasi Google Chrome CDP (Chrome DevTools Protocol)

Agar agent dapat mengontrol tab Chrome, Chrome perlu dijalankan dengan opsi remote debugging aktif pada port `9222`.

### Langkah Konfigurasi Launcher Chrome
1. Salin file desktop Chrome ke direktori local user:
```bash
mkdir -p ~/.local/share/applications
cp /usr/share/applications/google-chrome.desktop ~/.local/share/applications/
```

2. Edit file `.desktop` tersebut:
```bash
nano ~/.local/share/applications/google-chrome.desktop
```

3. Cari baris `Exec=/usr/bin/google-chrome-stable %U` dan tambahkan flag CDP:
```text
Exec=/usr/bin/google-chrome-stable --remote-debugging-port=9222 --remote-debugging-address=127.0.0.1 %U
```

4. Uji ketersediaan CDP di terminal:
```bash
curl http://127.0.0.1:9222/json
```
*Jika merespons daftar array JSON tab Chrome, konfigurasi CDP telah berhasil.*

---

## 4. Setup & Deployment Android Client (APK)

### Langkah 1: Build APK Menggunakan Gradle
Buka terminal di direktori proyek Android:

```bash
cd /path/to/ubuntu-control-panel/android

# Jalankan unit test terlebih dahulu untuk memastikan code sehat
./gradlew test

# Kompilasi APK Release
./gradlew assembleRelease
```
*File APK yang dihasilkan berada di:*
`android/app/build/outputs/apk/release/app-release.apk`

---

### Langkah 2: Instalasi APK ke Huawei MatePad 11.5

#### Opsi A: Menggunakan ADB (Rekomendasi)
Sambungkan Huawei MatePad via kabel USB (aktifkan USB Debugging) atau via Wireless ADB:

```bash
adb devices
adb install -r android/app/build/outputs/apk/release/app-release.apk
```

#### Opsi B: Manual Transfer Sideload
1. Salin file `app-release.apk` ke penyimpanan tablet melalui Flashdrive / Wi-Fi Transfer.
2. Buka File Manager di MatePad dan ketuk file `.apk` untuk menginstalnya.

---

## 5. Prosedur Uji Coba Koneksi Pertama (First Run Checklist)

1. **Dapatkan Alamat IP Ubuntu:**
   Jalankan `hostname -I` di terminal Ubuntu (misal: `192.168.1.100`).
2. **Lihat PIN Pairing Agent:**
   Jalankan perintah log berikut untuk melihat PIN 6-digit yang dihasilkan agent saat startup:
   ```bash
   journalctl --user -u ubuntu-control-panel -n 30 -f
   ```
   *(Contoh log: `INFO Ubuntu Control Panel started. PIN: 482910`)*
3. **Hubungkan Android App:**
   - Buka aplikasi **Ubuntu Control Panel** di Huawei MatePad.
   - Masukkan IP Host (`192.168.1.100`) dan Port (`8080`).
   - Masukkan PIN `482910` lalu ketuk **Hubungkan & Pair**.
4. **Verifikasi:**
   - Indikator koneksi di antarmuka MatePad akan berubah menjadi hijau (**Connected**).
   - Metrik CPU, RAM, GPU, dan Uptime di Dashboard akan ter-update secara real-time.

---

## 6. Panduan Troubleshooting (Troubleshooting Guide)

| Masalah / Error | Kemungkinan Penyebab | Langkah Penyelesaian |
| :--- | :--- | :--- |
| **Tidak dapat terhubung ke Agent (`Connection Refused`)** | 1. Service `ubuntu-control-panel` mati.<br>2. Port 8080 terblokir UFW.<br>3. IP Ubuntu berubah. | 1. Cek `systemctl --user status ubuntu-control-panel`.<br>2. Cek `sudo ufw status`.<br>3. Cek `hostname -I` ulang. |
| **Tab Chrome tidak muncul / `503 CHROME_CDP_UNAVAILABLE`** | Chrome belum dijalankan dengan flag `--remote-debugging-port=9222`. | 1. Tutup seluruh instans Chrome (`pkill chrome`).<br>2. Jalankan Chrome dari terminal: `google-chrome --remote-debugging-port=9222 --remote-debugging-address=127.0.0.1`.<br>3. Cek `curl http://127.0.0.1:9222/json`. |
| **Kontrol Volume gagal (`AUDIO_SERVICE_ERROR`)** | `pactl` tidak terinstall atau `XDG_RUNTIME_DIR` belum ter-export di systemd. | 1. Inisialisasi audio utils: `sudo apt install pulseaudio-utils`.<br>2. Pastikan `Environment=XDG_RUNTIME_DIR=/run/user/%U` ada di `ubuntu-control-panel.service`. |
| **Metrik GPU NVIDIA bernilai null** | Driver NVIDIA atau `nvidia-smi` tidak ditemukan. | Jalankan `nvidia-smi` di terminal. Pastikan driver GPU terinstall dengan benar. |
