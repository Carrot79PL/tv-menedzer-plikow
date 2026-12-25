# Menedżer plików (TV)

Darmowy menedżer plików na Google TV w stylu macOS. Pakiet `com.mihir.files`, gotowy plik w wydaniach.

- Baza: Material Files 1.7.5 (Hai Zhang, GPL-3.0, github.com/zhanghai/MaterialFiles). Całość pozostaje na GPL-3.0.
- Własny kod: `app/src/main/java/me/zhanghai/android/files/tv/` (okno, kosz, skaner, przeglądarka mediów).
- Usunięte: Firebase/Crashlytics. `libsyscall.so` i `libhiddenapi.so` pochodzą z oficjalnego APK 1.7.5, więc NDK nie jest potrzebne.
- Budowanie: `./build.sh Release` (Java 17, Android SDK platforma 37.2 i build-tools 37.0.0).
- Ikony `mac_*` (oprócz kosza): [WhiteSur icon theme](https://github.com/vinceliuice/WhiteSur-icon-theme), vinceliuice, GPL-3.0, zamienione z SVG na PNG 256 px. Kosz: DesignContest, CC BY 4.0. Czcionka Inter: OFL.
- Narzędzia usunięto 2026-12-22 dla oszczędności miejsca. Przed budowaniem: `sdkmanager "platforms;android-37.2" "build-tools;37.0.0"`; Gradle pobierze się sam przez `./gradlew`.

## Podgląd dokumentów
- `DocActivity.kt` otwiera w WebView stronę z `app/src/main/assets/doc`. Działa bez internetu; każdy adres poza plikami aplikacji jest odrzucany.
- Źródło: `viewer-src/` (`doc.js`, `doc.css`, `index.html`). Po zmianie: w osobnym folderze `npm i --ignore-scripts docx-preview@0.4.1 jszip@3.10.2 @aiden0z/pptx-renderer@1.4.0 esbuild https://cdn.sheetjs.com/xlsx-0.20.3/xlsx-0.20.3.tgz`, potem `viewer-src/build.sh <ten folder>` i `./build.sh Release`.
- Formaty: DOCX/DOCM, XLSX/XLS/XLSM/XLSB/ODS/CSV, PPTX/PPSX z układem; DOC i PPT tylko jako tekst; RTF, ODT, ODP, EPUB uproszczone. PDF: `ViewerActivity.kt`.
- Licencje: docx-preview, SheetJS, pptx-renderer, ECharts – Apache 2.0; JSZip – MIT; czcionki Carlito, Tinos, Arimo – OFL/Apache.

## Dostęp z sieci (FTP)
- `ftpserver/ProviderFileSystemView.kt`: katalog główny to lista: „TV” (pamięć wewnętrzna) i każdy podłączony dysk pod swoją nazwą, czytana na bieżąco.

## Dysk w Finderze (WebDAV)
- `ftpserver/DavServer.kt`, port 8088, ten sam układ folderów co FTP; uruchamia go `FtpServerService`. Tylko Digest (hasło nie idzie otwartym tekstem), same pliki bez szyfrowania. Blokady WebDAV są pozorne.
- Zapis idzie najpierw do pliku `.~dav-…`, potem podmiana. Dysków i katalogu głównego nie da się usunąć ani nadpisać.
- `ftpserver/ShareReceiver.kt`: ponowny start po restarcie TV lub aktualizacji (ustawienia `share_on`, `share_boot`).
- Testów usuwania nigdy nie kierować na prawdziwe dyski, tylko na własny folder lub nieistniejącą nazwę.
- Czuwanie TV: Low Power Standby (`settings get global low_power_standby_enabled` = 1) po chwili odcina sieć aplikacjom, więc FTP i WebDAV działają tylko przy włączonym TV. Nie zmieniono bez zgody użytkownika.

## Android 9
Jeden plik APK działa na Androidzie 9 (sprawdzone na Sony KD-55XD7005) i nowszych. Uprawnienia na Androidzie 9: `pm grant com.mihir.files android.permission.WRITE_EXTERNAL_STORAGE`.
