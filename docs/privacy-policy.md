# Privacy Policy / Datenschutzerklärung — Lauschig

Last updated / Stand: 2026-12-28

Für die Versionen bis 0.5.2 gilt die [Fassung vom 2026-11-06](https://github.com/Detair/lauschig/blob/v0.5.2/docs/privacy-policy.md). / For versions up to 0.5.2 the [version of 2026-11-06](https://github.com/Detair/lauschig/blob/v0.5.2/docs/privacy-policy.md) applies.

## Deutsch

**Lauschig** ist ein Android-Client für Audiobookshelf-Server. Die App wird als Open-Source-Projekt (GPL-3.0-or-later) entwickelt.

**Mit wem spricht die App?** Mit dem Audiobookshelf-Server, dessen Adresse du bei der Einrichtung selbst einträgst. Dazu kommt ein optionaler Dienst, der unten beschrieben ist: der öffentliche Audible-Katalog. Auf Geräten mit den Google-Play-Diensten kommt Googles Cast-Framework hinzu, sobald du den großen Player öffnest (siehe „Chromecast“). Es gibt keinen Server des Entwicklers, mit dem die App kommuniziert. Betreibt jemand anderes deinen Audiobookshelf-Server, ist diese Person für die dort gespeicherten Daten zuständig.

**Anmeldung per SSO.** Bietet dein Server eine Anmeldung über einen externen Anbieter an und du wählst sie, öffnet die App dafür den Browser. Die Anmeldung läuft dann zwischen dir, deinem Server und diesem Anbieter; die App erhält am Ende nur die Token deines Servers. Wenn du ein Profil hinzufügst, eine vergessene PIN aufhebst oder weitere Profile auf dem Gerät sind, bittet die App den Anbieter um eine neue Anmeldung: Er soll nach deinen Zugangsdaten fragen, auch wenn der Browser dort noch angemeldet ist. Ob er das tut, entscheidet der Anbieter.

**Mehrere Profile.** Auf einem Gerät können mehrere Konten angemeldet sein. Jedes hat seine eigenen Daten: Fortschritt, Downloads, Lesezeichen und letzte Suchen bleiben bei ihm, ein Wechsel löscht nichts. Die App spricht für jedes Profil nur mit dessen Server.

**Schutz eines Profils (optional, standardmäßig aus).** Ein Profil lässt sich mit einer eigenen PIN oder der Gerätesperre schützen. Die PIN liegt nur auf dem Gerät, als gesalzener Hash und verschlüsselt, und verlässt es nicht. Die Gerätesperre fragt Android mit seiner eigenen Abfrage ab: Die App erfährt nur, ob sie bestanden wurde, und sieht weder einen Fingerabdruck noch den Code der Sperre. Der Schutz soll Kinder vom Wechsel abhalten; gegen jemanden mit vollem Zugriff auf das Gerät schützt er nicht.

**Audible-Katalog (optional, standardmäßig aus).** Fehlende Bände einer Serie schlägt die App nur nach, wenn du zustimmst, und zwar jedes Profil für sich: Die Serienseite fragt jedes Profil einmal, und in den Einstellungen lässt sich das unter „Fehlende Bände von Audible ergänzen“ jederzeit ändern. Beim Abmelden und beim Entfernen des Profils endet die Zustimmung. Mit deiner Zustimmung fragt die App auf Serienseiten online den öffentlichen Audible-Katalog (api.audible.*, Region in den Einstellungen wählbar) nach den Bänden der Serie; kennt dieser einen Titel nicht, fragt sie auch den Katalog einer zweiten Region. Dabei gehen die ASINs deiner Bücher und, wie bei jeder Verbindung, deine IP-Adresse an Audible, aber keine Kontodaten, keine Serveradresse und kein Hörfortschritt. Die Antworten speichert die App lokal und fragt nach spätestens sieben Tagen neu; sie verlassen das Gerät nicht. Cover fehlender Bände lädt sie über https von den Bilder-Servern, die Audible in seinen Antworten nennt (Amazon). Ohne Zustimmung unterbleibt jede Anfrage.

**Serveradressen als QR-Code (optional).** Ein angemeldetes Gerät kann die Adressen deines Servers als QR-Code anzeigen, damit ein weiteres Gerät sie bei der Einrichtung oder beim Ändern der Serveradresse scannt. Im Code stehen nur die lokale und die öffentliche Adresse, kein Benutzername, kein Passwort, kein Token und kein WLAN-Name. Der Code entsteht auf dem Gerät. Zum Scannen nutzt die App die Kamera: Die Bilder wertet sie nur auf dem Gerät und nur in diesem Moment aus, sie werden weder gespeichert noch gesendet. Der Scan füllt nur die zwei Adressfelder; angemeldet wird dadurch niemand.

**Fernseher mit dem Handy einrichten (optional).** Unter „Fernseher einrichten“ scannt das Handy den QR-Code, den Lauschig auf einem Fernseher zeigt. Danach meldet sich das Handy mit deinem Passwort bei deinem eigenen Server an und erhält dort eine neue Anmeldung für den Fernseher. Dein Passwort geht dabei nur an deinen Server. Zum Fernseher gehen nur die Adressen deines Servers und diese neue Anmeldung (ein Aktualisierungs-Token). Sie gehen verschlüsselt und direkt im lokalen Netz an den Fernseher, dessen Code du gescannt hast, nie über das Internet. Der Fernseher nutzt die Anmeldung dann bei deinem Server. Klappt die Einrichtung nicht, versucht das Handy, die neue Anmeldung am Server wieder zu beenden. Das Handy speichert nichts über den Fernseher.

**Welche Daten werden verarbeitet?** Zugangsdaten (Zugriffs- und Aktualisierungs-Token), Bibliothek, Hörfortschritt, Hörsitzungen, Lesezeichen, heruntergeladene Hörbücher und Einstellungen. Diese Daten liegen auf deinem Gerät. Die Token werden verschlüsselt gespeichert. Hörfortschritt, Sitzungen und Lesezeichen werden nur an deinen eigenen Server übertragen. Statistik und Erfolge berechnet die App auf dem Gerät. Den WLAN-Namen (SSID) liest die App nur, wenn du das Heimnetz-Verhalten einrichtest, und verarbeitet ihn nur lokal auf dem Gerät. Die App-Daten sind von der Android-Sicherung ausgenommen.

**Speicherort und eigene Ordner.** Downloads liegen im internen Speicher oder, wenn du das wählst, im App-Bereich einer SD-Karte. Ordner mit eigenen Hörbüchern gibst du über die Dateiauswahl von Android frei; die App liest nur diese Ordner, und ihre Titel und Dateien werden nicht an einen Server übertragen.

**Diagnose-Log.** Die App führt ein lokales Protokoll ihrer letzten Ereignisse (bis zu 500), auch nach Abstürzen. Passwörter, Token, Cookies, Serveradressen, IP- und E-Mail-Adressen und Benutzernamen werden schon beim Schreiben unkenntlich gemacht. Das Log verlässt das Gerät nur, wenn du es unter „Diagnose-Log teilen“ selbst versendest. Dazu zeigt die App es vorher an und nennt, was es enthält, darunter App- und Android-Version und das Gerätemodell; den Empfänger wählst du selbst. Beim Abmelden und beim Wechsel des Profils wird es gelöscht.

**Android Auto und Sprachsteuerung.** Im Auto zeigt die App Titel und Cover über Android Auto auf dem Bildschirm des Fahrzeugs an. Bei einer Sprachanfrage übergibt der Assistent von Google der App den Suchtext; für die Sprachverarbeitung selbst gelten die Bedingungen von Google.

**Chromecast (optional).** Du kannst einen Titel vom Server aus dem Player auf ein Chromecast- oder Google-TV-Gerät schicken. Dafür enthält die App Googles Cast-Framework, ein proprietärer Teil der Google-Play-Dienste; ohne die Dienste läuft nichts davon, und es gibt keinen Cast-Knopf.

*Was das Cast-Gerät bekommt:* die Adresse einer Sitzung auf deinem Server, Titel, Autor und die Adresse des Covers. Es lädt Ton und Cover dann selbst von deinem Server, über die öffentliche Adresse deines Kontos oder, wenn das nicht geht, über die lokale. Dein Zugriffs- oder Aktualisierungs-Token geht nie an das Gerät: Die Sitzungsadresse gilt nur, bis die Sitzung endet. Die App schließt sie, wenn das Casten endet, der Titel wechselt, du dich abmeldest oder das Profil wechselst, nach einem Absturz beim nächsten Start; sonst schließt dein Server sie in der Nacht, wenn sie 36 Stunden lang nicht aktualisiert wurde. Bis dahin kann jeder im Netz, der diese Adresse kennt, den Titel abrufen. Das Cover ist auf deinem Server ohnehin ohne Anmeldung abrufbar. Auf dem Gerät läuft Googles „Default Media Receiver“; dafür gelten die Bedingungen von Google. Titel vom Gerät (eigene Ordner) werden nicht gecastet, Downloads werden vom Server gecastet.

*Wann Googles Framework läuft:* Die App startet es erst, wenn du den großen Player öffnest, und dann bis zum Ende der App. Davor nicht, auch nicht im Auto oder wenn du nur den Mini-Player benutzt. Nach Googles Beschreibung sucht es von da an im lokalen Netz nach Cast-Geräten: gelegentlich, wenn die App in den Vordergrund kommt, und solange die Geräteauswahl offen ist; im Hintergrund nicht. Außerdem lässt die App suchen, solange der große Player zu sehen ist. Die Suche läuft über Googles Framework und die Google-Play-Dienste.

*Was Google erfährt:* Nach Googles Angaben zum Cast-SDK protokolliert es seine Nutzung (etwa die Suche nach Geräten und Cast-Sitzungen, Angaben zum Telefon und zur App) und sendet sie verschlüsselt an Google, um das SDK zu verbessern. Google beschreibt diese Protokolle als anonym und nur kurz gespeichert. Abstellen lässt sich das nach Googles Angaben weder von Entwicklern noch von Nutzern, außer indem du den großen Player nicht öffnest. Wir selbst erhalten davon nichts und können es nicht prüfen.

**Was passiert nicht?** Keine Analyse- oder Tracking-Dienste durch die App (zu Googles Cast-Framework siehe „Chromecast“), keine Werbung, keine automatische Übertragung von Absturzberichten durch die App (Google Play kann je nach den Android-Einstellungen des Geräts selbst Absturzdaten erheben), kein Verkauf von Daten, kein Konto beim Entwickler.

**Berechtigungen.**
- Geräte in der Nähe (lokales Netzwerk, ab Android 17): Verbindungen in deinem Heimnetz, zu deinem Server dort und zwischen Handy und Fernseher unter „Fernseher einrichten“. Die App sucht nicht nach Geräten. Ohne die Berechtigung nutzt sie nur die Adresse deines Servers für unterwegs.
- Standort (ungefähr/genau): Android verlangt diese Berechtigung, damit die App den WLAN-Namen (SSID) lesen kann, nur für die optionale Heimnetz-Bindung. Die SSID wird ausschließlich auf dem Gerät verarbeitet und weder auf einem Server gespeichert noch übertragen. Der Standort selbst wird nicht verwendet.
- Netzwerkstatus: erkennen, ob eine Verbindung besteht.
- Benachrichtigungen: Wiedergabe- und Download-Benachrichtigungen.
- Vordergrunddienste: Wiedergabe und Downloads im Hintergrund.
- Vibration: kurze Rückmeldung, wenn du den Sleep-Timer durch Schütteln verlängerst.
- Biometrie und Gerätesperre: die Abfrage des Systems, nur wenn du ein Profil mit der Gerätesperre schützt.
- Kamera: nur zum Scannen eines QR-Codes: mit Serveradressen bei der Einrichtung oder beim Ändern der Serveradresse, oder vom Fernseher unter „Fernseher einrichten“. Die App fragt erst, wenn du „QR-Code scannen“ oder „Code scannen“ antippst; ohne die Berechtigung tippst du die Adressen von Hand, am Fernseher mit der Fernbedienung.
- Chromecast braucht keine weitere Berechtigung: Googles Framework bringt keine neue mit, und die App fragt dafür nichts ab.

**Bewegungssensor.** In der letzten Minute eines Sleep-Timers wertet die App den Beschleunigungssensor aus, um ein Schütteln zu erkennen. Die Werte werden nicht gespeichert und nicht übertragen.

**Verschlüsselung.** Verbindungen zu deinem Server sind verschlüsselt, wenn du eine https-Adresse verwendest. Unverschlüsselte http-Adressen verwendet die App nur, nachdem du sie ausdrücklich bestätigt hast. Schaltest du beim Anmelden „Zertifikatsfehler akzeptieren“ ein (standardmäßig aus), bleibt die Verbindung zu den https-Adressen dieses Kontos verschlüsselt, die App prüft dann aber nicht mehr, ob sie wirklich mit deinem Server spricht.

**Löschen.** Beim Abmelden wählst du, ob die Downloads und Daten des Kontos gelöscht werden oder auf dem Gerät bleiben. Das Deinstallieren der App oder das Löschen der App-Daten in den Android-Einstellungen entfernt alle lokal gespeicherten Daten. Das Entfernen eines Profils löscht seine Downloads und Daten auf dem Gerät und seinen Schutz. Downloads auf einer SD-Karte, die dabei nicht eingesteckt ist, bleiben auf der Karte, bis du sie dort löschst. Daten auf deinem Server verwaltest du dort selbst.

**Kontakt.** Fragen und Anfragen: GitHub-Issues unter <https://github.com/Detair/lauschig/issues>.

## English

**Lauschig** is an Android client for Audiobookshelf servers, developed as an open-source project (GPL-3.0-or-later).

**Who does the app talk to?** The Audiobookshelf server whose address you enter during setup. In addition there is one optional service, described below: the public Audible catalog. On devices with Google Play services, Google's Cast framework joins it once you open the full player (see "Chromecast"). There is no developer-operated server that the app communicates with. If someone else runs your Audiobookshelf server, that person is responsible for the data stored there.

**Single sign-on.** If your server offers sign-in through an external provider and you choose it, the app opens the browser for it. The sign-in then takes place between you, your server and that provider; in the end the app receives only your server's tokens. When you add a profile, lift a forgotten PIN or have other profiles on the device, the app asks the provider for a fresh login: it should ask for your credentials even if the browser is still signed in there. Whether it does is up to the provider.

**Several profiles.** Several accounts can be signed in on one device. Each has its own data: progress, downloads, bookmarks and recent searches stay with it, and a switch deletes nothing. For each profile the app talks only to that profile's server.

**Protecting a profile (optional, off by default).** A profile can be protected by a PIN of its own or by the device lock. The PIN stays on the device only, as a salted hash and encrypted, and does not leave it. The device lock is asked for by Android with its own prompt: the app learns only whether it was passed, and sees neither a fingerprint nor the lock's code. The protection is meant to keep children from switching; it does not protect against someone with full access to the device.

**Audible catalog (optional, off by default).** The app looks up missing volumes of a series only if you agree, each profile for itself: the series page asks each profile once, and you can change it at any time in settings under "Add missing volumes from Audible". Signing out or removing the profile ends the consent. With your consent, on series pages the app queries the public Audible catalog (api.audible.*, region selectable in settings) for the volumes of the series while online; if it does not know a title, the app also asks the catalog of a second region. The ASINs of your books and, as with any connection, your IP address go to Audible, but no account data, server address or listening progress. The app keeps the answers locally and asks again after seven days at the latest; they do not leave the device. Covers of missing volumes are loaded over https from the image servers Audible names in its answers (Amazon). Without your consent, no request is made.

**Server addresses as a QR code (optional).** A signed-in device can show your server's addresses as a QR code so that another device can scan them during setup or when changing the server address. The code contains only the local and the public address, no user name, password, token or Wi-Fi name. It is made on the device. For scanning, the app uses the camera: it analyses the pictures on the device and only at that moment; they are neither stored nor sent. A scan fills only the two address fields; nobody is signed in by it.

**Setting up a TV with the phone (optional).** Under "Set up TV" the phone scans the QR code that Lauschig shows on a TV. The phone then signs in to your own server with your password and receives a new sign-in there for the TV. Your password goes only to your server. Only your server's addresses and this new sign-in (a refresh token) go to the TV. They go encrypted and directly over the local network to the TV whose code you scanned, never over the internet. The TV then uses the sign-in at your server. If the setup fails, the phone tries to end the new sign-in at the server again. The phone stores nothing about the TV.

**What data is processed?** Credentials (access and refresh tokens), library data, listening progress, listening sessions, bookmarks, downloaded audiobooks and settings. This data stays on your device. Tokens are stored encrypted. Listening progress, sessions and bookmarks are sent only to your own server. Statistics and achievements are computed on the device. The app reads the Wi-Fi name (SSID) only if you set up home-network behavior, and processes it only locally on the device. App data is excluded from Android backup.

**Storage and your own folders.** Downloads are kept in internal storage or, if you choose so, in the app's area on an SD card. You share folders with your own audiobooks through Android's file picker; the app reads only those folders, and their titles and files are not sent to any server.

**Diagnostic log.** The app keeps a local record of its latest events (up to 500), also after crashes. Passwords, tokens, cookies, server addresses, IP and e-mail addresses and user names are masked when written. The log leaves the device only if you send it yourself under "Share diagnostic log". The app shows it to you first and says what it contains, including the app and Android version and the device model; you choose the recipient. It is deleted when you sign out and when you switch profiles.

**Android Auto and voice control.** In the car the app shows titles and covers on the vehicle's screen through Android Auto. For a voice request, Google's assistant passes the search text to the app; Google's terms apply to the voice processing itself.

**Chromecast (optional).** You can send a title from the server to a Chromecast or Google TV device from the player. For this the app contains Google's Cast framework, a proprietary part of Google Play services; without those services none of it runs and there is no Cast button.

*What the Cast device gets:* the address of a session on your server, the title, the author and the address of the cover. It then loads the audio and the cover from your server by itself, over your account's public address or, if that does not work, the local one. Your access or refresh token never goes to the device: the session address is valid only until the session ends. The app closes it when casting ends, the title changes, you sign out or switch profiles, and after a crash at the next start; otherwise your server closes it at night once it has not been updated for 36 hours. Until then anyone on the network who knows this address can fetch the title. The cover can be fetched from your server without signing in anyway. The device runs Google's "Default Media Receiver"; Google's terms apply to it. Titles on the device (your own folders) are not cast, and downloads are cast from the server.

*When Google's framework runs:* the app starts it only when you open the full player, and from then on until the app ends. Not before, also not in the car or if you only use the mini player. According to Google, it then looks for Cast devices on the local network: now and then when the app comes to the foreground, and while the device picker is open; not in the background. The app also has it look for devices while the full player is on screen. The search runs through Google's framework and Google Play services.

*What Google learns:* according to Google's statement on the Cast SDK, it logs its use (such as device discovery and Cast sessions, information about the phone and the app) and sends this encrypted to Google to improve the SDK. Google describes these logs as anonymous and kept only briefly. According to Google, neither developers nor users can turn this off, other than by not opening the full player. We receive none of it and cannot check it.

**What does not happen?** No analytics or tracking by the app (for Google's Cast framework see "Chromecast"), no ads, no automatic sending of crash reports by the app (Google Play may collect crash data depending on your Android settings), no selling of data, no account with the developer.

**Permissions.**
- Nearby devices (local network, Android 17 and later): connections in your home network, to your server there and between phone and TV under "Set up TV". The app does not search for devices. Without the permission it only uses your server's address away from home.
- Location (approximate/precise): Android requires this permission so the app can read the Wi-Fi name (SSID), only for the optional home-network binding. The SSID is processed on the device only and is never stored on a server or transmitted. The location itself is not used.
- Network state: detect whether a connection is available.
- Notifications: playback and download notifications.
- Foreground services: playback and downloads in the background.
- Vibration: a short signal when you extend the sleep timer by shaking.
- Biometrics and device lock: the system's prompt, only if you protect a profile with the device lock.
- Camera: only for scanning a QR code: one with server addresses during setup or when changing the server address, or the TV's code under "Set up TV". The app asks when you tap "Scan QR code" or "Scan code", not before; without the permission you type the addresses, on the TV with the remote.
- Chromecast needs no further permission: Google's framework brings no new one, and the app asks for nothing for it.

**Motion sensor.** During the last minute of a sleep timer the app reads the accelerometer to detect a shake. The values are neither stored nor transmitted.

**Encryption.** Connections to your server are encrypted when you use an https address. The app uses unencrypted http addresses only after you explicitly confirm them. If you turn on "Accept certificate errors" when signing in (off by default), connections to that account's https addresses stay encrypted, but the app no longer checks that it is really talking to your server.

**Deletion.** When you sign out, you choose whether the account's downloads and data are deleted or stay on the device. Uninstalling the app or clearing its app data in Android settings removes all locally stored data. Removing a profile deletes its downloads and data on the device, and its protection. Downloads on an SD card that is not inserted at that moment stay on the card until you delete them there. Data on your server is managed by you there.

**Contact.** Questions and requests: GitHub issues at <https://github.com/Detair/lauschig/issues>.
