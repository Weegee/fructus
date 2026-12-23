# Auto measurement series on the iPhone

Stage 1 of the data for the Auto button: 60 real photos, each edited once with **Auto** in the Photos app of an iPhone 15 Pro. Photos hands back only the rendered result, no AAE file and no slider values; `bench/auto_fit.py` fits the slider values from each pair (original, iOS result). The pairs are the training and test set for Auto. Building the regression and the button is not part of this page.

The owner follows `bench/measurements/auto-anleitung.de.md`; the same file ships in the zip as `ANLEITUNG.md`.

## Build the zip

```
python3 -I bench/measurements/autoimages.py ~/Bilder/fructus-auto-1 --zip ~/Sync/Peergos/Temp/fructus-auto-1.zip
python3 -I bench/measurements/autoimages.py --check ~/Sync/Peergos/Temp/fructus-auto-1.zip
```

The first command downloads the pinned photos from Wikimedia Commons, writes `manifest.json` next to them (source page, author, licence, size, SHA-256, ICC profile, camera, gain map flag) and builds the zip. It stops if a file is gone, is no JPEG or is not CC0 or public domain. The second reads a zip back: entries, image count, duplicates, hand-edit images. `--list` prints the selection offline. No photo goes into the repository; `manifest.json` stays outside it.

## Selection

The titles are pinned in `ITEMS` in the script, so every run loads the same set. Commons limits downloads of originals to a trickle, so every group except `hdr` comes as the largest standard Commons thumbnail (up to 3840 px wide, 5200 px long side); a thumbnail keeps the ICC profile but drops a gain map, so the Ultra HDR files stay originals. The group `small` takes smaller thumbnails. A run with an existing output folder keeps what it already has and resumes.

| Group | Images | What it probes |
| --- | --- | --- |
| sunset | 5 | warm cast, bright sun |
| lowkey | 5 | dark on purpose |
| hue | 5 | one colour fills the frame |
| skin | 5 | faces |
| backlight | 5 | bright sky behind a dark subject |
| night | 5 | dark scenes with light sources |
| hdr | 2 | JPEG with an Ultra HDR gain map |
| p3 | 5 | iPhone originals with a Display P3 profile |
| small | 5 | 480 to 1280 px long side |
| well | 5 | already well exposed, Auto should change little |
| normal | 8 | everyday snapshots |
| hand | 5 | a fixed manual edit before Auto (Auto starts from the current state) |

Forty images are training, 20 test: the last one to three of each group are test. The hand edits are Belichtung −50, Belichtung +50, Wärme +50, Kontrast +50 and Sättigung −50; they sit in the folder `images-hand`.

## Fit the slider values

```
python3 bench/auto_fit.py fit --data ~/Bilder/fructus-auto-1 --out ~/Bilder/fructus-auto-1/analysis/fit --jobs 4
python3 bench/auto_fit.py summary --fit ~/Bilder/fructus-auto-1/analysis/fit
```

`fit` searches, per pair, the whole slider values that bring the fructus render of the original closest to the iOS result (mean CIEDE2000 at 512 px) and writes `fit.json`. `summary` shows per slider how often Auto moves it, and the set W of sliders Auto moves in at least 30 % of the pairs.

```
python3 bench/auto_fit.py recipe --data ~/Bilder/fructus-auto-1 --out ~/Bilder/fructus-auto-1/analysis/recipe
```

`recipe` fits method C of Auto to the training pairs without a hand edit: one recipe of slider values, and two linear models that scale its light and its colour part per photo. It leaves out every slider the 5-fold cross-validation does not need and writes `recipe.json` with the distances. A run takes about 25 minutes. `--targets DIR` fits to other target images, named `ID.jpg` after the ids in `manifest.json`; at least ten pairs are needed.

## Compare blind on new pictures

Use pictures nobody has tuned Auto on, edited with **Auto** on the iPhone. `OWN` and `FREE` hold the originals as JPEG or PNG (`free`: freely licensed), `RESULTS` the edited copies, `SERIES` is a new folder outside the repository.

```
python3 -I bench/measurements/autoimages.py SERIES --own OWN --free FREE --results RESULTS
python3 bench/auto_ab.py run --data SERIES --out SERIES/run
python3 bench/auto_ab.py sheet --data SERIES --run SERIES/run --out SERIES/blind --key-dir SERIES/blind-key
python3 bench/auto_ab.py score --form SERIES/blind/antworten.txt --key-dir SERIES/blind-key
```

Fill in the form with `claude-form SERIES/blind/antworten.txt` before the last command. Every question is a duel of two versions; `--duel NEW:OLD`, repeatable, names other pairs than C against the original and the iPhone. `score` counts won, lost and even duels per pair and gives the p of a one-sided sign test. Write the deciding rule into [auto.md](decisions/auto.md) before the answers. Instead of two folders, `--source FILE` takes a `source.json` that lists `file`, `origin` and `motif`.

Private pictures stay on the machine: keep them out of the repository, logs and entries, and never open them or their sheets in an assistant session. Their file names appear only in `SERIES/unmatched.txt`.

## Known gaps

- **Ultra HDR:** only 2 CC0 files with a gain map turned up on Commons (searched in the Pixel 8 to 10 categories). If the regression needs more, stage 2 needs another source.
- **Display P3:** the `p3` files come from iPhone categories and carry a Display P3 profile (checked in `manifest.json`, field `icc`). Other images carry sRGB, Adobe RGB or no profile; that is the mix real photos bring.
- **Resolution:** most photos are 1920 to 3840 px wide thumbnails, not the 4032 px of the iPhone. This matters little: measured on 2026-12-22 on 37 training pairs, half the edge length changes at least one value of method A on 18 of them, a visible difference of 0.14 CIEDE2000 on average and 1.28 at most.
- **Matching the results:** Photos may rename imported files. Match the returned originals to `manifest.json` by content, not by name (NOT VERIFIED on the phone).
- **Stage 2:** up to 90 more images, only if the regression error per slider is too high.

## Tests

```
python3 -m unittest discover -s bench/tests -t bench -p 'test_autoimages.py'
python3 -m unittest discover -s bench/tests -t bench -p 'test_auto_fit.py'
```

The tests run offline: selection counts and ids, licence stop, manifest, zip and check, command line; `test_auto_fit.py` checks that the fit finds known sliders on a synthetic image.
