# vdos app (0.1): talk to your DOS

A Mac app in Liquid Glass. You talk (or type); the DOS answers in the window. Three layers, the owner's design:

- **Model L, the generalist:** answers a command straight away, from a few phrasings, less precisely.
- **All Nets, the perfectionists:** one set per command (8 gene All Nets and a reader of Model L's knowledge, from the eyes engine).
  They keep learning from every confirmed run. Once a command's All Nets have been right more often than Model L, they answer it; after
  5 right in a row (the law's 10 is one setting away), a safe command runs by itself.
- **Claude, the training wheels:** asked through the Claude CLI (`claude -p`, no API key) only when nothing it knows is close, or when
  you say "Not that". Claude picks a command, writes a new one (argv, checked by the brain, added only with a click), or answers.
  Whatever happens, Model L and the All Nets learn from it.

```
bash sign-setup.sh       # once: "vdos local signing", so macOS keeps vdos's permissions across rebuilds (see Signing)
bash build.sh            # builds build/vdos.app, the brain classes and the app's config
open build/vdos.app      # starts the brain (Java) and the teacher (Python) itself
claude auth login        # once, in Terminal: the teacher uses your Claude CLI sign-in
```

| part | file | what it does |
|---|---|---|
| app | `Sources/*.swift` | window, orb, on-device speech (`requiresOnDeviceRecognition`), spoken replies, starts and stops the rest |
| brain | `brain/Brain.java` | 127.0.0.1:8996 with a token; strand, Model L, All Nets, handover, risk rules, runner (argv only, no shell), saves after each lesson |
| sentence numbers | `embed/embed_minilm.py` | all-MiniLM-L6-v2 from the local cache, offline, 384 numbers, under 1 ms a sentence |
| teacher | `teacher/teacher.py` | 127.0.0.1:8997 with the same token; `claude -p` with no tools but web search, no session saved, a JSON schema; offline stand-in when the CLI cannot answer |
| command book | `commands.json` | 20 starting commands (copied to `~/.vdos/commands.json`, where new ones are added) |

State lives in `~/.vdos/` (token, brain, lessons, logs; `events.log` lists every request, confirm and "wrong" the brain received, with the time). Delete `eyes.bin` and `brain.json` to start learning again from the book.

## Measured (1 Dec 2026)

- Which sentence numbers: on the book's 80 phrasings, a phrasing's nearest neighbour was the same command 28.7% of the time with Apple's
  built-in sentence embedding, 72.5% with MiniLM and 75.0% with bge-base. MiniLM also kept unrelated questions furthest away (best
  cosine 0.24 against 0.61 for the same command), so it was chosen.
- First start, MiniLM: Model L and the All Nets named 32 of 60 phrasings right before ever being taught them (Apple's numbers: 11 of 60).
  The "nothing close" line (tau 0.322) keeps 56 of 60 phrasings of known commands and sends 9 of 10 unrelated questions to the teacher.
- End to end, typed: "how is my battery doing" -> battery, "is there enough space on my disk" -> disk space, "what did I change" ->
  git status (run, learned, All Nets 1 of 5). "open notes" was guessed wrong (disk space, just above the line): that is what "Not that"
  and the teacher are for.

## Commands with a slot: songs (1 Dec 2026)

When a request has a variable part, Claude writes the command with `{text}` where it goes, says what the value was, and gives phrasings
with `{text}` in its place. The brain learns the words around the slot (the frame) from those, strips them (and filler such as "can you")
from both ends of a new request, and fills in the rest. Words around the slot keep joining the frame whenever Claude names a slot.

Test on a copy of the brain (`--state <copy> --dry-run 1`, nothing ran): "play veera veera on spotify" -> Model L guessed wrong, "Not that",
Claude wrote **play on spotify** = `open spotify:search:{text}` with 5 phrasings. Then 10 new songs: 10 of 10 got the Spotify command;
Claude was needed once more (the first new song), the other 9 were answered by Model L and the All Nets, which then counted it perfected
(it runs by itself). Song names came out clean, e.g. "can you play believer by imagine dragons" -> `spotify:search:believer+by+imagine+dragons`.
Controls (time, what changed, battery) kept their own commands. Spotify opens on the song's search results; playing the top result by
itself would need a Spotify developer key.

## Auto-play (1 Dec 2026)

Spotify commands use vdos's own fixed action, `vdos:spotify-play {text}` (Claude is told to use it; your two taught Spotify commands were
upgraded, the old book is in `~/.vdos/commands.before-autoplay.json`). macOS asked once to let vdos control Spotify. Finding the song:

1. **Spotify's own search**, with a key in `~/.vdos/spotify.json`. Measured: the key gets a token, but search answers 403 "Active premium
   subscription required for the owner of the app", so on a free account vdos skips it for 6 hours at a time.
2. **Free lookup:** Apple's song search (country IN) names the track and ListenBrainz gives its Spotify link. Kept only if every word of
   the title was said and every word said is in the title or artist, so a near miss opens the search instead of a wrong song.
3. Otherwise Spotify opens on the search (one tap), and vdos says it could not find the exact song.

Dry run on 9 songs: 6 would play (kesariya, believer, naatu naatu, saami saami, shape of you, blinding lights: Apple's top result there is
the remix with Rosalía), 3 open the search (ve ravi, veera veera, tum hi ho; without the title check two of them would have played the wrong
song). Live: "play kesariya on spotify" -> Model L picked the Spotify command, Run -> "Playing Kesariya by Pritam, Arijit Singh & Amitabh
Bhattacharya". The song text is cleaned and URL-encoded, and only a checked `spotify:track:` link reaches the one fixed AppleScript line.
Song names go to Apple's search and ListenBrainz (and to Spotify's search if it is ever enabled).

## Google Meet + WhatsApp (1 Dec 2026)

vdos's own actions: `vdos:meet-new` (opens meet.google.com/new in Chrome, reads the new link from Chrome's address bar, copies it),
`vdos:meet-share {names}` (that, then WhatsApp), `vdos:whatsapp {names}` (the last link), `vdos:whatsapp-next`, `vdos:save-contact {name number}`.
For each person, WhatsApp Web opens in Chrome with "Join my Google Meet: <link>" already typed; **vdos never presses Send, you do**, one
person at a time ("next" for the following one). Numbers come from `~/.vdos/contacts.json` (people and groups; "my contacts" = the group
`default`), then from the Mac's Contacts through `vdos-contacts` (local; macOS asks once). The people are the words after the last "to" or
"with". Messages-to-people actions are confirm level: a click in vdos, then Send in WhatsApp.

Dry run on a copy (made-up numbers 9000000001-4, nothing opened or sent): "create a google meet and send the link to vishwak on whatsapp" ->
the Spotify command's All Nets guessed it (they had become over-eager), "Not that", Claude wrote **share meet on whatsapp** =
`vdos:meet-share {text}`. Then 5 of 5 new phrasings went to it without Claude ("make a new google meet and share it with dharini", "create
a meeting and whatsapp the link to ravi and sita" -> Ravi, then "next" for Sita, "... to my team", "... to my contacts", "start a video
call link and send it to sita"); Spotify and the clock kept their commands. Needs: Chrome signed in to Google and to WhatsApp Web.

### Auto-send (1 Dec 2026, the owner's choice)

`~/.vdos/settings.json` `{"whatsapp_autosend": true}`: after you click Run, vdos waits for WhatsApp Web to open the chat (the address bar
leaves `/send`), brings Chrome forward, checks WhatsApp is the open tab and Chrome is in front, and presses Return (System Events key code 36);
several people go one after another. It needs vdos allowed under Privacy & Security: Automation (Chrome, System Events) and Accessibility.
Without a known number there is no chat to send in: WhatsApp Web opens with the message on the clipboard, and typing the number once fixes
it for good. Set the setting to false to go back to pressing Enter yourself. Checked only in a dry run (made-up numbers); not sent for real.

## Grammar, not static tasks (1 Dec 2026, the owner: "i want it generalising grammar not static tasks")

A request is split into clauses at "and" / "then" / "," when an action word follows (so "to ravi and priya" stays one clause). Each clause
is read by its own brain (Model L + All Nets, the eyes engine) whose names are building blocks, not whole tasks: **meet, copy, send, play**,
and `cmd:<name>` for every plain command in the book; a memory of every lesson's sentence numbers (the owner's Live Vector Space idea)
recalls a clause seen almost word for word (cosine >= 0.86). One argument grammar serves every sentence: the people follow the last
"to"/"with" or come right after tell/ask/remind/message when they are known contacts; the message sits between the verb and "to"; "it",
"that", "the link" is what the step before made (a meeting link, a song's Spotify link, a command's output). The offer shows the plan
(e.g. "① new Google Meet ② copy the link ③ WhatsApp Rohan: the meeting link"); Run carries out the steps in order, and every clause becomes
a lesson for its block. Claude is asked only about a clause no block fits; "Not that" sends each clause back to Claude.

Dry run on a fresh copy (made-up numbers): 18 of 18 sentences gave the right plan with no teaching and no Claude, including combinations
never taught as tasks: "send hi to manavmenon", "tell ravi i am running late", "play kesariya and send it to rohan" (sends the song's link),
"check my battery and send it to ravi" (sends the result), "send good morning to rohan and play shape of you", "create a google meet and
send the link to karthik and then play believer", "make a meet and tell sita to join", "send happy diwali to priya and karthik".
Before the memory was added, 11 of 13: "what time is it" and "play shape of you" were read as messages.

### Any message, and learning only from what worked (1 Dec 2026)

Live, "Send I love you to Nila" and "Say hello to Nila" went to an old command "open whatsapp" (`open -a WhatsApp`, taught by Claude
from "Did Nila reply"; no WhatsApp app on this Mac), and every Run taught that wrong pairing although the run failed. Now a step that fails
is never a lesson (grammar and whole-task paths); "open whatsapp" is `vdos:whatsapp-open` (brings the one WhatsApp Web tab forward);
`/gram-forget` removed its 5 remembered and 5 rehearsed wrong lessons and `/gram-teach` added real phrasings; saved names lose "whats app".
Dry run on a copy: 10 of 10 free-form messages exact ("send how ru to nila" -> WhatsApp Nila: "How ru", "send I love you to nila",
"tell nila i will call you later", "send ok see you tomorrow to nila", "send hi to nila and rohan", ...), plus the meeting, time and
song controls; "open whatsapp" fixed after teaching it its own phrasings.

### Replies: report, then reply or no reply (1 Dec 2026)

`bridge/` is a private Chrome extension ("vdos bridge", fixed id via the manifest `key`; vdos reads the id from `~/.vdos/bridge.json` and
accepts `/wa-*` calls only with that extension's Origin). In WhatsApp Web it looks at the chat list every 4 s, only for unread chats of
people vdos messaged in the last 24 h, and passes the chat name and last message to vdos. vdos then shows a Mac notification and says
"<name> replied: <text>. Reply or no reply?". "reply <words>" or "reply to <name> <words>" sends through the usual send path (auto-send
setting applies); "reply" alone asks what to say; "no reply" dismisses it; "any replies?" lists the new ones. Replies stay in memory
(never on disk, never sent to Claude); the log keeps "reply from <name>" and, once a minute, counts of what the bridge sees.
Checked with a simulated bridge on a dry-run copy (watch list, 403 for other origins, duplicates ignored, unwatched chats ignored,
reply / no reply / reply-then-words / any replies).
Install: chrome://extensions, Developer mode, Load unpacked, `lab/work-vdos/app/bridge`.

**Live, 1 Dec 2026 11:36:22:** the bridge caught Nila's real reply from the chat list's unread row ("reply from Nila"). His
chat shows as his number on the owner's phone, so the bridge (0.1.3) matches by number as well as by name, and vdos keeps who it messaged
(name, number, time; never what) in `~/.vdos/recent-sends.json` so the watch list survives a restart. Nobody heard the announcement:
the Mac's sound was muted, and `osascript`'s notification needs Script Editor's notification permission, which was never given.

**So the reply now comes into the vdos window itself:** a green card, "Nila replied", with the message and **Reply** / **No reply**
buttons (Reply opens a box: type, Return or Send). The app says "<name> replied: <text>. Reply or no reply?" in its own voice and, if
vdos is in front, opens the mic once for the answer ("no reply", "reply" then the words, or "reply <words>"; anything else that the
mic hears by itself is ignored, not run). If vdos is not in front, its Dock icon bounces and it posts a notification as vdos (macOS
asks once). The brain speaks by itself only when the app is not open. `/state` carries today's replies to the app (this Mac, behind
the token); `/reply {id, text | dismiss}` answers one. The log never keeps a reply's text, theirs or yours (`/wa-incoming`, `/reply`
and spoken "reply ..." are logged as "(text not kept)"); one earlier log line that had kept a reply was cleaned. The bridge's
15-second health line is logged only when its counts change. Checked: 20/20 in a dry run with a made-up person (+91 90000 00001):
number matching, duplicates, strangers ignored, `/state`, any replies, No reply, empty reply refused, Reply sends, voice reply, the
log keeps who but not what (`ReplyTest`, kept outside the repo). **Live, 11:49:** after a WhatsApp Web refresh the bridge passed Nila's
still-unread reply again and the card showed; the owner answered from the card at 11:49:29 (the send path ran, 1 named, 0 without a
number); the copy the bridge saw again 4 s later, when WhatsApp reloaded, was ignored as already seen. vdos did not press Send that time
(last press 11:25): rebuilding the app gives it a new ad-hoc signature, so macOS no longer counts its earlier Accessibility and
Automation permissions.

## Signing: permissions that survive rebuilds (1 Dec 2026)

macOS remembers an app's permissions (microphone, speech recognition, Automation of Chrome / System Events / Spotify, Accessibility for
pressing Send, Contacts) by the app's signature requirement. An ad-hoc signature's requirement is the build's own hash, so every rebuild
looked like a new app and lost them. `sign-setup.sh` (once) makes **vdos local signing**, a self-signed code-signing certificate
(RSA 2048, 10 years) in its own keychain, `~/.vdos/signing.keychain-db`, with a random password in `~/.vdos/signing.pass` (mode 600).
The login keychain and the trust settings are not touched, and no password was asked. `build.sh` signs the app and its contacts helper with it
(codesign finds an identity only in a keychain on the search list, so the vdos keychain goes on the list for the two signatures and
the list is put back; without the keychain it falls back to ad-hoc). The requirement is now
`identifier "ai.modell.vdos" and certificate leaf = H"018802ee…"`: checked on two different builds (code hashes 1d2f9ecb… and
7b0d2119…), same requirement, so permissions given once now carry over. After switching, permissions are given one last time:
microphone and speech at launch; Accessibility by removing the old vdos entry and adding `build/vdos.app`; Automation and Contacts
when first used. The certificate is untrusted by design (`CSSMERR_TP_NOT_TRUSTED`): codesign and macOS's permission checks do not need trust.

**Checked live (12:04, two signed rebuilds later, nothing granted again):** the app now writes what macOS lets it do to
`~/.vdos/permissions.json` and shows it in the sidebar ("Mac permissions"; a red chip opens its System Settings page). On build
`dd2c993e…` (after `1d2f9ecb…` and `f6839fa4…`): microphone on, speech on, Chrome on, System Events on, so those survived the rebuilds.
Accessibility ("Press keys") was off: the list kept the vdos entry from the unsigned builds, which looks switched on but matches none
of them; it has to be removed with − and added again once. Notifications: off (declined); Contacts: macOS has not asked yet; Spotify:
not running, so not checked. First version of this check hung: `AEDeterminePermissionToAutomateTarget` blocked (asked about an app
that was not running) and, being awaited before the brain loop, kept the app from polling, so no reply cards (one reply, at 12:04, was
missed that way). Now it asks only about running apps, gives up after 2 s, runs beside the loop, and asks about apps only at start.

## Calls, and Send pressed inside WhatsApp Web (1 Dec 2026)

The owner: "it should be call like call" (real WhatsApp calls), then "it should send auto sends messges full acess". WhatsApp Web has
voice and video calls in the browser since July 2026, so no app is needed. **"call manav menon"** (also "give X a call", "ring X",
"phone X", "make a whatsapp call to X", "video call X", "X ko call karo") is a new building block, `call`: the plan shows
"WhatsApp call to Manav Menon", Run opens his chat in the one WhatsApp tab, and the **bridge presses the call button** (voice, or video
when said). **Auto-send now goes the same way:** the bridge presses WhatsApp's own Send button inside the page, after checking that the
right chat is open and the message vdos typed is in the box, and that the box empties after; so it needs no Accessibility permission and
Chrome need not be in front. System Events (Accessibility) is tried only when the bridge never took the job (not installed or an old
version), so nothing is ever pressed twice. How: the brain holds one job at a time (`/wa-job`, asked by the bridge every 1.5 s, lives
40 s; `/wa-job-done` brings the report: ok and how, or why not, with button names only, never chat text); bridge 0.2.0.
**Grammar:** the nets alone mixed calls and messages (the word "call" is in both "call Kabir" and "text Kabir call me"), so the clause's
head verb decides between the two (send/tell/text/message/whatsapp... = message; call/ring/phone/dial, "give X a call", "make a call to
X", "X ko call karo" = call); everything else is still the nets, and every call that works is learned, so Model L soon picks calls by
itself (after one dry-run call it did). Example sentences added since a grammar was made are learned once (`grammar-seeds.json`).
**Checked (made-up people, nothing called or sent):** dry-run brain on a copy of the real grammar: 14/14 call phrasings are calls,
5/5 messages that mention calling stay messages, meet / send / meet+send / play / "set up a video call" (Meet) unchanged, three call
plans run to the dry-run end; `CallTest` 24/24 (phrasing, unknown person, one call at a time, the job handshake: taken, never taken =
no late press, taken but unfinished, 40 s expiry, log keeps no numbers); the bridge on a stand-in WhatsApp page
(`bridge/test/harness.html`, launch config `bridge-harness`) 9/9: Send pressed once with the typed message there, chat titled by
number, emoji-only message, Voice call (not Video), Video call, a Call menu, no call button (reports button names only), wrong chat
open (never presses), a different draft in the box (never presses). **Not yet seen on the real WhatsApp Web page** (its button names
are a guess until the first live try; a miss reports the header's button names so they can be fixed).

**A spoken yes is enough for messages and calls** (the owner: "Spoken yes is fine"). vdos asks the plan out loud ("Call Manav Menon on
WhatsApp?", "Send “Hi” to Meera Rao on WhatsApp?", "Make a new Google Meet, then send the meeting link to Kabir on WhatsApp?"), and when
vdos is in front it opens the mic once for the answer: yes (also "send it", "call him", "haan", "avunu"...) runs it, no is "Not that",
and anything else it hears is not taken as a new request. Other confirm-level steps (a shell command such as running the tests, a new
command from the teacher) still need a click. After a run vdos says "Done." (quiet while a call starts) or the first sentence of what
went wrong. Checked on the dry-run brain: calls, messages, Meet + message and play take a spoken yes; "run the tests" still needs a
click. Rebuilt (app `fa4f4f48…`): microphone, speech and Chrome stayed allowed, a third rebuild with no new grant.

**Live, 12:26 (the owner: "Call started"):** "WhatsApp call to Tara" -> Run -> the bridge found WhatsApp Web's real call button on the
first try and saw the call screen come up ("bridge job: done (pressed the call button (the call screen is up))"); the call step was
learned. The try before (12:23) did not start because the bridge had not been reloaded yet, and vdos said exactly that. Not yet seen
live: a message sent by the bridge, and the spoken yes (that build came up just after the call).

**12:30, a message stopped at the typed box** ("Hello" typed, Send not pressed). The bridge said why: "the chat did not open". The
contact is saved on the owner's phone under another name than vdos's, and WhatsApp shows no number for saved contacts, so the bridge
could not be sure it was the right chat, and it never presses when unsure (it had found WhatsApp's "Send" button). Bridge 0.2.1 checks,
in order: the number inside the chat's message ids (`true_/false_<number>@c.us_…`) settles it; else the name or number in the title;
else "the first chat opened after vdos's own link loaded the page, within 15 s of the job" (and for a message, the box must hold vdos's
exact words). The bridge now gives up after 20 s and vdos waits 30-32 s, so the bridge's own reason reaches vdos; a message vdos could
not send now says "I couldn't press Send for <name>" (exit 1, no "Done.", nothing learned) instead of "Done.". Stand-in page: 9/9 as
before plus 5/5 new (fresh page + other name: Send pressed; same for a call; page not loaded for the job + other name: never pressed;
number in the message ids matches: pressed even late; name matches but the ids say another number: never pressed).

**Live, after reloading bridge 0.2.1 (the owner: "It sent"):** the same message went by itself: the bridge confirmed the chat and pressed WhatsApp's Send; no Accessibility permission involved.

**Files into WhatsApp, bridge 0.4.1 (1 Dec 2026).** The owner's first real file send ("send this file to anu", a PDF) ended in
WhatsApp's own "1 file you tried adding is not supported": when the bridge did not find WhatsApp's Document box it used the first file
box on the page (Audio, or Photos & videos), and then pressed some other button named Send and reported success. Now the bridge picks the
Document box by what it accepts (`*`), a photo or video goes into Photos & videos, it presses only a Send that appeared with WhatsApp's
preview of this file, and if WhatsApp refuses it drops the file onto the chat as dragging it in from Finder does. The stand-in page
(bridge/test/harness.html?files=1) now behaves like real WhatsApp (refusal toast, a stray Send in the chat list): the old bridge fails 6
of 7 there, the new one passes 7/7; messages and calls 9/9, fresh pages 5/5. A failed job leaves the bridge's notes in
~/.vdos/bridge-diag.json (what the file boxes accept, the menu's words; never names or numbers). Needs a reload of the extension and
WhatsApp Web. LIVE 14:52, 1 Dec: after the reload, the same Finder send went through (the owner: "It sent"); no bridge failure noted.

**A reply never talks over a plan (1 Dec 2026, the owner: "send and nila is coming with the prompt").** Nila's reply arrived while
vdos was asking "Send “Hi” to Manav Menon on WhatsApp?"; the app announced it at once, cutting the question off, so both prompts came
together and a "yes" could land on the wrong one. Now the brain holds a new reply back from the app while a request is being worked
out or a plan waits for a yes (made in the last 90 s), and for 3 s after; then the card and "X replied … Reply or no reply?" come on
their own. Dry run: a reply with nothing on screen shows at once; one during "Send “Hi” to Meera Rao?" is held, then shows 3 s after
the yes; a plan left unanswered holds it for 90 s at most. Replies still live only in memory, so a restart of vdos clears unanswered
ones (they stay in WhatsApp).

**"Hey dos" from any app (1 Dec 2026, the owner: "one cmd to start it hey dos").** vdos waits for "hey dos" with Apple's speech
recognizer on this Mac only (`requiresOnDeviceRecognition`; if the Mac cannot recognise on the device, it does not wait at all). The
words are looked at only for the phrase and dropped; what follows it is the request ("hey dos, send my battery level to Kabir"), or,
after "hey dos" alone, vdos plays a soft tick and listens up to 6 s. Its own voice never wakes it (ignored while vdos speaks); after a
"hey dos" request from another app, vdos still listens once for yes or no. The ear button beside the speaker turns it off (kept in the
app's defaults); ~/.vdos/listener.json says what the mic is doing, never any words. The phrase as the recognizer may write it: hey/hi/
ok + dos, doss, dose, das, vdos, v dos, vidos; "hey does", "hey boss", "a dose of" do not wake it (23/23 written cases). The orange mic
dot stays on while it waits. Start everything with one command: `open ~/aiml/lab/work-vdos/app/build/vdos.app`.
Tested the same day: vdos's own recognizer read "hey dos, what time is it" from sound files (no mic; a file put at
~/.vdos/wake-test.aiff is read and the result written to ~/.vdos/wake-test.json): with the "hey dos" hint, 4 of 4 voices (one
American, three Indian English) gave "Hey dos what time is it" -> request "what time is it"; without the hint the Indian English voice
gave "He does what time is it", so the hint stays. In quiet, noisy copies one more voice was caught only through the recognizer's
second guess, so all its top guesses are checked; "hey does/those …" counts only when a request word follows (31/31 written cases).
At very low volume under noise the short phrase is lost. The waiting run is replaced without stopping the mic, with the last 1.5 s of
sound given to the next run (the first version stopped the mic between runs, every 15-35 s). The Mac's own speaker at volume 25 reached
the mic too faintly to wake it (peak level 0.014-0.043 against 0.015 for a quiet room); a real voice was not yet tried.
~/.vdos/listener-live.json shows the mic level and how many speech results the current run got (never words).
First real try (the owner): "Nothing happened". The status file showed a request run ending with no words: vdos had most likely
woken on one of the recognizer's other guesses, and the request text was then looked for after the phrase in the best guess, where it
was not, so nothing was sent. Now "hey dos" plays a chime, shows a "Listening…" strip at the top of the screen (it never takes the
focus) and starts a fresh request run, the same as tapping the orb, given the last 1.5 s of sound so a request said in the same breath
is kept; the phrase or its end is cut off the front (9/9 written cases, "hey dos does my Mac have updates" keeps "does").
~/.vdos/listener.json now counts wakes and says how the last one ended ("and a request" / "then no request").
LIVE 15:40, 1 Dec 2026: the owner's own voice woke it ("It worked"): wakes 1, "heard hey dos and a request", the request "Open Spotify" went to the brain and was confirmed with a yes.
Then "dos is too quickly stopping" and "its not taking input after hey dos": three causes, found one by one. (1) The end-of-speech
timer (1.3 s) started on the replayed "hey dos" itself, so a natural pause after it ended the request: now the timer starts only on
request words, there are 8 s to begin, and 1.8 s of quiet ends it. (2) The replayed sound came out as junk ("No"), which was sent, and
the next "hey dos" landed in its yes/no question as a "no": now, after a pause, the request run hears only what comes after the chime;
said in one breath, the same run goes on; and "hey dos ..." into an open yes/no mic is a new request. (3) The real one: a last result
that came back empty after vdos stopped listening wiped the words already heard, so nothing was sent ("heard hey dos, then no
request"). Found with a record of every request after "hey dos" (~/.vdos/listener-wakes.json: how it began, runs, results, results
with words, recognizer error codes, how it ended, seconds, number of request words; never the words) and a test switch
(~/.vdos/wake-sim acts as if "hey dos" was heard). Same test before and after the fix: 5 results with words and 0 words sent; then
"What time is it" (4 words) sent to the brain.
LIVE 16:04-16:08, 1 Dec 2026 (the owner: "It worked"): 4 requests after "hey dos" in a row, each with a pause after the phrase, all sent (7, 2, 2 and 2 words; one recognizer run each, no errors), e.g. "Close terminal" and "Open YouTube", each confirmed with a yes.

**The simple window (1 Dec 2026, the owner: "make ui apple level simple blank just 1 big mac transforming into what we ask like in
transformers transition").** The window is now blank (white, or black in dark mode) with one big Mac in the middle, one line of words
under it, and Yes / No only while vdos waits for one (Reply / No reply for a reply; the file list when it asks which one). Click the Mac
to talk, or say "hey dos". The Mac is 14 pieces (`Sources/Morph.swift`); every form uses the same 14, so a change of form sends the
pieces flying apart, flipping in 3-D, and snapping one after another into the new shape. Forms: the Mac, a phone (calls), a message
bubble (sends), a music note (play, the song on), a clock (showing the real time, ticking), a battery (showing the charge it read), a
camera (screenshot), a document (files, copy), a video camera (Meet), a magnifier (web search), a speaker (say out loud, volume, mute),
a moon (dark mode), a lock, an app window (open or quit an app), a bell (notifications). A plan of several steps turns into each step
in turn ("send my battery level to Kabir": battery, then message); the brain now sends each step's building block or mac.py function
(`steps`). The old dashboard is one click away (top right). Seen on screen: the clock with the real time under "Tuesday 01 December
2026, 16:27", the idle MacBook (aluminium, notch, wallpaper light), "Battery?" with Yes / No; first try kept the Mac while vdos listened
for the yes, fixed (a yes/no keeps the asked-for form; the Mac comes back for a new request).

## Not yet

- No voice lock: anyone in the room can talk to it. The owner check (the voice law) comes next; until then new commands need a click.
- The teacher needs the Claude CLI signed in (`claude auth login`); until then the offline stand-in answers and says so.
- The window was built and started; the microphone path needs your permission the first time.
