# Tidal-albums (Android + Android Auto)

Eenvoudige app voor je Tidal-favorieten: start met de lijst favoriete albums (direct uit
de lokale cache, op de achtergrond bijgewerkt), filtert door op een tag te tikken (één tegelijk) en op jaartal (kalenderknop: van–tot of een heel decennium), toont albums of artiesten, zoekt (albums op titel, artiesten op naam) en speelt
albums af (play/pause, vorige/volgende, track kiezen, voortgangsbalk met tijden waarop je kunt tikken of slepen om door te spoelen; in Android Auto via de balk op het afspeelscherm). In Android Auto drie tabbladen:
Favorieten (albums), Artiesten (A–Z, letterbalk op artiestnaam → albums) en Tags (`#tags` → albums); album → tracks.
De zoekknop in Android Auto vindt artiesten op naam en albums op titel.

## Tags
De tags worden gedeeld met de desktop-app (TidalOrganizer) via een playlistmap **Album-tags**
in Tidal, met per tag een playlist `#<tag>` (één track per getagd album).

Op de albumpagina tik je op **Tags** om het album aan tags toe te voegen of eruit te halen,
een nieuwe tag te maken en lege tags (0 albums) te verwijderen. De app schrijft direct in de
playlists; de desktop-app neemt de wijzigingen over bij het opstarten en daarna elke 2 minuten.
Tags uit de desktop-app verschijnen hier na het bijwerken (ververs-knop of automatisch).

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
