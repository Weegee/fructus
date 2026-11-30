# Kaltlesen: Editor

Stand: 2026-11-30, Bilder: docs/entwicklung/ansichten/editor/umsetzung.png, app/build/screenshots/editor-en-dunkel-360.png

| Aufgabe | Weg | Berührungen | Wörter | Urteil |
|---|---|---|---|---|
| E1 Belichtung um genau 10 erhöhen | Symbol "Belichtung" (zeigt +26, schon gewählt), dann "+" am Regler | 0 bis 1, dann 10 oder mehr (Schrittweite unbekannt) | Belichtung, +26, Plus | bremst |
| E2 Letzte Änderung rückgängig | Pfeil nach links, links über den Symbolen | 1 | (ohne Wort, nur Symbol) | OK |
| E3 Original sehen | Textknopf "Vergleichen" | 1 oder halten (nicht erkennbar) | Vergleichen | bremst |
| E4 Alle Anpassungen verwerfen | Textknopf "Zurücksetzen" | 1 (Bestätigung unbekannt) | Zurücksetzen | bremst |
| E5 Kontrast genau auf −3 | Symbolreihe nach links wischen, "Kontras(t)" wählen, dann "−" | 1 Wischen, 1 Wahl, 3 oder mehr | Kontras(t), −3 | bremst |
| E6 Editor verlassen | "X" oben links oder "Fertig" oben rechts | 1 | Fertig, X | bremst |

## Befunde

### Blockiert

- Nichts. Jede Aufgabe hat einen sichtbaren Weg, E1 und E5 sind aber nur über Zählen mit "+" und "−" lösbar.

### Bremst

- E1 und E5: Der Wert +26 ist nur Anzeige, ich sehe kein Eintippen. Genau 10 oder −3 gehen nur über "+" und "−", Schrittweite je Berührung nicht erkennbar. Ziehen am Regler ist nicht genau.
- E1: Vier Helligkeitsbegriffe nebeneinander (Belichtung, Brillanz, Glanzlichter, Schatten). "Belichtung" geraten, "Brillanz" bleibt unklar.
- E5: Das Symbol "Kontras" ist abgeschnitten, bei 200 % sind nur drei Symbole sichtbar, in der englischen Fassung fehlt "Contrast" ganz ("Shadows" ist angeschnitten). Wischen ist nur durch den angeschnittenen Rand zu ahnen.
- E3: Ob "Vergleichen" gehalten oder getippt wird, und ob daneben oder statt des Bildes verglichen wird, ist nicht erkennbar.
- E4: "Zurücksetzen" steht neben "Vergleichen" (Abstand etwa 33 dp). Ob alles oder nur Belichtung gemeint ist und ob es nachfragt, ist nicht erkennbar. Mit Rückgängig-Symbol allein ungewiss, ob die Aktion umkehrbar ist.
- E6: "X" und "Fertig" sind beide oben, weit vom Daumen. Ob "X" verwirft und was "Fertig" tut (sichern, teilen), ist nicht erkennbar.
- Berührungsflächen unter 48 dp (sichtbar, Fläche unbekannt): "Fertig" etwa 40 dp hoch, Rückgängig und Wiederholen etwa 20 dp, "Vergleichen" und "Zurücksetzen" etwa 14 dp Text, "−" und "+" am Regler etwa 16 dp, Reglergriff etwa 4 dp breit.

### Sieht falsch aus

- 200 %: Symbolreihe zeigt nur "Auto", "Belichtung", "Brillanz" und halbes "Gl". "Anpassen" und "Zuschneiden" laufen bis an die Ränder, "Anpassen" liegt unter dem Marker statt darin. Regler klebt am unteren Menü. Foto bleibt nur etwa ein Drittel der Höhe. Das Bild ist rechts angeschnitten.
- Reglerspur: hell fast unsichtbar (blass auf Weiß), dunkel dunkelgrau auf Schwarz, geschätzt unter 2:1, damit unter 3:1 für Bedienelemente.
- Wiederholen ist nur durch Grau als gesperrt erkennbar, ohne zweites Merkmal.
- Schrift unter den Symbolen und die Werte sind klein (etwa 11 sp), die Textknöpfe wirken wie Beschriftung, nicht wie Tasten.
- Das gewählte Symbol trägt Füllung und Fettdruck, also nicht nur Farbe. "Auto" ist ohne Ring und als Einziges gefüllt grau, wirkt anders als die übrigen.

## Nachbesserung (2026-11-30)

- Reglerspur jetzt in der Rolle `outline` (3:1 zur Fläche); Bilder neu gerendert.
- Bleibt: Material 3 vergrößert die Trefferfläche jedes Knopfs auf 48 dp, auch wenn das Bild kleiner wirkt. Exakte Werte gehen über − und + in Einerschritten (die Zahl steht daneben). Ob „Vergleichen“ gehalten werden muss, klärt die Abnahme am Gerät.
