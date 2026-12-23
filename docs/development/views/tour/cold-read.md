# Cold read: introduction tour

The form (a card at the element, the rest dimmed) was decided before the build for all apps with a tour, so there are no variants here. A reader who did not know the app got only the rendered steps and three tasks: learn the main controls, leave the tour, find it again.

Images: `built-<language>-<theme>.png` show steps 1 to 5 from left to right, `built-de-font200.png` and `built-de-landscape-font200.png` the same at large text, `built-settings-and-new-de.png` a step shown after an update and the entry in Settings. A paler **Next** button in some images is the press effect of the tap before the picture.

## Umgesetzt

| Finding | Result |
| --- | --- |
| Ending early skips the only hint where the tour lives | A message names Settings > Tour |
| Step 3 highlights Adjust without explaining it | The text names Adjust, filters, crop and turn |
| The frame is faint on dark and crowds its element | Thicker, rounded frame with 4 dp of air |

## Not changed

- "Einführung" and "Tour beenden" stay: both are the wording the house HIG fixes for every app.
- At large text in landscape the area bar label "Zuschneiden" reaches the edge. The area bar did not change with the tour.
