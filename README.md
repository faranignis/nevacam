# NevaCam

Kamera Android bergaya iPhone dengan dua tampilan: **Lite** (ringan) dan **Pro** (liquid glass).
Kotlin · Jetpack Compose · CameraX · OpenGL ES · ML Kit · minSdk 29 (Android 10).

## Fitur
| Mode / opsi | Cara kerja |
|---|---|
| Photo | Resolusi tertinggi yang dibuka HP untuk aplikasi pihak ketiga, bisa dipilih; rasio 4:3, 16:9, 1:1, Full; JPG atau HEIF |
| Live / Motion Photo | Klip ±3 detik + foto utama di tengah klip, disimpan sebagai satu file Motion Photo (diputar di Google Foto) |
| Filter | Asli, Hangat, Dingin, Dramatis, Dramatis Dingin, Dramatis Hangat (preview dan hasil memakai matriks yang sama) |
| Look iPhone 13 | Pendekatan warna dan tone pada foto dan klip Live (bisa dimatikan) |
| EXIF iPhone 13 | Make, Model, dan lensa iPhone 13 pada JPG; ISO, shutter, dan waktu tetap nilai asli; tag Software "NevaCam" (bisa dimatikan) |
| Stabilizer (Video, Cinematic) | Auto, EIS, OIS, atau Mati sesuai dukungan kamera; Auto memakai EIS bila ada, kalau tidak OIS. Foto memakai OIS bila ada |
| Pengurangan noise | Mode NR kualitas tinggi dari HP; Photo dan Portrait menggabungkan 4 atau 6 jepretan saat ISO tinggi (Auto), 6 jepretan (Maks), maksimal sekitar 13 MP |
| Jepret cepat | Aktif sejak awal: zero shutter lag bila didukung, jepretan beruntun, pengolahan di latar belakang. Resolusi normal sensor kecuali dipilih sendiri. HDR dan pengurangan noise diolah dari satu frame; matikan untuk HDR 3-shot dan penggabungan multi-frame |
| Eksposur ± | Slider EV sesuai rentang sensor |
| HDR | 3 jepretan beda eksposur, disejajarkan lalu digabung (exposure fusion) |
| Night mode | 6 jepretan ditumpuk untuk mengurangi noise |
| Portrait | Preview bokeh langsung; foto diburamkan latarnya, f/1.4 sampai f/16 |
| Cinematic | Bokeh ikut terekam di video, ketuk layar untuk rack focus, lacak wajah, mesin AI (segmentasi orang) atau Lite |
| Video | HD / FHD / 4K, 24 / 30 / 60 fps |
| Lainnya | Lensa ultrawide otomatis (Foto, Video, Live, Cinematic), menu Pengaturan (kartu developer + cek update), Zoom roda melingkar yang mulus antar lensa (0,6× sampai 5× sesuai HP), pemberitahuan resmi sekali tampil, timer 3/5/10 detik, flash, grid |
| Tampilan Lite | Kaca tipis tanpa blur dan tanpa animasi pegas |
| Tampilan Pro | Blur latar, pembiasan tepi dan dispersi warna (Android 13+), blur sederhana di Android 10 sampai 12 |

Hasil tersimpan di `Pictures/NevaCam` dan `Movies/NevaCam`.

## Mendapatkan APK
- **GitHub Actions:** tab *Actions* → jalankan *Build NevaCam APK* terbaru → unduh artifact `nevacam-debug-apk`.
- **Android Studio:** buka folder ini → Sync → Run.
- **Command line:** `gradle assembleDebug` (Gradle 8.9, JDK 17).

APK debug dari Actions ditandatangani kunci sementara. Bila gagal memperbarui, hapus versi lama dulu.

## Batasan
- Resolusi 50/108 MP hanya muncul bila pabrikan HP membukanya lewat Camera2.
- Live Photo mulai merekam saat shutter ditekan (belum ada pre-roll sebelum shutter seperti iPhone). Klip dipotong ke rasio foto utama dan diberi warna yang sama.
- HDR, night, dan portrait diproses di HP; hasil multi-frame dibatasi sekitar 13 MP demi memori.
- Bokeh adalah efek perangkat lunak. Mesin AI hanya mengenali orang; objek lain memakai area fokus elips.
- Filter dan look belum diterapkan pada mode Video dan Cinematic, juga tidak tampil di preview untuk look.
- EXIF iPhone 13 tidak ditulis pada file HEIF.
- Bukan produk Apple; tampilannya hanya terinspirasi.

## Struktur
```
app/src/main/java/com/nevaglass/cam/
  core/    pengolahan gambar murni Kotlin (filter, HDR, night, bokeh, Motion Photo) + unit test
  camera/  CameraX, efek bokeh OpenGL, pelacakan ML Kit, penyimpanan
  config/  pengaturan
  ui/      layar kamera, kontrol, liquid glass
```
