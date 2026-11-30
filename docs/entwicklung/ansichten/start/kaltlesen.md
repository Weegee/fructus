# Kaltlesen: Startansicht

Stand: 2026-11-30, Bilder: docs/entwicklung/ansichten/start/umsetzung.png, app/build/screenshots/start-en-leer-360.png

| Aufgabe | Weg | Berührungen | Wörter | Urteil |
|---|---|---|---|---|
| S1 Foto aus der Galerie öffnen | Große Taste "Foto auswählen" unten | 1, danach Auswahl im System (nicht sichtbar) | Foto, auswählen | OK |
| S2 Bilddatei aus dem Speicher öffnen | Textknopf "Datei öffnen" ganz unten | 1, danach Dateiauswahl (nicht sichtbar) | Datei, öffnen | OK, Knopf klein |
| S3 Letzte Bearbeitung fortsetzen | Karte "Entwurf fortsetzen" mit Vorschaubild | 1 (geraten, die Karte sieht nicht nach Knopf aus) | Entwurf, fortsetzen | bremst |

## Befunde

### Blockiert

- Nichts. Für jede Aufgabe ist ein Weg sichtbar.

### Bremst

- S3: Die Karte hat keinen Pfeil, keine Knopfform und keine Kante. Ich sehe sie als Hinweis, nicht als Taste. Berührung bleibt geraten.
- S3: "Entwurf" heißt für mich "Textentwurf". Dass es meine letzte Bearbeitung ist, sagen erst Vorschaubild, Dateiname und Datum.
- Der Text "Noch kein Bild geöffnet." steht mittig darüber und wirkt wie ein Widerspruch zur Karte darunter ("da ist doch etwas").
- S1 gegen S2: Wo der Unterschied zwischen "Foto auswählen" und "Datei öffnen" liegt (Galerie gegen Dateien), steht nirgends. Wer ein Foto im Speicher sucht, zögert.
- S2: "Datei öffnen" ist reiner Text. Sichtbare Höhe etwa 20 dp, die Berührungsfläche ist nicht erkennbar und liegt vielleicht unter 48 dp.

### Sieht falsch aus

- Karte: Fläche fast so hell wie der Grund (hell und dunkel, geschätzt unter 1,5:1). Als Bedienelement fehlt der Kontrast von 3:1.
- 200 %: Der Dateiname bricht mitten im Namen ("PXL_20261128_09" / "0712.jpg"), das Datum trennt "09:14" ab. Das Vorschaubild sitzt mittig, der Titel oben. Nichts ist abgeschnitten, die Karte füllt aber rund ein Viertel der Höhe.
- Zweitzeile der Karte (grau, etwa 12 sp) und Tastenschrift bei 100 % (etwa 13 sp) sind klein. Der Kontrast sieht ausreichend aus, gemessen habe ich nicht.
- Nichts trägt Bedeutung nur durch Farbe. Das Bildsymbol im Kreis ist Schmuck.
- Englisches Bild ohne Entwurf: ruhig und eindeutig, nur zwei Wege.

## Nachbesserung (2026-11-30)

- Entwurfskarte mit Rahmen in der Rolle `outline`, damit sie als Fläche zum Tippen erkennbar ist; Bilder neu gerendert.
- Bleibt: „Datei öffnen“ hat als Textknopf 48 dp Trefferfläche (Material 3). Der Satz „Noch kein Bild geöffnet.“ und der lange Dateiname bleiben wie in der gewählten Variante.
