# Dhikr Counter

Android app that counts dhikr by voice or by tap, keeps a separate saved count for each dhikr, and shows when and how much you recite.

## Install
Open **Releases** on this page, download `DhikrCounter.apk` on the phone and open it. New versions install over the old one and keep the counts.

## Use
1. Add a dhikr (from the list, or your own name).
2. **Teach my voice**: say it once, three times over, then ten times in a row at normal speed.
3. Press **Listen** and recite. The screen can be off. The phone gives one long buzz at each target.
4. Stop at any time. **Listen and continue** goes on from the same number.

`+1` counts by hand, `-1` takes one back.

## How it counts
The phone compares sound fingerprints (MFCC) of what it hears with the examples you taught, using streaming dynamic time warping. It works offline, in any language. Audio is never saved or sent; the app has no internet permission.

## Tested accuracy
Measured on computer-made Arabic voices with background noise, not on real recitation. 35 voice and phrase combinations, 33 repetitions each:

| Speed | Counted wrong, of 1,155 |
|---|---|
| Normal | 2 |
| No pause at all | 27 |
| Slow | 13 |
| Very fast (35% quicker) | 104 |

Other talking caused no counts. Other dhikrs caused 15 false counts across the 35 combinations.

To repeat it: `tools/make_test_audio.py 7` (needs espeak-ng, numpy, scipy), then compile `tools/CountTest.java` with `Features`, `Matcher` and `Voice`.

## Building your own
GitHub Actions builds the app on every push to `main`. Releases are published only when the repo has a `SIGNING_KEY` secret: `password:base64-of-a-PKCS12-keystore`, with the key alias `dhikr`.
