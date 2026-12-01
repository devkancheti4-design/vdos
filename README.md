# vdos

A voice-driven OS for a Mac. You say what you want ("hey dos, send my battery level to Kabir"); vdos turns it into steps,
shows the plan, and runs it on your yes. Everything is decided on the Mac itself.

- **Model L** is the generalist: it reads every request and picks among the building blocks and the Mac's functions.
- **All Nets** (one per building block) are the perfectionists: every request that works becomes a lesson, so the next one like
  it is picked without help.
- **Claude** (through the Claude CLI) is the training wheels: it is asked only when nothing known fits.
- **The whole Mac is one Python codebase** (`mac.py`, about 3,000 functions made by `scan.py`), mapped in 3-D with Live Vector
  Space, so vdos can reach any app, setting, folder, Shortcut or reading without a big API, and join them into new tasks it was
  never taught.

## What is in here

The folders keep the layout of the working tree (`lab/...`), so the build scripts' relative paths work unchanged. The repo root
stands where `~/aiml` stands on the original Mac.

| Path | What it is |
|---|---|
| `lab/work-vdos/app/Sources/` | the macOS app (SwiftUI): talk bar, plans, reply cards, the Finder mic, "hey dos" listening (on this Mac only) |
| `lab/work-vdos/app/brain/Brain.java` | the brain (port 8996): grammar of building blocks, Model L + All Nets, the map's picks, decoding new tasks, replies |
| `lab/work-vdos/app/bridge/` | the private Chrome extension inside WhatsApp Web: presses Send and the call button, attaches files, passes on replies |
| `lab/work-vdos/app/finder/` | Finder's right-click item "Send with vdos (say who)" |
| `lab/work-vdos/app/teacher/` | the teacher (Claude CLI, no API key) |
| `lab/work-vdos/app/embed/` | MiniLM sentence numbers for Model L (all-MiniLM-L6-v2, from the local cache) |
| `lab/work-vdos/app/contacts/` | a small helper that reads the Mac's Contacts (names and numbers stay on the Mac) |
| `lab/work-vdos/laptop/` | the Mac as one codebase: `scan.py` (makes `mac.py` + `inventory.json`), `actions.py` (WhatsApp, Meet, Spotify, files...), `findfile.py`, `map.py` / `mapsearch.py` / `serve.py` (the 3-D map and the bridge's job desk on 8987), `run.py` (runs one function after a yes) |
| `lab/work-vdos/learn/` | test 1: Model L + All Nets guessing the next shell command (results only, no command names) |
| `lab/work-vdos/SUPEROPTIMIZER_LAW.md` | the law vdos is built to |
| `lab/work-eyes/app/src/.../{AllNet,AnTables,Dna,Eyes,ModelL}.java` + `lab/work-eyes/app/assets/modell.bin` | the eyes engine the brain is built on (Model L and the All Nets) |

The details, every measurement and what failed are in `lab/work-vdos/app/README.md` and `lab/work-vdos/laptop/README.md`.

## Build and run (macOS 26, Apple silicon)

Needs: Xcode command line tools (`swiftc`), OpenJDK from Homebrew (`/opt/homebrew/opt/openjdk`), Homebrew Python 3 with
`numpy`, `transformers` and `torch` (MiniLM; the model is fetched once into the local cache), the Live Vector Space repo cloned to
`~/sm code` (`map.py` imports `live_vector_space.py` from there), Google Chrome with WhatsApp Web, and the Claude CLI for the
teacher.

```bash
python3 lab/work-vdos/laptop/scan.py                 # mac.py + inventory.json for THIS Mac
/opt/homebrew/bin/python3 lab/work-vdos/laptop/map.py  # the 3-D map (map.json, map.npz)
bash lab/work-vdos/app/sign-setup.sh                 # once: a local signing identity, so macOS keeps vdos's permissions across rebuilds
bash lab/work-vdos/app/build.sh                      # vdos.app, the brain, the Finder extension
open lab/work-vdos/app/build/vdos.app                # starts everything: app, brain, map, teacher
```

Then load `lab/work-vdos/app/bridge` in `chrome://extensions` (Developer mode, Load unpacked) and refresh WhatsApp Web. vdos asks
for the microphone, speech recognition and automation of Chrome and Finder the first time.

## What is not in here, on purpose

- `mac.py`, `inventory.json` and the map files: they are made on each Mac and name that Mac's apps, Shortcuts and folders.
- Anything from `~/.vdos` (the brain's state, contacts, the token, the signing keychain, logs): it stays on the Mac.
- Real contacts: every person in examples and tests is made up (Kabir, Meera Rao, Ravi, Priya...), and test numbers are 900000000x.
- Build output (`app/build/`) and compiled classes.

## Tests

- `lab/work-vdos/app/bridge/test/harness.html`: the bridge on a stand-in WhatsApp page (messages and calls; `?files=1` for files,
  `?fresh=send|call|late|digits-match|digits-mismatch` for chat matching). Open it in Chrome; it says ALL PASS or what failed.
- `lab/work-vdos/laptop/test_map.py`: the 40-request score of the map (after `map.py`).
- The brain in a dry run (nothing sent): `java ... Brain --dry-run 1 --state <a test folder> --contacts ...`; see the app README.
