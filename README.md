# Obsidian Farmer (Fabric, MC 1.21.4)

Cykl: portal w overworldzie → Nether → kopanie wygenerowanego portalu → `/home` → skrzynia → portal → ...

## Budowanie
Wymagana Java 21.
```
./gradlew build        (Windows: gradlew.bat build)
```
Gotowy plik: `build/libs/obsidianfarmer-1.0.0.jar`. Wrzuć go do `.minecraft/mods` razem z **Fabric API** dla 1.21.4.
Możesz też otworzyć folder w IntelliJ IDEA i odpalić klienta testowego taskiem `runClient`.

Inna wersja MC: zmień wersje w `gradle.properties` (aktualne są na https://fabricmc.net/develop/) i `minecraft` w `fabric.mod.json`.
Od 1.21.5 kilka metod ekwipunku zmieniło nazwy (`inventory.selected`, `inventory.items`), więc kompilator pokaże, co poprawić.

## Przygotowanie na serwerze
1. Postaw portal blisko miejsca `/home` (najlepiej kilka bloków). Skrzynia też blisko.
   Mod chodzi do nich **w linii prostej**, bez pathfindingu, więc droga musi być czysta.
2. Wejdź na `/home`, zamknij menu, **spójrz na fioletowy środek portalu**, naciśnij `O` → „Ustaw portal”.
3. Spójrz na skrzynię (działa też beczka lub shulker) → `O` → „Ustaw skrzynię”.
4. W hotbarze: kilof diamentowy/netherytowy (najlepiej Efficiency V + Mending) i jedzenie.
5. START. Menu zamknie się samo, a status widać w lewym górnym rogu.

## Ustawienia (zapis: `.minecraft/config/obsidianfarmer.json`)
- **Nazwa home**: wysyła `/home <nazwa>`.
- **Odkładaj przy ≥**: do skrzyni idzie, gdy ma tyle obsydianu albo prawie pełny ekwipunek.
- **Limit sesji**: po tylu sztukach odkłada i się zatrzymuje (0 = bez limitu).
- **Zasięg wykrywania graczy**: inny gracz w tym zasięgu → natychmiast `/home` i STOP.
- Tylko w pliku: `friends` (gracze ignorowani), `minHealth`, `minDurability`, `arrivalDelayTicks`, `maxObsidianNearby`.

## Zabezpieczenia
- Ucieczka (`/home` + STOP): gracz w pobliżu, HP < `minHealth`, brak sprawnego kilofa, podejrzanie dużo obsydianu wokół (czyjś portal).
- Nie kopie bloków stykających się z lawą ani bloku pod nogami, gdy pod nim jest pustka lub lawa.
- W Netherze chodzi na skradaniu, więc nie spada z krawędzi.
- Auto-jedzenie z hotbaru (pomija chorus i trujące jedzenie).
- Wyłącza „pauzę po utracie fokusu”, żeby alt-tab nie zatrzymywał bota.

## Czego nie ma
Auto-totemu, pathfindingu i omijania przeszkód.
