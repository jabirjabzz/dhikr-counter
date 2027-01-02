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

| How it was recited | Steady voice | Long/short, soft/loud, high/low mixed |
|---|---|---|
| Normal | 51 wrong (4%) | 181 wrong (16%) |
| Slow | 33 (3%) | 205 (18%) |
| No pause at all | 112 (10%) | 373 (32%) |
| Very fast | 212 (18%) | 348 (30%) |

Teaching with ten very different repetitions worked first time for 30 of 35 voices, and with steady ones for all 35.
Room noise and talk: no false counts for 11 of 12 voices tested, 11 in 5 minutes of sound for the other one. Other dhikrs are sometimes counted, so select the right one before listening.

To repeat it: `tools/make_test_audio.py 22` (steady) or `tools/make_varied_audio.py 32` (needs espeak-ng, numpy, scipy), then compile `tools/CountTest.java` with `Features`, `Matcher` and `Voice`.

## Building your own
GitHub Actions builds the app on every push to `main`. Releases are published only when the repo has a `SIGNING_KEY` secret: `password:base64-of-a-PKCS12-keystore`, with the key alias `dhikr`.
