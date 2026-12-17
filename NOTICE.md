# NOTICE

GarminHudLink is an unofficial interoperability project. It is not affiliated with,
endorsed by, or supported by Garmin Ltd. or Google LLC. "Garmin", "Garmin HUD", "HUD+" and
"Google Maps" are trademarks of their respective owners.

## Garminuino

The HUD wire protocol, command encoders and parser tables were ported with reference to
[skyforcetw/Garminuino](https://github.com/skyforcetw/Garminuino), which is distributed under
the MIT License. The original notice is reproduced below:

```
MIT License

Copyright (c) 2019 skyforce Shen

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

Protocol details were also cross-checked against
[gabonator's Garmin HUD gist](https://gist.github.com/gabonator/7150910/) and the community
Hackaday write-up. Facts about the wire format are not copyrightable; the Kotlin
implementation here is original port work.

## Google Maps maneuver icons and templates

No Google Maps artwork is bundled in the app. The old frozen
`app/src/main/assets/maneuvers/*.png` set was removed in 1.2. `TemplateBank` renders the
maneuver family from the **user's locally installed** Google Maps package (or Maps GO,
best-effort) into app-private storage at runtime; if that is unavailable, the parser falls
back to text-only directions. Runtime-rendered templates are not covered by the project's
MIT License and are for on-device interoperability only; do not extract and redistribute
them. The `maps/` folder in the working tree contains the extracted Google Maps APK and is
for local research only; it is ignored by git and must not be published.

## Cat sounds

`app/src/main/assets/cat-sounds/*.mp3` are converted from the `KittyCatMeowMeow` sound pack
by **OrendCross**, which was found via Pixabay's *Annoyed Cat Meows Grunts Vowels* page
published by **freesound_community**:
<https://pixabay.com/sound-effects/nature-annoyedcatmeowsgruntsvowels-63845/>. The raw
`KittyCatMeowMeow` WAV/Unity pack is kept local and not redistributed; the app ships only
the converted MP3s in `app/src/main/assets/cat-sounds/`. Provenance and CC0 details are in
[docs/CAT_SOUNDS.md](docs/CAT_SOUNDS.md).

The original recording is **AnnoyedCatMeowsGruntsVowels.wav by sweet_niche on Freesound**,
released under **CC0 1.0**:
<https://freesound.org/people/sweet_niche/sounds/541264/>. Freesound describes it as
"Numerous meows, grunts and vocalizations from my cat", recorded with a Zoom H4n and a pair
of Usi Pros.

The clips are not covered by the project's MIT License. Attribution is not required by
CC0, but is given here — and in the app's About card and README — as a courtesy to
sweet_niche (original recording), OrendCross (KittyCatMeowMeow pack) and
freesound_community/Pixabay (page through which it was found).

The in-app About card carries just the short notice **“Cat sounds by sweet_niche
(Freesound).”** — no links in the app; the full source links and provenance are in this
file and the README.

## Dependencies

AndroidX, Jetpack Compose, Kotlin and kotlinx.coroutines are distributed under their
respective licenses (Apache-2.0 / Kotlin licenses). See the Gradle version catalog and
dependency metadata for details.
