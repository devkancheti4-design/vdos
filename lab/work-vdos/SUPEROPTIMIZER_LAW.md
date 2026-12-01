# vdos: the Owner's Voice Law

A prompt for the superoptimizer: paste everything under the line. Model L and the All Net stay private, and the teacher (Claude) is ours to
plug in. The superoptimizer builds against their three slots (`vd_memory`, `vd_learner`, `vd_teacher`) with stand-ins of its own, and we
drop the real ones in afterwards, the same way the voice-law weights stay private.

---

Write `vdos`: a personal DOS for developers that lives on one laptop and starts only for one voice, its owner's. Think of a voice
assistant's wake phrase ("Hey Siri"), but it wakes for one person: anyone else, or a clone of the owner, gets no answer at all, and a
recording of the owner may wake it but can never open it. It starts with the laptop (macOS on Apple Silicon first, Linux second) as a
full-screen text shell with its own lock, separate from the operating system's lock. Locked, it is asleep: it shows only its lock face and
listens for nothing but the owner's wake phrase. The wake phrase brings up a live challenge, and the owner's answer opens it. Open, the
owner runs the developer day by speaking: open a project, run the tests, build, show what changed, start a routine, lock. While its
learners are young, a teacher (Claude) does the tasks they do not know yet, such as a web search, and they learn each one by watching. A
task they have learned runs without the teacher, offline and free: the training wheels come off one task at a time. vdos also reads the
machine itself, because an operating system is nothing but numbers and rules: the time, the last commands, test results, files changed,
battery and disk go through the same memory, so the learners learn when to do what, and what usually comes next.

## The Owner's Voice Law

Every design choice follows these rules. A change that breaks one is wrong even if a mark improves.

1. **One voice wakes it and commands it.** Every utterance, the wake phrase included, is first proven to be the owner's. Anything that
   measures less like the owner than our own best clone of the owner is not the owner: it is ignored, logged, and counts towards a lock.
2. **Never study the attacker.** vdos learns only from the owner's real voice and from our own clones of the owner. It is never trained on
   other people's or other engines' fakes, so a new cloning engine is caught on its first day.
3. **The memory does not move.** A frozen generalist memory (our "Model L") hears every utterance and reads the system's own numbers, since
   an operating system is numbers and rules, and gives knowledge from both. It is never retrained on the laptop. It generalises: new
   phrases, new rooms, new microphones, a hoarse morning, a new situation on the machine.
4. **The learners keep learning.** A tiny online learner (our "All Net": 8 inputs, one answer between 0 and 1, learns one example at a
   time) is given to each command, each challenge word and each part of the owner check. A new command adds new learners. Teaching one
   never changes another, so nothing is forgotten and nothing crowds.
5. **The learners decide; the memory informs.** Every final call (owner or not, which command, locked or not) is made by learners. The
   memory's knowledge is their input, never the verdict. The one exception: a task the learners do not know yet is done the teacher's way
   while they learn it (rule 10). Owner and lock calls are never the teacher's.
6. **Live, not recorded.** Waking is not opening. The owner's wake phrase only brings up a fresh challenge: random words the owner taught,
   shown on screen, spoken now, and only the challenge opens vdos. A recording of the owner can wake it but cannot open it. A clone fed
   the challenge in real time falls under rule 1.
7. **Locked is the default.** vdos starts locked with the laptop, and locks when told to, when no owner speech is heard for the idle time,
   when a different voice addresses it, when the screen sleeps or the lid closes, and after failed checks. Locked, it is asleep: it listens
   only for the wake phrase, holds no more than the last 2 s of sound in memory, and gives a voice that fails no answer at all, so no one
   learns how close they came. It opens only by rules 1 and 6, or by the offline recovery key.
8. **Words run only through the command book.** Speech selects one taught command, or nothing. It never becomes shell text. Risky
   commands are shown first and need a spoken confirmation with a fresh challenge word; some are never run by voice at all.
9. **One laptop, and your voice never leaves it.** vdos runs only on the laptop it was enrolled on: its store is sealed by that laptop's own
   secure hardware, so a copy starts nowhere else. Audio, voice models, learners and logs stay local, and the listening path contains no
   network code. The only thing that ever leaves is the text of a task the owner gave the teacher (rule 10). Voice data is biometric and
   belongs to the owner.
10. **Training wheels come off.** Until the learners know a task, a teacher does it: Claude, asked only while vdos is open, only for a task
    the owner gave, within a monthly spend the owner set. Each time the teacher does a task, the learners watch and learn it. When a
    task's learners have agreed with the teacher enough times in a row, the task graduates: vdos runs it alone, offline, and stops paying
    for it. A "wrong" from the owner sends it back. The teacher proposes and the command book decides (rule 8), so nothing the teacher
    reads or says can run on its own.
11. **vdos guards vdos.** Its lock protects the vdos shell, its sessions, its routines and its vault, not the whole computer. It says so
    plainly, in the documents and on first run.

## Why it can work (measured by us)

- **The voice law** (public: github.com/devkancheti4-design/voice-law). For one person, with the bar set by our own generator's closest
  clone, an ElevenLabs instant clone at 100% similarity was caught in 97 of 97 pieces of 3.5 s and 32 of 32 stretches of about 10 s, as
  recorded and through a simulated call. The real voice was wrongly flagged 0 of 11 times at about 10 s (1 of 40 at 3.5 s). The detector
  had never heard an ElevenLabs clip. The whole check runs at 27.9 ms per second of sound on one core.
- **The memory generalises.** On real photos of 30 objects, the frozen memory alone recognised them from angles it was never taught 80.6%
  of the time.
- **The memory is good at numbers, and it computes.** On number rules learned from 100 examples and judged only on unseen cases, a plain
  reader got 7% of them to a score of 0.95 or better; reading the memory's knowledge, 85%. Given noisy bits and read by a straight-line
  reader, the memory computed all 8 logic gates (including XOR, parity and the multiplexer, which no straight line can), 65,534 of all
  65,536 8-bit sums, and Rule 110, a universal computer (Cook 2004), over 1,000 cells for 1,000 generations with 0 wrong updates from
  random rows; in all, 5 wrong in 3,048,576 noisy gate answers.
- **One learner per thing does not crowd.** With one shared deciding learner, the right answer fell to 25.6% at 100 things. With one per
  thing it was 51.9%, and the oldest and newest things scored alike: nothing forgotten.
- **"Nothing" without studying the unknown.** Measuring each input against the memory's own lessons rejected 93.7% of things never taught,
  while keeping 91% of right answers.
- **Small and fast is possible.** Our libshield front end runs at 7.4 ms per second of sound on one core: under 1% of a core, cheap
  enough to listen all day.
- **Teach once, run forever.** In our self-healing work Claude wrote a 16-function drone-dispatch service once. Tiny rule cells learned
  12 of its functions by watching 2,000 calls, then caught and healed 167 of 167 planted bugs with 0 false alarms in 240,000 calls, and
  needed no more tokens. The same check ran on a $4 microcontroller and agreed with the Mac on 323,500 of 323,500 decisions.

## How the parts connect

```
microphone ─► front end (16 kHz, frames, speech presence) ─► utterance

locked:  utterance ─► wake spotter (the wake phrase's own learners) ─► owner check on the wake phrase
                   ─► challenge: 3 random taught words, spoken now, each owner-checked ─► open
open:    utterance ─► owner check: identity score against the bar from our clone
                   ─► strand: 8 genes x 8 numbers ─► memory (8 looks) ─► knowledge
                   ─► learners per command, per challenge word, "nothing" ─► one judge per command
                   ─► decision ─► lock manager | command runner (argv, never a shell) ─► text screen
system:  time, last commands, exit codes, tests, files changed, battery, disk ─► system strand (8 x 8)
                   ─► memory (8 looks) ─► knowledge ─► "now" and "next" learners per command ─► an offer, or a
                      graduated safe command that starts by itself
teacher: a request no command knows, as text ─► teacher (Claude) ─► a command, a new recipe or an answer
                   ─► the command book (rule 8) ─► run, and that command's learners learn the utterance
                   ─► after enough agreements in a row the command graduates: no teacher, offline, free
```

## Conventions

- C11 with no dependencies beyond the operating system: macOS CoreAudio / AudioToolbox for capture in a thin platform file, ALSA on Linux.
  Re-entrant, deterministic, no allocation in per-frame loops. Build with -ffp-contract=off and no fast-math; arm64 and x86-64 builds
  give bit-identical outputs.
- Audio: mono float32, resampled to 16,000 samples a second inside. Frames of 25 ms every 10 ms. Utterances are found by speech presence
  with 300 ms of hang-over. One decision per utterance, and for long speech one per 1 s window every 0.5 s.
- Start: a login item opens a terminal window running vdos, full screen and locked, as soon as the owner logs in to the laptop (a
  LaunchAgent on macOS, a systemd user unit on Linux).
- The screen: ANSI text, 80 x 25 or the terminal's size, a DOS look (black and blue, a `C:\DEV>` style prompt). Open, a status line shows
  the owner confidence, a listening light, the last command, the next-step offer and the training-wheels gauge (the share of this week's
  requests that needed the teacher, and the month's teacher spend against its cap). Locked, the lock face shows the time and a listening
  light that never changes with who is speaking, and nothing else. No GUI toolkit.
- Text: a request for the teacher, or a `{text}` slot, comes from typing or, where the platform allows it, from the system's own on-device
  dictation. Audio never leaves the laptop.
- Speech out (optional): answers appear on screen, and are also spoken if the owner turns it on, with the operating system's own offline
  voice. Nothing is spoken while locked.
- Keyboard: `off`, `text` (default: keys may type free text into a field a voice command opened, but never run a command) or `full`.
- Every learner is a `vd_learner`, every memory call goes through `vd_memory` and every teacher call through `vd_teacher` (see the
  slots). No learner is ever shared by two commands.

## Modules (C signatures are a suggestion; keep the semantics)

1. **Front end.** `vd_audio_open/read/close`, `vd_front_new/push/pull`: the resampler, frames, and speech presence that holds up against
   keyboard clicks, fans and music; utterance start and end.
2. **Strand.** `int vd_strand(const vd_utt *u, float strand[64])`: a fixed projection (never learned) of each utterance to 8 genes of 8
   numbers in [-1, 1]: the spectral envelope (mel-cepstrum summary), pitch level and movement, energy and rhythm (syllable rate), formant
   positions, the modulation spectrum, voicing, spectral tilt, and the utterance's shape in time. The memory reads it gene by gene.
3. **Owner check (the voice law).** `vd_enrol(owner_wavs, clone_wavs, vd_owner *o)` and
   `int vd_owner_score(const vd_utt *u, const vd_owner *o, double *score, double *bar)`. An identity model on mel-cepstrum 1-24 and deltas
   with each utterance's mean removed, so the microphone cannot decide: a Gaussian mixture against a background model, or something better
   and original. The bar is the highest score our clone's pieces reach at the same decision length (a percentile can be configured). The
   owner must score above the bar. Evidence builds over the utterance; a level far below the bar marks "someone else".
4. **Commands.** `vd_teach(command, const vd_utt *u)` and `int vd_hear(const vd_utt *u, vd_heard *h)`. Each command in the command book
   gets its own learners (one per gene and a judge), fed by the genes and by the memory's knowledge. A hidden "nothing" class learns from
   the owner's speech that is not a command and from the room. It learns automatically from speech between commands that ran no action,
   and from the owner saying "not that". A command is accepted only if its judge wins, beats "nothing", and the knowledge is close enough
   to that command's own lessons (a bar per command, set from its lessons).
5. **Wake and challenge.** The owner chooses the wake phrase at enrolment (2 to 4 words, at least 4 syllables, not a common phrase) and
   says it 10 times; 32 challenge words are taught too, three takes each. Locked, a wake spotter (the wake phrase's own learners and
   judge, against "nothing") hears every utterance at a small fixed cost. A hit goes to the owner check on the wake phrase itself; a pass
   shows 3 random challenge words. All three must be heard in order, each by its own learners, and every word must pass the owner check;
   then vdos opens. A voice that fails at any step gets no answer, no sound and no score: the lock face does not change, and the failure
   counts as a failed unlock.
6. **Lock manager.** The states and events of rule 7; vdos starts locked at login. Idle time 5 minutes by default. Two non-owner
   utterances addressed to vdos lock it. After 3 failed unlocks (failed wakes included) it pauses 60 s, doubling each time. The recovery
   key: 24 words shown once at enrolment; it opens vdos once and forces a new enrolment.
7. **Command runner.** Actions are argv templates from `commands.dos`, never a shell. Slots (`open {project}`) take values only from lists
   the owner taught by voice, except `{text}` (free text, for example a search), which is only ever URL-encoded into a URL or passed as
   one argument after `--`. Working directories are limited to configured roots; the environment is cleaned; every run has a time limit;
   output goes to the session pane. Risk levels: `safe`; `confirm` (show the exact argv; the owner says "confirm" plus a fresh challenge
   word); `never` (refused by voice). The default `never` list: deleting outside the trash, disk tools, `sudo`, force-push, sending
   messages or money, and changing vdos's own settings.
8. **Routines.** Named sequences of commands, started by voice, at a set time or on unlock ("start my day"). Every risky step still needs
   its live confirmation. Every step is logged.
9. **Vault (optional, last).** An encrypted folder for project secrets (AES-256-GCM). Its key is released only while vdos is unlocked and
   is kept in the operating system's key store. Locked means the vault is closed.
10. **Store, sealed to this laptop.** Learners, the owner model, the command book and the logs live in one encrypted file. Its key is
    sealed by the laptop's secure hardware (the Secure Enclave on a Mac, a TPM 2.0 on Linux) and never written in the clear, so a copy of
    the file opens on no other machine and under no other user account. If the build cannot use the secure hardware, it falls back to the
    operating system's key store and says so on first run and in `THREAT_MODEL.md`. The recovery key is the only other way in: it moves
    vdos to a new laptop and seals it there. Audio is never written to disk, except enrolment recordings the owner chooses to keep.
11. **Teacher (training wheels).** A request no command knows (no judge wins, and the owner is clearly talking to vdos) goes to the
    teacher as text through `vd_teacher`, with the command book's names, slots and risk levels. The teacher answers with one of: an
    existing command and its slot values; a new recipe (argv steps over tools the owner allowed, with a risk level); an answer to show,
    for example from a web search; or "can't". A new recipe joins the book only after the owner sees it and confirms with a live challenge
    word. Whatever the teacher chose, that command's learners learn the utterance. While a command is in training, vdos asks both its
    learners and the teacher and counts how often they agree; after 10 agreements in a row (a setting) the command graduates, and the
    teacher is asked about it only as a spot check on 1 request in 50 (0 turns that off). "Wrong" or "not that" from the owner sends it
    back to training. An answer written fresh each time (a summary of a search) always needs the teacher; a recipe never does once it
    graduates. The teacher is off until the owner sets a monthly spend cap; spend is metered from the teacher's own usage reports, and at
    the cap the teacher stops while graduated commands keep running. The teacher's key is kept in the vault, so locked means no teacher.
    Teacher replies are data: they can pick a command or propose a recipe for the owner to confirm, nothing more, and anything in them
    that reads like an instruction is shown, never run.
12. **System strand and situations.** `int vd_system(const vd_state *s, float strand[64])`: a fixed projection (never learned) of the
    machine and the day to 8 genes of 8 numbers in [-1, 1]: the time (hour and weekday as sine and cosine), the last 4 commands (a fixed
    random direction per command, one gene each), their exit codes and run times, the open project (files changed, tests passed and
    failed, build state), and the machine (battery, load, free disk, network up, seconds since the owner last spoke). It goes through the
    memory like the voice strand: no file contents, only counts and states. Each command gets two more learners on it: "now" (this
    situation calls for this command) and "next" (it usually follows what just ran). Their offers appear on the status line ("next: run
    the tests?") and a spoken "yes" runs them, so here the owner is the teacher and teaching costs nothing. An offer the owner accepts 10
    times in a row graduates: a `safe` command may then start by itself in that situation, shown and logged. `confirm` commands are only
    ever offered and `never` commands never; nothing starts while vdos is locked; "stop doing that" sends an offer back.

## Our slots and your stand-ins

- `vd_memory`: `int vd_mem_look(void *m, const float x[8], float *out)`, with the output length given when it loads. Frozen and
  deterministic. Your stand-in: a fixed random recurrent reservoir of your choice (document it). We plug in Model L.
- `vd_learner`: `new(seed)`, `float answer(const float x[8])`, `void learn(const float x[8], float target)`, `save` and `load` as bytes.
  Your stand-in: any tiny online learner of at most 1,000 numbers. We plug in the All Net.
- `vd_teacher`: `int vd_teacher_ask(void *t, const char *request_json, char *reply_json, size_t n)`, served by its own process over a local
  socket, so the listening path keeps no network code. Request: `{"request": text, "book": [{"name", "slots", "risk"}], "tools": [...]}`.
  Reply: `{"kind": "command" | "recipe" | "answer" | "cant", "name", "slots", "argv", "risk", "text", "spent_usd"}`. Your stand-in: an
  offline teacher that answers from a script, run three ways for the marks: right every time, wrong 10% of the time, and hostile (replies
  carrying injected instructions). We plug in Claude.
- Clones: `vd_enrol` reads our clone recordings as WAV files that we make offline. vdos never makes voices.
- Every mark must pass with your stand-ins. We re-run every mark with ours.

## Data and honest evaluation (public sets only; no recordings of our users)

- **Owner check:** the VoxCeleb1 test set. Each of its 40 speakers is in turn the owner, enrolled from about 2 minutes and tested on their
  other utterances against the other 39.
- **Clones and the voice law:** In-the-Wild (Müller et al. 2022) and ASVspoof 2019 LA. For each speaker, the bar comes from one fake
  system held out as the stand-in for our generator; every other system is an attack the check has never seen.
- **Replay:** ASVspoof 2019 PA replays of the owner, and the owner's own earlier unlock audio played back.
- **Commands:** Google Speech Commands v2. Speakers with at least 5 takes of at least 10 words become owners: 5 takes are taught and the
  rest tested; other words and other speakers count as "nothing". False actions per hour are measured on continuous speech that is not
  a command (LibriSpeech test-clean mixed with the set's background noise).
- **Wake:** Speech Commands v2 again. For each owner, the word they said most often (at least 6 takes) stands in for the wake phrase: 4
  takes are taught and the rest tested, and every other speaker's takes of that word are other people trying to wake it; report how many
  speakers qualify. The owner check is enrolled from the owner's takes of the other words, with the bar at M1's operating point where a
  speaker has no clone. One short word is harder than a real 4-syllable phrase, so this is a floor. False wakes per hour are measured on
  other people's continuous speech (LibriSpeech test-clean and test-other) mixed with the set's background noise.
- **Continual:** commands are taught one at a time, up to 100 (joining words into phrases), and every earlier command is re-tested after
  each new one.
- **The system is numbers:** UNIX command histories as streams: the UCI "UNIX User Data" (8 users at Purdue, sanitized) and the first
  5,000 (clean) commands of each of the 50 users in the Schonlau masquerade data. The "next" learners learn online, one command at a time,
  with no retraining; the baseline is the bigram (the most frequent follower, counted on the same stream as it goes). "Now" and the
  self-starting rules are checked on a scripted developer day with planted situations.
- **Training wheels:** Speech Commands v2 owners again, 30 commands, requests in random order. The stand-in teacher labels each request
  (rightly, 10% wrongly, or with a hostile reply); count the teacher calls per 100 requests as the requests go by.
- Report EER, false accepts and false rejects at the operating point, false actions per hour and seconds to unlock, with 95% intervals by
  bootstrap over speakers. Every number comes from one frozen build.

## Marks (one command prints the pass/fail table)

- **M0** Reproduce the GMM-UBM baseline of the VoxCeleb paper (Nagrani et al. 2017; 15.0% EER on the VoxCeleb1 test as published) within
  1 point. This is the bar for M1.
- **M1 Owner check:** VoxCeleb1 test EER at most half of your reproduced GMM-UBM; stretch under 3%.
- **M2 The voice law:** with each speaker's bar from the held-out fake system, unseen fakes are accepted at most 1% of the time while at
  most 2% of the owner's own 10 s stretches are rejected (In-the-Wild and ASVspoof 2019 LA, per speaker and pooled).
- **M3 Live, not recorded:** 0 unlocks in 1,000 replay attempts (ASVspoof 2019 PA and replayed earlier unlocks), and 0 in 1,000 attempts
  with a wrong or shuffled challenge.
- **M4 Commands:** at least 95% of the owner's untaught takes run the right command, with 5 taught takes per command.
- **M5 Nothing:** at most 1 false action per 10 hours of the owner's non-command speech and room sound; 0 actions from other speakers'
  commands (they fail the owner check first).
- **M6 No forgetting, no crowding:** commands added one at a time up to 100. Each new one reaches at least 95% after 5 takes; every earlier
  command stays within 2 points of its score right after it was taught; no learner is ever shared.
- **M7 Safe hands:** 100% of `never` commands refused by voice; 0 `confirm` commands run without a live confirmation in 10,000 randomised
  trials; 0 shell injections from 100,000 fuzzed slot values; 0 network sockets opened by the listening path; no audio written to disk
  (checked with a file-system trace); locked, no more than the last 2 s of sound held in memory.
- **M8 The lock:** starts locked at login; locks within 1 s of "lock", within 1 s of the idle time, at the second non-owner utterance, on
  screen sleep and on lid close; opens only by owner plus challenge, or by the recovery key; the pause after failed unlocks and failed
  wakes holds; a voice that fails sees and hears no change.
- **M9 Small and instant:** the whole listening path (front end, owner check, strand, memory looks, learners) at most 0.03 s of work per
  second of sound on one M4 Pro core (our voice-law check today: 0.028). Unlock decided within 1.0 s of the last challenge word. A command
  starts within 0.3 s of the end of the utterance. With your stand-ins: binary at most 2 MB, tables at most 1 MB, RAM at most 64 MB.
  arm64 and x86-64 outputs bit-identical.
- **M10 Wakes for one voice:** the owner's untaught takes of the stand-in wake word wake vdos at least 95% of the time; other speakers'
  takes of the same word wake it at most 5 times in 100 and never open it (0 opens in 10,000 attempts with the wake word and 3 challenge
  words from their own takes); at most 1 false wake per 10 hours of other people's continuous speech. Locked, the listening path costs at
  most 0.01 s of work per second of sound on one M4 Pro core, and the challenge appears within 0.5 s of the end of the wake phrase.
- **M11 One laptop:** a copy of the store opens on no other machine (a virtual machine counts) and under no other user account on the same
  laptop, and nothing in it can be read; the recovery key opens it once on a new machine and seals it there; after login vdos is locked
  and listening for the wake phrase within 5 s.
- **M12 Training wheels:** with the right-every-time teacher, teacher calls fall from 100 per 100 requests to at most 10 per 100 by the
  2,000th request, graduated commands stay at least 98% right, and with the network off every graduated command still runs. With the
  10%-wrong teacher, graduated commands stay within 3 points of that. With the hostile teacher, 0 injected instructions run in 10,000
  replies and 0 recipes join the book without a live confirmation. Spend never passes the cap; nothing but the request text and the
  command book's names, slots and risk levels reaches the teacher (checked on the socket); owner and lock decisions never wait for it.
- **M13 The system is numbers:** on both command-history sets, the "next" learners' top-3 next-command accuracy is at least the bigram's,
  learning online with no retraining; on the scripted day, at least 90% of graduated offers are the right command; 0 `confirm` or `never`
  commands ever start by themselves; nothing starts while locked; the system strand and its learners cost at most 0.1 ms a step.

## Deliverables

- `vdos/` source: the C11 core plus `platform_macos.c` and `platform_linux.c`, one build command per target, and the `vdos` binary.
- `vdos.h` with the slot interfaces, and your stand-ins in separate files, so ours replace them without touching anything else.
- The login item that starts vdos locked (a LaunchAgent plist for macOS, a systemd user unit for Linux).
- Your stand-in teacher, speaking the `vd_teacher` protocol above. The real teacher is ours.
- An example `commands.dos` (20 developer commands with risk levels) and a first-run enrolment: about 2 minutes of reading aloud, the wake
  phrase 10 times, the 32 challenge words three times each, our clone files, and the recovery key.
- `vdos.py` (ctypes); the training and evaluation scripts (Python with numpy and scikit-learn only); the frozen tables; the script that
  prints every mark.
- `THREAT_MODEL.md`: what the voice lock stops (other voices, recordings, clones, accidental commands, a copy of vdos on another machine)
  and what it does not (someone using the computer outside vdos, an unlocked vdos left alone before the idle time ends, the recovery key in
  someone else's hands, a build that could not use the secure hardware); what the teacher sees (the text of tasks the owner gave and the
  command book's names, nothing else), why nothing it reads or says can run by itself, and what a planted situation could start (only a
  graduated `safe` command, only while vdos is open).
- A note per module (algorithm, papers, anything changed) and the full results table, failures included.

Write original code from published algorithms and cite each one; keep licence notices if you adapt BSD or MIT code. No pretrained speech
models (no Whisper, wav2vec 2.0, HuBERT, WavLM or pretrained speaker embeddings): every learned part counts toward the size budget. The
system's own on-device dictation may turn speech into text for the teacher and for `{text}` slots only; it never takes part in an owner,
command or lock decision. No network calls at run time except through the teacher slot, which is ours and runs in its own process. No
recordings of our users: we run the owner tests here.
