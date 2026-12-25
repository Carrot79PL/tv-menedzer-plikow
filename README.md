# Menedżer plików na telewizor / File manager for Android TV

![Ekran Start](docs/ekran.png)

**PL** – Darmowy menedżer plików na Android TV / Google TV w stylu macOS, bez reklam i telemetrii, obsługiwany pilotem.

- Pamięć telewizora, pendrive'y oraz dyski sieciowe (SMB, FTP, SFTP, WebDAV)
- Zdjęcia, muzyka, filmy, dokumenty, archiwa, nowe pliki, analiza pamięci, Kosz
- Podgląd dokumentów bez internetu: PDF, Word, Excel, PowerPoint, ODF, RTF, EPUB (DOC i PPT tylko jako tekst)
- Dostęp do plików telewizora z komputera przez FTP i WebDAV

Android 9 lub nowszy. Instalacja: pobierz plik APK z [wydań](../../releases/latest), potem:

```bash
adb install -r Menedzer-plikow.apk
adb shell appops set com.mihir.files MANAGE_EXTERNAL_STORAGE allow
```

Na Androidzie 9 i 10 zamiast drugiego polecenia: `adb shell pm grant com.mihir.files android.permission.WRITE_EXTERNAL_STORAGE`.

**EN** – A free, ad-free file manager for Android TV with a macOS-like look, made for the remote: local storage, USB, SMB/FTP/SFTP/WebDAV, offline document preview, trash, storage analysis, and access to the TV's files from a computer. Android 9+. Interface in Polish.

## Pochodzenie i licencja / Origin and licence

Zmodyfikowana wersja (grudzień 2026) programu [Material Files](https://github.com/zhanghai/MaterialFiles) 1.7.5 (Hai Zhang), licencja **GPL-3.0**. Opis oryginału: [README-upstream.md](README-upstream.md). Własny kod: `app/src/main/java/me/zhanghai/android/files/tv/`; szczegóły i budowanie w [PROJEKT.md](PROJEKT.md).

A modified version (December 2026) of Material Files 1.7.5, under **GPL-3.0**.

- Ikony / Icons: [WhiteSur icon theme](https://github.com/vinceliuice/WhiteSur-icon-theme) (vinceliuice, GPL-3.0); kosz / trash: DesignContest (CC BY 4.0)
- Podgląd dokumentów / Document preview: docx-preview, SheetJS, pptx-renderer, ECharts (Apache 2.0), JSZip (MIT)
- Czcionki / Fonts: Inter, Carlito, Tinos, Arimo (OFL / Apache 2.0)
