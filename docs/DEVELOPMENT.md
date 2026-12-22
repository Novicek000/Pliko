# Pliko – informacje dla programistów

Ta strona zbiera techniczne szczegóły projektu. Opis aplikacji dla użytkowników jest w [README](../README.md).

## Budowanie

```
./gradlew :app:assembleDebug
```

Wymaga JDK 17 i Android SDK (compileSdk 36).

## Struktura

- `core/` – czysty Kotlin: wirtualny system plików, kopiowanie, sortowanie, wersje (testy JVM).
- `app/` – aplikacja Android (Jetpack Compose).
- `ci/` – skrypty testów na emulatorze i adnotacji błędów.

## Tłumaczenia

Teksty aplikacji są w `i18n/<język>.txt` (linie `klucz|tekst`, liczba mnoga jako `klucz#quantity|tekst`).
Po zmianie uruchom `python3 i18n/generate.py i18n app/src/main/res`: skrypt sprawdza klucze, parametry
i formy liczby mnogiej, a potem generuje `res/values*/strings.xml` (`values/` to angielski). Nowy klucz
dodaj do wszystkich plików. Opis zmian `docs/changelog/X.Y.Z.md` jest po polsku, `X.Y.Z.en.md` pokazuje
się w pozostałych językach. Strona internetowa ma tłumaczenia w `docs/i18n/<język>.js` (polski jest w samym `index.html`).

## Testy

Każdy push uruchamia w GitHub Actions: testy jednostkowe, lint, testy UI na emulatorze
(Android 15) ze zrzutami ekranu (gałęzie `ci-screenshots`, `-1` i `-2`) oraz test losowych dotknięć (monkey).

## Wydanie nowej wersji

Zmień `versionName` w pliku `version.properties` i wypchnij na `main`. Workflow `Release` zbuduje podpisany APK, utworzy tag `vX.Y.Z` i opublikuje wydanie w Releases.
Klucz podpisu jest w sekretach repozytorium: `PLIKO_KEYSTORE_BASE64`, `PLIKO_KEYSTORE_PASSWORD`,
`PLIKO_KEY_ALIAS`, `PLIKO_KEY_PASSWORD`.

Opisy zmian w kolejnych wersjach są w [docs/changelog](changelog/).

## Native code (MP3)

`app/src/main/cpp/lame` holds the unmodified encoder sources of LAME 3.100 (LGPL 2.0 or later, see `lame/COPYING`),
built by CMake into `libmp3lame.so` and called through `lame_jni.c` / `app.pliko.convert.Mp3Encoder`.
It is linked dynamically, so it can be replaced. The NDK version is pinned in `app/build.gradle.kts`.

## FFmpeg (video conversion)

`ci/build-ffmpeg.sh` builds a small FFmpeg command-line tool (FFmpeg 7.1, LGPL: no `--enable-gpl`, no x264/x265)
with libvpx (VP8/VP9), libvorbis, libogg, libtheora and the LAME sources above, for arm64-v8a, armeabi-v7a and x86_64.
It is written to `app/ffmpeg-bin/<abi>/libffmpeg.so` (not in git) and packaged as a native library
(`useLegacyPackaging`), because Android only lets apps run programs from `nativeLibraryDir`.
CI caches the result by the script's hash. Locally, `ci/build-ffmpeg.sh host` builds it for the PC for quick tests;
without the folder the app still builds, only the FFmpeg formats fail with a message.

H.264/H.265 are encoded by the phone through Media3 Transformer; FFmpeg only repacks them (MKV, MOV, AVI, 3GP, FLV)
or encodes the formats Android has no encoder for (WEBM/VP9, WMV, MPG, OGV, GIF). See `app.pliko.convert.VideoConverter`.

## Office documents

`core/office` reads DOCX, XLSX and PPTX into a simple model (`DocxReader`, `XlsxReader`, `PptxReader`) and writes DOCX/PPTX
(`DocxWriter`, `PptxWriter`; the slide master and theme come from python-pptx's MIT-licensed template, see
`core/src/main/resources/office/pptx/NOTICE`). `app.pliko.convert.OfficeConverter` draws the PDF; PDF text is read with
pdfbox-android (Apache 2.0).
