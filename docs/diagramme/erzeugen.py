#!/usr/bin/env python3
"""Erzeugt die Grafiken der Doku, je einmal als draw.io-Datei und als SVG.

Das SVG trägt die draw.io-Quelle in seinem Attribut `content`; draw.io öffnet es deshalb auch zum Bearbeiten.
Aufruf im Repo: python3 docs/diagramme/erzeugen.py
"""
import html
import pathlib

FARBEN = {
    "blau": ("#dae8fc", "#6c8ebf"),
    "grau": ("#f5f5f5", "#666666"),
    "orange": ("#ffe6cc", "#d79b00"),
    "rot": ("#f8cecc", "#b85450"),
    "gruen": ("#d5e8d4", "#82b366"),
    "gelb": ("#fff2cc", "#d6b656"),
}

# bereiche: x, y, breite, hoehe, titel, abstand des Titels von links (sonst 14)
# kaesten: id, x, y, breite, hoehe, farbe, zeilen (erste Zeile fett)
# pfeile: von, nach, punkte, beschriftung, position der beschriftung, gestrichelt
ARCHITEKTUR = dict(
    datei="architektur", titel="Lauschig: Aufbau der App (Stand 2026-12-27)", breite=1400, hoehe=900,
    bereiche=[
        (20, 60, 1360, 140, "Bedienung"),
        (20, 230, 1360, 240, "Modul :app"),
        (20, 500, 1360, 150, "Auf dem Gerät gespeichert"),
        (20, 690, 1360, 130, "Netz"),
    ],
    kaesten=[
        ("handy", 60, 100, 230, 76, "gelb", ["Handy und Tablet", "MainActivity, Paket ui"]),
        ("tv", 330, 100, 230, 76, "gelb", ["Google TV", "TvActivity, Paket tv"]),
        ("auto", 600, 100, 230, 76, "gelb", ["Android Auto, Assistant", "Paket auto"]),
        ("widget", 870, 100, 230, 76, "gelb", ["Widget, Sperrbildschirm", "Paket widget, Mediensitzung"]),
        ("vm", 60, 290, 370, 130, "blau", ["View-Models", "Handy und Fernseher teilen sie sich", "lesen aus Room,", "warten nie auf den Server"]),
        ("play", 600, 290, 250, 130, "blau", ["Wiedergabe", "PlaybackService (Media3)", "ProgressTracker schreibt", "Stelle und Hörsitzung"]),
        ("sync", 880, 290, 220, 130, "blau", ["Sync", "SyncWorker (WorkManager)", "Bibliothek, Fortschritt,", "Lesezeichen, Sammlungen"]),
        ("dl", 1130, 290, 220, 130, "blau", ["Downloads", "DownloadWorker", "(WorkManager)", "Stream hat Vorrang"]),
        ("room", 60, 540, 690, 84, "gruen", ["Room-Datenbank (Modul :core:database)", "Quelle für alles, was die App zeigt: Bibliothek, Fortschritt, Sitzungen, Logbuch, Warteschlange"]),
        ("store", 780, 540, 280, 84, "gruen", ["DataStore", "Konten (Tokens verschlüsselt),", "Einstellungen"]),
        ("files", 1090, 540, 260, 84, "gruen", ["Dateien", "Audio und Cover,", "intern oder SD-Karte"]),
        ("conn", 60, 726, 480, 76, "orange", ["AddressResolver", "wählt lokale oder öffentliche Adresse, sonst offline"]),
        ("api", 580, 726, 370, 76, "orange", ["ApiProvider und Modul :abs-api", "Client nur für das angemeldete Konto"]),
        ("abs", 1010, 726, 340, 76, "grau", ["Audiobookshelf-Server", "eigener Server des Nutzers"]),
    ],
    pfeile=[
        ("handy", "vm", [(175, 176), (175, 290)], "", None, False),
        ("tv", "vm", [(400, 176), (400, 290)], "", None, False),
        ("vm", "play", [(430, 355), (600, 355)], "steuert", (515, 345), False),
        ("auto", "play", [(715, 176), (715, 290)], "", None, False),
        ("widget", "play", [(900, 176), (900, 250), (800, 250), (800, 290)], "", None, False),
        ("room", "vm", [(245, 540), (245, 420)], "liest", (275, 485), False),
        ("play", "room", [(680, 420), (680, 540)], "schreibt", (648, 485), False),
        ("sync", "room", [(900, 420), (900, 485), (735, 485), (735, 540)], "gleicht ab", (840, 477), False),
        ("dl", "files", [(1240, 420), (1240, 540)], "", None, False),
        ("sync", "api", [(1075, 420), (1075, 670), (765, 670), (765, 726)], "", None, False),
        ("dl", "api", [(1145, 420), (1145, 490), (1075, 490)], "", None, False),
        ("conn", "api", [(540, 764), (580, 764)], "", None, False),
        ("api", "abs", [(950, 764), (1010, 764)], "", None, False),
    ],
    legende=[("gelb", "Bedienung"), ("blau", "Logik in :app"), ("gruen", "Speicher auf dem Gerät"), ("orange", "Verbindung"), ("grau", "außerhalb der App")],
)

FORTSCHRITT = dict(
    datei="hoerfortschritt", titel="Lauschig: Weg des Hörfortschritts (Stand 2026-12-27)", breite=1400, hoehe=640,
    bereiche=[
        (20, 60, 1360, 180, "1 · Beim Hören, auch ohne Verbindung"),
        (20, 270, 1360, 110, "2 · Was den Abgleich startet"),
        (20, 410, 1360, 150, "3 · Abgleich mit dem Server, in dieser Reihenfolge", 180),
    ],
    kaesten=[
        ("player", 60, 110, 250, 90, "gelb", ["Player", "Handy, TV, Auto,", "Widget, Kopfhörer"]),
        ("tracker", 400, 110, 290, 90, "blau", ["ProgressTracker", "sichert alle 10 Sekunden", "und bei jeder Pause"]),
        ("room", 780, 110, 560, 90, "gruen", ["Room", "Stelle (markiert als „noch nicht gesendet“),", "Hörsitzung und Logbuch"]),
        ("t1", 60, 310, 290, 54, "grau", ["Pause", "nach 10 Sekunden"]),
        ("t2", 390, 310, 290, 54, "grau", ["Regelmäßig", "alle 15 Minuten"]),
        ("t3", 720, 310, 290, 54, "grau", ["Wieder online", "wenn die App offen ist"]),
        ("t4", 1050, 310, 290, 54, "grau", ["Anmeldung oder von Hand", "sofort"]),
        ("s1", 60, 455, 230, 80, "orange", ["Stand holen", "Fortschritt vom Server"]),
        ("s2", 322, 455, 230, 80, "orange", ["Stelle senden", "wenn neuer als am Server"]),
        ("s3", 584, 455, 230, 80, "orange", ["Sitzungen senden", "Hörzeit für die Statistik"]),
        ("s4", 846, 455, 230, 80, "orange", ["Noch einmal holen", "wenn etwas gesendet wurde"]),
        ("s5", 1108, 455, 232, 80, "gruen", ["Zusammenführen", "der neuere Stand gewinnt"]),
    ],
    pfeile=[
        ("player", "tracker", [(310, 155), (400, 155)], "", None, False),
        ("tracker", "room", [(690, 155), (780, 155)], "", None, False),
        ("t1", "s1", [(175, 364), (175, 455)], "", None, False),
        ("t2", "s1", [(535, 364), (535, 396), (175, 396)], "", None, False),
        ("t3", "s1", [(865, 364), (865, 396), (535, 396)], "", None, False),
        ("t4", "s1", [(1195, 364), (1195, 396), (865, 396)], "", None, False),
        ("s1", "s2", [(290, 495), (322, 495)], "", None, False),
        ("s2", "s3", [(552, 495), (584, 495)], "", None, False),
        ("s3", "s4", [(814, 495), (846, 495)], "", None, False),
        ("s4", "s5", [(1076, 495), (1108, 495)], "", None, False),
        ("s5", "room", [(1340, 495), (1366, 495), (1366, 155), (1340, 155)], "", None, True),
    ],
    legende=[("gelb", "Bedienung"), ("blau", "Logik"), ("gruen", "Speicher auf dem Gerät"), ("grau", "Auslöser"), ("orange", "Netz")],
)


NAVIGATION = dict(
    datei="navigation", titel="Lauschig: Wege durch die App am Handy und Tablet (Stand 2026-12-27)", breite=1400, hoehe=880,
    bereiche=[
        (20, 60, 1360, 120, "1 · Vor der App, ohne Reiter und Mini-Player"),
        (20, 210, 1360, 130, "2 · Reiter, jeder merkt sich seine offenen Seiten", 200),
        (20, 370, 1360, 280, "3 · Seiten über einem Reiter", 200),
        (20, 680, 1360, 120, "4 · Ebene über allem"),
    ],
    kaesten=[
        ("willkommen", 60, 96, 290, 66, "grau", ["Willkommen", "nur beim ersten Start"]),
        ("anmeldung", 390, 96, 290, 66, "grau", ["Anmeldung", "erstes Konto, neues Profil, neu anmelden"]),
        ("wer", 720, 96, 290, 66, "grau", ["Profil wählen", "wenn Profile da sind, aber keines aktiv ist"]),
        ("start", 60, 250, 290, 66, "gelb", ["Start", "erster Reiter, in den Einstellungen änderbar"]),
        ("bib", 390, 250, 290, 66, "gelb", ["Bibliothek", "breites Fenster: Titel daneben"]),
        ("entdecken", 720, 250, 290, 66, "gelb", ["Entdecken", "Serien, Autoren, Genres"]),
        ("suche", 1050, 250, 290, 66, "gelb", ["Suche", "breites Fenster: Titel daneben"]),
        ("einst", 60, 420, 290, 84, "blau", ["Einstellungen, Statistik", "darunter Downloads, Logbuch,", "Verbindung, Fernseher einrichten"]),
        ("samml", 390, 420, 290, 84, "blau", ["Sammlung, Downloads"]),
        ("browse", 720, 420, 620, 84, "blau", ["Stöbern", "Autor, Sprecher, Serie, Genre, Tag"]),
        ("titel", 60, 550, 1280, 70, "blau", ["Titelseite", "aus jedem Reiter auch direkt; führt weiter zu Stöbern, anderen Titeln und Logbuch"]),
        ("player", 390, 716, 620, 66, "gruen", ["Player", "Zurück führt dorthin, wo er geöffnet wurde"]),
    ],
    pfeile=[
        ("willkommen", "anmeldung", [(350, 129), (390, 129)], "", None, False),
        ("anmeldung", "start", [(450, 162), (450, 195), (205, 195), (205, 250)], "", None, False),
        ("start", "bib", [(350, 283), (390, 283)], "„Alle“", (370, 268), False),
        ("start", "einst", [(205, 316), (205, 420)], "", None, False),
        ("bib", "samml", [(535, 316), (535, 420)], "", None, False),
        ("entdecken", "browse", [(865, 316), (865, 420)], "", None, False),
        ("suche", "browse", [(1195, 316), (1195, 420)], "", None, False),
        ("einst", "titel", [(205, 504), (205, 550)], "", None, False),
        ("samml", "titel", [(535, 504), (535, 550)], "", None, False),
        ("browse", "titel", [(1030, 504), (1030, 550)], "", None, False),
        ("player", "titel", [(700, 716), (700, 620)], "Details", (730, 666), False),
    ],
    legende=[("grau", "vor der App"), ("gelb", "Reiter"), ("blau", "Seite"), ("gruen", "Ebene über allem")],
)


def esc(s):
    return html.escape(s, quote=True)


def drawio(d):
    zellen = ['<mxCell id="0"/>', '<mxCell id="1" parent="0"/>']
    text = "text;html=1;align=left;verticalAlign=middle;fontColor=#1a1a1a;"

    def kasten(i, wert, stil, x, y, w, h):
        zellen.append(f'<mxCell id="{i}" value="{esc(wert)}" style="{stil}" vertex="1" parent="1">'
                      f'<mxGeometry x="{x}" y="{y}" width="{w}" height="{h}" as="geometry"/></mxCell>')

    kasten("titel", d["titel"], text + "fontSize=20;fontStyle=1;", 20, 14, 900, 32)
    for k, (x, y, w, h, t, *ab) in enumerate(d["bereiche"]):
        kasten(f"b{k}", "", "rounded=1;arcSize=3;html=1;fillColor=#ffffff;strokeColor=#999999;", x, y, w, h)
        kasten(f"b{k}t", t, text + "fontSize=14;fontStyle=1;", x + (ab[0] if ab else 14), y + 6, 700, 24)
    geo = {}
    for i, x, y, w, h, farbe, zeilen in d["kaesten"]:
        geo[i] = (x, y, w, h)
        fuell, rand = FARBEN[farbe]
        wert = f"<b>{html.escape(zeilen[0])}</b>" + "".join(f'<br><font style="font-size: 12px;">{html.escape(z)}</font>' for z in zeilen[1:])
        kasten(i, wert, f"rounded=1;whiteSpace=wrap;html=1;fillColor={fuell};strokeColor={rand};fontSize=13;fontColor=#1a1a1a;", x, y, w, h)
    lx, ly = 34, d["hoehe"] - 40
    for k, (farbe, t) in enumerate(d["legende"]):
        fuell, rand = FARBEN[farbe]
        kasten(f"l{k}", "", f"rounded=1;html=1;fillColor={fuell};strokeColor={rand};", lx, ly, 26, 18)
        kasten(f"l{k}t", t, text + "fontSize=12;", lx + 34, ly - 3, 200, 24)
        lx += 70 + 7 * len(t)
    for k, (von, nach, punkte, wort, ort, strich) in enumerate(d["pfeile"]):
        (sx, sy, sw, sh), (tx, ty, tw, th) = geo[von], geo[nach]
        (x1, y1), (xn, yn) = punkte[0], punkte[-1]
        # Endet der Pfeil auf einer anderen Linie statt an seinem Ziel, bleibt das Ende frei.
        am_ziel = tx <= xn <= tx + tw and ty <= yn <= ty + th
        stil = ("edgeStyle=none;rounded=0;html=1;endArrow=block;endFill=1;strokeColor=#333333;strokeWidth=1.5;"
                f"exitX={(x1 - sx) / sw:.4f};exitY={(y1 - sy) / sh:.4f};exitDx=0;exitDy=0;" + ("dashed=1;" if strich else ""))
        if am_ziel:
            stil += f"entryX={(xn - tx) / tw:.4f};entryY={(yn - ty) / th:.4f};entryDx=0;entryDy=0;"
        mitte = "".join(f'<mxPoint x="{x}" y="{y}"/>' for x, y in punkte[1:-1])
        mitte = f'<Array as="points">{mitte}</Array>' if mitte else ""
        ziel = f' target="{nach}"' if am_ziel else ""
        ende = "" if am_ziel else f'<mxPoint x="{xn}" y="{yn}" as="targetPoint"/>'
        zellen.append(f'<mxCell id="p{k}" value="" style="{stil}" edge="1" parent="1" source="{von}"{ziel}>'
                      f'<mxGeometry relative="1" as="geometry">{ende}{mitte}</mxGeometry></mxCell>')
        if wort:
            kasten(f"p{k}t", wort, "text;html=1;align=center;verticalAlign=middle;fontSize=12;fontColor=#555555;", ort[0] - 40, ort[1] - 10, 80, 20)
    return (f'<mxfile host="app.diagrams.net"><diagram id="{d["datei"]}" name="{esc(d["datei"])}">'
            f'<mxGraphModel grid="1" gridSize="10" guides="1" arrows="1" page="1" pageScale="1" pageWidth="{d["breite"]}" '
            f'pageHeight="{d["hoehe"]}" math="0" shadow="0"><root>{"".join(zellen)}</root></mxGraphModel></diagram></mxfile>')


def svg(d, quelle):
    w0, h0 = d["breite"], d["hoehe"]
    o = [f'<rect width="{w0}" height="{h0}" fill="#ffffff"/>',
         '<defs><marker id="pfeil" viewBox="0 0 10 10" refX="9" refY="5" markerWidth="8" markerHeight="8" orient="auto">'
         '<path d="M0,0 L10,5 L0,10 z" fill="#333333"/></marker></defs>']

    def text(x, y, s, gr=12, fett=False, farbe="#1a1a1a", anker="start"):
        o.append(f'<text x="{x}" y="{y}" font-family="Helvetica, Arial, sans-serif" font-size="{gr}" '
                 f'font-weight="{"bold" if fett else "normal"}" fill="{farbe}" text-anchor="{anker}">{html.escape(s)}</text>')

    text(20, 37, d["titel"], 20, True)
    for x, y, w, h, t, *ab in d["bereiche"]:
        o.append(f'<rect x="{x}" y="{y}" width="{w}" height="{h}" rx="8" fill="#ffffff" stroke="#999999"/>')
        text(x + (ab[0] if ab else 14), y + 23, t, 14, True)
    for _, _, punkte, wort, ort, strich in d["pfeile"]:
        o.append(f'<polyline points="{" ".join(f"{x},{y}" for x, y in punkte)}" fill="none" stroke="#333333" stroke-width="1.5"'
                 + (' stroke-dasharray="6 4"' if strich else "") + ' marker-end="url(#pfeil)"/>')
        if wort:
            text(ort[0], ort[1] + 4, wort, 12, farbe="#555555", anker="middle")
    for _, x, y, w, h, farbe, zeilen in d["kaesten"]:
        fuell, rand = FARBEN[farbe]
        o.append(f'<rect x="{x}" y="{y}" width="{w}" height="{h}" rx="8" fill="{fuell}" stroke="{rand}" stroke-width="1.3"/>')
        oben = y + h / 2 - len(zeilen) * 17 / 2 + 13
        for k, z in enumerate(zeilen):
            text(x + w / 2, round(oben + 17 * k, 1), z, 13 if k == 0 else 12, k == 0, anker="middle")
    lx, ly = 34, h0 - 40
    for farbe, t in d["legende"]:
        fuell, rand = FARBEN[farbe]
        o.append(f'<rect x="{lx}" y="{ly}" width="26" height="18" rx="4" fill="{fuell}" stroke="{rand}"/>')
        text(lx + 34, ly + 14, t)
        lx += 70 + 7 * len(t)
    return (f'<svg xmlns="http://www.w3.org/2000/svg" version="1.1" width="{w0}" height="{h0}" viewBox="0 0 {w0} {h0}" '
            f'style="max-width:100%;height:auto;" content="{esc(quelle)}">{"".join(o)}</svg>')


if __name__ == "__main__":
    ziel = pathlib.Path(__file__).resolve().parent
    for d in (ARCHITEKTUR, FORTSCHRITT, NAVIGATION):
        quelle = drawio(d)
        (ziel / f'{d["datei"]}.drawio').write_text(quelle + "\n", encoding="utf-8")
        (ziel / f'{d["datei"]}.svg').write_text(svg(d, quelle) + "\n", encoding="utf-8")
        print(d["datei"])
