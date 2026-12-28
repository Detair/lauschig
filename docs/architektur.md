# Architektur

Stand: 2026-12-28 · `main` nach Version 0.9.0 (bis PR #88), Datenbank-Version 13

Lauschig ist eine Android-App für Audiobookshelf (ABS). Diese Seite zeigt, aus welchen Teilen sie besteht und wie sie zusammenarbeiten. Sie ist für alle, die am Code arbeiten.

## Der Grundsatz: offline zuerst

- Die lokale Datenbank (Room) ist die Quelle für alles, was die App zeigt.
- Keine Seite wartet beim Start auf den Server.
- Netz-Arbeit läuft im Hintergrund und schreibt ihr Ergebnis in die Datenbank. Die Oberfläche beobachtet die Datenbank.
- Was ohne Verbindung passiert, bleibt markiert, bis der Server es angenommen hat.

## Überblick

![Aufbau der App: Bedienung, Modul app, Speicher auf dem Gerät und Netz](diagramme/architektur.svg)

## Module

| Modul | Inhalt | Nutzt |
|---|---|---|
| `:app` | Oberflächen, Wiedergabe, Sync, Downloads, Konten | `:core:database`, `:core:model`, `:abs-api` |
| `:core:database` | Room: Tabellen, DAOs, exportierte Schemas | `:core:model` |
| `:core:model` | einfache Kotlin-Schlüssel, die alle Schichten teilen, zum Beispiel `PlayableKey` | – |
| `:abs-api` | Schnittstelle zu Audiobookshelf (Retrofit) | – |
| `:baselineprofile` | Startprofil und Messung; braucht ein echtes Gerät | `:app` |

## Pakete im Modul `:app`

Alle unter `io.wolftown.lauschig`.

| Paket | Aufgabe |
|---|---|
| `ui` | Oberfläche für Handy und Tablet, je Seite ein Unterpaket mit View-Model |
| `tv` | Oberfläche für Google TV und Android TV; nutzt View-Models aus `ui` |
| `auto` | Android Auto und Assistant: Bibliothek, Suche, Cover, wer was darf |
| `widget` | Widget auf dem Startbildschirm |
| `playback` | Wiedergabedienst, Player-Steuerung, Fortschritt, Sleep-Timer, Logbuch |
| `queue` | Weiterschalten in der Warteschlange |
| `sync` | Abgleich mit dem Server über WorkManager |
| `download` | Downloads, Speicherorte, Vorrang des Streams |
| `cleanup` | Aufräum-Erinnerung und automatisches Löschen gehörter Downloads |
| `connection` | Wahl der Adresse, Heimnetz-Regel, Erreichbarkeit, Verbindungsstatus |
| `net` | HTTP-Clients, Anmeldung je Anfrage, Regeln für `http://` und Zertifikate |
| `account` | Konten, Profile, PIN, Anmelden, Abmelden, verschlüsselte Tokens |
| `settings` | gespeicherte Einstellungen und ihre Seiten, Reihenfolge der Reiter |
| `db` | bindet die Datenbank aus `:core:database` ein |
| `catalog` | Suche, Serien, Autoren, Genres und Tags aus den gespeicherten Titeln |
| `history` | Logbuch: fasst die Hörsitzungen von Gerät und Server zusammen |
| `covers` | Cover laden, ablegen und an fremde Oberflächen weitergeben |
| `search` | die zuletzt gesuchten Wörter |
| `device` | Eigenschaften des Geräts: Ist es ein Fernseher? |
| `scope` | Hintergrund-Arbeit, die so lange lebt wie die App |
| `serverqr`, `tvsetup` | Adressen per QR-Code, Fernseher mit dem Handy einrichten |
| `local` | Titel aus Ordnern auf dem Gerät |
| `external` | fehlende Bände einer Serie aus dem Audible-Katalog, nur nach Zustimmung |
| `stats` | Statistik, Erfolge, Jahresrückblick; auf dem Gerät berechnet |
| `whatsnew` | „Was ist neu“ nach einem Update |
| `links` | Links aus der ABS-Weboberfläche, geteilte Links |
| `admin` | kleines Menü für ABS-Admins |
| `diagnostics` | Diagnose-Log mit Maskierung |
| `rmab` | ReadMeABook, im normalen Build abgeschaltet |

### Regeln zwischen den Paketen

- **Oberfläche nutzt Fach-Pakete, nicht umgekehrt.** `account`, `playback`, `sync`, `download`, `connection`, `net`, `covers` und `queue` kennen weder `ui` noch `tv`. Was beide Seiten brauchen, liegt im Fach-Paket.
- **Eine Startregel.** Ob ein Titel aus der Datei oder als Stream spielt und ab welcher Stelle, entscheidet nur `playback/TitleResolver`. Die App und der Dienst (Auto, Kopfhörer, Warteschlange) nutzen ihn beide.
- **Ein Anmelde-Baustein.** `account/SignIn` prüft Adressen, fragt nach Zertifikaten und meldet an. Die Einrichtung am Handy und die Übergabe an den Fernseher nutzen ihn beide.
- **Hintergrund-Arbeit ohne eigenes Ende** nimmt `@ApplicationScope` oder, wenn sie an den Haupt-Thread gebunden ist, `@MainScope`. Ein nicht abgefangener Fehler beendet dort nur diese eine Arbeit und steht im Diagnose-Log. Etwas mit eigenem Ende, etwa ein Dienst, nimmt `guardedScope`. Neue Klassen legen keinen eigenen `CoroutineScope` an.

### Gemeinsame Bausteine der Oberfläche

Sie liegen in `ui/common`. Neue Seiten nutzen sie, statt eigene Kopien anzulegen.

| Baustein | Wofür |
|---|---|
| `PageHeader`, `PageTitle`, `SettingsSection` | Kopf und Abschnittstitel; TalkBack findet sie als Überschriften |
| `ScrollingSheet` | Blatt mit Aktionen, das auch im Querformat und bei großer Schrift rollt |
| `DownloadControls` | Download-Knopf, Menüeinträge und Rückfragen: Ein Tipp auf den Ring pausiert; Abbrechen fragt nach, wenn schon etwas geladen ist |
| `AppMessages` | kurze Meldungen am unteren Rand, auf Wunsch mit „Rückgängig“ |
| `AnnouncedLine` | Zeile, die TalkBack vorliest, sobald sie sich ändert |
| `LoadingState`, `LoadFailedHint` | „wird geladen“ und „ging nicht, erneut versuchen“. „Nicht verfügbar“ zeigt eine Seite erst, wenn die Datenbank gelesen ist |
| `LibraryRefreshViewModel`, `PullToRefreshPage` | Ziehen zum Aktualisieren und der Hinweis auf den allerersten Abgleich. Scheitert dieser, steht dort „Deine Bibliothek konnte nicht geladen werden“ mit „Erneut versuchen“; im Hintergrund versucht es der Abgleich weiter. Braucht ein Abgleich nach dem Ziehen länger als 60 Sekunden, sagt eine Meldung, dass er im Hintergrund weiterläuft. Lädt die Seite selbst sichtbar, zeigt das Ziehen keinen zweiten Kreis |
| `FacetChips` | lange Listen von Genres und Tags, zuerst nur zwölf |
| `dropKeyboardOnDrag` | Rollen schließt die Tastatur |
| `rememberMenuItem` | der Titel, dessen Menü offen ist, auch nach dem Drehen |

### Navigation

![Wege durch die App: Anmeldung, vier Reiter, Seiten darüber und Player](diagramme/navigation.svg)

- Eine Seite navigiert nur, solange sie oben liegt (`ui/nav/PageNavigation.kt`: `back` und `open`). Eine Seite, die gerade ausblendet, nimmt noch Tipps an. Ohne diese Regel ginge ein Doppeltipp zwei Seiten zurück oder öffnete einen Titel zweimal. Neue Seiten rufen deshalb nie `popBackStack` oder `navigate` direkt auf.
- `openInProgress` und `openSearch` öffnen einen Reiter mit einem Wunsch (Reiter „Am Hören“, Suchwörter). Der Wunsch liegt im Zustand der Zielseite, bis sie ihn übernommen hat.
- Findet eine Sprachanfrage nichts, öffnet das Handy die Suche mit den gesprochenen Wörtern. Der Fernseher zeigt eine Meldung.

### Fernseher

- **Wer hört?** Ab zwei Profilen fragt der Fernseher bei jedem Start. `TvSession` merkt sich nur im Speicher, dass die Frage beantwortet ist. Die Antwort endet mit dem Prozess und nach 15 Minuten im Hintergrund ohne Wiedergabe. Ist ein Profil geschützt, fragt `TvAccountPages` dann erneut und verwirft die alten Seiten.
- **Play-Taste:** Solange die Frage offen und das aktive Profil geschützt ist, startet und setzt am Fernseher nichts fort. `CarStarts` lehnt den Start ab, `LibraryCallback` das Weiterspielen eines noch geladenen Titels, am Ende eines Titels auch Sprünge, weil sie ihn wieder starten. Pausieren geht immer. Am Handy gilt das nicht, dort schützt die PIN nur den Wechsel.
- **Fokus:** `rememberCardFocus` ist das gemeinsame Gedächtnis für Reihen und Raster. Geht ein Element, während es den Fokus hat, wird das beim Komponieren entschieden (`Flag`), denn danach ist der Fokus schon weg. Eine Seite, die gerade ausblendet, holt sich den Fokus nicht zurück. Die Titelseite merkt sich die Stelle mit dem Tastendruck, nicht mit dem Fokus, denn beim Ausblenden fällt der Fokus auf das erste Element. `TvShell` bringt ihn in die Seite, falls er trotzdem einmal nirgends steht.
- **Ohne Server:** `TvOfflineHint` zeigt über den Karten eine Zeile mit „Erneut versuchen“ und sagt, was daraus wurde. Seiten ohne Karten zeigen `TvMessage`. Solange die App auf dem Fernseher zu sehen ist, prüft `AddressResolver` auch einen Server mit nur einer Adresse, alle 30 Sekunden (`watched`).

## Einstiege

| Einstieg | Wofür |
|---|---|
| `MainActivity` | Handy und Tablet. Auf einem Fernseher reicht sie an `TvActivity` weiter. |
| `TvActivity` | Start vom Fernseher |
| `PlaybackService` | Mediensitzung für Benachrichtigung, Sperrbildschirm, Kopfhörer, Auto und Assistant |
| `LauschigWidgetReceiver` | Widget |
| `LauschigApp` | App-Start: plant Sync und Aufräumen. Nichts davon hält den Start auf. |

## Datenbank

Jede Zeile eines Titels gehört zu einer `serverId`, also zu einem Konto auf einem Server. So liegen mehrere Profile nebeneinander.

| Bereich | Inhalt |
|---|---|
| Katalog | Bibliotheken, Titel, Kapitel, Audiodateien, Episoden, Sammlungen |
| Hören | Fortschritt, eigene Hörsitzungen, Hörverlauf, Logbuch, Lesezeichen, Warteschlange |
| Downloads | Zustand je Titel; der Pfad steht an der Audiodatei, sobald sie vollständig ist |
| Gerät | Ordner und Titel, die es nur auf dem Gerät gibt |
| Statistik | Hörsitzungen vom Server, schon gezeigte Erfolge |

- Eine Podcast-Episode steht in denselben Tabellen wie ein Buch, unter dem Schlüssel `<itemId>~<episodeId>` (`PlayableKey`).
- Ob eine Bibliothek Hörbücher oder Hörspiele enthält, rät die App am Namen. In den Einstellungen lässt es sich festlegen.
- Der Fortschritt merkt sich den Tag, an dem ein Titel beendet wurde. Die Statistik nutzt ihn.
- Eine Änderung am Schema braucht eine Migration und die neue Schema-Datei in `core/database/schemas`.

## Hörfortschritt

![Weg des Hörfortschritts vom Player über Room zum Server](diagramme/hoerfortschritt.svg)

1. `ProgressTracker` sichert alle 10 Sekunden und bei jeder Pause die Stelle, die Hörsitzung und das Logbuch.
2. Nach mehr als 10 Minuten Pause beginnt eine neue Hörsitzung.
3. Der Abgleich startet 10 Sekunden nach einer Pause, alle 15 Minuten, bei „wieder online“ mit offener App und nach der Anmeldung. Von Hand geht er auch.
4. `ProgressSync` sendet zuerst die Stelle, danach die Sitzungen. Umgekehrt würde ein zu Ende gehörter Titel am Server wieder als „nicht beendet“ gelten.
5. Die Stelle trägt die Zeit, zu der sie gehört wurde, nicht die Zeit des Sendens. Von zwei Geräten, die offline waren, gewinnt also das zuletzt gehörte.
6. Ist der Stand am Server neuer, gewinnt er. Springt die Stelle dabei um mehr als 60 Sekunden, meldet der Abgleich das der App. Der Hinweis nennt den Titel. „Zurück“ springt im geladenen Titel; bei jedem anderen setzt es nur die Stelle zurück und startet nichts.
7. Lehnt der Server einen Titel ab, bleibt dieser markiert. Die anderen Titel laufen weiter.
8. Eine Hörsitzung, die der Server ablehnt, sendet die App nach 7 Tagen nicht mehr. Sie bleibt auf dem Gerät und zählt dort in der Statistik.

Der große Lauf (`SyncWorker`) gleicht der Reihe nach ab: Bibliothek, Fortschritt, Lesezeichen, Sammlungen. Danach lädt er auf Wunsch neue Episoden, holt die Daten für die Statistik und lädt fehlende Cover nach, diese höchstens einmal am Tag.

## Bibliothek abgleichen

- Der regelmäßige Lauf liest den ganzen Katalog höchstens alle 6 Stunden. Bibliotheken und neueste Episoden liest er jedes Mal. Geschrieben wird nur, was sich geändert hat.
- Auf die Listen (Bibliotheken, Titel, neueste Episoden) wartet der Abgleich bis zu 60 Sekunden, weil ein langsamer Server für 200 Titel je Seite länger braucht. Alle anderen Anfragen geben nach 10 Sekunden ohne Daten auf.
- Hat sich ein Titel am Server geändert, holt die App seine Details neu, wenn man ihn öffnet oder streamt. Bis dahin gelten die gespeicherten.
- Verschwindet ein Titel oder eine Bibliothek am Server, entfernt die App die Titel. Was Fortschritt oder einen Download hat, bleibt.
- Vergibt der Server neue Datei-Kennungen, ordnet die App die Downloads nach Größe und Platz wieder zu. Nur wirklich ersetzte Dateien lädt sie neu.

## Verbindung

Ein Konto hat eine lokale Adresse, eine öffentliche oder beide. `AddressResolver` wählt:

1. Die lokale Adresse, wenn die Heimnetz-Regel sie erlaubt und sie antwortet.
2. Sonst die öffentliche Adresse, wenn sie antwortet.
3. Sonst gilt die App als offline.

Die Heimnetz-Regel (`LocalAddressRule`) lässt die lokale Adresse in diesen Fällen aus:

| Fall | Grund |
|---|---|
| Ein Heim-WLAN ist eingetragen und das Gerät ist nicht darin, oder Android verrät den WLAN-Namen nicht | Bindung an das Heim-WLAN |
| Das Gerät hat nur Mobilfunk | Das Heimnetz ist so nicht erreichbar. |
| Ab Android 17 fehlt die Berechtigung für das lokale Netzwerk | Android blockt die Verbindung. Über ein VPN versucht es die App trotzdem. |
| Unter der Adresse antwortet in diesem Netz ein anderer Server | gilt bis zum nächsten Netzwechsel |

Anmeldung, Verbindung und jede einzelne Anfrage fragen dieselbe Regel.

| Wann | Neue Prüfung |
|---|---|
| Netzwechsel, „Neu verbinden“, abgerissener Stream | sofort |
| online mit zwei Adressen | alle 2 Minuten |
| online mit einer Adresse | am Fernseher alle 30 Sekunden, solange die App zu sehen ist; am Handy nicht |
| offline mit Netz | nach 5 Sekunden, dann doppelt so lang, höchstens alle 60 Sekunden |

Bleibt das Netz gleich, gilt die App erst nach zwei weiteren Fehlversuchen als offline. Ein voller Download-Kanal soll nicht wie ein toter Server aussehen.

Ein abgelaufener Token wird zuerst an der öffentlichen `https`-Adresse erneuert, wenn sich der Server an der gerade genutzten Adresse nicht ausweisen kann (`http` oder Zertifikats-Ausnahme).

`ApiProvider` gibt eine Schnittstelle nur heraus, solange die App online ist, und nur für das angemeldete Konto. Nach einem Profilwechsel sendet ein alter Client nichts mehr.

### Serveradresse ändern

Zieht der Server um, ändert „Serveradresse ändern“ (Verbindungsstatus, am Fernseher in den Einstellungen) die Adressen und die WLAN-Bindung des aktiven Profils. Das Konto bleibt dasselbe:

- **Die `serverId` entsteht einmal**, aus der Adresse der ersten Anmeldung und der Benutzer-ID. Beim Ändern bleibt sie gleich. Deshalb bleiben Downloads, Hörfortschritt, noch nicht übertragene Änderungen und Einstellungen, wo sie sind.
- **`AccountIdentity` erkennt ein Konto wieder.** Anmelden, „PIN vergessen“ und das Abmelden mit behaltenen Daten vergleichen Benutzer und Adressen, nicht nur die neu berechnete `serverId`. Ein angemeldetes Profil öffnet eine Anmeldung nur, wenn sie an einer seiner Adressen gelang oder sein Server sie bestätigt.
- **`AddressChange` prüft, bevor etwas gespeichert wird:**

| Lage | Ergebnis |
|---|---|
| Der Server an der neuen Adresse nimmt die Anmeldung an und nennt denselben Benutzer | gespeichert |
| Adresse entfernt oder nur das Heim-WLAN geändert | gespeichert, auch offline |
| Eine neue Adresse antwortet nicht, unter der anderen ist der Server gefunden | Rückfrage „Trotzdem speichern“ |
| Kein Server gefunden, ein anderer Server, abgelehntes Zertifikat | nichts geändert, mit Grund |
| Die Anmeldung ist abgelaufen | „Neu anmelden“ mit den neuen Adressen; das Konto bleibt |
| Ein anderes Profil ist derselbe Benutzer unter dieser Adresse | nichts geändert |

Bei jeder Anmeldung gelten danach die Adressen aus dem Formular, auch wenn ein vorhandenes Profil über „Profil hinzufügen“ wiederkommt.

Zuerst fragt die App ohne Zugangsdaten, ob dort Audiobookshelf antwortet. Das Token zum Erneuern geht nur dann an die neue Adresse, wenn unter der bisherigen nichts mehr antwortet.

## Wiedergabe und Downloads

- `PlaybackService` spielt mit Media3 (ExoPlayer), aus der Datei oder als Stream.
- Ein Stream behält auch das zuletzt Gehörte (35 Sekunden, `streamLoadControl`). Das Zurückspulen nach einer Pause braucht den Server deshalb nicht. Weiter zurück als bis zum geladenen Teil geht es dabei nie.
- Wird ein Download während des Hörens fertig, wechselt der Player auf die Datei.
- `DownloadWorker` schreibt in eine `.part`-Datei und benennt sie erst um, wenn die Größe stimmt. Ein Abbruch macht dort weiter, wo er war.
- Fehlt einem Download nur das WLAN, meldet das `DownloadManager.waitsForWifi`. Die Oberfläche zeigt es an und bietet an, über Mobilfunk zu laden.
- Ein laufender Stream hat Vorrang: Der Download wird langsamer oder pausiert (`StreamPriority`).
- Nach fünf Fehlversuchen in Folge ohne Fortschritt gibt ein Download auf. Offline sein oder auf WLAN warten zählt nicht als Fehlversuch.
- „Nur über WLAN“ folgt überall einer Regel (`UnmeteredNetwork`), auch hinter einem VPN.
- **Fernseher streamen nur.** Downloads aus Versionen bis 0.9.0 löscht die App dort beim Start, der Hörfortschritt bleibt (`TvDownloads`).

## Schutz der Daten

| Regel | Ort im Code |
|---|---|
| Tokens liegen verschlüsselt auf dem Gerät, der Schlüssel im Android-Keystore | `account/TinkTokenCipher` |
| Ein Token geht nur an die Adressen seines Kontos, beim Ändern der Serveradresse auch an die eingetragene neue | `net/AuthInterceptor`, `account/AddressChange` |
| `http://` nur an Server, die der Nutzer bestätigt hat | `net/CleartextGuardInterceptor` |
| Zertifikatsfehler nur nach Zustimmung, nur für die Adressen des Kontos | `net/InsecureTls` |
| Fremde Apps dürfen steuern, aber keine Titel lesen. Auto und Assistant erkennt die App am Namen und am System-Merkmal oder Signatur-Zertifikat. | `auto/CarAccess`, `auto/CallerCheck` |
| Nichts geht in ein Cloud-Backup oder auf ein neues Gerät; dort wird die App neu eingerichtet | `AndroidManifest.xml`, `data_extraction_rules.xml` |
| Das Diagnose-Log maskiert Passwörter, Tokens und Adressen | `diagnostics` |

Was die App nach außen gibt, steht in der [Datenschutzerklärung](privacy-policy.md).
