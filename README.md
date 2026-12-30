# ROVIA

Auto-Launcher für Android-Autoradios im Stil moderner Elektroautos: große Karte, dein Auto daneben, Musik und Radio direkt dabei.

![Startbildschirm hell](docs/start-hell.png)

| | |
|---|---|
| ![Startbildschirm dunkel](docs/start-dunkel.png) | ![Offene Türen am Auto](docs/tueren.png) |
| ![Navigation](docs/navigation.png) | ![Musik neben der Karte](docs/player-karte.png) |
| ![Alben](docs/musik-alben.png) | ![Titelliste](docs/musik-titel.png) |
| ![Ordner](docs/musik-ordner.png) | ![Offline-Karten](docs/offline-karten.png) |

Theme Arco ohne Wartungshinweise, mit Tempolimit und offenen Türen:

![Theme Arco](docs/arco.png)

Hochkant geht auch: [Bild](docs/hochkant.png). Alle Bilder stammen aus dem Android-Emulator; Musik und Cover darin sind erfunden.

## Was drin ist

- **Theme ROVIA**, hell und dunkel, ohne Rot. Dazu Arco, Aurora und Cobalto.
- **Dein Auto**: schwarzes Schrägheck nach Art des Peugeot 308 (2007) oder andere Farben, auch als Symbol auf der Karte. Oder ein eigenes Foto.
- **Offene Türen** am Auto, wenn das Radio sie über seine CAN-Box meldet.
- **MP3-Player** für den USB-Stick: Titel, Alben, Interpreten, Ordner, Suche und Cover.
- **UKW-Radio** über den eingebauten Tuner und die angeschlossene Antenne, ohne Internet.
- **Offline-Karten** je Bundesland mit Suche und Navigation.
- Außerdem aus StradaOS: OBD, Wartung, Wetter, Bluetooth und App-Leiste.

## Was vom Radio abhängt

| Funktion | Eingebaut für | Stand |
|---|---|---|
| UKW-Radio | Hengchen (HCN), NWD, TopWay | noch auf keinem echten Gerät mit ROVIA getestet |
| Offene Türen | FYT, Hengchen (HCN) | im Emulator mit Testwerten geprüft, noch nicht im Auto |

Fehlt dein Radio: *Einstellungen → System → Radio- und Bluetooth-App ab Werk exportieren* und die Datei in einem Issue anhängen.

### Türen einrichten (FYT)

1. ROVIA nutzt zuerst die Codes, die bei Peugeot mit Raise-CAN-Box üblich sind. Stimmt etwas nicht: in den Theme-Einstellungen *Türen anlernen* oder *Links und rechts tauschen*.
2. Das Türfenster des Radios gehört einer Systemapp. Ausschalten lässt es sich nur im Radio: Werkseinstellungen → Fahrzeug- bzw. CAN-Einstellungen → „Door“ auf AUS. Den CAN-Typ dabei nicht ändern.
3. Danach eine Tür öffnen. Zeigt ROVIA sie nicht mehr an, den Schalter wieder einschalten.

## Installieren

APK aus den [Releases](https://github.com/b05at/ROVIA/releases/latest) laden und installieren. Neue Versionen meldet ROVIA selbst.

Jeder Push auf `main` baut eine signierte APK und veröffentlicht sie als Release `v1.0.<Lauf>`. Signiert wird mit `keystore/rovia.jks` oder mit einem eigenen Schlüssel über die Secrets `KEYSTORE_BASE64` und `KEYSTORE_PASSWORD` (Alias `rovia`). Der Schlüssel im Repo ist öffentlich: APKs deshalb nur von hier laden.

## Lizenz und Herkunft

GPL-3.0. ROVIA baut auf [StradaOS](https://github.com/lordnordic-debug/StradaOS) auf; Kartenkern und Radio-Treiber stammen aus [LiteDash](https://github.com/IrvingGuerra/litedash). Alles Weitere in [NOTICE.md](NOTICE.md).

ROVIA hat keine Verbindung zu Tesla oder Peugeot; die Namen dienen nur der Beschreibung.
