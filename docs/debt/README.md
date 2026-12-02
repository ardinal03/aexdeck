# Register Tech Debt

> Source of truth: source production Go dan Kotlin/Compose.  
> Dokumen dipakai sebagai requirement/desain. Test, build output, dan artifact `build/` tidak dijadikan sumber utama.

Tanggal audit: 2026-12-02

## Cara Membaca

- `P0`: risiko keamanan, startup, atau integritas sistem yang wajib ditangani sebelum penggunaan normal.
- `P1`: fungsionalitas utama atau data contract yang salah atau tidak andal.
- `P2`: operasional, kompatibilitas, maintainability, dan dokumentasi.
- Status awal seluruh debt adalah `Belum dieksekusi` kecuali disebutkan implementasi yang sebagian sudah ada.

## Pembagian Fase

- [Phase 1 — Foundation, Security, API, dan Device Pairing](./PHASE_1_TECH_DEBT.md)
- [Phase 2 — Produk, Browser, Audio, Media, dan Android UX](./PHASE_2_TECH_DEBT.md)
- [Phase 3 — Hardening, Testing, Release, dan Konsistensi](./PHASE_3_TECH_DEBT.md)

## Ringkasan Prioritas

| Fase | P0 | P1 | P2 | Total |
|---|---:|---:|---:|---:|
| Phase 1 | 5 | 4 | 4 | 13 |
| Phase 2 | 1 | 7 | 4 | 12 |
| Phase 3 | 1 | 4 | 5 | 10 |

## Urutan Eksekusi Utama

1. Hindari penggunaan di jaringan terbuka: enforce secure transport atau isolasi LAN yang ketat.
2. ~~Enforce PIN expiry/single-use atau migrasi ke QR/public-key pairing.~~ **Selesai untuk model PIN saat ini.**
3. Implementasikan device identity dan revocation.
4. Perbaiki SSE reconnect dan lifecycle discovery Android.
5. Samakan API envelope, health DTO, media/browser status, dan error semantics.
6. Perbaiki user-session desktop access untuk audio dan MPRIS.
7. Perbarui deployment, dokumentasi, naming, dan release checklist.
