# Tech Debt Dependency Map

## Fondasi yang Harus Dikerjakan Lebih Dahulu

1. `TD-P1-01` — PIN lifecycle
2. `TD-P1-02` — secure transport
3. `TD-P1-03` — network binding
4. `TD-P1-05` — persistent state layout
5. `TD-P1-06` — keputusan pairing final

## Setelah Fondasi Keamanan

1. `TD-P1-07` — device management
2. `TD-P1-08` dan `TD-P1-09` — revocation consistency
3. `TD-P1-13` — discovery lifecycle
4. `TD-P2-02` — SSE reconnect

## Setelah Kontrak Stabil

1. `TD-P2-09` — API envelope
2. `TD-P2-08` — health typed DTO
3. `TD-P2-07` — media status/error
4. `TD-P2-03` — audio error semantics
5. `TD-P2-04` dan `TD-P2-05` — browser sync

## Sebelum Release

1. `TD-P3-01` — release transport gate
2. `TD-P3-06` hingga `TD-P3-10` — deployment/documentation consistency
3. `TD-P3-02` hingga `TD-P3-05` — verification dan operasional gate

## Debt yang Saling Terkait

- Pairing tidak dapat diselesaikan sebelum secure transport dan persistence diputuskan.
- Device management bergantung pada pairing identity dan revocation semantics.
- SSE reconnect bergantung pada server auth dan host discovery final.
- Media/browser state UI bergantung pada API error contract yang konsisten.
- Release systemd bergantung pada desktop session integration dan network policy.

