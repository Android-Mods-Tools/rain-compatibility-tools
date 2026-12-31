# Rain Compatibility Tools

[日本語](../README.md) · [English](../README.en.md) · [한국어](README.ko.md) · [简体中文](README.zh-CN.md) · [繁體中文](README.zh-TW.md) · [Русский](README.ru.md) · [Português (Brasil)](README.pt-BR.md) · Bahasa Indonesia · [Türkçe](README.tr.md) · [Español](README.es.md)

Aplikasi root untuk mendiagnosis crash startup Rain yang terjadi secara sporadis. Aplikasi ini mencoba ulang pengambilan sumber daya satu kali jika Android gagal mengembalikannya saat startup, serta mengembalikan memori saat Rain diam di latar belakang.

## Persyaratan

- Android 16 (API 36) atau lebih baru, khusus `arm64-v8a` (termasuk Android 17 QPR2+). Memerlukan akses root di profil pengguna utama tanpa batas atas SDK tetap.
- Rain (`dev.raincord.app`) dengan modul LSPatch tertanam. Aplikasi menggunakan APK terpasang untuk mengenali dan memverifikasi modul tertanam beserta cache terkait tanpa bergantung pada versi Rain atau hash APK tertentu.

**Jangan aktifkan injeksi Vector untuk Rain.** Aplikasi ini memanfaatkan LSPatch bawaan Rain; menjalankan keduanya bersamaan menyebabkan crash native berulang saat startup pada pengujian perangkat.

## Pemasangan dan pembaruan

Pasang atau perbarui APK bertanda tangan dari [GitHub Releases](https://github.com/Android-Mods-Tools/rain-compatibility-tools/releases) atau [Android Mods Manager](https://github.com/Android-Mods-Tools/AndroidModsManager). APK tidak menyertakan Rain maupun modulnya.

1. Buka Rain sekali agar membuat cache modul tertanam.
2. Buka Rain Compatibility Tools dan aktifkan **Pulihkan sumber daya yang hilang**, lalu izinkan akses root saat diminta.
3. Pemulihan berlaku pada startup normal Rain berikutnya tanpa perlu paksa berhenti atau mulai ulang perangkat.

**Setelah memperbarui Rain Compatibility Tools**, buka aplikasi sekali. Jika pemulihan aktif dan hook yang terpasang berasal dari versi lama, aplikasi akan mencoba menerapkan hook terbaru. Jika gagal, ketuk **Coba lagi** atau buka ulang aplikasi.

**Sebelum mencopot Rain Compatibility Tools**, nonaktifkan pemulihan atau hapus cache Rain. Menonaktifkan pemulihan akan mengembalikan cache modul asli dari APK Rain terpasang pada startup normal berikutnya.

Menghapus cache Rain turut menghapus hook pemulihan; untuk memakainya lagi, buka Rain sekali lalu terapkan ulang pemulihan.

## Perlindungan crash

Jika mendeteksi **tiga kali crash startup Rain dalam dua menit**, aplikasi otomatis menjeda hook pemulihan sumber daya dan pemangkasan memori agar Rain dapat dibuka tanpa hook tersebut. Pemeriksaan `ApplicationExitInfo` mencegah penghentian proses normal dihitung sebagai crash.

- **Reset manual** — Saat layar utama menampilkan **Dijeda oleh perlindungan crash**, ketuk **Reset perlindungan crash**. Pembatalan berlaku pada startup normal Rain berikutnya; jika hanya permintaan reset yang tersimpan, status jeda tetap tampil hingga dibaca oleh Rain.
- **Reset otomatis** — Hook juga aktif kembali saat terdeteksi pembaruan modul ini, pembaruan Rain, atau perubahan sidik jari build OS (`Build.FINGERPRINT`).

## Cakupan pemulihan dan pemangkasan memori

- **Pemulihan sumber daya saat startup** — Hanya ketika Android mengembalikan `null` untuk `Resources` saat membuat `Context` Activity, aplikasi memanggil ulang **metode yang sama satu kali dengan argumen yang sama**. Hasil valid tidak diubah, pengecualian tidak dianggap sukses, dan `Resources` sistem tidak disubstitusikan.
- **Pemangkasan memori latar belakang** — Delapan detik setelah Rain berpindah ke latar belakang, aplikasi memastikan tidak ada aktivitas atau jendela yang terlihat sebelum mencoba memangkas cache GPU dan mengembalikan memori heap native Scudo yang tidak terpakai ke OS, sambil mempertahankan panggilan, koneksi, dan posisi gulir.

## Diagnostik dan privasi

**Lihat diagnostik** menampilkan hingga 30 entri terbaru dari log aktif. Direktori privat Rain `files/raincompat/` menyimpan dua file log bergilir (aktif dan sebelumnya) masing-masing sekitar 32 KB.

- Mencatat fase startup, hasil percobaan ulang sumber daya, pemangkasan memori latar belakang, serta aktivasi (`crash_guard_blocked`) dan reset (`crash_guard_reset`) perlindungan crash beserta stempel waktu dan PID.
- Juga mencatat alasan keluar, kode status, waktu, dan PID proses Rain sebelumnya dari Android.
- Tidak menyimpan pesan, token, isi layar, audio, atau stack trace.

## Bahasa yang didukung

Aplikasi ini mendukung semua 10 bahasa dan terintegrasi dengan pengaturan bahasa per aplikasi Android 13+ (`android:localeConfig`):

- 日本語 (`ja`)
- English (`en`)
- 한국어 (`ko`)
- 简体中文 (`zh-CN`)
- 繁體中文 (`zh-TW`)
- Русский (`ru`)
- Português (Brasil) (`pt-BR`)
- Bahasa Indonesia (`id`)
- Türkçe (`tr`)
- Español (`es`)

## Tampilan dan penampil lisensi

- **Material You** — Menggunakan Material 3 (DayNight). Pada perangkat yang mendukung, Material You (Dynamic Color) aktif secara bawaan dan dapat diubah di layar utama; bila nonaktif atau tidak didukung, tema biru standar digunakan.
- **Lisensi sumber terbuka** — Daftar layar penuh memisahkan aplikasi dan pustaka, mendukung pencarian berdasarkan nama, lisensi, atau ID, beralih antara **Teks lisensi** dan **Pemberitahuan**, serta menyalin teks.

## Perubahan pada Rain

Aplikasi menambahkan hook Kotlin kecil ke cache modul Rain yang diekstrak di `cache/lspatch/dev.raincord.xposed/`. Saat diterapkan, target hook framework Android diselesaikan secara dinamis per fitur, disimpan permanen di perangkat, dan disematkan ke payload.

Sebelum mengganti cache secara atomik, aplikasi memeriksa integritas APK Rain, modul tertanam, cache saat ini, serta kepemilikan cache, dan tidak pernah menimpa modifikasi cache yang tidak dikenal.

APK Rain terpasang, data masuk, pesan, dan layanan sistem tetap tidak diubah; tidak ada layanan menetap atau polling berkala yang ditambahkan.

## Keterbatasan

- Crash sporadis asli tidak terjadi pada setiap peluncuran sehingga tingkat penurunan jangka panjang belum dipastikan.
- Crash native LSPatch / ART yang pernah diamati berada di luar cakupan percobaan ulang sumber daya Java ini.
- Kompatibilitas pada semua perangkat, pembaruan OS, atau versi Rain tidak dapat dijamin.

## APK rilis dan pengaturan build

- **Pengaturan SDK** — `minSdk 36`, `targetSdk 37`, `compileSdk 37.2`, Android SDK Build Tools `37.0.0`.
- **Ukuran APK** — NDK dan CMake hanya menargetkan `arm64-v8a`; hanya 10 lokal yang didukung (`en`, `ja`, `ko`, `zh-rCN`, `zh-rTW`, `ru`, `pt-rBR`, `in`, `tr`, `es`) yang dipertahankan; R8 mengecilkan kode dan sumber daya serta mengecualikan metadata tidak perlu.
- **JNI** — Pustaka JNI disimpan tanpa kompresi (`useLegacyPackaging = false`) agar dapat dimuat langsung oleh proses Rain.

## Lisensi dan pengembangan

Aplikasi ini didistribusikan di bawah [MIT License](../LICENSE).

[Dokumentasi pengembang](development.md) · [Catatan validasi](validation.md) · [Lingkungan build](build-environment.md)

## Dukung pengembangan

Jika proyek ini bermanfaat bagi Anda, Anda bisa mendukung pengembangannya melalui [GitHub Sponsors](https://github.com/sponsors/ryuya0124).

[![Dukung pengembangan](https://img.shields.io/badge/Sponsor-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/ryuya0124)
