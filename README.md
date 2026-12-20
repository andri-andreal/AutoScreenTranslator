# AutoScreenTranslator

Aplikasi Android yang menerjemahkan **semua teks yang terlihat di layar secara otomatis** dan menimpa teks aslinya dengan overlay terjemahan. Dibangun dengan **Kotlin Multiplatform (KMP)** — Android dulu — dan **ML Kit on-device** (OCR + terjemahan offline, tanpa API key).

> Status: **MVP 0.1.0** — project bisa di-build, 23 unit test logika inti lulus, dan sudah diuji di emulator Android 17 (API 37, x86_64): capture seluruh layar, OCR, terjemahan en→id, dan overlay berjalan stabil.

## Fitur MVP

- Tangkap layar penuh via `MediaProjection` + `VirtualDisplay` + `ImageReader`. Di Android 14+ aplikasi meminta mode **seluruh layar** (`MediaProjectionConfig.createConfigForDefaultDisplay()`); di Android 16/17 intent default justru menampilkan pemilih "Choose app to share" (share satu aplikasi), jadi mode ini wajib diminta eksplisit.
- OCR on-device dengan ML Kit Text Recognition v2 (model Latin bundled, mendukung teks Indonesia/Inggris).
- Terjemahan on-device dengan ML Kit Translation (50+ bahasa) + deteksi bahasa otomatis via ML Kit Language ID.
- Overlay `TYPE_APPLICATION_OVERLAY` yang menggambar kotak terjemahan di posisi bounding box teks asli, ukuran teks menyesuaikan kotak.
- Loop otomatis yang di-throttle (default 700 ms), cache terjemahan LRU, dan signature frame agar frame statis tidak diproses ulang.
- Anti feedback loop & anti kedip: overlay ikut terekam MediaProjection, jadi sebelum OCR area kotak overlay di-mask (diisi hitam) pada bitmap. Overlay hanya dihitung ulang saat konten di luar kotak overlay berubah (atau safety refresh tiap 3,5 detik): window overlay dilepas sesaat untuk mengambil 1 clean frame lalu langsung dipasang lagi, dan bila konten tidak berubah overlay tidak digambar ulang. Hasilnya overlay stabil, tidak bolak-balik muncul/hilang.
- Foreground service bertipe `mediaProjection` dengan notifikasi status + tombol "Hentikan".
- **Bubble pengaturan cepat**: saat layanan aktif muncul bubble mengambang `文A` yang bisa digeser lalu otomatis menempel (snap) ke tepi kiri/kanan; posisinya disimpan di SharedPreferences (`auto_screen_translator_bubble`) sehingga muncul di tempat yang sama pada sesi berikutnya. Tap bubble membuka panel ringkas: status + bahasa terdeteksi, pilih bahasa target (daftar 57 bahasa), atur ukuran teks overlay (60%–160%, langkah 10%), dan atur jeda pindai (300–2000 ms, langkah 100 ms) lewat tombol −/+, plus tombol "Buka Aplikasi" dan "Hentikan". Perubahan langsung disimpan ke `SharedPreferences`, diterapkan ke service, dan layar pengaturan aplikasi ikut ter-update secara live lewat `TranslatorRuntime.settingsRevision` (StateFlow). Panel tertutup otomatis saat tap di luar panel (lewat scrim transparan), saat bubble di-tap, atau setelah 15 detik tanpa sentuhan. Area bubble/panel di-mask dari OCR agar tidak ikut diterjemahkan.
- UI Compose: status layanan, pilih bahasa sumber (auto/manual) & target (default Indonesia), slider jeda pemindaian & ukuran teks overlay, checklist izin.

## Struktur project

```
AutoScreenTranslator/
├─ shared/                       # Modul KMP (plugin com.android.kotlin.multiplatform.library + jvm)
│  └─ src/
│     ├─ commonMain/kotlin/com/anscreentranslator/core/
│     │  ├─ model/Models.kt              # RectPx, ScreenText, OverlayItem, FrameResult, SkipReason
│     │  ├─ lang/Languages.kt            # daftar bahasa ML Kit, normalisasi kode bahasa, nama tampilan
│     │  ├─ settings/AppSettings.kt      # model pengaturan + validasi (sanitized())
│     │  ├─ status/TranslatorStatus.kt   # status runtime (phase, pesan, bahasa terdeteksi, jumlah blok)
│     │  ├─ translation/Contracts.kt     # interface TextTranslator & LanguageDetector
│     │  ├─ translation/TranslationCache.kt     # LRU cache (text, source, target)
│     │  ├─ translation/TranslationCoordinator.kt # orkestrasi 1 frame: normalisasi → deteksi → terjemah → overlay items
│     │  └─ overlay/OverlayFilter.kt     # excludeCoveredByOverlay(): abaikan OCR di area overlay sendiri
│     └─ commonTest/...                  # 23 unit test (jvmTest)
├─ androidApp/                   # Aplikasi Android (AGP 9, built-in Kotlin, Jetpack Compose)
│  └─ src/main/
│     ├─ AndroidManifest.xml
│     ├─ kotlin/com/anscreentranslator/
│     │  ├─ MainActivity.kt              # alur izin overlay/notifikasi → dialog MediaProjection → start service
│     │  ├─ TranslatorRuntime.kt         # StateFlow status bersama service & UI
│     │  ├─ data/SettingsStore.kt        # SharedPreferences
│     │  ├─ mlkit/TaskAwait.kt           # await() untuk Task Google Play Services
│     │  ├─ mlkit/MlKitOcrEngine.kt      # OCR ML Kit
│     │  ├─ mlkit/MlKitTranslationEngine.kt # terjemahan + deteksi bahasa + unduh model
│     │  ├─ overlay/OverlayController.kt # window overlay (not touchable/not focusable)
│     │  ├─ overlay/TranslationOverlayView.kt # gambar kotak + teks (StaticLayout auto-fit), lapor rect yang digambar
│     │  ├─ quick/QuickPanelController.kt # bubble mengambang + panel pengaturan cepat (plain Views)
│     │  ├─ service/ScreenTranslatorService.kt # foreground service: capture loop, OCR, terjemah, overlay
│     │  └─ ui/TranslatorScreen.kt, TranslatorTheme.kt
│     └─ res/...
├─ gradle/libs.versions.toml
├─ settings.gradle.kts, build.gradle.kts, gradle.properties, local.properties
└─ gradlew, gradlew.bat
```

## Alur data

```
MediaProjection → VirtualDisplay → ImageReader (RGBA_8888, full display)
   → frame baru tiba:
       overlay tampil  → mask kotak overlay di bitmap → ML Kit OCR konten terlihat
                         → signature berubah?  tidak → diam (tidak ada redraw)
                                              ya    → refreshWithCleanFrame()
       overlay kosong → frame bersih langsung diproses
   → refreshWithCleanFrame():
         lepas window overlay 1 frame → ambil clean frame (timestamp > waktu lepas)
         → pasang lagi overlay (item lama) → OCR clean frame
         → signature sama dengan yang sedang tampil? → selesai (tanpa redraw)
         → TranslationCoordinator: deteksi bahasa → skip jika sama dengan target
              → cache → ML Kit translate (unduh model saat pertama)
         → OverlayController.showAndUpdate(items) → TranslationOverlayView
   → safety refresh tiap 3,5 dtk untuk mendeteksi perubahan yang tertutup kotak
```

## Build & jalankan

Prasyarat: Android SDK (platform 36, build-tools 36) dan JDK 25 (JBR Android Studio; Gradle 9.1.0 mendukung Java 25). Toolchain memakai **Gradle 9.1.0 + AGP 9.0.1 + Kotlin 2.4.21** (AGP 9 memakai built-in Kotlin dan plugin `com.android.kotlin.multiplatform.library` untuk modul KMP).

```powershell
# dari root project (PowerShell)
$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'

# unit test logika inti (KMP commonTest, jalan di JVM)
.\gradlew.bat :shared:jvmTest

# build APK debug
.\gradlew.bat :androidApp:assembleDebug
# hasil: androidApp\build\outputs\apk\debug\androidApp-debug.apk

# install ke perangkat (USB debugging aktif)
adb install -r androidApp\build\outputs\apk\debug\androidApp-debug.apk
```

Atau buka folder project di Android Studio dan jalankan konfigurasi `androidApp`.

## Cara pakai

1. Buka aplikasi → beri izin **"Tampilkan di atas aplikasi lain"** (overlay) dan izin **notifikasi** (Android 13+).
2. Pilih bahasa sumber (default *Deteksi otomatis*) dan bahasa target (default *Indonesia*). Atur jeda pemindaian & ukuran teks overlay bila perlu.
3. Tekan **Mulai Terjemahkan Layar** → setujui dialog rekam layar Android.
4. Buka aplikasi/halaman berbahasa asing apa pun. Teks yang terdeteksi akan ditutupi kotak berisi terjemahannya.
5. Hentikan lewat tombol di aplikasi atau aksi **Hentikan** di notifikasi.

## Batasan & catatan

- **Izin rekam layar** harus disetujui setiap sesi (wajib di Android 14+/15+); Android 14+ mewajibkan `FOREGROUND_SERVICE_MEDIA_PROJECTION` (sudah ada di manifest).
- **FLAG_SECURE**: aplikasi m-banking/DRM tetap tampil hitam dan tidak bisa diterjemahkan (proteksi sistem).
- **Opacity overlay dibatasi sistem**: sejak Android 12, window `SYSTEM_ALERT_WINDOW` yang meneruskan sentuhan (`FLAG_NOT_TOUCHABLE`) dipaksa alpha ≤ 0.8 oleh OS (aturan `maximumObscuringOpacityForTouch`). Jadi teks asli masih tampak samar di balik kotak terjemahan; ini batasan platform, bukan bug aplikasi.
- **Android 14+**: dialog izin meminta "Share entire screen"; di Android 16/17 tanpa `MediaProjectionConfig.createConfigForDefaultDisplay()` sistem menampilkan pemilih aplikasi (hanya satu app yang terekam).
- **Saat konten berubah** (scroll/pindah layar) overlay dihitung ulang: window dilepas sesaat (~1 frame) untuk mengambil clean frame, jadi bisa terlihat kedip sangat singkat saat scroll, lalu stabil lagi. Saat layar diam, overlay tidak digambar ulang.
- **Model bahasa** diunduh sekali saat pasangan bahasa pertama kali dipakai (butuh internet; ukuran puluhan MB). Tanpa internet, status menampilkan gagal terjemah.
- **Rotasi layar** setelah sesi mulai belum ditangani (VirtualDisplay dibuat sesuai ukuran layar saat mulai).
- **Kualitas OCR/terjemahan** mengikuti ML Kit on-device: cocok untuk UI/teks pendek, belum tentu sempurna untuk paragraf panjang.
- **Ukuran APK debug ~117 MB** karena ML Kit bundled + native libs semua ABI; gunakan release + App Bundle/abiFilters untuk memperkecil.
- **KMP**: fitur capture + overlay lintas aplikasi hanya mungkin di Android; iOS tidak mengizinkan screen capture & overlay aplikasi lain. Core logic di `shared/commonMain` tetap bisa dipakai target lain (mis. desktop/JVM) ke depannya.

## Roadmap lanjutan

- Verifikasi & tuning di perangkat fisik (akurasi OCR, posisi overlay, performa/baterai).
- Pertimbangkan penggabungan baris/paragraf sebelum diterjemahkan agar hasil lebih natural (saat ini per baris OCR).
- Tangani rotasi layar dan perubahan ukuran layar.
- Mode terjemahan berbasis blok/paragraf agar kalimat lebih natural.
- Provider cloud opsional (Google/DeepL/LLM) di samping ML Kit on-device.
- Ikon aplikasi kustom, tema terang/gelap, ekspor pengaturan.
- Target tambahan KMP (mis. desktop JVM) dan berbagi UI Compose Multiplatform.
