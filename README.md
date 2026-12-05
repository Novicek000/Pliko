<p align="center">
  <img src="docs/icon.svg" width="112" alt="Ikona Pliko">
</p>

<h1 align="center">Pliko</h1>

<p align="center">
  Menedżer plików na Androida: przejrzysty jak systemowe „Moje pliki”,<br>
  a do tego sieć, chmura, archiwa, sejf i dostęp z komputera.
</p>

<p align="center">
  <a href="https://github.com/Novicek000/Pliko/releases/latest"><img src="https://img.shields.io/github/v/release/Novicek000/Pliko?label=pobierz&color=2F80ED" alt="Pobierz najnowszą wersję"></a>
  <img src="https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white" alt="Android 8.0+">
  <img src="https://img.shields.io/badge/j%C4%99zyk-polski-white" alt="Język: polski">
</p>

<p align="center">
  <img src="docs/screenshots/01-home-files.png" width="200" alt="Ekran główny">
  <img src="docs/screenshots/13-home-dark.png" width="200" alt="Tryb ciemny">
  <img src="docs/screenshots/07-split-view.png" width="200" alt="Podzielony widok">
</p>

## Pobieranie

Najnowszy plik APK jest zawsze w zakładce **[Releases](https://github.com/Novicek000/Pliko/releases/latest)**. Pobierz `Pliko-x.y.z.apk` na telefon i zainstaluj (Android poprosi o zgodę na instalację z tego źródła).

Pliko sam sprawdza, czy jest nowsza wersja, i proponuje aktualizację.

## Co potrafi

**Pliki na telefonie**
- Kategorie: zdjęcia, filmy, audio, dokumenty, APK i archiwa
- Zakładki Ostatnie i Znacznik, wyszukiwanie, sortowanie, widok listy i siatki
- Kopiowanie, przenoszenie, zmiana nazwy, udostępnianie i szczegóły pliku
- **Podzielony widok** góra/dół z przesuwaną belką. Gest wstecz działa w tym oknie, w którym go wykonasz
- Kosz z możliwością przywracania
- **Prywatny sejf** chroniony hasłem lub odciskiem palca

**Archiwa**
- Otwieranie i rozpakowywanie ZIP, 7z, RAR, TAR, GZ i ISO, także z hasłem
- Tworzenie archiwów ZIP, 7z, TAR, GZ i ISO

**Sieć i chmura**
- Serwery FTP, SFTP, SMB i WebDAV, z wykrywaniem serwerów w sieci lokalnej
- Dropbox, Google Drive, OneDrive i ownCloud/Nextcloud
- Odtwarzanie filmów i muzyki prosto z serwera lub chmury
- Automatyczna synchronizacja folderów

**Dostęp z komputera**
- **Web Access**: przeglądaj, pobieraj, wysyłaj i edytuj pliki telefonu w przeglądarce na komputerze
- **Telefon jako dysk sieciowy** przez WebDAV lub FTP

**Narzędzia**
- Analiza pamięci: co zajmuje najwięcej miejsca, wyszukiwanie duplikatów
- Dostęp do `Android/data` i `Android/obb` przez Shizuku
- Przeglądanie folderów systemowych, a na telefonie z rootem także ich edycja
- Motyw jasny, ciemny lub systemowy i wybór koloru akcentu

<p align="center">
  <img src="docs/screenshots/24-archive-browse.png" width="200" alt="Przeglądanie archiwum">
  <img src="docs/screenshots/25-network-drive.png" width="200" alt="Telefon jako dysk sieciowy">
  <img src="docs/screenshots/32-analysis.png" width="200" alt="Analiza pamięci">
</p>

## Dobrze wiedzieć

- **Chmura**: aby zalogować się do Dropboxa, Google Drive lub OneDrive, wpisz na ekranie Chmura klucz własnej aplikacji z konsoli danego dostawcy. ownCloud i Nextcloud działają od razu.
- **Shizuku**: do folderów `Android/data` i `Android/obb` potrzebna jest aplikacja [Shizuku](https://shizuku.rikka.app/). Włączysz to w Ustawieniach.
- **Root**: edycja plików systemowych wymaga zrootowanego telefonu. Bez roota foldery systemowe są tylko do odczytu.
- **Telefon jako dysk SMB** nie jest możliwy bez roota, dlatego Pliko udostępnia pamięć przez WebDAV i FTP. Eksplorator Windows obsługuje WebDAV.

## Prywatność

Pliko nie zbiera żadnych danych i nie wysyła ich nigdzie. Łączy się z internetem tylko z serwerami i chmurami, które sam dodasz, oraz z GitHubem, aby sprawdzić aktualizacje.

---

<sub>Informacje dla programistów: [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md) · Lista zmian: [docs/changelog](docs/changelog/)</sub>
