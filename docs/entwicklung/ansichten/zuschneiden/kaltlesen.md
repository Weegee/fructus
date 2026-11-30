# Kaltlesen: Zuschneiden

Stand: 2026-11-30, Bild: docs/entwicklung/ansichten/zuschneiden/umsetzung.png

| Aufgabe | Weg | Berührungen | Wörter | Urteil |
|---|---|---|---|---|
| Z1 Foto gerade richten (z. B. −3,5°) | Lineal unter dem Bild ziehen, die Zahl darüber zeigt den Winkel | 1 Ziehen | Begradigen, −3,5° | OK |
| Z2 Auf 4:3 zuschneiden | Formknopf rechts ("4:3 quer"), im Blatt Zeile "4:3" | 2 | Seitenverhältnis, 4:3 | OK |
| Z3 Ausschnitt anpassen | Kante oder Ecke des Rahmens ziehen | 1 Ziehen | (ohne Wort) | OK |
| Z4 Bild unter dem Rahmen verschieben | Im Rahmen ziehen | 1 Ziehen | (ohne Wort, nicht erkennbar) | bremst |
| Z5 Um 90° drehen oder spiegeln | "Drehen" oder "Spiegeln" links | 1 je Aktion | Drehen, Spiegeln | OK |
| Z6 Zuschnitt verwerfen | "Zuschnitt zurücksetzen" | 1 | Zuschnitt zurücksetzen | OK |
| Z7 Sichern | "Fertig" oben rechts | 1, dann Export-Blatt | Fertig | bremst |

## Befunde

### Blockiert

- Nichts. Jede Aufgabe hat einen sichtbaren Weg.

### Bremst

- Z7: Ob "Fertig" den Zuschnitt sichert oder nur das Fenster schließt, ist nicht erkennbar; es öffnet das Export-Blatt. Bleibt: gewählte Fassung des Editors, dort entschieden.
- Z3: Bei gesperrter Form (4:3) ändert das Ziehen an einer Kante den ganzen Rahmen, und nichts sagt, dass die Form gesperrt ist. Behoben: Beim Ziehen an einem Griff steht oben auf dem Bild "Seitenverhältnis gesperrt: 4:3" (bei freier Form "Seitenverhältnis frei"), nach dem Loslassen blendet der Hinweis aus.
- Z5: Die Symbole für Drehen und Spiegeln hatten keine Beschriftung. Behoben: Kurzer Text unter dem Symbol, die Berührungsfläche bleibt 48 dp.
- Z1: Das Lineal zeigte weder Richtung noch Nullpunkt. Behoben: Zahlen alle 15° (−45 bis 45) unter den langen Strichen, sie wandern mit; die "0" gehört zum Punkt der Waagerechten.
- Z6: Unklar, ob "Zurücksetzen" nur den Zuschnitt oder alle Änderungen meint. Behoben: im Bereich Zuschneiden heißt der Knopf "Zuschnitt zurücksetzen", die anderen Bereiche behalten "Zurücksetzen".
- "Vergleichen" ist unklar (halten oder tippen). Bleibt: gewählte Fassung des Editors, die Abnahme am Gerät klärt es.
- Z4: Dass man das Bild im Rahmen verschieben kann, ist nicht sichtbar. Bleibt: Plattformgewohnheit wie in Google Fotos und iOS, ein Hinweis wäre Lärm für alle, die es kennen.

### Sieht falsch aus

- Bei Schrift 200 % ist die Fläche überfüllt, "Zuschnitt zurücksetzen" bricht um und der Name unter "Zuschneiden" liegt am Rand. Bleibt: wie im Bereich Anpassen, dort so entschieden; das Bild behält etwa ein Drittel der Höhe, der Formknopf rutscht in eine eigene Zeile.
- Im Querformat sind die Bedienelemente eng, "Fertig" ist bei 200 % groß. Bleibt: gewählte Fassung des Querformats; bei 400 dp Panelbreite bricht "Zuschnitt zurücksetzen" in eine zweite Zeile, bei 800 × 360 dp und 200 % scrollt das Panel.
- Blatt "Seitenverhältnis", Schrift 200 %: Der Text der Knöpfe Hoch/Quer war kleiner als der übrige. Behoben: kurze Wörter "Hoch" und "Quer", bis zu zwei Zeilen, Schriftgröße folgt dem System.
- Ein dunkles Rechteck im Foto wirkt wie ein Fehler. Bleibt: gehört zum synthetischen Beispielbild.
