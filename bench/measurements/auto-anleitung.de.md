# Auto-Messreihe am iPhone

Du tippst bei @COUNT@ Fotos in der Fotos-App auf **Auto** und schickst die Ergebnisse zurück. Daraus lernt Fructus, was Auto am iPhone macht.

- **Zeit:** etwa 20 Minuten für die Bilder, dazu Import und Export (Schätzung, nicht gemessen).
- **Du brauchst:** das iPhone 15 Pro, die Peergos-App oder den Browser, die Dateien-App.
- **Nicht anfassen:** Zuschneiden, Filter und alle anderen Regler. **Zurücksetzen** nur, wenn du dich vertippt hast.
- **Menünamen:** Die Bezeichnungen der iOS-Menüs sind nicht am Gerät geprüft. Weicht eine ab, nimm die nächstliegende und sage es Claude.

## Bilder aufs iPhone

Der PC hat `@ZIP@` in den Peergos-Ordner `Temp` gelegt.

1. Öffne Peergos auf dem iPhone und gehe in `Temp`.
2. Lade `@ZIP@` in die Dateien-App.
3. Tippe in Dateien einmal auf die Zip. Es entsteht der Ordner `@ROOT@`.
4. Öffne `@ROOT@` → `images`, tippe **Auswählen** → **Alle auswählen** → Teilen → **@COUNT_PLAIN@ Bilder sichern**.
5. Öffne Fotos → Letzte. Wähle die neuesten @COUNT_PLAIN@ Bilder und tippe ⋯ → **Zu Album hinzufügen** → **Neues Album** → `auto-1`.
6. Wiederhole die Schritte 4 und 5 mit dem Ordner `images-hand` (**@COUNT_HAND@ Bilder sichern**) und dem Album `auto-1-hand`.

Prüfung: `auto-1` zeigt @COUNT_PLAIN@ Bilder, `auto-1-hand` zeigt @COUNT_HAND@.

## Auto antippen

Für jedes Bild in `auto-1`:

1. Öffne das Bild und tippe **Bearbeiten**.
2. Tippe auf **Auto** (Zauberstab oben im Bearbeiten-Fenster).
3. Tippe **Fertig**.

Für jedes Bild in `auto-1-hand` zuerst die feste Änderung aus der Tabelle, dann Auto. Den Dateinamen zeigt Fotos, wenn du im Bild nach oben wischst.

@HAND_TABLE@

1. Öffne das Bild und tippe **Bearbeiten**, dann den Tab **Anpassen** (Reglersymbol).
2. Stelle den Regler aus der Tabelle auf den Wert. Ziel: ±1.
3. Tippe **Auto**. Auto darf die anderen Regler verstellen; fasse sie nicht an.
4. Tippe **Fertig**.

Auto ändert bei manchen Bildern kaum etwas. Tippe trotzdem **Fertig**: Auch „Auto tut nichts" ist ein Messwert.

## Ergebnis zurückschicken

1. Öffne in Fotos das Album `auto-1`, tippe **Auswählen** und wähle alle Bilder.
2. Tippe Teilen, dann oben **Optionen** und schalte **Alle Fotodaten** ein.
3. Tippe **In Dateien sichern** und lege einen Ordner `auto-results` an. Speichere dort hinein.
4. Wiederhole die Schritte 1 bis 3 für `auto-1-hand`, im Unterordner `hand`.
5. Halte in Dateien `auto-results` gedrückt → **Komprimieren**.
6. Lade `auto-results.zip` in Peergos nach `Temp` hoch.
7. Sage Claude im Chat Bescheid, mit iOS-Version (Einstellungen → Allgemein → Info) und den Bildern, bei denen etwas nicht ging.

Prüfung: Die Zip enthält je Bild eine Datei, das Ergebnis von Auto. Original und Reglerwerte kommen beim Teilen nicht mit; Fructus rechnet die Werte aus dem Ergebnis zurück.

## Wenn etwas nicht stimmt

| Wenn | Dann |
| --- | --- |
| Du hast ein Bild versehentlich anders bearbeitet | Tippe **Bearbeiten** → **Zurücksetzen** und mache das Bild neu |
| **Alle Fotodaten** fehlt unter Optionen | Sichere das Bild trotzdem und schreibe es in die Nachricht an Claude |
| Das Album zeigt mehr Bilder als erwartet | Sage Claude Bescheid, nicht löschen |
| Ein Regler lässt sich nicht genau treffen | Nimm den nächsten Wert und schreibe die Datei in die Nachricht |
