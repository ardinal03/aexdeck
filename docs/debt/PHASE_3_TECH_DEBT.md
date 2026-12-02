# Phase 3 — Hardening, Testing, Release, dan Konsistensi

Fase ini mencakup operasional produksi, hardening, UI polish, testing end-to-end, dokumentasi, packaging, dan release.

## P0

### TD-P3-01 — Belum ada TLS/identity verification release yang final
- **Status:** Belum dieksekusi
- **Dampak:** Koneksi LAN belum aman dan tidak memiliki server identity yang terverifikasi.
- **Tindakan:** Tentukan arsitektur transport final dan sertakan sebagai acceptance gate release.
- **Catatan:** Debt lintas fase P1-02 diprioritaskan ulang sebagai P0 pada batas rilis.

## P1

### TD-P3-02 — Checklist Phase 3 belum seluruhnya selesai
- **Status:** Belum dieksekusi
- **Dampak:** UI polish, integration testing, dan release masih belum dapat dipastikan lengkap.
- **Evidence:** `docs/plan/PHASE_3_IMPLEMENTATION.md:80-89`
- **Tindakan:** Ubah checklist menjadi acceptance criteria yang terukur dan review ulang implementation plane.

### TD-P3-03 — Kebenaran state media/browser/sse belum memiliki contract end-to-end
- **Status:** Sebagian
- **Dampak:** Android dapat menampilkan status sukses meskipun backend/CDP/D-Bus gagal.
- **Tindakan:** Tambahkan status availability, unavailable reason, retry, dan stale-data marker lintas API.

### TD-P3-04 — Kontrak health tidak memiliki typed end-to-end
- **Status:** Belum dieksekusi
- **Dampak:** Perbedaan tipe backend/Android dapat tetap bocor sampai runtime.
- **Tindakan:** Tambahkan generated/shared schema atau contract test minimal pada CI; DTO Android dibentuk ulang secara typed.

### TD-P3-05 — Installer operasional belum memiliki validasi dependency yang lengkap
- **Status:** Belum dieksekusi
- **Dampak:** Install dapat gagal diam-diam atau bergantung pada package yang tidak terdeteksi.
- **Evidence:**
  - `backend/scripts/install.sh:17-20`
  - `backend/scripts/install.sh:35-46`
- **Tindakan:** Validasi `go`, `jq`, systemctl, Chrome, audio tools, dan D-Bus dependencies sebelum install.

## P2

### TD-P3-06 — Dokumentasi startup campuran antara user dan system service
- **Status:** Belum dieksekusi
- **Dampak:** Operator mengikuti instruksi lama yang tidak cocok dengan unit service saat ini.
- **Evidence:**
  - `README.md:25-49`
  - `docs/04_SETUP_AND_DEPLOYMENT.md:67-105`
  - `backend/deploy/systemd/ubuntu-control-panel.service`
- **Tindakan:** Pilih satu model final dan sinkronkan README, install script, systemd unit, dan troubleshooting.

### TD-P3-07 — Naming binary tidak konsisten
- **Status:** Belum dieksekusi
- **Dampak:** Build, service, instalasi, dan dokumentasi dapat merujuk nama berbeda.
- **Evidence:**
  - `docs/04_SETUP_AND_DEPLOYMENT.md:48-62`
  - `start.sh:193-202`
- **Tindakan:** Tetapkan nama final dan gunakan satu nama di build, unit, script, desktop launcher, dan docs.

### TD-P3-08 — Restart policy tidak konsisten dengan startup spec
- **Status:** Sebagian
- **Dampak:** Fallback startup menggunakan policy yang tidak sama dengan requirement startup system service.
- **Evidence:** `start.sh:220-245`
- **Tindakan:** Pilih `on-failure` sesuai startup spec atau dokumentasikan alasan penggunaan `always`.

### TD-P3-09 — Firewall dibuka tanpa pembatas subnet eksplisit
- **Status:** Belum dieksekusi
- **Dampak:** Permukaan akses backend bisa melampaui LAN trusted yang dimaksudkan.
- **Evidence:** `start.sh:184-188`
- **Tindakan:** Konfigurasikan IP/subnet yang diizinkan dan fail closed bila firewall LAN tidak dapat ditentukan.

### TD-P3-10 — Instruksi dan script belum sepenuhnya memiliki satu source of truth deployment
- **Status:** Belum dieksekusi
- **Dampak:** Perubahan unit, binary, port, atau config mudah tidak sinkron.
- **Tindakan:** Jadikan script installer dan satu deployment document canonical; output docs harus dihasilkan/ditinjau dari source production.

## Acceptance Gate Sebelum Release

Semua item berikut harus ditutup atau ditandai diterima sebagai keputusan desain:

- [ ] Transport final memakai HTTPS/WSS atau pembatasan jaringan yang disahkan.
- [x] PIN expiry/single-use atau migrasi pairing selesai.
- [ ] Revocation dan device identity dapat diuji.
- [ ] SSE reconnect dan Android rediscovery selesai.
- [ ] Audio dan media mengembalikan error nyata, bukan synthetic state.
- [ ] Browser reload dan active tab sinkron dengan Chrome.
- [ ] API envelope dan DTO health dilekatkan pada satu kontrak.
- [ ] Systemd desktop session integration selesai.
- [ ] Unit, integration, dan hardware verification dijalankan.
- [ ] README, setup, unit, binary name, dan installer sinkron.
