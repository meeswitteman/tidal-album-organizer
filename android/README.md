# Tidal-albums (Android + Android Auto)

Eenvoudige app voor je Tidal-favorieten: start met de lijst favoriete albums (direct uit
de lokale cache, op de achtergrond bijgewerkt), filtert door op een tag te tikken (één tegelijk), toont albums of artiesten, zoekt (albums op titel, artiesten op naam) en speelt
albums af (play/pause, vorige/volgende, track kiezen). In Android Auto drie tabbladen:
Favorieten (albums), Artiesten (A–Z, letterbalk op artiestnaam → albums) en Tags (`#tags` → albums); album → tracks.
De zoekknop in Android Auto vindt artiesten op naam en albums op titel.

## Tags
De tags komen uit de desktop-app (TidalOrganizer). Die houdt in Tidal een playlistmap
**Album-tags** bij met per tag een playlist `#<tag>` (één track per getagd album). De
desktop-app moet dus minstens één keer na het taggen gedraaid hebben (ingelogd bij Tidal).

## Bouwen
Zelfde omgeving als de hersenspin-app (SDK in `D:\Android\sdk`). `local.properties`
(gitignored) bevat `sdk.dir` en de Tidal-client-gegevens `tidal.clientId` /
`tidal.clientSecret` (dezelfde als de Python-bibliotheek tidalapi gebruikt).

```powershell
$env:GRADLE_USER_HOME = "D:\Android\gradle-home"; .\gradlew.bat testReleaseUnitTest assembleRelease
```

APK: `app\build\outputs\apk\release\app-release.apk`, ondertekend met
`C:\Users\meesw\.android\debug.keystore` (bewaren, anders installeert een nieuwe versie niet als update).

## Installeren
1. Zet de APK op je telefoon (Google Drive of USB), tik erop in Mijn bestanden en sta
   "onbekende apps installeren" toe (Samsung: eventueel Auto Blocker tijdelijk uit).
2. Open de app en tik **Koppelen met Tidal**; bevestig de code op link.tidal.com.
3. Android Auto: open de Android Auto-instellingen, tik ~10× op "Versie" om de
   ontwikkelaarsinstellingen te activeren, en zet daar **Onbekende bronnen** aan.
   Daarna verschijnt Tidal-albums tussen de media-apps in de auto.

## Let op
Afspelen gebruikt dezelfde onofficiële Tidal-API als de desktop-app (de officiële SDK speelt
voor externe apps alleen previews). Alleen voor persoonlijk gebruik; kan stoppen met werken
als Tidal iets wijzigt.
