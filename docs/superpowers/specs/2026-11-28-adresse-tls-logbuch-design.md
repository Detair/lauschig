# Design: Adresseingabe, Zertifikats-Ausnahme und Hör-Logbuch

**Stand:** Plan von Fabian freigegeben am 2026-11-28. Diese Spec ist so geschrieben, dass sie ohne Rückfrage umgesetzt werden kann.
Gehört zu: [`2026-10-31-lauschig-design.md`](2026-10-31-lauschig-design.md).

## Ziel

1. **Adresse:** Beim Einrichten wählt man `http://` oder `https://` aus, statt es zu tippen. Ins Feld kommt nur noch Host oder IP.
2. **Zertifikate:** Ein Schalter erlaubt Server mit selbstsigniertem oder sonst fehlerhaftem Zertifikat.
3. **Logbuch:** Jedes gehörte Stück steht als Eintrag in einem Logbuch. Von dort springt man an den **Anfang** eines Eintrags zurück. Der Anlass: nachts eingeschlafen, am Morgen sechs Stunden zu weit im Buch.

## Entscheidungen (Fabian, 2026-11-28)

1. Das Logbuch zeigt auch, was auf **anderen Geräten** gehört wurde.
2. Der bisherige „Hörverlauf“ je Titel wird durch das Logbuch **ersetzt**. Es gibt nicht zwei Listen.
3. Paket 2 bekommt ein externes Review (Codex oder Gemini, nur lesend).
4. Die Testversion ist eine **Debug-APK** aus einem Sammel-Branch. Auf das Handy installiert wird nur auf Fabians ausdrückliches Wort.
5. Am Fernseher gibt es heute nur die Adress-Auswahl und den Schalter, kein Logbuch.

## Eigene Entscheidungen (Claude; Fabian kann widersprechen)

| # | Entscheidung | Grund | Kosten, falls falsch |
|---|---|---|---|
| E1 | Die Zertifikats-Ausnahme gilt je Konto und nur für die eingetragenen Server (`host:port`). | Wie die bestehende http-Freigabe (`Account.allowCleartext`). Alles andere prüft weiter streng. | – |
| E2 | Die Ausnahme schaltet Zertifikats- **und** Hostnamen-Prüfung ab. | Selbstsignierte Zertifikate passen oft nicht zum Namen (IP statt Name). „SSL-Fehler akzeptieren“ meint beides. | Schwächer als das Festnageln eines Fingerabdrucks. Als Folgeidee notiert. |
| E3 | Der QR-Code und die Übergabe vom Handy an den Fernseher tragen die Ausnahme **nicht** mit. | Ein gescannter Code oder ein Paket darf die Prüfung nicht abschalten. | Ein Fernseher an einem Server mit Ausnahme wird getippt eingerichtet. Die Übergabe meldet dort „nicht erreichbar“. |
| E4 | Das Logbuch dieses Geräts hat eine eigene Tabelle `listen_log`. Die Sitzungen für Server und Statistik (`local_sessions`) bleiben, wie sie sind. | Ein Eintrag soll bei jedem Sprung neu beginnen. Sitzungen so zu teilen würde die Statistik und die Server-Zählung ändern. | Eine Tabelle mehr. |
| E5 | Ein neuer Eintrag beginnt nach einer Pause über 10 Minuten und nach einem Sprung über 30 Sekunden. | 10 Minuten ist schon die Grenze der Sitzungen. Die Spul-Knöpfe (10 s, 30 s) sollen keinen neuen Eintrag machen. | Zwei Konstanten, leicht zu ändern. |
| E6 | Einträge anderer Geräte sind gröber: eine Server-Sitzung ist ein Eintrag. | Der Server kennt keine Sprünge. | Nach Sprüngen auf dem anderen Gerät stimmt „von → bis“ dort nicht genau. |
| E7 | Vor einem Sprung aus dem Logbuch merkt sich die App die alte Stelle und bietet „Rückgängig“ an. | Ein falscher Tipp darf die Stelle nicht verlieren. | – |
| E8 | Kein Versions-Sprung, kein „Was ist neu“, kein Tag. | Ein Release braucht Fabians OK. | Kommt mit dem Release-PR. |

## Ausgangslage (geprüft am Code, 2026-11-28, `main` = `fdb031a`)

| Thema | Befund | Stelle |
|---|---|---|
| Schema | Fehlt `://`, bekommt „lokal“ `http`, „öffentlich“ `https`. | `ui/setup/SetupViewModel.kt` `parse()` |
| Formular | Zwei Textfelder, Platzhalter `192.168.1.10:13378` und `https://abs.example.org`. Dasselbe ViewModel bedient das TV-Formular. | `ui/setup/SetupScreen.kt`, `tv/setup/TvSetupScreen.kt` |
| Vorbefüllen | Aus dem Konto und aus dem QR-Code kommen ganze Adressen mit Schema ins Feld. | `SetupViewModel` `init`, `prefillUnlock`, `onQrScanned` |
| http-Freigabe | `Account.allowCleartext` hält `scheme://host:port`. Ein Netz-Interceptor verweigert alles andere. | `account/Account.kt`, `net/CleartextGuardInterceptor.kt` |
| Zertifikate | System- und Benutzer-CAs. Keine Ausnahme. | `res/xml/network_security_config.xml` |
| HTTP-Clients zum eigenen Server | Sieben Stellen bauen oder holen einen Client (Liste in Paket 2). | siehe dort |
| Sitzungen | `ProgressTracker` schreibt `local_sessions`. Neue Sitzung nach 10 Minuten Pause oder bei anderem Titel. Sprünge teilen nicht. | `playback/ProgressTracker.kt` |
| Hörverlauf | Je Titel, auf der Detailseite und als Tab im Inhalts-Blatt des Players. Ein Tipp spielt ab dem **Ende** der Sitzung. | `ui/extras/TitleExtrasUi.kt` `HistoryContent`, `historyItems` |
| Server-Sitzungen | `listening_sessions` (alle Geräte, für die Statistik) hat keine Startstelle und keinen Gerätenamen. `history_sessions` (je Titel) hat beides. | `db/entities/StatsEntities.kt`, `Phase3bEntities.kt` |
| Datenbank | Version 11, nur Auto-Migrationen. Exportierte Schemas unter `core/database/schemas/`. | `db/LauschigDatabase.kt` |
| Konto löschen | Jede Tabelle mit `serverId` steht in `AccountDataDao` (Löschen, „hat Daten“, Tabellenliste). | `db/dao/AccountDataDao.kt` |

---

## Paket 1: Adresseingabe

Branch `feat/adresse-schema`, von `main`.

### Verhalten

1. Vor jedem der beiden Adressfelder steht eine Auswahl mit genau zwei Werten: `http://` und `https://`.
2. Vorgabe: lokal `http://`, öffentlich `https://`.
3. Im Feld steht die Adresse ohne Schema: Host oder IP, wenn nötig mit Port und Pfad.
4. Der Platzhalter zeigt, was hineingehört: lokal `192.168.1.10:13378`, öffentlich `abs.example.org`.
5. Beginnt ein eingegebener oder eingefügter Text mit einem Schema (`http://` oder `https://`, Groß- und Kleinschreibung egal), wandert es in die Auswahl. Der Rest bleibt im Feld. Das gilt bei jeder Änderung des Feldes.
6. Ein anderes Schema (`ftp://…`) bleibt im Feld stehen und führt beim Anmelden zu „ungültige Adresse“ wie bisher.
7. Vorbefüllen aus einem Konto, aus dem QR-Code und beim vergessenen PIN zerlegt die Adresse ebenso in Auswahl und Feld.
8. Sind die Adressen fest (vergessener PIN, `addressesFixed`), ist auch die Auswahl gesperrt.
9. Die Nachfrage vor `http://` bleibt unverändert.

### Umsetzung

- `SetupUiState` bekommt `localScheme` und `publicScheme` (ein Enum `AddressScheme { HTTP, HTTPS }`, im Paket `ui/setup`).
- Eine reine Funktion `splitAddress(text, current): Pair<AddressScheme, String>` macht Regel 5. Sie wird in `onLocalChanged`, `onPublicChanged`, `onQrScanned`, `init` und `prefillUnlock` benutzt.
- `parse(raw, scheme)` setzt die Adresse aus Auswahl und Feld zusammen. Der bisherige Parameter `defaultScheme` entfällt.
- Neue Ereignisse `onLocalSchemeChanged`, `onPublicSchemeChanged`. Sie lösen `checkStatus()` aus wie eine Textänderung.
- Der Zustand muss Drehen und Prozess-Tod überstehen wie die übrigen Felder heute. Wie das ViewModel das heute hält, gilt auch für die neuen Felder.
- **Handy:** ein `SingleChoiceSegmentedButtonRow` mit zwei Segmenten über oder links neben dem Feld. Ist der Platz schmaler als 480 dp (also auf jedem Handy im Hochformat), steht es über dem Feld. Test-Tags `setupLocalScheme`, `setupPublicScheme`.
- **Fernseher:** dieselbe Auswahl mit den vorhandenen TV-Bausteinen (`tv/common`), per Steuerkreuz erreichbar, in der Fokus-Reihenfolge vor dem jeweiligen Feld.
- Texte: `setup_public_placeholder` wird `abs.example.org`. Die Einleitung `setup_intro` bekommt einen Satz: „Wähle http oder https und gib dann nur die Adresse ein.“ Englisch und Deutsch.
- `Account.computeServerId` bleibt unberührt: die gespeicherte Adresse ist dieselbe wie bisher.

### Tests

- `splitAddress`: ohne Schema, mit `http://`, mit `HTTPS://`, mit fremdem Schema, leer, nur Schema.
- ViewModel: Auswahl `http` + `192.168.1.5:13378` meldet an `http://192.168.1.5:13378` an. Auswahl `http` beim öffentlichen Feld führt zur http-Nachfrage. Einfügen von `https://x.example` ins lokale Feld stellt die Auswahl um.
- Vorbefüllen aus einem Konto mit `https://`-lokal und `http://`-öffentlich.
- QR-Code mit beiden Adressen.
- Oberfläche (Robolectric): beide Auswahlen da, gesperrt bei `addressesFixed`.
- Bestehende Setup- und TV-Setup-Tests bleiben grün, wo nötig angepasst.

---

## Paket 2: Zertifikats-Ausnahme

Branch `feat/tls-ausnahme`, **auf `feat/adresse-schema`** (beide ändern das Formular).

### Verhalten

1. Das Formular zeigt den Schalter „Zertifikatsfehler akzeptieren“, sobald mindestens eine der beiden Adressen `https://` gewählt hat und nicht leer ist. Vorgabe: aus.
2. Unter dem eingeschalteten Schalter steht ein Warntext: „Die App prüft dann nicht mehr, ob sie wirklich mit deinem Server spricht. Nur für eigene Server mit selbstsigniertem Zertifikat.“
3. Die Ausnahme gilt nur für `https://`-Adressen des Formulars, die sie brauchen, als `host:port`. Beim Anmelden wird jede zuerst streng geprüft. Besteht sie, bleibt sie geprüft. In die Ausnahme kommt sie nur, wenn ihr Zertifikat abgelehnt wird oder sie gerade nicht antwortet. (Geändert nach den Reviews am 2026-11-28; vorher: alle `https://`-Adressen.)
4. Sie wird mit dem Konto gespeichert und beim erneuten Anmelden vorbelegt. Wer sie dort ausschaltet und sich anmeldet, hat sie entfernt.
5. Schlägt eine Anmeldung an einer `https://`-Adresse am Zertifikat fehl und der Schalter ist aus, sagt die Fehlermeldung das: „Das Zertifikat des Servers wurde nicht akzeptiert. Bei einem selbstsignierten Zertifikat kannst du oben ‚Zertifikatsfehler akzeptieren‘ einschalten.“ (neuer `SetupError.CERTIFICATE`).
6. Die Seite „Verbindungsstatus“ zeigt bei einem Konto mit Ausnahme eine Zeile: „Zertifikat wird nicht geprüft“.
7. Am Fernseher steht derselbe Schalter im getippten Formular.
8. QR-Code und Übergabe ans TV: unverändert, ohne Ausnahme (E3).

### Umsetzung

**Modell**

- `Account.allowInsecureTls: Set<String>`, Vorgabe leer. Schlüssel: `HttpUrl.tlsKey() = "$host:$port"` (neben `cleartextKey()` in `Account.kt`).
- `DataStoreAccountStore.Dto` bekommt das Feld mit Vorgabe `emptySet()`. Alte gespeicherte Konten lesen sich ohne Änderung. Ein Test belegt das mit einem JSON ohne das Feld.
- `SetupUiState.insecureTls: Boolean`. `accountFor()` füllt `allowInsecureTls` aus den `https`-Adressen, wenn der Schalter an ist, sonst leer.

**Eine Stelle für das Vertrauen:** neue Datei `net/InsecureTls.kt`.

- `fun OkHttpClient.Builder.acceptingInsecureTls(allowed: () -> Set<String>): OkHttpClient.Builder`
- Sie setzt `sslSocketFactory(factory, trustManager)` und `hostnameVerifier(...)`.
- Der `trustManager` ist ein `X509ExtendedTrustManager`, der den Standard der Plattform umhüllt (`TrustManagerFactory.getInstance(getDefaultAlgorithm()).init(null as KeyStore?)`).
  - `checkServerTrusted(chain, authType, socket)` und die Variante mit `SSLEngine`: Gegenstelle aus der Handshake-Sitzung lesen (`peerHost`, `peerPort`). Steht `host:port` in `allowed()`, wird angenommen. Sonst entscheidet der Standard.
  - Ist die Gegenstelle nicht zu ermitteln, entscheidet der Standard. **Im Zweifel streng.**
  - Die Variante ohne Socket entscheidet immer der Standard.
  - `checkClientTrusted` und `getAcceptedIssuers` gehen an den Standard.
- Der `hostnameVerifier` nimmt an, wenn `host:port` (Port aus `session.peerPort`) in `allowed()` steht. Sonst entscheidet `OkHostnameVerifier`.
- `allowed` wird bei jedem Handshake gefragt, nicht beim Bauen des Clients. So wirkt ein Kontowechsel sofort.
- Ist `allowed()` leer, verhält sich der Client genau wie ohne diese Funktion. Ein Test belegt das.
- Keine Klasse, die allem vertraut. Kein `HostnameVerifier { _, _ -> true }`.

**Wer welche Menge bekommt**

| Stelle | Datei | Menge |
|---|---|---|
| API, Token-Erneuerung, Streams, Downloads, Cover | `net/NetModule.kt` (der `OkHttpClient()` für `ApiProvider`) | das angemeldete Konto, gelesen wie in `CleartextGuardInterceptor(store)` |
| Client für ein gespeichertes Profil | `ApiProvider.unauthenticatedClient(account)` | `account.allowInsecureTls` |
| Erreichbarkeitsprüfung | `connection/OkHttpReachabilityProbe.kt` | angemeldetes Konto und alle gespeicherten Konten zusammen (die Prüfung fragt auch Server gespeicherter Profile) |
| Anmeldung, Status, Sitzungstausch | `ui/setup/LoginClient.kt` | je Aufruf: die `https`-Adressen des Formulars, wenn der Schalter an ist |
| SSO | `ui/setup/OidcLogin.kt` | wie Anmeldung. Die Wahl muss im gespeicherten Versuch stehen (`OidcFlowContext`), weil der Browser den Prozess überleben kann |
| Abmelden | `account/ServerLogout.kt` | bekommt seine Clients von `ApiProvider`, also schon abgedeckt. Prüfen. |
| Android Auto, Cover | `auto/AutoModule.kt` | bekommt seinen Client von `ApiProvider`. Prüfen. |

- `LoginClient` bekommt in `login`, `status` und `refresh` einen Parameter `insecureTls: Set<String> = emptySet()`.
- Der Audible-Katalog (`external/AudibleCatalog.kt`) und RMAB bleiben unberührt und streng. Ein Test belegt: der Audible-Client hat keinen eigenen Trust-Manager.
- Nach dem Bauen: `grep` nach `OkHttpClient(` und `OkHttpClient.Builder` über `app/src/main`. Jede Fundstelle steht in der Tabelle oder ist ein Client, der nie den eigenen Server anspricht.

**Sonst**

- Diagnose-Log: beim Anmelden eine Zeile, dass die Ausnahme aktiv ist. Kein Host, keine Adresse (Regel aus `CLAUDE.md`).
- `docs/privacy-policy.md` und `docs/play-store/data-safety.md`: prüfen, ob dort „verschlüsselt übertragen“ ohne Einschränkung steht. Wenn ja, einen Satz zur Ausnahme ergänzen.
- README: ein Absatz unter den Verbindungs-Funktionen.

### Tests

Mit `MockWebServer` und einem selbstsignierten Zertifikat (`okhttp-tls`, `HeldCertificate`, nur als Test-Abhängigkeit; Apache 2.0).

1. Ausnahme für `host:port` gesetzt: Anfrage gelingt.
2. Keine Ausnahme: Anfrage scheitert mit `SSLHandshakeException`.
3. Ausnahme für einen **anderen** Port oder Host: scheitert.
4. Zertifikat auf falschen Namen, Ausnahme gesetzt: gelingt (E2).
5. Weiterleitung von einem Server mit Ausnahme auf einen ohne: scheitert.
6. Menge ändert sich zur Laufzeit: der nächste neue Handshake folgt der neuen Menge.
7. ViewModel: Schalter an → Konto hat die Schlüssel der `https`-Adressen, nicht der `http`-Adressen. Schalter aus → leer.
8. ViewModel: Zertifikatsfehler ohne Schalter → `SetupError.CERTIFICATE`.
9. Konto-Speicher: altes JSON ohne Feld, Hin- und Rückweg mit Feld.
10. Erneutes Anmelden belegt den Schalter aus dem Konto vor.

### Reviews

1. Sicherheits-Review durch einen Sub-Agenten (Fable, „kritisch“: Zertifikatsprüfung).
2. Externes Review über `modellwahl:codex`, Diff gegen `feat/adresse-schema`.
3. Befunde werden behoben oder mit Grund in dieser Spec unter „Restrisiko“ notiert.

### Restrisiko (bekannt, bewusst)

- Wer die Ausnahme einschaltet, ist für diese Server nicht gegen einen Angreifer im Netz geschützt. Das sagt der Warntext.
- Android nennt die Gegenstelle im Handshake: auf dem Emulator (API 35) belegt durch `InsecureTlsDeviceTest`, sieben Fälle. **Auf einem echten Gerät und im R8-Release ungeprüft**, bis Fabian testet. Nennt ein Gerät sie nicht, bleibt es streng: der Schalter wirkt dann nicht, öffnet aber auch nichts.
- Eine Übertragung, die schon läuft (Stream, Download), läuft nach dem Ausschalten der Ausnahme zu Ende. Geprüft wird je Anfrage.
- Hinter einem HTTP-Proxy kann der Port der Gegenstelle der des Proxys sein. Folge: streng, der Schalter wirkt dort nicht.
- War eine Adresse beim Anmelden nicht erreichbar, kommt sie in die Ausnahme, auch wenn ihr Zertifikat gültig wäre. Erneutes Anmelden, wenn sie erreichbar ist, nimmt sie wieder heraus.
- Ein Konto mit Ausnahme kann eine ältere App-Version nicht lesen (man wäre dort abgemeldet).
- Lint meldet `CustomX509TrustManager` als Warnung. Sie ist bewusst nicht unterdrückt. Vor einem Play-Release den Pre-Launch-Report ansehen.
- **Kein externes Review:** Codex und Gemini haben den Auftrag abgelehnt. Es gab drei Claude-Durchgänge, darunter das Sicherheits-Review.
- Folgeidee: statt „alles annehmen“ den Fingerabdruck des Zertifikats beim ersten Mal merken und danach nur diesen annehmen.

---

## Paket 3: Hör-Logbuch

Branch `feat/logbuch`, von `main`. Unabhängig von Paket 1 und 2.

### Begriffe

- **Eintrag:** ein Stück, das am Stück gehört wurde: Titel, Uhrzeit von–bis, Stelle von → bis, gehörte Zeit, Gerät.
- **Stelle:** Sekunden ab Buchanfang, wie überall in der App.

### Verhalten

**Aufzeichnen (dieses Gerät)**

1. Beim Start der Wiedergabe beginnt ein Eintrag an der aktuellen Stelle.
2. Der Eintrag wächst bei jedem Speichern des Fortschritts (alle 10 Sekunden und bei Pause).
3. Ein **neuer** Eintrag beginnt, wenn
   - ein anderer Titel startet,
   - die Pause länger als 10 Minuten war,
   - während der Wiedergabe mehr als 30 Sekunden gesprungen wurde (Kapitel, Regler, Lesezeichen, Sprung aus dem Logbuch),
   - nach einer Pause an einer Stelle fortgesetzt wird, die mehr als 30 Sekunden vom Ende des letzten Eintrags entfernt ist.
4. Beim Sprung während der Wiedergabe endet der alte Eintrag an der Stelle **vor** dem Sprung.
5. Beendet der Schlaf-Timer die Wiedergabe, bekommt der Eintrag das Kennzeichen „Schlaf-Timer“.
6. Endet das Buch, bekommt er das Kennzeichen „zu Ende gehört“.
7. Ein Eintrag mit weniger als 5 Sekunden gehörter Zeit wird gelöscht, sobald der nächste beginnt, und nie angezeigt.
8. Alles geschieht ohne Netz. Die Einträge verlassen das Gerät nicht.

**Anzeigen**

1. Neue Seite „Logbuch“: neueste Einträge oben, nach Tagen gruppiert („Heute“, „Gestern“, sonst Datum).
2. Ein Eintrag zeigt: Cover, Titel, Uhrzeit von–bis, Stelle von → bis, Kapitelname der Startstelle (wenn bekannt), gehörte Zeit, Gerät („Dieses Gerät“ oder der Name), Kennzeichen.
3. Geht ein Eintrag über Mitternacht, steht er unter dem Tag, an dem er begann.
4. Oben ein Filter „Nur dieser Titel“, wenn die Seite von einem Titel aus geöffnet wurde. Er lässt sich abschalten.
5. Die Seite zeigt zuerst die letzten 90 Tage. Ein Knopf „Ältere laden“ am Ende nimmt je 90 Tage dazu.
6. Leerer Zustand: „Noch nichts gehört. Was du hörst, steht hier als Eintrag.“
7. Offline steht ein Hinweis, dass Einträge anderer Geräte fehlen können.

**Springen**

1. Ein Tipp auf einen Eintrag öffnet ein Blatt mit zwei Aktionen:
   - **„Ab Anfang dieses Eintrags hören“** (Hauptaktion, hervorgehoben),
   - „Ab Ende dieses Eintrags hören“.
2. Der Sprung lädt den Titel, wenn er nicht geladen ist, und spielt ab genau dieser Stelle (kein zusätzliches Zurückspulen).
3. Danach erscheint eine Meldung „Zu 3:12:05 gesprungen“ mit „Rückgängig“. Rückgängig spielt den vorher geladenen Titel an der vorherigen Stelle. War vorher nichts geladen, gibt es kein Rückgängig.
4. Für einen Titel, den das Gerät nicht mehr kennt (auf dem Server gelöscht), sind die Aktionen gesperrt.
5. Ist bei einem Eintrag eines anderen Geräts die Startstelle nur geschätzt, steht „ca.“ davor.

**Einstiege**

| Wo | Was |
|---|---|
| Player, obere Leiste | Symbol „Logbuch“ (Test-Tag `playerLogbook`), öffnet das Logbuch gefiltert auf den laufenden Titel |
| Player, Inhalts-Blatt, Tab „Hörverlauf“ | heißt „Logbuch“, zeigt die Einträge des Titels in der neuen Form, mit „Alles anzeigen“ zur Seite |
| Detailseite eines Titels | der Abschnitt „Hörverlauf“ heißt „Logbuch“, zeigt die neuesten Einträge des Titels, „Mehr anzeigen“ öffnet die Seite gefiltert |
| Statistik-Seite | ein Knopf „Logbuch“ öffnet die Seite ungefiltert |
| Einstellungen | eine Zeile „Logbuch“ bei „Statistik“, ungefiltert |

Der alte Tipp „spielt ab Ende der Sitzung“ entfällt überall.

### Daten

**Neue Tabelle `listen_log`** (`core/database`, Entity `ListenLogEntity`)

| Spalte | Typ | Bedeutung |
|---|---|---|
| `id` | Text, Schlüssel | UUID |
| `serverId` | Text | Konto, oder die Kennung der Gerätebibliothek (`DeviceLibrary.SERVER_ID`) |
| `itemKey` | Text | Titel-Schlüssel wie in `local_sessions.itemId` |
| `sessionId` | Text | die `local_sessions.id`, in der der Eintrag lag |
| `startedAt`, `endedAt` | Zahl | Uhrzeit, Millisekunden |
| `startSec`, `endSec` | Kommazahl | Stelle |
| `listenedSec` | Kommazahl | echte Hörzeit |
| `endReason` | Text, leer erlaubt | `SLEEP_TIMER`, `FINISHED` oder leer |

Index auf (`serverId`, `startedAt`) und auf (`serverId`, `itemKey`).

**Geänderte Tabelle `listening_sessions`:** zwei neue Spalten, beide leer erlaubt: `startTimeSec` (Kommazahl), `deviceName` (Text).

**Migration:** Version 11 → 12 als Auto-Migration. Das neue Schema `12.json` wird mit exportiert und eingecheckt. Ein Migrationstest (wie die vorhandenen unter `core/database/src/test`) belegt: Daten aus 11 überleben, neue Spalten sind leer.

**Konto löschen:** `listen_log` kommt in `AccountDataDao` an allen drei Stellen dazu (Löschen, „hat Daten“, Tabellenliste). Die zugehörigen Tests werden ergänzt.

**Server-Sitzungen nachladen**

- `UserListeningSessionDto` bekommt `deviceInfo: DeviceInfoDto? = null`.
- `toEntity()` füllt `startTimeSec` aus `startTime` und `deviceName` nach derselben Regel wie `HistoryRepository.refresh` (Gerätename, sonst Modell, sonst Client-Name).
- Alte Zeilen haben die Spalten leer. Sie füllen sich nur in einem vollständigen Lauf. Deshalb: ein Stempel `sessions:log12:<serverId>` in `SyncStamps`. Fehlt er, gilt die Historie dieses Kontos einmal als unvollständig; nach dem nächsten vollständigen Lauf wird er gesetzt. Der vollständige Lauf folgt den vorhandenen Regeln (nur im ungedrosselten Netz oder auf Tipp).
- Solange `startTimeSec` leer ist, wird die Startstelle geschätzt: `currentTimeSec − timeListeningSec`, nicht unter 0, mit Kennzeichen „geschätzt“.

### Zusammenführen

Reine Funktion `LogbookAggregation.build(...)`, Paket `history`. Sie ersetzt `HistoryAggregation`.

Eingaben:
- `segments`: Zeilen aus `listen_log`,
- `local`: Zeilen aus `local_sessions`,
- `server`: Server-Sitzungen aus `listening_sessions` und `history_sessions`, nach `id` vereinigt. Bei doppelter `id` gewinnt die Zeile mit bekannter Startstelle, sonst die mit dem neueren `updatedAt`. Der Gerätename wird von der anderen übernommen, wenn er fehlt.

Regeln:
1. Jede `segments`-Zeile mit mindestens 5 Sekunden ist ein Eintrag „Dieses Gerät“, genau.
2. Eine `local`-Sitzung **ohne** zugehörige `segments`-Zeile (aus der Zeit vor diesem Update) ist ein Eintrag „Dieses Gerät“, grob.
3. Eine `server`-Sitzung, deren `id` eine `local`-Sitzung ist, wird verworfen (Regel 1 oder 2 deckt sie ab).
4. Jede andere `server`-Sitzung ist ein Eintrag des anderen Geräts.
5. Einträge unter 5 Sekunden entfallen. Sortiert wird nach `startedAt`, neueste zuerst.

Ergebnis je Eintrag: `id`, `itemKey`, `startedAt`, `endedAt`, `startSec`, `endSec`, `listenedSec`, `deviceName`, `thisDevice`, `startApproximate`, `endReason`.

`LogbookRepository` (ersetzt `HistoryRepository`):
- `observe(serverId, itemKey?, since)`: führt die Flows zusammen. Ohne `itemKey` für alle Titel des Kontos **und** der Gerätebibliothek.
- `refresh(serverId, itemKey)`: wie heute `HistoryRepository.refresh` (füllt `history_sessions`).
- Titel, Cover und Kapitelname kommen aus der lokalen Datenbank (`ItemDao`, Kapitel-Tabelle; für Folgen wie auf der Statistik-Seite). Kennt die Datenbank den Titel nicht, steht der Titel aus der Server-Sitzung da, ohne Cover.

### Aufzeichnen im Code

- Neue Klasse `playback/ListenLogRecorder` mit `ListenLogDao`. Sie kennt keinen Player, nur Aufrufe mit Zeit und Stelle. So ist sie mit virtueller Zeit testbar wie `ProgressTracker`.
- `ProgressTracker` ruft sie unter seinem eigenen Lock auf:
  - in `onPlaying` nach der Entscheidung über die Sitzung: `begin(sessionId, serverId, itemKey, pos, now)`. Der Recorder entscheidet nach Regel 3, ob er den letzten Eintrag fortsetzt.
  - in `save`: `update(pos, listenedDelta, now)`, bei `ended` mit Kennzeichen `FINISHED`.
  - neu `onSeekWhilePlaying(fromSec, toSec)`: speichert den Stand bei `fromSec`, und bei mehr als 30 Sekunden Abstand `split(fromSec, toSec, now)`.
  - neu `markSleepTimer()`: setzt das Kennzeichen am aktuellen oder zuletzt beendeten Eintrag, wenn dessen Ende höchstens 60 Sekunden zurückliegt.
- `PlaybackProgressBridge.onPositionDiscontinuity`: bei `DISCONTINUITY_REASON_SEEK` **während** der Wiedergabe und gleichem Titel `tracker.onSeekWhilePlaying(alt, neu)` in die Warteschlange stellen. Stellen werden über den `TimelineMapper` des Kontexts in Buch-Sekunden umgerechnet. Der Fall „Sprung in der Pause“ bleibt, wie er ist (`checkpoint`); Regel 3, letzter Punkt, fängt ihn beim nächsten Start.
- `SleepTimer`: wo er die Wiedergabe beendet (`player.pause()` am Ablauf), danach ein Rückruf `onSleepStopped`, den `PlaybackService` mit `tracker.markSleepTimer()` verdrahtet. Das Verlängern durch Schütteln löst nichts aus.
- Die gehörte Zeit eines Eintrags ist die Differenz, die der Tracker ohnehin zur Sitzung addiert. Die Sitzung selbst bleibt unverändert.
- Fehler im Recorder dürfen das Speichern des Fortschritts nie verhindern: abfangen, loggen, weiter.

### Oberfläche im Code

- Ziel `Logbook(itemKey: String? = null)` in `ui/nav/Destinations.kt`, eingetragen in `AppNavHost` wie `Stats` (mit `ReadableWidth`).
- Neues Paket `ui/logbook`: `LogbookViewModel`, `LogbookScreen`, `LogbookRow`, `LogbookEntrySheet`.
- `LogbookRow` und das Blatt werden auch von der Detailseite und vom Inhalts-Blatt benutzt (`ui/extras/TitleExtrasUi.kt`). `historyItems`, `HistoryRow`, `HistoryContent` und `HistoryEntry` gehen in den neuen Bausteinen auf.
- Springen: wie `TitleExtrasViewModel.jumpTo` (`seekToAndPlay`, sonst `play(serverId, key, sec)`). Vorher Titel und Stelle aus `player.state` merken. Die Meldung mit „Rückgängig“ läuft über den vorhandenen `snackbarHost`.
- Texte in Englisch und Deutsch. Vorhandene `history_*`-Texte werden weiterbenutzt, wo sie passen, sonst umbenannt. Deutsch heißt die Sache überall „Logbuch“, englisch „Listening log“.
- Bedienhilfe: jede Zeile hat eine zusammengefasste Beschreibung. Beide Aktionen sind als eigene Aktionen erreichbar.
- Fernseher: keine Änderung. Der TV-Code muss weiter bauen; benutzt er `HistoryRepository`, wird er auf das neue Repository umgestellt, ohne neue Oberfläche.

### Tests

- `ListenLogRecorder`: Start; Wachsen; Pause 5 Minuten setzt fort; Pause 11 Minuten beginnt neu; Sprung 20 Sekunden bleibt; Sprung 5 Minuten teilt, alter Eintrag endet vor dem Sprung; Fortsetzen an anderer Stelle nach Pause; anderer Titel; Schlaf-Kennzeichen; „zu Ende“; Mini-Eintrag wird gelöscht.
- `ProgressTracker`: die Sitzung ist nach einem Sprung dieselbe wie vorher (Statistik unverändert). Bestehende Tests grün.
- `PlaybackProgressBridge`: Sprung während der Wiedergabe erreicht den Tracker mit den richtigen Buch-Sekunden; Sprung über eine Dateigrenze.
- `LogbookAggregation`: die fünf Regeln je einzeln, die Vereinigung der Server-Quellen, die Schätzung.
- Migration 11 → 12 und `AccountDataDao`.
- `ListeningSessionSync`: neue Felder werden übernommen; fehlender Stempel macht die Historie einmal unvollständig.
- ViewModel: Filter, „Ältere laden“, Sprung an Anfang und Ende, Rückgängig.
- Oberfläche (Robolectric): Tagesgruppen, leerer Zustand, Blatt mit beiden Aktionen, gesperrte Aktionen bei unbekanntem Titel.
- `RmabTextsTest` bleibt grün.

---

## Ablauf

| Schritt | Was | Wer |
|---|---|---|
| 1 | Spec committen (`spec/adresse-tls-logbuch`) | Hauptsitzung |
| 2 | Paket 1 bauen | Sub-Agent, Sonnet |
| 3 | Paket 3 bauen, gleichzeitig in eigenem Worktree | Sub-Agent, Opus (Migration, Nebenläufigkeit im Tracker) |
| 4 | Paket 2 bauen, auf Paket 1 | Sub-Agent, Opus |
| 5 | Review je Paket; Paket 2 zusätzlich Sicherheits-Review und extern | Sub-Agenten |
| 6 | Befunde beheben, bis nichts Ernstes offen ist | Erbauer |
| 7 | Je Paket: `./gradlew testDebugUnitTest :abs-api:test :core:model:test`, `./gradlew lint`, `./gradlew assembleDebug assembleRelease`, alles in `timeout` | Hauptsitzung |
| 8 | Drei Pull Requests: Paket 1 → `main`, Paket 2 → `feat/adresse-schema`, Paket 3 → `main` | Hauptsitzung |
| 9 | Sammel-Branch `test/2026-11-28-abend` aus `main` + Paket 2 + Paket 3, Debug-APK bauen | Hauptsitzung |

Worktrees: `../lauschig-wt-logbuch` (Spec, Paket 1, Paket 2), `../lauschig-wt-logbuch-p3` (Paket 3), `../lauschig-wt-abend` (Sammel-Branch).

## Was nicht geschieht

- Kein Merge nach `main`, kein Tag, keine Versionsnummer, kein „Was ist neu“.
- Keine Installation auf einem Gerät ohne Fabians Wort.
- Keine neuen Abhängigkeiten außer `okhttp-tls` für Tests.
- Kein Logbuch am Fernseher, keine Ausnahme im QR-Code oder in der TV-Übergabe.

## Fertig heißt

1. Alle drei Pull Requests sind offen, CI-Befehle lokal grün.
2. Die Debug-APK des Sammel-Branchs liegt unter `../lauschig-wt-abend/app/build/outputs/apk/debug/`.
3. Diese Spec nennt unter „Stand der Umsetzung“ je Paket: PR, Abweichungen von der Spec, offene Punkte, was auf dem Gerät noch zu prüfen ist.

## Zum Testen am Abend (für Fabian)

1. **Adresse:** Profil hinzufügen. Auswahl umstellen, ganze Adresse mit `https://` einfügen, mit IP und `http` anmelden.
2. **Zertifikat:** Server mit selbstsigniertem Zertifikat. Ohne Schalter: Meldung zum Zertifikat. Mit Schalter: Anmeldung, Cover, Stream und Download laufen.
3. **Logbuch:** ein paar Minuten hören, Kapitel springen, pausieren, Schlaf-Timer auslaufen lassen. Dann Player → Logbuch: je Stück ein Eintrag, „Ab Anfang“ springt zurück, „Rückgängig“ bringt die alte Stelle wieder.
4. Die Debug-APK hat dieselbe Paket-Kennung wie die Release-App, aber einen anderen Schlüssel. Über eine installierte Release-Version lässt sie sich nicht installieren, nur über eine frühere Debug-Version.

## Stand der Umsetzung (2026-11-28)

| Paket | Pull Request | Stand |
|---|---|---|
| 1 Adresseingabe | [#59](https://github.com/Detair/lauschig/pull/59) → `main` | gebaut, ein Review, Befunde behoben |
| 2 Zertifikats-Ausnahme | auf `feat/adresse-schema` gestapelt | gebaut, Sicherheits-Review und zwei weitere Durchgänge, Befunde behoben, Emulator-Test grün |
| 3 Hör-Logbuch | [#60](https://github.com/Detair/lauschig/pull/60) → `main` | gebaut, ein Review, Befunde behoben |

Tests, Lint, Debug- und Release-Build liefen je Paket lokal grün.

### Abweichungen von dieser Spec

- **Paket 1:** Die Auswahl steht auf Handys über dem Feld (Schwelle 480 dp statt 360 dp). Am Fernseher hat der Weg mit dem Steuerkreuz je Feld einen Halt mehr.
- **Paket 2:** Ausnahme nur für Adressen, die sie brauchen (Verhalten 3). Die Erreichbarkeitsprüfung nimmt nicht die Vereinigung aller Konten, sondern die Entscheidung des Kontos, dem die Adresse gehört. Zusätzlich: fällt die Ausnahme weg, werden offene Verbindungen und wiederaufgenommene TLS-Sitzungen zu dem Server abgelehnt. Ein Zertifikatsfehler bei SSO meldet „nicht erreichbar“, nicht den Zertifikats-Text.
- **Paket 3:** Auf der Detailseite und im Inhalts-Blatt zeigen die Einträge kein Cover und keinen Titel (wäre doppelt). Bei Folgen steht der Name der Folge. Ein Eintrag mit Kennzeichen wird nie fortgesetzt. Beim Sprung während der Wiedergabe wird der Fortschritt nicht an der alten Stelle gespeichert (sonst hätten sich die Sitzungen geändert). Die Meldung „gesprungen“ erscheint erst, wenn der Player dort spielt.

### Auf dem Gerät noch zu prüfen

- Paket 1: Formular auf Handy und Fernseher.
- Paket 2: echter Server mit selbstsigniertem Zertifikat: Anmeldung, Cover, Stream, Download, Android Auto; Schalter am Fernseher mit der Fernbedienung; Release-Build.
- Paket 3: Sprung während der Wiedergabe (Kapitel, Regler), Schlaf-Timer-Kennzeichen, „Rückgängig“ über dem Player, das zweite Blatt über dem Inhalts-Blatt, TalkBack, das einmalige Nachladen der Historie im WLAN.
