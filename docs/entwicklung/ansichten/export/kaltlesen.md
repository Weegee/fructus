# Kaltlesen: Export-Blatt und „Format und Größe“

Stand: 2026-11-30, Bilder: `docs/entwicklung/ansichten/export/umsetzung.png`, `docs/entwicklung/ansichten/format/umsetzung.png`

Urteil nur nach den Bildern. Berührungen zählen ab „Fertig“, ohne dessen Tipp mitzuzählen.

| Aufgabe | Weg | Berührungen | Wörter, die man verstehen muss | Urteil |
|---|---|---|---|---|
| X1 Als neue Datei behalten | „Als Kopie speichern“ | 1 | Kopie, Pictures/Fructus | OK |
| X2 Original ersetzen | „Original ersetzen“, dann Rückfrage von Android | 1 + Systemdialog | Original, ersetzen, „Android fragt einmal nach“ | OK |
| X3 Schicken | „Teilen“ | 1 (ohne Größe und Ort zu kennen) | Teilen; ob 4,2 MB und Standort mitgehen, sagt nichts | bremst |
| X4 Screenshot in Zwischenablage, Screenshot weg | „Kopieren und Screenshot löschen“ | 1 | Kopieren, Papierkorb | OK |
| X5 Kleiner machen | Zeile „Format und Größe“, „Kleiner“, Pfeil zurück, speichern | 4 | Format, Größe, Optimal, Kleiner | bremst |
| X6 Aufnahmeort entfernen | Zeile „Format und Größe“, Schalter „Standort entfernen“, zurück, speichern | 4 | Format und Größe (nennt Standort nicht), Aufnahmeort | bremst |
| X7 Ort und Größe wissen | Untertitel „in Pictures/Fructus“ und „JPEG · Optimal · 4,2 MB“ | 0 | MB, Pictures/Fructus | OK |

## Befunde

### Blockiert

- Keiner. Jede Aufgabe lässt sich mit den sichtbaren Wörtern lösen.

### Bremst

- X5, Seite „Format und Größe“: „Kleiner“ nennt keine Zahl, nur „kann feine Details kosten“; wie viel kleiner, sieht man erst nach dem Zurück. Vorschlag: bei jeder Stufe die geschätzte Größe zeigen („ca. 1,9 MB“), nicht nur unter der gewählten.
- X5: Die Voreinstellung „Optimal“ macht die Datei größer als das Original (4,2 statt 3,8 MB); wer klein will, sucht in der Zeile „Format und Größe“, die auf den ersten Blick wie eine Überschrift aussieht. Vorschlag: der Zeile eine Fläche geben und „Größe“ ersetzen durch „Qualität und Größe“; „Optimal“ umbenennen (etwa „Gleiche Qualität“).
- X6 und X3: „Standort entfernen“ steckt hinter „Format und Größe“, und das Blatt zeigt den Schalterzustand nicht; beim Teilen weiß man nicht, ob der Ort mitgeht, und er bleibt standardmäßig drin. Vorschlag: Untertitel „JPEG · Optimal · 4,2 MB · mit Standort“ und die Zeile „Standort entfernen“ als eigenen Schalter ins erste Blatt oder an den Anfang der Seite; bei Teilen standardmäßig an.
- X2: Das Original ersetzen ist unumkehrbar, das Blatt sagt nicht, ob es einen Papierkorb gibt; im Screenshot-Fall steht „ohne Rückfrage“, im Foto-Fall „Android fragt einmal nach“. Vorschlag: einheitlich benennen, was passiert und ob es rückholbar ist („Original kommt in den Papierkorb“).
- X4: „Kopieren“ heißt im selben Blatt auch „Als Kopie speichern“ (Datei) und „In Zwischenablage kopieren“. Vorschlag: „In Zwischenablage kopieren, Screenshot löschen“.
- Das Blatt hat keine sichtbare Überschrift; die erste Zeile „Format und Größe“ wirkt wie der Titel. Vorschlag: Titel „Speichern und teilen“ über der Liste.

### Sieht falsch aus

- Foto, hell: „Original ersetzen“ hat fast dieselbe Füllfläche wie die Hauptaktion und lockt als zweite Empfehlung. Vorschlag: nur „Als Kopie speichern“ gefüllt, „Original ersetzen“ als Umriss.
- Schrift 200 %, `umsetzung.png` Export (rechts): „Als Kopie speichern“ bricht auf drei Zeilen, der Text sitzt eng am Rand der Pille. Vorschlag: Zeilenhöhe der Fläche und Innenabstand rechts erhöhen.
- Schrift 200 %, Seite „Format und Größe“ (rechts): Das Blatt füllt den Schirm, die Beschreibung von „Standort entfernen“ ist unten abgeschnitten, ohne Hinweis auf Scrollen; der Titel reicht fast bis zum Rand. Vorschlag: Inhalt scrollbar mit sichtbarem Anschnitt halten, Schalter „Standort entfernen“ nach oben ziehen.
- Dunkel: Die Blattkante hebt sich kaum vom dunklen Hintergrund ab. Vorschlag: Blatt eine Stufe heller als das Foto-Umfeld färben.
- Hell und dunkel: Der letzte Eintrag liegt knapp über dem unteren Rand, ohne sichtbaren Abstand zur Gestenleiste. Vorschlag: unteren Systemrand einrechnen.

## Umgesetzt

Alle Befunde auf Wunsch des Nutzers (2026-11-30) umgesetzt:
- Überschrift „Speichern und teilen“ im Blatt.
- „Format und Größe“ als gefüllte Fläche mit Pfeil; die Zeile nennt „mit Standort“ oder „ohne Standort“, sobald das Bild einen Standort hat.
- „Kleiner“ und „Optimal“ zeigen ihre Größe, bevor man wählt; „Standort entfernen“ erscheint nur, wenn das Bild einen Standort hat.
- „Original ersetzen“ umrandet statt gefüllt; danach bietet der Hinweis „Rückgängig“ an.
- Einheitlich: „Ohne Rückfrage von Android“ und „Mit einer Rückfrage von Android“.
- Unterzeile von „Kopieren und Screenshot löschen“ nennt Zwischenablage und Papierkorb.
- Bei Schrift 200 % zeigt ein Verlauf am unteren Rand, dass mehr folgt; mehr Abstand unten; hellere Blattfläche für die Kante im Dunkelmodus.
- Bleibt: „Optimal“ darf größer sein als das Original (verlustfrei gegenüber dem bearbeiteten Bild, PLAN 6.7).

## Round 2 (acceptance test kgn-xqa, 2026-11-30)

Cold read of phone screenshots and renders of the sheet and the format page. Done:

1. Replace original says what it does: "Overwrites the photo after one prompt from Android" or "…, no prompt".
2. Share and Copy to clipboard have subtitles.
3. The chevron of "Format and size" has full contrast.
4. The disabled replace reason reads "Original no longer available. Use Save as copy." in readable contrast.
5. Each format option carries its own size in the same place; the original size stands once under the title.
6. The quality slider has end labels and shows the size next to its value.
7. Sizes keep number and unit together (no-break space).
8. The summary card says "Location kept" or "Location removed".
9. The format page drops its divider when no toggle follows.

Not done, against the chosen variants: hiding Done and close while the sheet is open (editor variant A, the scrim covers them), and moving "Copy and delete screenshot" from the primary place (export variant A, qhw-nf6). "Optimal" being larger than the original goes to the release step (performance and size).
