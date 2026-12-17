# Cat sounds provenance

The app ships **19 converted MP3 clips** in `app/src/main/assets/cat-sounds/`. They are
derived from the cat-sound pack below. The **raw `KittyCatMeowMeow/` Unity pack** (WAV clips,
Unity `.meta` files and manifest) is kept locally for provenance only and is **not
redistributed** in this repository.

- **Pack:** `KittyCatMeowMeow` by **OrendCross** (`KittyCat.json`), found via Pixabay's
  *Annoyed Cat Meows Grunts Vowels* page published by **freesound_community**:
  <https://pixabay.com/sound-effects/nature-annoyedcatmeowsgruntsvowels-63845/>
- **Original recording:** *AnnoyedCatMeowsGruntsVowels.wav* by **sweet_niche** on Freesound,
  released under **CC0 1.0**:
  <https://freesound.org/people/sweet_niche/sounds/541264/>.
  "Numerous meows, grunts and vocalizations from my cat" (25.7 s, 96 kHz/24-bit stereo).
- **License:** CC0 1.0 lets you copy, modify, distribute and perform the recording, even
  commercially, without asking permission and without attribution. The Freesound page
  confirms the CC0 1.0 dedication. Attribution to sweet_niche, OrendCross and
  freesound_community/Pixabay is given as a courtesy and is not required by CC0.
- **What is in the repository:** only the converted MP3s under
  `app/src/main/assets/cat-sounds/` (and this provenance note). The raw WAVs and Unity
  metadata are git-ignored and stay local; they are not compiled into the APK.
- **Not MIT:** the cat audio is not covered by the project's MIT License. The project makes
  no separate copyright claim over OrendCross's packing/manifest.

Full credits also appear in [NOTICE.md](../NOTICE.md) and [README.md](../README.md).
