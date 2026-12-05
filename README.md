# Pliko

Menedżer plików na Androida z układem znanym z „Moich plików” OnePlus oraz dodatkami:
dostęp do serwerów sieciowych i chmury, pliki systemowe (root, Shizuku), Web Access i podział ekranu.

## Pobieranie

Najnowszy plik APK jest w zakładce [Releases](https://github.com/Novicek000/Pliko/releases).
Aplikacja sama sprawdza, czy jest nowsza wersja (Ustawienia → Aktualizacje).

## Budowanie

```
./gradlew :app:assembleDebug
```

Wymaga JDK 17 i Android SDK (compileSdk 36).

## Struktura

- `core/` – czysty Kotlin: wirtualny system plików, kopiowanie, sortowanie, wersje (testy JVM).
- `app/` – aplikacja Android (Jetpack Compose).
- `ci/` – skrypty testów na emulatorze i adnotacji błędów.

## Testy

Każdy push uruchamia w GitHub Actions: testy jednostkowe, lint, testy UI na emulatorze
(Android 15) ze zrzutami ekranu (gałąź `ci-screenshots`) oraz test losowych dotknięć (monkey).

## Wydanie nowej wersji

Zmień `versionName` w pliku `version.properties` i wypchnij na `main`. Workflow `Release` zbuduje podpisany APK, utworzy tag `vX.Y.Z` i opublikuje wydanie w Releases.
Klucz podpisu jest w sekretach repozytorium: `PLIKO_KEYSTORE_BASE64`, `PLIKO_KEYSTORE_PASSWORD`,
`PLIKO_KEY_ALIAS`, `PLIKO_KEY_PASSWORD`.
