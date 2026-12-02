# CONNECTION_MANAGEMENT_SPEC.md

## 1. Overview

Ubuntu Control Panel menyediakan sistem manajemen koneksi agar Huawei Android Client dapat terhubung ke Ubuntu dan mengirimkan perintah macro.

Sistem dirancang agar tidak bergantung pada satu jenis transport koneksi tertentu.

**Prinsip utama:**
- Tidak mengunci koneksi pada Wi-Fi, LAN, atau Bluetooth.
- Tidak membutuhkan PIN atau QR Code.
- Mendukung koneksi dari Ubuntu maupun Huawei.
- Perangkat tepercaya dapat terhubung kembali tanpa pairing ulang.
- Identitas perangkat tetap sama meskipun IP Address atau MAC Address berubah.

## 2. Connection Architecture

Sistem menggunakan pendekatan **Transport-Agnostic Connection**.

Komponen utama:

### 2.1 Connection Manager
- Mengelola jalur komunikasi yang tersedia.
- Mendeteksi koneksi masuk dan keluar.
- Memilih jalur koneksi yang tersedia.
- Menangani reconnect dan perpindahan transport.
- Memisahkan mekanisme koneksi dari identitas perangkat.

### 2.2 Device Authentication
- Mengenali perangkat yang sudah dipercaya.
- Memvalidasi identitas perangkat menggunakan kriptografi.
- Menyimpan informasi perangkat tepercaya.
- Memungkinkan penghapusan perangkat.

### 2.3 Device Discovery
- Menemukan Ubuntu Control Panel melalui jaringan lokal.
- Mendukung mDNS sebagai mekanisme utama discovery Wi-Fi/LAN.
- Menyediakan mekanisme alternatif ketika mDNS tidak tersedia.
- Mendukung discovery melalui Bluetooth ketika transport tersebut digunakan.

### 2.4 Macro Engine
- Menerima perintah dari perangkat yang terautentikasi.
- Menjalankan macro di Ubuntu.
- Tidak bergantung pada transport yang digunakan.

## 3. Supported Connection Transports

### 3.1 Wi-Fi / Local Network

Menjadi jalur utama ketika Ubuntu dan Huawei berada pada jaringan lokal yang sama.

Karakteristik:
- Komunikasi langsung melalui IP lokal.
- Menggunakan mDNS untuk menemukan Ubuntu Control Panel.
- Tidak membutuhkan koneksi internet.
- Tidak membutuhkan server cloud.
- Tidak membutuhkan input IP secara manual.
- Mendukung perubahan IP Address secara dinamis.

Contoh:
- Ubuntu: `192.168.1.10`
- Huawei: `192.168.1.11`

### 3.2 LAN

Mendukung koneksi melalui jaringan kabel selama Ubuntu dan Huawei dapat berkomunikasi pada jaringan lokal yang sama.

LAN dan Wi-Fi menggunakan mekanisme komunikasi jaringan lokal yang sama.

### 3.3 Bluetooth

Disediakan sebagai jalur alternatif ketika Wi-Fi tidak tersedia atau tidak dapat digunakan.

Karakteristik:
- Mendukung komunikasi antarperangkat melalui Bluetooth.
- Menggunakan identitas perangkat yang sama dengan transport lainnya.
- Tidak mengharuskan pairing ulang pada level aplikasi jika perangkat sudah dipercaya.

## 4. Device Identity Management

### 4.1 Permanent Device Identity

Sistem tidak boleh menggunakan IP Address atau MAC Address sebagai identitas permanen perangkat.

Identitas perangkat harus menggunakan **Cryptographic Device Identity**.

Setiap perangkat memiliki:
- Device ID
- Public Key
- Private Key

Private Key tidak boleh dikirim ke perangkat lain.

Public Key digunakan untuk mengenali dan memverifikasi perangkat.

### 4.2 Dynamic IP Address Handling

IP Address merupakan alamat koneksi sementara, bukan identitas perangkat.

Ketentuan:
- Tidak menyimpan IP Address sebagai identitas permanen.
- Tidak mengandalkan IP Address yang pernah digunakan sebelumnya.
- Melakukan discovery ulang ketika alamat IP berubah.
- Memperbarui endpoint koneksi berdasarkan hasil discovery terbaru.
- Melakukan autentikasi ulang sebelum menerima koneksi.

### 4.3 Dynamic MAC Address Handling

Sistem harus mendukung MAC Address Randomization pada Android.

Ketentuan:
- MAC Address tidak boleh digunakan sebagai identitas perangkat.
- MAC Address hanya boleh digunakan sebagai informasi jaringan opsional.
- Perubahan MAC Address tidak boleh memicu pairing ulang.
- Perubahan MAC Address tidak boleh menghapus status trusted device.

### 4.4 Device Identity Consistency

Identitas perangkat harus tetap konsisten pada seluruh transport.

Contoh:
- Huawei terhubung melalui Wi-Fi.
- Huawei berpindah ke Bluetooth.
- Huawei mendapatkan IP Address baru.
- Huawei menggunakan MAC Address acak yang berbeda.

Seluruh kondisi tersebut harus tetap dikenali sebagai perangkat Huawei yang sama.

## 5. Device Discovery

### 5.1 mDNS Discovery

mDNS menjadi mekanisme utama untuk menemukan Ubuntu Control Panel melalui jaringan lokal.

Contoh service:

`_ubuntu-control._tcp.local`

Ketentuan:
- Ubuntu mengumumkan service yang tersedia.
- Huawei mencari service tersebut.
- Huawei memperoleh alamat dan port terbaru.
- Huawei dapat terhubung tanpa mengetahui IP Address secara manual.

### 5.2 Discovery Fallback

Jika mDNS tidak tersedia atau diblokir oleh jaringan:

- Connection Manager harus menyediakan mekanisme discovery alternatif.
- Sistem dapat menggunakan mekanisme pencarian perangkat pada jaringan lokal.
- Discovery alternatif tidak boleh mengubah identitas perangkat.
- Pengguna tidak diwajibkan memasukkan IP Address secara manual sebagai mekanisme normal.

### 5.3 Bluetooth Discovery

Bluetooth menggunakan mekanisme discovery tersendiri.

Identitas perangkat tetap diverifikasi menggunakan Cryptographic Device Identity setelah koneksi terbentuk.

## 6. Device Pairing and Trust

### 6.1 Initial Pairing

Pairing pertama kali dilakukan melalui persetujuan pengguna di Ubuntu Control Panel.

Ketentuan:
- Tidak menggunakan PIN.
- Tidak menggunakan QR Code.
- Tidak meminta input IP secara manual.
- Pengguna cukup menyetujui perangkat yang meminta akses.
- Perangkat membuat pasangan kunci kriptografi.
- Public Key perangkat disimpan sebagai identitas tepercaya.
- Private Key tetap berada pada perangkat pemiliknya.

### 6.2 Trusted Device

Setelah pairing pertama berhasil:
- Perangkat masuk ke daftar Known Devices.
- Koneksi berikutnya tidak membutuhkan persetujuan ulang.
- Autentikasi dilakukan secara otomatis.
- Perangkat dapat menggunakan transport berbeda tanpa pairing ulang.
- Perubahan IP atau MAC Address tidak menghapus status kepercayaan.

### 6.3 Device Removal

Ubuntu Control Panel menyediakan aksi Remove Device.

Ketika perangkat dihapus:
- Status kepercayaan perangkat dicabut.
- Kredensial perangkat tidak lagi diterima.
- Perangkat harus melalui proses pairing kembali.

## 7. Connection Flow

### 7.1 First Connection

1. Ubuntu Control Panel berjalan.
2. Connection Manager mengaktifkan transport yang tersedia.
3. Huawei menemukan Ubuntu Control Panel.
4. Huawei meminta koneksi.
5. Ubuntu menampilkan permintaan persetujuan.
6. Pengguna menyetujui perangkat.
7. Public Key perangkat disimpan.
8. Koneksi terbentuk.

### 7.2 Subsequent Connection

1. Ubuntu dan Huawei menemukan satu sama lain.
2. Huawei menekan Connect atau Ubuntu memulai koneksi.
3. Connection Manager memilih transport yang tersedia.
4. Device Authentication memvalidasi identitas perangkat.
5. Koneksi diterima tanpa pairing ulang.

### 7.3 Connection Recovery

Jika jalur koneksi aktif terputus:

1. Connection Manager mendeteksi koneksi terputus.
2. Sistem mencari transport alternatif yang tersedia.
3. Sistem melakukan discovery ulang jika diperlukan.
4. Sistem memvalidasi identitas perangkat.
5. Sistem mencoba membangun ulang koneksi.
6. Jika tidak ada jalur yang tersedia, status perangkat menjadi Offline.

## 8. Transport Selection

Prioritas koneksi:

1. Wi-Fi / Local Network
2. LAN
3. Bluetooth

Ketentuan:
- Wi-Fi menjadi jalur utama ketika kedua perangkat berada di jaringan lokal yang sama.
- LAN dapat digunakan ketika tersedia.
- Bluetooth menjadi jalur alternatif.
- Sistem tidak boleh mengunci identitas perangkat pada satu transport.
- Perpindahan transport tidak membutuhkan pairing ulang.
- Perubahan IP Address atau MAC Address tidak boleh memengaruhi autentikasi perangkat.

## 9. Ubuntu Control Panel UI

UI dibuat minimal dan berfokus pada manajemen koneksi.

### 9.1 Host Status
Menampilkan status Ubuntu Control Panel:
- Running
- Waiting for Connection
- Connection Available

### 9.2 Known Devices
Menampilkan perangkat yang sudah dipercaya:
- Device Name
- Connection Status
- Active Transport

### 9.3 Device Actions
- Connect
- Disconnect
- Remove Device

### 9.4 Incoming Connection
Menampilkan permintaan persetujuan ketika perangkat baru meminta akses.

Tidak diperlukan dashboard monitoring sistem, grafik performa, atau halaman pengaturan yang kompleks.

## 10. Security Requirements

- Seluruh koneksi harus melalui autentikasi perangkat.
- Gunakan identitas perangkat berbasis kriptografi.
- Private Key tidak boleh dikirim melalui jaringan.
- IP Address tidak boleh digunakan sebagai identitas perangkat.
- MAC Address tidak boleh digunakan sebagai identitas perangkat.
- Kredensial harus disimpan dengan aman.
- Gunakan komunikasi terenkripsi dan autentikasi dua arah.
- Perangkat yang sudah dihapus tidak boleh terhubung kembali menggunakan kredensial lama.
- Perintah macro hanya boleh diterima dari perangkat yang terautentikasi.

## 11. Scope Exclusions

Tidak termasuk dalam spesifikasi ini:
- Implementasi UI Android.
- Implementasi macro editor.
- Pembuatan macro.
- Dashboard monitoring sistem Ubuntu.
- Sinkronisasi melalui cloud.
- Remote connection melalui internet.
- Multi-user management.
- Advanced network configuration.

## 12. Acceptance Criteria

- [ ] Ubuntu dapat menerima koneksi dari Huawei melalui Wi-Fi lokal.
- [ ] Ubuntu dapat ditemukan tanpa input IP manual.
- [ ] Pairing pertama tidak membutuhkan PIN atau QR Code.
- [ ] Pairing pertama membutuhkan persetujuan pengguna.
- [ ] Trusted device dapat terhubung kembali tanpa pairing ulang.
- [ ] Identitas perangkat menggunakan Cryptographic Device Identity.
- [ ] Perubahan IP Address tidak membutuhkan pairing ulang.
- [ ] MAC Address Randomization tidak membutuhkan pairing ulang.
- [ ] Identitas perangkat tetap sama pada transport berbeda.
- [ ] mDNS dapat digunakan untuk discovery jaringan lokal.
- [ ] Tersedia discovery fallback ketika mDNS tidak tersedia.
- [ ] Wi-Fi menjadi transport utama pada jaringan lokal.
- [ ] Bluetooth dapat digunakan sebagai transport alternatif.
- [ ] LAN dapat digunakan sebagai transport jaringan lokal.
- [ ] Connection Manager dapat mendeteksi koneksi terputus.
- [ ] Known Devices menampilkan status dan transport aktif.
- [ ] Perangkat dapat dihapus dari daftar trusted devices.
- [ ] Macro Engine tidak bergantung pada transport komunikasi.

---

**Design Principle:**

One Device Identity, Multiple Connection Transports, Dynamic Discovery, One Connection Manager.