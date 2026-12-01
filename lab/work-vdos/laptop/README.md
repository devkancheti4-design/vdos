# The whole Mac as one Python codebase, and its 3-D map (1 Dec 2026)

The owner: "it converts my whole laptop for now into a python codebase ... then model l and all net does what they are best at", "use
[live-vector-space](https://github.com/devkancheti4-design/live-vector-space) for mapping", "like make the whole mac a 3d map".

| file | what |
|---|---|
| `scan.py` | reads this Mac and writes **`mac.py`**: one Python function per thing the Mac can do, with a plain-English docstring and a risk (safe = may run on a spoken yes, confirm = needs a click, never = on the map only). Reads app bundles, `.sdef` scripting dictionaries, Settings extensions and man pages; launches and runs nothing (except `shortcuts list`), never reads file contents. 0.2 s. |
| `mac.py` | generated: **2,967 functions, 18,309 lines**; nothing runs on import. 88 apps (open, quit), 218 commands from the 21 apps that publish a scripting dictionary (76 runnable now, 142 need an object from the app such as a window: kept as stubs), 94 app settings to read or change, 24 system basics (battery, volume, Wi-Fi, dark mode, screenshot...), 51 System Settings pages, 27 folders, 7 Shortcuts, 2,370 command-line tools (1,658 with a description from their man page; map only unless vdos already allows them). Risk: 414 safe, 205 confirm, 2,348 never. |
| `map.py` | maps `mac.py` the Live Vector Space way (its `features` over each function's tokens, crc32-hashed TF-IDF into 1,024 numbers, PCA to 3-D: 7.6% of the spread kept), plus MiniLM's 384 sentence numbers of each function's name + docstring (what Model L reads), also squeezed to 3-D. 0.5 s + 4.6 s. |
| `mapsearch.py` | the cheap map and the exact lookup: a request's nearest functions by words, by meaning, or both fused (reciprocal rank); `code(name)` = the function's own lines. |
| `serve.py` + `map3d.html` | **the live 3-D map** on http://127.0.0.1:8987 (launch config `mac-map`): every function a point, coloured by kind; the points start as a random fluid and condense into the Mac's shape (the Live Vector Space idea); drag to turn, scroll to zoom, hover for the docstring, click for the exact code; type a request and lines go from where it lands to its nearest functions (top 3 labelled). Switch the shape between code (Live Vector Space) and meaning (MiniLM). |
| `test_map.py` | 40 plain requests with their right answers written before any was searched (the six tried while building the page are left out). |

## Measured (40 requests, nothing run)

| read by | right answer first | in the top 5 |
|---|---|---|
| words (Live Vector Space alone) | 16 / 40 | 20 / 40 |
| meaning (MiniLM) | 33 / 40 | 37 / 40 |
| both, fused | 27 / 40 | 38 / 40 |

The repo's own finding again: the words alone are weak, the meaning carries the gist, and the best use is a cheap map plus exact
lookups. Here the map turns 2,967 functions into 5 candidates that hold the right one 38 times in 40; fusing puts some word-only
neighbours first (`shut_down_mac` for "how long has my mac been on", `spotify_quit` for "skip this song on spotify"), so the pick among
the 5 is the open job, the one for Model L (generalist: reads the 5 docstrings) and the All Nets (one per function, perfected by use).
Misses: "resize an image" (sips's man page says "scriptable image processing system", no word near "resize"), "what song is playing
right now" (7th). Not yet: 142 app commands that need an object from the app (Mail, Notes, Calendar, Reminders mostly need objects).

## Hooked into vdos (1 Dec 2026, the owner: "Yes, hook it up")

vdos starts the map server with the brain (config `mappy` + `mapserve`; log `~/.vdos/macmap.log`). For every clause, after the grammar's
own pick, the brain asks the map (`/api/search`, both) for its nearest runnable functions (never-risk ones and stubs left out, 5 kept);
**Model L reads each candidate's name + docstring** and scores it in its own knowledge, the same scale as a building block's score, so
it can compare: the map's pick wins when it is closer than the block (or when no block is close at all). Picks by the head-verb rule
(calls vs messages) and exact memory recalls are kept. The plan shows `Mac: volume_set(level=20)`, vdos asks "set the sound volume
(level 20) on the Mac?", and the answer follows the function's risk (safe: a spoken yes; confirm: a click; never: not offered).
`run.py` runs it (argv only; refuses never-risk functions, unknown names and missing values; `--dry` runs nothing). A run that works
teaches the grammar a building block `mac:<function>` with its own All Nets; "Not that" sends the clause to Claude with the map's
candidates in its book, and Claude's pick becomes the lesson. Values come from the clause: numbers, on/off, quoted words or the words
after for/about/called/saying, addresses for a url.

**Measured, before wiring:** Model L reading the map's 5 picks the right function 31/40 (the map's own first 27/40, MiniLM's first
33/40, ceiling 38/40). **Measured, wired (dry-run brain on a copy of the real grammar, made-up contacts, nothing ran):** messages, calls,
songs and Meet + message unchanged (4/4); first time 16/20 right (vdos's own older commands that do the same job count: disk space,
macOS version, IP address, web search); after one lesson a new phrasing 18/20 right, 17 of them straight from the nets with no map;
the 8 requests of a second, unseen set 7/8 first time and 8/8 after a lesson. Misses: near-twins ("open bluetooth settings" ->
Bluetooth File Exchange, "switch to light mode" -> dark_mode_get, "show me the desktop folder" -> Finder's desktop property), "google
for hotels in goa" still taken as a message, "turn the sound back on" -> the Sound settings page. The first version, where the map was
asked only when nothing else was close, got 5/12 first time: vdos's older blocks grabbed requests ("mute my mac" -> play on Spotify).

## Near free: Model L's reading kept (the owner: "yes cache it")

Model L's reading of a description costs about 9.5 ms (its knowledge is 15,360 numbers: 8 genes x 1,920) plus about 12 ms for MiniLM's
sentence numbers, so reading 5 candidates per request took about 100 ms. Now the brain reads every runnable function once, in the
background when it starts (492 functions: 9.6 s the first time, 4.9 s after, since the 64-number strands are kept in
`~/.vdos/mac-strands.bin`, 141 KB; the knowledge stays in memory, keyed by name + the text read). A pick is then 5 comparisons:
**Model L 0.13 ms on average** (slowest 0.73 ms, 35 picks), plus the map's lookup of about 18 ms (1.6 ms for Live Vector Space alone).
Same answers as before (dry run: 16/20 first time, 18/20 after one lesson, 17 of them straight from the nets). The log line of each
pick shows both times.

## Is it fully working? Tested live, 1 Dec 2026 (the owner: "is it fully fuctional test")

All five parts run (app, brain, teacher signed in to the Claude CLI, map server, MiniLM), the app talks to the brain, Model L's reading
loads at start. **On the real vdos, only plans whose function just reads were run:** macOS version (26.5.2), dark mode (false), battery
(100%), disk, CPU, date, Chrome's version (158.0.8127.37), Wi-Fi, all right; uptime was routed right (vdos's own uptime command).
**In the vdos window itself** (typed, like a user): "what version of chrome is this" -> `Mac: google_chrome_get_version()` (Model L)
-> "yes" -> 158.0.8127.37, learned. Guards held: nothing destructive offered ("empty the trash", "delete my downloads folder" got
harmless reads; never-risk functions are never candidates), "quit safari" needs a click, "set the volume" with no number is refused by
run.py, nothing changed. Learning live: after one run, "is the screen in dark mode" came straight from the nets.

**Found and fixed while testing:** (1) reading an app's setting launched the app (AppleScript `tell` starts it): `app_get` now answers
"not running" for a closed app (checked: TV stayed closed); (2) questions went to the song player ("is spotify playing" -> play it on
Spotify): a question is never one of the action blocks (play, send, call, meet, copy); (3) questions got actions (open Spotify, next
track): 110 functions that only read are marked (`reads`), and a question gets those first, so a wrong pick can only read;
(4) Model L now chooses among the map's 5 with the map's meaning score as context (equal weight): 40-request set 31 -> 34 (words
added did not help: 33); the comparison with a building block stays on Model L's own scale. Final dry run: messages, calls, songs,
Meet unchanged; first time 18/20 (was 16), after one lesson 18/20, 17 straight from the nets. **Still weak:** near-twin readings of one
app ("is spotify playing" -> player position, not player state; "what is the volume level" -> Music's volume, not the Mac's): one
"Not that" teaches it. "google for hotels in goa" is still taken as a message.

## One codebase for the whole Mac, files too (1 Dec 2026)

The owner: "can i search files and send them to whats app like i have a slight memory of name", "my point is model will be able to
generalise through the whole code base", "so instead of different files this whats aapp and all one codebase for controlling full mac with
no big apis". So vdos's own actions left the Java brain for the codebase: **`actions.py`** (hand-written, merged into `mac.py` by scan.py:
`mac.py` is still one file, now 2,977 functions, mapped like the rest) holds `whatsapp_send_message`, `whatsapp_call`, `whatsapp_send_file`,
`whatsapp_open`, `meet_new`, `meet_share`, `spotify_play_song`, `copy_text`, `save_contact`; with `find_file` (scan.py, using
**`findfile.py`**: Spotlight by name and by words inside, a walk of the usual folders for what Spotlight misses, scored by whole words,
word starts, misspellings, the kind asked for ("pdf", "photo", "video"...) and how recent). Risk "message" = a spoken yes, like messages.
No big APIs: AppleScript, the Mac's own tools, WhatsApp Web in the owner's Chrome, one free song search (Apple's + ListenBrainz).
**`serve.py` is also the desk** where the bridge (0.4.0) picks up jobs: an action hands a job in (`/job`, vdos's token) and waits; the
bridge takes it (`/wa-job`, its extension origin only), fetches a file by a one-time token (`/wa-file`, 5 minutes, up to 64 MB) and reports
(`/wa-job-done`). The brain only understands and picks: its send / call / Meet / play / copy steps and book commands run these functions
through run.py, with VDOS_STATE (its own state folder), VDOS_CONTACTS (the Contacts helper), VDOS_DRY (dry runs: read-only functions still
run, the rest say what they would do). Replies still come to the brain; it re-reads `recent-sends.json`, which the actions write.
**Files, by grammar:** "send <a file> to <person>" (a sending verb + a file word: file, document, pdf, photo, video, presentation, report,
resume, a name with an extension...) becomes find_file -> whatsapp_send_file; the search runs before the plan is shown, so the plan names
the file and its folder ("found “Zebra_Report_Q3.pdf” (…/reports) (or say 2 for the next ones)"), and "2" offers the next one; "find
the beach photo", "where is my resume" are searches; "send it to Meera" sends the file just found; a search that finds nothing never
becomes a message. The bridge attaches the file through WhatsApp's own attach input (Document, or Photos & videos for pictures), else
pastes it into the chat, then presses the preview's Send (or leaves it, when auto-send is off).
**Checked (made-up people and files; nothing sent):** finder 8/9 (the miss: words only inside a file Spotlight had not indexed yet);
every action in a dry run; desk 8/8 (handshake, not-taken, file by token, wrong token, web page refused, no token refused); bridge on
the stand-in page 4/4 file checks + the 9 message/call checks unchanged; dry-run brain: messages, calls, video calls, Meet + message,
songs (the free search found Kesariya), a group ("tell the team standup at 10", which used to go to Spotify), zebra report -> the newest
file, "2" -> the old one, the goa video, find then "send it", nothing close -> nothing sent. **Not yet seen live:** a real file through
WhatsApp Web (its attach input's real shape is a guess; a miss reports the dialog's button names).

## Model L lists the files, then you pick and it sends (1 Dec 2026, the owner: "model l should list similiar files to what ive spkoen then it should send")

The finder gathers up to 8 candidates; **Model L reads each one's name and folder** against what was said (its own knowledge of the words,
next to the finder's score for spelling, kind and recency, equal weight) and the best five become **choices**. The plan lists them
("files like “the zebra report”, best first (Model L): 1. Zebra_Report_Q3.pdf · …/reports, today 2. …"), vdos reads them out ("I found 5
files like the zebra report: 1, Zebra Report Q3, in reports, just now; 2, … Which one should I send to Kabir?") and opens the mic; the
window shows each file with its own **Send** button. Saying a number ("two", "the second one", "send number 2"; speech's "to" and "for"
count as two and four), typing it, or tapping Send sends that file at once (the question was which one); "yes" sends the first. A search
alone ("find kabir resume", "where is my resume") answers with the list, and "send the second one to Meera" then sends from it. Nothing
close: "I couldn't find a file like …, so nothing will be sent." A clause headed by send or call now keeps its verb (the map could turn
"send the beach photo from goa to Meera" into opening Photo Booth). **Checked** (dry run, made-up files and people): zebra report -> 5
choices, tap 2 -> the 2024 copy; beach photo from goa -> 3 choices, yes -> the beach picture; goa video -> the video first, "three" ->
the sunset picture; find kabir resume, then "send the second one to Meera Rao" -> the old resume; kiwi invoice -> nothing sent;
messages, calls, songs unchanged.

## The file you meant, and the mic beside Finder (1 Dec 2026)

The owner showed "image (2).pdf" selected in Finder while vdos listed other files: "what im saying is this but its generalising to other".
Causes: the finder threw away one-letter words, so "image 2" was "image"; "image", "photo", "screenshot", "video" were used only as a
file kind, never as a name word (so "the image pdf" found nothing); and Model L's similarity outweighed the name. Now: numbers count
("2" or "two" matches only "(2)"), kind words also match names (and a picture word in a PDF's name does not count against it), an
extension only gives the kind, a name that holds every word said gets +0.35 and comes first, and Model L's weight is 0.35, so it
orders files that match about equally (the three "image" PDFs) and fills the places below an exact one. Checked on look-alikes of the
owner's Downloads (made up): image 2 pdf / image two pdf / image (2) -> image (2).pdf first; the image pdf -> the three image PDFs;
screenshot, download, unnamed, invoice zip -> that file; the earlier queries unchanged.
**`finder_selected_files()`** (mac.py, reads) gives what is selected in Finder; "send this / this file / the selected file to Kabir"
sends it, "send these / them to Kabir" sends every selected file one after another; with several selected, "this" lists them to pick.
**The Finder badge** (the owner: "when i click on the specific file ... a small voice logo should come then i say send this to kabir
they should go"): `Sources/Badge.swift`. While Finder is in front, vdos asks Finder once a second what is selected; a small mic appears
just right of where the file was clicked (a non-activating floating panel, so Finder keeps the focus). Tap it and talk: "send this to
Kabir", or just "WhatsApp to Kabir" (said through the badge, an empty object is the selection). The badge shows what it will do ("Send
“image (2).pdf” from Downloads to Kabir on WhatsApp?") and **counts down 3 seconds** (Cancel / Send now), then sends and shows the
result; a list to pick from, or a step that needs a click, goes to the vdos window. "Gmail it to ..." answers that sending files by Gmail
is not set up yet. Checked in a dry run with a stand-in selection (VDOS_FAKE_SELECTION, never the owner's Finder): one file -> "send
this to kabir" and "whatsapp to kabir" both send image (2).pdf; two files -> "send these" sends both, "send this" lists them; Gmail ->
not yet. **Not yet tried live:** the badge itself (macOS asks once to let vdos control Finder), and a real send.

## "Send with vdos" in Finder's right-click menu (1 Dec 2026, the owner, on a screenshot of the menu: "the voice should come here")

`app/finder/` is a **Finder extension** (FinderSync, sandboxed, signed with vdos local signing, inside `vdos.app/Contents/PlugIns/
vdosFinder.appex`, built by build.sh) that adds **"Send with vdos (say who)"** with a mic icon to the menu you get by right-clicking files.
It only hands the files' paths to vdos through a link, `vdos://files?p=/path&p=/path` (vdos.app's URL scheme; the window group does not
open a new window for it). vdos shows its mic where the pointer is, already listening, for exactly those files; say just the person
("Kabir", "to Kabir", "WhatsApp Meera Rao", "share these with the team": through the mic, everything after the verb is who gets them),
and after the 3-second countdown (Cancel / Send now) the file goes; two or more right-clicked files all go. The brain takes the given
paths as "this" (`/hear` with `files`), not Finder's selection. Registered with `pluginkit -a` and turned on with `pluginkit -e use -i
ai.modell.vdos.finder` (System Settings > General > Login Items & Extensions > Finder turns it off). Names of two or three words are now
recognized after tell / message / WhatsApp, in any case ("tell meera rao the meeting moved to 5" -> Meera Rao, "The meeting moved to 5").
**Checked:** the extension builds, its signature and sandbox entitlement verify, pluginkit lists it turned on and Finder loads it (its
process runs); the vdos: link is registered; dry run with handed-over files (made up): "send this to kabir" -> image (2).pdf, "whatsapp
meera rao" -> to Meera Rao, two files -> both; messages and calls unchanged. **Live:** the item shows in Finder's right-click menu (the owner: "It shows"); a real send through it not yet seen.

## Decoding new tasks (1 Dec 2026, the owner: "now model should have everything it need to generalise from the code of mac now it should be able decode new tasks too")

A request names things the Mac can **read** and things it can **do**, and both are functions of mac.py. When a phrase in a request
names a reading ("my battery level", "the song that's playing", "the time", "how much disk space is left"), it becomes a step of its
own and its result goes into the next function. Nothing was taught: the readings and actions were already in mac.py; grammar says how
they join.

| said | plan (dry run, made-up contacts) |
|---|---|
| send my battery level to kabir | ① battery_status() → "Battery 100%, charged, on power" ② WhatsApp Kabir: that |
| send kabir the song that's playing | ① now_playing() → "Sayonara by Tipper https://open.spotify.com/…" ② WhatsApp Kabir: that |
| take a screenshot and send it to meera rao | ① screenshot() ② WhatsApp Meera Rao: the file it saves |
| copy my ip address | ① ip_address() ② copy it |
| say the time out loud | ① time_now() ② say_aloud(text = the time) |
| search the web for the song that's playing | ① now_playing() ② search_the_web(query = "Sayonara by Tipper"; the link is left out) |
| tell meera rao how much disk space is left | ① disk_space() ② WhatsApp Meera Rao: that |

How (Brain.java, "decoding new tasks"):
- **Grammar first** (`namesAThing`): a noun phrase or a what/how phrase can name a reading. A sentence ("my phone battery is dead"),
  words to a person ("what time are you coming"), something else's thing ("the time of the meeting", "the battery in the car") or a
  password or code stays a message, as said.
- **Then the map**: readings that need nothing, with meaning ≥ 0.43 (readings measured 0.47-0.88, messages up to 0.36). Model L + the
  map's meaning pick the best, keeping up to 3; one that cannot answer now (app closed, an error, "current track" instead of a song)
  passes to the next.
- **Split before picking**: "search the web for the song that's playing" is picked as "search the web for it", so the map finds the
  action, not the song.
- **Read before asking**: readings change nothing, so they run before the plan is shown; the plan and the spoken question carry the
  real value ("Send “Battery 100%, charged, on power” to Kabir on WhatsApp?"), and that value is what goes.
- **Passing on**: a send or copy gets the value as is; any other function gets it as one line without links.

mac.py changes: the readings now say short sentences (battery, volume, Wi-Fi, disk, memory, processor, uptime, macOS, time, dark mode)
instead of raw tool output; new `now_playing()` (Spotify or Music, only if already open); `screenshot()` saves a new file each time and
gives its path (`gives: file`). The app's own open/quit functions are offered only when the request says open/quit ("take a screenshot"
had been going to "quit Screenshot").

Measured (dry runs, made-up contacts Kabir / Meera Rao, nothing sent):
- The 0.43 line was set on 11 reading phrases + 14 messages. On 18 fresh reading phrases, 17 cleared it ("this song" did not). On 18
  fresh messages 3 cleared it ("the time of the meeting", "the wifi password", "the battery in the car died"); the grammar rules above
  were then written for those, so those 3 are no longer a clean test.
- The tasks used while building: 15/15 decoded and ran; 10/10 messages kept as said.
- 10 phrasings never used while building: 10/10 decoded right ("text kabir my memory usage", "copy how much disk space is left",
  "search the web for my macos version", "say my battery level out loud", "tell the team what song is playing", …). 8 messages kept
  as said (their map scores had been looked at before).
- Older flows checked again: file search and pick, Finder selection, calls, play, Meet + send, mute, find, screenshot alone, literal copy.

Fixed on the way: "say … out loud" is the Mac's voice ("say" sends only when it is to someone); "tell me …" asks vdos; "copy X" copies
X (or the reading X names); "ask / remind / let X know …" find the person right after the verb; a sentence that starts with send/tell
is decided by its verb even when the nets are unsure (the map had taken one over); a send to a saved person beats an old taught command
("ping google.com" stays a command); an apostrophe ("that's") is not a quotation mark.

Not yet: near-twin readings ("is spotify playing" still reads the player position); the Wi-Fi name is hidden by macOS without Location
access; a real screenshot needs Screen Recording for vdos; a value is read when the plan is made, not again at yes.

## Run

```
python3 scan.py                         # mac.py + inventory.json
/opt/homebrew/bin/python3 map.py        # map.json, map.npz, map-df.json
/opt/homebrew/bin/python3 serve.py      # http://127.0.0.1:8987
/opt/homebrew/bin/python3 test_map.py   # the 40-request score (test-map.json)
```
`mac.py`, the inventory and the map name this Mac's apps, Shortcuts and folders: keep them on this Mac.
