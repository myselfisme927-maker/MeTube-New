# MeTube By Ryuuan

Aplikasi Android ringan pemutar video YouTube dengan:
- **Logo & Branding Kustom:** `MeTube By Ryuuan` (`© 2027 Ryuuan`)
- **Pemblokir Iklan Berlapis:** Blokir domain iklan jaringan, sembunyikan banner/promosi/dialog Premium lewat CSS, dan auto-skip/mute iklan video yang sempat muncul.
- **Mode Resolusi Tinggi (Tanpa Pembatasan Mobile):** Tombol **HD / MAX** di pojok kanan atas untuk berpindah ke Mode Desktop agar menu gear kualitas (1080p, 1440p, 4K — sesuai ketersediaan video & dukungan perangkat) terbuka penuh + auto-minta kualitas tertinggi.
- **Layar Penuh Otomatis (Landscape):** Putar otomatis ke mode landscape penuh tanpa reload halaman.
- **Super Ringan:** Pure Kotlin + WebView native, cocok untuk HP spek rendah.

## Cara Build APK Gratis via GitHub Actions

1. Buat repository baru di GitHub (contoh: `metube-by-ryuuan`).
2. Upload semua isi folder ini ke repository (pastikan `gradle.properties`, `build.gradle.kts`, `settings.gradle.kts`, dan folder `app/` berada di root repo).
3. Pastikan file `.github/workflows/build-apk.yml` ada di path `.github/workflows/build-apk.yml` (jika saat upload lewat web folder `.github` berubah jadi `workflows`, buat manual lewat tombol **Add file → Create new file** lalu ketik `.github/workflows/build-apk.yml`).
4. Buka tab **Actions** → tunggu ±1–2 menit sampai centang hijau ✅ → download artifact **`metube-by-ryuuan-apk`** → ekstrak & install APK di HP!

© 2027 Ryuuan.
