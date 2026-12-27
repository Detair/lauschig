# Dokumentation von Lauschig

Stand: 2026-12-27 · Version 0.9.0

Einstieg in die Doku im Repo. Was die App kann und wie man sie baut, steht im [README](../README.md) (Englisch).

| Ich möchte … | Seite |
|---|---|
| verstehen, wie die App aufgebaut ist | [Architektur](architektur.md) |
| wissen, wohin ein Teil des Codes gehört | [Architektur, Abschnitt „Pakete“](architektur.md#pakete-im-modul-app) |
| die App testen | [Tester-Anleitung](tester-anleitung.md) |
| eine Version veröffentlichen | [Release-Anleitung](release-anleitung.md) |
| lesen, was in einer Version neu ist | [Release-Notes](release-notes/) |
| den Fernseher mit dem Handy einrichten | [Ablauf, Format und Grenzen](tv-einrichtung-mit-dem-handy.md) |
| Server-Adressen als QR-Code weitergeben | [Format des Codes](server-qr-code.md) |
| wissen, welche Daten die App verarbeitet | [Datenschutzerklärung](privacy-policy.md) |
| Texte und Angaben für den Play Store | [Ordner `play-store`](play-store/) |

## Entwürfe und Pläne

Sie halten fest, was zu ihrem Datum entschieden wurde, und werden später nicht nachgezogen. Wie es heute ist, sagen die Seiten oben.

- [Design der App](superpowers/specs/2026-10-31-lauschig-design.md)
- [Streamen und Herunterladen](superpowers/specs/2026-11-02-stream-download-design.md)
- [Google TV](superpowers/specs/2026-11-16-google-tv-design.md)
- [Adresseingabe, Zertifikate und Logbuch](superpowers/specs/2026-11-28-adresse-tls-logbuch-design.md)
- [Umsetzungspläne je Phase](superpowers/plans/)

## Doku aktuell halten

Eine Änderung am Verhalten und ihre Doku gehören in denselben Pull Request.

| Geändert | Mitziehen |
|---|---|
| Modul, Paket, Datenbank, Sync, Verbindung, Wiedergabe | [`architektur.md`](architektur.md) und die Diagramme |
| Funktion, die Nutzer sehen | [README](../README.md), „Was ist neu“ in der App, Release-Notes der nächsten Version |
| Berechtigung oder Daten, die das Gerät verlassen | [`privacy-policy.md`](privacy-policy.md), [`play-store/data-safety.md`](play-store/data-safety.md) |
| QR-Code oder Übergabe an den Fernseher | [`server-qr-code.md`](server-qr-code.md), [`tv-einrichtung-mit-dem-handy.md`](tv-einrichtung-mit-dem-handy.md) |
| CI, Signatur, Release | [`release-anleitung.md`](release-anleitung.md) |
| Etwas, das nur ein echtes Gerät zeigen kann | [`tester-anleitung.md`](tester-anleitung.md) |

Das Datum hinter „Stand“ mit ändern.

### Diagramme

Sie liegen in [`diagramme/`](diagramme/), je einmal als `.drawio` und als `.svg`. Quelle ist [`diagramme/erzeugen.py`](diagramme/erzeugen.py): dort ändern, dann beide Dateien neu schreiben:

```bash
python3 docs/diagramme/erzeugen.py
```

Wer eine Datei direkt in draw.io ändert, trägt die Änderung auch im Skript nach. Sonst überschreibt sie der nächste Lauf.
