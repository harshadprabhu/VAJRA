# Public Android screen datasets: can Vajra use them? (checked Dec 19 2026)

| Dataset | What it is | Licence (as found) | Use in Vajra (open source) |
|---|---|---|---|
| AndroidControl (Google Research) | 15k human demos: task instruction + screen + action, 833 apps | Apache 2.0 (stated in the README of a Hugging Face mirror; official page is on Google's GitHub) | Yes, with attribution: task instructions as extra scenario phrasings; actions as training pairs |
| Android in the Wild (AITW, Google Research) | ~715k episodes of phone control | Not confirmed: Google's page links GitHub but doesn't state it; the GitHub page couldn't be read here | Check the GitHub licence first |
| GUI-Odyssey (OpenGVLab) | Cross-app navigation episodes | CC BY 4.0 (Hugging Face card) | Yes, with attribution |
| ScreenSpot (SeeClick) | Grounding benchmark: instruction -> element on mobile/web/desktop screenshots | Apache 2.0 (Hugging Face card) | Yes: a test set for icon/element finding |
| Rico | 66k app screens with view hierarchies | Not stated on the mirrors checked ("unknown") | Confirm with the original site before use |

Recommendation: don't copy datasets into the app (hundreds of GB). Use them three ways:
1. A screen model already trained on them (UI-Venus-2 on Harshad's Modal server; adapter already in Vajra; weights licence
   still "pending final confirmation" on Hugging Face).
2. Seed e2e/phrasings.tsv with AndroidControl/GUI-Odyssey task instructions (text only, attributed), to score and train.
3. Later, distil a small icon-name table (resource id / look -> meaning, a few KB) for IconReader, from licence-clear data.
