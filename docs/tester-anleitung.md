# Lauschig testen – Anleitung für Tester

Stand: 2026-12-30. Teil A geht mit jeder Version ab 0.6.0. Teil B braucht Version 0.7.0 oder neuer. Der Abschnitt „Einrichten mit dem Handy“ braucht Version 0.8.0 oder neuer, am Handy und am Fernseher. Teil C braucht Version 0.9.0 oder neuer. Teil D, E und F brauchen Version 0.10.0 oder neuer, Teil G die Version danach.

Fehler und Auffälligkeiten bitte als [Issue auf GitHub](https://github.com/Detair/lauschig/issues) melden oder direkt an Fabian. Hilfreich: Gerät, Android-Version, was du getan hast, was du erwartet hast, was passiert ist. Am Handy dazu das Diagnose-Log (Einstellungen → Über → Diagnose-Log teilen).

## Teil A: Serveradressen per QR-Code (zwei Handys oder Handy und Tablet, ab Version 0.6.0)

Du brauchst: zwei Android-Geräte (Android 9 oder neuer) und ein Konto auf einem Audiobookshelf-Server.

1. Auf beiden Geräten die aktuelle APK von <https://github.com/Detair/lauschig/releases> installieren.
2. Gerät 1: anmelden wie gewohnt (Adressen, Benutzername, Passwort).
3. Gerät 1: Einstellungen → Verbindungsstatus → „Serveradressen als QR-Code“. Der Code bleibt offen.
4. Gerät 2: App zum ersten Mal starten, bei der Einrichtung „QR-Code scannen“ antippen und die Kamera erlauben.
5. Gerät 2 auf den Code von Gerät 1 richten.

Bitte notieren:

| Frage | Antwort |
|---|---|
| Erkennt die Kamera den Code? Wie schnell ungefähr? | |
| Stehen danach beide Adressen richtig in den Feldern? | |
| Bleiben Benutzername und Passwort leer (so soll es sein)? | |
| Klappt es auch bei wenig Licht und aus einem halben Meter Abstand? | |
| Was passiert, wenn du die Kamera nicht erlaubst? Erwartet: ein Hinweis, Tippen geht weiter. | |
| Geräte und Android-Versionen | |

## Teil B: Google TV / Android TV (ab Version 0.7.0)

Du brauchst: ein Gerät mit Google TV oder Android TV (Android 9 oder neuer), die Fernbedienung und ein Konto auf einem Audiobookshelf-Server.

### Installieren

Die App ist noch nicht im Play Store. Am einfachsten:

1. Am Fernseher die App „Downloader“ (von AFTVnews) aus dem Play Store installieren und ihr erlauben, unbekannte Apps zu installieren.
2. Im Downloader die Adresse der APK eingeben. Sie steht auf der [Release-Seite](https://github.com/Detair/lauschig/releases) unter „Assets“.
3. Installieren, dann „Lauschig“ in der App-Reihe des Fernsehers öffnen.

Mit einem Rechner geht es auch über `adb install lauschig-0.10.0.apk`.

### Was die App am Fernseher können soll

1. **Einrichten:** mit dem Handy (siehe unten) oder Adressen, Benutzername und Passwort mit der Fernbedienung tippen.
2. **Start:** Reihen „Weiterhören“, „Nächster Band“, „Neu hinzugefügt“, „Serien“.
3. **Stöbern:** Bibliothek, Serie, Titelseite, Suche.
4. **Player:** OK = Pause/Weiter, links/rechts = spulen, runter = Kapitel, Tempo, Sleep-Timer.
5. **Einstellungen:** Profil wechseln, PIN, „Bild aus nach“, Verbindung, Abmelden.

### Prüfliste

Bitte jede Zeile kurz beantworten. Die ersten Fragen kann kein Emulator beantworten, sie sind am wichtigsten.

| # | Prüfung | Ergebnis |
|---|---|---|
| 1 | Gerät, Android-Version, Ton über Fernseher, Soundbar oder Verstärker? | |
| 2 | Erscheint Lauschig mit Banner in der App-Reihe? | |
| 3 | Einrichtung nur mit der Fernbedienung: Kommt man durch alle Felder und zum Knopf „Anmelden“? Stört die Bildschirmtastatur? | |
| 4 | Ist auf jeder Seite klar sichtbar, wo der Fokus steht? Gab es eine Stelle, an der er „verschwand“? | |
| 5 | Führt Zurück überall eine Seite zurück und von der Startseite aus der App? | |
| 6 | Player: OK, links, rechts, runter wie oben beschrieben? Wirken die Tasten Play/Pause und Spulen der Fernbedienung? | |
| 7 | **Langer Lauf:** eine Stunde am Stück hören. Startet der Bildschirmschoner? Läuft der Ton weiter? Geht der Fernseher oder das Gerät von selbst in den Ruhezustand? Nach welcher Zeit? | |
| 8 | **Bild aus:** Wird die Player-Seite nach der eingestellten Zeit schwarz? Kommt das Bild mit einer Taste zurück, ohne dass die Wiedergabe pausiert oder spult? | |
| 9 | Zur Startseite des Fernsehers wechseln, während Ton läuft: Zeigt das System eine Wiedergabe-Karte? Führt sie zurück in den Player? | |
| 10 | Sleep-Timer auf 15 Minuten: Blendet der Ton aus? Verlängert OK während des Ausblendens? | |
| 11 | Gerät aus- und wieder einschalten: Ist man noch angemeldet? Geht „Weiterhören“ an der richtigen Stelle weiter? | |
| 12 | Mit zwei Profilen: Fragt der Fernseher beim Start „Wer hört?“ Fragt ein Profil mit PIN die PIN? | |
| 13 | Suche mit der Tastatur des Fernsehers und, falls vorhanden, mit der Sprach-Eingabe der Tastatur. | |
| 14 | Wirkt etwas zu klein, abgeschnitten oder am Rand zu knapp? Bitte ein Foto. | |
| 15 | Stockt etwas (Rollen durch die Bibliothek, Cover laden)? Stürzt die App ab? | |

### Einrichten mit dem Handy (ab Version 0.8.0)

Du brauchst: den Fernseher, ein Android-Handy mit Lauschig und einem Konto mit Passwort (nicht SSO). Beide im selben Heimnetz, beide mit Version 0.8.0 oder neuer.

1. Am Fernseher Lauschig öffnen. Die Einrichtung zeigt einen QR-Code und eine vierstellige Zahl.
2. Am Handy: Einstellungen → „Fernseher einrichten“ → „Code scannen“.
3. Die Kamera auf den Code richten.
4. Am Handy die Zahl mit der am Fernseher vergleichen, das Passwort tippen und „Fernseher einrichten“ antippen.
5. Am Fernseher erscheint „Diesen Fernseher einrichten?“ mit den Adressen des Servers. „Einrichten“ wählen.

Wie das funktioniert, steht in [`tv-einrichtung-mit-dem-handy.md`](tv-einrichtung-mit-dem-handy.md).

| # | Prüfung | Ergebnis |
|---|---|---|
| H1 | Scan aus Sofa-Entfernung: Erkennt das Handy den Code am Fernseher aus zwei bis drei Metern? Wie schnell ungefähr? | |
| H2 | Ist die Zahl am Handy dieselbe wie am Fernseher? | |
| H3 | Falsches Passwort: Sagt das Handy „Das Passwort stimmt nicht.“ und ist das Feld danach leer? Klappt es danach mit dem richtigen Passwort, ohne neu zu scannen? | |
| H4 | Nur Mobilfunk: am Handy WLAN aus, dann senden. Erwartet: „Das Handy ist nicht per WLAN oder Kabel im Heimnetz.“ Es geht nichts weg, auch keine Anmeldung am Server. | |
| H4b | Gäste-WLAN: Handy im Gäste-WLAN, Fernseher im normalen Netz. Ein Gäste-WLAN zählt als Heimnetz, das Handy versucht es also. Was sagt es? Meist erwartet: „Das Handy erreicht den Fernseher nicht. …“ (wenn das Gäste-WLAN abgeschottet ist) oder „Die App ist gerade nicht mit dem Server verbunden. …“ | |
| H5 | Abgelaufener Code: Code scannen, dann mehr als 5 Minuten warten oder am Fernseher „Neuer Code“ wählen, dann senden. Erwartet: Der Fernseher meldet sich nicht an. Das Handy sagt, dass der Code abgelaufen ist oder es den Fernseher nicht erreicht, und rät zum neuen Scan. | |
| H6 | Erfolg: Steht am Handy beim Senden „Bestätige die Einrichtung jetzt am Fernseher.“? Nach „Einrichten“ am Fernseher: Zeigt der Fernseher die Startseite und das Handy „Der Fernseher ist eingerichtet.“? | |
| H7 | Rückfrage abbrechen: Am Fernseher „Abbrechen“ wählen. Erwartet am Handy: „Am Fernseher wurde abgebrochen oder nicht bestätigt.“ Am Fernseher: „Die Einrichtung wurde abgebrochen. Zum Server ging nichts.“ | |
| H8 | Rückfrage mit Zurück beantworten. Erwartet: wie H7. | |
| H9 | Rückfrage liegen lassen: eine Minute lang nichts drücken. Erwartet: wie H7, nach etwa 60 Sekunden. | |
| H10 | Steht der Fokus auf der Rückfrage zuerst auf „Abbrechen“? Sind `http://`-Adressen als unverschlüsselt markiert? | |

### Bekannte Grenzen der ersten TV-Version

- Anmeldung über SSO geht am Fernseher noch nicht, auch nicht über das Handy.
- Keine Downloads, keine Podcasts, keine Statistik, kein Cast am Fernseher.

## Teil C: Logbuch, Adresseingabe und Adresswechsel (Handy oder Tablet, ab Version 0.9.0)

Du brauchst: ein Android-Gerät mit Lauschig 0.9.0 und ein Konto auf einem Audiobookshelf-Server. Für C8 bis C10 einen Server mit selbstsigniertem Zertifikat, für C11 bis C14 ein Konto mit lokaler **und** öffentlicher Adresse.

Bitte jede Zeile kurz beantworten.

| Nr. | Was du tust und was passieren soll | Ergebnis |
|---|---|---|
| C1 | Ein paar Minuten hören, pausieren. Im Player das Uhr-Symbol „Logbuch öffnen“ antippen. Erwartet: ein Eintrag mit Titel, Uhrzeit und „von – bis“. | |
| C2 | Beim Hören ein Kapitel weiter springen, weiterhören. Erwartet: ab dem Sprung ein neuer Eintrag. | |
| C3 | Einen Eintrag antippen → „Ab Anfang dieses Eintrags hören“. Erwartet: Die Wiedergabe springt dorthin, unten steht „Zu … gesprungen“. | |
| C4 | Direkt danach „Rückgängig“ antippen. Erwartet: die Stelle von vorher. | |
| C5 | Den Sleep-Timer auslaufen lassen. Erwartet: Der Eintrag trägt „Sleep-Timer“. | |
| C6 | Die App aus „Zuletzt verwendet“ wischen, neu öffnen, im Logbuch zu einem Eintrag springen. Erwartet: Es spielt ab dieser Stelle. | |
| C7 | Auf einem zweiten Gerät oder in der Weboberfläche hören, dann das Logbuch öffnen (Einstellungen → Logbuch). Erwartet: Der Eintrag des anderen Geräts erscheint, die Stelle vielleicht mit „ca.“. | |
| C8 | Abmelden oder ein Profil hinzufügen. Im Formular: Steht vor jeder Adresse die Auswahl `http://` / `https://`, und steht im leeren Feld ein Beispiel? | |
| C9 | `https://`-Adresse des Servers mit selbstsigniertem Zertifikat eintragen, anmelden. Erwartet: Fehler mit dem Hinweis auf „Zertifikatsfehler akzeptieren“. | |
| C10 | „Zertifikatsfehler akzeptieren“ einschalten, anmelden. Erwartet: Warnung im Formular, Anmeldung klappt, Cover und Wiedergabe gehen. Unter Einstellungen → Verbindungsstatus steht „Zertifikat wird nicht geprüft“. | |
| C11 | Zu Hause im WLAN: Welche Adresse zeigt Einstellungen → Verbindungsstatus? Erwartet: die lokale. | |
| C12 | WLAN am Gerät ausschalten (Mobilfunk an). Erwartet: nach wenigen Sekunden die öffentliche Adresse. | |
| C13 | Im WLAN bleiben und den lokalen Zugang zum Server kappen (zum Beispiel den Port sperren). Erwartet: nach spätestens etwa zwei bis drei Minuten die öffentliche Adresse; ein laufender Stream spielt weiter oder startet von selbst neu. | |
| C14 | Den lokalen Zugang wieder öffnen. Erwartet: nach spätestens etwa zwei Minuten wieder die lokale Adresse. | |
| | Gerät und Android-Version | |

## Teil D: Navigation, Laden und Suche (Handy oder Tablet, ab Version 0.10.0)

Du brauchst: ein Android-Gerät und ein Konto auf einem Audiobookshelf-Server. Für D9 ein zweites Gerät mit demselben Konto.

Bitte jede Zeile kurz beantworten. Stand 2026-12-28: Diese Punkte laufen in automatischen Tests und wurden im Emulator angesehen, auf einem echten Gerät fehlt die Prüfung noch.

| Nr. | Was du tust und was passieren soll | Ergebnis |
|---|---|---|
| D1 | Auf einer Titelseite sehr schnell zweimal auf Zurück im Kopf der Seite tippen. Erwartet: genau eine Seite zurück, nie ein leerer Bildschirm. | |
| D2 | Android 13 oder neuer: vom Rand langsam nach innen wischen und halten. Erwartet: Die Seite darunter wird schon sichtbar; Loslassen geht zurück, Zurückschieben bricht ab. | |
| D3 | Startseite, neben „Weiterhören“ auf „Alle“ tippen. Erwartet: Bibliothek mit dem Reiter „Am Hören“. | |
| D4 | Neu anmelden und sofort in die Bibliothek gehen. Erwartet: „Deine Bibliothek wird geladen…“, bis die ersten Titel da sind. | |
| D5 | Startseite, Bibliothek und Entdecken nach unten ziehen. Erwartet: Der Kreis dreht sich, bis der Abgleich fertig ist. Im Flugmodus nach wenigen Sekunden: „Dein Server ist gerade nicht erreichbar.“ | |
| D6 | In der Suche „Alle … Titel anzeigen“ antippen, einen Treffer öffnen, zurück. Erwartet: Die Liste ist noch ausgeklappt. | |
| D7 | In der Suche und unter Downloads bei offener Tastatur zum letzten Eintrag rollen. Erwartet: Die Tastatur geht zu, der letzte Eintrag ist ganz zu sehen. | |
| D8 | Per Google Assistant einen Titel verlangen, den es nicht gibt. Erwartet: Die Suche öffnet sich mit deinen Worten. Am Fernseher: eine Meldung. | |
| D9 | Auf dem zweiten Gerät einen Titel weiterhören, der hier nicht geladen ist, dann hier die App öffnen. Erwartet: Der Hinweis nennt den Titel. „Zurück“ setzt nur die Stelle zurück, es spielt nichts los. | |
| D10 | Ein Menü oder einen Filter öffnen und das Gerät drehen. Erwartet: Menü und Filter bleiben. | |
| D11 | Neu anmelden, während der Server sehr langsam antwortet (über 60 Sekunden je Anfrage). Erwartet: Nach dem ersten Fehlschlag steht in Start, Bibliothek und Entdecken (am Fernseher in Start und Bibliothek) „Deine Bibliothek konnte nicht geladen werden“. „Erneut versuchen“ zeigt wieder das Laden. | |
| D12 | Wie D11, aber mit etwa 25 Sekunden je Anfrage. Erwartet: „Deine Bibliothek wird geladen…“, bis die ersten Titel da sind, ohne Fehlermeldung. | |
| D13 | Mit geladener Bibliothek bei sehr langsamem Server die Startseite nach unten ziehen. Erwartet: Nach 60 Sekunden verschwindet der Kreis und es erscheint „Dein Server braucht gerade länger. Deine Bibliothek wird im Hintergrund weiter aktualisiert.“ | |
| D14 | Wie D11, dann auf der Startseite „Erneut versuchen“. Erwartet: genau ein Ladekreis, in der Mitte der Seite. | |
| | Gerät und Android-Version | |

## Teil E: Fernseher (Google TV oder Android TV, ab Version 0.10.0)

Du brauchst: einen Fernseher mit Lauschig und ein Konto auf einem Audiobookshelf-Server. Für E1 bis E5 zwei Profile, eines davon mit PIN. Für E8 ein zweites Gerät mit demselben Konto.

Bitte jede Zeile kurz beantworten. Stand 2026-12-28: Diese Punkte laufen in automatischen Tests und wurden zum Teil im Emulator angesehen, auf einem echten Fernseher sind sie ungeprüft.

| Nr. | Was du tust und was passieren soll | Ergebnis |
|---|---|---|
| E1 | Das Profil mit PIN öffnen, pausieren, HOME drücken, gut 15 Minuten warten, Lauschig öffnen. Erwartet: „Wer hört zu?“, und die Seite von vorher blitzt nicht auf. | |
| E2 | Wie E1, aber nach ein, zwei Minuten zurückkommen. Erwartet: die Seite von vorher, keine Frage. | |
| E3 | Wie E1, aber der Titel läuft weiter, während der Startbildschirm des Fernsehers zu sehen ist. Erwartet: keine Frage, solange etwas läuft. | |
| E4 | Mit dem PIN-Profil hören, die App in den Android-Einstellungen beenden, die Play-Taste drücken. Erwartet: Es spielt nichts. Kommt der Hinweis „Wähle erst in Lauschig, wer zuhört.“? | |
| E5 | Pausieren, HOME, gut 15 Minuten warten, Play-Taste drücken. Erwartet: Es spielt nichts. Nach der Antwort auf „Wer hört zu?“ geht die Taste wieder. | |
| E6 | Ein Buch einer Serie bis zum Ende hören. Erwartet: „Fertig gehört“ mit „Weiter mit Band …“ und „Nochmal hören“. Beide Knöpfe ausprobieren. | |
| E7 | Während ein Titel geladen ist, den Player mit Zurück verlassen und in der Startseite nach links gehen. Erwartet: „Läuft gerade“ oben in der Leiste führt zurück in den Player. | |
| E8 | Auf dem zweiten Gerät weiter hinten weiterhören, dann am Fernseher die Titelseite öffnen. Erwartet: „Auf einem anderen Gerät weitergehört.“ mit „Zurück zu …“, und der Knopf setzt die Stelle zurück. | |
| E9 | Den Server beenden, während Lauschig am Fernseher offen ist, und eine Minute warten. Erwartet: Startseite, Bibliothek und Serie sagen oben, dass der Server fehlt. „Erneut versuchen“ zeigt „Prüfe alle Adressen …“ und dann das Ergebnis. | |
| E10 | Auf einer Titelseite die Serienzeile öffnen, dann Zurück. Erwartet: Der Fokus steht wieder auf der Serienzeile. | |
| E11 | In „Weiterhören“ weit nach rechts gehen, einen Titel starten, zurück zur Startseite. Erwartet: Der Fokus ist zu sehen und nicht verloren. | |
| E12 | Auf einer Titelseite mit Serie „Weiterhören“ drücken, kurz hören, Zurück. Erwartet: Der Fokus steht auf „Weiterhören“. | |
| E13 | Einen Titel mindestens 30 Sekunden hören, Pause, den Server beenden, eine Minute warten, „Weiterhören“ drücken. Erwartet: Er springt ein paar Sekunden zurück und spielt weiter, soweit er geladen ist. | |
| | Gerät und Android-Version | |

## Teil F: Serveradresse ändern (Handy, Tablet oder Fernseher, ab Version 0.10.0)

Du brauchst: ein Konto auf einem Audiobookshelf-Server, der unter zwei Adressen erreichbar ist (zum Beispiel lokal und öffentlich), einen geladenen Titel und einen angefangenen Titel. Am besten mit einem Testkonto.

Der Weg: Einstellungen → Verbindungsstatus → „Serveradresse ändern“. Am Fernseher: Einstellungen → „Serveradresse ändern“.

Bitte jede Zeile kurz beantworten. Stand 2026-12-28: Diese Punkte laufen in automatischen Tests und im Emulator. Auf einem echten Tablet ist nur ein Teil geprüft, darunter der Adresswechsel mit erhaltenen Downloads (F1).

| Nr. | Was du tust und was passieren soll | Ergebnis |
|---|---|---|
| F1 | Die Adresse gegen die andere Adresse desselben Servers tauschen, „Speichern“. Erwartet: kein Passwort nötig. Bibliothek, Downloads und Hörfortschritt sind da wie vorher, nichts lädt neu herunter. | |
| F2 | Im Flugmodus einen geladenen Titel ein paar Minuten hören, Flugmodus aus und sofort die Adresse ändern. Erwartet: Die neue Stelle kommt auf dem Server an. | |
| F3 | Die Adresse ändern, während ein Titel als Stream läuft. Erwartet: Er spielt weiter oder setzt nach kurzer Pause an derselben Stelle fort. | |
| F4 | Die Adresse eines anderen Audiobookshelf-Servers oder einen Tippfehler eintragen. Erwartet: eine Meldung mit dem Grund, und nach „Zurück“ geht alles wie vorher. | |
| F5 | Zur richtigen Adresse eine zweite eintragen, die gerade nicht antwortet. Erwartet: „Adresse nicht geprüft“. „Abbrechen“ ändert nichts, „Trotzdem speichern“ speichert beide. | |
| F6 | Im Flugmodus nur eine von zwei Adressen löschen oder das Heim-WLAN ändern. Erwartet: Es wird sofort gespeichert. | |
| F7 | Nach F1 abmelden, Downloads behalten, mit der neuen Adresse wieder anmelden. Erwartet: Downloads und Hörfortschritt sind wieder da. | |
| F8 | Mit zwei Profilen die Adresse des einen ändern. Erwartet: Das andere Profil hat noch seine alte Adresse. | |
| F9 | Am Fernseher die Adresse mit der Fernbedienung ändern. Erwartet: Jedes Feld und „Speichern“ sind erreichbar, der Fokus ist immer zu sehen. | |
| | Gerät und Android-Version | |

## Teil G: Sleep-Timer im Dunkeln (Handy oder Tablet, ab der Version nach 0.10.0)

| Nr. | Was du tust und was passieren soll | Ergebnis |
|---|---|---|
| G1 | Abends im dunklen Zimmer den Sleep-Timer öffnen. Erwartet: Alle Auswahlen sind sofort zu sehen, 30 und 45 Minuten sind auf einen Blick zu unterscheiden und sicher zu treffen. | |
| G2 | Einen Timer starten und das Blatt wieder öffnen. Erwartet: Die laufende Auswahl ist farbig gefüllt, „Timer ausschalten“ ist ein großer Knopf. | |
| | Gerät und Android-Version | |
