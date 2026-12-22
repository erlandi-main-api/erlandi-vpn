# Erlandi VPN

**Versi 1.0 Beta** — aplikasi Android tunnel SOCKS5.
Paket: `erlandi.vpn`

Status beta: rilis awal. Paket baru, data aplikasi lama tidak ikut terbawa.

## Fitur

- Multi-profil SOCKS5, batch import 4 format dengan pemisah enter/koma/titik/spasi/`|`
- Uji batch paralel pilihan 2/4/8/16, popup hasil hidup/mati, auto-region
- Pemilih IP di Beranda berdasarkan ping/latensi dan region
- Auto ping terbaik, auto pindah saat IP lambat, hapus IP mati batch
- Speed test internet durasi manual/template persisten
- Total penggunaan sesi ini dan semua sesi, statistik lengkap
- Tema putih/gelap/ikuti sistem/custom background, mode list petak/ringkas/detail/standar
- Sensor semua IP, log 50 baris auto-hapus, jejak crash
- Semua aplikasi lewat tunnel; mesin tun2socks hev-socks5-tunnel

## Build manual

Build utama tanpa Gradle:

```bash
./scripts/build-manual.sh
```

Hasil: `erlandi-vpn-v1.0-beta.apk`.

Prasyarat lokal di `.work/` (tidak masuk repo): JDK 17, Android SDK 34,
Kotlin compiler embeddable, debug keystore. AAR mesin native ada di
`third_party/hev-socks5-tunnel/`.

## Mesin tunnel

hev-socks5-tunnel 2.21.0 oleh heiher, lisensi MIT.
Lihat `third_party/hev-socks5-tunnel/NOTICE.md`.

## Catatan

APK beta debug-signed. Jangan commit keystore, kredensial, token,
atau data profil ke repo.
