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
(Android 15) ze zrzutami ekranu (gałąź `ci-screenshots`) oraz test losowych dotknięć (monkey).

## Wydanie nowej wersji

Zmień `versionName` w pliku `version.properties` i wypchnij na `main`. Workflow `Release` zbuduje podpisany APK, utworzy tag `vX.Y.Z` i opublikuje wydanie w Releases.
Klucz podpisu jest w sekretach repozytorium: `PLIKO_KEYSTORE_BASE64`, `PLIKO_KEYSTORE_PASSWORD`,
`PLIKO_KEY_ALIAS`, `PLIKO_KEY_PASSWORD`.

Opisy zmian w kolejnych wersjach są w [docs/changelog](changelog/).

## Native code (MP3)

`app/src/main/cpp/lame` holds the unmodified encoder sources of LAME 3.100 (LGPL 2.0 or later, see `lame/COPYING`),
built by CMake into `libmp3lame.so` and called through `lame_jni.c` / `app.pliko.convert.Mp3Encoder`.
It is linked dynamically, so it can be replaced. The NDK version is pinned in `app/build.gradle.kts`.
