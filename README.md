# Dhikr Counter

Android app that counts dhikr by voice or by tap, keeps a separate saved count for each dhikr, and shows when and how much you recite.

## Install
Open **Releases** on this page, download `DhikrCounter.apk` on the phone and open it. New versions install over the old one and keep the counts.

## Use
1. Add a dhikr (from the list, or your own name).
2. **Teach my voice**: press Record and say it exactly ten times, the way you always recite.
3. Press **Listen** and recite. The screen can be off. The phone gives a short double buzz at each target and keeps counting. Tap **Target** under the buttons to change it.
4. Stop at any time. **Listen and continue** goes on from the same number.

`+1` counts by hand, `-1` takes one back.

## How it counts
The phone compares sound fingerprints (MFCC) of what it hears with the examples you taught, using streaming dynamic time warping. It works offline, in any language. Audio is never saved or sent; the app has no internet permission.

## Tested accuracy
Measured on computer-made Arabic voices, not on real recitation. The voices were new to the app, with uneven speed and different background noise in teaching and reciting. 35 voice and phrase combinations, 33 repetitions each:

| How it was recited | Counted wrong, of 1,155 |
|---|---|
| Normal | 41 (4%) |
| Slow | 33 (3%) |
| No pause at all | 96 (8%) |
| Very fast | 131 (11%) |

Room noise, knocks and other people talking, played for nearly 3 hours: 1 to 4 false counts. Other dhikrs are sometimes counted, so select the right one before listening.

To repeat it: `tools/make_test_audio.py 22` (needs espeak-ng, numpy, scipy), then compile `tools/CountTest.java` with `Features`, `Matcher` and `Voice`.

## Building your own
GitHub Actions builds the app on every push to `main`. Releases are published only when the repo has a `SIGNING_KEY` secret: `password:base64-of-a-PKCS12-keystore`, with the key alias `dhikr`.
