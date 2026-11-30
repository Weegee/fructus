# Kaltlesen: Editor im Querformat

Stand: 2026-11-30, Bild: docs/entwicklung/ansichten/editor-quer/umsetzung.png

| Aufgabe | Weg | Berührungen | Wörter | Urteil |
|---|---|---|---|---|
| E1 Belichtung um 10 erhöhen | Belichtung ist schon gewählt (+26); Regler ziehen auf +36 oder Plus am Reglerende wiederholt tippen | 1 Ziehen (nicht auf den Wert genau) oder 10 Tipper, falls Plus je 1 Schritt macht | Belichtung, +26 | bremst |
| E2 Letzte Änderung zurücknehmen | Gebogener Pfeil links oben | 1 | keines (nur Symbol) | OK |
| E3 Original ansehen | Text "Vergleichen" oben rechts | 1 (Tippen oder Halten, nicht erkennbar) | Vergleichen | bremst |
| E4 Alle Anpassungen verwerfen | Text "Zurücksetzen" oben rechts | 1 (Rückfrage unbekannt) | Zurücksetzen | bremst |
| E5 Kontrast auf genau −3 | Kein Kontrast sichtbar; die Reihe zeigt Auto, Belichtung, Brillanz, Glanzlichter, Schatten und wirkt vollständig | nicht ableitbar; falls versteckt: Wischen, Tippen, 3 mal Minus = 5 oder mehr | Auto, Belichtung, Brillanz, Glanzlichter, Schatten | blockiert |
| E6 Editor verlassen | Kreuz links oben oder Fertig rechts oben | 1 | Fertig (Kreuz ist Symbol) | bremst |
| E7 Bei Schrift 200 % den Regler erreichen | Regler und Reihe "Belichtung" fehlen im Bild; drei Kopfzeilen, Werkzeugreihe und untere Leiste füllen die Höhe | nicht erreichbar | Fertig, Vergleichen, Zurücksetzen, Auto, Belichtung, Brillanz, Glanz, Anpassen, Filter, Zuschneiden | blockiert |

## Befunde

### Blockiert
- E5: Kontrast kommt in der Werkzeugreihe nicht vor, und nichts zeigt, dass sie sich wischen lässt; die fünf Werkzeuge reichen fast bis zum Rand und sehen vollständig aus.
- E7: Bei 200 % ist der Regler nicht zu sehen; die Kopfzeilen und die Leiste unten lassen ihm keinen Platz, und nichts deutet auf Scrollen hin.

### Bremst
- E1: Auf dem Regler ist eine Einheit rund 1,4 dp breit; genau +10 trifft kein Finger. Schrittweite von Plus und Minus ist nicht erkennbar, eine Zahleneingabe fehlt.
- E3: "Vergleichen" sagt nicht, dass das Original erscheint; ob Tippen umschaltet oder Halten nötig ist, steht nirgends.
- E4: "Zurücksetzen" lässt offen, ob alle Werkzeuge oder nur das gewählte Belichtung zurückgehen; es steht neben "Vergleichen" und sieht gleich aus.
- E6: Kreuz und "Fertig" sagen nicht, was mit meinen Änderungen geschieht (speichern, verwerfen, exportieren); "Verwerfen" oder "Speichern" fehlt als Wort.
- "Auto" sieht wie ein Werkzeug mit Regler aus, ist aber vermutlich eine Aktion; wer es tippt, weiß nicht, was sich ändert und ob es sich zurücknehmen lässt.
- Rückgängig, Vergleichen und Zurücksetzen sind kleine Texte und Symbole in der oberen Zeile, weit weg vom Daumen unten; die untere Leiste enthält nur Bereichswechsel.
- Bei 200 % sind die Werte unter den Werkzeugen (+26, +12) vom unteren Rand abgeschnitten; ich lese den Stand nicht mehr.
- Bei 200 % sind nur drei Werkzeuge halb sichtbar ("Glanz" abgeschnitten); die Reihe ist nur durch Raten als wischbar erkennbar.

### Sieht falsch aus
- Bei 200 % steht "Zurücksetzen" allein in einer zweiten Zeile links, "Vergleichen" rechts davor; die Anordnung springt gegenüber 100 %.
- Bei 200 % stoßen "Anpassen" und "Zuschneiden" an die Ränder der Leiste; "Zuschneiden" wirkt am rechten Rand angeschnitten.
- Die Beschriftungen unter den Werkzeugen (Belichtung, +26) sind bei 100 % sehr klein, etwa 11 sp.
- Rechte Kanten laufen auseinander: Fertig, Zurücksetzen, Wert +26 und Plus enden an vier verschiedenen Stellen.
- Der Reglergriff ist ein dünner Strich; er sieht schwer greifbar aus, die Null-Markierung ist kaum zu sehen.
- Über dem Foto liegt oben ein grauer Streifen; bei 200 % hat das Foto oben und unten Ränder, bei 100 % nicht.

## Umgesetzt

- E7: Regler und untere Leiste bleiben im Querformat fest; bei großer Schrift scrollt nur der Teil darüber (umsetzung.png neu, 2026-11-30).
- Die übrigen Befunde gelten auch im Hochformat und stehen dort schon im Kaltlese-Bericht des Editors; sie bleiben für die Abnahme des Editors offen.
